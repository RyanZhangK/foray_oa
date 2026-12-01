"""阶段 2 物资采购接口契约：端点、权限码、编号取号、权限面与 BPM 衔接点。

这一层刻意用「读源码断言」而不是跑集成测试：采购的关键风险不是算法错，
而是**权限面漏一个口子**或**编号换了一种撞号方式**，这两类错误都能在源码结构上钉死。
"""

from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SERVER = ROOT / "foray-server/src/main/java/cn/foray/oa/server"
MODULE = ROOT / "foray-module-procurement/src/main/java/cn/foray/oa/module/procurement"
SCHEMA = ROOT / "sql" / "foray-procurement-schema.sql"

CONTROLLER = SERVER / "controller/admin/procurement/ForayProcurementController.java"
SERVICE_IMPL = SERVER / "service/procurement/ForayProcurementServiceImpl.java"
SERVICE_IFACE = SERVER / "service/procurement/ForayProcurementService.java"
ORG_RESOLVER = SERVER / "service/procurement/ForayProcurementOrgResolver.java"
SAVE_VO = SERVER / "controller/admin/procurement/vo/ForayProcurementSaveReqVO.java"
RESP_VO = SERVER / "controller/admin/procurement/vo/ForayProcurementRespVO.java"
CODE_SEQ_MAPPER = SERVER / "dal/mysql/procurement/ForayProcCodeSeqMapper.java"
CODE_GENERATOR = SERVER / "service/procurement/ForayProcurementCodeGenerator.java"
PROC_MAPPER = SERVER / "dal/mysql/procurement/ForayProcurementMapper.java"
PROC_DO = SERVER / "dal/dataobject/procurement/ForayProcurementDO.java"
GROUP_MAPPING = SERVER / "service/group/ForayGroupMappingServiceImpl.java"

# 端点契约：(HTTP 方法, 相对路径, 权限码)
ENDPOINTS = [
    ("Post", "/create", "foray:procurement:create"),
    ("Put", "/update", "foray:procurement:update"),
    ("Delete", "/delete", "foray:procurement:delete"),
    ("Get", "/get", "foray:procurement:query"),
    ("Get", "/page", "foray:procurement:query"),
    ("Post", "/approve", "foray:procurement:approve"),
    ("Get", "/approve-logs", "foray:procurement:query"),
    ("Get", "/invoice/list", "foray:procurement:invoice"),
    ("Post", "/invoice/create", "foray:procurement:invoice"),
    ("Delete", "/invoice/delete", "foray:procurement:invoice"),
]


def _read(path: Path) -> str:
    assert path.is_file(), f"缺少文件 {path.relative_to(ROOT)}"
    return path.read_text(encoding="utf-8")


def _method_blocks(text: str) -> dict[str, str]:
    """把 Controller 里每个公开方法切出来，注解区与签名一起返回。"""
    blocks: dict[str, str] = {}
    for match in re.finditer(r"public\s+CommonResult<.*?>\s+(\w+)\s*\(", text):
        start = text.rfind("\n\n", 0, match.start())
        blocks[match.group(1)] = text[start if start >= 0 else 0:match.end()]
    return blocks


def test_every_endpoint_is_exposed_with_its_permission() -> None:
    text = _read(CONTROLLER)
    assert '@RequestMapping("/foray/procurement")' in text
    for http, path, permission in ENDPOINTS:
        assert f'@{http}Mapping("{path}")' in text, f"缺少端点 {http.upper()} {path}"
        assert f"hasPermission('{permission}')" in text, f"{path} 缺少权限码 {permission}"


def test_every_endpoint_requires_preauthorize() -> None:
    text = _read(CONTROLLER)
    # 返回类型形如 CommonResult<PageResult<ForayProcurementRespVO>>，尖括号必须允许嵌套再匹配
    handlers = re.findall(r"public\s+CommonResult<.*?>\s+(\w+)\s*\(", text)
    assert len(handlers) == len(ENDPOINTS), f"端点数量应为 {len(ENDPOINTS)}，实际 {len(handlers)}"
    blocks = _method_blocks(text)
    for name in handlers:
        block = blocks.get(name)
        assert block is not None, f"无法解析方法 {name} 的注解"
        assert "@PreAuthorize" in block, f"{name} 没有 @PreAuthorize，等于开了一个裸写口"


def test_approve_has_its_own_permission_code_not_reusing_update() -> None:
    """批复若复用 update 码，维护员就能改走 leader_approval 这个唯一受限列。"""
    actions = _read(GROUP_MAPPING)
    assert 'FORAY_MENU_ACTIONS.put("物资采购"' in actions
    line = [ln for ln in actions.splitlines() if 'FORAY_MENU_ACTIONS.put("物资采购"' in ln][0]
    for action in ("query", "create", "update", "delete", "approve", "invoice"):
        assert f'"{action}:' in line, f"物资采购菜单缺少动作 {action}"
    # approve 只授予能审批的角色
    body = actions.split("private static boolean isActionAllowed")[1]
    assert '"approve".equals(action)' in body
    assert "canApproveProcurement()" in body


def test_seed_grants_create_to_members_but_not_approve() -> None:
    body = _read(GROUP_MAPPING).split("private static boolean isActionAllowed")[1]
    # 取 MEMBER 的**最后一个**分支体：阶段 3 在 MEMBER 分支之前插了考勤的队内校验，
    # 按「第一个 MEMBER 出现处」切片会切到那段校验而不是权限返回式
    member_branch = body.split("if (roleEnum == ForayRoleEnum.MEMBER) {")[1].split("}")[0]
    assert '"create".equals(action)' in member_branch, "队员必须能录采购申请"
    assert '"approve"' not in member_branch, "队员不得拥有批复权限"


def test_code_is_generated_server_side_only() -> None:
    save_vo = _read(SAVE_VO)
    assert "private String code;" not in save_vo, "编号不接受前端传入"
    impl = _read(SERVICE_IMPL)
    assert "codeGenerator.nextCode" in impl, "建单必须委托共享取号器"
    generator = _read(CODE_GENERATOR)
    assert "codeSeqMapper.selectForUpdate" in generator, "取号必须走行锁（收敛在共享取号器）"
    assert "FOR UPDATE" in _read(CODE_SEQ_MAPPER)
    # 改单不换号：update 里必须显式把 code 置空后再 updateById
    assert "update.setCode(null)" in impl
    assert "编号不随改单变化" in impl


def test_leader_approval_is_never_written_outside_approve() -> None:
    impl = _read(SERVICE_IMPL)
    create_body = impl.split("public Long createProcurement")[1].split("public void updateProcurement")[0]
    update_body = impl.split("public void updateProcurement")[1].split("public void deleteProcurement")[0]
    assert "setLeaderApproval" not in create_body.replace("procurement.setLeaderApproval(Boolean.FALSE)", "")
    assert "update.setLeaderApproval(null)" in update_body
    approve_body = impl.split("public void approveProcurement")[1].split("// ==================== 读")[0]
    assert "canApprove" in approve_body, "批复必须校验审批角色"
    # 阶段 2 收口后 leader_approval 不再由批复端点直写：端点只发起流程实例，
    # 审批列由 ForayProcurementApproveStatusListener 在流程结束时回写，
    # 避免「流程还在跑、审批列已经是 true」的两套口径。
    assert "setLeaderApproval" not in approve_body, "批复端点不得直写审批列，须走流程回写"
    assert "PROCUREMENT_APPROVE" in approve_body, "批复必须发起采购流程"
    listener = _read(SERVER / "framework/bpm/ForayProcurementApproveStatusListener.java")
    assert "setLeaderApproval" in listener, "审批列必须由监听器在流程结束时回写"


def test_total_price_always_recomputed_by_server() -> None:
    impl = _read(SERVICE_IMPL)
    assert "ForayProcurementAmount.total(" in impl
    assert "reqVO.getTotalPrice" not in impl, "前端传来的总价一律不读"
    do = _read(PROC_DO)
    assert "FieldStrategy.ALWAYS" in do, "总价必须能真的写成 null，否则单价清空后旧值残留"


def test_procurement_writes_are_group_guarded() -> None:
    impl = _read(SERVICE_IMPL)
    for guard in ("requireWritable", "requireProcurementWritable", "requireProcurementReadable",
                  "normalizeGroups"):
        assert guard in impl, f"缺少组维度守卫 {guard}"
    assert "NO_DATA_PERMISSION" in impl
    # 组员只能挂自己组
    assert "notAllowed" in impl and "notAllowed" in _read(ORG_RESOLVER)


def test_page_filter_is_wrapped_and_never_degrades_to_all() -> None:
    mapper = _read(PROC_MAPPER)
    assert "wrapper.and(inner ->" in mapper, "组过滤必须整体包在 and(...) 里"
    assert 'inner.apply("1 = 0")' in mapper, "可见组为空时必须兜底成查不到，不能查全部"
    assert "visibleDeptIds != null" in mapper
    impl = _read(SERVICE_IMPL)
    assert "scope.isAllGroups()" in impl and "setVisibleDeptIds(null)" in impl


def test_delete_checks_attachment_reference_before_removing() -> None:
    impl = _read(SERVICE_IMPL)
    delete_body = impl.split("public void deleteProcurement")[1].split("public void approveProcurement")[0]
    # 附件 Mapper 的字段名是 procurementFileMapper：叫 fileMapper 会撞上 yudao infra 的同名 bean
    assert "procurementFileMapper.deleteByProcurementId" in delete_body, "删除采购单必须一并收掉附件引用"
    assert "groupMapper.deleteByProcurementId" in delete_body
    assert "orgResolver.canApprove(role)" in delete_body, "删除限定在可审批的角色上"


def test_bpm_hooks_are_declared_for_stage2_flows() -> None:
    """采购与验收都必须能挂到 Flowable：流程键集中常量、回写走监听器。"""
    keys = SERVER / "framework/bpm/ForayProcessKeys.java"
    deployer = SERVER / "framework/bpm/ForayProcessDeployer.java"
    listener = SERVER / "framework/bpm/ForayBpmProcessStatusListener.java"
    missing = [path.name for path in (keys, deployer, listener) if not path.is_file()]
    bpmn = ROOT / "foray-server/src/main/resources/bpmn"
    missing += [name for name in ("foray_task_accept.bpmn20.xml", "foray_procure_approve.bpmn20.xml")
                if not (bpmn / name).is_file()]
    assert not missing, f"BPM 骨架未落地：{missing}（本轮 I3 交付）"
    keys_text = _read(keys)
    assert "foray_task_accept" in keys_text
    assert "foray_procure_approve" in keys_text


def test_service_interface_documents_the_four_invariants() -> None:
    text = _read(SERVICE_IFACE)
    for keyword in ("编号唯一", "总价快照", "组长批复受限", "组维度读写"):
        assert keyword in text, f"接口注释缺少口径说明：{keyword}"


def test_response_exposes_groups_and_approve_flag() -> None:
    vo = _read(RESP_VO)
    for field in ("groupDeptIds", "groupNames", "attachmentFileIds", "invoiceFileIds", "canApprove"):
        assert f"private " in vo and field in vo, f"Response 缺少字段 {field}"
    assert "不要把「前端禁用」当成权限控制" in vo


def test_org_resolver_reads_tables_instead_of_orm() -> None:
    """部门名要用 JdbcTemplate 直读：yudao 的 deptService 在本工程会因租户/缓存返回 null。"""
    resolver = _read(ORG_RESOLVER)
    assert "JdbcTemplate" in resolver
    assert "system_dept" in resolver and "system_users" in resolver
    code = re.sub(r"/\*.*?\*/", "", resolver, flags=re.S)
    code = re.sub(r"//[^\n]*", "", code)
    assert "deptService" not in code, "不得回退到会返回 null 的 ORM 查询"
    assert "deptMapper" not in code


def test_schema_and_module_agree_on_leader_approval_default() -> None:
    schema = _read(SCHEMA)
    assert "leader_approval   BIT(1)        NOT NULL DEFAULT b'0'" in schema
    assert "total_price" in schema and "generated" not in schema.lower()


def test_procurement_module_rules_are_the_single_source() -> None:
    impl = _read(SERVICE_IMPL)
    for rule in ("ForayProcurementAmount.", "ForayProcurementCategoryEnum."):
        assert rule in impl, f"服务里必须复用模块内的纯规则 {rule}"
    # 编号格式/取号规则已收敛到共享取号器，服务只通过它取号
    generator = _read(CODE_GENERATOR)
    assert "ForayProcurementCode." in generator, "取号器必须复用模块内的编号格式规则"
    # 错误码必须集中登记
    errors = _read(SERVER / "enums/ForayErrorCodeConstants.java")
    for code in ("PROCUREMENT_NOT_EXISTS", "PROCUREMENT_CODE_DUPLICATE", "PROCUREMENT_CATEGORY_INVALID",
                 "PROCUREMENT_SEASON_INVALID", "PROCUREMENT_LEADER_APPROVAL_FORBIDDEN",
                 "PROCUREMENT_AMOUNT_INVALID", "PROCUREMENT_GROUP_REQUIRED",
                 "PROCUREMENT_ALREADY_APPROVED"):
        assert code in errors, f"缺少错误码 {code}"