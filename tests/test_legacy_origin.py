"""阶段 5 前置：来源列 legacy_id 的契约。

这条契约只有一句话：**来源是历史事实，只由第一次写入确定，之后谁都不能改。**

为什么值得单独一个文件守：迁移器是唯一能给这列赋值的代码，而它有两处写入点——
新插入（应该写）和断点重跑命中复用（绝不能写）。后者最难发现：复用分支里
`row` 变量已经被回填成了数据库里的那一行，随手一句 `setLegacyId` 就会把
一条手工新建的记录标成「飞书迁来的」，而且因为 PATCH 走的是同一段代码，
重跑一次迁移就会悄悄污染一批数据。这次是用哨兵值实测证明没发生的。
"""
from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SERVER = ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server"
HANDLERS = SERVER / "service" / "migration" / "handler"
DDL = ROOT / "sql" / "foray-legacy-origin-schema.sql"

# (处理器文件, 目标表, 插入语句)
TABLES = [
    ("ProjectMigrationHandler.java", "foray_project", "projectMapper.insert(row);"),
    ("TaskMigrationHandler.java", "foray_task", "taskMapper.insert(row);"),
    ("MilestoneMigrationHandler.java", "foray_milestone", "milestoneMapper.insert(row);"),
    ("ScheduleMigrationHandler.java", "foray_schedule", "scheduleMapper.insert(row);"),
    ("ProcurementMigrationHandler.java", "foray_procurement", "procurementMapper.insert(row);"),
]


def test_every_migrated_table_has_the_origin_column() -> None:
    """五张会被迁移写入的表都要有来源列，缺一张就等于那张表无法回查。"""
    ddl = DDL.read_text(encoding="utf-8")
    for _, table, _ in TABLES:
        block = ddl.split(f"ALTER TABLE {table}")[1].split("ALTER TABLE")[0]
        assert "ADD COLUMN legacy_id" in block, f"{table} 缺少 legacy_id"
        # 允许为空是刻意的：NULL 表示「新系统内新建」，与「迁来的但没 id」是两回事
        assert re.search(r"legacy_id VARCHAR\(64\) NULL", block), f"{table} 的 legacy_id 必须允许 NULL"
        assert "idx_" in block and "legacy" in block, f"{table} 的 legacy_id 应当有索引，差异回查会按它筛"


def test_handlers_write_the_origin_only_on_insert() -> None:
    """插入点前必须有一句 setLegacyId，且整段代码里只能有这么一句。"""
    for filename, table, insert in TABLES:
        text = (HANDLERS / filename).read_text(encoding="utf-8")
        assert insert in text, f"{filename}: 找不到插入语句 {insert}"
        assert "setLegacyId(record.getRecordId())" in text, f"{filename}: 插入时没写来源列"
        writes = text.count("setLegacyId(")
        assert writes == 1, (
            f"{filename}: setLegacyId 出现 {writes} 次。复用分支（断点重跑命中的已有行）"
            "若也调它，就会把手工新建的记录改写成迁移来源")
        # 插入语句必须紧跟在 setLegacyId 之后，不能隔着别的逻辑
        assert re.search(
            r"setLegacyId\(record\.getRecordId\(\)\);\s*\n\s*" + re.escape(insert), text), (
            f"{filename}: setLegacyId 与插入语句之间夹了别的逻辑，赋值可能不生效")


def test_reuse_branch_does_not_touch_the_origin() -> None:
    """复用分支只允许改「业务行的当前值」，不允许改来源。"""
    for filename, _, _ in TABLES:
        text = (HANDLERS / filename).read_text(encoding="utf-8")
        # 复用分支的典型形态是 `if (existing != null) { ... countReused() ... }`
        match = re.search(r"if \(existing != null\) \{(.*?)\n        \}", text, re.DOTALL)
        assert match, f"{filename}: 没找到复用分支，测试需要跟着实现改"
        branch = match.group(1)
        assert "setLegacyId" not in branch, (
            f"{filename}: 复用分支里出现 setLegacyId —— 重跑迁移会污染已有来源标记")


def test_do_fields_exist_for_every_table() -> None:
    """DO 必须有对应字段，否则列加了也写不进去。"""
    dos = {
        "project": "ForayProjectDO.java",
        "task": "ForayTaskDO.java",
        "milestone": "ForayMilestoneDO.java",
        "schedule": "ForayScheduleDO.java",
        "procurement": "ForayProcurementDO.java",
    }
    for pkg, filename in dos.items():
        text = (SERVER / "dal" / "dataobject" / pkg / filename).read_text(encoding="utf-8")
        assert "private String legacyId;" in text, f"{filename} 缺 legacyId 字段"


def test_ddl_explains_why_null_is_meaningful() -> None:
    """DDL 注释要写清 NULL 的语义。

    这列如果被后来的人改成 `NOT NULL DEFAULT ''`，数据不会报错，
    但「新系统内新建」这个信息就永远丢了——所以理由必须留在文件里。
    """
    ddl = DDL.read_text(encoding="utf-8")
    assert "NULL 表示新系统内新建" in ddl
    assert "允许 NULL" in ddl or "允许 NULL 而不给默认值" in ddl
    # 一句话说明它和 legacy_id_map 的分工，避免有人以为可以删掉其中一边
    assert "foray_legacy_id_map" in ddl
    # 值日和考勤周不加列的理由也要留下来，否则后人会「顺手补齐」
    assert "foray_attendance_duty" in ddl