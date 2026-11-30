"""事项「完成判定」与「验收结论」必须互相对得上。

plan.md:36 写死了一条规则：「只有验收结论=通过才算完成，不是勾选」。
plan.md §9 的数据质量页又要求列出「状态与验收不一致」的异常项。
两条合起来的意思是：`exec_status` 与 `accept_result` 不允许各说各话。

这条规则曾经真的被破坏过：旧库里有一行「执行状态=进行中 + 验收结论=通过」，
迁移器当时两个字段各迁各的，迁出来就是 exec_status=1 而 final_status=3 ——
看板按「已完成」统计它，事项列表把它列在「进行中」里，同一张表两个答案。
"""
from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
HANDLER = (ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server"
           / "service" / "migration" / "handler" / "TaskMigrationHandler.java")
OVERVIEW = (ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server"
            / "service" / "overview" / "ForayOverviewServiceImpl.java")


def _handler() -> str:
    return HANDLER.read_text(encoding="utf-8")


def test_migration_reconciles_completion_against_acceptance() -> None:
    """迁移必须把两个字段对齐，不能各迁各的。"""
    text = _handler()
    assert "reconcileCompletion(row, ctx, legacyId)" in text, "迁移器没有做完成判定归一"
    # 三条归一各自都要有，缺一条就会漏掉一类矛盾
    assert "验收结论=通过但执行状态为" in text
    assert "执行状态=已完成但验收结论为" in text
    assert "从未提交验收" in text


def test_reconciliation_follows_the_acceptance_first_rule() -> None:
    """方向必须是「信验收结论、改执行状态」，反了就违背 plan.md:36。"""
    text = _handler()
    body = text.split("private void reconcileCompletion", 1)[1]
    # 全部三处都只允许 setExecStatus，不允许 setAcceptResult
    assert "setAcceptResult" not in body, (
        "归一里改了验收结论 —— 验收结论是走过审批流留下的证据，"
        "迁移不该动它；要改的是人随手填的执行状态")
    assert body.count("setExecStatus") >= 3


def test_reconciliation_records_an_issue_for_people_to_review() -> None:
    """动过原值就要报出来。迁移的口径是「可疑就报」，不是悄悄改完就算。"""
    body = _handler().split("private void reconcileCompletion", 1)[1]
    assert body.count("DATA_ISSUE") >= 3, "三处归一都该记 issue"


def test_overview_counts_done_by_acceptance_not_by_exec_status() -> None:
    """看板的「已完成」只能看 accept_result=1，不能看 exec_status=3。"""
    text = OVERVIEW.read_text(encoding="utf-8")
    assert 'block.setDone(count("SELECT COUNT(*)" + base + " AND accept_result = 1"))' in text
    # 反向：不允许拿 exec_status 当完成数
    assert not re.search(r"setDone\(count\([^;]*exec_status\s*=\s*3", text), (
        "完成数用了 exec_status=3 —— 那会把「勾了完成但没走验收」也算进完成")


def test_quality_page_still_reports_the_contradiction() -> None:
    """归一之后仍要能查出历史遗留的矛盾，质量页不能被归一逻辑顺手删掉。"""
    quality = (ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server"
               / "service" / "overview" / "ForayMigrationQualityServiceImpl.java").read_text(encoding="utf-8")
    assert "accept_result = 1 AND exec_status <> 3" in quality, (
        "质量页要保留「通过但没标记完成」的检查项")


def test_final_status_generated_column_matches_the_rule() -> None:
    """DDL 里的生成列必须是这条规则的单一实现，不能各写各的。"""
    ddl = (ROOT / "sql" / "foray-schema.sql").read_text(encoding="utf-8")
    block = ddl.split("CREATE TABLE IF NOT EXISTS foray_task ", 1)[1].split("ENGINE", 1)[0]
    final = re.search(r"final_status\s+TINYINT GENERATED ALWAYS AS \((.*?)\) STORED", block, re.DOTALL)
    assert final, "foray_task 没有 final_status 生成列"
    expr = final.group(1)
    assert "accept_result = 1 THEN 3" in expr, "验收通过必须映射成 3（已完成）"
    assert "accept_result = 3 THEN 4" in expr, "验收取消必须映射成 4（已取消）"