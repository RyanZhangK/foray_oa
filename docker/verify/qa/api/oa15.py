"""OA-15 member directory, lifecycle, session revocation and explicit handover.

All writes go through real endpoints (join/transfer/leave/handover) using
synthetic accounts; SQL is only used for independent assertions and cleanup.
"""
import os
import sys
from datetime import timedelta
from pathlib import Path

from lib import BASE, DB_HOST, DB_NAME, EVIDENCE, W, call, check, dbvals, ok, one, save_results, sql, tok

ROOT = '/system/member/'
STATE = Path(EVIDENCE) / '.oa15-new'
REASON = 'QA-OA15'

if not (os.getenv('GITHUB_ACTIONS') == 'true' and BASE == 'http://127.0.0.1:48080/admin-api'
        and DB_HOST == '127.0.0.1' and DB_NAME == 'foray_oa'
        and os.environ['PROJECT'] == f"foray-qa-{os.environ['GITHUB_RUN_ID']}-{os.environ['GITHUB_RUN_ATTEMPT']}"):
    raise SystemExit('isolated Actions project required')


def page(uid, **params):
    return call('GET', ROOT + 'page', tok(uid), params=dict(pageNo=1, pageSize=100, **params))


def page_ids(r):
    return [int(x['userId']) for x in ((r.get('data') or {}).get('list') or [])]


def page_row(r, uid):
    return next((x for x in ((r.get('data') or {}).get('list') or []) if int(x['userId']) == uid), None)


def audit(uid, action=None, user_id=None):
    params = dict(pageNo=1, pageSize=100)
    if action:
        params['action'] = action
    if user_id is not None:
        params['userId'] = user_id
    return call('GET', ROOT + 'audit-page', tok(uid), params=params)


def audits(uid=9010, action=None, user_id=None):
    r = audit(uid, action, user_id)
    return ((r.get('data') or {}).get('list') or []) if ok(r) else []


def user_row(uid):
    rows = dbvals(f'SELECT dept_id,status,CAST(deleted AS UNSIGNED) FROM system_users WHERE tenant_id=1 AND id={int(uid)}')
    return rows[0] if rows else None


def roles_count(uid):
    return one(f'SELECT COUNT(*) FROM system_user_role WHERE tenant_id=1 AND user_id={int(uid)}')


def post(action, body, uid=9010):
    return call('POST', ROOT + action, tok(uid), body=body)


def login(username):
    return call('POST', '/system/auth/login', body={'username': username, 'password': 'admin123'})


def before():
    # 1) Roster visibility: login-only page, data scope applied before the dept filter.
    r9007 = page(9007)
    ids9007 = page_ids(r9007)
    check('OA15 部门范围用户可见本部门 9012、不见 9001', ok(r9007) and 9012 in ids9007 and 9001 not in ids9007, ids9007)
    r9007_out = page(9007, deptId=9001)
    check('OA15 页内指定其他部门不能越出数据范围', ok(r9007_out) and int(r9007_out['data']['total']) == 0 and not page_ids(r9007_out), (r9007_out.get('code'), r9007_out.get('data')))
    r9011 = page(9011)
    ids9011 = page_ids(r9011)
    check('OA15 二部组织管理员页仅见本部门（含 9012、不含 9001）', ok(r9011) and 9012 in ids9011 and 9001 not in ids9011, ids9011)
    r9012 = page(9012)
    check('OA15 仅本人数据范围只返回本人', ok(r9012) and page_ids(r9012) == [9012] and int(r9012['data']['total']) == 1, (r9012.get('code'), page_ids(r9012)))
    r9010 = page(9010)
    row9012 = page_row(r9010, 9012)
    check('OA15 组织管理员见全部并返回必要联系字段', ok(r9010) and row9012 is not None and row9012.get('mobile') == '13800009012'
          and row9012.get('deptName') == 'QA二部' and 'email' in row9012, row9012)

    # 2) Unauthorized five-identity boundary: a member without system:member:manage is denied.
    denied = [
        ('join', dict(userId=9001, deptId=9001, reason=REASON + ' 越权入队')),
        ('transfer', dict(userId=9001, deptId=9002, reason=REASON + ' 越权转组')),
        ('leave', dict(userId=9001, reason=REASON + ' 越权离队')),
        ('handover', dict(taskId='qa15-none', assigneeUserId=9001, reason=REASON + ' 越权交接')),
    ]
    for action, body in denied:
        r = post(action, body, uid=9001)
        check(f'OA15 无组织管理权限拒绝 {action}', r.get('code') == 403 and not ok(r), r.get('code'))
    r = audit(9001)
    check('OA15 无组织管理权限拒绝审计页', r.get('code') == 403 and not ok(r), r.get('code'))
    check('OA15 越权请求未改 9001 归属/状态', user_row(9001)[:2] == ['9001', '0'], user_row(9001))

    # 3) Create a new member without granting any role.
    r = post('join', dict(deptId=9002, username='qa15new', password='admin123', nickname='QA新成员', reason=REASON + ' 创建入队'))
    check('OA15 新成员入队创建成功', ok(r) and r.get('data'), (r.get('code'), r.get('msg')))
    new_id = int(r['data'])
    STATE.write_text(str(new_id))
    check('OA15 新成员入库为在职绑定二部', user_row(new_id)[:2] == ['9002', '0'] and user_row(new_id)[2] == '0', user_row(new_id))
    check('OA15 新成员未被授予任何角色', roles_count(new_id) == '0', roles_count(new_id))
    a = audits(user_id=new_id, action='JOIN')
    check('OA15 新成员 JOIN 审计记录操作人/原因/前后值', len(a) == 1 and a[0].get('operatorId') == 9010
          and a[0].get('reason', '').startswith(REASON) and a[0].get('beforeValue') in (None, 'null')
          and '9002' in str(a[0].get('afterValue')) and '"status":0' in str(a[0].get('afterValue')), a[:1])
    r = login('qa15new')
    check('OA15 新成员可登录（角色另行授权，登录不隐含角色）', ok(r) and r['data'].get('accessToken'), r.get('code'))
    old_token = r['data']['accessToken']

    # 4) Bind an existing disabled member; idempotent replay and enabled-elsewhere guard.
    check('OA15 9013 夹具初始为离队停用', user_row(9013)[:2] == ['9001', '1'], user_row(9013))
    r = post('join', dict(userId=9013, deptId=9002, reason=REASON + ' 原用户入队'))
    check('OA15 已有用户可重新入队', ok(r) and int(r['data']) == 9013, (r.get('code'), r.get('msg')))
    check('OA15 9013 入库为在职绑定二部', user_row(9013)[:2] == ['9002', '0'], user_row(9013))
    a = audits(user_id=9013, action='JOIN')
    check('OA15 9013 JOIN 审计保留停用前值', len(a) == 1 and a[0].get('operatorId') == 9010
          and '"deptId":9001,"status":1' in str(a[0].get('beforeValue')) and '"deptId":9002,"status":0' in str(a[0].get('afterValue')), a[:1])
    count = len(audits(user_id=9013, action='JOIN'))
    r = post('join', dict(userId=9013, deptId=9002, reason=REASON + ' 重放入队'))
    check('OA15 重放入队幂等且不重复审计', ok(r) and int(r['data']) == 9013 and len(audits(user_id=9013, action='JOIN')) == count, (r.get('code'), len(audits(user_id=9013, action='JOIN'))))
    r = post('join', dict(userId=9013, deptId=9001, reason=REASON + ' 在职改入队'))
    check('OA15 在职成员不能当新入队改部门（提示转组）', not ok(r) and user_row(9013)[:2] == ['9002', '0'], (r.get('code'), r.get('msg'), user_row(9013)))

    # 5) Transfer with immediate scope change; replay/unknown/invalid guards.
    # F1: capture a member session before transfer; it must not keep acting for the old dept.
    stale = login('qa9013')
    stale_token = (stale.get('data') or {}).get('accessToken')
    check('OA15 转组前 qa9013 可登录并取得旧会话', ok(stale) and bool(stale_token), stale.get('code'))
    r = post('transfer', dict(userId=9013, deptId=9001, reason=REASON + ' 转组'))
    check('OA15 转组成功并即时改部门', ok(r) and r.get('data') is True and user_row(9013)[:2] == ['9001', '0'], (r.get('code'), r.get('data'), user_row(9013)))
    a = audits(user_id=9013, action='TRANSFER')
    check('OA15 TRANSFER 审计记录前后部门且操作人为 9010', len(a) == 1 and a[0].get('operatorId') == 9010
          and '"deptId":9002,"status":0' in str(a[0].get('beforeValue')) and '"deptId":9001,"status":0' in str(a[0].get('afterValue')), a[:1])
    ids = page_ids(page(9007))
    check('OA15 转出二部后原范围不再可见 9013', ok(page(9007)) and 9013 not in ids and 9012 in ids, ids)
    row = page_row(page(9010), 9013)
    check('OA15 全量页显示转入部门 QA一部', row is not None and row.get('deptName') == 'QA一部', row)
    # F1: old session must either be rejected (force re-login) or act with the new dept 9001.
    r = call('POST', '/foray/procurement/application/create', token=stale_token, body=dict(
        season='QA15-F1-旧会话', category1='标准件', remark='QA-OA15 F1 转组旧会话',
        items=[dict(materialName='QA15-F1旧会话', spec='QA', unit='件', quantity=1, unitPrice=1.0, sort=1)]))
    app_id = r.get('data') if ok(r) else None
    app_dept = one(f"SELECT dept_id FROM foray_procurement_application WHERE id={int(app_id)}") if app_id is not None else None
    rejected = not ok(r) and (r.get('http') == 401 or r.get('code') == 401)
    check('OA15 F1 转组后旧会话被强制重登或按新部门 9001 创建（不得沿用旧部门 9002）',
          rejected or (ok(r) and app_id is not None and app_dept == '9001'),
          (r.get('http'), r.get('code'), r.get('msg'), app_dept))
    fresh = login('qa9013')
    check('OA15 F1 转组后重新登录获得新会话', ok(fresh) and bool((fresh.get('data') or {}).get('accessToken')), fresh.get('code'))
    if app_id is not None:
        sql(f"DELETE FROM foray_procurement_item WHERE application_id={int(app_id)}")
        sql(f"DELETE FROM foray_procurement_application WHERE id={int(app_id)}")
        sql("DELETE FROM foray_procurement_code_seq WHERE season='QA15-F1-旧会话' AND cat_abbr='BZJ'")
    count = len(audits(user_id=9013, action='TRANSFER'))
    r = post('transfer', dict(userId=9013, deptId=9001, reason=REASON + ' 重放转组'))
    check('OA15 重放转组幂等且不重复审计', ok(r) and r.get('data') is False and len(audits(user_id=9013, action='TRANSFER')) == count, (r.get('code'), r.get('data')))
    r = post('transfer', dict(userId=99999, deptId=9001, reason=REASON + ' 不存在成员'))
    check('OA15 转组不存在成员被拒绝', not ok(r) and len(audits(user_id=9013, action='TRANSFER')) == count, r.get('code'))
    r = post('transfer', dict(userId=9013, deptId=99999, reason=REASON + ' 不存在部门'))
    check('OA15 转组不存在部门被拒绝', not ok(r) and user_row(9013)[:2] == ['9001', '0'], (r.get('code'), r.get('msg')))

    # 6) Leave disables, preserves history and revokes the old session; rejoin works.
    r = post('leave', dict(userId=new_id, reason=REASON + ' 离队'))
    check('OA15 离队停用账号且保留部门', ok(r) and r.get('data') is True and user_row(new_id)[:2] == ['9002', '1'], (r.get('code'), r.get('data'), user_row(new_id)))
    a = audits(user_id=new_id, action='LEAVE')
    check('OA15 LEAVE 审计记录停用前/后与操作人', len(a) == 1 and a[0].get('operatorId') == 9010
          and '"deptId":9002,"status":0' in str(a[0].get('beforeValue')) and '"deptId":9002,"status":1' in str(a[0].get('afterValue')), a[:1])
    check('OA15 离队历史审计仍可查（JOIN+LEAVE 共 2 条）', len(audits(user_id=new_id)) == 2, len(audits(user_id=new_id)))
    r = call('GET', ROOT + 'page', token=old_token, params=dict(pageNo=1, pageSize=10))
    check('OA15 离队后旧会话立即失权', not ok(r), (r.get('http'), r.get('code')))
    r = login('qa15new')
    check('OA15 停用后禁止重新登录', not ok(r), r.get('code'))
    count = len(audits(user_id=new_id, action='LEAVE'))
    r = post('leave', dict(userId=new_id, reason=REASON + ' 重放离队'))
    check('OA15 重放离队幂等且不重复审计', ok(r) and r.get('data') is False and len(audits(user_id=new_id, action='LEAVE')) == count, (r.get('code'), r.get('data')))
    r = post('join', dict(userId=new_id, deptId=9001, reason=REASON + ' 复入'))
    check('OA15 离队成员可复入并恢复在职', ok(r) and int(r['data']) == new_id and user_row(new_id)[:2] == ['9001', '0'], (r.get('code'), user_row(new_id)))
    r = login('qa15new')
    check('OA15 复入后可重新登录', ok(r) and r['data'].get('accessToken'), r.get('code'))
    new_token = r['data']['accessToken']
    r = call('GET', ROOT + 'page', token=old_token, params=dict(pageNo=1, pageSize=10))
    check('OA15 复入后旧 token 仍不可用', not ok(r), (r.get('http'), r.get('code')))
    r = call('GET', ROOT + 'page', token=new_token, params=dict(pageNo=1, pageSize=10))
    check('OA15 复入后新 token 可用（SELF 范围页）', ok(r), r.get('code'))
    check('OA15 复入后仍未获授任何角色', roles_count(new_id) == '0', roles_count(new_id))
    check('OA15 9013 转组后角色保持 9001 未变', one('SELECT role_id FROM system_user_role WHERE tenant_id=1 AND user_id=9013') == '9001')
    r = post('leave', dict(userId=9013, reason=REASON + ' 留作浏览器入队'))
    check('OA15 9013 停用留待浏览器入队且部门保留一部', ok(r) and r.get('data') is True and user_row(9013)[:2] == ['9001', '1'], (r.get('code'), user_row(9013)))

    # 7) Explicit handover of an in-flight QA-OA11a task: assignee changes, process/request untouched.
    r = call('GET', '/foray/attendance/request/my-page', tok(9001), params=dict(pageNo=1, pageSize=100))
    pending = [x for x in ((r.get('data') or {}).get('list') or []) if x.get('reason') == 'QA-OA11a' and x.get('status') == 'PENDING']
    check('OA15 存在待交接的在途假勤任务', len(pending) == 1, len(pending))
    req = pending[0]
    pid = req['processInstanceId']
    r = call('GET', '/bpm/task/todo-page', tok(9002), params=dict(pageNo=1, pageSize=100))
    tasks = [x for x in ((r.get('data') or {}).get('list') or []) if x.get('processInstanceId') == pid]
    check('OA15 原处理人 9002 持有该在途任务', len(tasks) == 1, len(tasks))
    tid = str(tasks[0]['id'])
    check('OA15 交接前数据库任务处理人为 9002', one(f"SELECT ASSIGNEE_ FROM ACT_RU_TASK WHERE ID_='{tid}'") == '9002', tid)
    r = call('GET', '/bpm/task/todo-page', tok(9004), params=dict(pageNo=1, pageSize=100))
    check('OA15 qa9004 按契约无 bpm:task:query（不得授权放宽）', r.get('code') == 403, r.get('code'))
    r = post('handover', dict(taskId=tid, assigneeUserId=9004, reason=REASON + ' 交接'))
    check('OA15 交接成功改派给 9004', ok(r) and r.get('data') is True and one(f"SELECT ASSIGNEE_ FROM ACT_RU_TASK WHERE ID_='{tid}'") == '9004', (r.get('code'), r.get('data')))
    r = call('GET', '/bpm/task/todo-page', tok(9002), params=dict(pageNo=1, pageSize=100))
    check('OA15 原处理人待办不再含已交接任务', all(x.get('processInstanceId') != pid for x in ((r.get('data') or {}).get('list') or [])), r.get('code'))
    r = call('GET', '/foray/attendance/request/get', tok(9001), params={'id': req['id']})
    check('OA15 交接不改变流程/申请状态（仍待审批）', ok(r) and (r.get('data') or {}).get('status') == 'PENDING', (r.get('code'), (r.get('data') or {}).get('status')))
    day42 = W - timedelta(days=42)
    check('OA15 交接不产生审批生效数据（W-42 无请假行）', one("SELECT COUNT(*) FROM foray_attendance_leave WHERE user_id=9001 AND deleted=0 AND leave_date='%s'" % day42) == '0')
    a = audits(user_id=9002, action='HANDOVER')
    check('OA15 HANDOVER 审计对象为原处理人、含任务与流程、操作人 9010', len(a) == 1 and a[0].get('operatorId') == 9010
          and a[0].get('taskId') == tid and a[0].get('processInstanceId') == pid
          and '"assigneeUserId":9002' in str(a[0].get('beforeValue')) and '"assigneeUserId":9004' in str(a[0].get('afterValue'))
          and a[0].get('reason', '').startswith(REASON), a[:1])
    count = len(audits(user_id=9002, action='HANDOVER'))
    r = post('handover', dict(taskId=tid, assigneeUserId=9004, reason=REASON + ' 重放交接'))
    check('OA15 重放交接幂等且不重复审计', ok(r) and r.get('data') is False and len(audits(user_id=9002, action='HANDOVER')) == count, (r.get('code'), r.get('data')))
    r = post('handover', dict(taskId=tid, assigneeUserId=99999, reason=REASON + ' 不存在接收人'))
    check('OA15 交接给不存在接收人被拒绝且任务不变', not ok(r) and one(f"SELECT ASSIGNEE_ FROM ACT_RU_TASK WHERE ID_='{tid}'") == '9004', r.get('code'))
    r = post('handover', dict(taskId='qa15-missing-task', assigneeUserId=9004, reason=REASON + ' 不存在任务'))
    check('OA15 交接不存在任务被拒绝', not ok(r) and one(f"SELECT ASSIGNEE_ FROM ACT_RU_TASK WHERE ID_='{tid}'") == '9004', r.get('code'))
    sys.exit(bool(save_results('results_oa15_before.json')))


def after():
    new_id = int(STATE.read_text())
    # 浏览器：9013 入队（二部）→ 转组（一部）→ 离队，全部走真实 UI
    row = user_row(9013)
    check('OA15 浏览器入队→转组→离队已落库为停用且保留一部', row is not None and row[:2] == ['9001', '1'], row)
    ui_join = [x for x in audits(user_id=9013, action='JOIN') if str(x.get('reason', '')).startswith('QA-OA15UI')]
    check('OA15 浏览器入队审计记录 9010 操作与前后值', len(ui_join) == 1 and ui_join[0].get('operatorId') == 9010
          and '"deptId":9001,"status":1' in str(ui_join[0].get('beforeValue'))
          and '"deptId":9002,"status":0' in str(ui_join[0].get('afterValue')), ui_join[:1])
    ui_transfer = [x for x in audits(user_id=9013, action='TRANSFER') if str(x.get('reason', '')).startswith('QA-OA15UI')]
    check('OA15 浏览器转组审计记录二部到一部', len(ui_transfer) == 1 and ui_transfer[0].get('operatorId') == 9010
          and '"deptId":9002,"status":0' in str(ui_transfer[0].get('beforeValue'))
          and '"deptId":9001,"status":0' in str(ui_transfer[0].get('afterValue')), ui_transfer[:1])
    ui_leave = [x for x in audits(user_id=9013, action='LEAVE') if str(x.get('reason', '')).startswith('QA-OA15UI')]
    check('OA15 浏览器离队审计记录停用且仍保留一部', len(ui_leave) == 1 and ui_leave[0].get('operatorId') == 9010
          and '"deptId":9001,"status":0' in str(ui_leave[0].get('beforeValue'))
          and '"deptId":9001,"status":1' in str(ui_leave[0].get('afterValue')), ui_leave[:1])
    ids = page_ids(page(9007))
    check('OA15 浏览器离队后一部范围不可见 9013', ok(page(9007)) and 9013 not in ids, ids)

    # 浏览器交接：W-42 待审批任务从 9004 改派到 9002；OA-11a 之后本人撤回，历史仍证明未被代批
    taskid = one("SELECT task_id FROM foray_member_audit WHERE action='HANDOVER' AND reason LIKE 'QA-OA15UI%' ORDER BY id DESC LIMIT 1")
    runtime_assignee = one(f"SELECT ASSIGNEE_ FROM ACT_RU_TASK WHERE ID_='{taskid}'") if taskid else ''
    history_assignee = one(f"SELECT ASSIGNEE_ FROM ACT_HI_TASKINST WHERE ID_='{taskid}'") if taskid else ''
    receiver = runtime_assignee or history_assignee
    check('OA15 浏览器交接后任务归属 9002、未代批', bool(taskid) and receiver == '9002', {'task': taskid, 'runtime': runtime_assignee, 'history': history_assignee})
    a = audits(action='HANDOVER', user_id=9004)
    ui_handover = [x for x in a if str(x.get('reason', '')).startswith('QA-OA15UI') and str(x.get('taskId', '')) == taskid]
    check('OA15 浏览器交接审计对象为原处理人 9004、接收人 9002、操作人 9010',
          len(ui_handover) == 1 and ui_handover[0].get('operatorId') == 9010
          and '"assigneeUserId":9004' in str(ui_handover[0].get('beforeValue'))
          and '"assigneeUserId":9002' in str(ui_handover[0].get('afterValue')), ui_handover[:1])
    check('OA15 浏览器交接后申请仍未被审批', one(
        "SELECT COUNT(*) FROM foray_attendance_request WHERE tenant_id=1 AND user_id=9001 AND reason='QA-OA11a' AND status='APPROVED'") == '0')

    # Cleanup only synthetic rows created by this scenario, restoring fixture baseline.
    sql(f'DELETE FROM system_user_role WHERE user_id={new_id}')
    sql(f'DELETE FROM system_oauth2_access_token WHERE user_id={new_id}')
    sql(f'DELETE FROM system_oauth2_refresh_token WHERE user_id={new_id}')
    sql(f'DELETE FROM system_users WHERE id={new_id}')
    sql("UPDATE system_users SET dept_id=9002 WHERE tenant_id=1 AND id=9012")
    sql("UPDATE system_users SET dept_id=9001, status=1 WHERE tenant_id=1 AND id=9013")
    sql(f"DELETE FROM foray_member_audit WHERE reason LIKE 'QA-OA15%' OR user_id={new_id}")
    check('OA15 清理后合成新账号已移除', one(f'SELECT COUNT(*) FROM system_users WHERE id={new_id}') == '0')
    check('OA15 清理后夹具成员归属恢复', user_row(9012)[:2] == ['9002', '0'] and user_row(9013)[:2] == ['9001', '1'], (user_row(9012), user_row(9013)))
    check('OA15 清理后场景审计已清空', one("SELECT COUNT(*) FROM foray_member_audit WHERE reason LIKE 'QA-OA15%'") == '0')
    ids = page_ids(page(9007))
    check('OA15 清理后 9007 范围恢复（9012 可见、9013 停用不可见）', 9012 in ids and 9013 not in ids, ids)
    sys.exit(bool(save_results('results_oa15_after.json')))


if __name__ == '__main__':
    phase = sys.argv[1]
    if phase == 'before':
        before()
    elif phase == 'after':
        after()
    else:
        raise SystemExit('phase must be before|after')
