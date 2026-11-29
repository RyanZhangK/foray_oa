"""采购建表脚本契约：列与 docs/stage0-field-mapping.md 2.8 节逐项对齐。

为什么单独锁这个脚本：采购表是阶段 0 对照表里**字段最多、最容易漂移**的一张表，
而它的列名同时被 DO、VO、迁移脚本和前端三处消费。这里把「列名 + 类型 + 可空性 +
关键约束」写死，任何一侧改了列都会在这一层先红，而不是等到真库迁移时才炸。
"""

from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SCHEMA = ROOT / "sql" / "foray-procurement-schema.sql"
MAPPING_DOC = ROOT / "docs" / "stage0-field-mapping.md"

# 采购域的五张表，顺序与脚本里的建表顺序一致
PROC_TABLES = [
    "foray_procurement",
    "foray_procurement_group",
    "foray_procurement_file",
    "foray_procurement_approve_log",
    "foray_proc_code_seq",
]

# yudao BaseDO 公共列（foray_proc_code_seq 是流水表，不带 deleted 语义，单独处理）
BASE_COLUMNS = ["creator", "create_time", "updater", "update_time", "deleted"]

# foray_procurement 的列 -> MySQL 8 类型片段（对照表 2.8 节）
PROC_COLUMNS = {
    "name": "varchar(200)",
    "purchase_link": "varchar(500)",
    "purpose": "varchar(500)",
    "leader_approval": "bit(1)",
    "purchased": "bit(1)",
    "invoice_done": "bit(1)",
    "season": "varchar(16)",
    "category1": "varchar(16)",
    "code": "varchar(20)",
    "purchase_date": "date",
    "unit_price": "decimal(12,2)",
    "quantity": "decimal(12,2)",
    "total_price": "decimal(12,2)",
    "purchaser_user_id": "bigint",
}


def _sql() -> str:
    assert SCHEMA.is_file(), f"缺少建表脚本 {SCHEMA.relative_to(ROOT)}"
    return SCHEMA.read_text(encoding="utf-8")


def _body() -> str:
    """剥掉注释后的正文，避免说明文字里的词被误判成 DDL。"""
    return re.sub(r"--[^\n]*", "", _sql())


def _table_block(table: str) -> str:
    body = _body()
    match = re.search(rf"CREATE TABLE IF NOT EXISTS {table} \((.*?)\n\) ENGINE", body, re.S)
    assert match, f"找不到 {table} 的建表语句"
    return match.group(1)


def _column_line(table: str, column: str) -> str:
    for line in _table_block(table).splitlines():
        stripped = line.strip()
        if stripped.startswith(column + " "):
            return stripped
    raise AssertionError(f"{table} 缺少列 {column}")


def test_schema_declares_all_procurement_tables() -> None:
    body = _body()
    for table in PROC_TABLES:
        assert f"CREATE TABLE IF NOT EXISTS {table} (" in body, f"缺少建表语句：{table}"


def test_procurement_schema_is_idempotent_and_mysql8() -> None:
    body = _body()
    assert "CREATE INDEX" not in body.upper(), "索引必须内联，否则重复执行报 Duplicate key name"
    assert "DROP TABLE" not in body.upper(), "建表脚本不得包含 DROP TABLE"
    assert "ALTER TABLE" not in body.upper(), "增量变更走独立迁移脚本"
    count = len(re.findall(r"CREATE TABLE", body, re.IGNORECASE))
    if_not_exists = len(re.findall(r"CREATE TABLE IF NOT EXISTS", body, re.IGNORECASE))
    assert count == if_not_exists == len(PROC_TABLES), f"每张表都必须 IF NOT EXISTS（{if_not_exists}/{count}）"
    assert body.count("ENGINE = InnoDB") == len(PROC_TABLES)
    assert body.count("CHARSET = utf8mb4 COLLATE = utf8mb4_bin") == len(PROC_TABLES)


def test_procurement_columns_match_field_mapping() -> None:
    for column, mysql_type in PROC_COLUMNS.items():
        line = _column_line("foray_procurement", column).lower()
        assert mysql_type in line, f"foray_procurement.{column} 类型应为 {mysql_type}，实际：{line}"


def test_purchase_date_is_pure_date_not_datetime() -> None:
    line = _column_line("foray_procurement", "purchase_date").lower()
    assert " date " in f" {line} " and "datetime" not in line, "采购日期必须是纯 DATE，不补零到 00:00"


def test_total_price_is_a_snapshot_not_a_generated_column() -> None:
    line = _column_line("foray_procurement", "total_price").lower()
    assert "generated" not in line, "总价是服务端计算的快照列，不能用数据库生成列（否则改单价就改历史）"
    assert "decimal(12,2)" in line


def test_code_has_unique_index() -> None:
    block = _table_block("foray_procurement").lower()
    assert "unique key uk_foray_procurement_code (code)" in block, "采购编号必须有唯一索引"
    line = _column_line("foray_procurement", "code").lower()
    assert "not null" in line, "采购编号必填"


def test_leader_approval_defaults_to_false() -> None:
    line = _column_line("foray_procurement", "leader_approval").lower()
    assert "bit(1)" in line and "not null" in line and "b'0'" in line


def test_simple_tables_have_base_columns() -> None:
    for table in ["foray_procurement", "foray_procurement_group", "foray_procurement_file",
                  "foray_procurement_approve_log"]:
        block = _table_block(table)
        for column in BASE_COLUMNS:
            assert re.search(rf"^\s+{column}\s", block, re.MULTILINE), f"{table} 缺少公共列 {column}"


def test_business_tables_do_not_carry_tenant_id() -> None:
    for table in PROC_TABLES:
        assert "tenant_id" not in _table_block(table).lower(), f"{table} 不应带 tenant_id（见 foray-schema.sql 说明）"


def test_code_sequence_uses_season_and_abbr_as_primary_key() -> None:
    block = _table_block("foray_proc_code_seq").lower()
    assert "primary key (season, cat_abbr)" in block, "流水表主键必须是 (season, cat_abbr)"
    assert "next_val" in block
    line = _column_line("foray_proc_code_seq", "next_val").lower()
    assert "int" in line and "default 1" in line


def test_file_table_supports_invoice_kind_and_legacy_placeholder() -> None:
    block = _table_block("foray_procurement_file").lower()
    assert "kind" in block
    assert "legacy_name" in block, "迁移时只留文件名的占位行需要 legacy_name"
    line = _column_line("foray_procurement_file", "file_id").lower()
    assert "null" in line, "占位行的 file_id 必须可空"


def test_approve_log_keeps_process_instance_id() -> None:
    block = _table_block("foray_procurement_approve_log").lower()
    assert "process_instance_id" in block, "审批日志要能回溯到 Flowable 流程实例"
    line = _column_line("foray_procurement_approve_log", "operate_time").lower()
    assert "datetime(3)" in line, "操作时间用毫秒精度，与事项验收日志一致"


def test_schema_has_no_credentials_or_connection_strings() -> None:
    text = _sql()
    for forbidden in ("password", "app_secret", "api_key", "jdbc:mysql"):
        assert forbidden not in text.lower(), f"建表脚本不得出现 {forbidden}"


def test_mapping_doc_still_declares_procurement_columns() -> None:
    """对照表是唯一事实来源：脚本只允许实现它写过的列。"""
    doc = MAPPING_DOC.read_text(encoding="utf-8")
    section = doc.split("### 2.8 procurement")[1].split("#### 2.8.1")[0]
    for column in PROC_COLUMNS:
        assert column in section, f"对照表 2.8 节缺少列 {column}，脚本与文档已经分叉"