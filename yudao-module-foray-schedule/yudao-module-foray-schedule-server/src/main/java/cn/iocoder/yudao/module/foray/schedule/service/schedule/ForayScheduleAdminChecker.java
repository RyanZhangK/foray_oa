package cn.iocoder.yudao.module.foray.schedule.service.schedule;

import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.system.enums.permission.RoleCodeEnum;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * 「当前用户是否管理员」的判定器。
 *
 * <p>抽成独立组件而不是在权限服务里内联，是为了：
 * <ol>
 *   <li>把租户管理员判定的<b>唯一来源</b>钉死（{@link RoleCodeEnum#TENANT_ADMIN}），
 *       上游若改用别的角色码，只改这里；</li>
 *   <li>可替换：单测里直接 Mock 成 {@code true/false}，不必构造整个登录上下文。</li>
 * </ol>
 *
 * @author foray
 */
@Component
@Slf4j
public class ForayScheduleAdminChecker {

    @Resource
    private PermissionApiSupplier permissionApiSupplier;

    /**
     * 当前用户是否管理员。
     *
     * <p>先看框架登录用户，再看权限服务返回的角色：
     * 超级管理员天然是管理员；租户管理员需要查角色列表。
     * 查询失败时<b>按非管理员处理</b>（fail-closed），宁可让管理员多点一次，也不能让越权漏过去。
     */
    public boolean isCurrentUserAdmin() {
        try {
            Long userId = SecurityFrameworkUtils.getLoginUserId();
            if (userId == null) {
                return false;
            }
            Set<String> roles = permissionApiSupplier.enabledRoleCodes(userId);
            if (roles == null || roles.isEmpty()) {
                return false;
            }
            return roles.contains(RoleCodeEnum.SUPER_ADMIN.getCode())
                    || roles.contains(RoleCodeEnum.TENANT_ADMIN.getCode());
        } catch (RuntimeException ex) {
            log.warn("[isCurrentUserAdmin][判定管理员失败，按非管理员处理]", ex);
            return false;
        }
    }

    /**
     * 当前租户编号（单组织部署无租户上下文时返回 null，由数据库列默认值 1 兜底）。
     */
    public Long getTenantId() {
        return TenantContextHolder.getTenantId();
    }

    /**
     * 抽象成函数式接口，便于测试替换，同时避免权限服务直接依赖 Feign 客户端。
     */
    public interface PermissionApiSupplier {

        Set<String> enabledRoleCodes(Long userId);

    }

}