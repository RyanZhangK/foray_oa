#!/usr/bin/env python3
"""t5 independent reconcile: repair/placeholder/orphan/ambiguous/conflict/unknown/dryRun/idempotent/bounded/perms."""
import os, sys, time, re, json, atexit
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lib import *

for u in (9001,9002,9006,'admin'):
    login(("qa%d" % u) if isinstance(u,int) else u)
T={u:tok(u) for u in (9001,9002,9006,'admin')}

def cleanup_test_apps():
    # 30001 is the pre-browser fixture draft promoted to a real qa9002 todo (not a test app):
    # keep it and its items for the browser phase, but the bounded actual scan may legitimately
    # repair it (1->2) and write an audit row; remove only that QA-generated audit so the
    # post-test baseline stays "138 apps / 0 audits" and the pre-browser todo remains intact.
    sql("DELETE FROM foray_procurement_reconcile_audit WHERE application_id>30138 OR application_id=30001")
    for t in ("foray_procurement_item","foray_procurement_invoice"):
        sql(f"DELETE FROM {t} WHERE application_id>30138")
    sql("DELETE FROM foray_procurement_application WHERE id>30138")

atexit.register(cleanup_test_apps)
cleanup_test_apps()

def create_app(tag, uid=9001):
    body={"season":"2027赛季","category1":"标准件","remark":f"QA-{tag}-中文备注",
          "items":[{"materialName":"中文办公椅","spec":"规格A","unit":"把","quantity":2,"unitPrice":12.34,"remark":"第一项-中文"},
                   {"materialName":"打印纸A4","spec":"A4 80g","unit":"箱","quantity":3,"unitPrice":10.00,"remark":"第二项-中文"}]}
    r=call("POST","/foray/procurement/application/create",token=T[uid],body=body)
    return r

def submit(idx, token=None):
    return call("POST","/foray/procurement/application/submit",token=token or T[9001],body={"id":idx,"reason":"QA提交-中文"})
def cancel(idx, token=None):
    return call("POST","/foray/procurement/application/cancel",token=token or T[9001],body={"id":idx,"reason":"QA撤销-中文"})
def bstatus(pid):
    r=call("GET","/bpm/process-instance/get",token=T["admin"],params={"id":pid})
    return (r.get("data") or {}).get("status") if ok(r) else None
def task_ru(pid):
    rows=dbvals(f"SELECT ID_ FROM ACT_RU_TASK WHERE PROC_INST_ID_='{pid}' AND STATE_='{TASK_STATE_CREATED}'")
    return rows[0][0] if rows else None
def approve(pid):
    tid=task_ru(pid); assert tid, "no task for "+pid
    return call("PUT","/bpm/task/approve",token=T[9002],body={"id":tid,"reason":"同意-QA中文","variables":{}})
def reject(pid):
    tid=task_ru(pid); assert tid, "no task for "+pid
    return call("PUT","/bpm/task/reject",token=T[9002],body={"id":tid,"reason":"驳回-QA中文"})
def app(aid):
    rows=dbvals(f"SELECT id,application_no,business_status,IFNULL(process_instance_id,'NULL'),total_amount,start_user_id FROM foray_procurement_application WHERE id={aid}")
    return rows[0] if rows else None
def audit_count(aid=None):
    w=f" WHERE application_id={aid}" if aid else ""
    return int(one(f"SELECT COUNT(*) FROM foray_procurement_reconcile_audit{w}"))
def rec(body, token=None, uid=9006):
    return call("POST","/foray/procurement/application/reconcile",token=token or T[uid],body=body)
def inst_count(bk):
    return int(one(f"SELECT COUNT(*) FROM ACT_HI_PROCINST WHERE BUSINESS_KEY_='{bk}'"))
def cancelled_apps():
    return one("SELECT COUNT(*) FROM foray_procurement_application WHERE id>30138")

# ---- R1 permission matrix ----
for u in (9001,9002,9003,9004,9005,9007,9008):
    login("qa%d"%u); T[u]=tok(u)
    r=rec({"dryRun":True},T[u])
    check(f"R01 reconcile by {u} -> 403", r.get("code")==403, (r.get("http"),r.get("code"),r.get("msg")))
r=rec({"id":99999999,"dryRun":True},T[9006]); check("R02 missing id -> 1020000001", r.get("code")==1020000001 and "不存在" in r.get("msg",""), (r.get("code"),r.get("msg")))

# ---- R2 in-flight running: dryRun then repair then unchanged ----
aid=create_app("对账R2").get("data"); pid=submit(aid).get("data"); time.sleep(0.2)
check("R03 R2 submitted status1 + BPM running", app(aid)[2]=='1' and bstatus(pid)==1, app(aid))
a0=audit_count(aid); b0=inst_count(app(aid)[1])
r=rec({"id":aid,"dryRun":True}); it=(r.get("data") or {}).get("items",[{}])[0]
check("R04 dryRun in-flight -> REPAIRED 1->2, no DB write, no audit, BPM status1", ok(r) and it.get("result")=="REPAIRED" and it.get("fromStatus")==1 and it.get("toStatus")==2 and it.get("bpmStatus")==1 and it.get("bpmProcessInstanceId")==pid and app(aid)[2]=='1' and audit_count(aid)==a0 and bstatus(pid)==1, (it, app(aid), audit_count(aid)))
r=rec({"id":aid}); it=(r.get("data") or {}).get("items",[{}])[0]
check("R05 actual in-flight -> REPAIRED, local2, pid same, audit+1 with old pid", ok(r) and it.get("result")=="REPAIRED" and app(aid)[2]=='2' and app(aid)[3]==pid and audit_count(aid)==a0+1 and inst_count(app(aid)[1])==b0, (it, app(aid), audit_count(aid)))
row=dbvals(f"SELECT from_status,to_status,result,bpm_process_instance_id,process_instance_id FROM foray_procurement_reconcile_audit WHERE application_id={aid}")
check("R06 audit row records 1->2 REPAIRED and bpm pid; no new BPM instance", len(row)==1 and row[0]==['1','2','REPAIRED',pid,pid] and inst_count(app(aid)[1])==b0, row)
r=rec({"id":aid}); it=(r.get("data") or {}).get("items",[{}])[0]
check("R07 replay -> UNCHANGED, repaired0, audit unchanged, status2", ok(r) and it.get("result")=="UNCHANGED" and r["data"].get("repaired")==0 and audit_count(aid)==a0+1 and app(aid)[2]=='2', (it, r["data"], audit_count(aid)))

# ---- R3 terminal approve lost event ----
aid3=create_app("对账R3").get("data"); pid3=submit(aid3).get("data"); time.sleep(0.2); approve(pid3); time.sleep(0.2)
check("R08 R3 approved: local3/BPM2", app(aid3)[2]=='3' and bstatus(pid3)==2, (app(aid3),bstatus(pid3)))
sql(f"UPDATE foray_procurement_application SET business_status=1 WHERE id={aid3}")
a0=audit_count(aid3)
r=rec({"id":aid3,"dryRun":True}); it=(r.get("data") or {}).get("items",[{}])[0]
check("R09 dryRun lost approve -> REPAIRED 1->3, stays1, no audit", ok(r) and it.get("result")=="REPAIRED" and it.get("fromStatus")==1 and it.get("toStatus")==3 and app(aid3)[2]=='1' and audit_count(aid3)==a0, (it,app(aid3)))
r=rec({"id":aid3}); it=(r.get("data") or {}).get("items",[{}])[0]
check("R10 actual lost approve -> REPAIRED 1->3, local3, BPM2, audit+1", ok(r) and it.get("result")=="REPAIRED" and app(aid3)[2]=='3' and bstatus(pid3)==2 and audit_count(aid3)==a0+1, (it,app(aid3),bstatus(pid3)))
r=rec({"id":aid3}); check("R11 replay lost approve -> UNCHANGED, audit same", ok(r) and r["data"]["repaired"]==0 and app(aid3)[2]=='3' and audit_count(aid3)==a0+1, r["data"])

# ---- R4 terminal reject lost ----
aid4=create_app("对账R4").get("data"); pid4=submit(aid4).get("data"); time.sleep(0.2); reject(pid4); time.sleep(0.2)
check("R12 R4 rejected: local4/BPM3", app(aid4)[2]=='4' and bstatus(pid4)==3, (app(aid4),bstatus(pid4)))
sql(f"UPDATE foray_procurement_application SET business_status=1 WHERE id={aid4}")
a0=audit_count(aid4)
r=rec({"id":aid4}); it=(r.get("data") or {}).get("items",[{}])[0]
check("R13 lost reject -> REPAIRED 1->4, local4, audit+1", ok(r) and it.get("result")=="REPAIRED" and it.get("fromStatus")==1 and it.get("toStatus")==4 and app(aid4)[2]=='4' and audit_count(aid4)==a0+1, (it,app(aid4)))
r=rec({"id":aid4}); check("R14 replay reject -> UNCHANGED", ok(r) and r["data"]["repaired"]==0 and app(aid4)[2]=='4' and audit_count(aid4)==a0+1, r["data"])

# ---- R5 terminal cancel lost ----
aid5=create_app("对账R5").get("data"); pid5=submit(aid5).get("data"); time.sleep(0.2); cancel(aid5); time.sleep(0.2)
check("R15 R5 cancelled: local5/BPM4", app(aid5)[2]=='5' and bstatus(pid5)==4, (app(aid5),bstatus(pid5)))
sql(f"UPDATE foray_procurement_application SET business_status=1 WHERE id={aid5}")
a0=audit_count(aid5)
r=rec({"id":aid5}); it=(r.get("data") or {}).get("items",[{}])[0]
check("R16 lost cancel -> REPAIRED 1->5, local5, audit+1", ok(r) and it.get("result")=="REPAIRED" and it.get("fromStatus")==1 and it.get("toStatus")==5 and app(aid5)[2]=='5' and audit_count(aid5)==a0+1, (it,app(aid5)))
r=rec({"id":aid5}); check("R17 replay cancel -> UNCHANGED", ok(r) and r["data"]["repaired"]==0 and app(aid5)[2]=='5' and audit_count(aid5)==a0+1, r["data"])

# ---- R6 placeholder with running BPM ----
aid6=create_app("对账R6").get("data"); pid6=submit(aid6).get("data"); time.sleep(0.2); bk6=app(aid6)[1]
sql(f"UPDATE foray_procurement_application SET process_instance_id='SUBMITTING' WHERE id={aid6}")
a0=audit_count(aid6); i0=inst_count(bk6)
r=rec({"id":aid6,"dryRun":True}); it=(r.get("data") or {}).get("items",[{}])[0]
check("R18 placeholder dryRun -> REPAIRED to2, stays SUBMITTING, no audit, no new instance", ok(r) and it.get("result")=="REPAIRED" and it.get("toStatus")==2 and it.get("bpmProcessInstanceId")==pid6 and app(aid6)[3]=='SUBMITTING' and app(aid6)[2]=='1' and audit_count(aid6)==a0 and inst_count(bk6)==i0, (it,app(aid6)))
r=rec({"id":aid6}); it=(r.get("data") or {}).get("items",[{}])[0]
check("R19 placeholder actual -> REPAIRED, pid filled, status2, audit+1, BPM running", ok(r) and it.get("result")=="REPAIRED" and it.get("fromStatus")==1 and it.get("toStatus")==2 and it.get("bpmProcessInstanceId")==pid6 and app(aid6)[3]==pid6 and app(aid6)[2]=='2' and audit_count(aid6)==a0+1 and inst_count(bk6)==i0 and bstatus(pid6)==1, (it,app(aid6),audit_count(aid6)))
row=dbvals(f"SELECT from_status,to_status,result,process_instance_id,bpm_process_instance_id FROM foray_procurement_reconcile_audit WHERE application_id={aid6}")
check("R20 placeholder audit row 1->2 with bpm pid (old placeholder recorded)", len(row)==1 and row[0]==['1','2','REPAIRED','SUBMITTING',pid6], row)
r=rec({"id":aid6}); it=(r.get("data") or {}).get("items",[{}])[0]
check("R21 placeholder replay -> UNCHANGED, repaired0, app2", ok(r) and it.get("result")=="UNCHANGED" and r["data"]["repaired"]==0 and app(aid6)[2]=='2', it)

# ---- R7 placeholder no BPM instance -> UNKNOWN no rollback ----
aid7=create_app("对账R7").get("data"); bk7=app(aid7)[1]
sql(f"UPDATE foray_procurement_application SET business_status=1, process_instance_id='SUBMITTING' WHERE id={aid7}")
a0=audit_count(aid7)
r=rec({"id":aid7}); it=(r.get("data") or {}).get("items",[{}])[0]
check("R22 placeholder no BPM -> UNKNOWN, stays status1/SUBMITTING, no audit", ok(r) and it.get("result")=="UNKNOWN" and app(aid7)[2]=='1' and app(aid7)[3]=='SUBMITTING' and audit_count(aid7)==a0 and inst_count(bk7)==0, (it,app(aid7)))

# ---- R8 placeholder ambiguous multiple terminal instances ----
aid8=create_app("对账R8").get("data"); pid8a=submit(aid8).get("data"); time.sleep(0.2); reject(pid8a); time.sleep(0.2)
r=submit(aid8); pid8b=r.get("data"); time.sleep(0.2); approve(pid8b); time.sleep(0.2)
bk8=app(aid8)[1]; a0=audit_count(aid8)
check("R23 R8 two terminal instances, local3", inst_count(bk8)==2 and app(aid8)[2]=='3' and bstatus(pid8a)==3 and bstatus(pid8b)==2, (inst_count(bk8),app(aid8)))
sql(f"UPDATE foray_procurement_application SET business_status=1, process_instance_id='SUBMITTING' WHERE id={aid8}")
r=rec({"id":aid8}); it=(r.get("data") or {}).get("items",[{}])[0]
check("R24 placeholder multiple terminal -> AMBIGUOUS, no write, no audit, 2 instances", ok(r) and it.get("result")=="AMBIGUOUS" and app(aid8)[2]=='1' and app(aid8)[3]=='SUBMITTING' and audit_count(aid8)==a0 and inst_count(bk8)==2, (it,app(aid8)))
sql(f"UPDATE foray_procurement_application SET business_status=3, process_instance_id='{pid8b}' WHERE id={aid8}")

# ---- R9 metadata mismatch -> AMBIGUOUS ----
aid9a=create_app("对账R9a").get("data"); pida=submit(aid9a).get("data"); time.sleep(0.2)
aid9b=create_app("对账R9b").get("data"); pidb=submit(aid9b).get("data"); time.sleep(0.2)
a0=audit_count(aid9a)
sql(f"UPDATE foray_procurement_application SET process_instance_id='{pidb}' WHERE id={aid9a}")
r=rec({"id":aid9a}); it=(r.get("data") or {}).get("items",[{}])[0]
check("R25 mismatched pid -> AMBIGUOUS, no write, audit unchanged, other app untouched", ok(r) and it.get("result")=="AMBIGUOUS" and app(aid9a)[3]==pidb and app(aid9a)[2]=='1' and audit_count(aid9a)==a0 and app(aid9b)[2]=='1' and app(aid9b)[3]==pidb, (it,app(aid9a),app(aid9b)))
sql(f"UPDATE foray_procurement_application SET process_instance_id='{pida}' WHERE id={aid9a}")

# ---- R10 orphan active instance ----
aid10a=create_app("对账R10a").get("data"); pid10a=submit(aid10a).get("data"); time.sleep(0.2)
a0=audit_count(aid10a)
sql(f"UPDATE foray_procurement_application SET business_status=0, process_instance_id=NULL WHERE id={aid10a}")
r=rec({"id":aid10a}); it=(r.get("data") or {}).get("items",[{}])[0]
check("R26 draft local + running BPM -> ORPHAN, no attach, BPM still running, no audit", ok(r) and it.get("result")=="ORPHAN_BPM_INSTANCE" and app(aid10a)[2]=='0' and app(aid10a)[3]=='NULL' and bstatus(pid10a)==1 and audit_count(aid10a)==a0, (it,app(aid10a)))
sql(f"UPDATE foray_procurement_application SET business_status=1, process_instance_id='{pid10a}' WHERE id={aid10a}")
cancel(aid10a); time.sleep(0.2)
aid10b=create_app("对账R10b").get("data"); pid10b=submit(aid10b).get("data"); time.sleep(0.2); approve(pid10b); time.sleep(0.2)
a0=audit_count(aid10b)
sql(f"UPDATE foray_procurement_application SET business_status=0, process_instance_id=NULL WHERE id={aid10b}")
r=rec({"id":aid10b}); it=(r.get("data") or {}).get("items",[{}])[0]
check("R27 draft local + approved BPM -> ORPHAN, no attach, BPM stays approved, no audit", ok(r) and it.get("result")=="ORPHAN_BPM_INSTANCE" and app(aid10b)[2]=='0' and app(aid10b)[3]=='NULL' and bstatus(pid10b)==2 and audit_count(aid10b)==a0, (it,app(aid10b)))
sql(f"UPDATE foray_procurement_application SET business_status=3, process_instance_id='{pid10b}' WHERE id={aid10b}")

# ---- R11 conflict terminal mismatch ----
aid11a=create_app("对账R11a").get("data"); pid11a=submit(aid11a).get("data"); time.sleep(0.2); reject(pid11a); time.sleep(0.2)
a0=audit_count(aid11a)
sql(f"UPDATE foray_procurement_application SET business_status=7 WHERE id={aid11a}")
r=rec({"id":aid11a}); it=(r.get("data") or {}).get("items",[{}])[0]
check("R28 local CLOSED7 vs BPM REJECT -> CONFLICT, stays7, no audit", ok(r) and it.get("result")=="CONFLICT" and app(aid11a)[2]=='7' and audit_count(aid11a)==a0, (it,app(aid11a)))
sql(f"UPDATE foray_procurement_application SET business_status=4 WHERE id={aid11a}")
aid11b=create_app("对账R11b").get("data"); pid11b=submit(aid11b).get("data"); time.sleep(0.2); cancel(aid11b); time.sleep(0.2)
a0=audit_count(aid11b)
sql(f"UPDATE foray_procurement_application SET business_status=4 WHERE id={aid11b}")
r=rec({"id":aid11b}); it=(r.get("data") or {}).get("items",[{}])[0]
check("R29 local REJECTED4 vs BPM CANCEL -> CONFLICT, stays4, audit unchanged", ok(r) and it.get("result")=="CONFLICT" and app(aid11b)[2]=='4' and audit_count(aid11b)==a0, (it,app(aid11b)))
sql(f"UPDATE foray_procurement_application SET business_status=5 WHERE id={aid11b}")

# ---- R12 unknown: missing pid / blank pid / id missing ----
aid12=create_app("对账R12").get("data"); pid12=submit(aid12).get("data"); time.sleep(0.2)
a0=audit_count(aid12)
sql(f"UPDATE foray_procurement_application SET process_instance_id='QA-NO-SUCH-PID' WHERE id={aid12}")
r=rec({"id":aid12}); it=(r.get("data") or {}).get("items",[{}])[0]
check("R30 in-flight unknown pid -> UNKNOWN, no write, audit unchanged", ok(r) and it.get("result")=="UNKNOWN" and app(aid12)[3]=='QA-NO-SUCH-PID' and app(aid12)[2]=='1' and audit_count(aid12)==a0, (it,app(aid12)))
sql(f"UPDATE foray_procurement_application SET process_instance_id='{pid12}' WHERE id={aid12}")
aid13=create_app("对账R13").get("data")
sql(f"UPDATE foray_procurement_application SET business_status=1, process_instance_id=NULL WHERE id={aid13}")
a0=audit_count(aid13)
r=rec({"id":aid13}); it=(r.get("data") or {}).get("items",[{}])[0]
check("R31 in-flight blank pid -> UNKNOWN, stays1/null, audit unchanged", ok(r) and it.get("result")=="UNKNOWN" and app(aid13)[2]=='1' and app(aid13)[3]=='NULL' and audit_count(aid13)==a0, (it,app(aid13)))

# ---- R13 bounded scan with synthetic >200 candidates ----
cancel(aid12); time.sleep(0.2)
CAND="SELECT COUNT(*) FROM foray_procurement_application WHERE deleted=0 AND (business_status IN (1,2) OR (business_status IN (0,4,5) AND process_instance_id IS NOT NULL))"
pre=int(one(CAND))
vals=[]
for i in range(220):
    n=390000+i+1
    vals.append(f"({n},'QA-SCAN-{i+1}','2027赛季','标准件',0.00,1,'qa-missing-scan-{i+1}',9001,9001,9002,'qa',NOW(),'qa',NOW(),0,0)")
sql("INSERT INTO foray_procurement_application(id,application_no,season,category1,total_amount,business_status,process_instance_id,start_user_id,dept_id,dept_leader_user_id,creator,create_time,updater,update_time,deleted,tenant_id) VALUES "+",".join(vals))
cand=int(one(CAND))
a_all=int(one("SELECT COUNT(*) FROM foray_procurement_reconcile_audit"))
other=f"SELECT COUNT(*),SUM(business_status),SUM(IFNULL(process_instance_id,'')) FROM foray_procurement_application WHERE id NOT IN ({aid9a},{aid9b})"
snap=sql(other)
SYN_RANGE="SELECT COUNT(*),SUM(business_status),SUM(IFNULL(process_instance_id,'')) FROM foray_procurement_application WHERE id BETWEEN 390001 AND 390220"
AUDIT_SYN="SELECT COUNT(*) FROM foray_procurement_reconcile_audit WHERE application_id BETWEEN 390001 AND 390220"
syn_before=sql(SYN_RANGE)
# 200 candidates are bounded-scanned. Pre-existing candidates (fixtures status 1/2 with NULL pid,
# earlier test apps, the new qa9002 todo app) are legitimately UNKNOWN/unchanged/repaired; only the
# synthetic rows beyond the 200 are guaranteed untouched. Do not assume the 200 are all synthetic.
pre30001 = app(30001)
pid30001 = pre30001[3] if pre30001 else None
a30001_before = audit_count(30001)
task30001_rows = [row[0] for row in dbvals("SELECT CONCAT(ID_,',',PROC_INST_ID_,',',ASSIGNEE_,',',STATE_) FROM ACT_RU_TASK WHERE PROC_INST_ID_='%s' ORDER BY ID_" % pid30001)] if pid30001 not in (None,'NULL','SUBMITTING') else []
task30001_row = task30001_rows[0] if len(task30001_rows)==1 else None
check("R32a pre-browser todo 30001 baseline before bounded scans: in-flight fixture with real pid, exactly one ACT_RU_TASK assignee=9002 state=created, no audit",
      pre30001 is not None and pre30001[2] in ('1','2') and pid30001 not in (None,'NULL','SUBMITTING') and a30001_before == 0
      and task30001_row is not None and task30001_row.endswith(',%s,9002,%s' % (pid30001,TASK_STATE_CREATED)),
      (pre30001, a30001_before, task30001_row))
r=rec({"dryRun":True}); d=r.get("data") or {}; items=d.get("items",[])
syn=[it for it in items if it.get("id",0)>=390001]
check("R32 bounded dryRun: checked=200, remaining=cand-200, synthetic-in-scan all UNKNOWN, pre-candidates included, no write/audit, synthetic rows untouched",
      ok(r) and d.get("checked")==200 and d.get("remaining")==cand-200 and len(items)==200 and len(syn)>0 and len(syn)<220 and all(x.get("result")=="UNKNOWN" for x in syn) and d.get("unknown")==len([x for x in items if x.get("result")=="UNKNOWN"]) and app(aid9a)[2]=='1' and app(aid9b)[2]=='1' and audit_count()==a_all and snap==sql(other) and syn_before==sql(SYN_RANGE) and int(one(AUDIT_SYN))==0,
      (d.get("checked"),d.get("remaining"),d.get("repaired"),d.get("unchanged"),d.get("unknown"),d.get("conflicts"),len(syn),cand,pre))
r=rec({"dryRun":False}); d2=r.get("data") or {}; items2=d2.get("items",[])
syn2=[it for it in items2 if it.get("id",0)>=390001]
# Capture the pre-browser todo's actual post-scan state and audit BEFORE cleanup. If the bounded
# actual scan legitimately repaired 30001 (status1+real pid -> 2) there must be exactly one audit
# row with matching from/to/result; otherwise status/pid stay and audit stays 0. Cleanup later
# removes only that QA audit; it must not be used to hide an unverified repair.
it30001 = next((x for x in items2 if x.get("id") == 30001), None)
res30001 = it30001.get("result") if it30001 else "NOT_SCANNED"
post30001 = app(30001)
a30001_after = audit_count(30001)
if res30001 == "REPAIRED":
    audit30001 = sql("SELECT CONCAT(from_status,',',to_status,',',result,',',IFNULL(bpm_process_instance_id,'')) FROM foray_procurement_reconcile_audit WHERE application_id=30001 AND deleted=0 ORDER BY id DESC LIMIT 1")
    e30001 = post30001 is not None and post30001[2] == '2' and post30001[3] == pid30001 and a30001_after == 1 and audit30001 == "%s,2,REPAIRED,%s" % (pre30001[2], pid30001)
elif res30001 in ("UNCHANGED", "UNKNOWN", "NOT_SCANNED", "AMBIGUOUS", "ORPHAN_BPM_INSTANCE", "CONFLICT"):
    audit30001 = ""
    e30001 = post30001 == pre30001 and post30001[3] == pid30001 and a30001_after == 0
else:
    audit30001 = ""
    e30001 = False
check("R33a pre-browser todo 30001 pre-cleanup evidence: result=%s status %s->%s pid_same=%s audit=%d (expected audit row only for REPAIRED)" % (res30001, pre30001[2], post30001[2] if post30001 else '?', bool(post30001 and post30001[3]==pid30001), a30001_after),
      e30001, {"result": res30001, "before": pre30001, "after": post30001, "audit_count": a30001_after, "audit_row": audit30001, "pid": pid30001})
check("R33 bounded actual: checked=200, remaining=cand-200, synthetic-in-scan all UNKNOWN; only pre-candidates may be repaired; synthetic/beyond-scan rows and their audits untouched",
      ok(r) and d2.get("checked")==200 and d2.get("remaining")==cand-200 and len(items2)==200 and len(syn2)>0 and len(syn2)<220 and all(x.get("result")=="UNKNOWN" for x in syn2) and d2.get("unknown")==len([x for x in items2 if x.get("result")=="UNKNOWN"]) and app(aid9a)[2]=='1' and app(aid9b)[2]=='1' and syn_before==sql(SYN_RANGE) and int(one(AUDIT_SYN))==0 and audit_count()>=a_all,
      (d2.get("checked"),d2.get("remaining"),d2.get("repaired"),d2.get("unchanged"),d2.get("unknown"),d2.get("conflicts"),len(syn2),cand,audit_count(),pre))
sql("DELETE FROM foray_procurement_application WHERE id BETWEEN 390001 AND 390220")
check("R34 synthetic scan rows cleaned", one("SELECT COUNT(*) FROM foray_procurement_application WHERE id BETWEEN 390001 AND 390220")=='0')
cleanup_test_apps()
check("R35 cleanup: QA test apps/audits/items removed, 138 fixtures remain", one("SELECT COUNT(*) FROM foray_procurement_application")=='138' and one("SELECT COUNT(*) FROM foray_procurement_reconcile_audit")=='0' and one("SELECT COUNT(*) FROM foray_procurement_item WHERE application_id>30138")=='0')
post_clean_30001 = app(30001)
post_clean_task_rows = [row[0] for row in dbvals("SELECT CONCAT(ID_,',',PROC_INST_ID_,',',ASSIGNEE_,',',STATE_) FROM ACT_RU_TASK WHERE PROC_INST_ID_='%s' ORDER BY ID_" % pid30001)]
post_clean_task = post_clean_task_rows[0] if len(post_clean_task_rows)==1 else None
check("R35a pre-browser todo preserved after cleanup: 30001 still in flight with same real pid, same ACT_RU_TASK id/assignee=9002/state=created (same condition as prep/R32a), audit cleaned, items intact",
      post_clean_30001 is not None and post_clean_30001[2] in ('1','2') and post_clean_30001[3] == pid30001
      and post_clean_task is not None and post_clean_task == task30001_row and post_clean_task.endswith(',%s,9002,%s' % (pid30001,TASK_STATE_CREATED))
      and audit_count(30001) == 0 and one("SELECT COUNT(*) FROM foray_procurement_item WHERE application_id=30001 AND deleted=0") == '2',
      {"app": post_clean_30001, "task": post_clean_task, "expected_task": task30001_row, "audit30001": audit_count(30001)})

sys.exit(save_results("results_reconcile.json") and 1 or 0)
