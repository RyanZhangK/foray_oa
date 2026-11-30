"""阶段 4 迁移建表脚本与迁移骨架（I1）的静态校验。

锁住的是三件运维时必须成立的事实：
1. 三个迁移脚本对空库可重复执行（全部 ``CREATE TABLE IF NOT EXISTS``、索引内联）；
2. ``foray_legacy_id_map`` 有 ``(legacy_table, legacy_id)`` 唯一索引——整条迁移幂等的兜底；
3. 迁移期的三张表都在 ``yudao.tenant.ignore-tables`` 里（foray_* 不带 tenant_id）。

「连跑两次不报错」的真库回执见提交说明；这里守的是脚本不会被后续改动悄悄改坏。
"""

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SCHEMA = ROOT / "sql" / "foray-migration-schema.sql"
APPLICATION = ROOT / "foray-server/src/main/resources/application.yaml"
DO_ROOT = ROOT / "foray-server/src/main/java/cn/foray/oa/server/dal/dataobject/migration"
MAPPER_ROOT = ROOT / "foray-server/src/main/java/cn/foray/oa/server/dal/mysql/migration"
SERVICE_ROOT = ROOT / "foray-server/src/main/java/cn/foray/oa/server/service/migration"
LEGACY_ROOT = SERVICE_ROOT / "legacy"

TABLES = [
    "foray_legacy_id_map",
    "foray_migration_issue",
    "foray_migration_batch",
]

BASE_COLUMNS = ["creator", "create_time", "updater", "update_time", "deleted"]


def read(path: Path) -> str:
    assert path.exists(), f"缺少文件：{path}"
    return path.read_text(encoding="utf-8")


def table_block(sql: str, table: str) -> str:
    start = sql.index(f"CREATE TABLE IF NOT EXISTS {table} (")
    end = sql.index(";", start)
    return sql[start:end]


def test_schema_creates_three_migration_tables_idempotently():
    sql = read(SCHEMA)
    statements = [line.strip() for line in sql.splitlines() if line.lstrip().upper().startswith("CREATE TABLE")]
    assert len(statements) == len(TABLES), f"建表语句条数与表数不符：{statements}"
    assert all(statement.startswith("CREATE TABLE IF NOT EXISTS") for statement in statements), \
        "建表必须带 IF NOT EXISTS，否则第二次执行报错"
    for table in TABLES:
        assert f"CREATE TABLE IF NOT EXISTS {table} (" in sql, f"缺少建表：{table}"
    # 索引内联：独立的 CREATE INDEX 重复执行会报 Duplicate key name
    assert not re.search(r"^\s*CREATE\s+(UNIQUE\s+)?INDEX", sql, re.MULTILINE)


def test_schema_follows_project_conventions():
    sql = read(SCHEMA)
    assert sql.count("ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin") == len(TABLES)
    for column in BASE_COLUMNS:
        assert re.search(rf"^\s+{column}\s", sql, re.MULTILINE), f"缺少公共列 {column}"
    # foray_* 一律不带 tenant_id：租户靠 yudao.tenant.ignore-tables 关闭租户过滤。
    # 只看 DDL 行，文件头的说明性注释里允许出现这个词。
    ddl = "\n".join(line for line in sql.splitlines() if not line.lstrip().startswith("--"))
    assert "tenant_id" not in ddl, "foray_* 表不应带 tenant_id 列，租户靠 ignore-tables 处理"


def test_legacy_id_map_has_unique_legacy_key_and_checksum():
    block = table_block(read(SCHEMA), "foray_legacy_id_map")
    assert "UNIQUE KEY uk_table_legacy (legacy_table, legacy_id)" in block, \
        "缺少 (legacy_table, legacy_id) 唯一索引——迁移幂等的兜底"
    assert "KEY idx_target (target_table, target_id)" in block, "缺少按新记录反查的索引"
    assert "KEY idx_batch (batch_no)" in block, "缺少按批次回滚的索引"
    assert re.search(r"checksum\s+CHAR\(64\)", block), "checksum 必须是 CHAR(64)（sha256 十六进制）"


def test_issue_table_supports_unresolved_count():
    block = table_block(read(SCHEMA), "foray_migration_issue")
    assert re.search(r"resolved\s+BIT\(1\)\s+NOT NULL DEFAULT b'0'", block), \
        "resolved 必须默认未解决，收口判据依赖它"
    assert re.search(r"kind\s+VARCHAR\(32\)", block)
    assert re.search(r"detail\s+VARCHAR\(1000\)", block)
    assert "resolve_note" in block
    # 不建 (legacy_table, legacy_id, kind) 唯一键：同一条旧记录可以同时有多类问题
    assert "UNIQUE KEY" not in block, "issue 表不应有唯一键，否则一条记录只能报一类问题"


def test_batch_table_records_idempotency_evidence():
    block = table_block(read(SCHEMA), "foray_migration_batch")
    for column in ("batch_no", "legacy_table", "target_table", "source_count", "success_count",
                   "dropped_count", "inserted_count", "updated_count", "issue_count", "status",
                   "started_at", "finished_at"):
        assert re.search(rf"`?{column}`?\s", block), f"批次表缺少列 {column}"
    assert "UNIQUE KEY uk_batch_table (batch_no, legacy_table)" in block
    assert re.search(r"started_at\s+DATETIME\(3\)", block), "时刻列统一用 DATETIME(3)"


def test_migration_tables_excluded_from_tenant_filter():
    yaml = read(APPLICATION)
    for table in TABLES:
        assert f"- {table}" in yaml, f"{table} 必须写进 yudao.tenant.ignore-tables"


def test_dos_mirror_schema_columns():
    expected = {
        "ForayLegacyIdMapDO": ["legacyTable", "legacyId", "targetTable", "targetId", "batchNo", "checksum"],
        "ForayMigrationIssueDO": ["batchNo", "legacyTable", "legacyId", "targetTable", "targetId",
                                  "kind", "detail", "resolved", "resolveNote"],
        "ForayMigrationBatchDO": ["batchNo", "legacyTable", "targetTable", "sourceCount", "successCount",
                                  "droppedCount", "insertedCount", "updatedCount", "issueCount", "status",
                                  "detail", "startedAt", "finishedAt"],
    }
    for name, fields in expected.items():
        source = read(DO_ROOT / f"{name}.java")
        assert "@TableName(" in source, f"{name} 缺少 @TableName"
        assert "extends BaseDO" in source, f"{name} 必须继承 BaseDO（公共列由框架填）"
        for field in fields:
            assert re.search(rf"private\s+\w+(<[^>]+>)?\s+{field};", source), f"{name} 缺少字段 {field}"


def test_mappers_expose_idempotent_lookups():
    legacy_mapper = read(MAPPER_ROOT / "ForayLegacyIdMapMapper.java")
    assert "selectByLegacy(String legacyTable, String legacyId)" in legacy_mapper
    assert "selectByTarget(String targetTable, Long targetId)" in legacy_mapper
    assert "selectListByBatch(String batchNo, Collection<String> legacyTables)" in legacy_mapper
    # 幂等判断在服务层，Mapper 不应提供「插入或更新」这种藏着业务规则的方法
    assert "insertOrUpdate" not in legacy_mapper

    issue_mapper = read(MAPPER_ROOT / "ForayMigrationIssueMapper.java")
    assert "countUnresolved()" in issue_mapper
    assert "selectUnresolvedByKind(String kind)" in issue_mapper
    assert "selectOneByKind(String legacyTable, String legacyId, String kind)" in issue_mapper

    batch_mapper = read(MAPPER_ROOT / "ForayMigrationBatchMapper.java")
    assert "selectByBatchAndTable(String batchNo, String legacyTable)" in batch_mapper
    assert "selectRecentList(int limit)" in batch_mapper


def test_issue_kinds_cover_documented_set():
    source = read(SERVICE_ROOT / "ForayMigrationIssueKind.java")
    for code in ("user_unmatched", "invalid_link", "unknown_enum", "checksum_drift",
                 "row_count_mismatch", "amount_mismatch", "data_issue", "dropped"):
        assert f'"{code}"' in source, f"缺少 issue 类型 {code}"
    # 枚举的 code 必须与建表注释/文档口径一致（小写下划线）
    assert not re.search(r'"[A-Z]+_[A-Z]+"', source), "issue kind 必须小写下划线"


def test_migration_scripts_are_independent():
    """四个建表脚本各自可单独在空库上跑，顺序无关。"""
    for name in ("foray-schema.sql", "foray-procurement-schema.sql",
                 "foray-attendance-schema.sql", "foray-migration-schema.sql"):
        sql = read(ROOT / "sql" / name)
        assert sql.strip(), f"{name} 不能为空"
        # 迁移脚本不得引用其他脚本里的表结构（独立执行的前提）
        if name == "foray-migration-schema.sql":
            for other in ("foray_task", "foray_project", "foray_procurement", "foray_attendance_"):
                assert f"REFERENCES {other}" not in sql, "迁移脚本不应有跨表外键，独立执行更稳"