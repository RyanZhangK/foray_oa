package cn.iocoder.yudao.module.foray.attendance.service.request;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bpm.api.task.BpmProcessInstanceApi;
import cn.iocoder.yudao.module.bpm.api.task.dto.BpmProcessInstanceCreateReqDTO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.AttendanceRequestDO;
import cn.iocoder.yudao.module.foray.attendance.enums.AttendanceRequestBpmConstants;
import cn.iocoder.yudao.module.system.api.dept.DeptApi;
import cn.iocoder.yudao.module.system.api.dept.dto.DeptRespDTO;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import cn.iocoder.yudao.module.system.api.user.dto.AdminUserRespDTO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_CANCEL_BPM_ERROR;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_NO_LEADER;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_SUBMIT_BPM_ERROR;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 假勤申请 BPM 网关测试（OA-11a 契约 §4）：直属负责人上溯、防自审、停用跳过、成环/无人拒绝、
 * 流程变量与 businessKey 口径、BPM 失败向上抛、撤回取消、实时处理人 fail-soft 回退。
 */
@ExtendWith(MockitoExtension.class)
class AttendanceRequestBpmGatewayTest {

    private static final Long TENANT_ID = 1L;
    private static final Long USER_ID = 9001L;
    private static final Long LEADER_ID = 9002L;
    private static final Long PARENT_LEADER_ID = 9003L;
    private static final Long DEPT_ID = 100L;
    private static final Long PARENT_DEPT_ID = 10L;

    @Mock
    private BpmProcessInstanceApi bpmProcessInstanceApi;
    @Mock
    private DeptApi deptApi;
    @Mock
    private AdminUserApi adminUserApi;

    @InjectMocks
    private AttendanceRequestBpmGateway gateway;

    @BeforeEach
    void setUp() {
        TenantContextHolder.setTenantId(TENANT_ID);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    // ==================== 直属负责人上溯 / 防自审 ====================

    @Test
    @DisplayName("上溯：本部门负责人非本人且启用 → 直接返回本部门负责人")
    void resolveApproverReturnsOwnDeptLeader() {
        when(adminUserApi.getUser(USER_ID)).thenReturn(CommonResult.success(user(USER_ID, DEPT_ID, 0)));
        when(deptApi.getDept(DEPT_ID)).thenReturn(CommonResult.success(dept(DEPT_ID, 0L, LEADER_ID)));
        when(adminUserApi.getUser(LEADER_ID)).thenReturn(CommonResult.success(user(LEADER_ID, DEPT_ID, 0)));

        assertEquals(LEADER_ID, gateway.resolveApprover(USER_ID));
    }

    @Test
    @DisplayName("防自审：本部门负责人就是申请人本人 → 跳过本人，上溯父部门负责人")
    void resolveApproverSkipsSelfLeader() {
        when(adminUserApi.getUser(USER_ID)).thenReturn(CommonResult.success(user(USER_ID, DEPT_ID, 0)));
        when(deptApi.getDept(DEPT_ID)).thenReturn(CommonResult.success(dept(DEPT_ID, PARENT_DEPT_ID, USER_ID)));
        when(deptApi.getDept(PARENT_DEPT_ID)).thenReturn(CommonResult.success(dept(PARENT_DEPT_ID, 0L, PARENT_LEADER_ID)));
        when(adminUserApi.getUser(PARENT_LEADER_ID)).thenReturn(CommonResult.success(user(PARENT_LEADER_ID, PARENT_DEPT_ID, 0)));

        Long approver = gateway.resolveApprover(USER_ID);

        assertEquals(PARENT_LEADER_ID, approver);
        assertTrue(!approver.equals(USER_ID), "审批人绝不能是申请人本人");
    }

    @Test
    @DisplayName("停用跳过：部门负责人已停用 → 不上报错，继续上溯父部门负责人")
    void resolveApproverSkipsDisabledLeader() {
        when(adminUserApi.getUser(USER_ID)).thenReturn(CommonResult.success(user(USER_ID, DEPT_ID, 0)));
        when(deptApi.getDept(DEPT_ID)).thenReturn(CommonResult.success(dept(DEPT_ID, PARENT_DEPT_ID, LEADER_ID)));
        when(adminUserApi.getUser(LEADER_ID)).thenReturn(CommonResult.success(user(LEADER_ID, DEPT_ID, 1)));
        when(deptApi.getDept(PARENT_DEPT_ID)).thenReturn(CommonResult.success(dept(PARENT_DEPT_ID, 0L, PARENT_LEADER_ID)));
        when(adminUserApi.getUser(PARENT_LEADER_ID)).thenReturn(CommonResult.success(user(PARENT_LEADER_ID, PARENT_DEPT_ID, 0)));

        assertEquals(PARENT_LEADER_ID, gateway.resolveApprover(USER_ID));
    }

    @Test
    @DisplayName("负责人不存在（getUser 无数据）→ 视为不可用，继续上溯")
    void resolveApproverSkipsMissingLeaderUser() {
        when(adminUserApi.getUser(USER_ID)).thenReturn(CommonResult.success(user(USER_ID, DEPT_ID, 0)));
        when(deptApi.getDept(DEPT_ID)).thenReturn(CommonResult.success(dept(DEPT_ID, PARENT_DEPT_ID, LEADER_ID)));
        when(adminUserApi.getUser(LEADER_ID)).thenReturn(CommonResult.success(null));
        when(deptApi.getDept(PARENT_DEPT_ID)).thenReturn(CommonResult.success(dept(PARENT_DEPT_ID, 0L, PARENT_LEADER_ID)));
        when(adminUserApi.getUser(PARENT_LEADER_ID)).thenReturn(CommonResult.success(user(PARENT_LEADER_ID, PARENT_DEPT_ID, 0)));

        assertEquals(PARENT_LEADER_ID, gateway.resolveApprover(USER_ID));
    }

    @Test
    @DisplayName("无人可用：上溯到根仍没有非本人且启用的负责人 → 明确拒绝 REQUEST_NO_LEADER")
    void resolveApproverRejectsWhenNoLeader() {
        when(adminUserApi.getUser(USER_ID)).thenReturn(CommonResult.success(user(USER_ID, DEPT_ID, 0)));
        when(deptApi.getDept(DEPT_ID)).thenReturn(CommonResult.success(dept(DEPT_ID, 0L, USER_ID)));

        ServiceException ex = assertThrows(ServiceException.class, () -> gateway.resolveApprover(USER_ID));

        assertEquals(REQUEST_NO_LEADER.getCode(), ex.getCode());
        verifyNoInteractions(bpmProcessInstanceApi);
    }

    @Test
    @DisplayName("防环：部门链成环（100→10→100）→ 停止上溯并拒绝，不无限循环")
    void resolveApproverRejectsCycle() {
        when(adminUserApi.getUser(USER_ID)).thenReturn(CommonResult.success(user(USER_ID, DEPT_ID, 0)));
        when(deptApi.getDept(DEPT_ID)).thenReturn(CommonResult.success(dept(DEPT_ID, PARENT_DEPT_ID, null)));
        when(deptApi.getDept(PARENT_DEPT_ID)).thenReturn(CommonResult.success(dept(PARENT_DEPT_ID, DEPT_ID, null)));

        ServiceException ex = assertThrows(ServiceException.class, () -> gateway.resolveApprover(USER_ID));

        assertEquals(REQUEST_NO_LEADER.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("申请人不存在 / 未归属部门 / 部门不存在 → 拒绝，且不查部门链")
    void resolveApproverRejectsBrokenApplicant() {
        when(adminUserApi.getUser(USER_ID)).thenReturn(CommonResult.success(null));
        assertEquals(REQUEST_NO_LEADER.getCode(),
                assertThrows(ServiceException.class, () -> gateway.resolveApprover(USER_ID)).getCode());

        when(adminUserApi.getUser(USER_ID)).thenReturn(CommonResult.success(user(USER_ID, null, 0)));
        assertEquals(REQUEST_NO_LEADER.getCode(),
                assertThrows(ServiceException.class, () -> gateway.resolveApprover(USER_ID)).getCode());

        when(adminUserApi.getUser(USER_ID)).thenReturn(CommonResult.success(user(USER_ID, DEPT_ID, 0)));
        when(deptApi.getDept(DEPT_ID)).thenReturn(CommonResult.success(null));
        assertEquals(REQUEST_NO_LEADER.getCode(),
                assertThrows(ServiceException.class, () -> gateway.resolveApprover(USER_ID)).getCode());
    }

    // ==================== 发起 / 取消 / 实时处理人 ====================

    @Test
    @DisplayName("发起流程：businessKey=申请编号，变量含 requestId/startUserId/deptLeaderUserId（服务端解析值）")
    void startProcessSendsTrustedVariables() {
        AttendanceRequestDO request = AttendanceRequestDO.builder()
                .id(501L).userId(USER_ID).type("LEAVE").requestKey("k").build();
        when(bpmProcessInstanceApi.createProcessInstance(eq(USER_ID), any(BpmProcessInstanceCreateReqDTO.class)))
                .thenReturn(CommonResult.success("pid-501"));

        String pid = gateway.startProcess(request, LEADER_ID);

        assertEquals("pid-501", pid);
        ArgumentCaptor<BpmProcessInstanceCreateReqDTO> captor = ArgumentCaptor.forClass(BpmProcessInstanceCreateReqDTO.class);
        verify(bpmProcessInstanceApi).createProcessInstance(eq(USER_ID), captor.capture());
        BpmProcessInstanceCreateReqDTO dto = captor.getValue();
        assertEquals(AttendanceRequestBpmConstants.PROCESS_KEY, dto.getProcessDefinitionKey());
        assertEquals("501", dto.getBusinessKey(), "businessKey 必须是申请编号");
        assertEquals(501L, dto.getVariables().get(AttendanceRequestBpmConstants.VARIABLE_REQUEST_ID));
        assertEquals(USER_ID, dto.getVariables().get(AttendanceRequestBpmConstants.VARIABLE_START_USER_ID));
        assertEquals(LEADER_ID, dto.getVariables().get(AttendanceRequestBpmConstants.VARIABLE_DEPT_LEADER_USER_ID));
    }

    @Test
    @DisplayName("发起流程：审批人为空或为本人 → 拒绝，绝不建流程（防自审兜底）")
    void startProcessRejectsSelfOrNullApprover() {
        AttendanceRequestDO request = AttendanceRequestDO.builder().id(501L).userId(USER_ID).build();

        assertEquals(REQUEST_NO_LEADER.getCode(),
                assertThrows(ServiceException.class, () -> gateway.startProcess(request, null)).getCode());
        assertEquals(REQUEST_NO_LEADER.getCode(),
                assertThrows(ServiceException.class, () -> gateway.startProcess(request, USER_ID)).getCode());
        verify(bpmProcessInstanceApi, never()).createProcessInstance(any(), any());
    }

    @Test
    @DisplayName("发起流程：BPM 返回错误或抛异常 → 包装为 REQUEST_SUBMIT_BPM_ERROR 向上抛（调用方事务一起回滚）")
    void startProcessPropagatesBpmError() {
        AttendanceRequestDO request = AttendanceRequestDO.builder().id(501L).userId(USER_ID).build();
        when(bpmProcessInstanceApi.createProcessInstance(eq(USER_ID), any(BpmProcessInstanceCreateReqDTO.class)))
                .thenReturn(CommonResult.error(500, "引擎不可用"));

        assertEquals(REQUEST_SUBMIT_BPM_ERROR.getCode(),
                assertThrows(ServiceException.class, () -> gateway.startProcess(request, LEADER_ID)).getCode());

        when(bpmProcessInstanceApi.createProcessInstance(eq(USER_ID), any(BpmProcessInstanceCreateReqDTO.class)))
                .thenThrow(new IllegalStateException("boom"));
        assertEquals(REQUEST_SUBMIT_BPM_ERROR.getCode(),
                assertThrows(ServiceException.class, () -> gateway.startProcess(request, LEADER_ID)).getCode());
    }

    @Test
    @DisplayName("撤回：以申请人身份取消流程并传撤销原因；无流程实例时不调用 BPM；BPM 失败抛 REQUEST_CANCEL_BPM_ERROR")
    void cancelProcessCallsBpmWithApplicant() {
        AttendanceRequestDO request = AttendanceRequestDO.builder()
                .id(501L).userId(USER_ID).processInstanceId("pid-501").build();
        when(bpmProcessInstanceApi.cancelProcessInstanceByStartUser(USER_ID, "pid-501", "申请人撤回"))
                .thenReturn(CommonResult.success(true));

        gateway.cancelProcess(request, AttendanceRequestBpmConstants.CANCEL_REASON_WITHDRAW);

        verify(bpmProcessInstanceApi).cancelProcessInstanceByStartUser(USER_ID, "pid-501", "申请人撤回");

        request.setProcessInstanceId(null);
        gateway.cancelProcess(request, AttendanceRequestBpmConstants.CANCEL_REASON_WITHDRAW);
        verify(bpmProcessInstanceApi).cancelProcessInstanceByStartUser(USER_ID, "pid-501", "申请人撤回");

        request.setProcessInstanceId("pid-501");
        when(bpmProcessInstanceApi.cancelProcessInstanceByStartUser(USER_ID, "pid-501", "申请人撤回"))
                .thenReturn(CommonResult.error(500, "取消失败"));
        assertEquals(REQUEST_CANCEL_BPM_ERROR.getCode(),
                assertThrows(ServiceException.class, () -> gateway.cancelProcess(request, null)).getCode());
    }

    @Test
    @DisplayName("实时处理人：取 BPM 运行任务 assignee；BPM 异常/无实例 fail-soft 返回空列表由调用方回退 approverId")
    void currentAssigneesFailSoft() {
        when(bpmProcessInstanceApi.getCurrentAssigneeUserIds("pid-501"))
                .thenReturn(CommonResult.success(List.of(9002L, 9004L)));
        assertEquals(List.of(9002L, 9004L), gateway.getCurrentAssigneeUserIds("pid-501"));

        when(bpmProcessInstanceApi.getCurrentAssigneeUserIds("pid-err")).thenThrow(new IllegalStateException("down"));
        assertTrue(gateway.getCurrentAssigneeUserIds("pid-err").isEmpty());

        assertTrue(gateway.getCurrentAssigneeUserIds(null).isEmpty());
    }

    // ==================== 构造辅助 ====================

    private static AdminUserRespDTO user(Long id, Long deptId, Integer status) {
        AdminUserRespDTO user = new AdminUserRespDTO();
        user.setId(id);
        user.setDeptId(deptId);
        user.setStatus(status);
        return user;
    }

    private static DeptRespDTO dept(Long id, Long parentId, Long leaderUserId) {
        DeptRespDTO dept = new DeptRespDTO();
        dept.setId(id);
        dept.setParentId(parentId);
        dept.setLeaderUserId(leaderUserId);
        return dept;
    }

}
