"""阶段 4 迁移收口：消失的问题必须自动关闭。

背景（真库实测）：初版迁移 12 条未解决，其中 7 条是「花名册/值日里的 mec001、alg001
匹配失败」。补上登录名匹配后重跑，花名册从「成功 0 / 失败 5」变成「成功 2 / 失败 3」，
源数据已经正确落库 —— 但 issue 表里那 7 条仍然 `resolved = 0`。

原因很简单：迁移器只在「问题仍然存在」时才写 issue，修好之后那条记录再也不会被碰到，
`resolved` 就永远停在 0。而 plan.md 阶段 4 的出口条件是「差异清单为空或已逐条签认」，
`unresolved = 0` 是硬指标 —— 不自动关闭，这个指标永远到不了 0，收口判断形同虚设。

安全性依赖一个前提：迁移器每轮都把该表的**全部**旧记录重扫一遍，
所以「本轮没有产生 = 问题已不复存在」成立。这一前提由处理器不缓存、不跳过的实现保证。
"""
from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server"
SERVICE = JAVA / "service" / "migration" / "ForayMigrationIssueService.java"
MIGRATOR = JAVA / "service" / "migration" / "ForayLegacyMigrator.java"
MAPPER = JAVA / "dal" / "mysql" / "migration" / "ForayMigrationIssueMapper.java"


def read(path: Path) -> str:
    assert path.exists(), f"缺少文件 {path.relative_to(ROOT)}"
    return path.read_text(encoding="utf-8")


def test_service_exposes_close_vanished() -> None:
    src = read(SERVICE)
    assert "public int closeVanished(" in src, "缺少 closeVanished"
    body = src.split("public int closeVanished(")[1].split("public void resolve")[0]
    assert "selectListUnresolvedByTable" in body, "关闭逻辑必须只处理本表未解决行"
    assert "stillPresent" in body and "continue" in body, "本轮仍然成立的问题不能被关掉"
    assert "setResolved(true)" in body
    assert "setResolveNote(" in body, "自动关闭必须留痕，与人工签认共用 resolve_note"


def test_close_only_touches_own_table() -> None:
    body = read(SERVICE).split("public int closeVanished(")[1].split("public void resolve")[0]
    assert "table.getLegacyTable()" in body, "关闭范围必须限定本张旧表"


def test_migrator_calls_close_with_this_rounds_keys() -> None:
    src = read(MIGRATOR)
    body = src.split("private void writeIssues(")[1].split("public int issueCountOf")[0]
    assert "closeVanished(" in body, "迁移器没有调用自动关闭"
    record = body.index("issueService.record(")
    close = body.index("closeVanished(")
    assert record < close, "必须先登记本轮问题，再按 seen 关闭消失的问题"
    assert "seen" in body, "close 要用本轮去重后的键集合"


def test_mapper_has_unresolved_by_table() -> None:
    src = read(MAPPER)
    assert "selectListUnresolvedByTable" in src
    body = src.split("selectListUnresolvedByTable")[1].split("default long countUnresolved")[0]
    assert "getResolved, false" in body


def test_manual_resolve_still_available() -> None:
    """自动关闭不能顶替人工签认：确实需要人判断的条目仍要留着让人填说明。"""
    src = read(SERVICE)
    assert "public void resolve(Long issueId, String note)" in src
    assert "自动关闭" in src and "人工确认" in src


def test_quality_page_counts_reflect_auto_close() -> None:
    """数据质量页的未解决数直接读 countUnresolved，自动关闭后才能归零。"""
    impl = read(JAVA / "service" / "overview" / "ForayMigrationQualityServiceImpl.java")
    assert "countUnresolved" in impl or "unresolvedIssues" in impl