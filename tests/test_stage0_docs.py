"""阶段 0 交付物验收测试：字段级对照表 + id 映射方案。

只校验结构性与口径性内容，不校验文案排版；任何一条关键约束丢失都应让测试失败。
"""
from __future__ import annotations

import re
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]
FIELD_DOC = ROOT / "docs" / "stage0-field-mapping.md"
ID_DOC = ROOT / "docs" / "stage0-id-mapping.md"
PLAN_DOC = ROOT / "plan.md"

# plan.md 1.1 节列出的 8 张旧表（展示名 -> 小节标题里认得的写法）
LEGACY_TABLES = {
    "项目": ("projects", "`projects`", "项目"),
    "事项": ("tasks", "`tasks`", "事项"),
    "重要节点": ("milestones", "`milestones`", "节点"),
    "公共日程": ("schedule", "`schedule`", "日程"),
    "成员统计/考勤": ("members", "`members`", "考勤"),
    "花名册": ("roster", "`roster`", "花名册"),
    "物资采购": ("procurement", "`procurement`", "采购"),
    "值日": ("duty", "`duty`", "值日"),
}

FIELD_TABLE_HEADER = ("旧列名", "旧类型", "新表.列", "MySQL 8 类型", "必填", "默认值", "迁移备注")


def _read(path: Path) -> str:
    assert path.is_file(), f"缺少交付文件：{path}"
    return path.read_text(encoding="utf-8")


@pytest.fixture(scope="module")
def field_doc() -> str:
    return _read(FIELD_DOC)


@pytest.fixture(scope="module")
def id_doc() -> str:
    return _read(ID_DOC)


@pytest.fixture(scope="module")
def plan_doc() -> str:
    return _read(PLAN_DOC)


def test_field_doc_covers_all_legacy_tables(field_doc: str) -> None:
    """8 张旧表必须各自出现在独立小节标题里：语义键或中文表名至少命中一个。"""
    sections = [line for line in field_doc.splitlines() if re.match(r"^#{2,4}\s", line)]
    missing = [
        label
        for label, needles in LEGACY_TABLES.items()
        if not any(any(n in line for n in needles) for line in sections)
    ]
    assert not missing, f"字段对照表缺少旧表小节：{missing}（已找到小节：{sections}）"


def test_field_doc_tables_have_required_columns(field_doc: str) -> None:
    header_cells = ["| " + " | ".join(FIELD_TABLE_HEADER) + " |"]
    found = [line for line in field_doc.splitlines() if line.strip() in header_cells]
    assert len(found) >= 6, f"带完整列头的字段表只有 {len(found)} 张，至少要有 6 张"


def test_field_doc_uses_mysql8_types(field_doc: str) -> None:
    assert "MySQL 8" in field_doc
    for token in ("bigint", "varchar", "datetime(3)", "date", "decimal", "bit(1)"):
        assert token in field_doc, f"缺少 MySQL 8 列型 {token}"


def test_field_doc_keeps_date_precision_rule(field_doc: str) -> None:
    assert "due_precision" in field_doc
    assert "time_precision" in field_doc
    assert "不虚构" in field_doc or "不补时刻" in field_doc
    assert "次日 00:00" in field_doc, "纯日期临期必须写明按次日 00:00 排他"


def test_field_doc_keeps_business_rules(field_doc: str) -> None:
    for token in (
        "P0",  # 优先级
        "accept_result",  # 验收结论
        "72",  # 临期小时
        "30",  # 考勤阈值
        "> 30",  # 恰好 30 不达标
        "foray_proc_code_seq",  # 采购编号流水
        "leader_approval",  # 组长批复权限
        "Asia/Shanghai",
    ):
        assert token in field_doc, f"缺少业务规则关键内容：{token}"


def test_field_doc_reuses_yudao_native_tables(field_doc: str) -> None:
    for table in (
        "system_users",
        "system_dept",
        "system_role",
        "infra_file",
        "infra_job",
        "bpm_process_instance",
        "system_operate_log",
    ):
        assert table in field_doc, f"未声明复用 yudao 原生表：{table}"
    assert "模块化单体" in field_doc
    assert "不做微服务" in field_doc or "不拆微服务" in field_doc


def test_id_doc_declares_legacy_map(id_doc: str) -> None:
    assert "foray_legacy_id_map" in id_doc
    assert "CREATE TABLE foray_legacy_id_map" in id_doc
    for col in ("legacy_table", "legacy_id", "target_table", "target_id", "batch_no", "checksum"):
        assert col in id_doc, f"映射表缺少列：{col}"
    assert "UNIQUE KEY uk_table_legacy (legacy_table, legacy_id)" in id_doc


def test_id_doc_covers_identity_mapping(id_doc: str) -> None:
    assert "feishu_open_id" in id_doc
    assert "人工确认清单" in id_doc
    assert "foray_leader" in id_doc and "foray_maintainer" in id_doc
    assert "system_dept" in id_doc
    assert "foray_proc_code_seq" in id_doc
    assert "请假周" in id_doc  # 考勤周的请假口径必须随人员归位一起迁移


def test_id_doc_has_validation_and_rollback(id_doc: str) -> None:
    for token in ("行数守恒", "幂等", "CAS", "回滚", "batch_no"):
        assert token in id_doc, f"缺少迁移口径：{token}"
    for ref in ("P1-1", "P1-2", "P1-3", "P1-4", "P1-9", "P1-10"):
        assert ref in id_doc, f"未规避审计缺陷 {ref}"


def test_field_doc_keeps_due_soon_for_both_precisions(field_doc: str) -> None:
    """72h 临期必须对纯日期与精确时刻都成立（旧 compute.due_boundary 语义）。"""
    assert "due_boundary" in field_doc
    assert "72 HOUR" in field_doc or "72h" in field_doc
    assert "排他" in field_doc
    # 逾期/临期都要先排除已完成与已取消
    assert "final_status IN (0,1,2)" in field_doc.replace(" ", " ")


def test_field_doc_keeps_multi_project_progress(field_doc: str) -> None:
    """项目完成率必须按多项目关联集合判定（审计 P2-7），不能只看单值 project_id。"""
    assert "foray_task_extra_project" in field_doc
    assert "P2-7" in field_doc
    assert "四舍五入" in field_doc or "银行家舍入" in field_doc


def test_field_doc_keeps_schedule_status_aliases(field_doc: str) -> None:
    assert "待进行" in field_doc and "已结束" in field_doc


def test_docs_do_not_leak_credentials(field_doc: str, id_doc: str) -> None:
    blob = field_doc + "\n" + id_doc
    forbidden = re.compile(r"(app_secret|cli_[0-9a-zA-Z]{12,}|ou_[0-9a-f]{20,}|t-[0-9a-f]{8,}|Bearer )")
    hits = forbidden.findall(blob)
    assert not hits, f"文档出现疑似真实凭据：{set(hits)}"
    assert "App ID / Secret" not in blob or "不含任何" in blob


def test_docs_follow_plan_stage0_scope(field_doc: str, plan_doc: str) -> None:
    assert "阶段 0" in field_doc
    assert "字段级对照表" in plan_doc or "字段级对照表" in field_doc
    # 阶段 0 只做对照与映射，不落代码
    assert "不落代码" in field_doc or "不含任何实现代码" in field_doc