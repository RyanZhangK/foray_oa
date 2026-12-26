"""Runs after browser/recovery so the existing fixture totals remain unchanged."""
import sys
import time
from lib import TODAY, check, call, dbvals, ok, one, save_results, tok


def purchase_state():
    # 30001 是本轮新提交的夹具：拒绝后必须仍为已审批，且连幂等占位也不能留下。
    return one("""
        SELECT business_status,
            (SELECT COUNT(*) FROM foray_procurement_purchase WHERE application_id=30001),
            (SELECT COUNT(*) FROM foray_procurement_payment WHERE application_id=30001),
            (SELECT COUNT(*) FROM foray_procurement_fund_ledger WHERE application_id=30001),
            (SELECT COUNT(*) FROM foray_procurement_fund_idempotency
             WHERE operator_id=9005 AND biz_domain='PURCHASE_REGISTER' AND request_key='oa09-denied-30001')
        FROM foray_procurement_application WHERE id=30001 AND start_user_id=9001 AND deleted=0
    """)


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

# OA-09 正向闭环：负责人审批 → 申请人代填实际采购人、登记实付 → 本人关闭归档。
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

# 30001 审批金额 1.50，本次公款实付 1.00；实际采购人不等于登记操作人。
register = '/foray/procurement/purchase/register'
body = dict(applicationId=30001, purchaserUserId=9005, purchaseDate=TODAY.isoformat(),
            actualAmount='1.00', payMethod='PUBLIC', payments=[dict(sourceType='PUBLIC', amount='1.00')])
r = call('POST', register, tok(9005), body=body, idem='oa09-denied-30001')
state = purchase_state()
check('OA09 维护员无权直接登记：403，仍已审批且无批次、支付、流水或幂等占位',
      r.get('code') == 403 and state == '3\t0\t0\t0\t0', (r.get('code'), state))

r = call('POST', register, tok(9001), body=body, idem='oa09-register-30001')
purchase = r.get('data') or {}
state = purchase_state()
registered = check('OA09 申请人登记实付：已审批→已采购(6)，仅一批次、一支付、一流水',
                   ok(r) and purchase.get('actualAmount') == '1.00' and state == '6\t1\t1\t1\t0',
                   (r.get('code'), state))
rows = dbvals("""
    SELECT p.id, pay.id
    FROM foray_procurement_purchase p
    JOIN foray_procurement_payment pay ON pay.purchase_id=p.id AND pay.application_id=p.application_id
    JOIN foray_procurement_fund_ledger l ON l.purchase_id=p.id AND l.payment_id=pay.id AND l.application_id=p.application_id
    WHERE p.application_id=30001 AND p.purchaser_user_id=9005 AND p.status='ACTIVE'
      AND p.approved_amount=1.50 AND p.actual_amount=1.00 AND p.pay_method='PUBLIC'
      AND pay.source_type='PUBLIC' AND pay.payer_user_id IS NULL AND pay.amount=1.00 AND pay.reversed_amount=0
      AND l.biz_type='PAYMENT_REGISTERED' AND l.operator_id=9001 AND l.amount=1.00 AND l.reversed_amount=0
      AND p.tenant_id=1 AND pay.tenant_id=1 AND l.tenant_id=1 AND p.deleted=0 AND pay.deleted=0 AND l.deleted=0
""")
payments = purchase.get('payments') or []
posted = check('OA09 响应与 DB 批次、支付、流水关联一致：9001 代填采购人 9005，公款实付 1.00',
               len(payments) == 1 and rows == [[str(purchase.get('id')), str(payments[0].get('id'))]], rows)

# 关闭接口也允许 3→7，必须先证明 3→6 和真实入账，不能用直接关闭掩盖失败。
if registered and posted:
    r = call('POST', '/foray/procurement/application/close', tok(9001), body=dict(id=30001, reason='QA-关闭归档'))
    state = purchase_state()
    check('OA09 已采购→本人关闭归档(7)，账务保留', ok(r) and state == '7\t1\t1\t1\t0', (r.get('code'), state))
sys.exit(bool(save_results('results_oa09.json')))
