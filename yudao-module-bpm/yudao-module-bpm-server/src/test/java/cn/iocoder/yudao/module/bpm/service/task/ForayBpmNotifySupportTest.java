package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.module.bpm.enums.task.BpmProcessInstanceStatusEnum;
import cn.iocoder.yudao.module.system.api.notify.ForayNotifyEventApi;
import cn.iocoder.yudao.module.system.api.notify.dto.ForayNotifyEventCreateReqDTO;
import org.flowable.engine.runtime.ProcessInstance;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * OA-18 BPM 联动：只为 foray_ 前缀流程投递待办/结果提醒，事件键稳定可去重，提醒不承载“办结”语义
 */
class ForayBpmNotifySupportTest {

    @Test
    void onlyForayProcessesArePublished() {
        ForayNotifyEventApi api = mock(ForayNotifyEventApi.class);
        assertTrue(ForayBpmNotifySupport.isForayProcess("foray_procurement"));
        assertFalse(ForayBpmNotifySupport.isForayProcess("leave"));
        assertFalse(ForayBpmNotifySupport.isForayProcess(null));

        ProcessInstance leave = instance("leave", "请假", "100");
        ForayBpmNotifySupport.publishProcessResult(api, leave, BpmProcessInstanceStatusEnum.APPROVE.getStatus(), null);
        ForayBpmNotifySupport.publishTaskTodo(api, "leave", "proc-1", "task-1", "审批", "请假", "200", "9");
        verify(api, never()).publishNotifyEvent(any(), any());
    }

    @Test
    void taskCreatedPublishesTodoForAssignee() {
        ForayNotifyEventApi api = mock(ForayNotifyEventApi.class);
        ForayBpmNotifySupport.publishTaskTodo(api, "foray_attendance_request", "proc-1", "task-1",
                "直属负责人审批", "请假补卡申请", "200", "9");

        ArgumentCaptor<ForayNotifyEventCreateReqDTO> captor = ArgumentCaptor.forClass(ForayNotifyEventCreateReqDTO.class);
        verify(api).publishNotifyEvent(captor.capture(), eq(9L));
        ForayNotifyEventCreateReqDTO req = captor.getValue();
        assertEquals("bpm-task:task-1:assigned", req.getEventKey());
        assertEquals(200L, req.getUserId());
        assertEquals("TODO", req.getCategory());
        assertEquals("PROCESS_INSTANCE", req.getBusinessType());
        assertEquals("proc-1", req.getBusinessId());
        assertTrue(req.getContent().contains("直属负责人审批"));
        assertTrue(req.getContent().contains("请假补卡申请"));
    }

    @Test
    void taskAssignedUsesDefinitionKeyAndNullProcessName() {
        ForayNotifyEventApi api = mock(ForayNotifyEventApi.class);
        // TASK_ASSIGNED 同步阶段只依赖 Task 自带字段：流程定义 id = key:version:deploymentId
        ForayBpmNotifySupport.publishTaskTodo(api,
                ForayBpmNotifySupport.processKeyOfDefinition("foray_procurement:3:dep-1"),
                "proc-2", "task-2", "财务审批", null, "300", "9");

        ArgumentCaptor<ForayNotifyEventCreateReqDTO> captor = ArgumentCaptor.forClass(ForayNotifyEventCreateReqDTO.class);
        verify(api).publishNotifyEvent(captor.capture(), eq(9L));
        ForayNotifyEventCreateReqDTO req = captor.getValue();
        assertEquals("bpm-task:task-2:assigned", req.getEventKey());
        assertEquals(300L, req.getUserId());
        assertEquals("TODO", req.getCategory());
        assertEquals("proc-2", req.getBusinessId());
        assertEquals("待办：财务审批", req.getContent(), "无流程名时不拼括号");
        assertEquals("foray_procurement", ForayBpmNotifySupport.processKeyOfDefinition("foray_procurement:3:dep-1"));
        assertNull(ForayBpmNotifySupport.processKeyOfDefinition(null));
    }

    @Test
    void blankOrNonNumericAssigneeIsSkipped() {
        ForayNotifyEventApi api = mock(ForayNotifyEventApi.class);
        ForayBpmNotifySupport.publishTaskTodo(api, "foray_procurement", "proc-1", "task-1", "审批", null, null, "9");
        ForayBpmNotifySupport.publishTaskTodo(api, "foray_procurement", "proc-1", "task-1", "审批", null, "not-user", "9");
        ForayBpmNotifySupport.publishTaskTodo(null, "foray_procurement", "proc-1", "task-1", "审批", null, "1", "9");
        verify(api, never()).publishNotifyEvent(any(), any());
    }

    @Test
    void runningStatusDoesNotPublishResult() {
        ForayNotifyEventApi api = mock(ForayNotifyEventApi.class);
        ProcessInstance running = instance("foray_procurement", "采购申请审批", "100");
        ForayBpmNotifySupport.publishProcessResult(api, running, BpmProcessInstanceStatusEnum.RUNNING.getStatus(), null);
        ForayBpmNotifySupport.publishProcessResult(api, running, BpmProcessInstanceStatusEnum.CANCEL.getStatus(), null);
        verify(api, never()).publishNotifyEvent(any(), any());
    }

    @Test
    void approvedAndRejectedResultsGoToStarter() {
        ForayNotifyEventApi api = mock(ForayNotifyEventApi.class);
        ProcessInstance instance = instance("foray_procurement", "采购申请审批", "100");

        ForayBpmNotifySupport.publishProcessResult(api, instance, BpmProcessInstanceStatusEnum.APPROVE.getStatus(), null);
        ArgumentCaptor<ForayNotifyEventCreateReqDTO> captor = ArgumentCaptor.forClass(ForayNotifyEventCreateReqDTO.class);
        verify(api).publishNotifyEvent(captor.capture(), eq(9L));
        ForayNotifyEventCreateReqDTO approved = captor.getValue();
        assertEquals("bpm-process:proc-1:approved", approved.getEventKey());
        assertEquals(100L, approved.getUserId());
        assertEquals("REMINDER", approved.getCategory());
        assertEquals("PROCESS_INSTANCE", approved.getBusinessType());
        assertEquals("proc-1", approved.getBusinessId());
        assertEquals("流程已通过：采购申请审批", approved.getContent());

        reset(api);
        ForayBpmNotifySupport.publishProcessResult(api, instance, BpmProcessInstanceStatusEnum.REJECT.getStatus(),
                "金额超出预算");
        verify(api).publishNotifyEvent(captor.capture(), eq(9L));
        ForayNotifyEventCreateReqDTO rejected = captor.getValue();
        assertEquals("bpm-process:proc-1:rejected", rejected.getEventKey());
        assertEquals(100L, rejected.getUserId());
        assertEquals("REMINDER", rejected.getCategory());
        assertTrue(rejected.getContent().contains("流程已驳回：采购申请审批"));
        assertTrue(rejected.getContent().contains("金额超出预算"));

        // 同一实例同一结果重复触发产生同一事件键，由事件箱唯一键去重
        List<String> keys = List.of(approved.getEventKey(), rejected.getEventKey());
        assertEquals(2, keys.stream().distinct().count());
    }


    @Test
    void noContextStillUsesExplicitProcessTenant() {
        // 真实生产路径：TenantContextHolder 未设置（单组织关闭多租户）时，显式流程租户必须原样生效
        cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder.clear();
        ForayNotifyEventApi api = mock(ForayNotifyEventApi.class);
        ProcessInstance running = instance("foray_procurement", "采购申请审批", "100");

        ForayBpmNotifySupport.publishTaskTodo(api, "foray_procurement", "proc-1", "task-1", "审批", null, "200", "9");
        ForayBpmNotifySupport.publishProcessResult(api, running, BpmProcessInstanceStatusEnum.APPROVE.getStatus(), null);

        ArgumentCaptor<ForayNotifyEventCreateReqDTO> captor = ArgumentCaptor.forClass(ForayNotifyEventCreateReqDTO.class);
        verify(api, times(2)).publishNotifyEvent(captor.capture(), eq(9L));
        assertEquals("bpm-task:task-1:assigned", captor.getAllValues().get(0).getEventKey());
        assertEquals("bpm-process:proc-1:approved", captor.getAllValues().get(1).getEventKey());
    }

    @Test
    void noContextAndNoProcessTenantFallsBackToSingleOrgTenant() {
        // 只有流程租户确实为空（null / -1 / 非数字）时才回退单组织默认租户 1，不能空指针
        cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder.clear();
        ForayNotifyEventApi api = mock(ForayNotifyEventApi.class);
        ProcessInstance instance = instance("foray_procurement", "采购申请审批", "100");
        when(instance.getTenantId()).thenReturn(null);

        ForayBpmNotifySupport.publishTaskTodo(api, "foray_procurement", "proc-1", "task-1", "审批", null, "200", null);
        ForayBpmNotifySupport.publishTaskTodo(api, "foray_procurement", "proc-1", "task-1", "审批", null, "200", "-1");
        ForayBpmNotifySupport.publishProcessResult(api, instance, BpmProcessInstanceStatusEnum.APPROVE.getStatus(), null);

        ArgumentCaptor<ForayNotifyEventCreateReqDTO> captor = ArgumentCaptor.forClass(ForayNotifyEventCreateReqDTO.class);
        verify(api, times(3)).publishNotifyEvent(captor.capture(), eq(1L));
    }

    private static ProcessInstance instance(String key, String name, String startUserId) {
        ProcessInstance instance = mock(ProcessInstance.class);
        when(instance.getProcessDefinitionKey()).thenReturn(key);
        when(instance.getName()).thenReturn(name);
        when(instance.getStartUserId()).thenReturn(startUserId);
        when(instance.getId()).thenReturn("proc-1");
        when(instance.getTenantId()).thenReturn("9");
        return instance;
    }

}
