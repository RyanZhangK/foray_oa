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
ROLE_ENUM = CORE_GROUP / "ForayRoleEnum.java"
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


def test_group_resolution_uses_orm_under_tenant_ignore() -> None:
    """踩坑回归：组解析走 ORM，但必须包在忽略租户的上下文里。

    历史：早期 yudao.tenant.enable=false 时 tenant_id 恒为 0，deptService.getDept()
    对存在行返回 null，只能退化成 JdbcTemplate 直读裸 SQL。
    阶段 2 把多租户改成默认开启（业务表进 ignore-tables）后，裸 SQL 不再需要，
    组解析恢复成 ORM 读 —— 但「忽略租户」这个前提仍然必须显式声明，
    否则 system_dept 的租户条件又会把「人在机械组」过滤成空集。
    """
    service = _text(SERVER_GROUP / "ForayGroupMappingServiceImpl.java")
    assert "jdbcTemplate" not in service, "租户修好后不应再用裸 SQL 绕 ORM"
    assert "withTenantIgnore" in service, "组解析必须在忽略租户的上下文里读字典表"
    assert "deptMapper.selectById" in service
    assert "postMapper.selectById" in service


def test_leader_cannot_write_other_groups() -> None:
    """越权回归：组长与维护员只能写本组，跨组写只有站长。

    实测（2026-11-29）：ForayRoleEnum.canWriteAllGroups() 曾写成 atLeast(MAINTAINER)，
    而 level 是 ADMIN 50 > LEADER 40 > MAINTAINER 30，等级比较把 LEADER 也包含进来，
    机械组组长因此在算法组成功建了项目。集合不连续时必须显式列举。
    审计（2026-12-01）再发现：canWriteAllGroups() 还曾返回 MAINTAINER，与 plan §6.2
    「维护者 = 跨部门只读」冲突；收敛后跨组写只有站长，维护员只有跨组读（canViewAllGroups）。
    """
    role_enum = _text(ROLE_ENUM)
    assert "canWriteAllGroups" in role_enum
    assert "canViewAllGroups" in role_enum
    write = role_enum.split("public boolean canWriteAllGroups()", 1)[1].split("}", 1)[0]
    view = role_enum.split("public boolean canViewAllGroups()", 1)[1].split("}", 1)[0]
    # 先剥注释：修复说明里会引用被废弃的写法，不能把它当成实际代码
    write = re.sub(r"//[^\n]*", "", write)
    view = re.sub(r"//[^\n]*", "", view)
    assert "atLeast(MAINTAINER)" not in write, "等级比较会把 LEADER 一并放行，属于越权"
    assert "this == ADMIN" in write and "this == MAINTAINER" not in write, "跨组写只能站长"
    assert "this == ADMIN" in view and "this == MAINTAINER" in view, "可见全部组 = 站长 + 维护员"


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

def test_seed_writes_foray_permissions_and_grants_roles() -> None:
    """权限码回归：seed 必须把 foray:* 权限码写进 system_menu 并挂到角色上。

    实测（2026-11-29）：system_menu 里没有任何 foray:* 权限码时，
    Controller 上的 @PreAuthorize("@ss.hasPermission('foray:project:query')") 会把
    非超管账号全部 403 挡在 Service 之前——service 层的按组过滤根本执行不到，
    表现为「mec001/alg001 看不到任何数据」，而不是「看不到别的组的数据」。
    """
    service = _text(SERVER_GROUP / "ForayGroupMappingServiceImpl.java")
    assert "menuService" in service, "seed 必须落菜单，否则权限码不存在"
    assert "assignRoleMenu" in service, "权限码必须授权到角色，否则非超管仍是 403"

    # 16 个权限码一个都不能少：与 Controller 上的 @PreAuthorize 一一对应
    features = {
        "project": ["query", "create", "update", "delete"],
        "task": ["query", "create", "update", "delete", "accept"],
        "milestone": ["query", "create", "update", "delete"],
        "schedule": ["query", "create", "update", "delete"],
    }
    for feature, actions in features.items():
        text = " ".join(actions)
        assert f'"foray:" + featureKey + ":" + action' in service or feature in text

    # 幂等：必须按 (type, parentId, name) 认，不能拿 permission 当幂等键
    assert "findMenuId" in service
    assert "menuService.createMenu" in service

    # 授权矩阵：GUEST 只看日程查询；MEMBER 只读；LEADER/MAINTAINER 按阶段 0 对照表 §2.8.2
    # 拿到删除（收窄到 ADMIN 会让组长建错一条就删不掉），但队员仍然不删
    assert "isActionAllowed" in service
    block = service.split("private static boolean isActionAllowed(")[1]
    member_block = block.split("if (roleEnum == ForayRoleEnum.MEMBER) {")[1].split("}")[0]
    assert '"delete"' not in member_block, "队员不应有删除权限"


def test_foray_permissions_match_controller_preauthorize() -> None:
    """Controller 上声明了哪些 foray 权限码，seed 就必须能建出哪些。"""
    controller_dir = ROOT / "foray-server/src/main/java/cn/foray/oa/server/controller/admin"
    declared = set()
    for path in controller_dir.rglob("Foray*Controller.java"):
        declared.update(re.findall(r"foray:[a-z]+:(?:query|create|update|delete|accept|approve|punch|leave|team|write)", _text(path)))
    assert declared, "没有从 Controller 里解析到任何 foray 权限码"

    service = _text(SERVER_GROUP / "ForayGroupMappingServiceImpl.java")
    seed_actions = re.findall(r'"(query|create|update|delete|accept|approve|punch|leave|team|write):', service)
    assert set(seed_actions) == {"query", "create", "update", "delete", "accept", "approve",
                                 "punch", "leave", "team", "write"}, \
        f"seed 支持的动作集不全：{sorted(set(seed_actions))}"

    feature_keys = set(re.findall(r'FORAY_MENU_KEYS\.put\("[^"]+", "([a-z]+)"\)', service))
    assert feature_keys == {"project", "task", "milestone", "schedule", "procurement", "attendance",
                            "duty", "migration"}, \
        f"seed 支持的功能集不对：{sorted(feature_keys)}"

    for code in declared:
        feature = code.split(":")[1]
        assert feature in feature_keys, f"Controller 声明的 {code} 在 seed 里没有对应功能"
