package cn.iocoder.yudao.module.system.controller.admin.notice;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.security.core.LoginUser;
import cn.iocoder.yudao.framework.security.core.service.SecurityFrameworkService;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.system.controller.admin.notice.vo.NoticeSaveReqVO;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NoticeAudienceTest {
    @Test
    void disabledUserAndUnownedFilesAreRejected() {
        var jdbc = mock(JdbcTemplate.class);
        var audience = new NoticeAudience(jdbc, mock(SecurityFrameworkService.class));
        try (var auth = mockStatic(SecurityFrameworkUtils.class)) {
            // HTTP 入口：租户从登录用户会话（LoginUser.tenantId）解析，不依赖 TenantContextHolder
            LoginUser loginUser = new LoginUser();
            loginUser.setId(6L);
            loginUser.setTenantId(9L);
            auth.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(6L);
            auth.when(SecurityFrameworkUtils::getLoginUser).thenReturn(loginUser);
            when(jdbc.queryForObject(contains("system_users"),eq(Long.class),eq(9L),eq(6L))).thenReturn(0L);
            assertThrows(ServiceException.class, () -> audience.get(42L));
            var req = new NoticeSaveReqVO().setFileIds(new ArrayList<>(List.of(4L)));
            assertThrows(ServiceException.class, () -> audience.save(42L, req));
            verify(jdbc).update(contains("owner_id=? AND notice_id IS NULL"),eq(42L),eq(9L),eq(4L),eq(6L));
            verify(jdbc).update(contains("UPDATE system_notice SET tenant_id=?"),eq(9L),eq(42L));
        }
    }

    @Test
    void publishAtChangeReschedulesPendingAndFailedEvents() {
        var jdbc = mock(JdbcTemplate.class);
        var audience = new NoticeAudience(jdbc, mock(SecurityFrameworkService.class));
        try (var auth = mockStatic(SecurityFrameworkUtils.class)) {
            LoginUser loginUser = new LoginUser();
            loginUser.setId(6L);
            loginUser.setTenantId(9L);
            auth.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(6L);
            auth.when(SecurityFrameworkUtils::getLoginUser).thenReturn(loginUser);
            var req = new NoticeSaveReqVO();
            req.setPublishAt(LocalDateTime.of(2030, 1, 2, 3, 4));
            audience.save(42L, req);
            verify(jdbc).update(startsWith("UPDATE foray_notify_event SET next_retry_at=?"),
                    eq(req.getPublishAt()), any(LocalDateTime.class), eq(9L), eq("42"));
        }
    }
}
