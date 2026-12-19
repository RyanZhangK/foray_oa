"""Synthetic real BPM decisions for a member and parent department fallback."""
import sys
from datetime import timedelta
from uuid import uuid4
from lib import W, ds, call, check, ok, one, save_results, tok

ROOT = '/foray/attendance/request/'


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


if __name__ == '__main__':
    if sys.argv[1] == 'before':
        day = W - timedelta(days=42)
        submit(9001, type='LEAVE', startTime=ds(day, '09:00:00'), endTime=ds(day, '18:00:00'))
        sys.exit(bool(save_results('results_oa11a_before.json')))
    r = call('GET', ROOT + 'my-page', tok(9001), params=dict(pageNo=1, pageSize=10))
    check('浏览器撤回后状态持久化', ok(r) and r['data']['list'][0]['status'] == 'WITHDRAWN')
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
