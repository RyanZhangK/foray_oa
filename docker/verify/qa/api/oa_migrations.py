"""Stage UP only before Compose starts; exercise rollback only on throwaway DBs.

Combined migrations (`foray_attendance_rule_grades.sql`, `foray_attendance_week_team_menu.sql`) are not OA
pairs: run.sh migrate-main applies their UP, while test_migration.py and release-drill.sh own their UP/DOWN
round-trips. Keep them out of UNITS so they are never staged or rolled back twice.
"""
import os
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[4]
INIT = ROOT / 'docker/mysql/init'
UNITS = ('10', '11a', '15', '18')


def migration(unit, direction):
    path = ROOT / f'sql/mysql/oa-{unit}-{direction}.sql'
    if unit == '11a':
        path = ROOT / f'yudao-module-foray-attendance/yudao-module-foray-attendance-server/src/main/resources/sql/oa11a-{direction}.sql'
    text = path.read_text(encoding='utf8')
    text = re.sub(r'(?im)^\s*USE\s+`?foray_oa`?\s*;', '', text)
    if not text.strip() or re.search(r'(?im)^\s*USE\s|\b(?:DROP\s+DATABASE|TRUNCATE\s+TABLE)\b', text):
        raise ValueError(path.name)
    return text


def _migration_state(unit, direction, db):
    from lib import one, check
    if unit == '15' and direction == 'up':
        check('OA-15 up 新建审计表', one(
            "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='foray_member_audit'", db) == '1')
        check('OA-15 up 菜单 2407 存在且仅自动授予 tenant_admin', one(
            "SELECT COUNT(*) FROM system_menu WHERE id=2407 AND permission='system:member:manage' AND deleted=b'0'", db) == '1' and one(
            "SELECT COUNT(*) FROM system_role_menu rm JOIN system_role r ON r.id=rm.role_id "
            "WHERE rm.menu_id=2407 AND rm.deleted=0 AND r.code='tenant_admin'", db) == one(
            "SELECT COUNT(*) FROM system_role WHERE code='tenant_admin' AND deleted=b'0'", db) and one(
            "SELECT COUNT(*) FROM system_role_menu rm JOIN system_role r ON r.id=rm.role_id "
            "WHERE rm.menu_id=2407 AND rm.deleted=0 AND r.code<>'tenant_admin'", db) == '0')
    if unit == '15' and direction == 'down':
        check('OA-15 down 审计归档保留且现表已撤', one(
            "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='foray_member_audit'", db) == '0' and one(
            "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='foray_member_audit_archive'", db) == '1' and one(
            "SELECT COUNT(*) FROM foray_member_audit_archive WHERE id=990001 AND action='JOIN'", db) == '1')
        check('OA-15 down 菜单/授权 2407 移除', one(
            "SELECT COUNT(*) FROM system_menu WHERE id=2407", db) == '0' and one(
            "SELECT COUNT(*) FROM system_role_menu WHERE menu_id=2407", db) == '0')
    if unit == '18' and direction == 'up':
        check('OA-18 up 消息四列/两索引/事件表齐全', one(
            "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='system_notify_message' "
            "AND COLUMN_NAME IN ('category','business_type','business_id','event_key')", db) == '4' and one(
            "SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='system_notify_message' "
            "AND INDEX_NAME IN ('uk_notify_msg_event','idx_notify_msg_category')", db) == '2' and one(
            "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='foray_notify_event'", db) == '1')
        check('OA-18 up 菜单 2408 存在且仅自动授予 tenant_admin', one(
            "SELECT COUNT(*) FROM system_menu WHERE id=2408 AND permission='system:notify-message:update' AND deleted=b'0'", db) == '1' and one(
            "SELECT COUNT(*) FROM system_role_menu rm JOIN system_role r ON r.id=rm.role_id "
            "WHERE rm.menu_id=2408 AND rm.deleted=0 AND r.code='tenant_admin'", db) == one(
            "SELECT COUNT(*) FROM system_role WHERE code='tenant_admin' AND deleted=b'0'", db) and one(
            "SELECT COUNT(*) FROM system_role_menu rm JOIN system_role r ON r.id=rm.role_id "
            "WHERE rm.menu_id=2408 AND rm.deleted=0 AND r.code<>'tenant_admin'", db) == '0')
    if unit == '18' and direction == 'down':
        check('OA-18 down 事件归档保留且现表已撤', one(
            "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='foray_notify_event'", db) == '0' and one(
            "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='foray_notify_event_archive'", db) == '1' and one(
            "SELECT COUNT(*) FROM foray_notify_event_archive WHERE id=990001 AND event_key='qa-migration'", db) == '1')
        check('OA-18 down 消息四列/两索引/菜单 2408/授权移除', one(
            "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='system_notify_message' "
            "AND COLUMN_NAME IN ('category','business_type','business_id','event_key')", db) == '0' and one(
            "SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='system_notify_message' "
            "AND INDEX_NAME IN ('uk_notify_msg_event','idx_notify_msg_category')", db) == '0' and one(
            "SELECT COUNT(*) FROM system_menu WHERE id=2408", db) == '0' and one(
            "SELECT COUNT(*) FROM system_role_menu WHERE menu_id=2408", db) == '0')


def rehearse(history):
    from lib import sql, one, check
    db = f'foray_qa_oa_{os.getpid()}_{int(history)}'
    sql(f'CREATE DATABASE `{db}` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci')
    try:
        for name in ('00-yudao-schema', '01-yudao-bpm-schema', 'foray_procurement', 'foray_attendance'):
            sql((INIT / (name + '.sql')).read_text().replace('USE foray_oa;', f'USE `{db}`;'), db)
        if history:
            sql("INSERT INTO system_notice(id,title,type,content,status,creator,tenant_id) VALUES (990001,'QA',1,'QA',0,'1',1)", db)
        for step, direction in enumerate(('up', 'up', 'down', 'up')):
            for unit in (UNITS if direction == 'up' else reversed(UNITS)):
                sql(migration(unit, direction), db)
                count = one("SELECT COUNT(*) FROM system_notice WHERE id=990001 AND content='QA'", db)
                check(f'OA-{unit} history={history} step={step} {direction} preserve notice', count == str(int(history)), count)
                _migration_state(unit, direction, db)
                if history and direction == 'up':
                    check('legacy notice remains ordinary and unpinned', one('SELECT COUNT(*) FROM oa_notice_policy WHERE notice_id=990001', db) == '0')
            if step == 1:
                # 回滚前写入可识别的历史行，回滚后必须仍能在归档表中查到。
                sql("INSERT INTO foray_member_audit(id,tenant_id,user_id,action,operator_id,reason) "
                    "VALUES (990001,1,990001,'JOIN',1,'QA migration archive')", db)
                sql("INSERT INTO foray_notify_event(id,tenant_id,event_key,user_id,user_type,category,content,status,attempts) "
                    "VALUES (990001,1,'qa-migration',990001,2,'NOTICE','QA migration archive','SENT',1)", db)
    finally:
        sql(f'DROP DATABASE `{db}`')


if __name__ == '__main__':
    if os.getenv('GITHUB_ACTIONS') != 'true' or os.getenv('PROJECT') not in {f"foray-{job}-{os.environ['GITHUB_RUN_ID']}-{os.environ['GITHUB_RUN_ATTEMPT']}" for job in ('qa', 'verify')}:
        raise SystemExit('isolated Actions project required')
    if sys.argv[1:] == ['stage']:
        for unit in UNITS:
            with (INIT / f'zz-qa-{unit}.sql').open('x') as out:
                out.write('USE foray_oa;\n' + migration(unit, 'up'))
    else:
        from lib import save_results
        rehearse(False)
        rehearse(True)
        sys.exit(bool(save_results('results_oa_migration.json')))
