"""阶段 4 文档与进度表的契约。

技术文档的价值在于「能对上代码」：这里逆查文档里写的表名、接口路径、配置键、
实测数字是否真的存在于代码与 DDL 中。文档写飘了，测试会先叫。
"""

from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DOC = ROOT / "docs" / "stage4-migration-and-overview.md"
PLAN = ROOT / "plan.md"
DDL = ROOT / "sql" / "foray-migration-schema.sql"
SERVER = ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server"


def _read(path: Path) -> str:
    assert path.is_file(), f"缺少文件：{path}"
    return path.read_text(encoding="utf-8")


def test_document_sections_are_complete():
    """九个一级小节齐全：交了什么、三张表、怎么跑、处理器、踩坑、回执、口径、缺口、对应关系。"""
    doc = _read(DOC)
    for index in range(1, 10):
        assert re.search(rf"^## {index}\. ", doc, re.MULTILINE), f"缺少第 {index} 节"

    # 出口条件这句话必须在文档里被明确解释
    assert "迁移后差异清单为空或已逐条签认" in doc
    # 已知缺口不能省：没有缺口的迁移文档不可信
    assert "## 8. 已知缺口" in doc


def test_document_tables_match_ddl():
    """文档里点名的三张表、关键列、唯一键与索引，DDL 里必须真有。"""
    doc = _read(DOC)
    ddl = _read(DDL)
    for table in ("foray_legacy_id_map", "foray_migration_issue", "foray_migration_batch"):
        assert table in doc, f"文档没提 {table}"
        assert f"CREATE TABLE IF NOT EXISTS {table}" in ddl, f"DDL 缺 {table}"

    for column in ("legacy_table", "legacy_id", "target_table", "target_id", "checksum",
                   "batch_no", "resolved", "resolve_note", "before_rows", "after_rows",
                   "inserted_count", "dropped_count"):
        assert column in doc, f"文档没解释列 {column}"
        assert column in ddl, f"DDL 缺列 {column}"

    assert "uk_table_legacy" in doc and "uk_table_legacy" in ddl
    assert "uk_batch_table" in doc and "uk_batch_table" in ddl


def test_issue_table_has_no_unique_key_and_resolved_defaults_false():
    """问题表刻意无唯一键（一条记录可以踩多个坑），resolved 默认 b'0'。"""
    ddl = _read(DDL)
    block = ddl.split("CREATE TABLE IF NOT EXISTS foray_migration_issue")[1].split("ENGINE")[0]
    assert "UNIQUE KEY" not in block, "问题表不能有唯一键，否则同一条记录的第二类问题写不进去"
    assert re.search(r"resolved\s+BIT\(1\)\s+NOT NULL\s+DEFAULT\s+b'0'", block, re.IGNORECASE), \
        "resolved 必须默认 0"


def test_document_endpoints_exist_in_controllers():
    """文档写的四个接口路径，控制器里必须能对出来。"""
    doc = _read(DOC)
    endpoints = {
        "/admin-api/foray/overview/summary": (
            SERVER / "controller" / "admin" / "overview" / "ForayOverviewController.java",
            '@RequestMapping("/foray/overview")', '@GetMapping("/summary")'),
        "/admin-api/foray/workbench/summary": (
            SERVER / "controller" / "admin" / "overview" / "ForayWorkbenchController.java",
            '@RequestMapping("/foray/workbench")', '@GetMapping("/summary")'),
        "/admin-api/foray/migration/quality": (
            SERVER / "controller" / "admin" / "migration" / "ForayMigrationController.java",
            '@RequestMapping("/foray/migration")', '@GetMapping("/quality")'),
        "/admin-api/foray/migration/report": (
            SERVER / "controller" / "admin" / "migration" / "ForayMigrationController.java",
            '@RequestMapping("/foray/migration")', '@GetMapping("/report")'),
    }
    for path, (source, class_mapping, method_mapping) in endpoints.items():
        assert path in doc, f"文档没写接口 {path}"
        text = _read(source)
        assert class_mapping in text, f"{source.name} 缺 {class_mapping}"
        assert method_mapping in text, f"{source.name} 缺 {method_mapping}，接口会404"


def test_document_config_keys_match_properties():
    """文档列的 foray.migration.* 配置键必须在属性类里真有。"""
    doc = _read(DOC)
    props = _read(SERVER / "service" / "migration" / "ForayMigrationProperties.java")
    keys = {
        "run": "private boolean run",
        "source-path": "sourcePath",
        "sample-enabled": "sampleEnabled",
        "dry-run": "dryRun",
        "batch-no": "batchNo",
        "verify-after-run": "verifyAfterRun",
    }
    for key, field in keys.items():
        assert f"`{key}`" in doc, f"文档没写配置 {key}"
        assert field in props, f"属性类缺 {key}（字段 {field}）"

    # 默认必须关闭：误启动就跑迁移是灾难
    assert "private boolean run = false;" in props
    assert "默认关闭" in doc or "`false`" in doc


def test_document_migration_counts_are_kind_consistent():
    """文档里的九种 issue kind 与枚举必须一一对应。"""
    doc = _read(DOC)
    kind_enum = _read(SERVER / "service" / "migration" / "ForayMigrationIssueKind.java")
    codes = re.findall(r'^\s+([A-Z_]+)\("([a-z_]+)"', kind_enum, re.MULTILINE)
    assert len(codes) == 9, f"kind 枚举应为 9 种，实际 {len(codes)}"
    for _, code in codes:
        assert f"`{code}`" in doc, f"文档漏了 kind {code}"


def test_document_quality_rules_match_service():
    """七条数据质量口径在文档与 Service 里必须同名同数。"""
    doc = _read(DOC)
    service = _read(SERVER / "service" / "overview" / "ForayMigrationQualityServiceImpl.java")
    keys = ("missing_owner", "missing_due", "status_accept_conflict", "end_before_start",
            "invalid_link", "attachment_pending", "week_hours_out_of_range")
    for key in keys:
        assert f"`{key}`" in doc, f"文档漏了口径 {key}"
        assert f'"{key}"' in service, f"Service 缺口径 {key}"


def test_document_records_real_receipts():
    """实测回执必须有具体数字，不能只有形容。"""
    doc = _read(DOC)
    for token in ("342 passed", "ui-r2", "rel-r11", "mappedRows", "settled", "unresolvedIssues"):
        assert token in doc, f"回执缺 {token}"

    # 跨组隔离的三个真账号与部门 id
    assert "mec001" in doc and "alg001" in doc
    assert "[155]" in doc and "[158]" in doc
    assert "403" in doc and "没有该操作权限" in doc


def test_document_pitfalls_are_numbered_and_actionable():
    """踩坑小节每一条都要说明「错在哪」而不是只起个标题。"""
    doc = _read(DOC)
    section = doc.split("## 5. 这一轮踩的坑")[1].split("## 6.")[0]
    heads = re.findall(r"^### 5\.(\d+) ", section, re.MULTILINE)
    assert len(heads) >= 10, f"踩坑条目过少（{len(heads)}），本阶段实测踩了 11 条"
    # 每条至少有正文
    for part in re.split(r"^### 5\.\d+ ", section, flags=re.MULTILINE)[1:]:
        assert len(part.strip()) > 60, "踩坑条目正文过短，说不清根因"


def test_plan_progress_marks_stage_four_done():
    """plan.md 的 §5.1 进度表：阶段 4 标已完成并指向本文档。"""
    plan = _read(PLAN)
    progress = plan.split("### 5.1 交付进度")[1]
    match = re.search(r"^\| 4 汇总与迁移 \| (.+?) \| (.+?) \|$", progress, re.MULTILINE)
    assert match, "找不到阶段 4 的进度行"
    assert match.group(1).strip() == "已完成"
    assert "docs/stage4-migration-and-overview.md" in match.group(2)

    # 阶段 6 部署未真正执行，不能因「阶段 5 验收完成了」就被顺手标成已完成：
    # 真实部署仍是组织动作，进度表必须如实反映（当前是「进行中」）。
    row6 = re.search(r"^\| 6 部署 \| (.+?) \|", progress, re.MULTILINE)
    assert row6, "进度表缺少阶段 6"
    assert row6.group(1).strip() != "已完成", "阶段 6 的真实部署未执行，不能标已完成"


def test_document_has_no_credentials():
    """文档不得出现真实凭据。"""
    doc = _read(DOC)
    forbidden = ("app_secret=", "api_key=", "Bearer ", "cli_", "ou_", "密码：")
    for token in forbidden:
        assert token not in doc, f"文档里出现疑似凭据：{token}"


def test_document_links_back_to_stage_zero_mapping():
    """迁移口径的源头是阶段 0 的两份对照表，必须点回去。"""
    doc = _read(DOC)
    assert "stage0-id-mapping.md" in doc
    assert "stage0-field-mapping.md" in doc or "field-mapping" in doc