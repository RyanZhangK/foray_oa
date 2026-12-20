package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.framework.security.core.service.SecurityFrameworkService;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmProcessInstanceCopyMapper;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils;
import org.flowable.engine.HistoryService;
import org.flowable.engine.history.HistoricProcessInstance;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class BpmInstanceAccessTest {
    @Test
    void requiresTenantBeforeManagerOrParticipation() {
        var history = mock(HistoryService.class, RETURNS_DEEP_STUBS);
        var taskQuery = mock(org.flowable.task.api.history.HistoricTaskInstanceQuery.class, RETURNS_SELF);
        when(history.createHistoricTaskInstanceQuery()).thenReturn(taskQuery);
        var permissions = mock(SecurityFrameworkService.class);
        var copies = mock(BpmProcessInstanceCopyMapper.class);
        var access = new BpmInstanceAccess(permissions, history, copies);
        try (var auth = mockStatic(SecurityFrameworkUtils.class); var tenant = mockStatic(FlowableUtils.class)) {
            auth.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(8L);
            tenant.when(FlowableUtils::getTenantId).thenReturn("2");
            var query = history.createHistoricProcessInstanceQuery().processInstanceId("i").processInstanceTenantId("2");
            when(query.singleResult()).thenReturn(null);
            assertFalse(access.canRead("i"));
            verifyNoInteractions(permissions, copies);
            var instance = mock(HistoricProcessInstance.class);
            when(query.singleResult()).thenReturn(instance);
            when(instance.getStartUserId()).thenReturn("7");
            assertFalse(access.canRead("i"));
            when(copies.exists(any())).thenReturn(true);
            assertTrue(access.canRead("i"));
            when(copies.exists(any())).thenReturn(false);
            when(permissions.hasPermission("bpm:process-instance:manager-query")).thenReturn(true);
            assertTrue(access.canRead("i"));
        }
    }
}
