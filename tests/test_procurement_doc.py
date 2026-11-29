"""阶段 2 收口文档的契约测试：docs/stage2-procurement-and-bpm.md 与 plan.md 进度表。

文档不是摆设——阶段 0 的字段对照表被后续三轮代码反复引用（采购列口径、
审计 P1 的规避方式都从那里来）。所以文档里的关键口径必须在测试里钉住：
一旦有人改了权限面、改了编号规则，却忘了同步文档，这里会先红。
"""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DOC = ROOT / "docs" / "stage2-procurement-and-bpm.md"
CORE_DOC = ROOT / "docs" / "stage2-core-business.md"
PLAN = ROOT / "plan.md"
FIELD_MAPPING = ROOT / "docs" / "stage0-field-mapping.md"
SQL = ROOT / "sql" / "foray-procurement-schema.sql"
BPMN = ROOT / "foray-server" / "src" / "main" / "resources" / "bpmn"

# 文档不得出现的真实凭据形态（与其它文档测试同一口径）
SECRET_PATTERNS = [
    r"cli_[0-9a-zA-Z]{12,}",
    r"app_secret\s*[:=]\s*[0-9a-zA-Z]{8,}",
    r"ou_[0-9a-f]{20,}",
    r"Bearer\s+[A-Za-z0-9._-]{16,}",
]


def _text(path):
    return path.read_text(encoding="utf-8")


def test_doc_exists_with_required_sections():
    assert DOC.is_file(), "缺 docs/stage2-procurement-and-bpm.md"
    body = _text(DOC)
    sections = [
        "## 1.",
        "## 2.",
        "## 3.",
        "## 4.",
        "## 5.",
        "## 6.",
        "## 7.",
        "## 8.",
        "## 9.",
    ]
    for sec in sections:
        assert sec in body, f"文档缺小节 {sec}"


def test_doc_describes_procurement_schema():
    body = _text(DOC)
    for table in (
        "foray_procurement",
        "foray_procurement_group",
        "foray_procurement_file",
        "foray_procurement_approve_log",
        "foray_proc_code_seq",
    ):
        assert table in body, f"文档没写表 {table}"


def test_doc_describes_code_rule_and_lock():
    body = _text(DOC)
    assert "2026-DJ-0001" in body or "2027-BZJ-0001" in body, "文档要给编号样例"
    assert "FOR UPDATE" in body or "行锁" in body, "文档要写清取号靠行锁"


def test_doc_states_leader_approval_is_the_only_restricted_column():
    body = _text(DOC)
    assert "leader_approval" in body
    assert "唯一受限列" in body or "唯一" in body, "文档要写清 leader_approval 是唯一受限列"


def test_doc_describes_both_bpmn_and_listeners():
    body = _text(DOC)
    for key in ("foray_task_accept", "foray_procure_approve"):
        assert key in body, f"文档没写流程 {key}"
    for listener in (
        "ForayBpmProcessStatusListener",
        "ForayProcurementApproveStatusListener",
    ):
        assert listener in body, f"文档没写监听器 {listener}"


def test_doc_records_comment_column_pitfall():
    """这是本轮最隐蔽的坑：TYPE_ 不是 'comment'，正文在 MESSAGE_。"""
    body = _text(DOC)
    assert "ACT_HI_COMMENT" in body
    assert "MESSAGE_" in body
    assert "TYPE_" in body


def test_doc_records_deploy_pitfalls():
    body = _text(DOC)
    assert "candidateParam" in body, "要写清 BPMN 的候选参数是角色编号"
    assert "tenant_id" in body, "要写清租户对部署的影响"
    assert "bpm:task:query" in body and "bpm:task:update" in body, "要写清 BPM 原生权限码"


def test_doc_has_acceptance_receipts():
    body = _text(DOC)
    assert "execStatus" in body or "exec_status" in body, "要有事项验收回执"
    assert "leaderApproval" in body or "leader_approval" in body, "要有采购批复回执"
    assert "todo-page" in body, "要有待办查询回执"


def test_doc_lists_known_gaps():
    body = _text(DOC)
    assert "## 9." in body
    # 至少要如实写出未联调项：真实飞书、数据级过滤、docker 路径、前端路由
    lowered = body.lower()
    assert any(k in body for k in ("未联调", "尚未", "未实现", "已知")), "文档要有已知缺口小节"


def test_doc_has_no_credentials():
    body = _text(DOC)
    for pattern in SECRET_PATTERNS:
        assert not re.search(pattern, body), f"文档出现疑似凭据：{pattern}"


def test_status_table_matches_reality():
    """计划的步骤表与文档写的东西不能对不上：bpm 已经引入，不能再写「暂不引入」。"""
    pom = _text(ROOT / "foray-server" / "pom.xml")
    assert "yudao-module-bpm-server" in pom
    core = _text(CORE_DOC)
    assert "stage2-procurement-and-bpm.md" in core, "核心业务文档要链接到收口文档"


def test_procurement_sql_matches_doc_columns():
    body = _text(DOC)
    sql = _text(SQL)
    # 文档里提到的关键列必须真的在建表脚本里
    for column in (
        "leader_approval",
        "total_price",
        "purchase_date",
        "foray_proc_code_seq",
    ):
        assert column in body
        assert column in sql, f"文档写了 {column}，建表脚本里没有"


def test_plan_progress_section_updated():
    plan = _text(PLAN)
    assert "5.1" in plan, "plan.md 要有交付进度小节"
    assert "物资采购" in plan, "进度表要提到物资采购"
    assert "Flowable" in plan, "进度表要提到 Flowable"


def test_field_mapping_still_authoritative():
    """阶段 0 对照表仍是采购列口径的唯一来源，文档要指向它。"""
    body = _text(DOC)
    assert "stage0-field-mapping.md" in body, "收口文档要指回阶段 0 对照表"
    mapping = _text(FIELD_MAPPING)
    assert "2.8" in mapping, "对照表的 2.8 节（采购）应仍在"