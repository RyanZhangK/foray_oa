package cn.iocoder.yudao.module.foray.procurement.service.application;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.datapermission.core.annotation.DataPermission;
import cn.iocoder.yudao.framework.datapermission.core.aop.DataPermissionContextHolder;
import cn.iocoder.yudao.framework.datapermission.core.rpc.DataPermissionRequestInterceptor;
import cn.iocoder.yudao.framework.datapermission.core.rpc.DataPermissionRpcWebFilter;
import cn.iocoder.yudao.framework.datapermission.core.util.DataPermissionUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bpm.api.task.BpmProcessInstanceApi;
import cn.iocoder.yudao.module.bpm.api.task.dto.BpmProcessInstanceCreateReqDTO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementApplicationDO;
import cn.iocoder.yudao.module.foray.procurement.enums.ErrorCodeConstants;
import cn.iocoder.yudao.module.foray.procurement.enums.ProcurementProcessConstants;
import cn.iocoder.yudao.module.system.api.dept.DeptApi;
import cn.iocoder.yudao.module.system.api.dept.dto.DeptRespDTO;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import cn.iocoder.yudao.module.system.api.user.dto.AdminUserRespDTO;
import feign.RequestTemplate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 采购审批人解析单测：覆盖 SELF 申请人、上级回退、非自审、异常后上下文恢复，以及本地 Feign 链路上
 * 数据权限关闭标记的透传（调用链有效）。
 */
@ExtendWith(MockitoExtension.class)
class ProcurementBpmGatewayLeaderTest {

    private static final Long TENANT_ID = 1L;
    private static final Long START_USER_ID = 9001L;
    private static final Long DEPT_ID = 100L;
    private static final Long PARENT_DEPT_ID = 10L;
    private static final Long LEADER_ID = 9002L;
    private static final Long PARENT_LEADER_ID = 9003L;

    @Mock
    private BpmProcessInstanceApi bpmProcessInstanceApi;
    @Mock
    private DeptApi deptApi;
    @Mock
    private AdminUserApi adminUserApi;
    @Mock
    private ProcurementApplicationDbAccess applicationDbAccess;

    @InjectMocks
    private ProcurementBpmGateway gateway;

    @BeforeEach
    void setUp() {
        TenantContextHolder.setTenantId(TENANT_ID);
        DataPermissionContextHolder.clear();
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        DataPermissionContextHolder.clear();
    }

    /**
     * 调用方处于数据权限开启状态的标记（例如 data_scope=5 SELF 的请求上下文）
     */
    @DataPermission(enable = true)
    private static final class CallerDataPermissionMarker {
    }

    private static DataPermission callerContext() {
        return CallerDataPermissionMarker.class.getAnnotation(DataPermission.class);
    }

    @Test
    void self_leader_falls_back_to_parent_leader_and_never_assigns_applicant() {
        when(deptApi.getDept(DEPT_ID)).thenReturn(CommonResult.success(dept(DEPT_ID, PARENT_DEPT_ID, START_USER_ID)));
        when(deptApi.getDept(PARENT_DEPT_ID)).thenReturn(CommonResult.success(dept(PARENT_DEPT_ID, 0L, PARENT_LEADER_ID)));
        when(adminUserApi.getUser(PARENT_LEADER_ID)).thenReturn(CommonResult.success(user(PARENT_LEADER_ID, 0)));
        when(bpmProcessInstanceApi.createProcessInstance(eq(START_USER_ID), any(BpmProcessInstanceCreateReqDTO.class)))
                .thenReturn(CommonResult.success("pi-self-fallback"));
        ProcurementApplicationDO application = ProcurementApplicationDO.builder()
                .applicationNo("2027-BZJ-0002").deptId(DEPT_ID).startUserId(START_USER_ID)
                .deptLeaderUserId(START_USER_ID)
                .totalAmount(new BigDecimal("100.00")).build();

        // 持久化的负责人是发起人本人（部门负责人变更）：不能自审，走上级回退
        String processInstanceId = gateway.startProcess(application, START_USER_ID);

        assertEquals("pi-self-fallback", processInstanceId);
        ArgumentCaptor<BpmProcessInstanceCreateReqDTO> reqCaptor = ArgumentCaptor.forClass(BpmProcessInstanceCreateReqDTO.class);
        verify(bpmProcessInstanceApi).createProcessInstance(eq(START_USER_ID), reqCaptor.capture());
        assertEquals(PARENT_LEADER_ID,
                reqCaptor.getValue().getVariables().get(ProcurementProcessConstants.VARIABLE_DEPT_LEADER_USER_ID));
    }

    @Test
    void disabled_leader_is_rejected_before_creating_process() {
        when(adminUserApi.getUser(LEADER_ID)).thenReturn(CommonResult.success(user(LEADER_ID, 1)));
        ProcurementApplicationDO application = ProcurementApplicationDO.builder()
                .applicationNo("2027-BZJ-0003").deptId(DEPT_ID).startUserId(START_USER_ID)
                .deptLeaderUserId(LEADER_ID)
                .totalAmount(new BigDecimal("100.00")).build();

        ServiceException ex = assertThrows(ServiceException.class, () -> gateway.startProcess(application, LEADER_ID));

        assertEquals(ErrorCodeConstants.APPLICATION_NO_DEPT_LEADER.getCode(), ex.getCode());
        verify(bpmProcessInstanceApi, org.mockito.Mockito.never()).createProcessInstance(any(), any());
    }

    @Test
    void missing_leader_user_is_rejected_before_creating_process() {
        when(adminUserApi.getUser(LEADER_ID)).thenReturn(CommonResult.success(null));
        ProcurementApplicationDO application = ProcurementApplicationDO.builder()
                .applicationNo("2027-BZJ-0004").deptId(DEPT_ID).startUserId(START_USER_ID)
                .deptLeaderUserId(LEADER_ID)
                .totalAmount(new BigDecimal("100.00")).build();

        ServiceException ex = assertThrows(ServiceException.class, () -> gateway.startProcess(application, LEADER_ID));

        assertEquals(ErrorCodeConstants.APPLICATION_NO_DEPT_LEADER.getCode(), ex.getCode());
        verify(bpmProcessInstanceApi, org.mockito.Mockito.never()).createProcessInstance(any(), any());
    }

    @Test
    void leader_validation_keeps_tenant_and_ignores_data_permission() {
        DataPermission caller = callerContext();
        DataPermissionContextHolder.add(caller);
        AtomicReference<DataPermission> permissionDuringQuery = new AtomicReference<>();
        AtomicReference<Long> tenantDuringQuery = new AtomicReference<>();
        when(adminUserApi.getUser(LEADER_ID)).thenAnswer(invocation -> {
            permissionDuringQuery.set(DataPermissionContextHolder.get());
            tenantDuringQuery.set(TenantContextHolder.getTenantId());
            return CommonResult.success(user(LEADER_ID, 0));
        });
        when(bpmProcessInstanceApi.createProcessInstance(eq(START_USER_ID), any(BpmProcessInstanceCreateReqDTO.class)))
                .thenReturn(CommonResult.success("pi-tenant"));
        ProcurementApplicationDO application = ProcurementApplicationDO.builder()
                .applicationNo("2027-BZJ-0005").deptId(DEPT_ID).startUserId(START_USER_ID)
                .deptLeaderUserId(LEADER_ID)
                .totalAmount(new BigDecimal("100.00")).build();

        assertEquals("pi-tenant", gateway.startProcess(application, LEADER_ID));

        assertEquals(Boolean.FALSE, permissionDuringQuery.get().enable());
        assertEquals(TENANT_ID, tenantDuringQuery.get());
        assertSame(caller, DataPermissionContextHolder.get());
        assertEquals(TENANT_ID, TenantContextHolder.getTenantId());
        assertFalse(TenantContextHolder.isIgnore());
    }

    private static AdminUserRespDTO user(Long id, Integer status) {
        AdminUserRespDTO dto = new AdminUserRespDTO();
        dto.setId(id);
        dto.setStatus(status);
        return dto;
    }

    private static DeptRespDTO dept(Long id, Long parentId, Long leaderUserId) {
        DeptRespDTO dto = new DeptRespDTO();
        dto.setId(id);
        dto.setParentId(parentId);
        dto.setLeaderUserId(leaderUserId);
        return dto;
    }

    @Test
    void self_applicant_resolves_dept_leader_with_data_permission_disabled() {
        // 模拟 SELF（仅本人）申请人的请求上下文：部门表查询若开启数据权限将查不到任何部门
        DataPermission caller = callerContext();
        DataPermissionContextHolder.add(caller);
        AtomicReference<DataPermission> permissionDuringQuery = new AtomicReference<>();
        AtomicReference<Long> tenantDuringQuery = new AtomicReference<>();
        AtomicReference<Boolean> tenantIgnoreDuringQuery = new AtomicReference<>();
        when(deptApi.getDept(DEPT_ID)).thenAnswer(invocation -> {
            permissionDuringQuery.set(DataPermissionContextHolder.get());
            tenantDuringQuery.set(TenantContextHolder.getTenantId());
            tenantIgnoreDuringQuery.set(TenantContextHolder.isIgnore());
            return CommonResult.success(dept(DEPT_ID, PARENT_DEPT_ID, LEADER_ID));
        });

        Long leader = gateway.resolveDeptLeader(DEPT_ID, START_USER_ID);

        assertEquals(LEADER_ID, leader);
        // 部门查询期间数据权限被临时关闭
        assertEquals(Boolean.FALSE, permissionDuringQuery.get().enable());
        // 租户上下文保持且显式按当前租户查询
        assertEquals(TENANT_ID, tenantDuringQuery.get());
        assertEquals(Boolean.FALSE, tenantIgnoreDuringQuery.get());
        // 查询结束后恢复调用方原有上下文
        assertSame(caller, DataPermissionContextHolder.get());
        assertEquals(TENANT_ID, TenantContextHolder.getTenantId());
        assertFalse(TenantContextHolder.isIgnore());
    }

    @Test
    void parent_dept_leader_is_used_when_own_dept_has_no_leader() {
        DataPermission caller = callerContext();
        DataPermissionContextHolder.add(caller);
        when(deptApi.getDept(DEPT_ID)).thenReturn(CommonResult.success(dept(DEPT_ID, PARENT_DEPT_ID, null)));
        when(deptApi.getDept(PARENT_DEPT_ID)).thenReturn(CommonResult.success(dept(PARENT_DEPT_ID, 0L, PARENT_LEADER_ID)));

        Long leader = gateway.resolveDeptLeader(DEPT_ID, START_USER_ID);

        assertEquals(PARENT_LEADER_ID, leader);
        // 上级查询完成后同样恢复调用方原有上下文
        assertSame(caller, DataPermissionContextHolder.get());
    }

    @Test
    void parent_dept_leader_is_used_when_own_leader_is_applicant_himself() {
        // 非自审：本部门负责人就是申请人时跳过，回退到上级负责人
        when(deptApi.getDept(DEPT_ID)).thenReturn(CommonResult.success(dept(DEPT_ID, PARENT_DEPT_ID, START_USER_ID)));
        when(deptApi.getDept(PARENT_DEPT_ID)).thenReturn(CommonResult.success(dept(PARENT_DEPT_ID, 0L, PARENT_LEADER_ID)));

        assertEquals(PARENT_LEADER_ID, gateway.resolveDeptLeader(DEPT_ID, START_USER_ID));
    }

    @Test
    void own_leader_is_returned_without_querying_parent() {
        when(deptApi.getDept(DEPT_ID)).thenReturn(CommonResult.success(dept(DEPT_ID, PARENT_DEPT_ID, LEADER_ID)));

        assertEquals(LEADER_ID, gateway.resolveDeptLeader(DEPT_ID, START_USER_ID));

        verify(deptApi).getDept(DEPT_ID);
        org.mockito.Mockito.verifyNoMoreInteractions(deptApi);
    }

    @Test
    void self_review_is_rejected_when_only_leader_is_applicant() {
        // 本部门与上级负责人都是申请人本人：不得自审，返回 null；发起流程时报「未找到部门负责人」
        when(deptApi.getDept(DEPT_ID)).thenReturn(CommonResult.success(dept(DEPT_ID, PARENT_DEPT_ID, START_USER_ID)));
        when(deptApi.getDept(PARENT_DEPT_ID)).thenReturn(CommonResult.success(dept(PARENT_DEPT_ID, 0L, START_USER_ID)));

        assertNull(gateway.resolveDeptLeader(DEPT_ID, START_USER_ID));

        ProcurementApplicationDO application = ProcurementApplicationDO.builder()
                .applicationNo("2027-BZJ-0001").deptId(DEPT_ID).startUserId(START_USER_ID)
                .totalAmount(new BigDecimal("100.00")).build();
        ServiceException ex = assertThrows(ServiceException.class, () -> gateway.startProcess(application, null));
        assertEquals(ErrorCodeConstants.APPLICATION_NO_DEPT_LEADER.getCode(), ex.getCode());
        verifyNoInteractions(bpmProcessInstanceApi);
    }

    @Test
    void exception_in_dept_query_restores_previous_context() {
        DataPermission caller = callerContext();
        DataPermissionContextHolder.add(caller);
        when(deptApi.getDept(DEPT_ID)).thenThrow(new RuntimeException("dept rpc unavailable"));

        assertNull(gateway.resolveDeptLeader(DEPT_ID, START_USER_ID));

        // 异常后栈式上下文恢复：调用方原有上下文仍在，租户上下文也恢复
        assertSame(caller, DataPermissionContextHolder.get());
        assertEquals(TENANT_ID, TenantContextHolder.getTenantId());
        assertFalse(TenantContextHolder.isIgnore());
    }

    @Test
    void exception_without_previous_context_leaves_no_data_permission_residue() {
        when(deptApi.getDept(DEPT_ID)).thenThrow(new RuntimeException("dept rpc unavailable"));

        assertNull(gateway.resolveDeptLeader(DEPT_ID, START_USER_ID));

        assertNull(DataPermissionContextHolder.get());
        assertTrue(DataPermissionContextHolder.getAll().isEmpty());
    }

    @Test
    void start_process_uses_persisted_application_dept_and_start_user() {
        // 申请人和部门来源：取自持久化申请记录（服务端可信字段），而不是请求入参或登录用户
        when(deptApi.getDept(DEPT_ID)).thenReturn(CommonResult.success(dept(DEPT_ID, PARENT_DEPT_ID, LEADER_ID)));
        when(adminUserApi.getUser(LEADER_ID)).thenReturn(CommonResult.success(user(LEADER_ID, 0)));
        when(bpmProcessInstanceApi.createProcessInstance(eq(START_USER_ID), any(BpmProcessInstanceCreateReqDTO.class)))
                .thenReturn(CommonResult.success("pi-1"));
        ProcurementApplicationDO application = ProcurementApplicationDO.builder()
                .applicationNo("2027-BZJ-0001").deptId(DEPT_ID).startUserId(START_USER_ID)
                .totalAmount(new BigDecimal("100.00")).build();

        String processInstanceId = gateway.startProcess(application, null);

        assertEquals("pi-1", processInstanceId);
        verify(deptApi).getDept(DEPT_ID);
        ArgumentCaptor<BpmProcessInstanceCreateReqDTO> reqCaptor = ArgumentCaptor.forClass(BpmProcessInstanceCreateReqDTO.class);
        verify(bpmProcessInstanceApi).createProcessInstance(eq(START_USER_ID), reqCaptor.capture());
        BpmProcessInstanceCreateReqDTO req = reqCaptor.getValue();
        assertEquals(ProcurementProcessConstants.PROCESS_KEY, req.getProcessDefinitionKey());
        assertEquals("2027-BZJ-0001", req.getBusinessKey());
        assertEquals(START_USER_ID, req.getVariables().get(ProcurementProcessConstants.VARIABLE_START_USER_ID));
        assertEquals(LEADER_ID, req.getVariables().get(ProcurementProcessConstants.VARIABLE_DEPT_LEADER_USER_ID));
    }

    @Test
    void local_feign_chain_propagates_data_permission_disable_header() {
        // 本地 Feign 链路第 1 段：executeIgnore 期间 RequestInterceptor 把关闭标记写入 header
        DataPermissionRequestInterceptor interceptor = new DataPermissionRequestInterceptor();
        RequestTemplate ignoredTemplate = new RequestTemplate();
        DataPermissionUtils.executeIgnore(() -> interceptor.apply(ignoredTemplate));
        assertTrue(ignoredTemplate.headers().containsKey(DataPermissionRequestInterceptor.ENABLE_HEADER_NAME));
        assertEquals("false", ignoredTemplate.headers().get(DataPermissionRequestInterceptor.ENABLE_HEADER_NAME).iterator().next());

        // 普通请求不携带该 header，避免扩大范围
        RequestTemplate normalTemplate = new RequestTemplate();
        interceptor.apply(normalTemplate);
        assertFalse(normalTemplate.headers().containsKey(DataPermissionRequestInterceptor.ENABLE_HEADER_NAME));
    }

    @Test
    void local_rpc_filter_applies_ignore_only_for_rpc_api_with_header() throws Exception {
        // 本地 Feign 链路第 2 段：/rpc-api/** 收到 header 后在数据权限关闭上下文中执行（DeptApiImpl 无需全局放开）
        DataPermissionRpcWebFilter filter = new DataPermissionRpcWebFilter();
        AtomicReference<DataPermission> seenInRpcChain = new AtomicReference<>();
        AtomicReference<DataPermission> seenInAdminChain = new AtomicReference<>(callerContext());

        MockHttpServletRequest rpcRequest = new MockHttpServletRequest("GET", "/rpc-api/system/dept/get");
        rpcRequest.addHeader(DataPermissionRequestInterceptor.ENABLE_HEADER_NAME, "false");
        filter.doFilter(rpcRequest, new MockHttpServletResponse(),
                (request, response) -> seenInRpcChain.set(DataPermissionContextHolder.get()));
        assertEquals(Boolean.FALSE, seenInRpcChain.get().enable());
        assertNull(DataPermissionContextHolder.get());

        DataPermission caller = callerContext();
        DataPermissionContextHolder.add(caller);
        MockHttpServletRequest adminRequest = new MockHttpServletRequest("GET", "/admin-api/system/dept/get");
        adminRequest.addHeader(DataPermissionRequestInterceptor.ENABLE_HEADER_NAME, "false");
        filter.doFilter(adminRequest, new MockHttpServletResponse(),
                (request, response) -> seenInAdminChain.set(DataPermissionContextHolder.get()));
        // 非 RPC 请求即使伪造 header 也不忽略数据权限
        assertSame(caller, seenInAdminChain.get());
        assertEquals(Boolean.TRUE, seenInAdminChain.get().enable());

        MockHttpServletRequest rpcWithoutHeader = new MockHttpServletRequest("GET", "/rpc-api/system/dept/get");
        AtomicReference<DataPermission> seenWithoutHeader = new AtomicReference<>();
        filter.doFilter(rpcWithoutHeader, new MockHttpServletResponse(),
                (request, response) -> seenWithoutHeader.set(DataPermissionContextHolder.get()));
        // 不带关闭标记的 RPC 请求同样不忽略
        assertSame(caller, seenWithoutHeader.get());
        assertSame(caller, DataPermissionContextHolder.get());
        DataPermissionContextHolder.remove();
    }

}
