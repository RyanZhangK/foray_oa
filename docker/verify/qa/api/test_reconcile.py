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
def audit_rows(aid):
    return dbvals("SELECT from_status,to_status,result,IFNULL(bpm_process_instance_id,'NULL'),IFNULL(process_instance_id,'NULL') FROM foray_procurement_reconcile_audit WHERE application_id=%d AND deleted=0 ORDER BY id" % aid)
def rec(body, token=None, uid=9006):
    return call("POST","/foray/procurement/application/reconcile",token=token or T[uid],body=body)
def inst_count(bk):
    return int(one(f"SELECT COUNT(*) FROM ACT_HI_PROCINST WHERE BUSINESS_KEY_='{bk}'"))
def cancelled_apps():
    return one("SELECT COUNT(*) FROM foray_procurement_application WHERE id>30138")

def _ids_brief(ids, limit=12):
    """失败摘要只列合成 id，超长截断；不含 token/口令/响应体。"""
    ids = [str(x) for x in ids]
    s = ",".join(ids[:limit])
    return s + ("...(+%d)" % (len(ids) - limit) if len(ids) > limit else "")

def audit_bounded_scan(pre_ids, db_scan_ids, cand, checked, remaining, items,
                       rows_before, rows_after, audits_before, audits_after, required_ids=()):
    """纯函数核对有界实际扫描（真实排序/修复语义/逐行审计），不访问服务。
    快照列: [id, application_no, business_status, process_instance_id, total_amount,
             start_user_id, dept_id, dept_leader_user_id, deleted, update_time]
    审计列: [id, application_id, from_status, to_status, result, bpm_pid, old_pid]
    返回分项 issues 与计数；细节只含合成 ID/计数，用于脱敏失败摘要。
    """
    brief = _ids_brief
    syn_first, syn_last = 390001, 390220
    pre = len(pre_ids)
    groups = {"window": [], "synthetic": [], "rows": [], "audits": [], "outside": []}
    expected_scan = (list(pre_ids[:200]) + list(range(syn_first, syn_first + max(0, 200 - pre))))[:200]
    got = [int(it.get("id", 0)) for it in items]
    if checked != 200 or len(items) != 200:
        groups["window"].append({"kind": "checked_or_items", "checked": checked, "items": len(items)})
    if remaining != cand - 200:
        groups["window"].append({"kind": "remaining", "remaining": remaining, "cand": cand})
    if cand != pre + 220:
        groups["window"].append({"kind": "candidate_count", "cand": cand, "pre": pre})
    if pre > 200:
        groups["window"].append({"kind": "pre_over_limit", "pre": pre})
    if list(db_scan_ids) != expected_scan:
        groups["window"].append({"kind": "db_scan_ids", "expected_len": len(expected_scan), "got_len": len(db_scan_ids),
                                 "missing": brief([i for i in expected_scan if i not in db_scan_ids]),
                                 "extra": brief([i for i in db_scan_ids if i not in expected_scan])})
    if got != list(db_scan_ids):
        groups["window"].append({"kind": "items_vs_db_scan", "expected_len": len(db_scan_ids), "got_len": len(got),
                                 "missing": brief([i for i in db_scan_ids if i not in got]),
                                 "extra": brief([i for i in got if i not in db_scan_ids]),
                                 "first_mismatch": next((i for i, (a, b) in enumerate(zip(db_scan_ids, got)) if a != b), None)})
    miss_req = [i for i in required_ids if i not in got]
    if miss_req:
        groups["window"].append({"kind": "required_not_scanned", "ids": brief(miss_req)})
    # 合成行：扫描内为前 (200-pre) 个且结果全 UNKNOWN；扫描外不得在 items；220 行快照逐字节不变
    exp_syn = list(range(syn_first, syn_first + max(0, 200 - pre)))
    syn_items = [it for it in items if syn_first <= int(it.get("id", 0)) <= syn_last]
    syn_got = [int(it.get("id", 0)) for it in syn_items]
    if syn_got != exp_syn:
        groups["synthetic"].append({"kind": "synthetic_in_scan", "expected_len": len(exp_syn), "got_len": len(syn_got),
                                    "missing": brief([i for i in exp_syn if i not in syn_got]),
                                    "extra": brief([i for i in syn_got if i not in exp_syn])})
    bad = [it.get("id") for it in syn_items if it.get("result") != "UNKNOWN"]
    if bad:
        groups["synthetic"].append({"kind": "synthetic_not_unknown", "ids": brief(bad)})
    scan_set = set(db_scan_ids)
    syn_beyond = [i for i in range(syn_first, syn_last + 1) if i not in scan_set]
    scanned_beyond = [i for i in syn_beyond if i in got]
    if scanned_beyond:
        groups["synthetic"].append({"kind": "synthetic_beyond_scanned", "ids": brief(scanned_beyond)})
    before = {int(r[0]): r for r in rows_before}
    after = {int(r[0]): r for r in rows_after}
    syn_missing = [i for i in range(syn_first, syn_last + 1) if i not in before or i not in after]
    syn_changed = [i for i in range(syn_first, syn_last + 1) if before.get(i) != after.get(i)]
    if syn_missing:
        groups["synthetic"].append({"kind": "synthetic_missing_snapshot", "ids": brief(syn_missing)})
    if syn_changed:
        groups["synthetic"].append({"kind": "synthetic_row_changed", "ids": brief(syn_changed)})
    # 全表行集合不变；扫描外行逐字节不变
    if set(before) != set(after):
        groups["outside"].append({"kind": "table_row_set_changed",
                                  "added": brief(sorted(set(after) - set(before))),
                                  "removed": brief(sorted(set(before) - set(after)))})
    outside_changed = [i for i in sorted(set(before) & set(after)) if i not in scan_set and before[i] != after[i]]
    if outside_changed:
        groups["outside"].append({"kind": "outside_scan_row_changed", "ids": brief(outside_changed)})
    # 逐行状态与审计对应
    repaired_ids = []
    for it in items:
        aid = int(it.get("id", 0)); res = it.get("result")
        pre_row = before.get(aid); post_row = after.get(aid)
        if aid not in scan_set:
            groups["rows"].append({"kind": "item_outside_scan", "id": aid})
        if pre_row is None or post_row is None:
            groups["rows"].append({"kind": "missing_row_snapshot", "id": aid})
            continue
        if res == "REPAIRED":
            repaired_ids.append(aid)
            if pre_row[2] != str(it.get("fromStatus")):
                groups["rows"].append({"kind": "from_mismatch", "id": aid, "db": pre_row[2], "item": str(it.get("fromStatus"))})
            if post_row[2] != str(it.get("toStatus")):
                groups["rows"].append({"kind": "to_mismatch", "id": aid, "db": post_row[2], "item": str(it.get("toStatus"))})
            if post_row[2] == pre_row[2]:
                groups["rows"].append({"kind": "repaired_without_status_change", "id": aid})
            immut = [i for i in (1, 4, 5, 6, 7, 8) if pre_row[i] != post_row[i]]
            if immut:
                groups["rows"].append({"kind": "repair_changed_immutable", "id": aid, "cols": brief(immut)})
            bpm_pid = it.get("bpmProcessInstanceId")
            if pre_row[3] == "SUBMITTING":
                if not bpm_pid or post_row[3] != bpm_pid:
                    groups["rows"].append({"kind": "placeholder_pid_mismatch", "id": aid, "db": post_row[3], "bpm": bpm_pid})
            else:
                if post_row[3] != pre_row[3]:
                    groups["rows"].append({"kind": "pid_changed", "id": aid, "db": post_row[3], "pre": pre_row[3]})
                if bpm_pid and bpm_pid != pre_row[3]:
                    groups["rows"].append({"kind": "bpm_pid_mismatch", "id": aid, "bpm": bpm_pid, "pre": pre_row[3]})
        else:
            if res not in ("UNCHANGED", "UNKNOWN", "AMBIGUOUS", "CONFLICT", "ORPHAN_BPM_INSTANCE"):
                groups["rows"].append({"kind": "unexpected_result", "id": aid, "result": res})
            if post_row != pre_row:
                groups["rows"].append({"kind": "non_repaired_row_changed", "id": aid, "result": res,
                                       "from": pre_row[2], "to": post_row[2]})
    # 审计：旧审计逐行不变；每个 REPAIRED 恰好 1 条新审计且字段精确；非 REPAIRED/扫描外无新审计；新审计总数==修复数
    ab = {int(r[0]): r for r in audits_before}
    aa = {int(r[0]): r for r in audits_after}
    audit_changed = [k for k in sorted(set(ab) & set(aa)) if ab[k] != aa[k]]
    audit_removed = sorted(set(ab) - set(aa))
    if audit_changed:
        groups["outside"].append({"kind": "prior_audit_changed", "ids": brief(audit_changed)})
    if audit_removed:
        groups["outside"].append({"kind": "prior_audit_removed", "ids": brief(audit_removed)})
    new_rows = [aa[k] for k in sorted(set(aa) - set(ab))]
    new_by_app = {}
    for r in new_rows:
        new_by_app.setdefault(int(r[1]), []).append(r)
    syn_audit_apps = sorted(a for a in new_by_app if syn_first <= a <= syn_last)
    if syn_audit_apps:
        groups["synthetic"].append({"kind": "synthetic_audit_created", "apps": brief(syn_audit_apps)})
    for it in items:
        aid = int(it.get("id", 0)); res = it.get("result")
        pre_row = before.get(aid)
        rows = new_by_app.get(aid, [])
        if res == "REPAIRED" and pre_row is not None:
            bpm_pid = it.get("bpmProcessInstanceId")
            exp_old = "" if pre_row[3] in ("NULL", "") else pre_row[3]
            exp_bpm = "NULL" if not bpm_pid else bpm_pid
            exp = [str(it.get("fromStatus")), str(it.get("toStatus")), "REPAIRED", exp_bpm, exp_old]
            if len(rows) != 1 or rows[0][2:] != exp:
                groups["audits"].append({"kind": "repair_audit_mismatch", "id": aid, "new": len(rows), "exp": exp,
                                         "got": [r[2:] for r in rows][:2]})
        elif rows:
            groups["audits"].append({"kind": "audit_for_nonrepaired", "id": aid, "result": res, "n": len(rows)})
    stray = [a for a in sorted(new_by_app) if a not in set(repaired_ids)]
    if stray:
        groups["audits"].append({"kind": "audit_for_unrepaired_or_outside", "apps": brief(stray)})
    if len(new_rows) != len(repaired_ids):
        groups["audits"].append({"kind": "new_audit_total", "new": len(new_rows), "repaired": len(repaired_ids)})
    for k in groups:
        groups[k] = groups[k][:10]
    return {"issues": groups, "pre": pre, "syn_in_scan": len(exp_syn), "syn_out_scan": 220 - len(exp_syn),
            "repaired": len(repaired_ids), "new_audits": len(new_rows),
            "rows_before": len(before), "rows_after": len(after),
            "audits_before": len(ab), "audits_after": len(aa)}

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
SCAN_WHERE="deleted=0 AND (business_status IN (1,2) OR (business_status IN (0,4,5) AND process_instance_id IS NOT NULL))"
CAND="SELECT COUNT(*) FROM foray_procurement_application WHERE "+SCAN_WHERE
pre=int(one(CAND))
pre_ids=sorted(int(r[0]) for r in dbvals("SELECT id FROM foray_procurement_application WHERE "+SCAN_WHERE+" ORDER BY id"))
vals=[]
for i in range(220):
    n=390000+i+1
    vals.append(f"({n},'QA-SCAN-{i+1}','2027赛季','标准件',0.00,1,'qa-missing-scan-{i+1}',9001,9001,9002,'qa',NOW(),'qa',NOW(),0,0)")
sql("INSERT INTO foray_procurement_application(id,application_no,season,category1,total_amount,business_status,process_instance_id,start_user_id,dept_id,dept_leader_user_id,creator,create_time,updater,update_time,deleted,tenant_id) VALUES "+",".join(vals))
cand=int(one(CAND))
scan_ids=sorted(int(r[0]) for r in dbvals("SELECT id FROM foray_procurement_application WHERE "+SCAN_WHERE+" ORDER BY id LIMIT 200"))
a_all=int(one("SELECT COUNT(*) FROM foray_procurement_reconcile_audit"))
other=f"SELECT COUNT(*),SUM(business_status),SUM(IFNULL(process_instance_id,'')) FROM foray_procurement_application WHERE id NOT IN ({aid9a},{aid9b})"
snap=sql(other)
SYN_RANGE="SELECT COUNT(*),SUM(business_status),SUM(IFNULL(process_instance_id,'')) FROM foray_procurement_application WHERE id BETWEEN 390001 AND 390220"
AUDIT_SYN="SELECT COUNT(*) FROM foray_procurement_reconcile_audit WHERE application_id BETWEEN 390001 AND 390220"
syn_before=sql(SYN_RANGE)
APP_SNAP_SQL="SELECT id,application_no,business_status,IFNULL(process_instance_id,'NULL'),total_amount,start_user_id,dept_id,dept_leader_user_id,deleted,IFNULL(update_time,'') FROM foray_procurement_application WHERE deleted=0 ORDER BY id"
AUDIT_SNAP_SQL="SELECT id,application_id,from_status,to_status,result,IFNULL(bpm_process_instance_id,'NULL'),IFNULL(process_instance_id,'NULL') FROM foray_procurement_reconcile_audit WHERE deleted=0 ORDER BY id"
# 200 candidates are bounded-scanned, in real order (id ASC LIMIT 200). Pre-existing candidates
# (fixtures status 1/2 with NULL pid, earlier test apps, aid9a/aid9b, the pre-browser todo 30001)
# legitimately become UNKNOWN/unchanged/REPAIRED; only rows outside the 200 and all synthetic rows
# must stay byte-identical. Do not assume the 200 are all synthetic.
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
# Snapshot before the bounded actual scan: full app/audit rows, plus aid9a/aid9b BPM truth (running)
# that determines their exact repair expectation (1->2, same pid, exactly one audit row each).
scan_rows_before=dbvals(APP_SNAP_SQL)
scan_audits_before=dbvals(AUDIT_SNAP_SQL)
pre9a=app(aid9a); pre9b=app(aid9b)
i9a_before=inst_count(pre9a[1]); i9b_before=inst_count(pre9b[1])
b9a_before=bstatus(pida); b9b_before=bstatus(pidb)
r=rec({"dryRun":False}); d2=r.get("data") or {}; items2=d2.get("items",[])
scan_rows_after=dbvals(APP_SNAP_SQL)
scan_audits_after=dbvals(AUDIT_SNAP_SQL)
bounded=audit_bounded_scan(pre_ids, scan_ids, cand, d2.get("checked"), d2.get("remaining"), items2,
                            scan_rows_before, scan_rows_after, scan_audits_before, scan_audits_after,
                            required_ids=(30001, aid9a, aid9b))
# Capture the pre-browser todo's actual post-scan state and audit BEFORE cleanup. Its expectation is
# exact and derived from its baseline: status1 + real running pid -> REPAIRED 1->2 (same pid, exactly
# one audit row); already status2 -> UNCHANGED (byte-identical, no audit). Cleanup later removes only
# that QA audit; it must not be used to hide an unverified repair.
it30001 = next((x for x in items2 if x.get("id") == 30001), None)
res30001 = it30001.get("result") if it30001 else "NOT_SCANNED"
post30001 = app(30001)
a30001_after = audit_count(30001)
if res30001 == "REPAIRED":
    audit30001_rows = audit_rows(30001)
    audit30001 = sql("SELECT CONCAT(from_status,',',to_status,',',result,',',IFNULL(bpm_process_instance_id,'')) FROM foray_procurement_reconcile_audit WHERE application_id=30001 AND deleted=0 ORDER BY id DESC LIMIT 1")
    e30001 = (pre30001[2] == '1' and post30001 is not None and post30001[2] == '2' and post30001[3] == pid30001
              and a30001_after == 1 and audit30001_rows == [['1','2','REPAIRED',pid30001,pid30001]])
elif res30001 == "UNCHANGED":
    audit30001_rows = audit_rows(30001)
    audit30001 = ""
    e30001 = pre30001[2] == '2' and post30001 == pre30001 and a30001_after == 0
else:
    audit30001_rows = []
    audit30001 = ""
    e30001 = False
check("R33a pre-browser todo 30001 pre-cleanup evidence: result=%s status %s->%s pid_same=%s audit=%d (exact expectation from baseline; audit row only for REPAIRED)" % (res30001, pre30001[2], post30001[2] if post30001 else '?', bool(post30001 and post30001[3]==pid30001), a30001_after),
      e30001, {"result": res30001, "before_status": pre30001[2], "after_status": post30001[2] if post30001 else None,
               "pid_same": bool(post30001 and post30001[3]==pid30001), "audit_count": a30001_after, "audit_row": audit30001})
check("R33b bounded actual scan window: checked=200, remaining=cand-200, items exactly DB candidates ORDER BY id LIMIT 200 (pre-candidates first then synthetic tail); 30001/aid9a/aid9b are inside the 200 (no order/required issue)",
      ok(r) and not bounded["issues"]["window"],
      {"checked": d2.get("checked"), "remaining": d2.get("remaining"), "cand": cand, "pre": bounded["pre"],
       "syn_in_scan": bounded["syn_in_scan"], "scan_first": scan_ids[0] if scan_ids else None,
       "scan_last": scan_ids[-1] if scan_ids else None, "required_in_scan": [x for x in (30001, aid9a, aid9b) if x in scan_ids],
       "issues": bounded["issues"]["window"][:4]})
check("R33c bounded synthetic rows: exactly first (200-pre) synthetic ids scanned and all UNKNOWN; beyond-scan synthetic not scanned; all 220 synthetic rows byte-identical before/after; no synthetic audit",
      not bounded["issues"]["synthetic"] and int(one(AUDIT_SYN)) == 0,
      {"syn_in_scan": bounded["syn_in_scan"], "syn_out_scan": bounded["syn_out_scan"],
       "items_syn": len([it for it in items2 if 390001 <= int(it.get("id",0)) <= 390220]),
       "syn_audit": int(one(AUDIT_SYN)), "issues": bounded["issues"]["synthetic"][:4]})
check("R33d bounded actual per-row semantics and audit: each scanned REPAIRED matches DB from/to/pid/immutables with exactly one exact audit; each non-REPAIRED row byte-identical with no audit; new audits == repaired",
      not bounded["issues"]["rows"] and not bounded["issues"]["audits"],
      {"repaired": bounded["repaired"], "new_audits": bounded["new_audits"],
       "row_issues": bounded["issues"]["rows"][:4], "audit_issues": bounded["issues"]["audits"][:4]})
item9a = next((x for x in items2 if int(x.get("id",0)) == aid9a), None)
item9b = next((x for x in items2 if int(x.get("id",0)) == aid9b), None)
e9a = (item9a is not None and item9a.get("result") == "REPAIRED" and item9a.get("fromStatus") == 1
       and item9a.get("toStatus") == 2 and item9a.get("bpmStatus") == 1 and item9a.get("bpmProcessInstanceId") == pida
       and pre9a[2] == '1' and pre9a[3] == pida and app(aid9a)[2] == '2' and app(aid9a)[3] == pida
       and audit_rows(aid9a) == [['1','2','REPAIRED',pida,pida]]
       and b9a_before == 1 and bstatus(pida) == 1 and inst_count(pre9a[1]) == i9a_before)
e9b = (item9b is not None and item9b.get("result") == "REPAIRED" and item9b.get("fromStatus") == 1
       and item9b.get("toStatus") == 2 and item9b.get("bpmStatus") == 1 and item9b.get("bpmProcessInstanceId") == pidb
       and pre9b[2] == '1' and pre9b[3] == pidb and app(aid9b)[2] == '2' and app(aid9b)[3] == pidb
       and audit_rows(aid9b) == [['1','2','REPAIRED',pidb,pidb]]
       and b9b_before == 1 and bstatus(pidb) == 1 and inst_count(pre9b[1]) == i9b_before)
check("R33e aid9a/aid9b exact repair: both pre-candidates in the 200, status1+running pid -> REPAIRED 1->2 same pid, one exact audit row each, no new BPM instance",
      aid9a in scan_ids and aid9b in scan_ids and e9a and e9b,
      {"aid9a": {"in_scan": aid9a in scan_ids, "result": item9a.get("result") if item9a else None,
                 "from_to": [item9a.get("fromStatus"), item9a.get("toStatus")] if item9a else None,
                 "audit": audit_rows(aid9a)[:2], "ok": e9a},
       "aid9b": {"in_scan": aid9b in scan_ids, "result": item9b.get("result") if item9b else None,
                 "from_to": [item9b.get("fromStatus"), item9b.get("toStatus")] if item9b else None,
                 "audit": audit_rows(aid9b)[:2], "ok": e9b}})
check("R33f bounded actual out-of-scan stability: all rows outside the 200 scan ids and prior audit rows byte-identical; audit total == before + repaired; 220 synthetic/out-of-scan untouched",
      not bounded["issues"]["outside"] and len(scan_audits_after) == len(scan_audits_before) + bounded["repaired"],
      {"rows_before": bounded["rows_before"], "rows_after": bounded["rows_after"],
       "audits_before": bounded["audits_before"], "audits_after": len(scan_audits_after),
       "repaired": bounded["repaired"], "issues": bounded["issues"]["outside"][:4]})
sql("DELETE FROM foray_procurement_application WHERE id BETWEEN 390001 AND 390220")
check("R34 synthetic scan rows cleaned", one("SELECT COUNT(*) FROM foray_procurement_application WHERE id BETWEEN 390001 AND 390220")=='0')
cleanup_test_apps()
check("R35 cleanup: QA test apps/audits/items removed, 138 fixtures remain", one("SELECT COUNT(*) FROM foray_procurement_application")=='138' and one("SELECT COUNT(*) FROM foray_procurement_reconcile_audit")=='0' and one("SELECT COUNT(*) FROM foray_procurement_item WHERE application_id>30138")=='0')
post_clean_30001 = app(30001)
post_clean_task_rows = [row[0] for row in dbvals("SELECT CONCAT(ID_,',',PROC_INST_ID_,',',ASSIGNEE_,',',STATE_) FROM ACT_RU_TASK WHERE PROC_INST_ID_='%s' ORDER BY ID_" % pid30001)]
post_clean_task = post_clean_task_rows[0] if len(post_clean_task_rows)==1 else None
check("R35a pre-browser todo preserved after cleanup: 30001 keeps its exact pre-cleanup status/pid (no '1/2' guess), same ACT_RU_TASK id/assignee=9002/state=created, audit cleaned, items intact",
      post_clean_30001 == post30001 and post_clean_30001 is not None and post_clean_30001[3] == pid30001
      and post_clean_task is not None and post_clean_task == task30001_row and post_clean_task.endswith(',%s,9002,%s' % (pid30001,TASK_STATE_CREATED))
      and audit_count(30001) == 0 and one("SELECT COUNT(*) FROM foray_procurement_item WHERE application_id=30001 AND deleted=0") == '2',
      {"app": post_clean_30001, "task": post_clean_task, "expected_task": task30001_row, "audit30001": audit_count(30001)})

sys.exit(save_results("results_reconcile.json") and 1 or 0)
