package cn.foray.oa.server.framework.tenant;

import cn.iocoder.yudao.framework.common.enums.WebFilterOrderEnum;
import cn.iocoder.yudao.framework.common.exception.enums.GlobalErrorCodeConstants;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.util.servlet.ServletUtils;
import cn.iocoder.yudao.framework.tenant.config.TenantProperties;
import cn.iocoder.yudao.framework.tenant.config.YudaoTenantAutoConfiguration;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.security.core.LoginUser;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.web.TenantContextWebFilter;
import cn.iocoder.yudao.framework.web.config.WebProperties;
import cn.iocoder.yudao.framework.web.core.filter.ApiRequestFilter;
import jakarta.annotation.Resource;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.util.AntPathMatcher;

import java.io.IOException;
import java.util.Objects;

/**
 * Foray 单体对 yudao 租户框架的两处覆盖。
 *
 * <p>背景见 {@code application.yaml} 的 {@code yudao.tenant} 段：系统表必须走租户
 * （否则 tenant_id 恒为 0），而 foray_* 业务表不带 tenant_id（走 ignore-tables）。
 * 这两件事能共存，但要压掉官方两个过滤器各一半行为：
 *
 * <ol>
 *   <li><b>TenantContextWebFilter</b>：它只从请求头读租户，读完在 finally 里无条件
 *       {@code TenantContextHolder.clear()}。foray 端点用固定租户（不信任前端传的头），
 *       而且 TokenAuthenticationFilter 排在它后面、要先从上下文读租户才能把用户查出来，
 *       所以这里换成 Foray 版：命中 foray 前缀时不碰上下文也不清理，其余路径行为与官方一致。</li>
 *   <li><b>TenantSecurityWebFilter</b>：它会因为「请求没带租户头」直接 400、
 *       因为「头里租户 ≠ 登录用户租户」直接 403。foray 端点的租户只由服务端决定，
 *       这两个判断对外部客户端只会变成噪音报错。这里换成只做 doFilter 的放行版，
 *       并把 {@code TenantProperties#coreServiceEnable=false} 用上，跳过租户合法性回查
 *       （单战队单租户，回查只会多一次 RPC）。</li>
 * </ol>
 *
 * <p>实现方式是「同名 Bean 覆盖」：本类 {@code @AutoConfiguration} 排在
 * {@link YudaoTenantAutoConfiguration} 之前，容器里已有同名 bean 时官方那份被跳过；
 * {@code spring.main.allow-bean-definition-overriding=true} 让覆盖不报错。
 * 这样官方自动配置里其余的 Bean（拦截器、切面、缓存管理器）一个都不动。
 */
@Slf4j
@AutoConfiguration(before = YudaoTenantAutoConfiguration.class)
@ConditionalOnProperty(prefix = "yudao.tenant", value = "enable", matchIfMissing = true)
public class ForayTenantAutoConfiguration {

    /** foray 自己所有端点的公共前缀。 */
    public static final String FORAY_API_PREFIX = "/admin-api/foray/";

    @Resource
    private TenantProperties tenantProperties;

    @Bean
    public FilterRegistrationBean<TenantContextWebFilter> tenantContextWebFilter() {
        FilterRegistrationBean<TenantContextWebFilter> registration = new FilterRegistrationBean<>();
        registration.setFilter(new TenantContextWebFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                            FilterChain chain) throws ServletException, IOException {
                if (request.getRequestURI().startsWith(FORAY_API_PREFIX)) {
                    // 租户由 ForayTokenAuthenticationFilter 按登录用户落定，这里既不复位也不清理
                    chain.doFilter(request, response);
                    return;
                }
                super.doFilterInternal(request, response, chain);
            }
        });
        registration.setOrder(WebFilterOrderEnum.TENANT_CONTEXT_FILTER);
        log.info("[foray-tenant] 租户上下文过滤器已覆盖：{}** 走服务端固定租户", FORAY_API_PREFIX);
        return registration;
    }

    @Bean
    public FilterRegistrationBean<TenantSecurityWebFilter> tenantSecurityWebFilter(
            WebProperties webProperties) {
        FilterRegistrationBean<TenantSecurityWebFilter> registration = new FilterRegistrationBean<>();
        registration.setFilter(new TenantSecurityWebFilter(webProperties, tenantProperties));
        registration.setOrder(WebFilterOrderEnum.TENANT_SECURITY_FILTER);
        return registration;
    }

    /**
     * 只保留「登录用户 vs 请求租户不能对不上」这一条，其余规则对 foray 端点全是噪音。
     *
     * <p>被压掉的三条官方规则，以及为什么：
     * <ul>
     *   <li>「未带租户编号就 400」——foray 端点根本不读租户头，前端不该被迫传；</li>
     *   <li>「头里租户 ≠ 用户租户就 403」——同理，头不可信，租户只由服务端定；</li>
     *   <li>「RPC 回查租户是否被禁用/到期」——单战队单租户，回查等于每次请求多一跳，
     *       已用 {@code yudao.tenant.core-service-enable=false} 关掉；
     *       要恢复多租户治理，把配置和本类一起改回去即可。</li>
     * </ul>
     */
    static class TenantSecurityWebFilter extends ApiRequestFilter {

        private static final AntPathMatcher PATH_MATCHER = new AntPathMatcher();

        private final TenantProperties tenantProperties;

        TenantSecurityWebFilter(WebProperties webProperties, TenantProperties tenantProperties) {
            super(webProperties);
            this.tenantProperties = tenantProperties;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            String uri = request.getRequestURI().substring(request.getContextPath().length());
            if (uri.startsWith(FORAY_API_PREFIX)) {
                chain.doFilter(request, response);
                return;
            }
            Long tenantId = TenantContextHolder.getTenantId();
            LoginUser user = SecurityFrameworkUtils.getLoginUser();
            if (user != null) {
                if (tenantId == null) {
                    TenantContextHolder.setTenantId(user.getTenantId());
                } else if (!Objects.equals(user.getTenantId(), tenantId)) {
                    log.error("[doFilterInternal][租户({}) 用户({}) 越权访问租户({}) URL({})]",
                            user.getTenantId(), user.getId(), tenantId, uri);
                    ServletUtils.writeJSON(response, CommonResult.error(GlobalErrorCodeConstants.FORBIDDEN.getCode(),
                            "您无权访问该租户的数据"));
                    return;
                }
            }
            if (isIgnoreUrl(uri)) {
                if (TenantContextHolder.getTenantId() == null) {
                    TenantContextHolder.setIgnore(true);
                }
            } else if (TenantContextHolder.getTenantId() == null) {
                log.error("[doFilterInternal][URL({}) 未传递租户编号]", uri);
                ServletUtils.writeJSON(response, CommonResult.error(GlobalErrorCodeConstants.BAD_REQUEST.getCode(),
                        "请求的租户标识未传递，请进行排查"));
                return;
            }
            chain.doFilter(request, response);
        }

        private boolean isIgnoreUrl(String uri) {
            for (String pattern : tenantProperties.getIgnoreUrls()) {
                if (pattern.equals(uri) || PATH_MATCHER.match(pattern, uri)) {
                    return true;
                }
            }
            return false;
        }
    }

}
