package cn.iocoder.yudao.module.foray.schedule.framework.config;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import cn.iocoder.yudao.module.foray.schedule.service.schedule.ForayScheduleAdminChecker;
import cn.iocoder.yudao.module.system.api.permission.PermissionApi;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Set;

/**
 * 日程模块的权限装配。
 *
 * <p>把 {@link PermissionApi} 包成 {@link ForayScheduleAdminChecker.PermissionApiSupplier}，
 * 让业务代码只认一个最小接口；顺带在这里加 {@link TenantIgnore}：
 * 角色列表是全租户共享的元数据，按租户过滤反而会让管理员在子租户里失效。
 *
 * <p>失败一律返回空集合（fail-closed）：权限服务抖动时把管理员当普通用户，
 * 结果最多是「改不了」，而不是「谁都能改」。
 *
 * @author foray
 */
@Configuration(proxyBeanMethods = false)
@Slf4j
public class ForaySchedulePermissionConfiguration {

    @Resource
    private PermissionApi permissionApi;

    @Bean
    public ForayScheduleAdminChecker.PermissionApiSupplier foraySchedulePermissionApiSupplier() {
        return this::roleCodes;
    }

    /**
     * 取启用角色码；任何异常都吞掉并返回空集合。
     */
    @TenantIgnore
    public Set<String> roleCodes(Long userId) {
        try {
            // Feign 返回的是 CommonResult 包装：失败时 getCheckedData 会抛 ServiceException，落到下面的 catch
            CommonResult<Set<String>> result = permissionApi.getEnabledUserRoleCodeList(userId);
            Set<String> codes = result == null ? null : result.getCheckedData();
            return codes == null ? Set.of() : codes;
        } catch (RuntimeException ex) {
            log.warn("[roleCodes][用户({}) 查询角色失败，按无角色处理]", userId, ex);
            return Set.of();
        }
    }

}