"""阶段 5 文档与准入检查的契约测试。

阶段 5 大部分是组织动作，代码里能守住的是两件事：
准入检查的判据确实按文档写的实现，以及文档没有把「做不到的事」写成「已完成」。
"""

from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DOC = ROOT / "docs" / "stage5-release.md"
GATE_IMPL = ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server" / "service" / "overview" / "ForayReleaseGateServiceImpl.java"
PLAN = ROOT / "plan.md"


def doc() -> str:
    return DOC.read_text(encoding="utf-8")


def test_doc_has_all_sections() -> None:
    text = doc()
    for heading in ("## 1. 这一轮交付了什么", "## 2. 准入检查：五条判据", "## 3. 当前实测状态",
                    "## 4. 切流清单", "## 5. 回滚口径", "## 6. 已知缺口", "## 7. 与 `plan.md` 的对应"):
        assert heading in text, f"缺少小节 {heading}"


def test_doc_gate_table_matches_implementation() -> None:
    """文档里的五个 key 必须与代码里登记的完全一致，不能多也不能少。"""
    impl = GATE_IMPL.read_text(encoding="utf-8")
    code_keys = set(re.findall(r'gate\("([a-z_]+)"', impl))
    doc_keys = set(re.findall(r"^\| `([a-z_]+)` \|", doc(), re.MULTILINE))

    assert code_keys == {"migration_ran", "unresolved_issues", "batch_rows",
                         "row_conservation", "rollback_rehearsed"}
    assert doc_keys == code_keys, f"文档与实现的 key 不一致：文档 {doc_keys ^ code_keys} 对不上"


def test_doc_marks_advisory_item_as_non_blocking() -> None:
    """回滚演练只能提醒——把它写成阻断项就是文档撒谎。"""
    row = [line for line in doc().splitlines() if line.startswith("| `rollback_rehearsed`")]
    assert row, "准入检查表里缺少 rollback_rehearsed"
    assert "否" in row[0], "回滚演练必须标为不阻断"
    impl = GATE_IMPL.read_text(encoding="utf-8")
    seg = impl.split('gate("rollback_rehearsed"')[1].split(");")[0]
    assert "true, false" in seg, "实现里 blocking 必须是 false"


def test_doc_records_the_settled_pitfall() -> None:
    """踩过的坑必须留在文档里，否则下一个人会再踩一次。"""
    text = doc()
    assert "settled" in text
    assert "未签认在两项上都亮红" in text or "两项上都亮红" in text


def test_doc_does_not_claim_release_is_done() -> None:
    text = doc()
    assert "blocking = 1" in text, "当前状态必须如实写出还有阻断项"
    assert "ready = false" in text
    # 明确哪些是组织动作
    assert "组织动作" in text


def test_plan_progress_marks_stage5_in_progress_not_done() -> None:
    plan = PLAN.read_text(encoding="utf-8")
    # plan.md 有两处「| 5 上线 |」：阶段表（第 143 行，写的是做什么）与进度表（§5.1，写的是做到哪）。
    # 不切片就会匹配到阶段表那一行，报出与事实无关的失败。
    assert "### 5.1 交付进度" in plan
    progress = plan.split("### 5.1 交付进度")[1]
    row = [line for line in progress.splitlines() if line.startswith("| 5 上线 |")]
    assert row, "plan.md 进度表缺少阶段 5"
    assert "进行中" in row[0], "真实切流未执行，不能标已完成"
    assert "docs/stage5-release.md" in row[0]


def test_doc_has_no_credentials() -> None:
    text = doc()
    for pattern in (r"app_secret\s*=\s*\S", r"password\s*=\s*\S{6,}", r"Bearer\s+[A-Za-z0-9._-]{20,}"):
        assert not re.search(pattern, text, re.IGNORECASE), f"文档里出现疑似凭据：{pattern}"


def test_doc_points_back_to_stage0_tables_for_field_mapping() -> None:
    text = doc()
    assert "docs/stage0-field-mapping.md" in text
    assert "docs/stage0-id-mapping.md" in text

def test_plan_doc_references_resolve() -> None:
    """plan.md 里 `docs/xxx.md` 形式的引用必须真的存在。

    规划期引一份「旧系统审计」报告很正常，但报告没进仓库、链接又留着，
    读者点开就是 404 —— 规划文档的每个可点路径都该能落地。
    """
    plan = (ROOT / "plan.md").read_text(encoding="utf-8")
    refs = sorted(set(re.findall(r"`(docs/[\w./-]+\.md)`", plan)))
    assert refs, "plan.md 里一个 docs/ 引用都没有，这个检查就没意义了"
    missing = [r for r in refs if not (ROOT / r).exists()]
    assert missing == [], f"plan.md 引用了不存在的文档: {missing}"
