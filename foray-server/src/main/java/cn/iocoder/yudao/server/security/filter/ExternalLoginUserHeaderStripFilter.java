package cn.iocoder.yudao.server.security.filter;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 剥离外部请求携带的 {@code login-user} 请求头，阻断「伪造网关透传身份」的鉴权绕过。
 *
 * <p><b>背景</b>：{@code TokenAuthenticationFilter} 的第一条分支是「不带任何签名校验地」把
 * {@code login-user} 头 URLDecode + JSON 反序列化成 {@code LoginUser} 放进 SecurityContext。
 * 该设计是为 Spring Cloud 网关透传准备的；Foray 是单体部署（foray-server:48080，前面没有网关），
 * 于是任何外部请求只要自带该头，就能冒充任意用户。
 *
 * <p><b>为什么不能简单全局剥离</b>：yudao 的 RPC 约定里，被调方依赖该头获得调用者身份
 * （数据权限、sys_api_access_log 的 creator/updater 等），而单体里 RPC 仍有合法的 HTTP 来源——
 * {@code -api} 模块里的 Feign 接口（{@code @FeignClient(name = "system-server")} 等）在没有服务发现时
 * 由 feign 直连（服务发现已关闭，按名字寻址）打到本进程的 {@code /rpc-api/**}。因此本过滤器只信任
 * {@code /rpc-api/**} 上的该头，其余一切路径（/admin-api、/app-api、静态资源等）都把该头剥干净。
 *
 * <p><b>剥离方式</b>：用包装后的 {@link HttpServletRequest} 覆盖 {@code getHeader}/{@code getHeaders}/{@code getHeaderNames}，
 * 不依赖容器的 header 过滤配置。除 {@code login-user} 外，RPC 专用头 {@code data-permission-enable}
 * （见 {@code DataPermissionRequestInterceptor}，同样无签名）也一并在非 RPC 路径剥掉：框架自带的
 * {@code DataPermissionRpcWebFilter} 虽然已经只在 /rpc-api 生效，但这一层是纵深防御，避免将来有人改窄它的判断。
 *
 * <p><b>残余风险</b>：{@code /rpc-api/**} 本身没有额外鉴权，攻击者直接请求该前缀并自带 {@code login-user} 仍可伪造身份，
 * 详见 {@code docs/dev/login-user-fix.md}；后续对策为内网来源校验或 API 签名。
 *
 * @author foray
 */
@Slf4j
public class ExternalLoginUserHeaderStripFilter extends OncePerRequestFilter {

    /**
     * 过滤器顺序：必须早于 Spring Security（默认 -100）与其内部的 TokenAuthenticationFilter（-99），
     * 否则 TokenAuthenticationFilter 会先读到伪造的头。
     *
     * <p>取 {@code Integer.MIN_VALUE + 10}：晚于 CORS(-2147483648) 与 TRACE(-2147483647)，让跨域预检、链路追踪照常工作；
     * 同时早于本工程所有其它自定义过滤器（最早的 REQUEST_BODY_CACHE_FILTER 是 MIN_VALUE + 500）。
     */
    public static final int ORDER = Integer.MIN_VALUE + 10;

    /**
     * RPC 请求前缀，与 {@code RpcConstants.RPC_API_PREFIX} 取值一致（此处复制常量避免 server 侧依赖细节变化，
     * 由单测保证两者一致）
     */
    public static final String RPC_API_PATH = "/rpc-api";

    /**
     * 仅在这些请求头上放行：它们的唯一合法来源是本进程内的 Feign 调用
     */
    public static final Set<String> RPC_ONLY_HEADERS = Collections.unmodifiableSet(new LinkedHashSet<>(
            Arrays.asList("login-user", "data-permission-enable")));

    /**
     * 是否仅对 /rpc-api/** 原样放行；关闭后所有路径都剥离（见 docs/dev/login-user-fix.md 的开关说明）
     */
    private final boolean trustRpcHeaders;

    public ExternalLoginUserHeaderStripFilter(boolean trustRpcHeaders) {
        this.trustRpcHeaders = trustRpcHeaders;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (shouldTrust(request)) {
            chain.doFilter(request, response);
            return;
        }
        if (log.isInfoEnabled()) {
            String stripped = describeStrippedHeaders(request);
            if (stripped != null) {
                log.info("[doFilterInternal][URI({}) 来自外部请求，已剥离伪造的请求头 {}]", request.getRequestURI(), stripped);
            }
        }
        chain.doFilter(new StripRpcOnlyHeadersRequestWrapper(request), response);
    }

    /**
     * 是否为「可信边界内」的 RPC 请求：用去掉 contextPath 后的路径做严格前缀判断，
     * {@code /rpc-api-fake/**}、{@code /admin-api/rpc-api/**} 之类相似路径都不算
     */
    public boolean shouldTrust(HttpServletRequest request) {
        if (!trustRpcHeaders) {
            return false;
        }
        String path = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath)) {
            path = path.substring(contextPath.length());
        }
        return RPC_API_PATH.equals(path) || path.startsWith(RPC_API_PATH + "/");
    }

    /**
     * 剥掉 {@link #RPC_ONLY_HEADERS} 的请求包装：所有读 header 的入口（包括 Spring Security、框架工具类、日志）都看不到它们
     */
    static class StripRpcOnlyHeadersRequestWrapper extends HttpServletRequestWrapper {

        StripRpcOnlyHeadersRequestWrapper(HttpServletRequest request) {
            super(request);
        }

        @Override
        public String getHeader(String name) {
            return isStripped(name) ? null : super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            return isStripped(name) ? Collections.emptyEnumeration() : super.getHeaders(name);
        }

        @Override
        public Enumeration<String> getHeaderNames() {
            Set<String> names = new LinkedHashSet<>();
            Enumeration<String> origin = super.getHeaderNames();
            if (origin != null) {
                while (origin.hasMoreElements()) {
                    String name = origin.nextElement();
                    if (!isStripped(name)) {
                        names.add(name);
                    }
                }
            }
            return Collections.enumeration(names);
        }

        @Override
        public int getIntHeader(String name) {
            String value = getHeader(name);
            return value == null ? -1 : Integer.parseInt(value);
        }

        private static boolean isStripped(String name) {
            return name != null && RPC_ONLY_HEADERS.contains(name.toLowerCase(Locale.ROOT));
        }
    }

    /**
     * 返回本次请求实际被剥掉的头名（不存在时返回 null），仅用于日志
     */
    static String describeStrippedHeaders(HttpServletRequest request) {
        Set<String> stripped = new LinkedHashSet<>();
        for (String name : RPC_ONLY_HEADERS) {
            if (request.getHeader(name) != null) {
                stripped.add(name);
            }
        }
        return stripped.isEmpty() ? null : stripped.toString();
    }

}