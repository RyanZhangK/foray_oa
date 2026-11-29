package cn.foray.oa.server.service.group;

import cn.foray.oa.server.framework.tenant.ForayTenantAutoConfiguration;
import cn.iocoder.yudao.framework.security.core.LoginUser;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.security.core.filter.TokenAuthenticationFilter;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 在 yudao 的 token 过滤器之后，用登录用户自己的租户覆盖 foray 端点的租户上下文。
 *
 * <p>为什么需要一次覆盖：{@code TokenAuthenticationFilter} 本身要按「请求租户」去查
 * token 与用户，所以它跑之前上下文里必须有租户——foray 端点不信任前端传的租户头，
 * 默认落在 {@link #DEFAULT_TENANT_ID}。等用户认证出来之后，真正该用的租户是
 * {@code LoginUser#getTenantId}（将来接入更多战队时，这里就是唯一的切换点），
 * 因此在它之后把上下文校正一次，业务 SQL 才能命中该用户的系统表数据。
 *
 * <p>只对本工程自己的 {@link ForayTenantAutoConfiguration#FORAY_API_PREFIX} 前缀生效，
 * 其余路径完全交给 yudao 原逻辑，不改变系统接口行为。
 */
@Component
public class ForayTokenAuthenticationFilter extends OncePerRequestFilter {

    /** 未认证时 foray 端点使用的兜底租户，与 yudao 官方 SQL 的默认租户一致。 */
    public static final Long DEFAULT_TENANT_ID = 1L;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        if (!request.getRequestURI().startsWith(ForayTenantAutoConfiguration.FORAY_API_PREFIX)) {
            chain.doFilter(request, response);
            return;
        }
        Long previous = TenantContextHolder.getTenantId();
        if (previous == null) {
            TenantContextHolder.setTenantId(DEFAULT_TENANT_ID);
        }
        TenantContextHolder.setIgnore(false);
        try {
            chain.doFilter(request, response);
        } finally {
            // 认证完成后再读一次：此时 SecurityContext 里已经是真正的登录用户。
            // 用 SecurityFrameworkUtils 而不是直接摸 SecurityContextHolder——yudao 的
            // TokenAuthenticationFilter 会把上下文放进它自己的 holder 里，两者不完全等价。
            LoginUser loginUser = SecurityFrameworkUtils.getLoginUser();
            if (loginUser != null && loginUser.getTenantId() != null) {
                TenantContextHolder.setTenantId(loginUser.getTenantId());
            }
            TenantContextHolder.clear();
            TenantContextHolder.setTenantId(previous);
        }
    }

}
