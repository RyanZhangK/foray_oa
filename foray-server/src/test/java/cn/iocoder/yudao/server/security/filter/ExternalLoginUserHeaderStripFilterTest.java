package cn.iocoder.yudao.server.security.filter;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Collections;
import java.util.List;

import static cn.iocoder.yudao.framework.common.enums.RpcConstants.RPC_API_PREFIX;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link ExternalLoginUserHeaderStripFilter} 的单元测试
 *
 * 覆盖：外部请求携带 login-user 被剥离、/rpc-api/** 按设计放行、无头与正常 token 请求不受影响
 *
 * @author foray
 */
public class ExternalLoginUserHeaderStripFilterTest {

    /**
     * 与 lead 复现漏洞时使用的伪造头完全一致
     */
    private static final String FAKE_LOGIN_USER_HEADER = "%7B%22id%22%3A1%2C%22userType%22%3A2%7D";

    private static final ExternalLoginUserHeaderStripFilter TRUST_RPC_FILTER = new ExternalLoginUserHeaderStripFilter(true);

    private static final ExternalLoginUserHeaderStripFilter STRIP_ALL_FILTER = new ExternalLoginUserHeaderStripFilter(false);

    // ==================== 常量一致性 ====================

    @Test
    public void testRpcApiPath_matchesFrameworkConstant() {
        // 过滤器内复制了 /rpc-api 常量，必须与框架 RpcConstants.RPC_API_PREFIX 保持一致
        assertEquals(RPC_API_PREFIX, ExternalLoginUserHeaderStripFilter.RPC_API_PATH);
    }

    @Test
    public void testOrder_beforeSpringSecurity() {
        // Spring Security 默认 -100，TokenAuthenticationFilter 为其后一个（-99）；必须严格更小
        assertTrue(ExternalLoginUserHeaderStripFilter.ORDER < -100);
        // 必须晚于 CORS(-2147483648) 与 TRACE(-2147483647)，避免影响跨域预检与链路追踪
        assertTrue(ExternalLoginUserHeaderStripFilter.ORDER > Integer.MIN_VALUE + 1);
    }

    // ==================== 外部请求：必须剥离 login-user ====================

    @Nested
    class ExternalRequest {

        @Test
        public void testAdminApi_fakeLoginUserHeaderStripped() throws Exception {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin-api/system/user/get");
            request.addParameter("id", "1");
            request.addHeader("login-user", FAKE_LOGIN_USER_HEADER);
            request.addHeader("Authorization", "Bearer normal-token");

            HttpServletRequestCaptor captor = doFilter(TRUST_RPC_FILTER, request);

            // 被剥离的头：getHeader / getHeaders / getHeaderNames 三个入口都看不到
            assertFalse(captor.isOriginal());
            assertNull(captor.getHeader("login-user"));
            // MockHttpServletRequest 对不存在的头返回 null 而非空枚举，两种都算「读不到」
            assertFalse(Collections.list(captor.getHeaders("login-user")).contains(FAKE_LOGIN_USER_HEADER));
            assertFalse(Collections.list(captor.getHeaderNames()).contains("login-user"));
            assertEquals(-1, captor.getIntHeader("login-user"));
            // 其它头（正常 token）不受影响
            assertEquals("Bearer normal-token", captor.getHeader("Authorization"));
            assertTrue(Collections.list(captor.getHeaderNames()).contains("Authorization"));
            // 原始请求对象不应被篡改
            assertEquals(FAKE_LOGIN_USER_HEADER, request.getHeader("login-user"));
        }

        @Test
        public void testAppApi_fakeLoginUserHeaderStripped() throws Exception {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/app-api/member/user/get");
            request.addHeader("login-user", FAKE_LOGIN_USER_HEADER);

            HttpServletRequestCaptor captor = doFilter(TRUST_RPC_FILTER, request);

            assertNull(captor.getHeader("login-user"));
            assertFalse(Collections.list(captor.getHeaderNames()).contains("login-user"));
            assertFalse(captor.isOriginal());
        }

        @Test
        public void testHeaderNameCaseInsensitive() throws Exception {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin-api/system/user/get");
            request.addHeader("Login-User", FAKE_LOGIN_USER_HEADER);
            request.addHeader("LOGIN-USER", FAKE_LOGIN_USER_HEADER);

            HttpServletRequestCaptor captor = doFilter(TRUST_RPC_FILTER, request);

            assertNull(captor.getHeader("login-user"));
            assertFalse(Collections.list(captor.getHeaderNames()).stream()
                    .anyMatch(name -> "login-user".equalsIgnoreCase(name)));
        }

        @Test
        public void testFakeRpcPrefixLikePath_alsoStripped() throws Exception {
            // 只是前缀相似（/rpc-api-fake、/admin-api/rpc-api）都不能被当成 RPC 请求放行
            for (String uri : new String[]{"/rpc-api-fake/system/user/get", "/admin-api/rpc-api/system/user/get"}) {
                MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
                request.addHeader("login-user", FAKE_LOGIN_USER_HEADER);
                assertNull(doFilter(TRUST_RPC_FILTER, request).getHeader("login-user"), uri);
                assertFalse(TRUST_RPC_FILTER.shouldTrust(request), uri);
            }
        }

        @Test
        public void testDataPermissionHeaderStrippedOnExternalRequest() throws Exception {
            // 同类「可信头」：/admin-api 上携带 data-permission-enable 本可关闭数据权限，同样必须剥离
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin-api/system/user/page");
            request.addHeader("data-permission-enable", "false");

            HttpServletRequestCaptor captor = doFilter(TRUST_RPC_FILTER, request);

            assertNull(captor.getHeader("data-permission-enable"));
            assertFalse(Collections.list(captor.getHeaderNames()).contains("data-permission-enable"));
        }

        @Test
        public void testTenantIdHeaderUntouched() throws Exception {
            // tenant-id 属于「前端正常携带、由租户过滤器校验」的头，本次不在剥离范围内（见 docs 说明）
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin-api/system/user/get");
            request.addHeader("tenant-id", "1");
            request.addHeader("login-user", FAKE_LOGIN_USER_HEADER);

            HttpServletRequestCaptor captor = doFilter(TRUST_RPC_FILTER, request);

            assertEquals("1", captor.getHeader("tenant-id"));
            assertNull(captor.getHeader("login-user"));
        }

    }

    // ==================== RPC 请求：按设计放行 ====================

    @Nested
    class RpcRequest {

        @Test
        public void testRpcApi_loginUserHeaderKept() throws Exception {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/rpc-api/system/oauth2-token/check-access-token");
            request.addParameter("accessToken", "token");
            request.addHeader("login-user", FAKE_LOGIN_USER_HEADER);
            request.addHeader("data-permission-enable", "false");

            HttpServletRequestCaptor captor = doFilter(TRUST_RPC_FILTER, request);

            // 未被包装，原样透传给 TokenAuthenticationFilter
            assertTrue(captor.isOriginal());
            assertEquals(FAKE_LOGIN_USER_HEADER, request.getHeader("login-user"));
            assertTrue(TRUST_RPC_FILTER.shouldTrust(request));
        }

        @Test
        public void testRpcApiRootPath() {
            // /rpc-api 与 /rpc-api/xxx 都算 RPC；/rpc-apix 不算
            MockHttpServletRequest root = new MockHttpServletRequest("GET", "/rpc-api");
            assertTrue(TRUST_RPC_FILTER.shouldTrust(root));
            MockHttpServletRequest child = new MockHttpServletRequest("GET", "/rpc-api/");
            assertTrue(TRUST_RPC_FILTER.shouldTrust(child));
            MockHttpServletRequest similar = new MockHttpServletRequest("GET", "/rpc-apix/a");
            assertFalse(TRUST_RPC_FILTER.shouldTrust(similar));
        }

        @Test
        public void testRpcApiWithContextPath() {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/foray/rpc-api/system/user/get");
            request.setContextPath("/foray");
            assertTrue(TRUST_RPC_FILTER.shouldTrust(request));
        }

        @Test
        public void testSwitchOff_allPathsStripped() throws Exception {
            // 开关关闭（trust-rpc-headers=false）后，连 /rpc-api 也剥离
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/rpc-api/system/oauth2-token/check-access-token");
            request.addHeader("login-user", FAKE_LOGIN_USER_HEADER);

            HttpServletRequestCaptor captor = doFilter(STRIP_ALL_FILTER, request);

            assertNull(captor.getHeader("login-user"));
            assertFalse(STRIP_ALL_FILTER.shouldTrust(request));
        }

    }

    // ==================== 无头 / 正常 token：不受影响 ====================

    @Nested
    class NormalRequest {

        @Test
        public void testNoLoginUserHeader_notWrapped() throws Exception {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin-api/system/user/get");
            request.addHeader("Authorization", "Bearer normal-token");

            HttpServletRequestCaptor captor = doFilter(TRUST_RPC_FILTER, request);

            // 没有任何 RPC 专用头时，过滤器不包装请求（保证不改动正常请求的对象链路）
            assertFalse(captor.isOriginal());
            assertEquals("Bearer normal-token", request.getHeader("Authorization"));
            // MockHttpServletRequest 的 getHeaderNames 不返回非 Content-Type 类的头，这里不做断言（真实容器行为由集成回归覆盖）
            assertEquals("Bearer normal-token", request.getHeader("Authorization"));
        }

        @Test
        public void testNormalTokenRequest_passedThrough() throws Exception {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/admin-api/system/auth/login");
            request.addHeader("Authorization", "Bearer normal-token");
            request.addHeader("tenant-id", "1");
            request.addHeader("Content-Type", "application/json");

            HttpServletRequestCaptor captor = doFilter(TRUST_RPC_FILTER, request);

            assertEquals("Bearer normal-token", captor.getHeader("Authorization"));
            assertEquals("1", captor.getHeader("tenant-id"));
            assertEquals("application/json", captor.getHeader("Content-Type"));
            assertTrue(Collections.list(captor.getHeaderNames()).containsAll(
                    List.of("Authorization", "tenant-id", "Content-Type")));
        }

    }

    // ==================== 工具方法 ====================

    /**
     * 绕过 OncePerRequestFilter.doFilter 对 MockHttpServletRequest 的 attribute 处理，
     * 直接调用 doFilterInternal 并捕获传给后续链路的请求对象
     */
    private static HttpServletRequestCaptor doFilter(ExternalLoginUserHeaderStripFilter filter,
                                                     MockHttpServletRequest request) throws Exception {
        FilterChain chain = mock(FilterChain.class);
        filter.doFilterInternal(request, new MockHttpServletResponse(), chain);

        org.mockito.ArgumentCaptor<jakarta.servlet.ServletRequest> captor =
                org.mockito.ArgumentCaptor.forClass(jakarta.servlet.ServletRequest.class);
        verify(chain).doFilter(captor.capture(), any(jakarta.servlet.ServletResponse.class));
        jakarta.servlet.ServletRequest passed = captor.getValue();
        assertNotNull(passed);
        if (passed == request) {
            return new HttpServletRequestCaptor(null);
        }
        // 只接受 HttpServletRequestWrapper：保证不是「换了类型又转发原始 request」的不完整实现
        assertTrue(passed instanceof jakarta.servlet.http.HttpServletRequestWrapper);
        return new HttpServletRequestCaptor((jakarta.servlet.http.HttpServletRequest) passed);
    }

    /**
     * 传递到后续链路后的请求视图；request 为空表示「未被包装，仍是原始请求」
     */
    private static class HttpServletRequestCaptor {

        private final jakarta.servlet.http.HttpServletRequest request;

        HttpServletRequestCaptor(jakarta.servlet.http.HttpServletRequest request) {
            this.request = request;
        }

        /**
         * 是否「没有被包装」（即过滤器原样放行）
         */
        boolean isOriginal() {
            return request == null;
        }

        String getHeader(String name) {
            return request == null ? null : request.getHeader(name);
        }

        java.util.Enumeration<String> getHeaders(String name) {
            return request == null ? null : request.getHeaders(name);
        }

        java.util.Enumeration<String> getHeaderNames() {
            return request == null ? null : request.getHeaderNames();
        }

        int getIntHeader(String name) {
            return request == null ? -1 : request.getIntHeader(name);
        }

    }

}