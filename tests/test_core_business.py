"""阶段 2 核心业务：建表脚本与模块口径的静态契约测试。

本文件同时承担两个职责（对应 dev_task OA-PLAN-12 的 I1 与其余项）：

* **I1**：``sql/foray-schema.sql`` 的 DDL 契约——12 张表齐全、列型与
  ``docs/stage0-field-mapping.md`` 逐项一致、``final_status`` 是生成列、
  脚本可幂等重复执行、``foray_*`` 表不带 ``tenant_id``。
* 其余断言分布在 ``tests/test_group_scope.py`` / ``tests/test_datasource_config.py``，
  以及 ``foray-module-core`` 里的 JUnit（72h 与完成率）。

这里**不连数据库**：CI 上没有 MySQL，DDL 用文本断言锁口径，
真实执行回执记录在 ``docs/stage2-core-business.md`` §7。
"""

from __future__ import annotations

import re
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parent.parent
SCHEMA = ROOT / "sql" / "foray-schema.sql"

# 阶段 2 归属 foray-core 的 12 张表（docs/stage0-field-mapping.md 第 4 节）
CORE_TABLES = [
    "foray_project",
    "foray_project_collab",
    "foray_project_owner",
    "foray_task",
    "foray_task_collab",
    "foray_task_owner",
    "foray_task_extra_project",
    "foray_task_accept_log",
    "foray_milestone",
    "foray_schedule",
    "foray_schedule_group",
    "foray_schedule_participant",
]

# yudao BaseDO 的公共列，每张业务表都要有
BASE_COLUMNS = ["creator", "create_time", "updater", "update_time", "deleted"]


def _sql() -> str:
    assert SCHEMA.exists(), f"缺少建表脚本 {SCHEMA}"
    return SCHEMA.read_text(encoding="utf-8")


def _table_block(table: str) -> str:
    """取出单张表的 CREATE TABLE 块（到与之配对的右括号分号为止）。"""
    text = _sql()
    match = re.search(
        rf"CREATE TABLE IF NOT EXISTS {table} \((.*?)\n\) ENGINE", text, re.DOTALL
    )
    assert match is not None, f"建表脚本里找不到 {table}"
    return match.group(1)


def _column_block(table: str, column: str) -> str:
    """取出单张表某一列的定义。

    生成列的定义可能跨多行（``final_status TINYINT GENERATED ALWAYS AS (\\n CASE ... ) STORED``），
    因此这里按「以列名开头，一直取到该列语句的逗号结束」的方式切片，而不是只取首行——
    只看首行会把 ``STORED`` 关键字漏在外面，导致误报。
    """
    block = _table_block(table)
    start = None
    for match in re.finditer(r"^\s+([A-Za-z_][A-Za-z0-9_]*)\s", block, re.MULTILINE):
        if match.group(1) == column:
            start = match.start()
            break
    if start is None:
        raise AssertionError(f"{table} 缺少列 {column}")
    # 从列名开始，找到该列定义结束的顶层逗号（括号深度归零时的逗号）
    depth = 0
    for index in range(start, len(block)):
        char = block[index]
        if char == "(":
            depth += 1
        elif char == ")":
            depth -= 1
        elif char == "," and depth == 0:
            return block[start:index].strip()
    return block[start:].strip()


def test_schema_file_exists_and_declares_all_core_tables():
    text = _sql()
    for table in CORE_TABLES:
        assert f"CREATE TABLE IF NOT EXISTS {table} (" in text, f"缺少建表语句：{table}"
    # 阶段 2 的采购表由 sql/foray-procurement-schema.sql 单独承载，本脚本不再出现；
    # 考勤与成员统计仍属于后续阶段，这里仍要拦住
    for later in ["foray_attendance_week", "foray_member_stat"]:
        assert f"CREATE TABLE IF NOT EXISTS {later} " not in text, (
            f"{later} 属于阶段 3/4，本轮不应建表"
        )


def test_every_table_has_yudao_base_columns():
    for table in CORE_TABLES:
        block = _table_block(table)
        for column in BASE_COLUMNS:
            assert re.search(rf"^\s+{column} ", block, re.MULTILINE), (
                f"{table} 缺少 yudao 公共列 {column}"
            )


def test_business_tables_do_not_carry_tenant_id():
    """foray_* 表刻意不带 tenant_id：租户隔离在 yudao 侧，业务表跨租户共享。"""
    for table in CORE_TABLES:
        assert "tenant_id" not in _table_block(table), (
            f"{table} 不应带 tenant_id（见 application.yaml 的 yudao.tenant.ignore-tables）"
        )


def test_final_status_is_a_stored_generated_column():
    block = _column_block("foray_task", "final_status")
    assert "GENERATED ALWAYS AS" in block, "final_status 必须是生成列"
    assert "STORED" in block, "final_status 必须是 STORED（需要建索引）"
    # 三条推导分支：通过→3、取消→4、否则取执行状态
    assert "accept_result = 1 THEN 3" in block
    assert "accept_result = 3 THEN 4" in block
    assert "ELSE exec_status" in block


def test_task_columns_match_field_mapping():
    """逐项核对 docs/stage0-field-mapping.md 2.2 节的列型。"""
    expected = {
        "name": "VARCHAR(200) NOT NULL",
        "project_id": "BIGINT       NULL",
        "owner_dept_id": "BIGINT       NOT NULL",
        "priority": "VARCHAR(2)   NOT NULL DEFAULT 'P2'",
        "exec_status": "TINYINT      NOT NULL DEFAULT 0",
        "accept_result": "TINYINT      NULL DEFAULT NULL",
        "start_time": "DATETIME(3)  NULL",
        "due_time": "DATETIME(3)  NULL",
        "due_date": "DATE         NULL",
        "due_precision": "TINYINT      NOT NULL DEFAULT 2",
        "submit_time": "DATETIME(3)  NULL",
        "done_time": "DATETIME(3)  NULL",
        "description": "TEXT         NULL",
        "blocker_note": "TEXT         NULL",
    }
    for column, signature in expected.items():
        block = _column_block("foray_task", column)
        assert signature in block, f"foray_task.{column} 列型不符：期望含 {signature!r}，实际 {block!r}"


def test_date_columns_are_never_padded_to_midnight():
    """纯日期不能被写成 DATETIME：plan.md 1.2 / 2 / 6.1 的精度硬约束。"""
    for table, column in [
        ("foray_project", "plan_start"),
        ("foray_project", "plan_end"),
        ("foray_task", "due_date"),
        ("foray_milestone", "target_date"),
    ]:
        block = _column_block(table, column)
        assert " DATE " in block, f"{table}.{column} 必须是 DATE（纯日期，不补时刻）"
        assert "DATETIME" not in block, f"{table}.{column} 不能是 DATETIME"


def test_exact_time_columns_use_millisecond_precision():
    """精确时刻统一 DATETIME(3)，与旧门户的毫秒时间戳对齐。"""
    for table, column in [
        ("foray_task", "due_time"),
        ("foray_task", "submit_time"),
        ("foray_task", "done_time"),
        ("foray_milestone", "target_time"),
        ("foray_schedule", "start_time"),
        ("foray_schedule", "end_time"),
        ("foray_task_accept_log", "operate_time"),
    ]:
        block = _column_block(table, column)
        assert "DATETIME(3)" in block, f"{table}.{column} 必须是 DATETIME(3)"


def test_extra_project_table_carries_full_associations():
    """多项目关联表是项目完成率的分母来源，唯一键必须挡住重复行。"""
    block = _table_block("foray_task_extra_project")
    assert "task_id " in block and "project_id " in block
    assert "UNIQUE KEY uk_foray_task_extra_project (task_id, project_id, deleted)" in block
    assert "KEY idx_foray_task_extra_project_project (project_id)" in block


def test_accept_log_records_result_and_operator():
    block = _table_block("foray_task_accept_log")
    for column in ["task_id", "result", "comment", "operator_id", "operate_time"]:
        assert re.search(rf"^\s+{column} ", block, re.MULTILINE), (
            f"foray_task_accept_log 缺少 {column}"
        )


def test_schedule_status_is_binary_and_alias_is_derived():
    """日程状态只有 1 正常 / 2 已取消；「待进行/进行中/已结束」是派生词，不落库。"""
    block = _column_block("foray_schedule", "status")
    assert "TINYINT      NOT NULL DEFAULT 1" in block
    text = _sql()
    for alias in ["待进行", "进行中", "已结束"]:
        assert alias not in _table_block("foray_schedule"), f"{alias} 不应成为落库取值"
    assert "1正常/2已取消" in text or "1正常/2已取消" in block, "状态注释要写清只有两种取值"


def test_schedule_all_day_is_bit_column():
    block = _column_block("foray_schedule", "all_day")
    assert "BIT(1)" in block and "b'0'" in block


def test_milestone_visibility_has_three_values():
    block = _column_block("foray_milestone", "visibility")
    assert "TINYINT      NOT NULL DEFAULT 1" in block
    assert "1展示/2隐藏/3已取消" in block


def test_project_status_uses_chinese_literals():
    """项目状态存中文原值，迁移时可与旧门户逐字比对。"""
    block = _column_block("foray_project", "status")
    assert "VARCHAR(16)  NOT NULL DEFAULT '筹备中'" in block
    for value in ["筹备中", "进行中", "已结束", "已归档"]:
        assert value in block, f"项目状态注释缺少 {value}"


def test_schema_is_idempotent_by_construction():
    """幂等靠 CREATE TABLE IF NOT EXISTS + 索引内联，脚本正文不得出现独立的 DDL 语句。"""
    # 先剥掉注释再判断，否则说明性文字里的「CREATE INDEX」会被误判成真语句
    body = re.sub(r"--[^\n]*", "", _sql())
    assert "CREATE INDEX" not in body.upper(), (
        "索引必须随建表语句内联定义，否则重复执行会报 Duplicate key name"
    )
    assert "DROP TABLE" not in body.upper(), "建表脚本不得包含 DROP TABLE"
    assert "ALTER TABLE" not in body.upper(), "阶段的增量变更走独立迁移脚本，建表脚本只负责建表"
    table_count = len(re.findall(r"CREATE TABLE", body, re.IGNORECASE))
    if_not_exists = len(re.findall(r"CREATE TABLE IF NOT EXISTS", body, re.IGNORECASE))
    assert table_count == if_not_exists == len(CORE_TABLES), (
        f"每张表都必须用 CREATE TABLE IF NOT EXISTS（{if_not_exists}/{table_count}）"
    )


def test_engine_and_charset_are_mysql8_utf8mb4_bin():
    text = _sql()
    assert text.count("ENGINE = InnoDB") == len(CORE_TABLES)
    assert text.count("CHARSET = utf8mb4 COLLATE = utf8mb4_bin") == len(CORE_TABLES)


def test_schema_has_no_credentials_or_connection_strings():
    """DDL 里不许出现连接串与口令（凭据一律走环境变量）。"""
    text = _sql()
    for pattern in [r"password\s*=", r"jdbc:", r"app_secret", r"cli_[0-9a-zA-Z]{16,}", r"Bearer "]:
        assert not re.search(pattern, text, re.IGNORECASE), f"建表脚本不应出现 {pattern}"


def test_module_boundary_core_does_not_depend_on_other_foray_modules():
    """foray-module-core 不得依赖 attendance / procurement / foray-server（模块化单体硬约束）。

    只看 ``<dependencies>`` 段里的 ``artifactId``：pom 的 ``<description>`` 里正当地写了
    「不得依赖 foray-module-attendance」，那是边界声明，不是依赖。
    """
    pom = (ROOT / "foray-module-core" / "pom.xml").read_text(encoding="utf-8")
    dependencies = re.search(r"<dependencies>(.*?)</dependencies>", pom, re.DOTALL)
    assert dependencies is not None, "foray-module-core 的 pom 缺少 <dependencies> 段"
    declared = re.findall(r"<artifactId>([^<]+)</artifactId>", dependencies.group(1))
    for forbidden in ["foray-module-attendance", "foray-module-procurement", "foray-server"]:
        assert forbidden not in declared, f"foray-module-core 的 pom 不应依赖 {forbidden}"
    # 反向确认：确实依赖了 yudao 公共能力（否则上面那条断言会因为空依赖而假通过）
    assert "yudao-common" in declared


def test_core_business_package_layout():
    """纯函数与枚举放在 core 的 business 包，api 子包只放跨模块契约。"""
    base = ROOT / "foray-module-core" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "module" / "core"
    for relative in [
        "business/ForayPriorityEnum.java",
        "business/ForayTaskStatusEnum.java",
        "business/ForayAcceptResultEnum.java",
        "business/ForayTimePrecisionEnum.java",
        "business/ForayProjectStatusEnum.java",
        "business/ForayScheduleStatusEnum.java",
        "business/ForayMilestoneVisibilityEnum.java",
        "business/ForayDueRule.java",
        "business/ForayProjectProgressCalculator.java",
        "business/api/CoreBusinessApi.java",
        "business/dto/ForayProjectProgressRespDTO.java",
        "business/dto/ForayTaskDueRespDTO.java",
        "business/dto/ForayWorkbenchSummaryRespDTO.java",
    ]:
        assert (base / relative).exists(), f"缺少 {relative}"


@pytest.mark.parametrize(
    "forbidden_import",
    [
        "org.springframework",
        "cn.foray.oa.server",
        "cn.foray.oa.module.attendance",
        "cn.foray.oa.module.procurement",
    ],
)
def test_core_business_has_no_framework_or_server_imports(forbidden_import):
    """core 的 business 包是纯计算，不能引入 Spring 或其它模块。"""
    base = ROOT / "foray-module-core" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "module" / "core" / "business"
    for path in base.rglob("*.java"):
        text = path.read_text(encoding="utf-8")
        assert f"import {forbidden_import}" not in text, (
            f"{path.name} 不应 import {forbidden_import}"
        )


def test_due_rule_constants_match_legacy_portal():
    """72 小时与 Asia/Shanghai 必须与旧门户 compute.py 逐字一致。"""
    text = (
        ROOT
        / "foray-module-core"
        / "src"
        / "main"
        / "java"
        / "cn"
        / "foray"
        / "oa"
        / "module"
        / "core"
        / "business"
        / "ForayDueRule.java"
    ).read_text(encoding="utf-8")
    assert "DUE_SOON_HOURS = 72L" in text
    assert 'ZoneId.of("Asia/Shanghai")' in text
    assert "nowMillis >= boundary" in text, "逾期边界必须是闭区间（相等算逾期）"
    assert "boundary - nowMillis <= DUE_SOON_HOURS" in text, "临期阈值必须是闭区间"


def test_progress_calculator_uses_integer_half_up():
    """百分比用整数 half-up，不用浮点 round（旧实现 (done*200+n)//(2*n)）。"""
    text = (
        ROOT
        / "foray-module-core"
        / "src"
        / "main"
        / "java"
        / "cn"
        / "foray"
        / "oa"
        / "module"
        / "core"
        / "business"
        / "ForayProjectProgressCalculator.java"
    ).read_text(encoding="utf-8")
    assert "(done * 200 + total) / (2 * total)" in text
    assert "isCancelled()" in text, "验收取消的事项必须从分母剔除"
    assert "暂无事项" in text, "零分母必须给「暂无事项」而不是 0%"