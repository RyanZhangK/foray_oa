"""Runs after browser/recovery so the existing fixture totals remain unchanged."""
import sys
import time
from lib import check, call, ok, one, save_results, tok


def box(uid, path):
    r = call('GET', '/bpm/' + path, tok(uid), params=dict(pageNo=1, pageSize=100))
    check(f'qa{uid} {path} 个人分页成功', ok(r), r.get('code'))
    rows = r['data']['list']
    check(f'{path} 唯一行', len({x['id'] for x in rows}) == len(rows), len(rows))
    return rows


key = one('SELECT application_no FROM foray_procurement_application WHERE id=30001')
tasks = box(9002, 'task/todo-page')
selected = [x for x in tasks if x['processInstance'].get('businessKey') == key]
check('采购 30001 DB 业务键与待办流程定义', len(selected) == 1 and selected[0]['processInstance']['processDefinitionKey'] == 'foray_procurement')
t = selected[0]
pid = t['processInstanceId']
box(9002, 'task/done-page')
box(9002, 'process-instance/my-page')
params = dict(processInstanceId=pid)
path = '/bpm/task/list-by-process-instance-id'
r = call('GET', path, tok(9006), params=params)
check('qa9006 未参与猜实例拒绝', r.get('code') == 403, r.get('code'))
r = call('PUT', '/bpm/task/copy', tok(9002), body=dict(id=t['id'], copyUserIds=[9006], reason='QA'))
check('qa9002 抄送给只读身份', ok(r), r.get('code'))
check('qa9006 抄送箱可见', any(x['processInstanceId'] == pid for x in box(9006, 'process-instance/copy/page')))
r = call('GET', path, tok(9006), params=params)
check('抄送后可读历史', ok(r) and any(x['id'] == t['id'] for x in r['data']), r.get('code'))
r = call('PUT', '/bpm/task/approve', tok(9006), body=dict(id=t['id'], reason='QA'))
check('抄送不可代批且任务仍在原处理人箱中', r.get('code') == 403 and t['id'] in [x['id'] for x in box(9002, 'task/todo-page')], r.get('code'))

# OA-09 正向闭环：负责人审批 → 维护员采购登记 → 本人关闭归档。
r = call('PUT', '/bpm/task/approve', tok(9002), body=dict(id=t['id'], reason='QA'))
check('OA09 部门负责人审批通过', ok(r), r.get('code'))
approved = False
status = None
for _ in range(60):
    time.sleep(1)
    status = one(f"SELECT business_status FROM foray_procurement_application WHERE id=30001")
    if status == '3':
        approved = True
        break
check('OA09 30001 审批后本地状态=已审批(3)', approved and status == '3', status)
ended = one(f"SELECT COUNT(*) FROM ACT_HI_PROCINST WHERE ID_='{pid}' AND END_TIME_ IS NOT NULL")
check('OA09 审批后流程实例结束', ended == '1', ended)

r = call('POST', '/foray/procurement/application/purchase', tok(9005), body=dict(id=30001, reason='QA-采购登记'))
check('OA09 已审批→维护员采购登记(6)', ok(r) and one("SELECT business_status FROM foray_procurement_application WHERE id=30001") == '6', (r.get('code'), one("SELECT business_status FROM foray_procurement_application WHERE id=30001")))

r = call('POST', '/foray/procurement/application/close', tok(9001), body=dict(id=30001, reason='QA-关闭归档'))
check('OA09 已采购→本人关闭归档(7)', ok(r) and one("SELECT business_status FROM foray_procurement_application WHERE id=30001") == '7', (r.get('code'), one("SELECT business_status FROM foray_procurement_application WHERE id=30001")))
sys.exit(bool(save_results('results_oa09.json')))
