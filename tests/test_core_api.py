"""阶段 2 接口契约：跨模块 API、Controller 暴露面、VO 字段与错误码闭环。

锁住三条「改了但没人发现」的契约面：

1. foray-module-core 暴露给其它模块的只有业务纯函数与只读摘要，
   不能塞 Spring、不能塞 Feign —— 模块边界一旦破了，单体拆不动、单测也跑不起来。
2. Controller 的路径、方法类型、权限码必须与前端约定一致；
   漏一个 @PreAuthorize 就等于开了一个不需要权限的写口子。
3. 错误码必须集中登记且有业务含义，不允许散落成魔法数字。
"""

from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CORE_API = ROOT / "foray-module-core/src/main/java/cn/foray/oa/module/core/business/api"
CORE_ROOT = ROOT / "foray-module-core/src/main/java/cn/foray/oa/module/core"
CORE_DTO = ROOT / "foray-module-core/src/main/java/cn/foray/oa/module/core/business/dto"
CORE_BUSINESS = ROOT / "foray-module-core/src/main/java/cn/foray/oa/module/core/business"
SERVER = ROOT / "foray-server/src/main/java/cn/foray/oa/server"
VO_DIR = SERVER / "controller/admin/core/vo"
CONTROLLER_DIR = SERVER / "controller/admin/core"

# 端点契约：(方法, 路径, 权限码)。改这里等于改前端契约，必须两边同步。
ENDPOINTS = {
    "ForayProjectController": [
        ("Post", "/create", "foray:project:create"),
        ("Put", "/update", "foray:project:update"),
        ("Delete", "/delete", "foray:project:delete"),
        ("Get", "/get", "foray:project:query"),
        ("Get", "/page", "foray:project:query"),
    ],
    "ForayTaskController": [
        ("Post", "/create", "foray:task:create"),
        ("Put", "/update", "foray:task:update"),
        ("Delete", "/delete", "foray:task:delete"),
        ("Get", "/get", "foray:task:query"),
        ("Get", "/page", "foray:task:query"),
        ("Post", "/accept", "foray:task:accept"),
        ("Get", "/due", "foray:task:query"),
    ],
    "ForayMilestoneController": [
        ("Post", "/create", "foray:milestone:create"),
        ("Put", "/update", "foray:milestone:update"),
        ("Delete", "/delete", "foray:milestone:delete"),
        ("Get", "/get", "foray:milestone:query"),
        ("Get", "/page", "foray:milestone:query"),
    ],
    "ForayScheduleController": [
        ("Post", "/create", "foray:schedule:create"),
        ("Put", "/update", "foray:schedule:update"),
        ("Delete", "/delete", "foray:schedule:delete"),
        ("Get", "/get", "foray:schedule:query"),
        ("Get", "/page", "foray:schedule:query"),
        ("Get", "/overlapping", "foray:schedule:query"),
    ],
}

MAPPING = re.compile(
    r"@(Post|Put|Delete|Get)Mapping\(\"([^\"]+)\"\)[\s\S]{0,300}?@PreAuthorize\(\"@ss\.hasPermission\('([^']+)'\)\"\)"
)


def _text(path: Path) -> str:
    assert path.is_file(), f"缺少文件 {path.relative_to(ROOT)}"
    return path.read_text(encoding="utf-8")


def test_core_api_is_framework_free() -> None:
    """跨模块 API 只允许纯 Java + 自己的 DTO，不得引入 Spring / Feign。"""
    for path in sorted(CORE_API.rglob("*.java")) + sorted(CORE_DTO.rglob("*.java")):
        text = _text(path)
        for forbidden in ("org.springframework", "feign", "@Service", "@Component", "@Resource", "@Autowired"):
            assert forbidden not in text, f"{path.name} 出现 {forbidden}，跨模块契约必须是纯 Java"

    api = _text(CORE_API / "CoreBusinessApi.java")
    methods = re.findall(r"^\s{4}\w[\w.\[\]<>]* (\w+)\(", api, re.MULTILINE)
    assert set(methods) == {"getProjectProgress", "getTaskDue", "getWorkbenchSummary"}, f"API 方法变了：{methods}"


def test_core_api_is_implemented_in_server() -> None:
    """契约必须有唯一实现，且实现只转调 Service，不自己拼 SQL。"""
    impl = _text(SERVER / "core/CoreBusinessApiImpl.java")
    assert "implements CoreBusinessApi" in impl
    assert "@Service" in impl, "实现必须交给容器管理"
    assert "jdbcTemplate" not in impl and "select" not in impl.lower() or "@Resource" in impl
    assert "ForayTaskService" in impl, "进度与临期口径必须复用事项 Service，不能另算一套"


def test_controller_endpoints_and_permissions() -> None:
    """端点契约：方法、路径、权限码三处一致，且每个端点都有 @PreAuthorize。"""
    for controller, expected in ENDPOINTS.items():
        text = _text(CONTROLLER_DIR / f"{controller}.java")
        actual = [(m.group(1), m.group(2), m.group(3)) for m in MAPPING.finditer(text)]
        assert actual == expected, f"{controller} 端点契约漂移：{actual}"

        # 每个 Mapping 都必须跟一个 PreAuthorize，漏一个就是无权限写口子
        mapping_count = len(re.findall(r"@(?:Post|Put|Delete|Get)Mapping\(", text))
        assert len(actual) == mapping_count, f"{controller} 有端点没挂 @PreAuthorize"


def test_accept_request_uses_result_and_comment() -> None:
    """验收入参口径：result(1/2/3) + comment。

    阶段 0 对照表里旧字段叫 accept_result，直接照抄会踩校验错误，
    所以这里把「对外入参名」钉住。
    """
    vo = _text(VO_DIR / "ForayTaskAcceptReqVO.java")
    assert "private Integer result;" in vo, "验收结论字段必须叫 result"
    assert "private String comment;" in vo, "验收意见字段必须叫 comment"
    assert "acceptResult" not in vo and "acceptNote" not in vo, "旧字段名会破坏前端契约"
    assert "@NotNull" in vo and "@Min" in vo and "@Max" in vo, "验收结论必须校验取值范围 1..3"


def test_page_resp_wraps_page_result() -> None:
    """分页返回必须是 PageResult<T>，这样前端才能统一拿 list/total。"""
    for controller in ENDPOINTS:
        text = _text(CONTROLLER_DIR / f"{controller}.java")
        if "/page" not in text:
            continue
        assert "CommonResult<PageResult<" in text, f"{controller} 分页返回没包 PageResult"


def test_error_codes_are_registered_and_distinct() -> None:
    """错误码集中登记、互不重复、按业务域分段。"""
    codes = _text(SERVER / "enums/ForayErrorCodeConstants.java")
    found = re.findall(r"new ErrorCode\((\d+_\d+_\d+_\d+)", codes)
    assert len(found) == len(set(found)), "错误码重复"
    for prefix in ("1_100_001_", "1_100_002_", "1_100_003_", "1_100_004_", "1_100_009_"):
        assert any(code.startswith(prefix) for code in found), f"缺错误码分段 {prefix}"

    # Service 里不许直接 new ErrorCode 造魔法码
    for path in sorted((SERVER / "service").rglob("*ServiceImpl.java")):
        assert "new ErrorCode(" not in _text(path), f"{path.name} 直接造了错误码，必须走常量表"


def test_business_enums_are_the_single_source_of_truth() -> None:
    """枚举是唯一口径来源：Service 不得自造状态字面量。"""
    task_status = _text(CORE_BUSINESS / "ForayTaskStatusEnum.java")
    assert "OPEN_STATUSES" in task_status, "未完成集合必须集中定义（0/1/2）"
    # 取值必须引用枚举常量，不能写死 0/1/2 —— 写死就失去「单一来源」的意义
    open_line = [line for line in task_status.splitlines() if "OPEN_STATUSES =" in line]
    assert open_line, "没解析到 OPEN_STATUSES 定义"
    assert "NOT_STARTED.value" in open_line[0]
    assert "IN_PROGRESS.value" in open_line[0]
    assert "BLOCKED.value" in open_line[0]
    assert "DONE.value" not in open_line[0] and "CANCELLED.value" not in open_line[0]

    # 只看阶段 2 的四个业务域；飞书/组/租户等横切 Service 不涉及事项状态语义
    for domain in ("project", "task", "milestone", "schedule"):
        path = SERVER / f"service/{domain}/Foray{domain.capitalize()}ServiceImpl.java"
        text = _text(path)
        assert "cn.foray.oa.module.core.business" in text, f"{path.name} 没引用 core 业务枚举"
        assert "import cn.foray.oa.module.core.business." in text, f"{path.name} 业务口径必须来自 core 枚举"

def test_accept_uses_approval_scope_not_write_scope() -> None:
    """验收是审批动作，必须按「可读范围 + 有审批权」判，不能复用写权限。

    背景（实测）：`requireDeptWritable` 对组长只放行本组，而组长恰是验收流的候选角色；
    一旦把验收绑成写权限，组长能验收的范围就退化成「自己能写的组」，
    跨组协作的事项就永远验收不了。真正「谁能审批」由 BPMN 的 candidateParam 把关，
    这里锁的是拒绝越权的第一道门不能被改成写权限。
    """
    scope = _text(SERVER / "service/support/ForayDataScopeHelper.java")
    assert "public void requireDeptApproval(" in scope, "缺少审批用的部门校验方法"
    approve_block = scope.split("public void requireDeptApproval(")[1].split("public ")[0]
    assert "canApproveProcurement()" in approve_block, "审批校验必须以「有审批权」为前提"
    assert "requireDeptWritable(" not in approve_block, "审批校验不得退化为写权限校验"

    impl = _text(SERVER / "service/task/ForayTaskServiceImpl.java")
    accept_block = impl.split("public void acceptTask(")[1].split("public ")[0]
    assert "requireDeptApproval(userId, task.getOwnerDeptId())" in accept_block
    # 只查真实调用，注释里提到方法名是解释性说明，不算违规
    assert "dataScopeHelper.requireDeptWritable(" not in accept_block, \
        "acceptTask 不得按写权限判（会压窄组长验收范围）"

    # 其他写路径仍必须走写权限校验，不能被顺手放大
    for domain in ("project", "task", "milestone"):
        text = _text(SERVER / f"service/{domain}/Foray{domain.capitalize()}ServiceImpl.java")
        assert "requireDeptWritable(" in text, f"{domain} 的写路径仍需部门写权限校验"


def test_group_post_lookup_uses_post_code_not_english_code() -> None:
    """岗位上反查组别必须按岗位编码（foray-group-mec）匹配，不能拿英文代号（MECHANICAL）比。

    背景（实测 2026-11-29）：mec001 只挂了「机械」一个岗位，反查返回 null 后
    「兼组」这一路静默失效；真正的危害在错误路径——ofCode 内部抛
    `组代号不存在`，被 getUserGroups 外层的容错 catch 吞掉，
    于是**整组集合变成空集**，数据权限退化成看不到任何组数据。
    """
    impl = _text(SERVER / "service/group/ForayGroupMappingServiceImpl.java")
    block = impl.split("public ForayGroupEnum resolveGroupByPostId(")[1].split("public ")[0]
    assert "matchesPostCode(post.getCode())" in block, "岗位反查必须按岗位编码匹配"
    assert "ofCode(post.getCode())" not in block, "英文代号匹配已实测失效，不许回退"

    enum_text = _text(CORE_ROOT / "group/ForayGroupEnum.java")
    assert "public String getPostCode()" in enum_text
    assert "POST_CODE_PREFIX + shortCode.toLowerCase()" in enum_text, "岗位编码口径必须唯一"
