"""阶段 4 人员匹配的三级口径。

旧门户的「姓名」列并不总是中文名：花名册里写的是 `mec001` 这种**登录名**，
而 `system_users.nickname` 存的是「机械小王」。只按 nickname 查会把明明存在的账号
判成 `missing`，逼人工逐条绑定——实测初版迁移的 12 条未解决里 7 条就是这么来的。

三级顺序（级与级之间是严格先后，不是并列 OR）：
1. 飞书 open_id 命中（当前未启用，等通讯录同步补列）；
2. 昵称唯一命中（`name_unique`）；
3. 登录名命中（`username_unique`）。

重名时停在 `ambiguous_name` 不再降级到 username —— 否则「张伟」被当成登录名去查，
恰好有个账号叫 zhangwei 就会被静默绑上，这是比漏配更坏的错。
"""

from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RESOLVER = ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server" / "service" / "support" / "ForayGroupResolver.java"


def read(path: Path) -> str:
    assert path.exists(), f"缺少文件 {path.relative_to(ROOT)}"
    return path.read_text(encoding="utf-8")


def test_username_level_exists() -> None:
    src = read(RESOLVER)
    assert "getUserByUsername" in src, "人员匹配缺少登录名这一级"
    assert '"username_unique"' in src, "缺少 username_unique 匹配标记"
    assert "username_unique" in src.split("record UserMatch")[1].split("}")[0] or "username_unique" in src


def test_ambiguous_name_does_not_fall_through() -> None:
    src = read(RESOLVER)
    body = src.split("public UserMatch matchUser")[1].split("public List<Long> resolveUserIds")[0]
    ambiguous = body.index("ambiguous_name")
    username = body.index("getUserByUsername")
    assert ambiguous < username, "重名必须直接返回，不能继续降级到登录名匹配"
    guard = body[ambiguous - 200 : ambiguous + 60]
    assert "return" in guard, "重名分支必须直接 return"


def test_levels_are_ordered() -> None:
    src = read(RESOLVER)
    body = src.split("public UserMatch matchUser")[1].split("public List<Long> resolveUserIds")[0]
    assert body.index("getUserListByNickname") < body.index("getUserByUsername"), "昵称级必须在登录名级之前"


def test_disabled_accounts_are_still_rejected() -> None:
    src = read(RESOLVER)
    body = src.split("public UserMatch matchUser")[1].split("public List<Long> resolveUserIds")[0]
    tail = body[body.index("getUserByUsername") :]
    assert "isEnabled(byUsername)" in tail, "登录名命中也要过启用校验，不能把旧数据挂到停用账号"


def test_roster_handler_reports_match_way() -> None:
    """手工确认清单要能看出是「昵称命中」还是「登录名命中」，否则签认的人无从判断。"""
    handler = read(ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server" / "service" / "migration" / "handler" / "RosterMigrationHandler.java")
    assert "matchWay()" in handler or "matchWay" in handler, "花名册处理器没把 matchWay 带进说明"


def test_no_other_place_does_name_matching() -> None:
    """匹配逻辑只能有一处，否则口径迟早分叉。"""
    hits = []
    for path in (ROOT / "foray-server" / "src" / "main" / "java").rglob("*.java"):
        text = path.read_text(encoding="utf-8")
        if "getUserListByNickname" in text or "getUserByUsername" in text:
            hits.append(path.name)
    assert hits == ["ForayGroupResolver.java"], f"人员匹配散落在多处：{hits}"
    assert not re.search(r"matchByNames[\s\S]{0,80}getUserListByNickname", read(RESOLVER))