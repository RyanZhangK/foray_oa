#!/usr/bin/env python3
"""Browser pre-data: leave exactly one real qa9002 procurement approval todo.

Runs after fixtures are loaded and before the API business assertions, so the
parent run.sh can still launch the browser for diagnostics if an assertion
later fails. It submits the existing fixture draft 30001 (owned by 9001, dept
9001, leader 9002) through the same create/submit -> BPM path exercised by
test_lifecycle.py. No row is inserted and the 138-application / five-identity
totals stay unchanged; only one draft becomes in-flight and one real task is
created for qa9002. The browser oracle reads these values from the live API.
"""
import os, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lib import *

APP_ID = 30001
for u in (9001, 9002, 9003, "admin"):
    login(("qa%d" % u) if isinstance(u, int) else u)
T = {u: tok(u) for u in (9001, 9002, 9003, "admin")}

def app(aid):
    rows = dbvals("SELECT id,application_no,business_status,process_instance_id,start_user_id,dept_id,dept_leader_user_id,total_amount FROM foray_procurement_application WHERE id=%d" % aid)
    return rows[0] if rows else None

def todo(uid):
    return call("GET", "/bpm/task/todo-page", token=T[uid], params={"pageNo": 1, "pageSize": 100, "processDefinitionKey": "foray_procurement"})

def bstatus(pid):
    r = call("GET", "/bpm/process-instance/get", token=T["admin"], params={"id": pid})
    return (r.get("data") or {}).get("status") if ok(r) else None

base = {
    "apps": one("SELECT COUNT(*) FROM foray_procurement_application"),
    "items": one("SELECT COUNT(*) FROM foray_procurement_item"),
    "audits": one("SELECT COUNT(*) FROM foray_procurement_reconcile_audit"),
    "schedules": one("SELECT COUNT(*) FROM foray_schedule"),
    "summaries": one("SELECT COUNT(*) FROM foray_attendance_weekly_summary"),
    "punches": one("SELECT COUNT(*) FROM foray_attendance_punch"),
    "leaves": one("SELECT COUNT(*) FROM foray_attendance_leave"),
    "logs": one("SELECT COUNT(*) FROM foray_attendance_settlement_log"),
}
a0 = app(APP_ID)
check("PREP baseline: fixture 30001 is draft owned by 9001, leader 9002, no pid; 138 apps / 1000+ schedule / 3 attendance baselines",
      a0 is not None and a0[2] == '0' and a0[3] == 'NULL' and a0[4] == '9001' and a0[5] == '9001' and a0[6] == '9002'
      and base["apps"] == '138' and base["items"] == '276' and base["audits"] == '0'
      and base["schedules"] == '1070' and base["summaries"] == '3' and base["punches"] == '16' and base["leaves"] == '1' and base["logs"] == '0',
      (a0, base))

r = call("POST", "/foray/procurement/application/submit", token=T[9001], body={"id": APP_ID, "reason": "QA浏览器前置待办-中文"})
pid = r.get("data")
check("PREP submit fixture draft 30001 by qa9001 -> real process instance", ok(r) and isinstance(pid, str) and len(pid) == 36 and pid != 'SUBMITTING', (r.get("code"), r.get("msg"), pid))
if not ok(r) or not isinstance(pid, str):
    save_results("results_prepare_browser.json")
    sys.exit(1)

task = None
for _ in range(45):
    time.sleep(1)
    a = app(APP_ID)
    t = todo(9002)
    lst = (t.get("data") or {}).get("list") or []
    mine = [x for x in lst if x.get("processInstanceId") == pid]
    if a and a[2] in ('1', '2') and a[3] == pid and bstatus(pid) == 1 and mine:
        task = mine[0]
        break
a = app(APP_ID)
t = todo(9002)
lst = (t.get("data") or {}).get("list") or []
mine = [x for x in lst if x.get("processInstanceId") == pid]
# todo-page 的 assigneeUser 在该产品接口当前返回 null（归属由查询身份 + ACT_RU_TASK.ASSIGNEE_ 证明）；
# 不把未填充的展示字段当作归属依据。按接口返回任务 id + pid 联查 ACT_RU_TASK 实际 assignee/state，
# 并保留 SQL 原值（含 STATE_ 大小写）作为证据；中文任务名/流程名与 taskDefinitionKey 仍要求真实返回。
task_id = mine[0].get("id") if len(mine) == 1 else None
task_row = dbvals("SELECT CONCAT(ID_,',',PROC_INST_ID_,',',ASSIGNEE_,',',STATE_) FROM ACT_RU_TASK WHERE ID_='%s' AND PROC_INST_ID_='%s'" % (task_id, pid)) if task_id else []
task_state = one("SELECT STATE_ FROM ACT_RU_TASK WHERE ID_='%s' AND PROC_INST_ID_='%s'" % (task_id, pid)) if task_id else None
active = one("SELECT COUNT(*) FROM ACT_RU_TASK WHERE PROC_INST_ID_='%s' AND ASSIGNEE_='9002' AND STATE_='%s'" % (pid, TASK_STATE_CREATED))
check("PREP qa9002 sees the real todo (BPM running, app in flight, task id+pid joined to ACT_RU_TASK assignee=9002 state=created; Chinese task metadata present)",
      a is not None and a[2] in ('1', '2') and a[3] == pid and bstatus(pid) == 1 and len(mine) == 1
      and mine[0].get("name") == "部门负责人审批" and mine[0].get("taskDefinitionKey") == "deptLeaderApprove"
      and ((mine[0].get("processInstance") or {}).get("name") == "采购申请审批")
      and str((t.get("data") or {}).get("total")) == '1'
      and len(task_row) == 1 and task_row[0] == "%s,%s,9002,%s" % (task_id, pid, TASK_STATE_CREATED)
      and task_state == TASK_STATE_CREATED and active == '1'
      and one("SELECT COUNT(*) FROM ACT_RU_TASK WHERE PROC_INST_ID_='%s' AND STATE_='%s'" % (pid, TASK_STATE_CREATED)) == '1',
      (a, bstatus(pid), mine[:1], (t.get("data") or {}).get("total"), task_id, task_row, task_state, active))

after = {
    "apps": one("SELECT COUNT(*) FROM foray_procurement_application"),
    "items": one("SELECT COUNT(*) FROM foray_procurement_item"),
    "audits": one("SELECT COUNT(*) FROM foray_procurement_reconcile_audit"),
    "schedules": one("SELECT COUNT(*) FROM foray_schedule"),
    "summaries": one("SELECT COUNT(*) FROM foray_attendance_weekly_summary"),
    "punches": one("SELECT COUNT(*) FROM foray_attendance_punch"),
    "leaves": one("SELECT COUNT(*) FROM foray_attendance_leave"),
    "logs": one("SELECT COUNT(*) FROM foray_attendance_settlement_log"),
}
check("PREP no pollution: still 138 apps / 276 items / 0 audits / 1070 schedules / 3-16-1-0 attendance; only 30001 changed 0 -> in-flight",
      after == base and app(APP_ID)[2] in ('1', '2') and app(APP_ID)[3] == pid,
      (base, after))
check("PREP 30001 item rows untouched and code sequence unchanged", one("SELECT COUNT(*) FROM foray_procurement_item WHERE application_id=30001") == '2' and one("SELECT current_seq FROM foray_procurement_code_seq WHERE season='2027' AND cat_abbr='BZJ'") == '138')

nf = save_results("results_prepare_browser.json")
print("PREPARE_BROWSER_" + ("OK" if nf == 0 else "FAILED"))
sys.exit(0 if nf == 0 else 1)
