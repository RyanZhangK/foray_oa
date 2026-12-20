"""OA-18 分类站内信、深链白名单、事务事件箱、失败重试与权限边界。

所有业务写入走真实接口；SQL 只用于隔离断言、构造故障/跨租户边界和清理合成数据。
"""
import os
import sys
import time
from pathlib import Path

from lib import BASE, DB_HOST, DB_NAME, EVIDENCE, call, check, dbvals, ok, one, save_results, sql, tok

ROOT = '/system/notify-message/'
NOTICE = '/system/notice/'
STATE = Path(EVIDENCE) / '.oa18-notice'
EVENT_PREFIX = 'notice-publish:'
ADMIN = tok(1)
MEMBER = tok(9001)

if not (os.getenv('GITHUB_ACTIONS') == 'true' and BASE == 'http://127.0.0.1:48080/admin-api'
        and DB_HOST == '127.0.0.1' and DB_NAME == 'foray_oa'
        and os.environ.get('PROJECT') in {f"foray-qa-{os.environ.get('GITHUB_RUN_ID')}-{os.environ.get('GITHUB_RUN_ATTEMPT')}",
                                          f"foray-verify-{os.environ.get('GITHUB_RUN_ID')}-{os.environ.get('GITHUB_RUN_ATTEMPT')}"}):
    raise SystemExit('isolated Actions project required')


def create_notice(**kwargs):
    body = dict(title='QA-OA18', content='QA-OA18', type=2, status=0, important=False,
                pinned=False, fileIds=[])
    body.update(kwargs)
    r = call('POST', NOTICE + 'create', ADMIN, body=body)
    check('OA18 管理员创建公告', ok(r) and r.get('data'), (r.get('code'), r.get('msg')))
    return int(r['data'])


def event_rows(nid):
    return dbvals(f"SELECT id,user_id,status,attempts,COALESCE(last_error,''),"
                  f"COALESCE(CAST(next_retry_at AS CHAR),'') FROM foray_notify_event "
                  f"WHERE tenant_id=1 AND event_key='{EVENT_PREFIX}{int(nid)}' ORDER BY id")


def wait_sent(nid, expected, timeout=20):
    deadline = time.time() + timeout
    rows = event_rows(nid)
    while time.time() < deadline:
        rows = event_rows(nid)
        if len(rows) == expected and all(row[2] == 'SENT' for row in rows):
            return rows
        time.sleep(0.35)
    return rows


def my_page(uid, **params):
    p = dict(pageNo=1, pageSize=100)
    p.update(params)
    return call('GET', ROOT + 'my-page', tok(uid), params=p)


def list_of(r):
    return (r.get('data') or {}).get('list') or []


def find_by_id(rows, mid):
    return next((x for x in rows if int(x.get('id', 0)) == int(mid)), None)


def cleanup_notice(nid):
    key = f'{EVENT_PREFIX}{int(nid)}'
    sql(f"DELETE FROM system_notify_message WHERE tenant_id=1 AND event_key='{key}'")
    sql(f"DELETE FROM foray_notify_event WHERE tenant_id=1 AND event_key='{key}'")
    sql(f"DELETE FROM oa_notice_receipt WHERE tenant_id=1 AND notice_id={int(nid)}")
    sql(f"DELETE FROM oa_notice_file WHERE tenant_id=1 AND notice_id={int(nid)}")
    sql(f"DELETE FROM oa_notice_policy WHERE tenant_id=1 AND notice_id={int(nid)}")
    sql(f"DELETE FROM system_notice WHERE tenant_id=1 AND id={int(nid)}")


def before():
    active_ids = [int(row[0]) for row in dbvals(
        "SELECT id FROM system_users WHERE tenant_id=1 AND status=0 AND deleted=0 ORDER BY id")]
    active = len(active_ids)
    check('OA18 夹具存在在职成员（含发布者 admin 1）', active > 2 and 1 in active_ids and 9001 in active_ids, active)

    draft = create_notice(title='QA-OA18草稿', status=1)
    check('OA18 草稿不登记发布事件', one(
        f"SELECT COUNT(*) FROM foray_notify_event WHERE tenant_id=1 AND event_key='{EVENT_PREFIX}{draft}'") == '0')

    future = create_notice(title='QA-OA18未来', publishAt='2099-01-01 00:00:00')
    frows = event_rows(future)
    check('OA18 未来公告事件按在职成员逐人登记且到期前不投递',
          len(frows) == active and all(x[2] == 'PENDING' and x[5] != '' for x in frows), (len(frows), active))
    check('OA18 未来公告没有站内信', one(
        f"SELECT COUNT(*) FROM system_notify_message WHERE tenant_id=1 AND event_key='{EVENT_PREFIX}{future}'") == '0')

    nid = create_notice()
    STATE.write_text(str(nid))
    rows = wait_sent(nid, active)
    recipients = [int(x[1]) for x in rows]
    check('OA18 发布公告覆盖全部在职成员且一人一条事件（含发布者、排除停用 9013）',
          len(rows) == active and set(recipients) == set(active_ids), (len(rows), active, recipients[:5]))
    check('OA18 发布者本人收到事件', one(
        f"SELECT COUNT(*) FROM foray_notify_event WHERE tenant_id=1 AND event_key='{EVENT_PREFIX}{nid}' AND user_id=1") == '1')
    check('OA18 停用成员 9013 不收事件', one(
        f"SELECT COUNT(*) FROM foray_notify_event WHERE tenant_id=1 AND event_key='{EVENT_PREFIX}{nid}' AND user_id=9013") == '0')
    check('OA18 每事件都有一条站内信且无遗漏',
          one(f"SELECT COUNT(*) FROM foray_notify_event e LEFT JOIN system_notify_message m "
              f"ON m.tenant_id=e.tenant_id AND m.event_key=e.event_key AND m.user_id=e.user_id "
              f"WHERE e.tenant_id=1 AND e.event_key='{EVENT_PREFIX}{nid}' AND m.id IS NULL") == '0')
    check('OA18 公告站内信分类/深链/收件人一致',
          one(f"SELECT COUNT(*) FROM system_notify_message WHERE tenant_id=1 AND event_key='{EVENT_PREFIX}{nid}' "
              f"AND category='NOTICE' AND business_type='NOTICE' AND business_id='{nid}' AND user_type=2") == str(active))
    check('OA18 事件与消息均为一人一份且无重复收件人',
          one(f"SELECT COUNT(*) FROM (SELECT user_id FROM foray_notify_event WHERE tenant_id=1 "
              f"AND event_key='{EVENT_PREFIX}{nid}' GROUP BY user_id HAVING COUNT(*)>1) t") == '0')

    # 公告编辑再次触发发布：唯一键保持一人一条，不重复打扰
    r = call('PUT', NOTICE + 'update', ADMIN, body=dict(
        id=nid, title='QA-OA18', content='QA-OA18', type=2, status=0, important=True,
        pinned=False, fileIds=[]))
    check('OA18 已发布公告可再次保存', ok(r), r.get('code'))
    check('OA18 重复发布不新增事件/不新增站内信',
          len(event_rows(nid)) == active and one(
              f"SELECT COUNT(*) FROM system_notify_message WHERE tenant_id=1 AND event_key='{EVENT_PREFIX}{nid}'") == str(active),
          (len(event_rows(nid)), active))

    # 本人的分类筛选与深链
    r = my_page(9001, category='NOTICE')
    rows9001 = list_of(r)
    msg = next((x for x in rows9001 if x.get('businessId') == str(nid) and x.get('businessType') == 'NOTICE'), None)
    check('OA18 本人分页可按分类筛出公告并带白名单深链',
          ok(r) and msg is not None and msg.get('category') == 'NOTICE'
          and msg.get('templateContent') == '公告：QA-OA18' and msg.get('readStatus') is False, msg)
    check('OA18 分类筛选只返回所请求分类',
          ok(r) and bool(rows9001) and all(x.get('category') == 'NOTICE' for x in rows9001),
          [(x.get('id'), x.get('category')) for x in rows9001[:10]])
    check('OA18 本人分类筛选非法值被拒绝', call('GET', ROOT + 'my-page', MEMBER,
                                                 params={'category': 'BOGUS'}).get('code') == 400)
    r1 = my_page(1, category='NOTICE')
    rows1 = list_of(r1)
    check('OA18 发布者本人站内信包含该公告', ok(r1) and any(
        x.get('businessId') == str(nid) and x.get('templateContent') == '公告：QA-OA18' for x in rows1))

    # TODO：BPM 待办事件按任务归属生成，businessId=流程实例
    todo = dbvals("SELECT content,business_id FROM foray_notify_event WHERE tenant_id=1 AND user_id=9002 "
                  "AND category='TODO' AND business_type='PROCESS_INSTANCE' AND status='SENT' ORDER BY id DESC LIMIT 1")
    check('OA18 存在 BPM 待办事件', bool(todo) and todo[0][1] != '', todo[:1])
    if todo:
        r = my_page(9002, category='TODO')
        todo_msgs = list_of(r)
        todo_msg = next((x for x in todo_msgs if x.get('templateContent') == todo[0][0]), None)
        check('OA18 待办分类可见且深链为流程实例',
              ok(r) and todo_msg is not None and todo_msg.get('businessType') == 'PROCESS_INSTANCE'
              and todo_msg.get('businessId') == todo[0][1]
              and all(x.get('category') == 'TODO' for x in todo_msgs), todo_msg)
    # REMINDER：流程通过/驳回结果只提醒发起人
    rem = dbvals("SELECT content,business_id FROM foray_notify_event WHERE tenant_id=1 AND user_id=9001 "
                 "AND category='REMINDER' AND business_type='PROCESS_INSTANCE' AND status='SENT' ORDER BY id DESC LIMIT 1")
    check('OA18 存在 BPM 流程结果提醒事件', bool(rem) and rem[0][1] != '', rem[:1])
    if rem:
        r = my_page(9001, category='REMINDER')
        rem_msgs = list_of(r)
        rem_msg = next((x for x in rem_msgs if x.get('templateContent') == rem[0][0]), None)
        check('OA18 提醒分类可见且深链为流程实例',
              ok(r) and rem_msg is not None and rem_msg.get('businessType') == 'PROCESS_INSTANCE'
              and rem_msg.get('businessId') == rem[0][1]
              and all(x.get('category') == 'REMINDER' for x in rem_msgs), rem_msg)

    # 读取时二次清洗：库里被人工写坏的非白名单深链不得外传
    mid = int(msg['id'])
    sql(f"UPDATE system_notify_message SET business_id='0' WHERE id={mid}")
    r = my_page(9001, category='NOTICE')
    badrow = find_by_id(list_of(r), mid)
    check('OA18 非白名单深链读取时置空且不报错',
          ok(r) and badrow is not None and badrow.get('businessType') is None and badrow.get('businessId') is None, badrow)
    sql(f"UPDATE system_notify_message SET business_id='{nid}' WHERE id={mid}")
    r = my_page(9001, category='NOTICE')
    restored_row = find_by_id(list_of(r), mid)
    check('OA18 合法深链恢复展示', ok(r) and restored_row is not None
          and restored_row.get('businessType') == 'NOTICE' and restored_row.get('businessId') == str(nid), restored_row)

    # 跨租户同 event_key 允许存在，但本租户读/重放都不得越界
    t2msg = t2evt = None
    try:
        sql("INSERT INTO system_notify_message (user_id,user_type,template_id,template_code,template_type,"
            "template_nickname,template_content,template_params,read_status,creator,create_time,updater,update_time,"
            "deleted,tenant_id,category,business_type,business_id,event_key) VALUES "
            "(9001,2,0,'qa','2','QA','QA-OA18跨租户','{}',b'0','qa',NOW(),'qa',NOW(),b'0',2,'NOTICE','NOTICE',"
            f"'{nid}','{EVENT_PREFIX}{nid}')")
        t2msg = one("SELECT id FROM system_notify_message WHERE tenant_id=2 AND template_content='QA-OA18跨租户' ORDER BY id DESC LIMIT 1")
        r = my_page(9001, category='NOTICE')
        rows = list_of(r)
        check('OA18 跨租户同 event_key 站内信不可见', ok(r) and all(
            x.get('templateContent') != 'QA-OA18跨租户' for x in rows))
        sql("INSERT INTO foray_notify_event (tenant_id,event_key,user_id,user_type,category,business_type,business_id,"
            "content,status,attempts,next_retry_at,last_error,creator,create_time,updater,update_time,deleted) VALUES "
            f"(2,'{EVENT_PREFIX}{nid}',9001,2,'NOTICE','NOTICE','{nid}','QA-OA18跨租户事件','FAILED',4,NOW(),'qa',"
            "'qa',NOW(),'qa',NOW(),b'0')")
        t2evt = one("SELECT id FROM foray_notify_event WHERE tenant_id=2 AND event_key='%s' AND user_id=9001" % f'{EVENT_PREFIX}{nid}')
        r = call('POST', ROOT + 'replay-events', ADMIN, params={'ids': str(t2evt)})
        check('OA18 重放不能跨租户操作他租户事件', ok(r) and r.get('data') == 0
              and one(f"SELECT status FROM foray_notify_event WHERE id={t2evt}") == 'FAILED', (r.get('code'), r.get('data')))
    finally:
        if t2evt:
            sql(f"DELETE FROM foray_notify_event WHERE id={int(t2evt)}")
        if t2msg:
            sql(f"DELETE FROM system_notify_message WHERE id={int(t2msg)}")

    # 权限边界：只有显式拥有 system:notify-message:update（菜单 2408）的角色可重放，admin 走权限服务
    evt = dbvals(f"SELECT id,attempts FROM foray_notify_event WHERE tenant_id=1 AND event_key='{EVENT_PREFIX}{nid}' "
                 f"AND user_id=9001")[0]
    evt_id, evt_attempts = int(evt[0]), int(evt[1])
    for uid in (9001, 9002, 9010):
        r = call('POST', ROOT + 'replay-events', tok(uid), params={'ids': str(evt_id)})
        check(f'OA18 无重放权限用户 {uid} 被拒绝', r.get('code') == 403 and not ok(r), r.get('code'))
    check('OA18 角色菜单 2408 仅自动授予租户管理员角色',
          one("SELECT COUNT(*) FROM system_role_menu rm JOIN system_menu m ON m.id=rm.menu_id "
              "WHERE rm.menu_id=2408 AND rm.deleted=0 AND m.permission='system:notify-message:update'") == one(
              "SELECT COUNT(*) FROM system_role r WHERE r.code='tenant_admin' AND r.deleted=b'0'") and
          one("SELECT COUNT(*) FROM system_role_menu rm JOIN system_role r ON r.id=rm.role_id "
              "WHERE rm.menu_id=2408 AND rm.deleted=0 AND r.code<>'tenant_admin'") == '0')

    # 已读只读本人：他人令牌请求成功但不改行；本人重复已读幂等；不产生公告确认，也不改变待办/流程
    def msg_state(mid_):
        return dbvals(f"SELECT CAST(read_status AS UNSIGNED),COALESCE(CAST(read_time AS CHAR),'') "
                      f"FROM system_notify_message WHERE id={int(mid_)}")[0]

    check('OA18 新公告站内信初始未读', msg_state(mid)[0] == '0', msg_state(mid))
    req_row = dbvals("SELECT id,process_instance_id FROM foray_attendance_request WHERE user_id=9001 "
                     "AND reason='QA-OA11a' AND status='PENDING' ORDER BY id DESC LIMIT 1")
    req_id = int(req_row[0][0]) if req_row else None
    pid = req_row[0][1] if req_row else None
    tasks_before = one(f"SELECT COUNT(*) FROM ACT_RU_TASK WHERE PROC_INST_ID_='{pid}'") if pid else None
    r = call('PUT', ROOT + 'update-read', tok(9002), params={'ids': str(mid)})
    check('OA18 他人请求成功但只改本人：9002 不能标记 9001 的消息',
          ok(r) and msg_state(mid)[0] == '0', (r.get('code'), msg_state(mid)))
    r = call('PUT', ROOT + 'update-read', MEMBER, params={'ids': str(mid)})
    st1 = msg_state(mid)
    check('OA18 本人可标记自己的站内信为已读', ok(r) and st1[0] == '1' and st1[1] != '', (r.get('code'), st1))
    time.sleep(1.1)
    r = call('PUT', ROOT + 'update-read', MEMBER, params={'ids': str(mid)})
    st2 = msg_state(mid)
    check('OA18 重复已读幂等且不改 read_time', ok(r) and st2[0] == '1' and st2[1] == st1[1], (st1, st2))
    r = my_page(9001, category='NOTICE', readStatus='false')
    unread = list_of(r)
    check('OA18 已读后未读筛选不再返回它', ok(r) and not any(int(x['id']) == mid for x in unread))
    r = my_page(9001, category='NOTICE', readStatus='true')
    read = list_of(r)
    check('OA18 已读筛选可见它', ok(r) and any(int(x['id']) == mid for x in read))
    check('OA18 消息已读不写入公告回执/确认', one(
        f"SELECT COUNT(*) FROM oa_notice_receipt WHERE tenant_id=1 AND notice_id={nid} AND user_id=9001") == '0')
    req_status = one(f"SELECT status FROM foray_attendance_request WHERE id={req_id}") if req_id is not None else None
    check('OA18 消息已读不推进假勤申请状态', req_id is not None and req_status == 'PENDING',
          (req_id, req_status))
    tasks_after = one(f"SELECT COUNT(*) FROM ACT_RU_TASK WHERE PROC_INST_ID_='{pid}'") if pid else None
    check('OA18 消息已读不关掉本人审批待办', pid is not None and tasks_after == tasks_before,
          (pid, tasks_before, tasks_after))

    # 已发送事件重放：幂等返回 0，不新增站内信
    r = call('POST', ROOT + 'replay-events', ADMIN, params={'ids': str(evt_id)})
    check('OA18 SENT 事件重放返回 0 且状态/消息不变',
          ok(r) and r.get('data') == 0 and one(f"SELECT status FROM foray_notify_event WHERE id={evt_id}") == 'SENT'
          and one(f"SELECT COUNT(*) FROM system_notify_message WHERE event_key='{EVENT_PREFIX}{nid}' AND user_id=9001") == '1',
          (r.get('code'), r.get('data')))

    # 故障后重放：事件 FAILED/DEAD → 立即投递一次，唯一键保证不重复
    sql(f"UPDATE foray_notify_event SET status='FAILED',attempts=4,next_retry_at=NOW(),last_error='QA-OA18 forced failure' "
        f"WHERE id={evt_id}")
    r = call('POST', ROOT + 'replay-events', ADMIN, params={'ids': str(evt_id)})
    ev = dbvals(f"SELECT status,attempts,COALESCE(last_error,''),COALESCE(CAST(sent_time AS CHAR),'') FROM foray_notify_event WHERE id={evt_id}")[0]
    check('OA18 FAILED 事件显式重放成功：attempts 归零后计 1、清错误、消息仍唯一',
          ok(r) and r.get('data') == 1 and ev[0] == 'SENT' and ev[1] == '1' and ev[2] == '' and ev[3] != ''
          and one(f"SELECT COUNT(*) FROM system_notify_message WHERE tenant_id=1 AND event_key='{EVENT_PREFIX}{nid}' AND user_id=9001") == '1',
          (r.get('data'), ev))
    sql(f"UPDATE foray_notify_event SET status='DEAD',attempts=5,next_retry_at=NULL,last_error='QA-OA18 dead' WHERE id={evt_id}")
    r = call('POST', ROOT + 'replay-events', ADMIN)
    ev = dbvals(f"SELECT status,attempts,COALESCE(last_error,'') FROM foray_notify_event WHERE id={evt_id}")[0]
    check('OA18 不传 ids 重放本租户 DEAD 事件并恢复 SENT',
          ok(r) and int(r.get('data') or 0) >= 1 and ev[0] == 'SENT' and ev[1] == '1' and ev[2] == ''
          and one(f"SELECT COUNT(*) FROM system_notify_message WHERE event_key='{EVENT_PREFIX}{nid}' AND user_id=9001") == '1',
          (r.get('code'), r.get('data'), ev))

    # F4: archived draft re-published must not register events (archived is JDBC BOOLEAN).
    archived_draft = create_notice(title='QA-OA18-F4归档草稿', status=1)
    r = call('POST', NOTICE + 'archive', ADMIN, body=dict(id=archived_draft))
    check('OA18 F4 归档草稿成功', ok(r), (r.get('code'), r.get('msg')))
    r = call('PUT', NOTICE + 'update', ADMIN, body=dict(
        id=archived_draft, title='QA-OA18-F4归档草稿', content='QA-OA18', type=2, status=0,
        important=False, pinned=False, fileIds=[]))
    check('OA18 F4 归档草稿重新发布不登记事件/不投递', ok(r) and one(
        f"SELECT COUNT(*) FROM foray_notify_event WHERE tenant_id=1 AND event_key='{EVENT_PREFIX}{archived_draft}'") == '0'
        and one(f"SELECT COUNT(*) FROM system_notify_message WHERE tenant_id=1 AND event_key='{EVENT_PREFIX}{archived_draft}'") == '0',
        (r.get('code'), r.get('msg')))

    # F4: an archived future notice must never deliver, even when its event becomes due.
    r = call('POST', NOTICE + 'archive', ADMIN, body=dict(id=future))
    check('OA18 F4 归档未来公告成功', ok(r), (r.get('code'), r.get('msg')))
    archived_rows = event_rows(future)
    check('OA18 F4 归档时未来公告无已发送事件/站内信',
          all(x[2] != 'SENT' for x in archived_rows) and one(
              f"SELECT COUNT(*) FROM system_notify_message WHERE tenant_id=1 AND event_key='{EVENT_PREFIX}{future}'") == '0',
          (len(archived_rows), [x[2] for x in archived_rows[:5]]))
    sql(f"UPDATE foray_notify_event SET next_retry_at=NOW() WHERE tenant_id=1 AND event_key='{EVENT_PREFIX}{future}'")
    control_at = one("SELECT DATE_FORMAT(NOW() + INTERVAL 5 SECOND, '%Y-%m-%d %H:%i:%s')")
    control = create_notice(title='QA-OA18-F4对照', publishAt=control_at)
    rows_ctrl = wait_sent(control, active, timeout=170)
    check('OA18 F4 未归档对照未来公告到期投递（证明调度窗口已运行）',
          len(rows_ctrl) == active and all(x[2] == 'SENT' for x in rows_ctrl), (len(rows_ctrl), active))
    check('OA18 F4 已归档未来公告到期后仍不投递',
          one(f"SELECT COUNT(*) FROM system_notify_message WHERE tenant_id=1 AND event_key='{EVENT_PREFIX}{future}'") == '0'
          and one(f"SELECT COUNT(*) FROM foray_notify_event WHERE tenant_id=1 AND event_key='{EVENT_PREFIX}{future}' AND status='SENT'") == '0')

    # 恢复初始状态并清掉隔离边界用到的草稿/未来公告
    cleanup_notice(draft)
    cleanup_notice(future)
    cleanup_notice(archived_draft)
    cleanup_notice(control)
    check('OA18 F4 清理对照公告事件/站内信', one(
        f"SELECT COUNT(*) FROM system_notice WHERE tenant_id=1 AND id={control}") == '0')
    check('OA18 清理草稿与未来公告事件/站内信', one(
        f"SELECT COUNT(*) FROM system_notice WHERE tenant_id=1 AND id IN ({draft},{future})") == '0')

    # 浏览器阶段由 9001 在页面上点「标为已读」并走深链打开公告：先把前半段断言用过的消息恢复未读。
    sql(f"UPDATE system_notify_message SET read_status=0, read_time=NULL WHERE id={mid}")
    check('OA18 为浏览器点击已读保留 9001 公告消息未读', tuple(msg_state(mid)) == ('0', ''), msg_state(mid))
    sys.exit(bool(save_results('results_oa18_before.json')))


def after():
    nid = int(STATE.read_text())
    msg_state = dbvals(f"SELECT CAST(read_status AS UNSIGNED),COALESCE(CAST(read_time AS CHAR),'') "
                       f"FROM system_notify_message WHERE tenant_id=1 AND event_key='{EVENT_PREFIX}{nid}' AND user_id=9001")[0]
    check('OA18 浏览器点击已读后站内信已标记已读', msg_state[0] == '1' and msg_state[1] != '', msg_state)
    rec = dbvals(f"SELECT CAST((read_time IS NOT NULL) AS UNSIGNED),CAST((confirm_time IS NOT NULL) AS UNSIGNED) "
                 f"FROM oa_notice_receipt WHERE tenant_id=1 AND notice_id={nid} AND user_id=9001")
    check('OA18 消息已读不代替公告确认：回执仅已读、无确认时间',
          bool(rec) and rec[0][0] == '1' and rec[0][1] == '0', rec)
    check('OA18 浏览器深链打开公告后仍只有一条已读回执', one(
        f"SELECT COUNT(*) FROM oa_notice_receipt WHERE tenant_id=1 AND notice_id={nid} AND user_id=9001") == '1')
    cleanup_notice(nid)
    if STATE.exists():
        STATE.unlink()
    check('OA18 清理后公告、事件、站内信、回执全部移除',
          one(f"SELECT COUNT(*) FROM system_notice WHERE id={nid}") == '0'
          and one(f"SELECT COUNT(*) FROM foray_notify_event WHERE event_key='{EVENT_PREFIX}{nid}'") == '0'
          and one(f"SELECT COUNT(*) FROM system_notify_message WHERE event_key='{EVENT_PREFIX}{nid}'") == '0'
          and one(f"SELECT COUNT(*) FROM oa_notice_receipt WHERE notice_id={nid}") == '0')
    sys.exit(bool(save_results('results_oa18_after.json')))


if __name__ == '__main__':
    phase = sys.argv[1]
    if phase == 'before':
        before()
    elif phase == 'after':
        after()
    else:
        raise SystemExit('phase must be before|after')
