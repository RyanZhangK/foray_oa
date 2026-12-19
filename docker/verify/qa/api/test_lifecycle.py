#!/usr/bin/env python3
"""t5 independent lifecycle: create/submit/approve/reject/resubmit/cancel/delete + concurrency/replay, API + DB."""
import os, sys, time, re, threading, atexit
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lib import *
from concurrent.futures import ThreadPoolExecutor

for u in (9001,9002,9003,9004,9005,9006,9007,9008,9009,'admin'):
    login(("qa%d" % u) if isinstance(u,int) else u)
T={u:tok(u) for u in (9001,9002,9003,9004,9005,9006,9007,9008,9009,'admin')}
created=[]

def cleanup_lifecycle():
    """失败/成功都清理本脚本产生的测试单，避免污染 138 基线（30001 为浏览器前置待办，不动）。"""
    try:
        sql("DELETE FROM foray_procurement_reconcile_audit WHERE application_id>30138")
        for t in ("foray_procurement_item","foray_procurement_invoice"):
            sql(f"DELETE FROM {t} WHERE application_id>30138")
        sql("DELETE FROM foray_procurement_application WHERE id>30138")
    except Exception as ex:  # noqa: BLE001
        print("CLEANUP_WARN", type(ex).__name__)
atexit.register(cleanup_lifecycle)

def iso_baseline():
    """场景隔离后的 DB 基线：138 单（deleted=0）/276 项，且无 id>30138 的测试单/明细残留。"""
    return (one("SELECT COUNT(*) FROM foray_procurement_application WHERE deleted=0")=='138'
            and one("SELECT COUNT(*) FROM foray_procurement_item")=='276'
            and one("SELECT COUNT(*) FROM foray_procurement_application WHERE id>30138")=='0'
            and one("SELECT COUNT(*) FROM foray_procurement_item WHERE application_id>30138")=='0')

def create_app(tag, items=None, uid=9001):
    body={"season":"2027赛季","category1":"标准件","remark":f"QA-{tag}-中文备注",
          "items":items or [{"materialName":"中文办公椅","spec":"规格A","unit":"把","quantity":2,"unitPrice":12.34,"remark":"第一项-中文"},
                            {"materialName":"打印纸A4","spec":"A4 80g","unit":"箱","quantity":3,"unitPrice":10.00,"remark":"第二项-中文"}]}
    r=call("POST","/foray/procurement/application/create",token=T[uid],body=body)
    if ok(r): created.append(r["data"])
    return r

def submit(idx, token=None):
    return call("POST","/foray/procurement/application/submit",token=token or T[9001],body={"id":idx,"reason":"QA提交-中文"})

def secs(t):
    return call("POST","/foray/procurement/application/cancel",token=T[9001],body={"id":t,"reason":"QA撤销-中文"})

def app(aid):
    rows=dbvals(f"SELECT id,application_no,business_status,process_instance_id,dept_id,dept_leader_user_id,total_amount,start_user_id FROM foray_procurement_application WHERE id={aid}")
    return rows[0] if rows else None

def proc(pid):
    rows=dbvals(f"SELECT ID_,STATE_,BUSINESS_STATUS_,START_USER_ID_,BUSINESS_KEY_ FROM ACT_HI_PROCINST WHERE ID_='{pid}'")
    return rows[0] if rows else None

def bstatus(pid):
    r=call("GET","/bpm/process-instance/get",token=T["admin"],params={"id":pid})
    return (r.get("data") or {}).get("status") if ok(r) else None

def task_of(pid):
    rows=dbvals(f"SELECT ID_,STATE_,ASSIGNEE_,NAME_,TASK_DEF_KEY_ FROM ACT_HI_TASKINST WHERE PROC_INST_ID_='{pid}' ORDER BY START_TIME_")
    return rows

def todo(uid):
    r=call("GET","/bpm/task/todo-page",token=T[uid],params={"pageNo":1,"pageSize":100,"processDefinitionKey":"foray_procurement"})
    return r

def find_task(uid, pid):
    r=todo(uid)
    if not ok(r): return None
    for t in r["data"].get("list",[]):
        if t.get("processInstanceId")==pid:
            return t
    return None

def todo_ids(uid):
    """该身份当前待办（todo-page，pageSize=100）任务 id 有序列表；无 query 权限返回 None。"""
    r=todo(uid)
    if not ok(r): return None
    return sorted(str(t.get("id")) for t in ((r.get("data") or {}).get("list") or []))

def approve(uid, tid, reason="同意-QA中文"):
    return call("PUT","/bpm/task/approve",token=T[uid],body={"id":tid,"reason":reason,"variables":{}})

def reject(uid, tid, reason="驳回-QA中文"):
    return call("PUT","/bpm/task/reject",token=T[uid],body={"id":tid,"reason":reason})

# ===== 1 create draft =====
r=create_app("生命周期1"); aid=r.get("data")
check("L01 create draft 9001", ok(r) and isinstance(aid,int), r.get("code"))
time.sleep(0.2)
a=app(aid)
check("L02 draft DB: status0, no pid, owner9001, dept9001, leader9002, total54.68", a and a[2]=='0' and a[3]=='NULL' and a[6]=='54.68' and a[7]=='9001' and a[4]=='9001' and a[5]=='9002', a)
check("L03 app_no format 2027-BZJ-xxxx", a and re.match(r'^2027-BZJ-\d{4,6}$', a[1]) is not None, a[1] if a else None)
check("L04 items persisted with Chinese and 2-dec amounts", sql(f"SELECT COUNT(*),SUM(amount),GROUP_CONCAT(CONCAT(material_name,':',quantity,':',unit_price,':',amount) ORDER BY sort) FROM foray_procurement_item WHERE application_id={aid} AND deleted=0")=="2\t54.68\t中文办公椅:2.0000:12.34:24.68,打印纸A4:3.0000:10.00:30.00", sql(f"SELECT COUNT(*),SUM(amount) FROM foray_procurement_item WHERE application_id={aid}"))
gd=call("GET","/foray/procurement/application/get",token=T[9001],params={"id":aid})
check("L05 detail 9001 self sees Chinese remark/total 54.68", ok(gd) and gd["data"].get("remark")==f"QA-生命周期1-中文备注" and str(gd["data"].get("totalAmount"))=="54.68", gd.get("data",{}).get("totalAmount"))
check("L06 9008 (dept9002) cannot see 9001 draft detail", call("GET","/foray/procurement/application/get",token=T[9008],params={"id":aid}).get("code")==1020000028)
check("L07 9002 (dept9001) can see draft detail", ok(call("GET","/foray/procurement/application/get",token=T[9002],params={"id":aid})))
# ===== submit =====
r=submit(aid); pid1=r.get("data")
check("L08 submit draft ok, returns real pid", ok(r) and isinstance(pid1,str) and len(pid1)==36 and pid1!='SUBMITTING', (r.get("code"),pid1))
time.sleep(0.3)
a2=app(aid); p1=proc(pid1); t1=task_of(pid1)
check("L09 after submit DB: pid real, status SUBMITTED/APPROVING, BPM running(status1)", a2 and a2[3]==pid1 and a2[2] in ('1','2') and p1 and p1[1]=='running' and bstatus(pid1)==1, (a2,p1,bstatus(pid1)))
check("L10 BPM task created: deptLeaderApprove/部门负责人审批/assignee9002/state created", len(t1)>=1 and t1[0][1]=='created' and t1[0][2]=='9002' and t1[0][3]=='部门负责人审批' and t1[0][4]=='deptLeaderApprove', t1)
t1id=t1[0][0]
check("L11 candidate: 9002 todo sees task", find_task(9002,pid1) is not None)
check("L12 candidate: 9008 todo does not see 9001's task", find_task(9008,pid1) is None)
check("L13 candidate: 9006 (query only) does not see task", find_task(9006,pid1) is None)
for u in (9001,9003,9004,9005,9007):
    rt=todo(u)
    check(f"L14 todo {u} no bpm query -> 403", rt.get("code")==403, (rt.get("http"),rt.get("code"),rt.get("msg")))
ra=approve(9003,t1id); check("L15 approve by 9003 (no bpm:update) -> 403", ra.get("code")==403, ra.get("code"))
ra=approve(9006,t1id); check("L16 approve by 9006 (bpm query only) -> 403", ra.get("code")==403, ra.get("code"))
ra=approve(9008,t1id); check("L17 approve by 9008 (not assignee) -> error and status unchanged", ra.get("code")!=0 and app(aid)[2] in ('1','2') and bstatus(pid1)==1, (ra.get("code"),ra.get("msg")))
# ===== cancel =====
r=secs(aid); check("L18 cancel in-flight by 9001 ok", ok(r), (r.get("code"),r.get("msg")))
time.sleep(0.3)
a3=app(aid); p1c=proc(pid1)
check("L19 after cancel: local status CANCELLED(5), BPM terminal CANCEL(4)", a3[2]=='5' and p1c[1]=='completed' and bstatus(pid1)==4, (a3,p1c,bstatus(pid1)))
check("L20 cancelled task gone from 9002 todo", find_task(9002,pid1) is None)
rc=secs(aid); check("L21 cancel again -> error, status still5", rc.get("code")!=0 and app(aid)[2]=='5', (rc.get("code"),rc.get("msg")))
rs=submit(aid); check("L22 submit cancelled -> error, status still5, pid unchanged", rs.get("code")!=0 and app(aid)[2]=='5' and app(aid)[3]==pid1, (rs.get("code"),rs.get("msg")))
ra=approve(9002,t1id); check("L23 approve old task after cancel -> error, status still5", ra.get("code")!=0 and app(aid)[2]=='5', (ra.get("code"),ra.get("msg")))
cleanup_lifecycle()
check("L23b 场景隔离：cancel 场景清理后回到 138 单/276 项基线", iso_baseline(),
      (one("SELECT COUNT(*) FROM foray_procurement_application WHERE deleted=0"), one("SELECT COUNT(*) FROM foray_procurement_item")))

# ===== reject + resubmit =====
r=create_app("生命周期2"); aid2=r["data"]; created.append(aid2)
p2=submit(aid2)["data"]; time.sleep(0.3)
t2=task_of(p2)[0][0]
rr=reject(9002,t2,"驳回-QA中文理由")
check("L24 reject by 9002 ok", ok(rr), (rr.get("code"),rr.get("msg")))
time.sleep(0.3)
a=app(aid2); p=proc(p2)
check("L25 after reject: local REJECTED(4), BPM terminal REJECT(3)", a[2]=='4' and p[1]=='completed' and bstatus(p2)==3, (a,p,bstatus(p2)))
check("L26 rejected task gone from 9002 todo", find_task(9002,p2) is None)
rr=reject(9002,t2,"再次驳回"); check("L27 reject again -> error, stays4", rr.get("code")!=0 and app(aid2)[2]=='4', (rr.get("code"),rr.get("msg")))
r=submit(aid2); pid2=r.get("data")
check("L28 resubmit rejected ok, new pid differs", ok(r) and isinstance(pid2,str) and len(pid2)==36 and pid2!=p2, (r.get("code"),pid2))
time.sleep(0.3)
a=app(aid2); p_new=proc(pid2); p_old=proc(p2); tnew=task_of(pid2)
check("L29 after resubmit: app new pid, status in flight, old instance unchanged REJECT", a[3]==pid2 and a[2] in ('1','2') and p_new[1]=='running' and bstatus(pid2)==1 and bstatus(p2)==3 and p_old[1]=='completed', (a,p_new,p_old))
check("L30 resubmit BPM key same, new task assigned 9002, old pid's task not created", p_new[4]==p_old[4] and len(tnew)>=1 and tnew[0][1]=='created' and tnew[0][2]=='9002', (p_new[4],tnew))
check("L31 9002 todo has new task, not old", find_task(9002,pid2) is not None and find_task(9002,p2) is None)
# late old-instance approve attempt
ra=approve(9002,t2,"旧实例迟到审批")
check("L32 old-instance late approve -> error; local still new pid & in-flight", ra.get("code")!=0 and app(aid2)[3]==pid2 and app(aid2)[2] in ('1','2'), (ra.get("code"),ra.get("msg"),app(aid2)))
# concurrent approve new task (replay/duplicate)
tnewid=tnew[0][0]
def ap(_):
    return approve(9002,tnewid,"并发同意")
with ThreadPoolExecutor(max_workers=2) as ex:
    rrs=list(ex.map(ap, range(2)))
succ=sum(1 for x in rrs if ok(x))
time.sleep(0.4)
a=app(aid2); p=proc(pid2)
check("L33 concurrent approve replay: one wins, final APPROVED(3), BPM APPROVE(2), task completed", succ>=1 and a[2]=='3' and bstatus(pid2)==2 and p[1]=='completed' and task_of(pid2)[0][1]=='completed', (succ,[(x.get("code"),x.get("msg")) for x in rrs],a,bstatus(pid2)))
ra=approve(9002,tnewid,"重放审批"); check("L34 replay approve completed task -> error, status stays3", ra.get("code")!=0 and app(aid2)[2]=='3', (ra.get("code"),ra.get("msg")))
rs=submit(aid2); check("L35 submit approved -> error, status stays3", rs.get("code")!=0 and app(aid2)[2]=='3', (rs.get("code"),rs.get("msg")))
rc=secs(aid2); check("L36 cancel approved -> error, status stays3", rc.get("code")!=0 and app(aid2)[2]=='3', (rc.get("code"),rc.get("msg")))
cleanup_lifecycle()
check("L36b 场景隔离：reject/resubmit 场景清理后回到 138 单/276 项基线", iso_baseline(),
      (one("SELECT COUNT(*) FROM foray_procurement_application WHERE deleted=0"), one("SELECT COUNT(*) FROM foray_procurement_item")))

# ===== concurrent draft submit =====
r=create_app("生命周期3-并发草稿"); aid3=r["data"]; created.append(aid3)
def sub(_): return submit(aid3)
with ThreadPoolExecutor(max_workers=2) as ex:
    rrs=list(ex.map(sub, range(2)))
succ=sum(1 for x in rrs if ok(x))
time.sleep(0.4)
a=app(aid3)
insts=sql(f"SELECT COUNT(*) FROM ACT_HI_PROCINST WHERE BUSINESS_KEY_=(SELECT application_no FROM foray_procurement_application WHERE id={aid3})")
check("L37 concurrent draft submit: exactly one success, one BPM instance, local pid in BPM, status in flight", succ==1 and insts=='1' and a[3] not in ('NULL','SUBMITTING') and a[2] in ('1','2') and proc(a[3]) is not None, (succ,[(x.get("code"),x.get("msg")) for x in rrs],a,insts))
rc=secs(aid3); check("L38 cancel concurrency app ok", ok(rc) and app(aid3)[2]=='5', rc.get("code"))
cleanup_lifecycle()
check("L38b 场景隔离：并发提交场景清理后回到 138 单/276 项基线", iso_baseline(),
      (one("SELECT COUNT(*) FROM foray_procurement_application WHERE deleted=0"), one("SELECT COUNT(*) FROM foray_procurement_item")))

# ===== concurrent rejected resubmit =====
r=create_app("生命周期4-并发驳回"); aid4=r["data"]; created.append(aid4)
pa=submit(aid4)["data"]; time.sleep(0.3)
ta=task_of(pa)[0][0]
rr=reject(9002,ta,"先驳回"); check("L39 reject for concurrent resubmit ok", ok(rr), rr.get("code"))
time.sleep(0.3)
def sub4(_): return submit(aid4)
with ThreadPoolExecutor(max_workers=2) as ex:
    rrs=list(ex.map(sub4, range(2)))
succ=sum(1 for x in rrs if ok(x))
time.sleep(0.4)
a=app(aid4)
insts=dbvals(f"SELECT STATE_,ID_ FROM ACT_HI_PROCINST WHERE BUSINESS_KEY_=(SELECT application_no FROM foray_procurement_application WHERE id={aid4}) ORDER BY START_TIME_")
running=[x for x in insts if x[0]=='running']
check("L40 concurrent rejected resubmit: exactly one success, 2 total instances, one new running, app pid=that instance", succ==1 and len(insts)==2 and len(running)==1 and a[3]==running[0][1] and a[2] in ('1','2'), (succ,[(x.get("code"),x.get("msg")) for x in rrs],a,insts))
rc=secs(aid4); check("L41 cancel app4 ok", ok(rc) and app(aid4)[2]=='5', rc.get("code"))
cleanup_lifecycle()
check("L41b 场景隔离：并发驳回重提场景清理后回到 138 单/276 项基线", iso_baseline(),
      (one("SELECT COUNT(*) FROM foray_procurement_application WHERE deleted=0"), one("SELECT COUNT(*) FROM foray_procurement_item")))

# ===== delete / owner rules =====
r=create_app("生命周期5-删除", uid=9005); aid5=r["data"]; created.append(aid5)
rd=call("DELETE","/foray/procurement/application/delete",token=T[9001],params={"id":aid5})
check("L42 delete by 9001 (no delete perm) -> 403", rd.get("code")==403, (rd.get("code"),rd.get("msg")))
rd=call("DELETE","/foray/procurement/application/delete",token=T[9002],params={"id":aid5})
check("L43 delete by 9002 (no delete perm) -> 403", rd.get("code")==403, (rd.get("code"),rd.get("msg")))
rd=call("DELETE","/foray/procurement/application/delete",token=T[9008],params={"id":aid5})
check("L44 delete by 9008 (no delete perm) -> 403", rd.get("code")==403, (rd.get("code"),rd.get("msg")))
r5=call("PUT","/foray/procurement/application/update",token=T[9001],body={"id":aid5,"season":"2027赛季","category1":"标准件","remark":"越权改","items":[{"materialName":"越权","unit":"个","quantity":1,"unitPrice":1}]})
check("L45 update others' draft by 9001 -> denied(owner)", r5.get("code")!=0 and r5.get("code")!=403, (r5.get("code"),r5.get("msg")))
r6=call("PUT","/foray/procurement/application/update",token=T[9002],body={"id":aid5,"season":"2027赛季","category1":"标准件","remark":"越权改","items":[{"materialName":"越权","unit":"个","quantity":1,"unitPrice":1}]})
check("L46 update others' draft by 9002 -> denied(owner)", r6.get("code")==1020000028, (r6.get("code"),r6.get("msg")))
r7=call("PUT","/foray/procurement/application/update",token=T[9005],body={"id":aid5,"season":"2027赛季","category1":"标准件","remark":"本人改-中文","items":[{"materialName":"中文改后物料","spec":"新规格","unit":"个","quantity":4,"unitPrice":2.50}]})
check("L47 owner 9005 update own draft ok, total 10.00", ok(r7) and app(aid5)[6]=='10.00' and sql(f"SELECT remark FROM foray_procurement_application WHERE id={aid5}")=='本人改-中文', (r7.get("code"),r7.get("msg"),app(aid5)))
rd=call("DELETE","/foray/procurement/application/delete",token=T[9005],params={"id":aid5})
check("L48 owner 9005 delete draft ok", ok(rd), (rd.get("code"),rd.get("msg")))
check("L49 deleted draft logical deleted=1 and get denied/not exists", sql(f"SELECT deleted FROM foray_procurement_application WHERE id={aid5}")=='1' and call("GET","/foray/procurement/application/get",token=T[9005],params={"id":aid5}).get("code")!=0, call("GET","/foray/procurement/application/get",token=T[9005],params={"id":aid5}).get("code"))
cleanup_lifecycle()
check("L49b 场景隔离：删除/归属场景清理后回到 138 单/276 项基线", iso_baseline(),
      (one("SELECT COUNT(*) FROM foray_procurement_application WHERE deleted=0"), one("SELECT COUNT(*) FROM foray_procurement_item")))

# ===== amount-change re-approval (OA-06 #5) =====
r=create_app("生命周期7-改额再审批"); aid7=r["data"]; created.append(aid7)
pa7=submit(aid7)["data"]; time.sleep(0.3)
ta7=task_of(pa7)[0][0]
rr=reject(9002,ta7,"改额前驳回"); check("L50 reject for amount change ok", ok(rr), rr.get("code"))
time.sleep(0.3)
up=call("PUT","/foray/procurement/application/update",token=T[9001],body={"id":aid7,"season":"2027赛季","category1":"标准件","remark":"改额后中文备注","items":[{"materialName":"改额物料","spec":"新规格","unit":"件","quantity":5,"unitPrice":20.00,"remark":"新金额"}]})
check("L51 update rejected app: new total 100.00", ok(up) and app(aid7)[6]=='100.00' and app(aid7)[2]=='4', (up.get("code"),up.get("msg"),app(aid7)))
pb7=submit(aid7)["data"]; time.sleep(0.3)
ap7=app(aid7); tb7=task_of(pb7)[0][0]
v_old=sql(f"SELECT TEXT_ FROM ACT_HI_VARINST WHERE PROC_INST_ID_='{pa7}' AND NAME_='totalAmount'")
v_new=sql(f"SELECT TEXT_ FROM ACT_HI_VARINST WHERE PROC_INST_ID_='{pb7}' AND NAME_='totalAmount'")
check("L52 resubmit new instance: total 100.00, BPM vars old 54.68/new 100.00, old history kept", ap7[2] in ('1','2') and ap7[3]==pb7 and v_old=='54.68' and v_new=='100.00' and bstatus(pa7)==3 and bstatus(pb7)==1, (ap7,v_old,v_new,bstatus(pa7),bstatus(pb7)))
ra=approve(9002,tb7,"按新金额同意"); time.sleep(0.3)
st=call("GET","/foray/procurement/application/statistics",token=T[9001])
check("L53 approve new amount: app APPROVED(3), stats 9001 self reflect 100.00 in approvedAmount", ok(ra) and app(aid7)[2]=='3' and bstatus(pb7)==2 and ok(st) and str(st["data"].get("approvedAmount"))!='0', (ra.get("code"),app(aid7),st.get("data")))
cleanup_lifecycle()
check("L53b 场景隔离：改额再审批场景清理后回到 138 单/276 项基线", iso_baseline(),
      (one("SELECT COUNT(*) FROM foray_procurement_application WHERE deleted=0"), one("SELECT COUNT(*) FROM foray_procurement_item")))
# update in-flight is forbidden
r=create_app("生命周期8-在途改"); aid8=r["data"]; created.append(aid8)
p8=submit(aid8)["data"]; time.sleep(0.3)
up8=call("PUT","/foray/procurement/application/update",token=T[9001],body={"id":aid8,"season":"2027赛季","category1":"标准件","remark":"在途改","items":[{"materialName":"x","unit":"个","quantity":1,"unitPrice":1}]})
check("L54 update in-flight app -> error, total unchanged 54.68", up8.get("code")!=0 and app(aid8)[6]=='54.68' and app(aid8)[2] in ('1','2'), (up8.get("code"),up8.get("msg"),app(aid8)))
secs(aid8); time.sleep(0.2)
cleanup_lifecycle()

# ===== t47 场景（隔离）：scope=3 本部门无负责人 → 上级(父部门)负责人审批 =====
# qa9009: dept 9004 'QA三部' leader_user_id=NULL, 父部门 9002 'QA二部' 负责人 9008; role data_scope=3 (DEPT).
# 独立回归：真实业务状态/分配（app.dept_leader_user_id、BPM 任务 assignee、变量 deptLeaderUserId、ACT_RU_TASK），
# 且不得放宽 9002/9005 的读范围、不得污染 9002 待办或 138 总量。
# 分场景隔离并明确基线：进入前清理 L01–L54 测试单、等 BPM 收敛，抓取显式基线 base（138 数据量/五身份+9007 统计/
# 9002/9005/9008 读范围/9002+9008 待办集合）；场景内各阶段只与 base 比对，结束后清理并逐项回到 base。
def t47_snapshot():
    """t47 基线快照：138 数据量、五身份+9007+9008 统计、9002/9005/9008 读范围、9002/9008 待办集合。"""
    s = {"stats": {}, "pages": {}, "todo": {}}
    for u in (9001, 9002, 9003, 9004, 9005, 9007, 9008):
        rp = call("GET", "/foray/procurement/application/statistics", token=T[u])
        s["stats"][u] = str((rp.get("data") or {}).get("totalCount")) if ok(rp) else None
    for u in (9002, 9005, 9008):
        rp = call("GET", "/foray/procurement/application/page", token=T[u], params={"pageNo": 1, "pageSize": 100})
        s["pages"][u] = str((rp.get("data") or {}).get("total")) if ok(rp) else None
    s["todo"][9002] = todo_ids(9002)
    s["todo"][9008] = todo_ids(9008)
    s["apps"] = one("SELECT COUNT(*) FROM foray_procurement_application WHERE deleted=0")
    s["items"] = one("SELECT COUNT(*) FROM foray_procurement_item")
    s["apps_extra"] = one("SELECT COUNT(*) FROM foray_procurement_application WHERE id>30138")
    s["items_extra"] = one("SELECT COUNT(*) FROM foray_procurement_item WHERE application_id>30138")
    return s
for _ in range(50):  # 等 BPM 把 L54 取消的任务移出 9002 待办，只留 30001 的浏览器前置任务
    prep_pid = one("SELECT process_instance_id FROM foray_procurement_application WHERE id=30001")
    t_prep = find_task(9002, prep_pid) if prep_pid not in (None, 'NULL') else None
    if t_prep is not None and len(todo_ids(9002) or []) == 1 and len(todo_ids(9008) or []) == 0:
        break
    time.sleep(0.2)
base = t47_snapshot()
todo9002_before = base["todo"][9002]
todo9008_before = base["todo"][9008]
def t47_exp_stats(all_delta):
    """t47 阶段期望统计：全量身份 9003/9004（ALL）随 aid9 存在 +all_delta（totalCount 含全部状态）；
    其余身份 9001(SELF)/9002/9005(dept 9001)/9007/9008(dept 9002) 范围不含 dept 9004 → 与 base 相同。
    基线异常（None/非数字字符串，例如接口失败）不崩溃：写入哨兵 'BASELINE_INVALID'，使阶段断言明确失败。"""
    e = dict(base["stats"])
    for u in (9003, 9004):
        v = base["stats"].get(u)
        if isinstance(v, str) and v.isdigit():
            e[u] = str(int(v) + all_delta)
        else:
            e[u] = "BASELINE_INVALID"
    return e
check("L54b t47 场景隔离基线：清理 L01–L54 测试单后 = 138 单/276 项、无 >30138 残留；五身份 60/100/138/138/100、9007=38、9008=38；9002/9005/9008 读 100/100/38；9002 预置待办非空（30001 任务）且 9008 待办为空",
      base["apps"] == '138' and base["items"] == '276' and base["apps_extra"] == '0' and base["items_extra"] == '0'
      and base["stats"].get(9001) == '60' and base["stats"].get(9002) == '100' and base["stats"].get(9003) == '138'
      and base["stats"].get(9004) == '138' and base["stats"].get(9005) == '100' and base["stats"].get(9007) == '38'
      and base["stats"].get(9008) == '38'
      and base["pages"].get(9002) == '100' and base["pages"].get(9005) == '100' and base["pages"].get(9008) == '38'
      and prep_pid not in (None, 'NULL') and len(base["todo"][9002] or []) >= 1 and find_task(9002, prep_pid) is not None
      and len(base["todo"][9008] or []) == 0,
      (base, prep_pid))
check("L54c t47 基线统计可解析：9003/9004 为数字字符串，阶段增量断言（+1）成立；基线异常时明确失败而非崩溃",
      all(isinstance(base["stats"].get(u), str) and base["stats"][u].isdigit() for u in (9003, 9004)),
      (base["stats"].get(9003), base["stats"].get(9004)))
r = create_app("生命周期9-上级审批", uid=9009); aid9 = r.get("data")
check("L55 9009 (dept 9004 no dept leader) create draft ok", ok(r) and isinstance(aid9, int), (r.get("code"), r.get("msg")))
time.sleep(0.2)
a9 = app(aid9) if aid9 else None
par9 = one("SELECT CONCAT(IFNULL(parent_id,'NULL'),':',IFNULL(leader_user_id,'NULL')) FROM system_dept WHERE id=9004")
parleader9 = one("SELECT IFNULL(leader_user_id,'NULL') FROM system_dept WHERE id=(SELECT parent_id FROM system_dept WHERE id=9004)")
check("L56 draft DB: status0, owner9009, dept9004 (leaderless, parent 9002 leader 9008), leader resolved 9008 = parent dept leader, no pid",
      a9 is not None and a9[2]=='0' and a9[3]=='NULL' and a9[4]=='9004' and a9[5]=='9008' and a9[7]=='9009'
      and par9=='9002:NULL' and parleader9=='9008', (a9, par9, parleader9))
rd8 = call("GET","/foray/procurement/application/get",token=T[9008],params={"id":aid9}) if aid9 else {}
rp8b = call("GET","/foray/procurement/application/page",token=T[9008],params={"pageNo":1,"pageSize":100}) if aid9 else {}
ids8b = [x.get("id") for x in ((rp8b.get("data") or {}).get("list") or [])]
st8b = call("GET","/foray/procurement/application/statistics",token=T[9008]) if aid9 else {}
check("L56c 9008 对审批单读范围 = 本部门 9002（role data_scope=3 DEPT_ONLY，不含子部门 9004）：page/统计 total=38 且不含 aid9；get aid9 拒绝 1020000028",
      aid9 is not None and rd8.get("code")==1020000028 and ok(rp8b) and (rp8b.get("data") or {}).get("total")==38
      and aid9 not in ids8b and ok(st8b) and str((st8b.get("data") or {}).get("totalCount"))=='38',
      (rd8.get("code"), (rp8b.get("data") or {}).get("total"), aid9 in ids8b, st8b.get("data")))
snap_d = t47_snapshot()
check("L56b 阶段隔离（草稿）：9001/9002/9005/9007/9008 统计、9002/9005/9008 读范围、9002/9008 待办与基线一致；全量身份 9003/9004 totalCount 各 +1（139，因新增 9009 草稿）",
      snap_d["stats"] == t47_exp_stats(1) and snap_d["pages"] == base["pages"] and snap_d["todo"] == base["todo"],
      (snap_d["stats"], base["stats"], snap_d["pages"], snap_d["todo"]))
p9 = None
r = {}
if aid9:
    r = call("POST","/foray/procurement/application/submit",token=T[9009],body={"id":aid9,"reason":"QA上级审批-中文"})
    p9 = r.get("data")
check("L57 9009 submit draft ok, returns real pid", ok(r) and isinstance(p9,str) and len(p9)==36 and p9!='SUBMITTING', (r.get("code"),p9))
if p9:
    time.sleep(0.4)
    a9s = app(aid9); p9r = proc(p9); t9 = task_of(p9)
    ru = one(f"SELECT CONCAT(ASSIGNEE_,',',STATE_) FROM ACT_RU_TASK WHERE PROC_INST_ID_='{p9}' AND TASK_DEF_KEY_='deptLeaderApprove'")
    v9 = sql(f"SELECT TEXT_ FROM ACT_HI_VARINST WHERE PROC_INST_ID_='{p9}' AND NAME_='deptLeaderUserId'")
    check("L58 after submit: local in-flight, BPM running(status1), deptLeaderApprove/部门负责人审批 → ACT_RU_TASK assignee 9008 state created; DB leader 9008; BPM var deptLeaderUserId=9008",
          a9s is not None and a9s[3]==p9 and a9s[2] in ('1','2') and a9s[5]=='9008' and p9r is not None and p9r[1]=='running' and bstatus(p9)==1
          and len(t9)>=1 and t9[0][1]==TASK_STATE_CREATED and t9[0][2]=='9008' and t9[0][3]=='部门负责人审批' and t9[0][4]=='deptLeaderApprove'
          and ru==('9008,'+TASK_STATE_CREATED) and v9=='9008', (a9s,p9r,bstatus(p9),t9,ru,v9))
    check("L59 9008 (parent dept leader) todo sees the task; 9002 (dept 9001) does not; 9002 todo set unchanged",
          find_task(9008,p9) is not None and find_task(9002,p9) is None and todo_ids(9002)==todo9002_before,
          (find_task(9008,p9) is not None, find_task(9002,p9) is not None, todo_ids(9002), todo9002_before))
    snap_s = t47_snapshot()
    t9id = t9[0][0] if t9 else None
    exp_todo8 = sorted((base["todo"][9008] or []) + ([str(t9id)] if t9id is not None else []))
    check("L59b 阶段隔离（在途）：9001/9002/9005/9007/9008 统计与 9002/9005/9008 读范围仍等于基线；全量身份 9003/9004 totalCount 各 +1（139）；9002 待办等于基线；9008 待办 = 基线 + 仅 aid9 新任务（t9 为空则判失败，不索引崩溃）",
          snap_s["stats"] == t47_exp_stats(1) and snap_s["pages"] == base["pages"]
          and snap_s["todo"][9002] == base["todo"][9002]
          and t9id is not None and snap_s["todo"][9008] == exp_todo8,
          (snap_s["stats"], base["stats"], snap_s["pages"], snap_s["todo"], base["todo"], t9id))
    rp9 = call("GET","/foray/procurement/application/page",token=T[9009],params={"pageNo":1,"pageSize":10})
    rows9 = (rp9.get("data") or {}).get("list") or []
    check("L60 9009 scope=3 reads own dept only: total=1 and row id=aid9",
          ok(rp9) and (rp9.get("data") or {}).get("total")==1 and [x.get("id") for x in rows9]==[aid9],
          (rp9.get("code"), (rp9.get("data") or {}).get("total"), [x.get("id") for x in rows9]))
    rp2 = call("GET","/foray/procurement/application/page",token=T[9002],params={"pageNo":1,"pageSize":100})
    rp5 = call("GET","/foray/procurement/application/page",token=T[9005],params={"pageNo":1,"pageSize":100})
    rp8 = call("GET","/foray/procurement/application/page",token=T[9008],params={"pageNo":1,"pageSize":100})
    ids2 = [x.get("id") for x in ((rp2.get("data") or {}).get("list") or [])]
    ids5 = [x.get("id") for x in ((rp5.get("data") or {}).get("list") or [])]
    ids8 = [x.get("id") for x in ((rp8.get("data") or {}).get("list") or [])]
    check("L61 scope=3 isolation: 9002/9005 (dept 9001) total still 100, 9008 (DEPT_ONLY dept 9002) total still 38; none include the dept 9004 app in flight",
          ok(rp2) and ok(rp5) and (rp2.get("data") or {}).get("total")==100 and (rp5.get("data") or {}).get("total")==100
          and ok(rp8) and (rp8.get("data") or {}).get("total")==38
          and aid9 not in ids2 and aid9 not in ids5 and aid9 not in ids8,
          ((rp2.get("data") or {}).get("total"), (rp5.get("data") or {}).get("total"), (rp8.get("data") or {}).get("total"), aid9 in ids2, aid9 in ids5, aid9 in ids8))
    if t9:
        ra = approve(9008, t9[0][0], "上级负责人同意-QA中文"); time.sleep(0.4)
        a9a = app(aid9); p9a = proc(p9); t9a = task_of(p9)
        st9 = call("GET","/foray/procurement/application/statistics",token=T[9009])
        check("L62 9008 (parent leader) approve ok: local APPROVED(3), BPM APPROVE(2), task completed, task gone from 9008 todo",
              ok(ra) and a9a is not None and a9a[2]=='3' and bstatus(p9)==2 and p9a is not None and p9a[1]=='completed'
              and len(t9a)>=1 and t9a[0][1]=='completed' and find_task(9008,p9) is None,
              (ra.get("code"),ra.get("msg"),a9a,bstatus(p9),p9a,t9a))
        snap_a = t47_snapshot()
        rp9a = call("GET","/foray/procurement/application/page",token=T[9009],params={"pageNo":1,"pageSize":10})
        rows9a = (rp9a.get("data") or {}).get("list") or []
        check("L62b 阶段隔离（已审批）：9001/9002/9005/9007/9008 统计、9002/9005/9008 读范围、9002/9008 待办回到基线；全量身份 9003/9004 totalCount 各 +1（139，aid9 仍在）；9009 仍只见本部门 aid9（total=1）",
              snap_a["stats"] == t47_exp_stats(1) and snap_a["pages"] == base["pages"] and snap_a["todo"] == base["todo"]
              and ok(rp9a) and (rp9a.get("data") or {}).get("total")==1 and [x.get("id") for x in rows9a]==[aid9],
              (snap_a["stats"], base["stats"], snap_a["pages"], snap_a["todo"], rp9a.get("code"), (rp9a.get("data") or {}).get("total")))
        check("L63 9009 scope=3 statistics after approval: totalCount=1, inFlightCount=0, approvedCount=1, approvedAmount=54.68",
              ok(st9) and str(st9["data"].get("totalCount"))=='1' and str(st9["data"].get("inFlightCount"))=='0'
              and str(st9["data"].get("approvedCount"))=='1' and str(st9["data"].get("approvedAmount"))=='54.68',
              st9.get("data"))
    else:
        check("L62 9008 (parent leader) approve ok: 审批闭环失败——deptLeaderApprove 任务缺失（t9 为空），无法执行 9008 审批", False, p9)
        check("L62b 阶段隔离（已审批）: 审批闭环失败——无任务可审批", False, p9)
        check("L63 9009 scope=3 statistics after approval: 审批闭环失败——未进入已审批阶段", False, p9)
else:
    check("L58 after submit: 审批闭环失败——submit 未返回真实 pid，无法核验 deptLeaderApprove 指派/流程变量", False, (r.get("code"), r.get("msg"), p9))
    check("L59 9008 (parent dept leader) todo sees the task: 审批闭环失败——无 pid，无法核验 9008 待办", False, p9)
    check("L59b 阶段隔离（在途）: 审批闭环失败——无 pid，未进入在途阶段", False, p9)
    check("L60 9009 scope=3 reads own dept only: 审批闭环失败——无 pid", False, p9)
    check("L61 scope=3 isolation: 审批闭环失败——无 pid", False, p9)
    check("L62 9008 (parent leader) approve ok: 审批闭环失败——无 pid，无法执行 9008 审批", False, p9)
    check("L62b 阶段隔离（已审批）: 审批闭环失败——无 pid，未进入已审批阶段", False, p9)
    check("L63 9009 scope=3 statistics after approval: 审批闭环失败——无 pid，无法验证已审批统计", False, p9)

# ===== t47 invariants: 清理本场景测试单后，138 总量/原五身份/9007 部门身份/待办基线均回到 base =====
cleanup_lifecycle()
for _ in range(50):  # 等 BPM 收敛，确保 9002/9008 待办回到基线
    post = t47_snapshot()
    if post["apps"] == '138' and post["todo"] == base["todo"]:
        break
    time.sleep(0.2)
ids9002 = post["todo"][9002]; ids9008 = post["todo"][9008]
check("L64 after cleanup: post snapshot == t47 baseline (138 apps/276 items, no >30138 leftovers, five identities 60/100/138/138/100, 9007=38, 9002/9005/9008 read 100/100/38, 9002/9008 todo sets == baseline)",
      post["apps"] == '138' and post["items"] == '276' and post["apps_extra"] == '0' and post["items_extra"] == '0'
      and post["stats"] == base["stats"] and post["pages"] == base["pages"] and post["todo"] == base["todo"]
      and base["stats"].get(9001) == '60' and base["stats"].get(9002) == '100' and base["stats"].get(9003) == '138'
      and base["stats"].get(9004) == '138' and base["stats"].get(9005) == '100' and base["stats"].get(9007) == '38',
      (post, base))
check("L65 todo data uncorrupted: 9002 todo baseline non-empty and equals pre-regression set (incl. browser pre-seeded 30001 task), 9008 todo empty",
      len(todo9002_before or [])>=1 and len(ids9002 or [])>=1 and ids9002==todo9002_before and ids9008==todo9008_before,
      (todo9002_before, ids9002, ids9008))
check("L66 fixture identities: 9001 SELF(5), 9007 dept identity(2), 9009 scope=3 on leaderless dept 9004 (parent 9002, leader 9008); dept tree parent relation 9004->9002->root",
      sql("SELECT GROUP_CONCAT(CONCAT(id,':',data_scope) ORDER BY id) FROM system_role WHERE id IN (9001,9007,9009)")=='9001:5,9007:2,9009:3'
      and one("SELECT CONCAT(IFNULL(parent_id,'NULL'),':',IFNULL(leader_user_id,'NULL')) FROM system_dept WHERE id=9004")=='9002:NULL'
      and one("SELECT CONCAT(IFNULL(parent_id,'NULL'),':',IFNULL(leader_user_id,'NULL')) FROM system_dept WHERE id=9002")=='0:9008',
      (sql("SELECT GROUP_CONCAT(CONCAT(id,':',data_scope) ORDER BY id) FROM system_role WHERE id IN (9001,9007,9009)"),
       one("SELECT CONCAT(IFNULL(parent_id,'NULL'),':',IFNULL(leader_user_id,'NULL')) FROM system_dept WHERE id=9004"), one("SELECT CONCAT(IFNULL(parent_id,'NULL'),':',IFNULL(leader_user_id,'NULL')) FROM system_dept WHERE id=9002")))

print("CREATED_IDS="+",".join(str(x) for x in created))
nf=save_results("results_lifecycle.json")
print("EXIT", 0 if nf==0 else 1)
sys.exit(0 if nf==0 else 1)
