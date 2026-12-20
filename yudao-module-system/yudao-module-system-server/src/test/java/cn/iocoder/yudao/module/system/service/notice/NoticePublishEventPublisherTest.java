package cn.iocoder.yudao.module.system.service.notice;

import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.system.service.notify.ForayNotifyEventService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class NoticePublishEventPublisherTest {

    @Test
    void booleanArchivedPolicySkipsRegistrationAndDelivery() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ForayNotifyEventService service = mock(ForayNotifyEventService.class);
        NoticePublishEventPublisher publisher = new NoticePublishEventPublisher();
        org.springframework.test.util.ReflectionTestUtils.setField(publisher, "db", jdbc);
        org.springframework.test.util.ReflectionTestUtils.setField(publisher, "forayNotifyEventService", service);
        TenantContextHolder.setTenantId(9L);
        try {
            when(jdbc.queryForList(contains("oa_notice_policy"), eq(9L), eq(5L)))
                    .thenReturn(List.of(Map.of("archived", true)));
            when(jdbc.queryForList(contains("system_users"), eq(Long.class), eq(9L), eq(0)))
                    .thenReturn(List.of(7L));
            publisher.publishIfNeeded(5L, "已归档公告", 0);
            verifyNoInteractions(service);
        } finally {
            TenantContextHolder.clear();
        }
    }
}
