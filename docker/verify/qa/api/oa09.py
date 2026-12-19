"""Runs after browser/recovery so the existing fixture totals remain unchanged."""
import sys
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
sys.exit(bool(save_results('results_oa09.json')))
