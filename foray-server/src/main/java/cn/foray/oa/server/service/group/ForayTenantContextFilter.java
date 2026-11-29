package cn.foray.oa.server.service.group;

import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

/**
 * 在 foray 自己的端点上前置租户上下文。
 *
 * <p>背景（实测坑，2026-11-29）：
 * 本工程 {@code yudao.tenant.enable=false}（stage0 对照表里 foray_* 业务表不带 tenant_id），
 * 但 yudao 的<b>系统表</b>（system_dept / system_post / system_users）仍然是 TenantBaseDO，
 * 插入时 tenant_id 取自 {@link TenantContextHolder}，而 {@code TenantContextFilter} 被整体关掉，
 * 于是上下文恒为 null → 写入落到 tenant_id=0，与 admin（tenant_id=1）互相看不见。
 *
 * <p>为什么不干脆把 {@code yudao.tenant.enable} 打开：
 * 打开会让所有 SQL 追加 tenant_id 条件，foray_* 业务表没有这一列，会直接报 Unknown column；
 * 关着又拿不到上下文。两个极端都不对，所以只补「上下文」这一半：为 foray 自己的请求
 * 设上固定租户，其余完全沿用 yudao 的现状（不做过滤、不改行为）。
 *
 * <p>作用范围刻意收窄到 {@link #REQUEST_PREFIX}：
 * yudao 系统接口（/admin-api/system/**）保持原样，避免改变它们已有的一致性问题域；
 * foray 端点本来就是「一个人一个战队」的单租户模型，固定租户足够且可预期。
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class ForayTenantContextFilter extends OncePerRequestFilter implements InitializingBean {

    /** foray 自己所有端点的公共前缀。 */
    public static final String REQUEST_PREFIX = "/admin-api/foray/";

    /** 单租户口径：与 yudao 官方 SQL 里默认租户一致。 */
    public static final Long FORAY_TENANT_ID = 1L;

    @Override
    public void afterPropertiesSet() {
        // 启动自检：本过滤器的存在前提就是「全局租户拦截关闭」，配置被改回 true 时应立刻发现
        log.info("[foray-tenant] foray 端点固定租户 {}，作用范围 {}**", FORAY_TENANT_ID, REQUEST_PREFIX);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        if (!request.getRequestURI().startsWith(REQUEST_PREFIX)) {
            chain.doFilter(request, response);
            return;
        }
        Long previous = TenantContextHolder.getTenantId();
        TenantContextHolder.setTenantId(FORAY_TENANT_ID);
        try {
            // 顺带显式关闭租户忽略：TenantContextHolder.IGNORE 是同一个 TTL ThreadLocal，
            // 若之前有 @TenantIgnore 或跨线程残留，会让拦截器跳过本请求的租户条件。
            TenantContextHolder.setIgnore(false);
            chain.doFilter(request, response);
        } finally {
            TenantContextHolder.clear();
            TenantContextHolder.setTenantId(previous);
        }
    }

}