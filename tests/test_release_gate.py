"""上线准入检查的契约测试。

为什么值得写：准入检查最容易出的错不是「算错了」，而是**把一项算成两项**或者
**把提示项当成阻断项**。前者会让运维照着提示往错方向排查（本轮就踩到过：
`settled` 的定义把「有失败行」和「有未签认条目」并成一个布尔，
于是 5 条未签认在「批次收口」那一项上又报了一次，提示还写着「重跑批次」）。
后者会让一个本来可以上线的版本被卡住。

所以这里不测「能不能连数据库」，只测**判据本身**：哪一项读什么、怎么换算成通过与否。
"""

from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
GATE_IMPL = ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server" / "service" / "overview" / "ForayReleaseGateServiceImpl.java"
GATE_VO = ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server" / "controller" / "admin" / "migration" / "vo" / "ForayReleaseGateRespVO.java"
CONTROLLER = ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server" / "controller" / "admin" / "migration" / "ForayMigrationController.java"
REPORT_IMPL = ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server" / "service" / "overview" / "ForayMigrationReportServiceImpl.java"
MIGRATOR = ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server" / "service" / "migration" / "ForayLegacyMigrator.java"


def strip_comments(source: str) -> str:
    source = re.sub(r"/\*.*?\*/", "", source, flags=re.S)
    return re.sub(r"//[^\n]*", "", source)


def gate_body() -> str:
    return strip_comments(GATE_IMPL.read_text(encoding="utf-8"))


def test_gate_checks_batch_rows_and_unresolved_separately() -> None:
    """批次失败行与未签认条目必须是两项，不能共用 report.settled。"""
    body = gate_body()

    assert "report.getSettled()" not in body, \
        "settled = 无失败行 且 无未签认，拿它判「批次收口」会把未签认项重复计一次"
    assert 'gate("batch_rows"' in body
    assert 'gate("unresolved_issues"' in body

    # 未签认只由 issueMapper.countUnresolved() 决定
    unresolved_gate = body.split('gate("unresolved_issues"')[1].split(");")[0]
    assert "issueMapper.countUnresolved()" in body.split('gate("unresolved_issues"')[0]
    assert "con.setValue" not in unresolved_gate


def test_gate_requires_a_migration_run_before_anything_else() -> None:
    """没跑过迁移时其它项都是 0，看上去全绿——必须单独拦一道。"""
    body = gate_body()
    assert 'gate("migration_ran"' in body
    ran_gate = body.split('gate("migration_ran"')[1].split(");")[0]
    assert "report.getBatchNo()" in body.split('gate("migration_ran"')[0]
    assert "ran" in ran_gate


def test_rollback_rehearsal_is_advisory_not_blocking() -> None:
    """回滚演练在账本里没有事实可查，只能提醒；谎报「已演练」比不检查更危险。"""
    body = gate_body()
    seg = body.split('gate("rollback_rehearsed"')[1].split(");")[0]
    assert "true, false" in seg, "blocking 参数必须是 false"
    assert "人工确认" in seg


def test_gate_is_read_only_and_has_no_force_pass_switch() -> None:
    """准入检查不能有副作用，也不能提供把红色变绿的按钮。"""
    body = gate_body()
    for forbidden in ("insert", "updateById", "delete", "setResolved", "force", "override", "bypass"):
        assert forbidden not in body, f"准入检查里不该出现 {forbidden}"

    controller = strip_comments(CONTROLLER.read_text(encoding="utf-8"))
    assert '@GetMapping("/gate")' in controller
    assert "foray:migration:query" in controller.split('@GetMapping("/gate")')[1].split("public")[0]


def test_gate_ready_follows_blocking_items_only() -> None:
    """ready 只能是「所有阻断项都通过」，提示项不参与。"""
    body = gate_body()
    ready_line = [line for line in body.splitlines() if "setReady(" in line][0]
    assert "blocking == 0" in ready_line

    blocking_count = [line for line in body.splitlines() if "long blocking" in line][0]
    assert "getBlocking()" in body.split(blocking_count)[1].split(";")[0]
    assert "getPassed()" in body.split(blocking_count)[1].split(";")[0]


def test_gate_vo_declares_blocking_and_hint() -> None:
    """前端要靠 blocking 区分「红了但能上」与「红了不能上」。"""
    vo = strip_comments(GATE_VO.read_text(encoding="utf-8"))
    for field in ("private Boolean ready", "private Integer blockingCount",
                  "private List<Gate> gates", "private Boolean passed",
                  "private Boolean blocking", "private String hint", "private String expected"):
        assert field in vo, f"缺少字段 {field}"


def test_failed_rows_excludes_dropped_rows() -> None:
    """失败行 = 源 - 成功 - 丢弃，只数「真失败（异常）」。

    丢弃（dropped）是迁移器主动筛出的脏数据（缺姓名 / 缺日期 / 人员匹配不上），
    本应进清单靠签认关闭，不是「失败行」。原来用「源 - 成功」数，把丢弃也算成失败：
    十几个未签认条目明明清空了，闸门 batch_rows 却还报 4 条（就是那 4 条被丢弃的花名册/值日）。
    """
    source = REPORT_IMPL.read_text(encoding="utf-8")
    # 定位 failedRows 的计算段
    start = source.index("long failedRows = 0L")
    end = source.index("resp.setSettled", start)
    seg = source[start:end]
    assert "getSuccessCount()" in seg, "必须用成功条数参与计算"
    assert "getSourceCount()" in seg, "必须用源条数做被减数"
    assert "getDroppedCount()" in seg, "必须用丢弃条数扣掉规则丢弃"
    assert "source - success - dropped" in seg, "失败行必须为「源 - 成功 - 丢弃」"
    assert "getFailedCount()" not in seg, "不能再靠 failedCount 数失败行（它可能恒为 0）"


def test_batch_dropped_count_stores_rule_drop_not_failed_count() -> None:
    """dropped_count 必须存「规则主动丢弃」数，不能存「没成功落库」总数。

    ForayLegacyMigrator#recordBatch 原来把 stats.failedCount()（= 丢弃 + 异常）写进
    dropped_count，报告层就分不清「丢弃」和「真失败」，闸门把丢弃当失败行拦截。
    """
    source = MIGRATOR.read_text(encoding="utf-8")
    seg = source[source.index("setDroppedCount"): source.index("setDroppedCount") + 260]
    assert "ctx.droppedCount()" in seg, "dropped_count 要存规则丢弃数"
    assert "stats.failedCount()" not in seg, "不能把 failedCount（丢弃+异常）混进 dropped_count"


def test_settled_is_computed_from_the_same_failed_rows() -> None:
    """settled 必须用刚算出来的 failedRows，不能用一个更早的变量。

    原来 settled 用的是 failedTotal，而 failedTotal 在 failedRows 赋值之前就读好了，
    属于同一类「读旧值」的缺陷。
    """
    source = REPORT_IMPL.read_text(encoding="utf-8")
    start = source.index("long failedRows = 0L")
    end = source.index("resp.setSettled", start) + 200
    seg = source[start:end]
    assert "setSettled(failedRows == 0" in seg, "settled 必须由 failedRows 决定"


def test_gate_reports_failed_rows_as_blocking() -> None:
    """batch_rows 是阻断项，不是提示。"""
    source = GATE_IMPL.read_text(encoding="utf-8")
    start = source.index("batch_rows")
    seg = source[max(0, start - 400):start + 400]
    assert "true," in seg, "batch_rows 必须是阻断项"
