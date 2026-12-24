package cn.iocoder.yudao.module.system.api.permission;

import cn.iocoder.yudao.framework.common.biz.system.permission.PermissionCommonApi;
import cn.iocoder.yudao.framework.common.biz.system.permission.dto.DeptDataPermissionRespDTO;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.system.enums.ApiConstants;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.Collection;
import java.util.Set;

@FeignClient(name = ApiConstants.NAME) // TODO 芋艿：fallbackFactory =
@Tag(name = "RPC 服务 - 权限")
public interface PermissionApi extends PermissionCommonApi {

    String PREFIX = ApiConstants.PREFIX + "/permission";

    @GetMapping(PREFIX + "/user-role-id-list-by-role-id")
    @Operation(summary = "获得拥有多个角色的用户编号集合")
    @Parameter(name = "roleIds", description = "角色编号集合", example = "1,2", required = true)
    CommonResult<Set<Long>> getUserRoleIdListByRoleIds(@RequestParam("roleIds") Collection<Long> roleIds);

    @GetMapping(PREFIX + "/enabled-user-role-code-list")
    @Operation(summary = "获得用户开启的角色标识集合")
    CommonResult<Set<String>> getEnabledUserRoleCodeList(@RequestParam("userId") Long userId);

    @GetMapping(PREFIX + "/get-dept-data-permission-by-permission")
    @Operation(summary = "获得用户指定权限的数据范围")
    @Parameter(name = "userId", description = "用户编号", required = true, example = "1024")
    @Parameter(name = "permission", description = "权限标识", required = true, example = "foray:attendance:week:team:query")
    CommonResult<DeptDataPermissionRespDTO> getDeptDataPermissionByPermission(@RequestParam("userId") Long userId,
                                                                               @RequestParam("permission") String permission);

}
