#!/usr/bin/env python3
"""Empty-database migration verification: init baseline -> UP x2 -> DOWN x2 -> UP.

Covers the incremental migrations:
  - sql/mysql/foray_procurement_reconcile.sql (audit table, menu 25710, maintenance role menus)
  - sql/mysql/foray_attendance_rule_grades.sql (grade columns/table, Chinese seed rules)
  - sql/mysql/foray_attendance_week_team_menu.sql (menu 3043, no role grants, conflict handling)

Verifies idempotency, rollback, Chinese text and amounts preserve the business rows.
Uses a throw-away database in the isolated Compose MySQL; never touches the app DB.
"""
import os, re, sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from lib import err_brief, EVIDENCE, DB_NAME, check, one, save_results, sql

ROOT = os.path.abspath(os.path.join(HERE, "..", "..", "..", ".."))
TMP_DB = "foray_qa_mig_%d" % os.getpid()
LOG = os.environ.get("QA_MIGRATION_LOG") or os.path.join(EVIDENCE, "migration.log")


def tone(q):
    """Query the throw-away migration database, never the app DB."""
    return one(q, TMP_DB)


def log(msg):
    with open(LOG, "a", encoding="utf-8") as f:
        f.write(msg + "\n")
    print(msg)


def ck(name, cond, detail=""):
    ok_ = check(name, cond, detail)
    log(("OK: " if ok_ else "FAIL: ") + name + (" | " + str(detail) if detail else ""))
    return ok_


def load(path):
    text = open(path, encoding="utf-8").read()
    text = text.replace("USE foray_oa;", "USE `%s`;" % TMP_DB)
    sql(text, db=TMP_DB)


def read(path):
    return open(path, encoding="utf-8").read()


def sections(path):
    text = read(path)
    m = re.search(r"(?m)^-- DOWN", text)
    if not m:
        raise RuntimeError("no DOWN section in " + path)
    head = "SET NAMES utf8mb4;\nUSE `%s`;\n" % TMP_DB
    up = head + text[: m.start()].replace("USE foray_oa;", "USE `%s`;" % TMP_DB)
    down = head + text[m.start():].replace("USE foray_oa;", "USE `%s`;" % TMP_DB)
    return up, down


def table_exists(name):
    return tone("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='%s' AND table_name='%s'" % (TMP_DB, name))


def column_exists(table, col):
    return tone("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='%s' AND table_name='%s' AND column_name='%s'" % (TMP_DB, table, col))


def main():
    open(LOG, "w", encoding="utf-8").close()
    log("MIGRATION START db=%s" % TMP_DB)
    sql("DROP DATABASE IF EXISTS `%s`; CREATE DATABASE `%s` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci" % (TMP_DB, TMP_DB))
    for rel in ("docker/mysql/init/00-yudao-schema.sql",
                "docker/mysql/init/01-yudao-bpm-schema.sql",
                "docker/mysql/init/foray_procurement.sql",
                "docker/mysql/init/foray_attendance.sql"):
        load(os.path.join(ROOT, rel))
    log("loaded empty-DB init baseline (incrementals NOT applied)")

    # The current init seeds are already post-migration (they are the fresh-install
    # target state). Rewind only the migrated objects in the throw-away DB so the
    # incremental scripts exercise their real ALTER/CREATE/DELETE paths on a
    # pre-migration-shaped empty database.
    sql("DROP TABLE IF EXISTS foray_procurement_reconcile_audit; "
        "DELETE FROM system_menu WHERE id=25710; "
        "INSERT INTO system_role_menu(role_id,menu_id,creator,create_time,updater,update_time,deleted,tenant_id) "
        "SELECT 25700,m.id,'admin',NOW(),'admin',NOW(),b'0',1 FROM system_menu m "
        "WHERE m.id IN (25706,25707,25708,25709) AND NOT EXISTS(SELECT 1 FROM system_role_menu rm "
        "WHERE rm.role_id=25700 AND rm.menu_id=m.id AND rm.tenant_id=1); "
        "DROP TABLE IF EXISTS foray_attendance_rule_target; "
        "ALTER TABLE foray_attendance_rule DROP COLUMN grade, DROP COLUMN applies_to, DROP COLUMN priority; "
        "ALTER TABLE foray_attendance_weekly_summary DROP COLUMN base_required_minutes_per_week; "
        "DELETE FROM foray_attendance_rule WHERE id IN (2,3,4); "
        "DELETE FROM system_role_menu WHERE menu_id=3043; "
        "DELETE FROM system_menu WHERE id=3043", db=TMP_DB)
    log("rewound migrated objects to pre-migration baseline")

    # ---------- baseline ----------
    ck("baseline reconcile audit table absent", table_exists("foray_procurement_reconcile_audit") == "0")
    ck("baseline menu 25710 absent", tone("SELECT COUNT(*) FROM system_menu WHERE id=25710") == "0")
    ck("baseline maintenance write menus = 4", tone("SELECT COUNT(*) FROM system_role_menu WHERE role_id=25700 AND menu_id IN (25706,25707,25708,25709)") == "4")
    ck("baseline menu 3043 absent", tone("SELECT COUNT(*) FROM system_menu WHERE id=3043") == "0")

    sql("INSERT INTO foray_procurement_application(application_no,season,category1,remark,total_amount,business_status,start_user_id,dept_id,dept_leader_user_id,process_instance_id,reason,creator,create_time,updater,update_time,deleted,tenant_id) "
        "VALUES ('2027-BZJ-9001','2027赛季','标准件','中文备注：轴承/垫片（隔离迁移测试）',1234.56,3,9001,100,1,'PI-MIG-1','中文原因','qa',NOW(),'qa',NOW(),0,1),"
        "('2027-DJ-9002','2027赛季','电机','中文备注：步进电机 ¥0.01',0.01,6,9002,100,1,'PI-MIG-2','中文原因2','qa',NOW(),'qa',NOW(),0,1)",
        db=TMP_DB)

    rec_up, rec_down = sections(os.path.join(ROOT, "sql/mysql/foray_procurement_reconcile.sql"))

    def check_reconcile_up(tag):
        ck(tag + " audit table", table_exists("foray_procurement_reconcile_audit") == "1")
        ck(tag + " reconcile menu Chinese name", tone("SELECT COUNT(*) FROM system_menu WHERE id=25710 AND permission='foray:procurement:reconcile' AND name='采购审批对账'") == "1")
        ck(tag + " maintenance write menus removed", tone("SELECT COUNT(*) FROM system_role_menu WHERE role_id=25700 AND menu_id IN (25706,25707,25708,25709)") == "0")
        actual = tone("SELECT CONCAT(COUNT(*),'|',SUM(total_amount),'|',GROUP_CONCAT(remark ORDER BY id SEPARATOR ' | ')) FROM foray_procurement_application")
        ck(tag + " app rows/amount/Chinese preserved",
           actual == "2|1234.57|中文备注：轴承/垫片（隔离迁移测试） | 中文备注：步进电机 ¥0.01", actual)

    def check_reconcile_down(tag):
        ck(tag + " audit table dropped", table_exists("foray_procurement_reconcile_audit") == "0")
        ck(tag + " reconcile menu removed", tone("SELECT COUNT(*) FROM system_menu WHERE id=25710") == "0")
        ck(tag + " maintenance write menus restored, no duplicates",
           tone("SELECT CONCAT(COUNT(*),'|',COUNT(DISTINCT menu_id)) FROM system_role_menu WHERE role_id=25700 AND menu_id IN (25706,25707,25708,25709)") == "4|4")
        actual = tone("SELECT CONCAT(COUNT(*),'|',SUM(total_amount),'|',GROUP_CONCAT(remark ORDER BY id SEPARATOR ' | ')) FROM foray_procurement_application")
        ck(tag + " app rows/amount/Chinese preserved",
           actual == "2|1234.57|中文备注：轴承/垫片（隔离迁移测试） | 中文备注：步进电机 ¥0.01", actual)

    sql(rec_up, db=TMP_DB); check_reconcile_up("UP1")
    sql(rec_up, db=TMP_DB); check_reconcile_up("UP2 idempotent")
    sql("INSERT INTO foray_procurement_reconcile_audit(application_id,application_no,from_status,to_status,process_instance_id,bpm_process_instance_id,bpm_status,result,message,creator,updater,deleted,tenant_id) "
        "VALUES (90001,'2027-BZJ-9001',1,3,'SUBMITTING','PI-MIG-1',2,'REPAIRED','中文审计：驳回重提后修复','qa','qa',0,1)", db=TMP_DB)
    ck("audit row count after insert", tone("SELECT COUNT(*) FROM foray_procurement_reconcile_audit") == "1")
    ck("audit Chinese message byte-exact", tone("SELECT HEX(message)=HEX(CONVERT('中文审计：驳回重提后修复' USING utf8mb4)) FROM foray_procurement_reconcile_audit") == "1")
    dup_rejected = False
    try:
        sql("INSERT INTO foray_procurement_reconcile_audit(application_id,application_no,from_status,to_status,process_instance_id,bpm_process_instance_id,bpm_status,result,message,creator,updater,deleted,tenant_id) "
            "VALUES (90001,'2027-BZJ-9001',1,3,'SUBMITTING','PI-MIG-1',2,'REPAIRED','重复修复不应新增','qa','qa',0,1)", db=TMP_DB)
    except RuntimeError as e:
        dup_rejected = "1062" in str(e)
    ck("duplicate repair audit rejected (1062)", dup_rejected)
    ck("duplicate audit not stored", tone("SELECT COUNT(*) FROM foray_procurement_reconcile_audit") == "1")
    sql(rec_up, db=TMP_DB); check_reconcile_up("UP3 preserves audit")
    ck("audit row preserved across idempotent UP",
       tone("SELECT CONCAT(COUNT(*),'|',MAX(message)) FROM foray_procurement_reconcile_audit") == "1|中文审计：驳回重提后修复")
    sql(rec_down, db=TMP_DB); check_reconcile_down("DOWN1")
    sql(rec_down, db=TMP_DB); check_reconcile_down("DOWN2 idempotent")
    sql(rec_up, db=TMP_DB); check_reconcile_up("UP after DOWN")
    log("reconcile migration round-trip done")

    # ---------- attendance grade migration ----------
    att_up, att_down = sections(os.path.join(ROOT, "sql/mysql/foray_attendance_rule_grades.sql"))

    def check_att_up(tag):
        ck(tag + " rule grade/applies_to/priority columns",
           column_exists("foray_attendance_rule", "grade") == "1" and column_exists("foray_attendance_rule", "applies_to") == "1" and column_exists("foray_attendance_rule", "priority") == "1")
        ck(tag + " weekly summary new columns",
           column_exists("foray_attendance_weekly_summary", "base_required_minutes_per_week") == "1" and column_exists("foray_attendance_weekly_summary", "matched_by") == "1" and column_exists("foray_attendance_weekly_summary", "caliber") == "1")
        ck(tag + " rule_target table exists", table_exists("foray_attendance_rule_target") == "1")
        ck(tag + " Chinese seed grade names",
           tone("SELECT CONCAT(COUNT(*),'|',GROUP_CONCAT(name ORDER BY id SEPARATOR ',')) FROM foray_attendance_rule WHERE id IN (2,3,4)") == "3|新队员,管理层,长期请假")

    def check_att_down(tag):
        ck(tag + " rule grade columns removed",
           column_exists("foray_attendance_rule", "grade") == "0" and column_exists("foray_attendance_rule", "applies_to") == "0" and column_exists("foray_attendance_rule", "priority") == "0")
        ck(tag + " weekly summary new columns removed",
           column_exists("foray_attendance_weekly_summary", "base_required_minutes_per_week") == "0" and column_exists("foray_attendance_weekly_summary", "matched_by") == "0" and column_exists("foray_attendance_weekly_summary", "caliber") == "0")
        ck(tag + " rule_target table dropped", table_exists("foray_attendance_rule_target") == "0")
        ck(tag + " seed grade rows removed", tone("SELECT COUNT(*) FROM foray_attendance_rule WHERE id IN (2,3,4)") == "0",
           tone("SELECT GROUP_CONCAT(id) FROM foray_attendance_rule WHERE id IN (2,3,4)"))

    sql(att_up, db=TMP_DB); check_att_up("ATT UP1")
    sql(att_up, db=TMP_DB); check_att_up("ATT UP2 idempotent")
    sql(att_down, db=TMP_DB); check_att_down("ATT DOWN1")
    sql(att_down, db=TMP_DB); check_att_down("ATT DOWN2 idempotent")
    ck("procurement Chinese amount still intact after attendance rollback",
       tone("SELECT CONCAT(COUNT(*),'|',SUM(total_amount),'|',GROUP_CONCAT(remark ORDER BY id SEPARATOR ' | ')) FROM foray_procurement_application") == "2|1234.57|中文备注：轴承/垫片（隔离迁移测试） | 中文备注：步进电机 ¥0.01")
    sql(att_up, db=TMP_DB); check_att_up("ATT UP after DOWN")
    ck("procurement Chinese amount intact after attendance re-UP",
       tone("SELECT CONCAT(COUNT(*),'|',SUM(total_amount),'|',GROUP_CONCAT(remark ORDER BY id SEPARATOR ' | ')) FROM foray_procurement_application") == "2|1234.57|中文备注：轴承/垫片（隔离迁移测试） | 中文备注：步进电机 ¥0.01")
    log("attendance grade migration round-trip done")

    # ---------- attendance week team menu (3043) ----------
    menu_up, menu_down = sections(os.path.join(ROOT, "sql/mysql/foray_attendance_week_team_menu.sql"))

    def menu_active():
        return tone("SELECT COUNT(*) FROM system_menu WHERE id=3043 AND permission='foray:attendance:week:team:query' AND deleted=b'0'")

    def menu_code_active():
        return tone("SELECT COUNT(*) FROM system_menu WHERE permission='foray:attendance:week:team:query' AND deleted=b'0'")

    def menu_grant_990001():
        return tone("SELECT COUNT(*) FROM system_role_menu WHERE role_id=990001 AND menu_id=3043 AND deleted=b'0'")

    def insert_menu(mid, name, permission, deleted="b'0'", creator="'system'"):
        sql("INSERT INTO system_menu (id,name,permission,type,sort,parent_id,path,icon,component,component_name,"
            "status,visible,keep_alive,always_show,creator,updater,deleted) VALUES "
            "(%d,'%s','%s',3,4,3004,'','',NULL,NULL,0,b'1',b'1',b'1',%s,%s,%s)" % (mid, name, permission, creator, creator, deleted),
            db=TMP_DB)

    def insert_menu_grant():
        sql("INSERT INTO system_role_menu(role_id,menu_id,creator,create_time,updater,update_time,deleted,tenant_id) "
            "VALUES (990001,3043,'qa',NOW(),'qa',NOW(),b'0',1)", db=TMP_DB)

    def expect_menu_up_failure(tag):
        failed = False
        try:
            sql(menu_up, db=TMP_DB)
        except RuntimeError as e:
            failed = "45000" in str(e) or "Refusing" in str(e)
        ck(tag + " explicit conflict rejected", failed)

    sql(menu_up, db=TMP_DB)
    ck("WEEK UP1 3043 exists once", menu_active() == "1" and menu_code_active() == "1")
    ck("WEEK UP1 owner marker", tone("SELECT COUNT(*) FROM system_menu WHERE id=3043 AND creator='foray_attendance_week_team_menu_migration'") == "1")
    ck("WEEK UP1 grants no role", tone("SELECT COUNT(*) FROM system_role_menu WHERE menu_id=3043") == "0")
    sql(menu_up, db=TMP_DB)
    ck("WEEK UP2 idempotent", menu_active() == "1" and tone("SELECT COUNT(*) FROM system_menu WHERE id=3043") == "1")
    insert_menu_grant()
    sql(menu_up, db=TMP_DB)
    ck("WEEK UP3 preserves grant added after up", menu_grant_990001() == "1")
    sql(menu_down, db=TMP_DB)
    ck("WEEK DOWN1 removes owned menu and its grant",
       tone("SELECT COUNT(*) FROM system_menu WHERE id=3043") == "0" and tone("SELECT COUNT(*) FROM system_role_menu WHERE menu_id=3043") == "0")
    sql(menu_down, db=TMP_DB)
    ck("WEEK DOWN2 idempotent", tone("SELECT COUNT(*) FROM system_menu WHERE id=3043") == "0")
    sql(menu_up, db=TMP_DB)
    ck("WEEK UP after DOWN restores without grants", menu_active() == "1" and tone("SELECT COUNT(*) FROM system_role_menu WHERE menu_id=3043") == "0")

    # Pre-existing init menu/grants must survive UP (no-op) and DOWN (no-op).
    sql("DELETE FROM system_role_menu WHERE menu_id=3043; DELETE FROM system_menu WHERE id=3043", db=TMP_DB)
    insert_menu(3043, "预存全队周结算查看", "foray:attendance:week:team:query")
    insert_menu_grant()
    sql(menu_up, db=TMP_DB)
    ck("WEEK pre-existing menu preserved on UP",
       menu_active() == "1" and tone("SELECT COUNT(*) FROM system_menu WHERE id=3043 AND creator='system'") == "1" and menu_grant_990001() == "1")
    sql(menu_down, db=TMP_DB)
    ck("WEEK DOWN keeps pre-existing menu and grant",
       menu_active() == "1" and tone("SELECT COUNT(*) FROM system_menu WHERE id=3043 AND creator='system'") == "1" and menu_grant_990001() == "1")
    sql("DELETE FROM system_role_menu WHERE menu_id=3043; DELETE FROM system_menu WHERE id=3043", db=TMP_DB)

    # Conflict: id 3043 occupied by another active permission.
    insert_menu(3043, "被占用的权限位", "foray:attendance:week:team:other")
    expect_menu_up_failure("WEEK conflicting permission at 3043")
    ck("WEEK conflicting permission row untouched", tone("SELECT COUNT(*) FROM system_menu WHERE id=3043 AND permission='foray:attendance:week:team:other' AND deleted=b'0'") == "1")
    sql("DELETE FROM system_menu WHERE id=3043", db=TMP_DB)

    # Conflict: id 3043 soft-deleted with the expected permission.
    insert_menu(3043, "已删除的同权限行", "foray:attendance:week:team:query", deleted="b'1'")
    expect_menu_up_failure("WEEK soft-deleted 3043")
    ck("WEEK soft-deleted row untouched", tone("SELECT COUNT(*) FROM system_menu WHERE id=3043 AND deleted=b'1'") == "1")
    sql("DELETE FROM system_menu WHERE id=3043", db=TMP_DB)

    # Conflict: the same permission code already exists under another active menu.
    insert_menu(3999, "其它菜单的同权限码", "foray:attendance:week:team:query")
    expect_menu_up_failure("WEEK duplicate permission under another menu")
    ck("WEEK duplicate code not used to create 3043", tone("SELECT COUNT(*) FROM system_menu WHERE id=3043") == "0" and menu_code_active() == "1")
    sql("DELETE FROM system_menu WHERE id=3999", db=TMP_DB)

    sql(menu_up, db=TMP_DB)
    ck("WEEK final UP after conflicts", menu_active() == "1" and menu_code_active() == "1")
    log("attendance week team menu migration round-trip done")

    log("MIGRATION_OK")
    save_results("results_migration.json")
    return 0 if all(x["ok"] for x in __import__("lib").RESULTS) else 1


if __name__ == "__main__":
    rc = 1
    try:
        rc = main()
    except Exception as e:
        log("FAIL: migration exception: %s" % err_brief(e))
        try:
            save_results("results_migration.json")
        except Exception:
            pass
        rc = 1
    finally:
        try:
            sql("DROP DATABASE IF EXISTS `%s`" % TMP_DB)
        except Exception as e:
            log("cleanup drop failed: %s" % err_brief(e))
    sys.exit(rc)
