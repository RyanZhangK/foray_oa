"""Synthetic real BPM decisions for a member and parent department fallback."""
import sys
from datetime import timedelta
from pathlib import Path
from uuid import uuid4
from lib import EVIDENCE, W, ds, call, check, ok, one, save_results, tok

ROOT = '/foray/attendance/request/'
# before 创建的唯一 QA-OA11a 申请；浏览器只撤回该 ID 并落盘实际目标，after 按同一 ID 对分页/详情/DB。
TRACKED = Path(EVIDENCE) / 'oa11a-rid'
WITHDRAWN = Path(EVIDENCE) / 'oa11a-browser-withdrawn'


def submit(uid, **kwargs):
    body = dict(reason='QA-OA11a', requestKey=str(uuid4()), **kwargs)
    r = call('POST', ROOT + 'submit', tok(uid), body=body)
    check(f'qa{uid} 提交 {body["type"]}', ok(r), r.get('code'))
    rid = int(r['data'])
    replay = call('POST', ROOT + 'submit', tok(uid), body=body)
    check('同键仅一份申请', (ok(replay) and replay['data'] == rid) or replay.get('code', 0) > 0 and not replay.get('data'), replay.get('code'))
    return rid


def detail(uid, rid, expected):
    r = call('GET', ROOT + 'get', tok(uid), params={'id': rid})
    row = r.get('data') or {}
    check(f'qa{uid} 申请状态预期 {expected}', ok(r) and row.get('status') == expected, row.get('status'))
    return row


def task(uid, row):
    r = call('GET', '/bpm/task/todo-page', tok(uid), params=dict(pageNo=1, pageSize=100))
    rows = [x for x in r['data']['list'] if x['processInstanceId'] == row['processInstanceId']]
    check(f'qa{uid} 单人待办', len(rows) == 1, len(rows))
    return rows[0]['id']


def decide(uid, tid, action):
    return call('PUT', '/bpm/task/' + action, tok(uid), body=dict(id=tid, reason='QA-OA11a'))


def withdraw(uid, rid):
    r = call('POST', ROOT + 'withdraw', tok(uid), body={'id': rid})
    check(f'qa{uid} 撤回', ok(r), r.get('code'))
    detail(uid, rid, 'WITHDRAWN')


def read_state(path, default):
    try:
        return int(path.read_text().strip())
    except (OSError, ValueError):
        return default


def browser_target_problems(rid, browser_rid):
    """浏览器实际撤回目标必须就是唯一申请 ID；任一历史/其他申请不算数。"""
    return [] if browser_rid == rid else [f'浏览器撤回目标 {browser_rid} != 唯一申请 {rid}']


def withdrawn_problems(rid, page_r, get_r, db_status):
    """同一申请 ID 在本人分页、详情（含撤回历史）与数据库三处必须都是 WITHDRAWN。

    分页按 id 定位，不依赖排序：最新一条可能是别的申请；只有 ID 相同且状态为
    WITHDRAWN 才算持久化，其他历史撤回记录一律不能替代。
    """
    problems = []
    if not ok(page_r):
        problems.append(f'my-page code={(page_r or {}).get("code")}')
    else:
        rows = ((page_r.get('data') or {}).get('list') or [])
        row = next((x for x in rows if x.get('id') == rid), None)
        if row is None:
            problems.append(f'分页缺少 id={rid}')
        elif row.get('status') != 'WITHDRAWN':
            problems.append(f'分页 id={rid} 状态={row.get("status")}')
    if not ok(get_r):
        problems.append(f'get code={(get_r or {}).get("code")}')
    else:
        row = get_r.get('data') or {}
        if row.get('id') != rid:
            problems.append(f'详情 id={row.get("id")}')
        if row.get('status') != 'WITHDRAWN':
            problems.append(f'详情状态={row.get("status")}')
        if not any(h.get('status') == 'WITHDRAWN' and h.get('userId') == 9001 for h in (row.get('history') or [])):
            problems.append('详情缺少本人撤回历史')
    if db_status != 'WITHDRAWN':
        problems.append(f'DB 状态={db_status}')
    return problems


if __name__ == '__main__':
    if sys.argv[1] == 'before':
        day = W - timedelta(days=42)
        rid = submit(9001, type='LEAVE', startTime=ds(day, '09:00:00'), endTime=ds(day, '18:00:00'))
        detail(9001, rid, 'PENDING')
        page = call('GET', ROOT + 'my-page', tok(9001), params=dict(pageNo=1, pageSize=100))
        pending = [x for x in ((page.get('data') or {}).get('list') or []) if x.get('reason') == 'QA-OA11a' and x.get('status') == 'PENDING']
        check('OA11a 唯一待审批申请 ID 落盘', ok(page) and len(pending) == 1 and pending[0].get('id') == rid, [x.get('id') for x in pending])
        TRACKED.write_text(str(rid))
        WITHDRAWN.unlink(missing_ok=True)  # 只认本轮浏览器实际撤回落盘，不复用历史证据
        sys.exit(bool(save_results('results_oa11a_before.json')))
    if sys.argv[1] == 'selftest':
        rid = 4242
        good_get = {'code': 0, 'data': {'id': rid, 'status': 'WITHDRAWN', 'history': [
            {'status': 'PENDING', 'userId': 9001}, {'status': 'WITHDRAWN', 'userId': 9001}]}}
        mixed_page = {'code': 0, 'data': {'list': [
            {'id': rid + 1, 'status': 'WITHDRAWN'}, {'id': rid + 2, 'status': 'APPROVED'},
            {'id': rid, 'status': 'WITHDRAWN'}, {'id': rid - 1, 'status': 'PENDING'}]}}
        old_only_page = {'code': 0, 'data': {'list': [
            {'id': rid + 1, 'status': 'WITHDRAWN'}, {'id': rid, 'status': 'PENDING'}]}}
        stale_get = {'code': 0, 'data': {'id': rid, 'status': 'PENDING', 'history': [{'status': 'PENDING', 'userId': 9001}]}}
        cases = [
            ('混排分页仍按 ID 通过', mixed_page, good_get, 'WITHDRAWN', True),
            ('仅其他历史申请撤回，本申请 PENDING 必须拒绝', old_only_page, stale_get, 'PENDING', False),
            ('分页缺本申请必须拒绝', {'code': 0, 'data': {'list': [{'id': rid + 1, 'status': 'WITHDRAWN'}]}}, good_get, 'WITHDRAWN', False),
            ('详情 ID 漂移必须拒绝', mixed_page, {'code': 0, 'data': {'id': rid + 1, 'status': 'WITHDRAWN'}}, 'WITHDRAWN', False),
            ('详情缺本人撤回历史必须拒绝', mixed_page, {'code': 0, 'data': {'id': rid, 'status': 'WITHDRAWN', 'history': []}}, 'WITHDRAWN', False),
            ('DB 仍是 PENDING 必须拒绝', mixed_page, good_get, 'PENDING', False),
            ('my-page 报错必须拒绝', {'code': 500}, good_get, 'WITHDRAWN', False),
        ]
        for name, page_r, get_r, db, expect_pass in cases:
            problems = withdrawn_problems(rid, page_r, get_r, db)
            check('selftest ' + name, (not problems) == expect_pass, problems)
        check('selftest 浏览器撤回目标与唯一申请不一致必须拒绝', bool(browser_target_problems(rid, rid - 1)), None)
        check('selftest 浏览器撤回目标一致通过', not browser_target_problems(rid, rid), None)
        sys.exit(bool(save_results('results_oa11a_selftest.json')))
    rid = read_state(TRACKED, 0)
    browser_rid = read_state(WITHDRAWN, -1)
    check('浏览器实际撤回目标=唯一申请 ID', not browser_target_problems(rid, browser_rid), (rid, browser_rid))
    page_r = call('GET', ROOT + 'my-page', tok(9001), params=dict(pageNo=1, pageSize=100))
    get_r = call('GET', ROOT + 'get', tok(9001), params={'id': rid})
    db_status = one(f"SELECT status FROM foray_attendance_request WHERE id={rid} AND user_id=9001 AND deleted=0")
    problems = withdrawn_problems(rid, page_r, get_r, db_status)
    check('浏览器撤回后同一申请分页/详情/DB 均为 WITHDRAWN', not problems, problems or rid)
    day = W - timedelta(days=35)
    leave = dict(type='LEAVE', startTime=ds(day, '09:00:00'), endTime=ds(day, '18:00:00'))
    query = f"SELECT COUNT(*) FROM foray_attendance_leave WHERE user_id=9001 AND deleted=0 AND leave_date='{day}'"
    rid = submit(9001, **leave)
    tid = task(9002, detail(9001, rid, 'PENDING'))
    r = call('GET', ROOT + 'get', tok(9007), params={'id': rid})
    check('跨部门猜 ID 无正文', r.get('code', 0) > 0 and not r.get('data'), r.get('code'))
    check('审批前无有效请假', one(query) == '0')
    check('组长驳回', ok(decide(9002, tid, 'reject')))
    detail(9001, rid, 'REJECTED')
    second = submit(9001, originalId=rid, **leave)
    row = detail(9001, second, 'PENDING')
    check('重提关联原申请', row['originalId'] == rid and rid != second)
    new_task = task(9002, row)
    check('旧任务不能批新申请', new_task != tid and not ok(decide(9002, tid, 'approve')) and one(query) == '0')
    check('组长通过', ok(decide(9002, new_task, 'approve')))
    detail(9001, second, 'APPROVED')
    check('重放不重复生效', not ok(decide(9002, new_task, 'approve')) and one(query) == '1')
    rid = submit(9009, **leave)
    tid = task(9008, detail(9009, rid, 'PENDING'))
    withdraw(9009, rid)
    check('上溯负责人撤回后不可批', not ok(decide(9008, tid, 'approve')))
    when = ds(day + timedelta(days=1), '09:00:00')
    rid = submit(9001, type='CORRECTION', punchType=1, punchTime=when)
    tid = task(9002, detail(9001, rid, 'PENDING'))
    punches = f"SELECT COUNT(*) FROM foray_attendance_punch WHERE user_id=9001 AND deleted=0 AND punch_time='{when}'"
    check('补卡审批前无记录', one(punches) == '0')
    check('补卡审批后单次生效', ok(decide(9002, tid, 'approve')) and one(punches) == '1')
    sys.exit(bool(save_results('results_oa11a.json')))
