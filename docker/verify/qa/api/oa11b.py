"""OA-11b 实际/有效/目标/缺口/达标：20h - 4h 目标 16h，有效 15h => 缺口 1h。

所有记录都由真实接口与 BPM 审批写入；仅用 SQL 断言落库，不直接改业务数据。
"""
import sys
import time
from datetime import timedelta
from pathlib import Path
from uuid import uuid4

from lib import EVIDENCE, W, call, check, dbvals, ds, ok, one, save_results, sql, tok

ROOT = '/foray/attendance/request/'
RULE = '/foray/attendance/rule'
D = W - timedelta(days=56)
D2 = W - timedelta(days=49)
STATE = Path(EVIDENCE) / '.oa11b-rule'
WEEK_STATE = Path(EVIDENCE) / '.oa11b-week'


def submit(uid, **kwargs):
    body = dict(reason='QA-OA11b', requestKey=str(uuid4()), **kwargs)
    r = call('POST', ROOT + 'submit', tok(uid), body=body)
    check(f'OA11b qa{uid} 提交 {body["type"]}', ok(r), r.get('code'))
    return int(r['data'])


def detail(uid, rid, expected):
    r = call('GET', ROOT + 'get', tok(uid), params={'id': rid})
    row = r.get('data') or {}
    check(f'OA11b qa{uid} 申请 {expected}', ok(r) and row.get('status') == expected, (row.get('status'), r.get('code')))
    return row


def task(uid, row):
    r = call('GET', '/bpm/task/todo-page', tok(uid), params=dict(pageNo=1, pageSize=100))
    rows = [x for x in r['data']['list'] if x['processInstanceId'] == row['processInstanceId']]
    check(f'OA11b qa{uid} 单人待办', len(rows) == 1, len(rows))
    return rows[0]['id']


def approve(uid, row):
    tid = task(uid, row)
    r = call('PUT', '/bpm/task/approve', tok(uid), body=dict(id=tid, reason='QA-OA11b'))
    check(f'OA11b qa{uid} 审批通过 {row["type"]}', ok(r), (r.get('code'), r.get('msg')))
    detail(9001, row['id'], 'APPROVED')


def week(uid, d):
    return call('GET', '/foray/attendance/week/my', tok(uid), params={'weekStart': str(d)})


def versions(uid, d):
    return dbvals(
        f"SELECT id,calculation_version,settlement_source,punch_fingerprint,worked_minutes,"
        f"required_minutes_per_week,leave_days FROM foray_attendance_weekly_summary "
        f"WHERE user_id={uid} AND week_start_date='{d}' AND deleted=0 ORDER BY calculation_version"
    )


def wait_versions(uid, d, expected, timeout=12):
    deadline = time.time() + timeout
    while time.time() < deadline:
        rows = versions(uid, d)
        if len(rows) >= expected:
            return rows
        time.sleep(0.35)
    return versions(uid, d)


def fields(row):
    return (
        row.get('actualMinutes'),
        row.get('effectiveMinutes'),
        row.get('targetMinutes'),
        row.get('gapMinutes'),
        row.get('qualified'),
    )


def cleanup():
    ids = [x[0] for x in dbvals(
        f"SELECT id FROM foray_attendance_weekly_summary WHERE user_id=9001 "
        f"AND week_start_date IN ('{D}','{D2}')"
    )]
    if ids:
        sql("DELETE FROM foray_attendance_day_row WHERE summary_id IN (%s)" % ','.join(ids))
        sql("DELETE FROM foray_attendance_weekly_summary WHERE id IN (%s)" % ','.join(ids))
    sql(f"DELETE FROM foray_attendance_punch WHERE user_id=9001 AND punch_time >= '{D} 00:00:00' AND punch_time < '{D + timedelta(days=3)} 00:00:00'")
    sql(f"DELETE FROM foray_attendance_leave WHERE user_id=9001 AND leave_date='{D}'")
    if STATE.exists():
        rule_id = STATE.read_text().strip()
        r = call('DELETE', RULE, tok('admin'), params={'id': rule_id})
        check('OA11b 清理专项规则', ok(r), r.get('code'))
        STATE.unlink()
    if WEEK_STATE.exists():
        WEEK_STATE.unlink()


if __name__ == '__main__':
    if sys.argv[1] == 'before':
        rule = dict(
            name='QA-OA11b 20h', grade='qa11b', requiredMinutesPerWeek=1200,
            appliesTo='USERS', priority=100, status=0, remark='QA synthetic 20h rule',
            targets=[dict(targetType='USER', targetId=9001)],
        )
        r = call('POST', RULE, tok('admin'), body=rule)
        check('OA11b admin 建 1200 分钟定向规则', ok(r) and r.get('data'), (r.get('code'), r.get('msg')))
        rule_id = str(r['data'])
        STATE.write_text(rule_id)
        WEEK_STATE.write_text(str(D))
        r = week(9001, D)
        check('OA11b 初始 D 目标 1200、实际 0、缺口 1200、未达标',
              ok(r) and fields(r.get('data') or {}) == (0, 0, 1200, 1200, False), fields(r.get('data') or {}))
        r = week(9001, D2)
        check('OA11b 不受影响周 D2 初始同样 1200/0/0/1200/未达标',
              ok(r) and fields(r.get('data') or {}) == (0, 0, 1200, 1200, False), fields(r.get('data') or {}))
        check('OA11b 初始两版本各 1 条', len(versions(9001, D)) == 1 and len(versions(9001, D2)) == 1,
              (len(versions(9001, D)), len(versions(9001, D2))))

        leave = submit(9001, type='LEAVE', startTime=ds(D, '09:00:00'), endTime=ds(D, '18:00:00'))
        approve(9002, detail(9001, leave, 'PENDING'))
        rows = wait_versions(9001, D, 2)
        check('OA11b 请假通过后 D 追加版本（2）', len(rows) == 2, len(rows))
        r = week(9001, D)
        check('OA11b 请假只减目标：D 目标 960、实际/有效 0、缺口 960',
              ok(r) and fields(r.get('data') or {}) == (0, 0, 960, 960, False), fields(r.get('data') or {}))
        check('OA11b 受影响周 D2 指纹/版本不变（仍 1）', len(versions(9001, D2)) == 1, len(versions(9001, D2)))
        check('OA11b 请假 DB 仅增 D 一天',
              one(f"SELECT COUNT(*) FROM foray_attendance_leave WHERE user_id=9001 AND leave_date='{D}' AND deleted=0") == '1')

        inside = submit(9001, type='CORRECTION', punchType=1, punchTime=ds(D + timedelta(days=1), '08:00:00'))
        approve(9002, detail(9001, inside, 'PENDING'))
        rows = wait_versions(9001, D, 3)
        check('OA11b 单次补卡通过后 D 追加版本（3）', len(rows) == 3, len(rows))
        r = week(9001, D)
        check('OA11b 未闭合签到不计实际：实际/有效 0、目标 960、缺口 960',
              ok(r) and fields(r.get('data') or {}) == (0, 0, 960, 960, False), fields(r.get('data') or {}))

        outside = submit(9001, type='CORRECTION', punchType=2, punchTime=ds(D + timedelta(days=1), '23:00:00'))
        approve(9002, detail(9001, outside, 'PENDING'))
        rows = wait_versions(9001, D, 4)
        check('OA11b 配对签退通过后 D 追加版本（4）', len(rows) == 4, len(rows))
        r = week(9001, D)
        data = r.get('data') or {}
        check('OA11b 20h-4h=16h 目标，15h 有效 => 缺口 1h、未达标',
              ok(r) and fields(data) == (900, 900, 960, 60, False),
              dict(fields=fields(data), workedMinutes=data.get('workedMinutes'), requiredMinutesPerWeek=data.get('requiredMinutesPerWeek')))
        check('OA11b 既有 workedMinutes/metRequired/requiredMinutesPerWeek 保留',
              data.get('workedMinutes') == 900 and data.get('requiredMinutesPerWeek') == 960 and data.get('metRequired') is False,
              (data.get('workedMinutes'), data.get('requiredMinutesPerWeek'), data.get('metRequired')))

        r = call('GET', '/foray/attendance/week/versions', tok('admin'), params={'userId': 9001, 'weekStart': str(D)})
        hist = r.get('data') or []
        check('OA11b 历史 4 版本保留且顺序 4..1', ok(r) and [x.get('calculationVersion') for x in hist] == [4, 3, 2, 1],
              [(x.get('calculationVersion'), fields(x)) for x in hist])
        check('OA11b 历史版本字段不可变：v1 1200/0、v2 960/0、v3 960/0、v4 960/900',
              [(x.get('calculationVersion'), fields(x)) for x in hist] == [
                  (4, (900, 900, 960, 60, False)), (3, (0, 0, 960, 960, False)),
                  (2, (0, 0, 960, 960, False)), (1, (0, 0, 1200, 1200, False)),
              ], [(x.get('calculationVersion'), fields(x)) for x in hist])
        before = len(versions(9001, D))
        r = week(9001, D)
        check('OA11b 重读不增版，5 字段稳定',
              ok(r) and fields(r.get('data') or {}) == (900, 900, 960, 60, False) and len(versions(9001, D)) == before,
              (before, len(versions(9001, D))))
        check('OA11b 全程 D2 仍只有 1 个版本', len(versions(9001, D2)) == 1, len(versions(9001, D2)))
        sys.exit(bool(save_results('results_oa11b_before.json')))

    assert sys.argv[1] == 'after'
    rows = versions(9001, D)
    check('OA11b 浏览器查看后 D 仍为同一 4 版本（无额外增版）', len(rows) == 4, len(rows))
    r = week(9001, D)
    check('OA11b 浏览器后结算值稳定：900/900/960/60/未达标',
          ok(r) and fields(r.get('data') or {}) == (900, 900, 960, 60, False), fields(r.get('data') or {}))
    check('OA11b 浏览器后 D2 仍 1 版本', len(versions(9001, D2)) == 1, len(versions(9001, D2)))
    cleanup()
    check('OA11b 清理后 9001 D/D2 版本与 D 补卡/请假已移除',
          len(versions(9001, D)) == 0 and len(versions(9001, D2)) == 0
          and one(f"SELECT COUNT(*) FROM foray_attendance_leave WHERE user_id=9001 AND leave_date='{D}'") == '0'
          and one(f"SELECT COUNT(*) FROM foray_attendance_punch WHERE user_id=9001 AND punch_time >= '{D} 00:00:00' AND punch_time < '{D + timedelta(days=3)} 00:00:00'") == '0')
    sys.exit(bool(save_results('results_oa11b_after.json')))
