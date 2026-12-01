"""阶段 2 数据权限契约：权限码落库、按组过滤、写权限分层。

这里锁的是三条「一旦回退就会静默失效」的口径，历史都真实踩过：

1. 权限码必须落进 system_menu 并挂到角色上。库里没有 foray:* 权限码时，
   Controller 的 @PreAuthorize 会把所有非超管一律 403 挡在 Service 之前，
   表现不是「看不到别组数据」，而是「什么都看不到」——最难归因的一类 bug。
2. 租户上下文必须由 foray 自己的过滤器兜住。yudao 的 INSERT 靠
   TenantLineInnerInterceptor 补 tenant_id；一旦租户被关掉或被提前 clear，
   system_dept 写进来 tenant_id 恒为 0，账号就再也解析不出组。
3. 写权限要分层：访客不能写、组长只能写本组、维护员与站长可以跨组。
"""

from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SERVER = ROOT / "foray-server/src/main/java/cn/foray/oa/server"
CORE_GROUP = ROOT / "foray-module-core/src/main/java/cn/foray/oa/module/core/group"
CONTROLLER_DIR = SERVER / "controller/admin/core"
SERVICE_DIR = SERVER / "service"
APP_YAML = ROOT / "foray-server/src/main/resources/application.yaml"

# 五个业务域与它们的动作全集（accept 只属于事项，approve 只属于物资采购）
FEATURES = {
    "project": ["query", "create", "update", "delete"],
    "task": ["query", "create", "update", "delete", "accept"],
    "milestone": ["query", "create", "update", "delete"],
    # publish 单列：组织类日程会推给整组人，与"给自己记一条"不是同一件事
    "schedule": ["query", "create", "update", "delete", "publish"],
    # invoice 单列：发票是报销凭据，能录采购申请不等于能替别人补票据
    "procurement": ["query", "create", "update", "delete", "approve", "invoice"],
    # rank 单列：排行榜横向比较同组工时，可见范围与口径单独把关
    "attendance": ["punch", "query", "leave", "team", "rank"],
    "duty": ["query", "write"],
    # 阶段 4 的迁移运维台：数据质量清单 + 迁移报告 + 切流台账 + 逐条签认，只授给站长与维护员。
    # resolve 单独成码的理由：签认会把条目从收口清单里划掉，能看的人不一定有权替全队签字。
    # write 单独成码的理由：切流会真改「谁还能用旧门户」，是写操作，不能拿 query（读）码去放行。
    "migration": ["query", "write", "resolve"],
    # 2026-12 改版新增的三组：管理中心五个分区各自成码（能看审计不等于能批量改角色）；
    # 成员目录会把「本组有谁」一次性列出来，单独成码；偏好设置只动本人那一行。
    "admin": ["org", "role", "approval", "notice", "audit"],
    "member": ["query"],
    "preference": ["query", "update"],
}

# foray_* 业务表一律不带 tenant_id，必须整体进 ignore-tables
FORAY_TABLES = [
    "foray_project",
    "foray_project_collab",
    "foray_project_owner",
    "foray_task",
    "foray_task_collab",
    "foray_task_owner",
    "foray_task_extra_project",
    "foray_task_accept_log",
    "foray_milestone",
    "foray_schedule",
    "foray_schedule_group",
    "foray_schedule_participant",
]


def _text(path: Path) -> str:
    assert path.is_file(), f"缺少文件 {path.relative_to(ROOT)}"
    return path.read_text(encoding="utf-8")


def _controller_permissions() -> set[str]:
    """从四个 Controller 里抽出实际被 @PreAuthorize 使用的权限码。"""
    found: set[str] = set()
    for path in sorted(CONTROLLER_DIR.glob("Foray*Controller.java")):
        found.update(re.findall(r"@ss\.hasPermission\('([^']+)'\)", _text(path)))
    return found


def _seed_grants_body() -> str:
    service = _text(SERVICE_DIR / "group/ForayGroupMappingServiceImpl.java")
    assert "seedMenusAndGrants" in service, "seed 必须负责把权限码落库"
    body = service.split("private List<String> seedMenusAndGrants()", 1)[1]
    return body.split("\n    private ", 1)[0]


def _seed_service_text() -> str:
    """权限码表（FORAY_MENU_ACTIONS / FORAY_MENU_KEYS）是静态常量，不在方法体内。"""
    return _text(SERVICE_DIR / "group/ForayGroupMappingServiceImpl.java")


def test_every_controller_permission_is_seeded_and_granted() -> None:
    """权限码闭环：Controller 用到的每一个码都必须由 seed 落库并授权给角色。"""
    controller_perms = _controller_permissions()
    assert controller_perms, "没解析到任何权限码，说明 Controller 结构变了"

    body = _seed_grants_body()
    # seed 里的权限码是拼接式 "foray:" + featureKey + ":" + action
    assert '"foray:" + featureKey + ":" + action' in body, "权限码必须按 feature/action 拼装，避免手写字面量漂移"
    assert "menuService.createMenu" in body, "权限码必须真正落进 system_menu"
    assert "permissionService.assignRoleMenu" in body, "权限码必须挂到角色，否则非超管恒 403"

    # feature/action 全集必须覆盖 Controller 的全部权限码
    expected = {f"foray:{feature}:{action}" for feature, actions in FEATURES.items() for action in actions}
    assert controller_perms <= expected, f"Controller 出现未登记的权限码：{sorted(controller_perms - expected)}"

    # feature 注册表：中文功能名 → featureKey（静态表，不在方法体内）
    service_text = _seed_service_text()
    registered = dict(re.findall(r'FORAY_MENU_KEYS\.put\("([^"]+)",\s*"([^"]+)"\)', service_text))
    assert registered, "没有解析到 FORAY_MENU_KEYS，seed 结构变了"
    assert set(registered.values()) == set(FEATURES), f"feature 集合不一致：{sorted(registered.values())}"

    # 动作全集：FORAY_MENU_ACTIONS 的每个 "action:标签" 都要被 Controller 真实使用
    for feature_name, actions_raw in re.findall(
        r'FORAY_MENU_ACTIONS\.put\("([^"]+)",\s*new String\[\]\{([^}]*)\}\)', service_text
    ):
        feature_key = registered[feature_name]
        actions = [pair.split(":")[0].strip().strip('"') for pair in actions_raw.split(",")]
        assert actions == FEATURES[feature_key], f"{feature_name} 动作集不一致：{actions}"


def test_menu_seed_is_idempotent_by_type_and_parent() -> None:
    """幂等键只能是 (type, parentId, name)。

    permission 在 system_menu 里并不唯一（官方数据里 bpm:process-instance:query 出现 3 次），
    拿 permission 当幂等键第二次 seed 会重复建菜单。
    """
    body = _seed_grants_body()
    assert "findMenuId" in body
    assert "getMenuList" in body, "必须先取菜单快照再比，逐条查询会漏掉本轮刚建的"
    # 快照里新建的菜单要回填，否则同一批次内两处撞名仍会重复插入（角色幂等踩过同一个坑）
    assert "rememberMenu" in body, "新建菜单必须回填进快照，否则同批次内重复插入"


def test_group_scope_is_applied_in_service_layer() -> None:
    """按组过滤必须落在 Service 层，而不是只靠菜单可见性。"""
    helper = _text(SERVICE_DIR / "support/ForayDataScopeHelper.java")
    assert "class ForayDataScopeHelper" in helper
    assert "getDeptFilter" in helper, "必须暴露部门过滤集合，查询层才有统一入口"
    assert "requireWritable" in helper and "requireDeptWritable" in helper

    project_service = _text(SERVICE_DIR / "project/ForayProjectServiceImpl.java")
    assert "dataScopeHelper" in project_service, "项目查询必须带数据范围"
    assert "getDeptFilter" in project_service

    # 空组必须落成哨兵而不是 null：null 在查询层会被当成「全量可见」
    assert "List.of(-1L)" in helper or "-1L" in helper, "未绑组必须显式落成不可命中的哨兵值"


def test_write_permission_is_layered_by_role() -> None:
    """写权限分层：访客只读、组长限本组、维护员跨组只读、仅站长跨组写。"""
    role_enum = _text(CORE_GROUP / "ForayRoleEnum.java")
    write = role_enum.split("public boolean canWriteAllGroups()", 1)[1].split("}", 1)[0]
    write = re.sub(r"//[^\n]*", "", write)  # 注释里会引用被废弃的写法
    assert "this == ADMIN" in write and "this == MAINTAINER" not in write, "跨组写只能站长（维护员跨组只读）"
    assert "atLeast(MAINTAINER)" not in write, "等级比较会把 LEADER 一并放行（历史越权）"

    view = role_enum.split("public boolean canViewAllGroups()", 1)[1].split("}", 1)[0]
    view = re.sub(r"//[^\n]*", "", view)
    assert "this == ADMIN" in view and "this == MAINTAINER" in view, "可见全部组 = 站长 + 维护员"

    helper = _text(SERVICE_DIR / "support/ForayDataScopeHelper.java")
    assert "WRITE_FORBIDDEN" in helper, "访客写入必须被明确拒绝"
    assert "NO_DATA_PERMISSION" in helper, "跨组读必须被明确拒绝而不是返回空列表"


def test_foray_tenant_filter_owns_tenant_context() -> None:
    """foray 前缀的租户上下文必须由 foray 自己的过滤器兜住。"""
    yaml_text = _text(APP_YAML)
    assert "enable: ${FORAY_TENANT_ENABLE:true}" in yaml_text, "多租户必须默认开启，否则 system_* 的 tenant_id 恒为 0"
    for table in FORAY_TABLES:
        assert table in yaml_text, f"ignore-tables 缺 {table}（业务表不带 tenant_id）"

    auto_config = _text(SERVER / "framework/tenant/ForayTenantAutoConfiguration.java")
    assert "/admin-api/foray/" in auto_config, "foray 前缀是租户兜底的边界"
    assert "YudaoTenantAutoConfiguration" in auto_config, "必须明确排在官方配置之前覆盖同名 bean"

    token_filter = _text(SERVICE_DIR / "group/ForayTokenAuthenticationFilter.java")
    assert "DEFAULT_TENANT_ID" in token_filter or "1L" in token_filter
    assert "clear()" in token_filter, "请求结束必须清租户上下文，否则线程池复用时串租户"

    # 旧的临时过滤器不得回流
    assert not (SERVICE_DIR / "group/ForayTenantContextFilter.java").exists(), "临时过滤器已被 ForayTokenAuthenticationFilter 取代"


def test_tenant_correction_happens_before_dispatch() -> None:
    """租户校正必须在 doFilter 之前生效，否则业务 SQL 跑完才改，等于没改。

    回归：曾把 LoginUser#getTenantId 的校正放在 finally（chain 返回后）里，
    对本次请求无效且紧接着被 clear() 抹掉，单租户下被默认租户掩盖。
    """
    src = _text(SERVICE_DIR / "group/ForayTokenAuthenticationFilter.java")
    set_pos = src.index("TenantContextHolder.setTenantId(loginUser.getTenantId())")
    # 起始 doFilter 是「非 foray 前缀直接放行」的早退，真正调业务链的是 setIgnore(false) 之后那一次
    dispatch_pos = src.index("chain.doFilter(request, response)", src.index("TenantContextHolder.setIgnore(false)"))
    assert set_pos < dispatch_pos, "租户校正必须发生在 chain.doFilter 之前"


def test_controllers_are_mounted_under_foray_prefix() -> None:
    """五个业务域都挂在 /foray/** 下，由 yudao 的 admin 前缀规则补 /admin-api。

    采购 Controller 放在 controller/admin/procurement 子包里，
    因此按 admin 根目录递归找，而不是假设全在 core 子包。
    """
    admin_dir = ROOT / "foray-server/src/main/java/cn/foray/oa/server/controller/admin"
    # admin / member / preference 是 2026-12 改版新增的权限面，不按"一个功能一个控制器"铺开：
    # 管理中心与偏好设置由各自的聚合控制器承载，成员目录由 member 包提供。
    composed = {"admin", "member", "preference"}
    for feature in (f for f in FEATURES if f not in composed):
        matches = list(admin_dir.rglob(f"Foray{feature.capitalize()}Controller.java"))
        assert len(matches) == 1, f"Foray{feature.capitalize()}Controller.java 应恰好存在一个，实际 {len(matches)}"
        path = matches[0]
        text = _text(path)
        assert f'@RequestMapping("/foray/{feature}")' in text, f"{path.name} 的路径前缀不对"
        assert "SecurityFrameworkUtils.getLoginUserId()" in text, f"{path.name} 必须把操作人传进 Service"


def test_error_codes_are_namespaced() -> None:
    """错误码必须集中在 ForayErrorCodeConstants，且业务域分段互不重叠。"""
    codes = _text(SERVER / "enums/ForayErrorCodeConstants.java")
    found = re.findall(r"new ErrorCode\((\d+_\d+_\d+_\d+)", codes)
    assert len(found) >= 10, f"错误码数量异常：{len(found)}"
    assert len(set(found)) == len(found), "错误码不得重复"
    for prefix in ("1_100_001_", "1_100_002_", "1_100_003_", "1_100_004_", "1_100_009_"):
        assert any(code.startswith(prefix) for code in found), f"缺错误码分段 {prefix}"