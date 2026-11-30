"""迁移 issue 生命周期：什么时候该重开，什么时候必须闭嘴。

背景（实测踩到的真实事故）：
改了 issue 的 detail 文案之后重跑迁移，**三条已人工签认的条目被一次性重新打开**，
签认说明被抹成 NULL。根因是 record() 只要看见「已签认的问题又出现了」就直接重开，
没区分「问题真的变了」和「只是重新扫到了」。

签认是人工投入。抹掉它等于让人把同样的话再说一遍，而那时他多半已经忘了
当时是怎么判断的。所以这条规则必须固定下来，且要有独立于实现的语义断言。
"""

from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SERVICE = ROOT / "foray-server/src/main/java/cn/foray/oa/server/service/migration/ForayMigrationIssueService.java"
MAPPER = ROOT / "foray-server/src/main/java/cn/foray/oa/server/dal/mysql/migration/ForayMigrationIssueMapper.java"


def _body() -> str:
    return SERVICE.read_text(encoding="utf-8")


def _record_block() -> str:
    """只取 record() 方法体，避免被 closeVanished 之类的邻近逻辑干扰。"""
    source = _body()
    start = source.index("public ForayMigrationIssueDO record(")
    end = source.index("public ", start + 10)
    return source[start:end]


def test_reopen_compares_detail_before_clearing_approval() -> None:
    """重开必须以「描述变了」为前提，不能只看它又出现了。"""
    block = _record_block()
    assert "sameDetail" in block, "record() 里必须有描述比对的结果"
    assert "current.equals(incoming)" in block or "existing.getDetail()" in block

    # 顺序至关重要：比对必须在 setResolved(false) 之前。
    # 反过来写就是「先抹掉签认，再看该不该抹」——事故就是那样发生的。
    same_pos = block.index("sameDetail")
    reopen_pos = block.index("existing.setResolved(false)")
    assert same_pos < reopen_pos, "必须先比对 detail，才允许动 resolved"
    assert re.search(r"if \(sameDetail\)", block), "描述相同时必须早返回"


def test_same_detail_keeps_the_human_note() -> None:
    """描述没变时，绝不能碰 resolve_note。"""
    block = _record_block()
    # 取出 if (sameDetail) 到 return 之间那段，里面不许出现任何写 resolveNote 的语句
    seg_start = block.index("if (sameDetail)")
    seg_end = block.index("return existing;", seg_start)
    seg = block[seg_start:seg_end]
    assert "setResolveNote" not in seg, "描述未变却动了 resolve_note，等于抹掉人工签认"
    assert "setResolved" not in seg, "描述未变却动了 resolved"


def test_changed_detail_does_clear_note_and_resolved() -> None:
    """问题内容真的变了，才该重新打开——否则这条规则会变成「永不重开」。"""
    block = _record_block()
    tail = block[block.index("if (sameDetail)"):]
    reopen = tail[tail.index("return existing;") + len("return existing;"):]
    assert "existing.setResolved(false)" in reopen
    assert "existing.setResolveNote(null)" in reopen
    assert "existing.setDetail(incoming)" in reopen


def test_unresolved_issue_is_left_untouched() -> None:
    """还没签认的条目不必反复 update，原样返回即可。"""
    block = _record_block()
    assert "if (!Boolean.TRUE.equals(existing.getResolved()))" in block
    seg = block[block.index("if (!Boolean.TRUE.equals"):block.index("String incoming")]
    assert "updateById" not in seg, "未签认的条目不该被重复写库"
    assert "return existing" in seg


def test_service_never_approves_itself() -> None:
    """自签认是一条红线：迁移器只能报问题，不能替人点头。

    历史背景：第一版测试想用「grep 所有 setResolved(true)」来守这条线，
    结果立刻误报——closeVanished 与 resolve 里本来就有 setResolved(true)。
    那两处是合法的（一个关掉已消失的问题，一个执行人工签认），
    真正要守的是「record 里不许出现 true」。所以改成按方法切片。
    """
    block = _record_block()
    for call in re.findall(r"setResolved\(([^)]*)\)", block):
        assert call.strip() == "{@code false}" or call.strip() == "false", \
            f"record() 里出现了非 false 的 setResolved({call})，迁移器在替人签认"

    # closeVanished 只能关「本轮没有再出现」的条目
    source = _body()
    close_block = source[source.index("public int closeVanished("):]
    close_block = close_block[: close_block.index("public ", 10)]
    assert "stillPresent.contains(key)" in close_block
    assert "continue;" in close_block, "仍存在的问题不能被顺手关掉"


def test_mapper_offers_kind_scoped_lookup() -> None:
    """同一条旧记录可能同时有多个 kind 的问题，查找必须带 kind。"""
    mapper = MAPPER.read_text(encoding="utf-8")
    assert "selectOneByKind" in mapper
    seg = mapper[mapper.index("selectOneByKind"):]
    seg = seg[: seg.index("}", seg.index("{")) + 1] if "{" in seg else seg
    assert "kind" in seg.lower()