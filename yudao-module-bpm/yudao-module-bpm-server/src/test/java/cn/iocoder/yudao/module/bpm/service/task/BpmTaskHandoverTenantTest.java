package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.framework.common.enums.CommonStatusEnum;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.test.core.ut.BaseMockitoUnitTest;
import cn.iocoder.yudao.module.bpm.enums.task.BpmTaskStatusEnum;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.enums.BpmnVariableConstants;
import cn.iocoder.yudao.module.bpm.service.comment.BpmCommentService;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import cn.iocoder.yudao.module.system.api.user.dto.AdminUserRespDTO;
import org.flowable.engine.TaskService;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

import java.util.Map;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.framework.test.core.util.AssertUtils.assertServiceException;
import static cn.iocoder.yudao.module.bpm.enums.ErrorCodeConstants.TASK_HANDOVER_FAIL_SCOPE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * 在途任务交接的租户一致性校验：跨租户 taskId 拒绝且零写入；单组织中性的 Flowable 租户（-1）仍可正常交接。
 */
class BpmTaskHandoverTenantTest extends BaseMockitoUnitTest {

    @InjectMocks
    private BpmTaskServiceImpl taskService;

    @Mock
    private TaskService flowableTaskService;
    @Mock
    private BpmProcessInstanceService processInstanceService;
    @Mock
    private BpmCommentService commentService;
    @Mock
    private AdminUserApi adminUserApi;
    @Mock
    private Task task;
    @Mock
    private ProcessInstance processInstance;

    @BeforeEach
    void setUp() {
        TenantContextHolder.setTenantId(1L);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    @Test
    void crossTenantTaskIsRejectedBeforeAnyWrite() {
        BpmTaskServiceImpl spyService = spy(taskService);
        doReturn(task).when(spyService).validateTaskExists("task-x");
        when(task.getProcessDefinitionId()).thenReturn("foray_procurement:1:abc");
        when(task.getProcessInstanceId()).thenReturn("proc-x");
        when(task.getTenantId()).thenReturn("2");
        when(processInstance.getTenantId()).thenReturn("2");
        when(processInstanceService.getProcessInstance("proc-x")).thenReturn(processInstance);

        assertServiceException(() -> spyService.handoverTask(1L, "task-x", 8L, "跨租户"),
                TASK_HANDOVER_FAIL_SCOPE);

        verifyNoInteractions(flowableTaskService, commentService, adminUserApi);
        verify(task, never()).getAssignee();
        verify(task, never()).getTaskLocalVariables();
    }

    @Test
    void processTenantMismatchIsRejected() {
        BpmTaskServiceImpl spyService = spy(taskService);
        doReturn(task).when(spyService).validateTaskExists("task-y");
        when(task.getProcessDefinitionId()).thenReturn("foray_procurement:1:abc");
        when(task.getProcessInstanceId()).thenReturn("proc-y");
        when(task.getTenantId()).thenReturn("-1");
        when(processInstance.getTenantId()).thenReturn("2");
        when(processInstanceService.getProcessInstance("proc-y")).thenReturn(processInstance);

        assertServiceException(() -> spyService.handoverTask(1L, "task-y", 8L, "跨租户"),
                TASK_HANDOVER_FAIL_SCOPE);

        verifyNoInteractions(flowableTaskService, commentService, adminUserApi);
    }

    @Test
    void neutralFlowableTenantStillHandsOverInSingleOrgMode() {
        BpmTaskServiceImpl spyService = spy(taskService);
        doReturn(task).when(spyService).validateTaskExists("task-1");
        when(task.getProcessDefinitionId()).thenReturn("foray_procurement:1:abc");
        when(task.getProcessInstanceId()).thenReturn("proc-1");
        when(task.getTenantId()).thenReturn("-1");
        when(processInstance.getTenantId()).thenReturn("-1");
        when(processInstanceService.getProcessInstance("proc-1")).thenReturn(processInstance);
        when(task.getAssignee()).thenReturn("7");
        when(task.getOwner()).thenReturn(null);
        when(task.getTaskLocalVariables()).thenReturn(Map.of(BpmnVariableConstants.TASK_VARIABLE_STATUS,
                BpmTaskStatusEnum.RUNNING.getStatus()));
        when(adminUserApi.getUser(8L)).thenReturn(success(new AdminUserRespDTO().setId(8L)
                .setNickname("接收人").setStatus(CommonStatusEnum.ENABLE.getStatus())));
        when(adminUserApi.getUser(1L)).thenReturn(success(new AdminUserRespDTO().setId(1L)
                .setNickname("操作人").setStatus(CommonStatusEnum.ENABLE.getStatus())));

        assertEquals("7", spyService.handoverTask(1L, "task-1", 8L, "正常交接"));

        verify(commentService).createComment(eq("task-1"), eq("proc-1"), any(), eq("操作人"), eq("接收人"), eq("正常交接"));
        verify(flowableTaskService).setOwner("task-1", "7");
        verify(flowableTaskService).setAssignee("task-1", "8");
    }
}
