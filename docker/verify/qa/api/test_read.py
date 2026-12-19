import os, sys, json, re
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lib import *
from decimal import Decimal, ROUND_HALF_UP
from datetime import datetime

# ---------- fixtures loaded independently from DB ----------
sched_rows = dbvals("SELECT id,owner_user_id,status,deleted,DATE_FORMAT(start_time,'%Y-%m-%d %H:%i:%s'),DATE_FORMAT(end_time,'%Y-%m-%d %H:%i:%s'),name FROM foray_schedule")
SCHED = []
for r in sched_rows:
    SCHED.append({"id": int(r[0]), "owner": int(r[1]), "status": int(r[2]), "deleted": int(r[3]),
                  "start": r[4], "end": r[5], "name": r[6]})
SPART = [{"sid": int(r[0]), "uid": int(r[1]), "role": int(r[2]), "deleted": int(r[3])}
         for r in dbvals("SELECT schedule_id,user_id,role,deleted FROM foray_schedule_participant")]
def sparts(sid, uid=None, active=True):
    return [p for p in SPART if p["sid"] == sid and (uid is None or p["uid"] == uid) and (not active or p["deleted"] == 0)]
def fmt(dt):
    return dt.strftime("%Y-%m-%d %H:%M:%S")
def sched_expected(target, login, admin, rs, re_):
    # independent from API: status=1, overlap start<rangeEnd && end>=rangeStart, seed selects owner=target OR target in participants
    selected = []
    for s in SCHED:
        if s["status"] != 1 or s["deleted"] != 0:
            continue
        if not (s["start"] < re_ and s["end"] >= rs):
            continue
        if s["owner"] != target and not [p for p in sparts(s["id"], target) if p["role"] in (1, 2)]:
            continue
        selected.append(s)
    if admin:
        return selected
    out = []
    for s in selected:
        proles = [p["role"] for p in sparts(s["id"], login)]
        if proles:
            if any(x in (1, 2) for x in proles):
                out.append(s)
        elif s["owner"] == login:
            out.append(s)
    return out
def api_sched(u, params):
    r = call("GET", "/foray/schedule/list-by-user-and-period", token=tok(u), params=params)
    if not ok(r):
        return r, None
    return r, r["data"]
def idset(lst):
    return sorted(int(x["id"]) for x in lst)

# ---------- A. schedule (OA-03) ----------
print("=== SCHEDULE ===")
CUR = ("2026-12-14 00:00:00", "2026-12-21 00:00:00")
TODAY = ("2026-12-19 00:00:00", "2026-12-20 00:00:00")
r, data = api_sched(9001, {"rangeStart": CUR[0], "rangeEnd": CUR[1]})
exp = [22001,22003,22004,22005,22006,22007,22009,22013,22015,22019,22020]
check("OA03 9001 current week exact set incl. end==rangeStart boundary, excl. status=2/0/deleted/role0/role3", ok(r) and idset(data) == exp, idset(data) if data else r)
r, data = api_sched(9001, {"rangeStart": TODAY[0], "rangeEnd": TODAY[1]})
check("OA03 9001 today exact set [22006,22009] (long-running + today; 22019/22020 excluded, 22010 role0)", ok(r) and idset(data) == [22006,22009], idset(data) if data else r)
FULL = ("2025-01-01 00:00:00", "2027-01-01 00:00:00")
r, data = api_sched(9001, {"rangeStart": FULL[0], "rangeEnd": FULL[1]})
e = sched_expected(9001, 9001, False, FULL[0], FULL[1])
hist = [x["id"] for x in data if 20001 <= int(x["id"]) <= 21000] if data else []
check("OA03 1000 history rows all returned for 9001 (2025-01-06..2026-10-17)", ok(r) and len(hist) == 1000, "api_count=%s hist=%s expected=%s" % (len(data) if data else None, len(hist), len(e)))
check("OA03 full-period result equals independent fixture computation", ok(r) and idset(data) == sorted(x["id"] for x in e), "api=%d exp=%d" % (len(data) if data else -1, len(e)))
r, data = api_sched(9007, {"rangeStart": CUR[0], "rangeEnd": CUR[1]})
check("OA03 9007 current week own set [22009,22010,22012,22016,22017]", ok(r) and idset(data) == [22009,22010,22012,22016,22017], idset(data) if data else r)
r, data = api_sched(9001, {"userId": 9007, "rangeStart": "2027-01-01 00:00:00", "rangeEnd": "2027-02-01 00:00:00"})
check("OA03 9001 sees 40 shared schedules owned by 9007 in Jan 2027 (role 2)", ok(r) and idset(data) == list(range(21001, 21041)), "len=%s" % (len(data) if data else None))
r, data = api_sched(9001, {"userId": 9007, "rangeStart": "2027-02-01 00:00:00", "rangeEnd": "2027-03-01 00:00:00"})
check("OA03 privacy: 9001 cannot see 10 private 9007 schedules in Feb 2027 via userId", ok(r) and idset(data) == [], idset(data) if data else r)
r, data = api_sched(9007, {"rangeStart": "2027-02-01 00:00:00", "rangeEnd": "2027-03-01 00:00:00"})
check("OA03 privacy: 9007 sees own 10 private Feb 2027 schedules", ok(r) and idset(data) == list(range(21101, 21111)), idset(data) if data else r)
r, data = api_sched(9001, {"userId": 9003, "rangeStart": "2027-02-01 00:00:00", "rangeEnd": "2027-03-01 00:00:00"})
check("OA03 userId=9003 overreach returns only readable rows", ok(r) and idset(data) == [], idset(data) if data else r)
r, data = api_sched(9007, {"userId": 9001, "rangeStart": CUR[0], "rangeEnd": CUR[1]})
e = sched_expected(9001, 9007, False, CUR[0], CUR[1])
check("OA03 9007 querying userId=9001 filtered to readable (no leak)", ok(r) and idset(data) == sorted(x["id"] for x in e), "api=%s exp=%s" % (idset(data) if data else r, sorted(x['id'] for x in e)))
r, data = api_sched(9001, {"userId": 9001, "rangeStart": CUR[0], "rangeEnd": CUR[1]})
check("OA03 self target explicit userId=9001 same set", ok(r) and idset(data) == exp, idset(data) if data else r)
r, data = api_sched("admin", {"rangeStart": CUR[0], "rangeEnd": CUR[1]})
check("OA03 admin without userId sees only own (0 rows), not all", ok(r) and idset(data) == [], idset(data) if data else r)
r, data = api_sched("admin", {"userId": 9007, "rangeStart": "2027-02-01 00:00:00", "rangeEnd": "2027-03-01 00:00:00"})
check("OA03 admin userId=9007 sees private 10", ok(r) and idset(data) == list(range(21101, 21111)), idset(data) if data else r)
r, data = api_sched(9004, {"rangeStart": CUR[0], "rangeEnd": CUR[1]})
check("OA01 9004 without schedule:query denied", not ok(r), "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")))
# create -> DB persistence -> visibility -> admin cancel
payload = {"name": "QA验证-中文日程", "description": "t5真实联调", "type": 2, "startDate": "2026-12-16",
           "startTime": "2026-12-16T18:00:00", "endDate": "2026-12-16", "endTime": "2026-12-16T19:00:00",
           "precision": 2, "priority": "P1", "participants": [{"userId": 9002, "role": 2}, {"userId": 9003, "role": 3}]}
r = call("POST", "/foray/schedule/create", token=tok(9001), body=payload)
new_sid = r.get("data") if ok(r) else None
check("OA03 9001 create schedule success (with participant 9002/9003)", ok(r) and isinstance(new_sid, int), "id=%s msg=%s" % (new_sid, r.get("msg")))
if new_sid:
    row = one("SELECT owner_user_id,status,deleted,DATE_FORMAT(start_time,'%%Y-%%m-%%d %%H:%%i:%%s'),DATE_FORMAT(end_time,'%%Y-%%m-%%d %%H:%%i:%%s'),name FROM foray_schedule WHERE id=%d" % new_sid) or ""
    parts = dbvals("SELECT user_id,role,deleted FROM foray_schedule_participant WHERE schedule_id=%d ORDER BY user_id" % new_sid)
    check("OA03 created schedule persisted to DB with Chinese name and owner participant", row.split("\t")[:2] == ["9001", "1"] and "QA验证-中文日程" in row and ["9001","1","0"] in parts, row + " parts=" + str(parts))
    r, d9001 = api_sched(9001, {"rangeStart": CUR[0], "rangeEnd": CUR[1]})
    check("OA03 created schedule visible to owner 9001 in week", ok(r) and new_sid in idset(d9001), "present=%s" % (new_sid in (idset(d9001) if d9001 else [])))
    r, d9002 = api_sched(9002, {"rangeStart": CUR[0], "rangeEnd": CUR[1]})
    check("OA03 created schedule visible to participant 9002", ok(r) and new_sid in idset(d9002), "present=%s" % (new_sid in (idset(d9002) if d9002 else [])))
    r, d9007 = api_sched(9007, {"rangeStart": CUR[0], "rangeEnd": CUR[1]})
    check("OA03 created schedule NOT visible to unrelated 9007", ok(r) and new_sid not in idset(d9007), "present=%s" % (new_sid in (idset(d9007) if d9007 else [])))
    r, d9003 = api_sched(9003, {"rangeStart": CUR[0], "rangeEnd": CUR[1]})
    check("OA03 watcher(role=3) 9003 cannot read created schedule", ok(r) and new_sid not in idset(d9003), "present=%s" % (new_sid in (idset(d9003) if d9003 else [])))
    r = call("PUT", "/foray/schedule/cancel", token=tok(9001), body={"id": new_sid, "reason": "t5清理"})
    check("OA03 9001 lacks schedule:update, cancel denied", not ok(r), "http=%s code=%s" % (r.get("http"), r.get("code")))
    r = call("PUT", "/foray/schedule/cancel", token=tok("admin"), body={"id": new_sid, "reason": "t5清理"})
    row = sql("SELECT status FROM foray_schedule WHERE id=%d" % new_sid)
    r2, d9001 = api_sched(9001, {"rangeStart": CUR[0], "rangeEnd": CUR[1]})
    check("OA03 admin cancel persisted status=2 and removed from 9001 list, incl. reminders invalidated", ok(r) and row == "2" and new_sid not in idset(d9001), "cancel=%s status=%s" % (ok(r), row))
    rem = one("SELECT COUNT(*) FROM foray_schedule_reminder WHERE schedule_id=%d AND deleted=0 AND status=0" % new_sid)
    check("OA03 cancelled schedule has no pending reminders", rem == "0", "pending=" + str(rem))
payload_bad = {"name": "x", "type": 1, "startDate": "2026-12-16", "precision": 2}
r = call("POST", "/foray/schedule/create", token=tok(9005), body=payload_bad)
check("OA01 9005 has query but no create; schedule create denied", not ok(r), "http=%s code=%s" % (r.get("http"), r.get("code")))

# ---------- B. procurement read scope/count/amount (OA-04/05/07/12) ----------
print("=== PROCUREMENT READ ===")
apps = []
for r0 in dbvals("SELECT id,application_no,start_user_id,dept_id,business_status,total_amount,process_instance_id,remark,season,category1 FROM foray_procurement_application"):
    apps.append({"id": int(r0[0]), "no": r0[1], "start": int(r0[2]), "dept": int(r0[3]), "status": int(r0[4]),
                 "amount": Decimal(r0[5]), "pid": r0[6], "remark": r0[7], "season": r0[8], "cat": r0[9]})
APPBYID = {a["id"]: a for a in apps}
USERSCOPE = {9001: ("self", None), 9002: ("dept", 9001), 9003: ("all", None), 9004: ("all", None),
             9005: ("dept", 9001), 9006: ("all", None), 9007: ("self", None), 9008: ("dept", 9002)}
def scope_apps(u):
    if u == "admin":
        return list(apps)
    kind, dept = USERSCOPE[u]
    if kind == "all":
        return list(apps)
    if kind == "self":
        return [a for a in apps if a["start"] == u]
    return [a for a in apps if a["dept"] == dept]
def expected_stats(lst, statuses=None):
    scoped = [a for a in lst if statuses is None or a["status"] in statuses]
    counts = {i: sum(1 for a in scoped if a["status"] == i) for i in range(8)}
    inflight = counts[1] + counts[2]
    approved_cnt = counts[3] + counts[6] + counts[7]
    amt = sum((a["amount"] for a in scoped if a["status"] in (3, 6, 7)), Decimal("0"))
    amt = amt.quantize(Decimal("0.01"), rounding=ROUND_HALF_UP)
    return {"total": len(scoped), "counts": counts, "inFlight": inflight, "approved": approved_cnt, "amount": format(amt, ".2f")}
def fetch_all(u, extra=None):
    rows = []; page = 1; total = None
    while True:
        params = {"pageNo": page, "pageSize": 100}
        if extra:
            params.update(extra)
        r = call("GET", "/foray/procurement/application/page", token=tok(u), params=params)
        if not ok(r):
            return r, None, None
        d = r["data"]
        total = d["total"]
        rows.extend(d["list"])
        if len(rows) >= total or not d["list"]:
            break
        page += 1
    return r, rows, total
for u in [9001, 9002, 9003, 9004, 9005, 9006, 9007, 9008, "admin"]:
    r, rows, total = fetch_all(u)
    exp = expected_stats(scope_apps(u))
    exp_ids = sorted(a["id"] for a in scope_apps(u))
    check("OA07 %s page total/ids match independent scope" % u, total == exp["total"] and sorted(x["id"] for x in rows) == exp_ids,
          "api_total=%s expected=%s ids_ok=%s" % (total, exp["total"], sorted(x["id"] for x in rows) == exp_ids))
    rs = call("GET", "/foray/procurement/application/statistics", token=tok(u))
    d = rs.get("data") or {}
    sc = {int(x["status"]): int(x["count"]) for x in d.get("statusCounts", [])}
    cond = (ok(rs) and d.get("totalCount") == exp["total"] and sc == exp["counts"] and d.get("inFlightCount") == exp["inFlight"]
            and d.get("approvedCount") == exp["approved"] and d.get("approvedAmount") == exp["amount"] and len(d.get("statusCounts", [])) == 8)
    check("OA05/12 %s statistics = independent full-scope aggregate (8 statuses, inFlight, approved, amount str)" % u, cond,
          "api=%s exp=%s" % ({k: d.get(k) for k in ("totalCount","inFlightCount","approvedCount","approvedAmount")}, {k: exp[k] for k in ("total","inFlight","approved","amount")}))
# specific 5-role counts
exp_counts = {9001: 60, 9002: 100, 9003: 138, 9004: 138, 9005: 100, 9006: 138, 9007: 38, 9008: 38, "admin": 138}
for u, n in exp_counts.items():
    r = call("GET", "/foray/procurement/application/statistics", token=tok(u))
    check("OA07 five-role count %s == %d" % (u, n), ok(r) and r["data"].get("totalCount") == n, (r.get("data") or {}).get("totalCount"))
# status filters
r = call("GET", "/foray/procurement/application/page", token=tok(9004), params={"pageNo":1,"pageSize":100,"businessStatuses":[1,2]})
d = r.get("data") or {}
exp12 = expected_stats(scope_apps(9004), [1, 2])
check("OA04 businessStatuses=[1,2] page total matches independent scope and all rows in {1,2}", ok(r) and d.get("total") == exp12["total"] and all(x["businessStatus"] in (1,2) for x in d["list"]), "total=%s expected=%s rows=%d" % (d.get("total"), exp12["total"], len(d.get("list", []))))
rs = call("GET", "/foray/procurement/application/statistics", token=tok(9004), params={"businessStatuses":[1,2]})
sd = rs.get("data") or {}
check("OA05 statistics with same filter: totalCount/inFlight = independent aggregate, approved 0, amount 0.00", ok(rs) and sd.get("totalCount")==exp12["total"] and sd.get("inFlightCount")==exp12["inFlight"] and sd.get("approvedCount")==0 and sd.get("approvedAmount")=="0.00", {k: sd.get(k) for k in ("totalCount","inFlightCount","approvedCount","approvedAmount")})
for grp in ([3,6,7], [0]):
    expg = expected_stats(scope_apps(9004), grp)
    rs = call("GET", "/foray/procurement/application/statistics", token=tok(9004), params={"businessStatuses": grp})
    sd = rs.get("data") or {}
    check("OA05 statistics businessStatuses=%s -> total %d amount %s" % (grp, expg["total"], expg["amount"]), ok(rs) and sd.get("totalCount")==expg["total"] and sd.get("approvedAmount")==expg["amount"], {k: sd.get(k) for k in ("totalCount","inFlightCount","approvedCount","approvedAmount")})
r = call("GET", "/foray/procurement/application/statistics", token=tok(9002), params={"businessStatuses":[1]})
sd = r.get("data") or {}
expd = expected_stats(scope_apps(9002), [1])
check("OA04/05 dept 9002 filter status=1 matches independent scope (%d)" % expd["total"], ok(r) and sd.get("totalCount")==expd["total"] and sd.get("inFlightCount")==expd["inFlight"], {k: sd.get(k) for k in ("totalCount","inFlightCount","approvedCount","approvedAmount")})
# invalid filters
for desc, params in [("conflict businessStatus=1 & businessStatuses=[2]", {"businessStatus":1, "businessStatuses":[2]}),
                     ("businessStatuses=[9]", {"businessStatuses":[9]}),
                     ("businessStatus=9", {"businessStatus":9}),
                     ("businessStatuses=[-1]", {"businessStatuses":[-1]})]:
    r = call("GET", "/foray/procurement/application/page", token=tok(9004), params=params)
    check("OA04 invalid filter -> code 400: " + desc, not ok(r) and r.get("code") == 400, "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")))
    rs = call("GET", "/foray/procurement/application/statistics", token=tok(9004), params=params)
    check("OA12 invalid filter -> code 400 on statistics: " + desc, not ok(rs) and rs.get("code") == 400, "http=%s code=%s" % (rs.get("http"), rs.get("code")))
# startUserId must not break scope
for u, su, exp_n in [(9001, 9007, 60), (9007, 9001, 38), (9003, 9007, 38), (9004, 9001, 60), (9002, 9001, 60), (9002, 9007, 0)]:
    r = call("GET", "/foray/procurement/application/statistics", token=tok(u), params={"startUserId": su})
    sd = r.get("data") or {}
    check("OA07 startUserId=%s by %s stays inside scope -> total %d (SELF ignores forged value)" % (su, u, exp_n), ok(r) and sd.get("totalCount") == exp_n, sd.get("totalCount"))
# detail visibility
vis = [(9001, 30001, True), (9001, 30060, True), (9001, 30061, False), (9002, 30061, True), (9002, 30060, True),
       (9002, 30101, False), (9003, 30001, True), (9003, 30138, True), (9004, 30001, True), (9004, 30138, True),
       (9005, 30061, True), (9005, 30101, False), (9006, 30001, True), (9006, 30101, True),
       (9007, 30101, True), (9007, 30001, False), (9008, 30101, True), (9008, 30001, False), ("admin", 30001, True)]
for u, aid, allowed in vis:
    r = call("GET", "/foray/procurement/application/get", token=tok(u), params={"id": aid})
    cond = (ok(r) and r["data"] and r["data"]["id"] == aid and r["data"].get("items") is not None) if allowed else (not ok(r))
    check("OA07 detail visibility user=%s app=%s allowed=%s" % (u, aid, allowed), cond, "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")))
# Chinese data and numeric amount in page row
r = call("GET", "/foray/procurement/application/get", token=tok(9003), params={"id": 30001})
if ok(r):
    a = r["data"]
    row = next(x for x in apps if x["id"] == 30001)
    check("OA05 detail amount numeric totalAmount matches DB with 2 decimals; Chinese season/category/items intact", Decimal(str(a["totalAmount"])) == row["amount"] and a["season"] == row["season"] and a["category1"] == row["cat"] and any("中文" in (it.get("materialName") or "") for it in (a.get("items") or [])), "api_amount=%r db=%s season=%s cat=%s items=%d" % (a["totalAmount"], row["amount"], a["season"], a["category1"], len(a.get("items") or [])))
else:
    check("OA05 detail amount numeric totalAmount matches DB", False, r)

save_results("results_read.json")
sys.exit(1 if any(not x["ok"] for x in RESULTS) else 0)
