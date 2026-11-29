"""组口径与菜单可见性：lock 住「组做数据权限、角色做菜单」这条拍板结论。

纯 Python 侧断言口径本身（不连库）：
- 五个组、五个角色的名字与编码必须与旧门户一致（迁移时人员靠名字对齐）；
- 菜单清单必须与 web/src/portal/nav.ts 逐条一致（否则前后端各说一套）；
- 角色档位必须形成递增偏序，且访客看不到管理菜单。

运行期行为（真库 seed、按组返回不同菜单）在 docs/stage1-auth-and-theme.md §7 有 curl 回执。
"""

from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CORE_GROUP = ROOT / "foray-module-core/src/main/java/cn/foray/oa/module/core/group"
SERVER_GROUP = ROOT / "foray-server/src/main/java/cn/foray/oa/server/service/group"
NAV_TS = ROOT / "web/src/portal/nav.ts"


def _text(path: Path) -> str:
    assert path.is_file(), f"缺少文件 {path.relative_to(ROOT)}"
    return path.read_text(encoding="utf-8")


def _nav_items() -> list[tuple[str, str, str]]:
    """从 nav.ts 抽出 (href, no, name)，它是前端的唯一菜单来源。"""
    text = _text(NAV_TS)
    return re.findall(r'href:\s*"([^"]+)",\s*no:\s*"(\d+)",\s*name:\s*"([^"]+)"', text)


def test_five_groups_match_legacy_portal() -> None:
    """旧门户的 5 个组：机械 / 硬件 / 电控 / 算法 / 运营。迁移靠名字对齐，不能改名。"""
    enum_text = _text(CORE_GROUP / "ForayGroupEnum.java")
    for name in ("机械", "硬件", "电控", "算法", "运营"):
        assert f'"{name}"' in enum_text, f"ForayGroupEnum 缺组 {name}"
    for code in ("MECHANICAL", "HARDWARE", "CONTROL", "ALGORITHM", "OPERATION"):
        assert code in enum_text, f"ForayGroupEnum 缺编码 {code}"
    assert 'POST_CODE_PREFIX = "foray-group-"' in enum_text


def test_role_levels_are_ordered() -> None:
    """角色档位：访客 < 队员 < 维护员 < 组长 < 站长，且每个角色都有系统角色编码。"""
    enum_text = _text(CORE_GROUP / "ForayRoleEnum.java")
    for code in ("foray_admin", "foray_leader", "foray_maintainer", "foray_member", "foray_guest"):
        assert code in enum_text, f"ForayRoleEnum 缺 {code}"
    decls = re.findall(
        r'\b([A-Z_]+)\("([a-z_]+)",\s*"([^"]+)",\s*"(foray_[a-z_]+)",\s*(\d+)\)', enum_text
    )
    values = {d[3]: int(d[4]) for d in decls}
    assert len(values) == 5, f"角色档位解析异常：{values}"
    assert values["foray_guest"] < values["foray_member"] < values["foray_maintainer"] < values["foray_leader"] < values["foray_admin"], (
        f"角色档位必须严格递增：{values}"
    )


def test_menu_catalog_matches_nav_contract() -> None:
    """后端菜单清单必须与 nav.ts 的 (href, no, name) 逐条一致 —— 前后端各说一套是最难查的 bug。"""
    catalog = _text(CORE_GROUP / "ForayMenuCatalog.java")
    backend = re.findall(r'new Menu\("([^"]+)",\s*"(\d+)",\s*"([^"]+)"', catalog)
    frontend = _nav_items()
    assert frontend, "nav.ts 解析失败"
    assert backend, "ForayMenuCatalog 解析失败"
    assert sorted(backend) == sorted(frontend), (
        f"菜单清单不一致：后端独有 {set(backend) - set(frontend)}，前端独有 {set(frontend) - set(backend)}"
    )
    # 编号必须连续且唯一（全站主键式标识）
    numbers = sorted(int(no) for _, no, _ in frontend)
    assert numbers == list(range(1, len(numbers) + 1)), f"导航编号必须连续：{numbers}"


def test_guest_never_sees_management_menus() -> None:
    """访客只有工作台与日程：把「没绑组的人也能看到考勤/事项」这类事故挡在代码外。"""
    catalog = _text(CORE_GROUP / "ForayMenuCatalog.java")
    guest_block = re.search(r"GUEST_MENUS\s*=\s*Set\.of\(([^)]*)\)", catalog)
    assert guest_block, "缺少 GUEST_MENUS 定义"
    guest = guest_block.group(1)
    assert '"/"' in guest and '"/schedule"' in guest
    for forbidden in ("/attendance", "/tasks", "/procurement", "/quality", "/overview"):
        assert forbidden not in guest, f"访客菜单不得包含 {forbidden}"


def test_group_and_role_are_orthogonal() -> None:
    """组决定「看哪块数据」，角色决定「看哪些菜单」：两个维度不得互相推导。"""
    service = _text(SERVER_GROUP / "ForayGroupMappingServiceImpl.java")
    assert "getUserGroups" in service
    assert "resolveRole" in service or "getGroupMenus" in service
    # 组解析必须能在「用户未绑组」时返回空集而不是抛错
    assert "EnumSet.noneOf" in service, "组解析缺空集兜底"


def test_group_resolution_bypasses_tenant_conditions() -> None:
    """踩坑回归：组解析必须直接读表，不能依赖 ORM 的租户条件。

    实测：yudao.tenant.enable=false 时 deptService.getDept() 对存在行返回 null，
    导致「人在机械组却解析出空集」。结论用 JdbcTemplate 读 system_dept / system_post。
    """
    service = _text(SERVER_GROUP / "ForayGroupMappingServiceImpl.java")
    assert "jdbcTemplate" in service, "组解析必须用 JdbcTemplate 直读，绕开租户/缓存条件"
    assert "SELECT name FROM system_dept" in service
    assert "SELECT code FROM system_post" in service


def test_idempotent_seed_reports_created_only() -> None:
    """seed 必须幂等：第二次调用 createdDepts/createdPosts 为空，否则会重复建组。"""
    service = _text(SERVER_GROUP / "ForayGroupMappingServiceImpl.java")
    assert "createdDepts" in service and "createdPosts" in service and "createdRoles" in service
    # 岗位查重不能用 postService.getPostList(null)（它对空 ids 直接返回空列表）
    assert "postService.getPostList" not in service or "postMapper.selectList" in service


def test_seed_compares_roles_against_one_snapshot() -> None:
    """角色幂等判定必须基于一次性快照。

    实测（2026-11-29）：yudao 的角色列表走 Cache，刚建好的角色在同一进程里未必立刻可见，
    逐次调 findRoleByCode 会让第二次 seed 仍把 5 个角色全部当成新建。
    """
    service = _text(SERVER_GROUP / "ForayGroupMappingServiceImpl.java")
    assert "existingRoleCodes" in service, "角色查重必须使用一次性快照集合"
    assert "existingRoleCodes.add(" in service, "新建角色后要写回快照，否则同轮重复"
    assert "findRoleByCode(" not in service, "不能再用逐次查询的 findRoleByCode（缓存时序不可靠）"


def test_group_menu_response_shape() -> None:
    """接口返回形状固定：userId / role / viewableGroups / menus / items。"""
    dto = _text(CORE_GROUP / "dto/ForayGroupMenuRespDTO.java")
    for field in ("userId", "role", "viewableGroups", "menus", "items"):
        assert field in dto, f"ForayGroupMenuRespDTO 缺字段 {field}"
    controller_path = ROOT / "foray-server/src/main/java/cn/foray/oa/server/controller/admin/group/ForayGroupController.java"
    controller = _text(controller_path)
    assert "/me/groups" in controller, "缺 /foray/me/groups 端点"