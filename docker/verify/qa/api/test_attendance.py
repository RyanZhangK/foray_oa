#!/usr/bin/env python3
"""t5 independent OA-14: attendance scenes, idempotency, change recalc, readonly fallback, perms, logs."""
import os, sys, time, json
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lib import *
T={u:tok(u) for u in ('admin',9001,9002,9003,9007)}

base_sum=max(int(x) for x in sql("SELECT id FROM foray_attendance_weekly_summary").splitlines())
base_day=max(int(x) for x in sql("SELECT id FROM foray_attendance_day_row").splitlines())
base_log=max([0]+[int(x) for x in sql("SELECT id FROM foray_attendance_settlement_log").splitlines()])
base_logcnt=int(sql("SELECT COUNT(*) FROM foray_attendance_settlement_log"))
base_punch=max(int(x) for x in sql("SELECT id FROM foray_attendance_punch").splitlines())
base_leave=max(int(x) for x in sql("SELECT id FROM foray_attendance_leave").splitlines())
def versions(uid, week):
    return dbvals(f"SELECT id,calculation_version,settlement_source,punch_fingerprint,worked_minutes,leave_days FROM foray_attendance_weekly_summary WHERE user_id={uid} AND week_start_date='{week}' AND deleted=0 ORDER BY calculation_version")
def my(uid, week):
    return call("GET","/foray/attendance/week/my",token=T[uid],params={"weekStart":week})
def settle_admin(uid, week):
    body={"weekStartDate":week}
    if uid is not None: body["userId"]=uid
    return call("POST","/foray/attendance/week/settle",token=T['admin'],body=body)

# permissions
for p,params in [("/foray/attendance/week/page",{"pageNo":1,"pageSize":10}),("/foray/attendance/week/versions",{"userId":9001,"weekStart":"2026-12-14"}),("/foray/attendance/week/settlement-log/page",{"pageNo":1,"pageSize":10})]:
    r=call("GET",p,token=T[9001],params=params); check(f"A01 9001 GET {p.split('/')[-1]} -> 403", r.get("code")==403, (r.get("code"),r.get("msg")))
r=call("POST","/foray/attendance/week/settle",token=T[9003],body={"weekStartDate":"2026-12-14","userId":9003}); check("A02 9003 settle -> 403", r.get("code")==403, (r.get("code"),r.get("msg")))
r=call("GET","/foray/attendance/week/my",token=T[9002],params={"weekStart":"2026-11-30"}); check("A03 9002 my week query permitted (old week)", ok(r) and r.get("data",{}).get("userId")==9002, (r.get("code"),r.get("msg")))
r=call("GET","/foray/attendance/week/my",token=None,params={"weekStart":"2026-12-14"}); check("A04 my week without token -> 401", r.get("http")==401 or r.get("code")==401, (r.get("http"),r.get("code")))

# manual settle current week 9002: no version -> scene 1, create
before_9002=versions(9002,"2026-12-14")
r=settle_admin(9002,"2026-12-14"); d=r.get("data") or {}
check("A05 manual 9002 current week no version -> scene1 created1 userTotal1", ok(r) and d.get("settleScene")==1 and d.get("createdVersions")==1 and d.get("reusedVersions")==0 and d.get("failedUsers")==0 and d.get("userTotal")==1 and (d.get("items") or [{}])[0].get("userId")==9002 and (d.get("items") or [{}])[0].get("settleScene")==1, (r.get("code"),{k:d.get(k) for k in ("settleScene","createdVersions","reusedVersions","failedUsers","userTotal")},d.get("items")))
v1=versions(9002,"2026-12-14")
check("A06 DB: 9002 current week version1, manual source2, empty fingerprint", len(v1)==1 and v1[0][1]=='1' and v1[0][2]=='2' and len(v1[0][3])==64 and v1[0][4]=='0', v1)
r=settle_admin(9002,"2026-12-14"); d=r.get("data") or {}
check("A07 replay manual same week -> reused1 created0 scene null", ok(r) and d.get("createdVersions")==0 and d.get("reusedVersions")==1 and d.get("settleScene") is None and d.get("failedUsers")==0 and d.get("userTotal")==1 and (d.get("items") or [{}])[0].get("reused") is True, (r.get("code"),d.get("createdVersions"),d.get("reusedVersions"),d.get("settleScene"),d.get("items")))
check("A08 replay created no new version (still1), created+reused+failed=userTotal", len(versions(9002,"2026-12-14"))==1 and d.get("createdVersions",0)+d.get("reusedVersions",0)+d.get("failedUsers",0)==d.get("userTotal",-1))

# read-time my week (reused, no scene)
r=my(9002,"2026-12-14"); d=r.get("data") or {}
check("A09 9002 my current week: settled, v1, reused -> scene null, no extra version", ok(r) and d.get("settled") is True and d.get("calculationVersion")==1 and d.get("settleScene") is None and len(versions(9002,"2026-12-14"))==1, (r.get("code"),d.get("settled"),d.get("calculationVersion"),d.get("settleScene")))

# punch create -> change recalc new version (after commit)
pbody={"punchType":1,"clientRequestId":"qa-t5-punch-1","source":1,"deviceId":"qa-script"}
r=call("POST","/foray/attendance/punch",token=T[9002],body=pbody); pid=r.get("data")
check("A10 9002 punch create -> ok", ok(r) and pid is not None, (r.get("code"),r.get("msg"),pid))
time.sleep(2.0)
v2=versions(9002,"2026-12-14")
check("A11 change recalc after punch commit: version2 JOB source1, fingerprint changed, v1 kept", len(v2)==2 and v2[1][1]=='2' and v2[1][2]=='1' and v2[1][3]!=v2[0][3] and v2[0][1]=='1' and v2[0][2]=='2', v2)
check("A12 7 day rows per version (2 versions=14), old version day rows untouched", sql(f"SELECT COUNT(*) FROM foray_attendance_day_row WHERE summary_id IN (SELECT id FROM foray_attendance_weekly_summary WHERE user_id=9002 AND week_start_date='2026-12-14')")=='14', sql(f"SELECT summary_id,COUNT(*) FROM foray_attendance_day_row WHERE summary_id IN (SELECT id FROM foray_attendance_weekly_summary WHERE user_id=9002 AND week_start_date='2026-12-14') GROUP BY summary_id"))
# punch replay same clientRequestId
r2=call("POST","/foray/attendance/punch",token=T[9002],body=pbody)
time.sleep(1.2)
check("A13 punch replay same clientRequestId -> same id, single row, no extra version", ok(r2) and r2.get("data")==pid and sql("SELECT COUNT(*) FROM foray_attendance_punch WHERE client_request_id='qa-t5-punch-1'")=='1' and len(versions(9002,"2026-12-14"))==2, (r2.get("code"),r2.get("data"),pid))
r=settle_admin(9002,"2026-12-14"); d=r.get("data") or {}
check("A14 manual settle after change recalc: reused, scene null, still v2", ok(r) and d.get("createdVersions")==0 and d.get("reusedVersions")==1 and d.get("settleScene") is None and len(versions(9002,"2026-12-14"))==2, (r.get("code"),d.get("createdVersions"),d.get("reusedVersions"),d.get("settleScene")))
# versions endpoint (admin)
r=call("GET","/foray/attendance/week/versions",token=T['admin'],params={"userId":9002,"weekStart":"2026-12-14"}); lst=r.get("data") or []
check("A15 versions endpoint: 2 versions newest first, v2 fingerprint differs", ok(r) and len(lst)==2 and lst[0].get("calculationVersion")==2 and lst[1].get("calculationVersion")==1 and lst[0].get("punchFingerprint")!=lst[1].get("punchFingerprint") and len(lst[0].get("days") or [])==7, (r.get("code"),[(x.get("calculationVersion"),len(x.get("days") or [])) for x in lst]))
r=call("GET","/foray/attendance/week/page",token=T['admin'],params={"pageNo":1,"pageSize":10,"userId":9002}); d=r.get("data") or {}
check("A16 week page userId=9002: latest current-week row v2 (old-week rows allowed)", ok(r) and d.get("total",0)>=1 and (d.get("list") or [{}])[0].get("calculationVersion")==2 and (d.get("list") or [{}])[0].get("weekStartDate")=="2026-12-14", (d.get("total"),[(x.get("userId"),x.get("weekStartDate"),x.get("calculationVersion")) for x in d.get("list",[])]))

# read-time fallback: new week 9001 auto settle scene1, then fingerprint change -> scene3
r=call("POST","/foray/attendance/punch",token=T[9001],body={"punchType":1,"clientRequestId":"qa-t5-p9001-a","source":1}); check("A17 9001 punch create -> forbidden 403 (no punch:create)", r.get("code")==403, r.get("code"))
time.sleep(1.1)  # ensure a distinct second: same-user same-second same-type is an intentional idempotent duplicate
r=call("POST","/foray/attendance/punch",token=T[9002],body={"punchType":2,"clientRequestId":"qa-t5-p9002-b","source":1}); check("A17a 9002 (qa_dept, punch:create) second punch create ok", ok(r) and r.get("data") is not None, (r.get("code"),r.get("msg")))
time.sleep(1.2)
v9002=versions(9002,"2026-12-14")
check("A18 9002 current week version3 after closing punch change recalc, earlier versions kept", len(v9002)==3 and v9002[2][1]=='3' and v9002[2][2]=='1' and v9002[1][1]=='2' and v9002[0][1]=='1', v9002)
# SQL-only change on 9002 current week (no API trigger) then manual settle -> scene3
sql("INSERT INTO foray_attendance_punch(user_id,punch_time,punch_type,source,client_request_id,status,creator,create_time,updater,update_time,deleted,tenant_id) VALUES (9002,'2026-12-19 17:00:00',2,1,'qa-t5-sql-p9002',0,'qa',NOW(),'qa',NOW(),0,1)")
r=settle_admin(9002,"2026-12-14"); d=r.get("data") or {}
v3=versions(9002,"2026-12-14")
check("A19 manual settle with pre-existing version + fingerprint changed (SQL-only) -> scene3 new v4", ok(r) and d.get("settleScene")==3 and d.get("createdVersions")==1 and d.get("reusedVersions")==0 and len(v3)==4, (r.get("code"),d.get("settleScene"),d.get("createdVersions"),[(x[1],x[2]) for x in v3]))
r=settle_admin(9002,"2026-12-14"); d=r.get("data") or {}
check("A20 replay manual after v4 -> reused1 scene null, still v4", ok(r) and d.get("createdVersions")==0 and d.get("reusedVersions")==1 and d.get("settleScene") is None and len(versions(9002,"2026-12-14"))==4, (r.get("code"),d.get("createdVersions"),d.get("reusedVersions"),d.get("settleScene")))
# read-time: 9001 week 2026-12-07 (no version) -> scene1; SQL change -> scene3; SQL leave -> scene3, leave affects required
sql("INSERT INTO foray_attendance_punch(user_id,punch_time,punch_type,source,client_request_id,status,creator,create_time,updater,update_time,deleted,tenant_id) VALUES (9001,'2026-12-01 09:00:00',1,1,'qa-t5-p9001-b1',0,'qa',NOW(),'qa',NOW(),0,1),(9001,'2026-12-01 18:00:00',2,1,'qa-t5-p9001-b2',0,'qa',NOW(),'qa',NOW(),0,1),(9001,'2026-12-02 09:00:00',1,1,'qa-t5-p9001-b3',0,'qa',NOW(),'qa',NOW(),0,1),(9001,'2026-12-02 18:00:00',2,1,'qa-t5-p9001-b4',0,'qa',NOW(),'qa',NOW(),0,1)")
r=my(9001,"2026-12-01"); d=r.get("data") or {}
check("A21 read-time my week 9001 2026-11-30 no version -> scene1 v1, settled, worked 1080", ok(r) and d.get("settleScene")==1 and d.get("settled") is True and d.get("calculationVersion")==1 and d.get("workedMinutes")==1080, (r.get("code"),d.get("settleScene"),d.get("settled"),d.get("calculationVersion"),d.get("workedMinutes"),d.get("weekStartDate")))
sql("INSERT INTO foray_attendance_punch(user_id,punch_time,punch_type,source,client_request_id,status,creator,create_time,updater,update_time,deleted,tenant_id) VALUES (9001,'2026-12-03 09:00:00',1,1,'qa-t5-p9001-b5',0,'qa',NOW(),'qa',NOW(),0,1),(9001,'2026-12-03 18:00:00',2,1,'qa-t5-p9001-b6',0,'qa',NOW(),'qa',NOW(),0,1)")
r=my(9001,"2026-12-01"); d=r.get("data") or {}
check("A22 read-time after SQL punch change -> scene3 v2 worked 1620, v1 preserved", ok(r) and d.get("settleScene")==3 and d.get("calculationVersion")==2 and d.get("workedMinutes")==1620 and len(versions(9001,"2026-11-30"))==2, (r.get("code"),d.get("settleScene"),d.get("calculationVersion"),d.get("workedMinutes"),versions(9001,"2026-11-30")))
sql("INSERT INTO foray_attendance_leave(user_id,leave_date,leave_kind,reason,creator,create_time,updater,update_time,deleted,tenant_id) VALUES (9001,'2026-12-01',1,'QA中文请假',N'qa',NOW(),'qa',NOW(),0,1)")
r=my(9001,"2026-12-01"); d=r.get("data") or {}
v=versions(9001,"2026-11-30")
check("A23 read-time after SQL leave change -> scene3 v3, leaveDays1, requiredMinutes reduced, old versions kept", ok(r) and d.get("settleScene")==3 and d.get("calculationVersion")==3 and d.get("leaveDays")==1 and d.get("requiredMinutesPerWeek")==(d.get("baseRequiredMinutes") or 0)-((d.get("baseRequiredMinutes") or 0)//5) and len(v)==3, (r.get("code"),d.get("settleScene"),d.get("calculationVersion"),d.get("leaveDays"),d.get("baseRequiredMinutes"),d.get("requiredMinutesPerWeek"),[(x[1],x[4]) for x in v]))
r=my(9001,"2026-12-01"); d=r.get("data") or {}
check("A24 read again unchanged -> settleScene null, v3 stable", ok(r) and d.get("settleScene") is None and d.get("calculationVersion")==3 and len(versions(9001,"2026-11-30"))==3, (r.get("code"),d.get("settleScene"),d.get("calculationVersion")))

# manual compensation scene2: 9002 old week 2026-11-16 with punches no version
sql("INSERT INTO foray_attendance_punch(user_id,punch_time,punch_type,source,client_request_id,status,creator,create_time,updater,update_time,deleted,tenant_id) VALUES (9002,'2026-11-16 09:00:00',1,1,'qa-t5-c1',0,'qa',NOW(),'qa',NOW(),0,1),(9002,'2026-11-16 18:00:00',2,1,'qa-t5-c2',0,'qa',NOW(),'qa',NOW(),0,1)")
r=settle_admin(9002,"2026-11-16"); d=r.get("data") or {}
check("A25 manual old week(2026-11-16) no version -> scene2 COMPENSATION, created1 v1", ok(r) and d.get("settleScene")==2 and d.get("createdVersions")==1 and len(versions(9002,"2026-11-16"))==1 and versions(9002,"2026-11-16")[0][1]=='1', (r.get("code"),d.get("settleScene"),d.get("createdVersions"),d.get("settleScene")))
# manual normal scene1: 9002 last week 2026-12-07 with punch, no version
sql("INSERT INTO foray_attendance_punch(user_id,punch_time,punch_type,source,client_request_id,status,creator,create_time,updater,update_time,deleted,tenant_id) VALUES (9002,'2026-12-09 09:00:00',1,1,'qa-t5-n1',0,'qa',NOW(),'qa',NOW(),0,1),(9002,'2026-12-09 18:00:00',2,1,'qa-t5-n2',0,'qa',NOW(),'qa',NOW(),0,1)")
r=settle_admin(9002,"2026-12-07"); d=r.get("data") or {}
check("A26 manual last week no version -> scene1 NORMAL, created1", ok(r) and d.get("settleScene")==1 and d.get("createdVersions")==1, (r.get("code"),d.get("settleScene"),d.get("createdVersions")))
# whole-tenant manual settle last week: only users with data. 9002's version was just created in A26;
# 9003 has last-week punches but no version yet when attendance runs before the scheduler job (CI order),
# so the first pass creates 9003's version (created=1, reused=1, scene=1 NORMAL). Replaying immediately
# must reuse both versions (created=0, reused=2, scene null) and stay idempotent.
pre9003=len(versions(9003,"2026-12-07")); a27_created=0 if pre9003>0 else 1; a27_reused=2-a27_created
r=settle_admin(None,"2026-12-07"); d=r.get("data") or {}
check("A27 manual whole-tenant last week: 9003 version created once (if absent), 9002 reused, sum=userTotal, scene NORMAL", ok(r) and d.get("createdVersions")==a27_created and d.get("reusedVersions")==a27_reused and d.get("failedUsers")==0 and d.get("settleScene")==(1 if a27_created else None) and d.get("userTotal")==2 and d.get("createdVersions",0)+d.get("reusedVersions",0)+d.get("failedUsers",0)==d.get("userTotal",-1), (r.get("code"),{k:d.get(k) for k in ("userTotal","createdVersions","reusedVersions","failedUsers","settleScene")}))
r=settle_admin(None,"2026-12-07"); d=r.get("data") or {}
check("A27b manual whole-tenant replay: all reused, created0, sum=userTotal, scene null", ok(r) and d.get("createdVersions")==0 and d.get("reusedVersions")==d.get("userTotal") and d.get("failedUsers")==0 and d.get("settleScene") is None and d.get("createdVersions",0)+d.get("reusedVersions",0)+d.get("failedUsers",0)==d.get("userTotal",-1), (r.get("code"),{k:d.get(k) for k in ("userTotal","createdVersions","reusedVersions","failedUsers","settleScene")}))
# log page
r=call("GET","/foray/attendance/week/settlement-log/page",token=T['admin'],params={"pageNo":1,"pageSize":50}); d=r.get("data") or {}
logs=d.get("list") or []
check("A28 settlement logs recorded for manual + job runs with counts and source", ok(r) and d.get("total",0)>=2 and any(x.get("triggerSource")==2 for x in logs) and any(x.get("triggerSource")==1 for x in logs) and all((x.get("userTotal") or 0)==(x.get("createdVersions") or 0)+(x.get("reusedVersions") or 0)+len([t for t in (x.get("failedUserIds") or '').split(',') if t.strip()]) for x in logs), (d.get("total"),[(x.get("triggerSource"),x.get("userTotal"),x.get("createdVersions"),x.get("reusedVersions")) for x in logs[:6]]))
r=call("GET","/foray/attendance/week/settlement-log/page",token=T['admin'],params={"pageNo":1,"pageSize":50,"triggerSource":2}); d=r.get("data") or {}
check("A29 settlement log filter triggerSource=2 only manual rows", ok(r) and d.get("total",0)>=1 and all(x.get("triggerSource")==2 for x in d.get("list",[])), (d.get("total"),))

# cleanup to baseline
sql(f"DELETE FROM foray_attendance_day_row WHERE summary_id>{base_sum}")
sql(f"DELETE FROM foray_attendance_weekly_summary WHERE id>{base_sum}")
sql(f"DELETE FROM foray_attendance_settlement_log WHERE id>{base_log}")
sql(f"DELETE FROM foray_attendance_punch WHERE id>{base_punch}")
sql(f"DELETE FROM foray_attendance_leave WHERE id>{base_leave}")
check("A30 cleanup restores baseline summary rows 3, punch16, leave1", sql("SELECT COUNT(*) FROM foray_attendance_weekly_summary")=='3' and sql("SELECT COUNT(*) FROM foray_attendance_settlement_log")==str(base_logcnt) and sql("SELECT COUNT(*) FROM foray_attendance_punch")=='16' and sql("SELECT COUNT(*) FROM foray_attendance_leave")=='1', (sql("SELECT COUNT(*) FROM foray_attendance_weekly_summary"),sql("SELECT COUNT(*) FROM foray_attendance_punch"),sql("SELECT COUNT(*) FROM foray_attendance_leave")))
sys.exit(save_results("results_attendance.json") and 1 or 0)
