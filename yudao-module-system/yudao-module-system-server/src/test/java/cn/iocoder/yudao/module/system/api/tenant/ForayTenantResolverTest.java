package cn.iocoder.yudao.module.system.api.tenant;

import cn.iocoder.yudao.framework.security.core.LoginUser;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mockStatic;

/**
 * t19 租户解析优先级：显式实体租户 → 登录用户/会话租户 → 当前上下文 → 单组织默认 1
 */
class ForayTenantResolverTest {

    @BeforeEach
    @AfterEach
    void clear() {
        TenantContextHolder.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void explicitTenantWinsOverLoginAndContext() {
        LoginUser loginUser = loginUser(7L, 7L);
        try (MockedStatic<SecurityFrameworkUtils> auth = mockStatic(SecurityFrameworkUtils.class)) {
            auth.when(SecurityFrameworkUtils::getLoginUser).thenReturn(loginUser);
            TenantContextHolder.setTenantId(5L);
            assertEquals(9L, ForayTenantResolver.resolve("9"));
            assertEquals(9L, ForayTenantResolver.resolve(" 9 "));
        }
    }

    @Test
    void blankOrInvalidExplicitTenantFallsBackToLoginUserTenant() {
        LoginUser loginUser = loginUser(7L, 7L);
        try (MockedStatic<SecurityFrameworkUtils> auth = mockStatic(SecurityFrameworkUtils.class)) {
            auth.when(SecurityFrameworkUtils::getLoginUser).thenReturn(loginUser);
            TenantContextHolder.setTenantId(5L);
            // HTTP 会话租户优先于上下文；Flowable 的 null / -1 / 非数字都视为未指定
            assertEquals(7L, ForayTenantResolver.resolve(null));
            assertEquals(7L, ForayTenantResolver.resolve("-1"));
            assertEquals(7L, ForayTenantResolver.resolve("0"));
            assertEquals(7L, ForayTenantResolver.resolve("not-a-number"));
        }
    }

    @Test
    void contextTenantUsedWhenNoExplicitAndNoLoginUser() {
        TenantContextHolder.setTenantId(5L);
        assertEquals(5L, ForayTenantResolver.resolve());
        assertEquals(5L, ForayTenantResolver.resolve(null));
    }

    @Test
    void noContextAndNoLoginUserFallsBackToSingleOrgTenant() {
        // 生产单组织部署关闭多租户（无 TenantContextHolder、无登录会话）时，不再空指针
        assertEquals(1L, ForayTenantResolver.resolve());
        assertEquals(1L, ForayTenantResolver.resolve("-1"));
    }

    private static LoginUser loginUser(Long userId, Long tenantId) {
        LoginUser loginUser = new LoginUser();
        loginUser.setId(userId);
        loginUser.setTenantId(tenantId);
        return loginUser;
    }

}
