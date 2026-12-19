"""Actions only: compare the workbench's synthetic punch with the physical row."""
import os
import sys
from datetime import timedelta
from pathlib import Path
from lib import BASE, DB_HOST, DB_NAME, TODAY, check, call, ds, ok, save_results, sql, tok, EVIDENCE

if not (os.getenv('GITHUB_ACTIONS') == 'true' and BASE == 'http://127.0.0.1:48080/admin-api'
        and DB_HOST == '127.0.0.1' and DB_NAME == 'foray_oa'
        and os.environ['PROJECT'] == f"foray-qa-{os.environ['GITHUB_RUN_ID']}-{os.environ['GITHUB_RUN_ATTEMPT']}"):
    raise SystemExit('isolated Actions project required')
phase = sys.argv[1]
start, end = ds(TODAY), ds(TODAY + timedelta(days=1))
ids = sql(f"SELECT id FROM foray_attendance_punch WHERE user_id=9002 AND deleted=0 AND tenant_id=1 AND punch_time >= '{start}' AND punch_time < '{end}' ORDER BY id").splitlines()
params = dict(pageNo=1, pageSize=100, punchTime=[start, ds(TODAY, '23:59:59')], userId=9001)
r = call('GET', '/foray/attendance/punch/my-page', tok(9002), params=params)
check('qa9002 今日记录忽略伪造 userId，与 DB 一致', ok(r) and r['data']['total'] == len(ids)
      and sorted(str(x['id']) for x in r['data']['list']) == sorted(ids), f"code={r.get('code')} db={len(ids)}")
state = Path(EVIDENCE) / '.oa08-count'
if phase == 'before':
    state.write_text(str(len(ids)))
else:
    expected = int(state.read_text()) + 1
    check('qa9002 取消不落库，确认仅新增一次', len(ids) == expected, f'expected={expected} actual={len(ids)}')
sys.exit(bool(save_results(f'results_oa08_{phase}.json')))
