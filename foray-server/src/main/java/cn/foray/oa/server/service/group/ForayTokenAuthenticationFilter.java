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
        TenantContextHolder.setIgnore(false);
        try {
            // 本过滤器排在 yudao TokenAuthenticationFilter 之后，跑到这里用户已认证完，
            // SecurityContext 里已是真正的登录用户——必须在 doFilter 之前把租户校正成
            // LoginUser#getTenantId，业务 SQL（写在 chain 里）才会命中该系统表数据。
            // 原先把这行放在 finally 里，等 chain 返回后才改，对本次请求完全不生效（且
            // 紧接着就被 clear() 抹掉），等于白写；单租户下被「默认租户==所有用户租户」掩盖。
            LoginUser loginUser = SecurityFrameworkUtils.getLoginUser();
            if (loginUser != null && loginUser.getTenantId() != null) {
                TenantContextHolder.setTenantId(loginUser.getTenantId());
            } else if (previous == null) {
                TenantContextHolder.setTenantId(DEFAULT_TENANT_ID);
            }
            chain.doFilter(request, response);
        } finally {
            TenantContextHolder.clear();
            TenantContextHolder.setTenantId(previous);
        }
    }

}
