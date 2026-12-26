#!/usr/bin/env python3
"""Prepare phase3 QA-only fixtures (users/roles/depts + attendance punches).

Scope: ids 9100-9199 for users, 9151-9167 for roles (9166/9167 are QA-only
finance temp-grant roles), depts 7101-7102.
Never touches 9001-9099 or existing 30001+/40001+/41001+/42001+ fixtures.
Idempotent: removes only QA7 rows, then re-creates them.
"""
import json
import os
import sys
from datetime import datetime, timedelta

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from qa_api import (EVIDENCE, TOKENS, TODAY, amount, as_num, call, create_and_approve_application,
                    dbvals, dstr, one, redis_evict_qa_permission_caches, sql, week_monday)

PW = "$2a$04$.vd8nPeLwxt6hnSzmAoAyul8BOLX7Cib6QhcxRe30rfvrIPQHH1OG"  # synthetic qa default: admin123
USERS = {
    9101: ("qa9101", "QA7申请人", 7101),
    9102: ("qa9102", "QA7成员甲", 7101),
    9103: ("qa9103", "QA7一部负责人", 7101),
    9104: ("qa9104", "QA7财务", 7101),
    9105: ("qa9105", "QA7组长", 7101),
    9106: ("qa9106", "QA7经办", 7102),
    9107: ("qa9107", "QA7成员乙", 7102),
    9108: ("qa9108", "QA7成员丙", 7102),
    9109: ("qa9109", "QA7成员丁", 7101),
    9110: ("qa9110", "QA7二部负责人", 7102),
    9112: ("qa9112", "QA7全队与本人双角色", 7101),
    9113: ("qa9113", "QA7无权限反例", 7102),
}
# role_id: (code, name, data_scope, menus)
ROLES = {
    9151: ("qa7_applicant", "QA7申请人(申请菜单+week查询)", 5, [25702, 25703, 25704, 25706, 25707, 3040]),
    # OA-32: submit/get a real personal correction (3011); no management permissions.
    9152: ("qa7_member", "QA7成员(本人打卡与周查询)", 5, [3011, 3040]),
    9153: ("qa7_leader1", "QA7一部负责人(审批+3043)", 3, [179, 180, 3040, 3043]),
    9154: ("qa7_teamlead", "QA7组长(3043)", 1, [3040, 3043]),
    9155: ("qa7_handler", "QA7经办(week查询)", 5, [3040]),
    9156: ("qa7_member2", "QA7成员2(week查询)", 5, [3040]),
    9157: ("qa7_member8", "QA7成员8(week查询)", 5, [3040]),
    9158: ("qa7_member9", "QA7成员9(week查询)", 5, [3040]),
    9159: ("qa7_leader2", "QA7二部负责人(审批+3043)", 3, [179, 180, 3040, 3043]),
    9160: ("qa7_finance_self", "QA7财务(week查询仅本人)", 5, [3040]),
    9161: ("qa7_all3043", "QA7全队3043", 1, [3040, 3043]),
    9162: ("qa7_self", "QA7本人week查询", 5, [3040]),
    9163: ("qa7_temp3043", "QA7临时3043(7101)", 3, [3040, 3043]),
    9164: ("qa7_no_perm", "QA7无任何菜单权限(反例)", 5, []),
}
# user -> roles (fund roles 25701-25704 are product seed roles, read-only)
USER_ROLES = {
    9101: [25704, 9151], 9102: [25704, 9152], 9103: [9153], 9104: [25701, 9160],
    9105: [25702, 9154], 9106: [25703, 9155], 9107: [9156], 9108: [25704, 9157],
    9109: [25704, 9158], 9110: [9159], 9112: [9161, 9162],
    9113: [9164],
}


def cleanup():
    # Business rows owned by QA7 users/apps (QA env only). Order: ledger/vouchers/idempotency first.
    apps = "SELECT id FROM foray_procurement_application WHERE start_user_id BETWEEN 9100 AND 9199"
    sql(f"""
DELETE FROM foray_procurement_fund_voucher WHERE uploader_user_id BETWEEN 9100 AND 9199 OR application_id IN ({apps});
DELETE FROM foray_procurement_fund_idempotency WHERE operator_id BETWEEN 9100 AND 9199 OR operator_id IN (1) AND biz_domain IN ('qa7') ;
DELETE FROM foray_procurement_reconciliation WHERE application_id IN ({apps}) OR payment_id IN (SELECT id FROM foray_procurement_payment WHERE application_id IN ({apps})) OR repayment_id IN (SELECT id FROM foray_procurement_repayment WHERE payer_user_id BETWEEN 9100 AND 9199 OR handler_user_id BETWEEN 9100 AND 9199) OR refund_id IN (SELECT id FROM foray_procurement_refund WHERE application_id IN ({apps}));
DELETE FROM foray_procurement_receivable_return_item WHERE return_id IN (SELECT id FROM foray_procurement_receivable_return WHERE payer_user_id BETWEEN 9100 AND 9199);
DELETE FROM foray_procurement_receivable_return WHERE payer_user_id BETWEEN 9100 AND 9199;
DELETE FROM foray_procurement_fund_ledger WHERE application_id IN ({apps}) OR operator_id BETWEEN 9100 AND 9199;
DELETE FROM foray_procurement_refund WHERE application_id IN ({apps}) OR id IN (SELECT refund_id FROM foray_procurement_refund_item WHERE payer_user_id BETWEEN 9100 AND 9199);
DELETE FROM foray_procurement_refund_item WHERE payer_user_id BETWEEN 9100 AND 9199 OR application_id IN ({apps});
DELETE FROM foray_procurement_repayment_item WHERE repayment_id IN (SELECT id FROM foray_procurement_repayment WHERE payer_user_id BETWEEN 9100 AND 9199) OR application_id IN ({apps});
DELETE FROM foray_procurement_repayment WHERE payer_user_id BETWEEN 9100 AND 9199 OR handler_user_id BETWEEN 9100 AND 9199;
DELETE FROM foray_procurement_payment WHERE application_id IN ({apps}) OR payer_user_id BETWEEN 9100 AND 9199;
DELETE FROM foray_procurement_purchaser_designation WHERE application_id IN ({apps}) OR purchaser_user_id BETWEEN 9100 AND 9199;
DELETE FROM foray_procurement_purchase WHERE application_id IN ({apps}) OR purchaser_user_id BETWEEN 9100 AND 9199;
DELETE FROM foray_procurement_item WHERE application_id IN ({apps});
DELETE FROM system_notify_message WHERE user_id BETWEEN 9100 AND 9199;
DELETE FROM ACT_RU_TASK WHERE PROC_INST_ID_ IN (SELECT CAST(process_instance_id AS CHAR) FROM foray_procurement_application WHERE start_user_id BETWEEN 9100 AND 9199);
DELETE FROM foray_procurement_application WHERE start_user_id BETWEEN 9100 AND 9199;
DELETE FROM foray_attendance_punch WHERE user_id BETWEEN 9100 AND 9199;
DELETE FROM foray_attendance_leave WHERE user_id BETWEEN 9100 AND 9199;
DELETE FROM foray_attendance_day_row WHERE user_id BETWEEN 9100 AND 9199;
DELETE FROM foray_attendance_settlement_log WHERE week_start_date IN (SELECT week_start_date FROM foray_attendance_weekly_summary WHERE user_id BETWEEN 9100 AND 9199);
DELETE FROM foray_attendance_weekly_summary WHERE user_id BETWEEN 9100 AND 9199;
DELETE FROM system_role_menu WHERE role_id BETWEEN 9151 AND 9167;
DELETE FROM system_user_role WHERE user_id BETWEEN 9100 AND 9199 OR role_id BETWEEN 9151 AND 9167;
DELETE FROM system_users WHERE id BETWEEN 9100 AND 9199;
DELETE FROM system_role WHERE id BETWEEN 9151 AND 9167;
DELETE FROM system_dept WHERE id BETWEEN 7101 AND 7102;
""")


def seed_identity():
    rows = []
    for uid, (un, nick, dept) in USERS.items():
        rows.append(f"({uid},'{un}','{PW}','{nick}',{dept},'1380000{uid}',0,'qa',1)")
    sql("""
INSERT INTO system_dept(id,name,parent_id,sort,leader_user_id,status,creator,tenant_id) VALUES
 (7101,'QA7验收一部',0,11,9103,0,'qa',1),
 (7102,'QA7验收二部',0,12,9110,0,'qa',1);
INSERT INTO system_users(id,username,password,nickname,dept_id,mobile,status,creator,tenant_id) VALUES
""" + ",".join(rows) + ";")
    role_rows = ",".join(
        f"({rid},'{r[1]}','{r[0]}',1,{r[2]},'',0,2,'qa',1)" for rid, r in ROLES.items())
    sql("INSERT INTO system_role(id,name,code,sort,data_scope,data_scope_dept_ids,status,type,creator,tenant_id) VALUES " + role_rows + ";")
    rm = []
    for rid, r in ROLES.items():
        for mid in r[3]:
            rm.append((rid, mid))
    sql("INSERT INTO system_role_menu(role_id,menu_id,creator,tenant_id) VALUES " +
        ",".join(f"({rid},{mid},'qa',1)" for rid, mid in rm) + ";")
    # Add approval process-instance query permissions for approver roles (same as existing fixture pattern).
    sql("INSERT INTO system_role_menu(role_id,menu_id,creator,tenant_id) SELECT r.id,m.id,'qa',1 FROM system_role r CROSS JOIN system_menu m "
        "WHERE r.id IN (9153,9159) AND m.deleted=0 AND m.permission IN ('bpm:process-instance:query','bpm:process-instance-cc:query') AND m.id NOT IN (179,180);")
    # Menu ancestor closure so button permissions survive filterDisableMenus.
    sql("""INSERT INTO system_role_menu(role_id,menu_id,creator,tenant_id) WITH RECURSIVE qa7_menu_ancestors(role_id,menu_id) AS (
 SELECT rm.role_id,m.parent_id FROM system_role_menu rm JOIN system_menu m ON m.id=rm.menu_id
 WHERE rm.role_id BETWEEN 9151 AND 9165 AND rm.deleted=b'0' AND m.parent_id IS NOT NULL AND m.parent_id<>0
 UNION ALL
 SELECT a.role_id,m.parent_id FROM qa7_menu_ancestors a JOIN system_menu m ON m.id=a.menu_id
 WHERE m.parent_id IS NOT NULL AND m.parent_id<>0)
 SELECT DISTINCT a.role_id,a.menu_id,'qa',1 FROM qa7_menu_ancestors a JOIN system_menu m ON m.id=a.menu_id AND m.deleted=b'0'
 WHERE NOT EXISTS (SELECT 1 FROM system_role_menu x WHERE x.role_id=a.role_id AND x.menu_id=a.menu_id AND x.deleted=b'0');""")
    ur = []
    for uid, rids in USER_ROLES.items():
        for rid in rids:
            ur.append((uid, rid))
    sql("INSERT INTO system_user_role(user_id,role_id,creator,tenant_id) VALUES " +
        ",".join(f"({uid},{rid},'qa',1)" for uid, rid in ur) + ";")
    missing = dbvals("SELECT id FROM system_menu WHERE id IN (3011,3040,3043,179,180,25702,25703,25704,25706,25707) AND deleted=0 ORDER BY id")
    print("menus present:", [m[0] for m in missing], flush=True)


def punch(uid, dt, ptype, tag):
    ts = dt.strftime("%Y-%m-%d %H:%M:%S")
    return ("(%d,'%s',%d,1,'qa7-%s','qa',NOW(),'qa',NOW(),0,1)" % (uid, ts, ptype, tag))


def seed_attendance():
    monday = datetime.combine(week_monday(), datetime.min.time())
    rows = []
    # Main member 9102: 13 weeks of weekdays; special days override.
    special_dates = set()
    # D7 week W-6w: only Fri 23:00 and Mon W-5w 01:00; W-6w week total 49h.
    w6 = monday - timedelta(weeks=6)
    w5 = monday - timedelta(weeks=5)
    # D7-b week W-8w: only Sunday 23:00 and Mon W-7w 01:00.
    w8 = monday - timedelta(weeks=8)
    w7 = monday - timedelta(weeks=7)
    skip_days = set()
    for w in (w6, w5, w8, w7):
        for d in range(7):
            skip_days.add(w + timedelta(days=d))
    # W-2w clean week for settle: only Tuesday 09:00-18:00.
    w2 = monday - timedelta(weeks=2)
    for d in range(7):
        skip_days.add(w2 + timedelta(days=d))
    w1 = monday - timedelta(weeks=1)
    for d in range(7):
        skip_days.add(w1 + timedelta(days=d))
    skip_days.add(datetime(2025, 12, 31))
    skip_days.add(datetime(2026, 1, 1))
    for week in range(13):
        wk = monday - timedelta(weeks=week)
        for d in range(5):
            day = wk + timedelta(days=d)
            if day.date() > TODAY or day in skip_days:
                continue
            rows.append((9102, day.replace(hour=9, minute=0, second=0, microsecond=0), 1, "in-%s-%d-%d" % (dstr(day), 9102, week)))
            rows.append((9102, day.replace(hour=18, minute=0, second=0, microsecond=0), 2, "out-%s-%d-%d" % (dstr(day), 9102, week)))
    # Boundary durations: W-4w Mon 1m, Tue 119m, Wed 120m, Thu 239m, Fri 240m
    w4 = monday - timedelta(weeks=4)
    for day, mins in [(w4, 1), (w4 + timedelta(days=1), 119), (w4 + timedelta(days=2), 120),
                      (w4 + timedelta(days=3), 239), (w4 + timedelta(days=4), 240)]:
        for d in range(7):
            if day + timedelta(days=d) in skip_days:
                break
        # remove base punches for this date
        rows = [r for r in rows if not (r[0] == 9102 and dstr(r[1]) == dstr(day))]
        start = day.replace(hour=9, minute=0, second=0, microsecond=0)
        end = start + timedelta(minutes=mins)
        rows.append((9102, start, 1, "b4-in-%s" % dstr(day)))
        rows.append((9102, end, 2, "b4-out-%s" % dstr(day)))
    # W-3w Mon 359m, Tue 360m, Wed 479m, Thu 480m, Fri 59s
    w3 = monday - timedelta(weeks=3)
    for day, mins in [(w3, 359), (w3 + timedelta(days=1), 360), (w3 + timedelta(days=2), 479),
                      (w3 + timedelta(days=3), 480), (w3 + timedelta(days=4), None)]:
        if any(day + timedelta(days=d) in skip_days for d in range(7)):
            pass
        rows = [r for r in rows if not (r[0] == 9102 and dstr(r[1]) == dstr(day))]
        start = day.replace(hour=8, minute=0, second=0, microsecond=0)
        end = start + (timedelta(seconds=59) if mins is None else timedelta(minutes=mins))
        rows.append((9102, start, 1, "b3-in-%s" % dstr(day)))
        rows.append((9102, end, 2, "b3-out-%s" % dstr(day)))
    # D7-a: Fri W-6w 23:00 -> Mon W-5w 01:00
    fri6 = w6 + timedelta(days=4)
    rows.append((9102, fri6.replace(hour=23, minute=0, second=0, microsecond=0), 1, "d7a-in"))
    rows.append((9102, (w5).replace(hour=1, minute=0, second=0, microsecond=0), 2, "d7a-out"))
    # D7-b: Sun W-8w 23:00 -> Mon W-7w 01:00
    sun8 = w8 + timedelta(days=6)
    rows.append((9102, sun8.replace(hour=23, minute=0, second=0, microsecond=0), 1, "d7b-in"))
    rows.append((9102, (w7).replace(hour=1, minute=0, second=0, microsecond=0), 2, "d7b-out"))
    # D7-c: W-2w Tue 09:00-18:00
    tue2 = w2 + timedelta(days=1)
    rows.append((9102, tue2.replace(hour=9, minute=0, second=0, microsecond=0), 1, "d7c-in"))
    rows.append((9102, tue2.replace(hour=18, minute=0, second=0, microsecond=0), 2, "d7c-out"))
    # Other identities: weekdays 09:00-18:00 for all 13 weeks (except 9109 only 6 weeks).
    for uid in (9101, 9104, 9105, 9107, 9108, 9109):
        weeks = 6 if uid == 9109 else 13
        for week in range(weeks):
            wk = monday - timedelta(weeks=week)
            for d in range(5):
                day = wk + timedelta(days=d)
                if day.date() > TODAY:
                    continue
                rows.append((uid, day.replace(hour=9, minute=0, second=0, microsecond=0), 1, "in-%s-%d-%d" % (dstr(day), uid, week)))
                rows.append((uid, day.replace(hour=18, minute=0, second=0, microsecond=0), 2, "out-%s-%d-%d" % (dstr(day), uid, week)))
    # W-1: zero-length (Wed), multi-segment (Thu 09-11 + 13-15) on 9102.
    # OPEN/ORPHAN must not be adjacent events on the same user: the loader pairs
    # consecutive punches across days. Isolate them on 9112 with the only OUT
    # chronologically before the only IN (W-14 orphan, W-1 open).
    w1 = monday - timedelta(weeks=1)
    w14 = monday - timedelta(weeks=14)
    rows.append((9112, (w14 + timedelta(days=0)).replace(hour=18, minute=0, second=0, microsecond=0), 2, "a3-orphan-out-9112"))
    rows.append((9112, (w1 + timedelta(days=0)).replace(hour=9, minute=0, second=0, microsecond=0), 1, "a3-open-in-9112"))
    z = (w1 + timedelta(days=2)).replace(hour=9, minute=0, second=0, microsecond=0)
    rows.append((9102, z, 1, "a3-zero-in"))
    rows.append((9102, z, 2, "a3-zero-out"))
    m1 = (w1 + timedelta(days=3)).replace(hour=9, minute=0, second=0, microsecond=0)
    for t, typ in ((m1, 1), (m1.replace(hour=11), 2), (m1.replace(hour=13), 1), (m1.replace(hour=15), 2)):
        rows.append((9102, t, typ, "a3-multi-%d-%d" % (t.hour, typ)))
    # Cross-year: 2025-12-31 23:30 -> 2026-01-01 00:30 (same ISO week), split 30/30 minutes.
    rows.append((9102, datetime(2025, 12, 31, 23, 30), 1, "a4-newyear-in"))
    rows.append((9102, datetime(2026, 1, 1, 0, 30), 2, "a4-newyear-out"))
    # Leap day 2024-02-29 09:00-10:00 (only visible when the range covers 2024).
    rows.append((9102, datetime(2024, 2, 29, 9, 0), 1, "a4-leap-in"))
    rows.append((9102, datetime(2024, 2, 29, 10, 0), 2, "a4-leap-out"))
    # Full-day leave with no punches: W-9 Wednesday (remove base rows).
    w9 = monday - timedelta(weeks=9)
    leave_no_punch = w9 + timedelta(days=2)
    rows = [r for r in rows if not (r[0] == 9102 and dstr(r[1]) == dstr(leave_no_punch))]
    # Leave for 9102 on W-9w Thursday (has punches, should hasLeave=true and not be counted as exception).
    leave_day = monday - timedelta(weeks=9) + timedelta(days=3)
    if len(rows) > 100:
        chunks = [rows[i:i + 50] for i in range(0, len(rows), 50)]
        for chunk in chunks:
            sql("INSERT INTO foray_attendance_punch(user_id,punch_time,punch_type,source,client_request_id,creator,create_time,updater,update_time,deleted,tenant_id) VALUES " +
                ",".join(punch(u, t, p, tag) for u, t, p, tag in chunk) + ";")
    sql("INSERT INTO foray_attendance_leave(user_id,leave_date,leave_kind,reason,creator,create_time,updater,update_time,deleted,tenant_id) VALUES "
        "(%d,'%s',1,'QA7合成请假','qa',NOW(),'qa',NOW(),0,1),(%d,'%s',2,'QA7合成全天请假','qa',NOW(),'qa',NOW(),0,1);"
        % (9102, dstr(leave_day), 9102, dstr(leave_no_punch)))
    return {"monday": dstr(monday), "w2": dstr(w2), "w3": dstr(w3), "w4": dstr(w4), "w5": dstr(w5),
            "w6": dstr(w6), "w7": dstr(w7), "w8": dstr(w8), "w1": dstr(w1), "w14": dstr(w14),
            "leave_day": dstr(leave_day), "leave_no_punch": dstr(leave_no_punch),
            "cross_year_in": "2025-12-31", "cross_year_out": "2026-01-01", "leap_day": "2024-02-29"}


def evict_permission_caches():
    """Evict only QA-owned permission cache keys after direct SQL seeding.

    This is the AUD-02 fix: system_role_menu/system_user_role inserts bypass the
    service-layer @CacheEvict hooks, so a warm `menu_role_ids:3040` from earlier
    Issue-5 suites would keep new roles (e.g. 9151) unauthorized.  Never flush
    the whole Redis DB - unrelated keys must survive.
    """
    # 9166/9167 are QA-only finance temp-grant roles; 25730/25753/25750/25751 are
    # product menu ids borrowed briefly inside the finance suite, never granted to
    # product roles.  Cleaning a killed run must also evict their cached membership.
    temp_role_ids = [9166, 9167]
    borrowed_menus = {25730, 25753, 25750, 25751}
    menu_ids = sorted({m for r in ROLES.values() for m in r[3]} | {179, 180} | borrowed_menus)
    result = redis_evict_qa_permission_caches(
        user_ids=list(USERS), role_ids=list(ROLES) + temp_role_ids, menu_ids=menu_ids,
        dept_ids=[7101, 7102])
    with open(os.path.join(EVIDENCE, "fixture-cache-eviction.json"), "w", encoding="utf-8") as f:
        json.dump(result, f, ensure_ascii=False, indent=1)
    print("QA7 fixture: targeted permission cache eviction deleted=%d guardIntact=%s" %
          (result["deleted"], result["guardIntact"]), flush=True)
    return result


def main():
    print("QA7 fixture: cleanup", flush=True)
    cleanup()
    seed_identity()
    dates = seed_attendance()
    eviction = evict_permission_caches()
    # Applications are created lazily by finance_api_qa; prepare only base data + IDs.
    meta = {"users": list(USERS), "roles": list(ROLES), "depts": [7101, 7102],
            "attendanceCalendar": dates,
            "cacheEviction": {"deleted": eviction["deleted"], "guardIntact": eviction["guardIntact"],
                              "families": {k: len(v) for k, v in eviction["families"].items()}},
            "generatedAt": datetime.utcnow().isoformat() + "Z"}
    with open(os.path.join(EVIDENCE, "fixture-meta.json"), "w", encoding="utf-8") as f:
        json.dump(meta, f, ensure_ascii=False, indent=1)
    print("QA7 fixture ready:", json.dumps(dates, ensure_ascii=False), flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
