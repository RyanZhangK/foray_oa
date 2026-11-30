"""阶段 3 考勤建表脚本与 DO/Mapper 的静态校验。

这些断言锁住三件运维时必须成立的事实：
1. 建表脚本对空库可重复执行（全部 CREATE TABLE IF NOT EXISTS、索引内联）；
2. foray_attendance_week 有 (user_id, week_start) 唯一索引——结算幂等的兜底；
3. 五张考勤表都在 yudao.tenant.ignore-tables 里（foray_* 不带 tenant_id）。

真正的「连跑两次不报错」在提交说明里附了实测回执；这里守的是脚本不会被人改坏。
"""

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SCHEMA = ROOT / "sql/foray-attendance-schema.sql"
APPLICATION = ROOT / "foray-server/src/main/resources/application.yaml"
DO_ROOT = ROOT / "foray-server/src/main/java/cn/foray/oa/server/dal/dataobject/attendance"
MAPPER_ROOT = ROOT / "foray-server/src/main/java/cn/foray/oa/server/dal/mysql/attendance"

TABLES = [
    "foray_attendance_punch",
    "foray_attendance_week",
    "foray_attendance_leave",
    "foray_attendance_duty",
    "foray_attendance_duty_person",
]


def read(path: Path) -> str:
    assert path.exists(), f"缺少文件：{path}"
    return path.read_text(encoding="utf-8")


def test_schema_creates_all_five_tables_idempotently():
    sql = read(SCHEMA)
    statements = [line.strip() for line in sql.splitlines() if line.lstrip().upper().startswith("CREATE TABLE")]
    assert len(statements) == len(TABLES), f"建表语句条数与表数不符：{statements}"
    assert all(statement.startswith("CREATE TABLE IF NOT EXISTS") for statement in statements), \
        "建表必须带 IF NOT EXISTS，否则第二次执行报错"
    for table in TABLES:
        assert f"CREATE TABLE IF NOT EXISTS {table} (" in sql, f"缺少建表：{table}"
    # 索引随建表内联，不能出现独立的 CREATE INDEX（重复执行会报 Duplicate key name）
    assert not re.search(r"^\s*CREATE\s+(UNIQUE\s+)?INDEX", sql, re.MULTILINE)


def test_schema_uses_project_conventions():
    sql = read(SCHEMA)
    assert sql.count("ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin") == len(TABLES)
    for column in ("creator", "create_time", "updater", "update_time", "deleted"):
        assert column in sql
    # 注释里会解释「为什么不带 tenant_id」，这里只要求没有任何 tenant_id 列定义
    assert not re.search(r"^\s*`?tenant_id`?\s+", sql, re.MULTILINE), \
        "foray_* 业务表不带 tenant_id，租户隔离由 yudao 侧 ignore-tables 承担"


def test_week_table_has_unique_index_on_user_and_week_start():
    sql = read(SCHEMA)
    assert "UNIQUE KEY uk_foray_attendance_week_user_start (user_id, week_start)" in sql


def test_punch_table_stores_facts_not_durations():
    sql = read(SCHEMA)
    punch_block = sql.split("CREATE TABLE IF NOT EXISTS foray_attendance_punch (")[1].split(") ENGINE")[0]
    assert "check_in_at  DATETIME(3) NOT NULL" in punch_block
    assert "check_out_at DATETIME(3) NULL DEFAULT NULL" in punch_block
    # 时长是纯函数算出来的结论，不许在打卡表里另存一份
    for forbidden in ("hours", "duration", "minutes"):
        assert forbidden not in punch_block, f"打卡表不该存 {forbidden}，时长由纯函数现算"


def test_duty_table_enforces_two_registration_modes():
    sql = read(SCHEMA)
    duty_block = sql.split("CREATE TABLE IF NOT EXISTS foray_attendance_duty (")[1].split(") ENGINE")[0]
    assert "duty_date   DATE         NULL DEFAULT NULL" in duty_block
    assert "weekday     TINYINT      NULL DEFAULT NULL" in duty_block
    assert "chk_foray_attendance_duty_mode" in duty_block
    assert "duty_date IS NOT NULL AND weekday IS NULL" in duty_block


def test_attendance_tables_are_ignored_by_tenant_interceptor():
    config = read(APPLICATION)
    ignore_block = config.split("ignore-tables:", 1)[1].split("  # 本地开发放行 mock 登录", 1)[0]
    for table in TABLES:
        assert f"- {table}" in ignore_block, f"{table} 未登记到 yudao.tenant.ignore-tables"


def test_do_classes_match_schema_columns():
    expectations = {
        "ForayAttendancePunchDO.java": ("foray_attendance_punch", ["userId", "checkInAt", "checkOutAt", "remark"]),
        "ForayAttendanceWeekDO.java": ("foray_attendance_week", ["userId", "weekStart", "hours", "weekBase",
                                                                "lastWeekHours", "ok", "lastWeekOk", "onLeave",
                                                                "leaveReason", "anomalyCount"]),
        "ForayAttendanceLeaveDO.java": ("foray_attendance_leave", ["userId", "leaveDate", "kind", "reason"]),
        "ForayAttendanceDutyDO.java": ("foray_attendance_duty", ["dutyDate", "weekday", "sort", "remark"]),
        "ForayAttendanceDutyPersonDO.java": ("foray_attendance_duty_person", ["dutyId", "userId", "sort"]),
    }
    for filename, (table, fields) in expectations.items():
        source = read(DO_ROOT / filename)
        assert f'@TableName("{table}")' in source
        assert "extends BaseDO" in source
        assert "@TableId(type = IdType.AUTO)" in source
        for field in fields:
            assert f"private " in source and f" {field};" in source, f"{filename} 缺少字段 {field}"


def test_mappers_guard_empty_collections():
    """空集合查询必须提前返回，不能退化成「查全部」。"""
    for filename in ("ForayAttendancePunchMapper.java", "ForayAttendanceWeekMapper.java",
                     "ForayAttendanceLeaveMapper.java", "ForayAttendanceDutyPersonMapper.java"):
        source = read(MAPPER_ROOT / filename)
        assert "return List.of();" in source, f"{filename} 缺少空集合短路"
        assert "if (" in source
        assert "isEmpty()" in source


def test_week_mapper_supports_idempotent_settlement_lookup():
    source = read(MAPPER_ROOT / "ForayAttendanceWeekMapper.java")
    assert "default ForayAttendanceWeekDO selectByUserAndWeek(Long userId, LocalDate weekStart)" in source
    assert "eq(ForayAttendanceWeekDO::getUserId, userId)" in source
    assert "eq(ForayAttendanceWeekDO::getWeekStart, weekStart)" in source


def test_punch_mapper_blocks_duplicate_check_in():
    source = read(MAPPER_ROOT / "ForayAttendancePunchMapper.java")
    assert "default List<ForayAttendancePunchDO> selectListByUserAndRange(" in source
    # 区间左闭右开：周一 00:00 的签到不会同时算进上周与本周
    assert "ge(ForayAttendancePunchDO::getCheckInAt, beginAt)" in source
    assert "lt(ForayAttendancePunchDO::getCheckInAt, endAt)" in source
    assert "default ForayAttendancePunchDO selectLatestOpen(Long userId)" in source