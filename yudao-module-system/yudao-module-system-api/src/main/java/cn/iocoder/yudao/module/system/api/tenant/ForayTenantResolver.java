package cn.iocoder.yudao.module.system.api.tenant;

import cn.iocoder.yudao.framework.security.core.LoginUser;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import lombok.extern.slf4j.Slf4j;

/**
 * Foray OA 统一的租户编号解析入口。
 *
 * <p>Foray 以单组织方式部署（{@code yudao.tenant.enable=false}）时，后台任务、流程事件等没有
 * HTTP 请求上下文的入口不能依赖 {@link TenantContextHolder}，否则会直接空指针或落到错误租户。
 * 所有入口统一按以下优先级解析，禁止在各处散落默认租户常量：</p>
 * <ol>
 *     <li>显式传入的租户（流程实例/任务/实体所属租户）；</li>
 *     <li>当前登录用户/会话租户；</li>
 *     <li>当前线程租户上下文；</li>
 *     <li>Foray 单组织部署的固定租户 {@link #SINGLE_ORG_TENANT_ID}。</li>
 * </ol>
 */
@Slf4j
public final class ForayTenantResolver {

    /** Foray 单组织部署（未启用多租户）时数据归属的固定租户编号 */
    public static final Long SINGLE_ORG_TENANT_ID = 1L;

    private ForayTenantResolver() {
    }

    /**
     * 解析租户编号，优先使用显式传入的租户。
     *
     * @param explicitTenantId 显式租户编号（如 Flowable 流程实例/任务的 tenantId，可为 null、空串或 -1）
     * @return 非空的租户编号
     */
    public static Long resolve(String explicitTenantId) {
        Long tenantId = parseTenantId(explicitTenantId);
        if (tenantId != null) {
            return tenantId;
        }
        return resolve();
    }

    /**
     * 未携带显式租户时，按登录用户/会话租户 → 当前上下文 → 单组织默认租户解析。
     *
     * @return 非空的租户编号
     */
    public static Long resolve() {
        LoginUser loginUser = SecurityFrameworkUtils.getLoginUser();
        if (loginUser != null && loginUser.getTenantId() != null) {
            return loginUser.getTenantId();
        }
        Long contextTenantId = TenantContextHolder.getTenantId();
        if (contextTenantId != null) {
            return contextTenantId;
        }
        return SINGLE_ORG_TENANT_ID;
    }

    /**
     * 解析 Flowable 的字符串租户。{@code null}、空白、非数字以及非正数（Flowable 的
     * {@code NO_TENANT_ID=-1} 与平台全局租户 {@code 0}）都视为“未指定租户”。
     */
    public static Long parseTenantId(String tenantId) {
        if (tenantId == null) {
            return null;
        }
        String trimmed = tenantId.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        try {
            long value = Long.parseLong(trimmed);
            return value > 0 ? value : null;
        } catch (NumberFormatException ex) {
            log.warn("[parseTenantId][非法租户编号({})，按未指定租户处理]", tenantId);
            return null;
        }
    }

}
