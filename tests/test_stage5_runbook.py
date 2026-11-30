"""阶段 5 试行手册的契约测试。

这份手册最危险的地方在于它教人「切一部分人的旧门户」。
所以测试守的不是文笔，是那几条让试行可退的性质：
默认一个都不切、回退能停在任意一步、探针不写业务数据。
"""

from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DOC = ROOT / "docs" / "stage5-cutover-runbook.md"
RELEASE = ROOT / "docs" / "stage5-release.md"
PLAN = ROOT / "plan.md"


def _doc() -> str:
    assert DOC.is_file(), "缺少 docs/stage5-cutover-runbook.md"
    return DOC.read_text(encoding="utf-8")


def test_runbook_has_required_sections() -> None:
    text = _doc()
    for heading in (
        "## 1. 为什么需要试行",
        "## 2. 两个端点",
        "## 3. 试行步骤",
        "## 4. 反悔演练",
        "## 5. 与准入闸门的关系",
        "## 6. 已知缺口",
    ):
        assert heading in text, f"手册缺少小节 {heading}"


def test_runbook_documents_all_three_endpoints() -> None:
    text = _doc()
    for path in (
        "/admin-api/foray/legacy/readonly",
        "/admin-api/foray/legacy/cutover",
        "/admin-api/foray/legacy/cutover/rehearse",
    ):
        assert path in text, f"手册没有记录端点 {path}"


def test_runbook_states_the_default_is_nobody_cut_over() -> None:
    """默认一个都不切，是这条试行路径唯一让人敢开的前提。"""
    text = _doc()
    assert "默认一个都没有" in text or "默认一个都不切" in text
    # 必须写清「怎么退」，否则读者只会前进不敢回退
    assert "cutover: false" in text or "`cutover` 改回" in text


def test_runbook_says_rollback_is_one_step_at_a_time() -> None:
    """反悔演练必须写成逐个回退。

    之前这里只查「逐个」两个字出现过：
    第一次改坏时我替换的是另一处措辞，第二次替换的词又正好在正文里没出现，
    两次都假绿。现在直接查**接口那一段**的语义句。
    """
    text = _doc()
    rehearse = text.split("## 4. 反悔演练")[1].split("## 5.")[0]
    assert "一次只把一个人的" in rehearse, "反悔演练必须写明一次只回退一个人"
    assert "所有人同时" in rehearse or "一次全撤" in rehearse, "必须对比说明为什么不一次全撤"


def test_runbook_forbids_writes_from_the_probe() -> None:
    text = _doc()
    assert "不写任何业务表" in text, "探针不得写业务数据，这条要写进手册"


def test_runbook_does_not_claim_cutover_is_done() -> None:
    """手册不能把「准备好了」写成「已经切完了」。"""
    text = _doc()
    for phrase in ("切流已完成", "已关旧门户", "全部用户已迁移"):
        assert phrase not in text, f"手册不该出现 {phrase!r}"


def test_runbook_has_no_credentials() -> None:
    text = _doc()
    for pattern in (r"app_secret\s*=", r"api_key\s*=", r"Bearer\s+[A-Za-z0-9._-]{20,}", r"密码[:：]\s*\S"):
        assert not re.search(pattern, text), f"手册疑似写入凭据: {pattern}"


def test_release_doc_links_to_the_runbook() -> None:
    """主文档要能点到试行手册，否则没人知道有这条路径。"""
    release = RELEASE.read_text(encoding="utf-8")
    assert "stage5-cutover-runbook.md" in release, "stage5-release.md 没有指向试行手册"


def test_plan_points_stage_five_at_both_docs() -> None:
    plan = PLAN.read_text(encoding="utf-8")
    progress = plan.split("### 5.1 交付进度")[1]
    row5 = re.search(r"^\| 5 上线 \| (.+?) \| (.+?) \|", progress, re.MULTILINE)
    assert row5, "进度表缺少阶段 5"
    assert "stage5-release.md" in row5.group(2)
    assert "stage5-cutover-runbook.md" in row5.group(2)
    assert row5.group(1).strip() != "已完成", "真实切流未执行，不能标已完成"