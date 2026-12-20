package cn.iocoder.yudao.module.foray.procurement.service.application;

import cn.iocoder.yudao.framework.common.biz.system.permission.PermissionCommonApi;
import cn.iocoder.yudao.framework.common.biz.system.permission.dto.DeptDataPermissionRespDTO;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.foray.procurement.util.ProcurementDataScope;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 采购数据范围解析：复用 system 模块的共享权限查询（{@link PermissionCommonApi}），
 * 不再由各 Controller 自己判断「有没有 query 权限」。
 *
 * <p>口径（OA-07 / D3）：
 * <ul>
 *   <li>没有 {@code foray:procurement:query} → 仅本人；</li>
 *   <li>有查询权限且 data_scope=1（all）→ 全部；</li>
 *   <li>有查询权限且返回 deptIds → 本部门（含本人）；</li>
 *   <li>其余（self / 查询失败）一律按仅本人收窄，fail-closed。</li>
 * </ul>
 *
 * @author foray
 */
@Component
@Slf4j
public class ProcurementDataScopeResolver {

    public static final String QUERY_PERMISSION = "foray:procurement:query";

    @Resource
    private PermissionCommonApi permissionCommonApi;

    /**
     * 解析当前登录用户的采购读范围。
     */
    public ProcurementDataScope resolve(Long loginUserId) {
        if (loginUserId == null) {
            return ProcurementDataScope.self(null);
        }
        // 1. 共享权限查询：没有查询权限（例如只有 create）只能看本人
        if (!hasQueryPermission(loginUserId)) {
            return ProcurementDataScope.self(loginUserId);
        }
        // 2. 读取部门数据权限；失败一律收窄到本人，绝不因权限服务异常放大范围
        try {
            CommonResult<DeptDataPermissionRespDTO> result = permissionCommonApi.getDeptDataPermission(loginUserId);
            if (result == null || result.isError() || result.getData() == null) {
                log.warn("[resolve][用户({}) 查询部门数据权限失败，按仅本人处理]", loginUserId);
                return ProcurementDataScope.self(loginUserId);
            }
            DeptDataPermissionRespDTO permission = result.getData();
            if (Boolean.TRUE.equals(permission.getAll())) {
                return ProcurementDataScope.all(loginUserId);
            }
            if (permission.getDeptIds() != null && !permission.getDeptIds().isEmpty()) {
                return ProcurementDataScope.dept(loginUserId, permission.getDeptIds());
            }
            return ProcurementDataScope.self(loginUserId);
        } catch (Exception ex) {
            log.warn("[resolve][用户({}) 查询部门数据权限异常，按仅本人处理]", loginUserId, ex);
            return ProcurementDataScope.self(loginUserId);
        }
    }

    private boolean hasQueryPermission(Long loginUserId) {
        try {
            CommonResult<Boolean> result = permissionCommonApi.hasAnyPermissions(loginUserId, QUERY_PERMISSION);
            return result != null && !result.isError() && Boolean.TRUE.equals(result.getData());
        } catch (Exception ex) {
            log.warn("[hasQueryPermission][用户({}) 查询权限异常，按无查询权限处理]", loginUserId, ex);
            return false;
        }
    }

}
