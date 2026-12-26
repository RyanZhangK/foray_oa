#!/usr/bin/env python3
"""Issue 7 phase3 attendance API acceptance (A1-A16, D7, roles).

Synthetic QA7 data only. Range defaults/limits, level boundaries, cross-day /
cross-week / cross-year split, leave, open/orphan sessions, day detail, role
matrix and snapshot version append are asserted against the frozen A2 v1.5
contract. Read endpoints must not write snapshots or versions.
"""
import json
import os
import sys
import traceback
from datetime import date, datetime, timedelta

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from qa_api import (EVIDENCE, TOKENS, TODAY, Results, call, dbvals, dstr, near, one, redis_evict_qa_permission_caches, sql, week_monday)

R = Results("attendance")
META = {}
try:
    with open(os.path.join(EVIDENCE, "fixture-meta.json"), encoding="utf-8") as f:
        META = json.load(f)
except Exception:
    META = {}
CAL = META.get("attendanceCalendar") or {}
MAIN = 9102
READ = 9101
LEADER1 = 9103
FIN = 9104
TEAMLEAD = 9105
HANDLER = 9106
LEADER2 = 9110
ZERO = 9112


def tok(u):
    return TOKENS.get(u)


def hm(user, uid=None, start=None, end=None, target=None):
    """Call /heatmap/my or /heatmap/user; returns response dict."""
    path = "/foray/attendance/heatmap/my" if target is None else "/foray/attendance/heatmap/user"
    params = {}
    if target is not None:
        params["userId"] = target
    if start is not None:
        params["startDate"] = start
    if end is not None:
        params["endDate"] = end
    return call("GET", path, token=tok(uid if uid is not None else user), params=params or None)


def day_detail(uid, date_s, target=None):
    params = {"date": date_s}
    if target is not None:
        params["userId"] = target
    return call("GET", "/foray/attendance/day/detail", token=tok(uid), params=params)


def days_map(r):
    d = r.get("data") or {}
    return {str(x.get("date")): x for x in (d.get("days") or [])}


def get_day(uid, date_s, target=None):
    start = date_s
    r = hm(uid, target=target, start=start, end=date_s)
    if r.get("code") != 0:
        return None
    return days_map(r).get(date_s)


def is_biz_400(r):
    return r.get("http") == 400 or r.get("code") == 400


def test_a1_range_defaults():
    r = hm(READ)
    R.expect_ok("A1 默认查询 200", r, "A1")
    d = r.get("data") or {}
    days = d.get("days") or []
    R.check("A1 默认区间 365 天", len(days) == 365, "len=%d start=%s end=%s" % (len(days), d.get("startDate"), d.get("endDate")), "A1")
    ds = [str(x.get("date")) for x in days]
    R.check("A1 默认 days 升序无重复", ds == sorted(ds) and len(set(ds)) == len(ds), "n=%d" % len(ds), "A1")
    if days:
        first, last = str(days[0]["date"]), str(days[-1]["date"])
        R.check("A1 默认区间 end=today、start=today-364", last == dstr(TODAY) and first == dstr(TODAY - timedelta(days=364)),
                "first=%s last=%s today=%s" % (first, last, dstr(TODAY)), "A1")
    R.check("A1 顶层字段齐全", all(k in d for k in ("startDate", "endDate", "today", "timezone", "userId", "dataSource", "membership", "dataQuality", "summary", "days")),
            sorted(d.keys()), "A1")
    R.check("A1 timezone=Asia/Shanghai", d.get("timezone") == "Asia/Shanghai", d.get("timezone"), "A1")

    for label, params in [
        ("只传 startDate", {"startDate": dstr(TODAY - timedelta(days=3))}),
        ("只传 endDate", {"endDate": dstr(TODAY)}),
        ("非法日期", {"startDate": "2026-02-30", "endDate": "2026-03-01"}),
        ("倒序", {"startDate": "2026-03-10", "endDate": "2026-03-01"}),
        ("跨度>366", {"startDate": "2025-01-01", "endDate": "2026-01-03"}),
    ]:
        rr = hm(READ, start=params.get("startDate"), end=params.get("endDate"))
        R.check("A1 %s -> 400" % label, is_biz_400(rr), "http=%s code=%s msg=%s" % (rr.get("http"), rr.get("code"), rr.get("msg")), "A1")

    # single day + explicit inclusive bounds
    dd = "2026-03-04"
    rr = hm(MAIN, start=dd, end=dd)
    R.expect_ok("A1 单日区间 200", rr, "A1")
    rows = (rr.get("data") or {}).get("days") or []
    R.check("A1 单日区间仅 1 天", [len(rows), str(rows[0].get("date")) if rows else None] == [1, dd], len(rows), "A1")

    # year split
    rr = hm(MAIN, start="2026-01-01", end="2026-01-31")
    R.expect_ok("A1 2026-01 区间 200", rr, "A1")
    rows = (rr.get("data") or {}).get("days") or []
    R.check("A1 1 月区间 31 天", len(rows) == 31, len(rows), "A1")


def test_a2_boundaries():
    # W-4 Mon..Fri: 1,119,120,239,240 ; W-3 Mon..Fri: 359,360,479,480,59s
    w4 = date.fromisoformat(CAL.get("w4", "1970-01-05"))
    w3 = date.fromisoformat(CAL.get("w3", "1970-01-12"))
    expected = {}
    for i, (m, lv) in enumerate([(1, 1), (119, 1), (120, 2), (239, 2), (240, 3)]):
        expected[dstr(w4 + timedelta(days=i))] = (m, lv, m * 60)
    # 59s stays below one effective minute: 0 min/L0 but raw seconds are preserved.
    for i, (m, lv, sec) in enumerate([(359, 3, 359 * 60), (360, 4, 360 * 60), (479, 4, 479 * 60),
                                      (480, 4, 480 * 60), (0, 0, 59)]):
        expected[dstr(w3 + timedelta(days=i))] = (m, lv, sec)
    r = hm(MAIN, start=dstr(w4), end=dstr(w3 + timedelta(days=4)))
    R.expect_ok("A2 边界周查询 200", r, "A2")
    dm = days_map(r)
    for dstr_, (m, lv, sec) in expected.items():
        row = dm.get(dstr_, {})
        R.check("A2 %s effectiveMinutes=%d level=%d sec=%d" % (dstr_, m, lv, sec),
                row.get("effectiveMinutes") == m and row.get("level") == lv and row.get("effectiveSeconds") == sec,
                "actual=%s effM=%s sec=%s level=%s" % (row.get("actualMinutes"), row.get("effectiveMinutes"), row.get("effectiveSeconds"), row.get("level")), "A2")
        R.check("A2 %s actualMinutes==effectiveMinutes" % dstr_, row.get("actualMinutes") == row.get("effectiveMinutes"),
                "actual=%s eff=%s" % (row.get("actualMinutes"), row.get("effectiveMinutes")), "A2")
    # 119m59s / 359m59s boundaries (W-3 Fri 59s covered; W-1 Thu multi 240)
    for d, exp in [(dstr(w4), 1), (dstr(w3 + timedelta(days=4)), 0)]:
        row = dm.get(d, {})
        R.check("A2 %s 出勤天数判定" % d, (exp > 0) == (row.get("effectiveMinutes", 0) > 0), row.get("effectiveMinutes"), "A2")


def test_a3_sessions_exceptions():
    w1 = date.fromisoformat(CAL.get("w1", "1970-01-05"))
    w14 = date.fromisoformat(CAL.get("w14", dstr(w1 - timedelta(weeks=13))))
    mon, tue, wed, thu = [dstr(w1 + timedelta(days=i)) for i in range(4)]
    orphan_day = dstr(w14)
    # OPEN is isolated on 9112: its only punch has one IN after the only OUT (W-14),
    # so cross-day pairing cannot turn it into VALID.
    r = hm(9112, start=mon, end=dstr(w1 + timedelta(days=4)))
    R.expect_ok("A3 W-1 查询 200", r, "A3")
    dm = days_map(r)
    R.check("A3 开放签到 0 分钟且异常", dm.get(mon, {}).get("effectiveMinutes") == 0 and dm.get(mon, {}).get("hasException") is True and dm.get(mon, {}).get("status") == "EXCEPTION",
            {k: dm.get(mon, {}).get(k) for k in ("effectiveMinutes", "hasException", "status", "punchCount")}, "A3")
    # ORPHAN is isolated on 9112 in W-14 (same user, earlier than the W-1 IN).
    ro = hm(9112, start=orphan_day, end=orphan_day)
    R.expect_ok("A3 孤儿日查询 200", ro, "A3")
    dmo = days_map(ro)
    R.check("A3 孤儿签退 0 分钟且异常", dmo.get(orphan_day, {}).get("effectiveMinutes") == 0 and dmo.get(orphan_day, {}).get("hasException") is True and dmo.get(orphan_day, {}).get("status") == "EXCEPTION",
            {k: dmo.get(orphan_day, {}).get(k) for k in ("effectiveMinutes", "hasException", "status", "punchCount")}, "A3")
    # 9102 keeps only zero-length and multi-segment days in W-1 (no adjacent IN/OUT).
    r2 = hm(MAIN, start=mon, end=dstr(w1 + timedelta(days=4)))
    R.expect_ok("A3 W-1 主用户查询 200", r2, "A3")
    dm2 = days_map(r2)
    R.check("A3 零长段不计时无异常", dm2.get(wed, {}).get("effectiveMinutes") == 0 and dm2.get(wed, {}).get("hasException") is False and dm2.get(wed, {}).get("level") == 0,
            {k: dm2.get(wed, {}).get(k) for k in ("effectiveMinutes", "hasException", "status", "level")}, "A3")
    R.check("A3 多段合计 240 分钟 level3", dm2.get(thu, {}).get("effectiveMinutes") == 240 and dm2.get(thu, {}).get("level") == 3,
            {k: dm2.get(thu, {}).get(k) for k in ("effectiveMinutes", "level", "punchCount")}, "A3")
    # day detail sessions (OPEN on W-1 Mon, ORPHAN on W-14 Mon; both isolated on 9112)
    d1 = day_detail(9112, mon)
    R.expect_ok("A3 日详情(开放) 200", d1, "A3")
    dd = d1.get("data") or {}
    states = [s.get("state") for s in (dd.get("sessions") or [])]
    R.check("A3 日详情 sessions 含 OPEN", "OPEN" in states, states, "A3")
    ex = dd.get("exception") or {}
    R.check("A3 开放异常 exception.type=MISSING_CHECKOUT", ex.get("type") == "MISSING_CHECKOUT" and ex.get("handleType") == "CORRECTION",
            ex, "A3")
    d2 = day_detail(9112, orphan_day)
    R.expect_ok("A3 日详情(孤儿) 200", d2, "A3")
    dd2 = d2.get("data") or {}
    states2 = [s.get("state") for s in (dd2.get("sessions") or [])]
    R.check("A3 日详情 sessions 含 ORPHAN", "ORPHAN" in states2, states2, "A3")
    ex2 = dd2.get("exception") or {}
    R.check("A3 孤儿异常 exception.type=ORPHAN_CHECK_OUT", ex2.get("type") == "ORPHAN_CHECK_OUT", ex2, "A3")
    d4 = day_detail(MAIN, thu)
    R.expect_ok("A3 日详情(多段) 200", d4, "A3")
    dd4 = d4.get("data") or {}
    R.check("A3 多段 sessions 2 段 VALID", [s.get("state") for s in (dd4.get("sessions") or [])] == ["VALID", "VALID"],
            [s.get("state") for s in (dd4.get("sessions") or [])], "A3")


def test_a4_cross_days():
    # D7-a Fri W-6 23:00 -> Mon W-5 01:00: Fri 60, Sat 1440, Sun 1440, Mon 60
    w6 = date.fromisoformat(CAL.get("w6", "1970-01-05"))
    w5 = date.fromisoformat(CAL.get("w5", "1970-01-12"))
    fri6 = w6 + timedelta(days=4)
    sat = w6 + timedelta(days=5)
    sun = w6 + timedelta(days=6)
    r = hm(MAIN, start=dstr(fri6), end=dstr(w5))
    R.expect_ok("A4 D7-a 查询 200", r, "A4")
    dm = days_map(r)
    R.check("A4 D7-a 周五 60 / 周六 1440 / 周日 1440 / 周一 60",
            [dm.get(dstr(fri6), {}).get("effectiveMinutes"), dm.get(dstr(sat), {}).get("effectiveMinutes"), dm.get(dstr(sun), {}).get("effectiveMinutes"), dm.get(dstr(w5), {}).get("effectiveMinutes")] == [60, 1440, 1440, 60],
            [dm.get(dstr(x), {}).get("effectiveMinutes") for x in (fri6, sat, sun, w5)], "A4")
    R.check("A4 D7-a 无伪异常", all(not dm.get(dstr(x), {}).get("hasException") for x in (fri6, sat, sun, w5)),
            {dstr(x): dm.get(dstr(x), {}).get("hasException") for x in (fri6, sat, sun, w5)}, "A4")
    # D7-b Sun W-8 23:00 -> Mon W-7 01:00 (60/60, no exception)
    w8 = date.fromisoformat(CAL.get("w8", "1970-01-05"))
    w7 = date.fromisoformat(CAL.get("w7", "1970-01-12"))
    sun8 = w8 + timedelta(days=6)
    r = hm(MAIN, start=dstr(sun8), end=dstr(w7))
    R.expect_ok("A4 D7-b 查询 200", r, "A4")
    dm = days_map(r)
    R.check("A4 D7-b 各 60 分钟", [dm.get(dstr(sun8), {}).get("effectiveMinutes"), dm.get(dstr(w7), {}).get("effectiveMinutes")] == [60, 60],
            [dm.get(dstr(x), {}).get("effectiveMinutes") for x in (sun8, w7)], "A4")
    R.check("A4 D7-b 无异常", not dm.get(dstr(sun8), {}).get("hasException") and not dm.get(dstr(w7), {}).get("hasException"),
            [dm.get(dstr(x), {}).get("hasException") for x in (sun8, w7)], "A4")
    # cross-year 2025-12-31 23:30 -> 2026-01-01 00:30
    r = hm(MAIN, start="2025-12-29", end="2026-01-04")
    R.expect_ok("A4 跨年周查询 200", r, "A4")
    dm = days_map(r)
    R.check("A4 跨年各 30 分钟", [dm.get("2025-12-31", {}).get("effectiveMinutes"), dm.get("2026-01-01", {}).get("effectiveMinutes")] == [30, 30],
            [dm.get("2025-12-31", {}).get("effectiveMinutes"), dm.get("2026-01-01", {}).get("effectiveMinutes")], "A4")
    # leap day 2024-02-29 09:00-10:00
    r = hm(MAIN, start="2024-02-29", end="2024-02-29")
    R.expect_ok("A4 闰日单日查询 200", r, "A4")
    dm = days_map(r)
    R.check("A4 闰日 60 分钟 level1", dm.get("2024-02-29", {}).get("effectiveMinutes") == 60 and dm.get("2024-02-29", {}).get("level") == 1,
            dm.get("2024-02-29", {}).get("effectiveMinutes"), "A4")


def test_a5_leave():
    leave_np = CAL.get("leave_no_punch")
    leave_day = CAL.get("leave_day")
    if not leave_np or not leave_day:
        R.check("A5 请假夹具存在", False, "meta 缺少 leave_no_punch/leave_day", "A5")
        return
    w9 = date.fromisoformat(CAL.get("monday")) - timedelta(weeks=9)
    r = hm(MAIN, start=dstr(w9), end=dstr(w9 + timedelta(days=6)))
    R.expect_ok("A5 W-9 查询 200", r, "A5")
    dm = days_map(r)
    R.check("A5 全天请假无打卡: hasLeave 且不计出勤", dm.get(leave_np, {}).get("hasLeave") is True and dm.get(leave_np, {}).get("effectiveMinutes") == 0 and dm.get(leave_np, {}).get("level") == 0,
            {k: dm.get(leave_np, {}).get(k) for k in ("hasLeave", "effectiveMinutes", "level", "status")}, "A5")
    R.check("A5 请假+出勤并存: hasLeave 且计 540 分钟", dm.get(leave_day, {}).get("hasLeave") is True and dm.get(leave_day, {}).get("effectiveMinutes") == 540,
            {k: dm.get(leave_day, {}).get(k) for k in ("hasLeave", "effectiveMinutes", "status")}, "A5")
    R.check("A5 请假当日不计异常", not dm.get(leave_np, {}).get("hasException") and not dm.get(leave_day, {}).get("hasException"),
            {d: dm.get(d, {}).get("hasException") for d in (leave_np, leave_day)}, "A5")
    R.check("A5 summary.leaveDays=2", (r.get("data") or {}).get("summary", {}).get("leaveDays") == 2,
            (r.get("data") or {}).get("summary", {}).get("leaveDays"), "A5")
    d = day_detail(MAIN, leave_day)
    R.expect_ok("A5 请假日详情 200", d, "A5")
    dd = d.get("data") or {}
    R.check("A5 日详情 leaves 含该日", any(str(x.get("leaveDate")) == leave_day for x in (dd.get("leaves") or [])), len(dd.get("leaves") or []), "A5")
    R.check("A5 请假异常 counted=false 或 exception=null", dd.get("exception") is None and all(not e.get("counted", False) for e in (dd.get("exceptions") or [])),
            {"exception": dd.get("exception"), "exceptions": dd.get("exceptions")}, "A5")


def version_rows(uid, wstart):
    rows = dbvals("SELECT id,calculation_version,worked_minutes,anomaly_minutes,CAST(met_required AS UNSIGNED),create_time FROM foray_attendance_weekly_summary WHERE user_id=%d AND week_start_date='%s' AND deleted=0 ORDER BY calculation_version" % (uid, wstart))
    return rows


def test_a6_a7_versions():
    w2 = CAL.get("w2")
    if not w2:
        R.check("A6 W-2 夹具存在", False, "meta 缺少 w2", "A6")
        return
    before = version_rows(MAIN, w2)
    settle = call("POST", "/foray/attendance/week/settle", token=tok("admin"), body={"weekStartDate": w2, "userId": MAIN})
    R.expect_ok("A6 显式 settle 200", settle, "A6")
    rows1 = version_rows(MAIN, w2)
    R.check("A6 settle 生成 v1", len(rows1) == 1 and str(rows1[0][1]) == "1", rows1, "A6")
    v1_id, v1_sec, v1_time = rows1[0][0], rows1[0][2], rows1[0][5]
    # repeat settle must reuse, not append
    settle2 = call("POST", "/foray/attendance/week/settle", token=tok("admin"), body={"weekStartDate": w2, "userId": MAIN})
    R.expect_ok("A6 重复 settle 200", settle2, "A6")
    rows1b = version_rows(MAIN, w2)
    R.check("A6 重复 settle 不新增版本", len(rows1b) == 1 and rows1b[0][0] == v1_id, rows1b, "A6")
    # read endpoints must not write versions
    cnt_before = int(one("SELECT COUNT(*) FROM foray_attendance_weekly_summary WHERE user_id=%d AND deleted=0" % MAIN) or 0)
    daycnt_before = int(one("SELECT COUNT(*) FROM foray_attendance_day_row WHERE user_id=%d AND deleted=0" % MAIN) or 0)
    hm(MAIN, start=w2, end=dstr(date.fromisoformat(w2) + timedelta(days=6)))
    day_detail(MAIN, dstr(date.fromisoformat(w2) + timedelta(days=1)))
    cnt_after = int(one("SELECT COUNT(*) FROM foray_attendance_weekly_summary WHERE user_id=%d AND deleted=0" % MAIN) or 0)
    daycnt_after = int(one("SELECT COUNT(*) FROM foray_attendance_day_row WHERE user_id=%d AND deleted=0" % MAIN) or 0)
    R.check("A6 读接口不写版本/日行", [cnt_before, daycnt_before] == [cnt_after, daycnt_after],
            [cnt_before, daycnt_before, cnt_after, daycnt_after], "A6")
    # settled day shows snapshot source
    tue = dstr(date.fromisoformat(w2) + timedelta(days=1))
    row = get_day(MAIN, tue) or {}
    R.check("A6 已结算日 dataSource=SETTLED/settled=true", row.get("dataSource") == "SETTLED" and row.get("settled") is True and row.get("effectiveMinutes") == 540,
            {k: row.get(k) for k in ("dataSource", "settled", "effectiveMinutes", "reconciled")}, "A6")
    # modify punches (QA env synthetic) then explicitly settle -> v2, v1 preserved
    sql("INSERT INTO foray_attendance_punch(user_id,punch_time,punch_type,source,client_request_id,creator,create_time,updater,update_time,deleted,tenant_id) VALUES "
        "(%d,'%s 09:00:00',1,1,'qa7-a6-monday-in','qa',NOW(),'qa',NOW(),0,1),(%d,'%s 18:00:00',2,1,'qa7-a6-monday-out','qa',NOW(),'qa',NOW(),0,1);"
        % (MAIN, w2, MAIN, w2))
    settle3 = call("POST", "/foray/attendance/week/settle", token=tok("admin"), body={"weekStartDate": w2, "userId": MAIN})
    R.expect_ok("A6 变更后 settle 200", settle3, "A6")
    rows2 = version_rows(MAIN, w2)
    R.check("A6 追加 v2 (max+1)", len(rows2) == 2 and [str(r[1]) for r in rows2] == ["1", "2"], [(r[0], r[1], r[2]) for r in rows2], "A6")
    v1_after = [r for r in rows2 if str(r[1]) == "1"][0]
    R.check("A6 v1 旧版本不可变", (v1_after[0], v1_after[2], v1_after[5]) == (v1_id, v1_sec, v1_time),
            {"before": (v1_id, v1_sec, v1_time), "after": (v1_after[0], v1_after[2], v1_after[5])}, "A6")
    # latest version read by heatmap/day detail
    row2 = get_day(MAIN, tue) or {}
    R.check("A7 热力图读取最新版本 v2", row2.get("effectiveMinutes") == 540 and row2.get("dataSource") == "SETTLED", row2.get("effectiveMinutes"), "A7")
    # Negative boundary: 1080 < default required 1800 => metRequired=0/qualified=0.
    rows3 = version_rows(MAIN, w2)
    R.check("A7 负边界 1080<1800 -> latest met_required=0", len(rows3) == 2 and str(rows3[-1][4]) == "0",
            [(r[1], r[2], r[4]) for r in rows3], "A7")
    r = hm(MAIN, start=w2, end=dstr(date.fromisoformat(w2) + timedelta(days=6)))
    s = (r.get("data") or {}).get("summary") or {}
    R.check("A7 负边界 summary settledWeeks=1/qualifiedWeeks=0/unsettled=0/unfinished=0",
            [s.get("settledWeeks"), s.get("qualifiedWeeks"), s.get("unsettledWeeks"), s.get("unfinishedWeeks")] == [1, 0, 0, 0],
            {k: s.get(k) for k in ("settledWeeks", "qualifiedWeeks", "unsettledWeeks", "unfinishedWeeks")}, "A7")
    # Positive inclusive boundary: add exactly 720 min (Wed 540 + Thu 180) => 1800.
    w2d = date.fromisoformat(w2)
    wed = dstr(w2d + timedelta(days=2))
    thu = dstr(w2d + timedelta(days=3))
    sql("INSERT INTO foray_attendance_punch(user_id,punch_time,punch_type,source,client_request_id,creator,create_time,updater,update_time,deleted,tenant_id) VALUES "
        "(%d,'%s 09:00:00',1,1,'qa7-a7-wed-in','qa',NOW(),'qa',NOW(),0,1),(%d,'%s 18:00:00',2,1,'qa7-a7-wed-out','qa',NOW(),'qa',NOW(),0,1),"
        "(%d,'%s 09:00:00',1,1,'qa7-a7-thu-in','qa',NOW(),'qa',NOW(),0,1),(%d,'%s 12:00:00',2,1,'qa7-a7-thu-out','qa',NOW(),'qa',NOW(),0,1);"
        % (MAIN, wed, MAIN, wed, MAIN, thu, MAIN, thu))
    settle4 = call("POST", "/foray/attendance/week/settle", token=tok("admin"), body={"weekStartDate": w2, "userId": MAIN})
    R.expect_ok("A7 补足到 1800 后 settle 200", settle4, "A7")
    rows4 = version_rows(MAIN, w2)
    R.check("A7 正边界 1800>=1800 -> latest met_required=1", len(rows4) == 3 and str(rows4[-1][4]) == "1",
            [(r[1], r[2], r[4]) for r in rows4], "A7")
    r = hm(MAIN, start=w2, end=dstr(w2d + timedelta(days=6)))
    s = (r.get("data") or {}).get("summary") or {}
    R.check("A7 正边界 summary settledWeeks=1/qualifiedWeeks=1/unsettled=0/unfinished=0",
            [s.get("settledWeeks"), s.get("qualifiedWeeks"), s.get("unsettledWeeks"), s.get("unfinishedWeeks")] == [1, 1, 0, 0],
            {k: s.get(k) for k in ("settledWeeks", "qualifiedWeeks", "unsettledWeeks", "unfinishedWeeks")}, "A7")


def test_a8_empty():
    r = hm(ZERO, start="2020-01-01", end="2020-01-31")
    R.expect_ok("A8 无打卡区间 200", r, "A8")
    d = r.get("data") or {}
    s = d.get("summary") or {}
    days = d.get("days") or []
    R.check("A8 全 L0/0 分钟", all(x.get("effectiveMinutes") == 0 and x.get("level") == 0 for x in days) and len(days) == 31,
            {"n": len(days), "nonzero": [x.get("date") for x in days if x.get("effectiveMinutes")]}, "A8")
    R.check("A8 summary 无 NaN/全天数 0", all(s.get(k) == 0 for k in ("attendanceDays", "effectiveSeconds", "effectiveMinutes", "currentStreak", "longestStreak", "averageDailyMinutes", "qualifiedWeeks", "settledWeeks", "leaveDays")),
            s, "A8")
    raw = json.dumps(d, ensure_ascii=False)
    R.check("A8 JSON 无 NaN/Infinity", "NaN" not in raw and "Infinity" not in raw, "", "A8")


def test_a9_streak():
    r = hm(MAIN)
    R.expect_ok("A9 默认查询 200", r, "A9")
    d = r.get("data") or {}
    s = d.get("summary") or {}
    days = d.get("days") or []
    att = sorted(str(x.get("date")) for x in days if (x.get("effectiveMinutes") or 0) > 0 and str(x.get("date")) <= dstr(TODAY))
    longest = 0
    run = 0
    prev = None
    for ds in att:
        cur = date.fromisoformat(ds)
        if prev is not None and cur == prev + timedelta(days=1):
            run += 1
        else:
            run = 1
        longest = max(longest, run)
        prev = cur
    cur_streak = 0
    if att:
        cur = date.fromisoformat(att[-1])
        aset = set(att)
        while dstr(cur) in aset:
            cur_streak += 1
            cur -= timedelta(days=1)
    R.check("A9 currentStreak 由 days 独立重算一致", s.get("currentStreak") == cur_streak, {"api": s.get("currentStreak"), "calc": cur_streak, "last": att[-1] if att else None}, "A9")
    R.check("A9 longestStreak 由 days 独立重算一致", s.get("longestStreak") == longest, {"api": s.get("longestStreak"), "calc": longest}, "A9")
    R.check("A9 currentStreakEndDate=最后出勤日", (s.get("currentStreakEndDate") or None) == (att[-1] if att else None), {"api": s.get("currentStreakEndDate"), "last": att[-1] if att else None}, "A9")
    # 59s day must not count as attendance (W-3 Fri)
    w3 = date.fromisoformat(CAL.get("w3", "1970-01-12"))
    f = dstr(w3 + timedelta(days=4))
    row = get_day(MAIN, f) or {}
    R.check("A9 59 秒日不计出勤", row.get("effectiveMinutes") == 0 and row.get("effectiveSeconds", 0) < 60 and row.get("level") == 0,
            {k: row.get(k) for k in ("effectiveSeconds", "effectiveMinutes", "level")}, "A9")


def test_a10_mask_future():
    tmr = dstr(TODAY + timedelta(days=1))
    r = hm(MAIN, start=dstr(TODAY), end=tmr)
    R.expect_ok("A10 含未来日查询 200", r, "A10")
    dm = days_map(r)
    f = dm.get(tmr, {})
    R.check("A10 未来日 200 且 FUTURE 掩码", f.get("status") == "FUTURE" and f.get("dataSource") == "NONE" and f.get("effectiveMinutes") == 0 and f.get("settled") is False,
            {k: f.get(k) for k in ("status", "dataSource", "effectiveMinutes", "settled", "level")}, "A10")
    R.check("A10 今日数据存在且非未来", dm.get(dstr(TODAY), {}).get("status") != "FUTURE", dm.get(dstr(TODAY), {}).get("status"), "A10")
    R.check("A10 顶层 membership 字段", isinstance((r.get("data") or {}).get("membership"), dict), (r.get("data") or {}).get("membership"), "A10")
    # rest day attendance counts as PRESENT and restDay=true (D7-a Saturday)
    w6 = date.fromisoformat(CAL.get("w6", "1970-01-05"))
    sat = dstr(w6 + timedelta(days=5))
    row = get_day(MAIN, sat) or {}
    R.check("A10 休息日有打卡计出勤并标 restDay", row.get("restDay") is True and row.get("effectiveMinutes") == 1440 and row.get("status") == "PRESENT",
            {k: row.get(k) for k in ("restDay", "effectiveMinutes", "status")}, "A10")
    # day detail future -> 200 masked
    d = day_detail(MAIN, tmr)
    R.expect_ok("A10 未来日日详情 200", d, "A10")
    dd = d.get("data") or {}
    R.check("A10 未来日详情 status=FUTURE/dataSource=NONE", dd.get("status") == "FUTURE" and dd.get("dataSource") == "NONE" and dd.get("effectiveMinutes") == 0,
            {k: dd.get(k) for k in ("status", "dataSource", "effectiveMinutes")}, "A10")


def test_a11_detail():
    leave_np = CAL.get("leave_no_punch")
    w1 = date.fromisoformat(CAL.get("w1", "1970-01-05"))
    r = day_detail(9112, dstr(w1))
    R.expect_ok("A11 开放日日详情 200", r, "A11")
    d = r.get("data") or {}
    need = ("userId", "date", "weekday", "today", "timezone", "status", "dataSource", "level", "week", "membership", "punches", "sessions", "leaves", "corrections", "exceptions", "exception", "calculationVersion")
    R.check("A11 日详情字段齐全", all(k in d for k in need), [k for k in need if k not in d], "A11")
    R.check("A11 缺失 date -> 400", is_biz_400(call("GET", "/foray/attendance/day/detail", token=tok(9112), params={})), "", "A11")
    R.check("A11 非法 date -> 400", is_biz_400(call("GET", "/foray/attendance/day/detail", token=tok(9112), params={"date": "2026-13-40"})), "", "A11")
    p = (d.get("punches") or [{}])[0]
    R.check("A11 punches 字段齐全且无 deviceId", all(k in p for k in ("id", "punchTime", "punchType", "source", "status", "correctedFromId", "correctionNote")) and "deviceId" not in p,
            sorted(p.keys()), "A11")
    R.check("A11 sessions 字段齐全", all(all(k in s for k in ("checkInAt", "checkOutAt", "state", "durationSeconds", "startAt", "endAt", "attributedSeconds")) for s in (d.get("sessions") or [])),
            [sorted(s.keys()) for s in (d.get("sessions") or [])], "A11")
    R.check("A11 week 对象字段齐全", isinstance(d.get("week"), dict) and all(k in d["week"] for k in ("weekStartDate", "weekEndDate", "settled", "dataSource", "calculationVersion")),
            d.get("week"), "A11")
    R.check("A11 exception 无 message 字段", isinstance(d.get("exception"), dict) and "message" not in d["exception"], d.get("exception"), "A11")
    # leave day detail fields
    if leave_np:
        dl = day_detail(MAIN, leave_np)
        dd = dl.get("data") or {}
        R.expect_ok("A11 请假日详情 200", dl, "A11")
        R.check("A11 leaves 字段 {id,leaveDate,leaveKind,reason}", all(all(k in x for k in ("id", "leaveDate", "leaveKind", "reason")) for x in (dd.get("leaves") or [])),
                dd.get("leaves"), "A11")


def test_a12_roles():
    cases = [
        (READ, None, 200), (READ, 9102, 403), (READ, 9107, 403),
        (LEADER1, 9101, 200), (LEADER1, 9102, 200), (LEADER1, 9104, 200), (LEADER1, 9109, 200), (LEADER1, 9107, 403),
        (LEADER2, 9107, 200), (LEADER2, 9108, 200), (LEADER2, 9101, 403),
        (TEAMLEAD, 9102, 200), (TEAMLEAD, 9107, 200),
        (FIN, 9101, 403), (HANDLER, 9102, 403), (MAIN, 9107, 403),
    ]
    for uid, target, want in cases:
        r = hm(uid, target=target, start="2026-03-01", end="2026-03-31")
        if want == 200:
            R.check("A12 %d -> user %s 允许" % (uid, target), r.get("code") == 0, "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")), "A12")
        else:
            R.check("A12 %d -> user %s 403" % (uid, target), r.get("code") == 403 or r.get("http") == 403,
                    "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")), "A12")
    # self via /user equals /my
    a = hm(READ, target=READ, start="2026-03-01", end="2026-03-31").get("data") or {}
    b = hm(READ, start="2026-03-01", end="2026-03-31").get("data") or {}
    R.check("A12 本人 /user 与 /my 同值", [x.get("effectiveMinutes") for x in a.get("days", [])] == [x.get("effectiveMinutes") for x in b.get("days", [])],
            {"user": len(a.get("days", [])), "my": len(b.get("days", []))}, "A12")
    # /my ignores userId param
    c = call("GET", "/foray/attendance/heatmap/my", token=tok(READ), params={"userId": 9102, "startDate": "2026-03-01", "endDate": "2026-03-31"}).get("data") or {}
    R.check("A12 /my 忽略 userId（仍为本人）", c.get("userId") == READ and [x.get("effectiveMinutes") for x in c.get("days", [])] == [x.get("effectiveMinutes") for x in b.get("days", [])], c.get("userId"), "A12")
    # anonymous 401
    r = call("GET", "/foray/attendance/heatmap/my")
    R.check("A12 匿名 401", r.get("http") == 401 or r.get("code") == 401, "http=%s code=%s" % (r.get("http"), r.get("code")), "A12")
    # user missing userId -> 400
    r = call("GET", "/foray/attendance/heatmap/user", token=tok(LEADER1), params={"startDate": "2026-03-01", "endDate": "2026-03-31"})
    R.check("A12 /heatmap/user 缺 userId -> 400", is_biz_400(r), "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")), "A12")
    # members: self only vs team; ordering deptId asc null last, userId asc; no args
    m1 = call("GET", "/foray/attendance/heatmap/members", token=tok(READ))
    R.expect_ok("A12 普通成员 members 200", m1, "A12")
    lst = m1.get("data") or []
    R.check("A12 普通成员 members 仅本人", [int(x["userId"]) for x in lst] == [READ] and all(k in lst[0] for k in ("userId", "nickname", "deptId", "deptName", "userStatus", "self")), lst, "A12")
    m2 = call("GET", "/foray/attendance/heatmap/members", token=tok(LEADER1))
    R.expect_ok("A12 9103 members 200", m2, "A12")
    l2 = m2.get("data") or []
    ids = [int(x["userId"]) for x in l2]
    R.check("A12 9103 members 仅 7101 且含本部门", 9107 not in ids and 9101 in ids and 9102 in ids and 9104 in ids and 9109 in ids, ids, "A12")
    key = lambda x: (x.get("deptId") is None, x.get("deptId") or 0, int(x["userId"]))
    R.check("A12 members 排序 deptId asc(null 最后),userId asc", l2 == sorted(l2, key=key), ids, "A12")
    R.check("A12 members 不含排名/汇总字段", all(set(x.keys()) <= {"userId", "nickname", "deptId", "deptName", "userStatus", "self"} for x in l2), sorted(set().union(*[set(x.keys()) for x in l2])) if l2 else [], "A12")
    m3 = call("GET", "/foray/attendance/heatmap/members", token=tok(TEAMLEAD))
    R.expect_ok("A12 9105 members 200", m3, "A12")
    ids3 = {int(x["userId"]) for x in (m3.get("data") or [])}
    R.check("A12 9105 members 全队", {9101, 9102, 9107, 9108, 9109, 9110} <= ids3, sorted(ids3), "A12")
    # ignored params do not alter range or fail
    m4 = call("GET", "/foray/attendance/heatmap/members", token=tok(LEADER1), params={"startDate": "2020-01-01", "endDate": "2020-01-02", "userId": 9107})
    R.check("A12 members 传参被忽略且范围不变", m4.get("code") == 0 and [int(x["userId"]) for x in (m4.get("data") or [])] == ids, "http=%s code=%s" % (m4.get("http"), m4.get("code")), "A12")
    # 3043 ALL + SELF user 9112 sees all
    r = hm(ZERO, target=9101, start="2026-03-01", end="2026-03-31")
    R.check("A12 3043 ALL + SELF 可看全部", r.get("code") == 0, "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")), "A12")
    # 9104 + temp 3043(dept 7101) sees 7101, not 9107
    try:
        sql("INSERT INTO system_role(id,name,code,sort,data_scope,data_scope_dept_ids,status,type,creator,tenant_id) VALUES (9165,'QA7临时3043b','qa7_temp3043b',1,3,'',0,2,'qa',1);"
            "INSERT INTO system_role_menu(role_id,menu_id,creator,tenant_id) VALUES (9165,3040,'qa',1),(9165,3043,'qa',1);"
            "INSERT INTO system_user_role(user_id,role_id,creator,tenant_id) VALUES (9104,9165,'qa',1);")
        redis_evict_qa_permission_caches(user_ids=[9104], role_ids=[9165], menu_ids=[3040, 3043])
        r1 = hm(FIN, target=9101, start="2026-03-01", end="2026-03-31")
        r2 = hm(FIN, target=9107, start="2026-03-01", end="2026-03-31")
        R.check("A12 9104+第二角色3043(7101) 可看 7101", r1.get("code") == 0, "http=%s code=%s msg=%s" % (r1.get("http"), r1.get("code"), r1.get("msg")), "A12")
        R.check("A12 9104+第二角色3043(7101) 不可看 9107", r2.get("code") == 403 or r2.get("http") == 403, "http=%s code=%s msg=%s" % (r2.get("http"), r2.get("code"), r2.get("msg")), "A12")
    finally:
        for q in ("DELETE FROM system_user_role WHERE user_id=9104 AND role_id=9165;",
                  "DELETE FROM system_role_menu WHERE role_id=9165;",
                  "DELETE FROM system_role WHERE id=9165;"):
            try:
                sql(q)
            except Exception:
                pass
        try:
            redis_evict_qa_permission_caches(user_ids=[9104], role_ids=[9165], menu_ids=[3040, 3043])
        except Exception:
            pass
    # invalid target / other dept not leak
    r = hm(LEADER1, target=99999999, start="2026-03-01", end="2026-03-31")
    R.check("A12 不存在目标不泄漏(403/业务拒绝)", r.get("code") == 403 or r.get("http") == 403 or r.get("code") not in (0,), "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")), "A12")


def test_a15_workbench():
    """OA-32's three live projections: own advance, 13-week heatmap, month summary."""
    advance = call("GET", "/foray/procurement/advance/my-summary", token=tok(MAIN))
    a = advance.get("data") or {}
    R.check("A15 本人待归还摘要含金额与笔数", advance.get("code") == 0
            and a.get("pendingReturnAmount") is not None and isinstance(a.get("unsettledCount"), int),
            {"http": advance.get("http"), "code": advance.get("code"),
             "amount": a.get("pendingReturnAmount"), "count": a.get("unsettledCount")}, "A15")

    start, end = dstr(TODAY - timedelta(days=84)), dstr(TODAY)
    result = hm(MAIN, start=start, end=end)
    data = result.get("data") or {}
    days = data.get("days") or []
    summary = data.get("summary") or {}
    R.check("A15 本人近13周热力图范围与天数正确", result.get("code") == 0
            and int(data.get("userId") or 0) == MAIN and data.get("startDate") == start
            and data.get("endDate") == end
            and [row.get("date") for row in days] == [dstr(TODAY - timedelta(days=i)) for i in range(84, -1, -1)],
            {"http": result.get("http"), "code": result.get("code"), "userId": data.get("userId"),
             "startDate": data.get("startDate"), "endDate": data.get("endDate"), "days": len(days)}, "A15")
    month = end[:7]
    month_days = [row for row in days if str(row.get("date", "")).startswith(month + "-")]
    R.check("A15 同一热力图响应含本月出勤摘要", summary.get("month") == month
            and len(month_days) == TODAY.day
            and isinstance(summary.get("monthAttendanceDays"), int)
            and isinstance(summary.get("monthEffectiveMinutes"), int)
            and summary["monthAttendanceDays"] == sum(row["effectiveMinutes"] > 0 for row in month_days)
            and summary["monthEffectiveMinutes"] == sum(row["effectiveSeconds"] for row in month_days) // 60,
            {"monthAttendanceDays": summary.get("monthAttendanceDays"),
             "monthEffectiveMinutes": summary.get("monthEffectiveMinutes")}, "A15")


def test_a16_contract():
    r = hm(MAIN)
    d = r.get("data") or {}
    s = d.get("summary") or {}
    need = ("attendanceDays", "effectiveSeconds", "effectiveMinutes", "actualMinutes", "currentStreak", "currentStreakEndDate", "longestStreak", "averageDailyMinutes",
            "qualifiedWeeks", "settledWeeks", "unsettledWeeks", "unfinishedWeeks", "leaveDays", "month", "monthAttendanceDays", "monthEffectiveSeconds", "monthEffectiveMinutes")
    R.check("A16 summary 字段齐全", all(k in s for k in need), [k for k in need if k not in s], "A16")
    row = (d.get("days") or [{}])[0]
    need_day = ("date", "weekday", "actualMinutes", "effectiveMinutes", "effectiveSeconds", "level", "punchCount", "status", "hasLeave", "hasCorrection", "hasException", "restDay", "settled", "dataSource", "firstCheckInAt", "lastCheckOutAt", "realtimeEffectiveSeconds", "reconciled")
    R.check("A16 day 字段齐全", all(k in row for k in need_day), [k for k in need_day if k not in row], "A16")
    R.check("A16 dataQuality 字段", isinstance(d.get("dataQuality"), dict), d.get("dataQuality"), "A16")
    R.check("A16 默认 9102 userId=9102", int(d.get("userId") or 0) == MAIN, d.get("userId"), "A16")
    # fields of member list checked in A12
    R.check("A16 日详情任意合法日期(2019-01-01) 200", day_detail(MAIN, "2019-01-01").get("code") == 0, day_detail(MAIN, "2019-01-01").get("code"), "A16")


def main():
    try:
        TOKENS.get("admin")
        for u in (MAIN, READ, LEADER1, FIN, TEAMLEAD, HANDLER, LEADER2, ZERO):
            TOKENS.get(u)
        test_a1_range_defaults()
        test_a2_boundaries()
        test_a3_sessions_exceptions()
        test_a4_cross_days()
        test_a5_leave()
        test_a6_a7_versions()
        test_a8_empty()
        test_a9_streak()
        test_a10_mask_future()
        test_a11_detail()
        test_a12_roles()
        test_a15_workbench()
        test_a16_contract()
    except Exception as e:
        R.check("SUITE 未捕获异常", False, "%s: %s | %s" % (type(e).__name__, e, traceback.format_exc()[-1500:]), "infra")
    # dump a compact heatmap sample for report / acceptance index
    try:
        sm = hm(MAIN).get("data") or {}
        with open(os.path.join(EVIDENCE, "heatmap-9102-default.json"), "w", encoding="utf-8") as f:
            json.dump({"startDate": sm.get("startDate"), "endDate": sm.get("endDate"), "today": sm.get("today"),
                       "summary": sm.get("summary"), "days": (sm.get("days") or [])[-14:]}, f, ensure_ascii=False, indent=1)
    except Exception:
        pass
    sys.exit(1 if R.summary() else 0)


if __name__ == "__main__":
    main()
