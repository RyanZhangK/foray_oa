package cn.iocoder.yudao.module.foray.attendance.service.heatmap;

import cn.iocoder.yudao.framework.common.biz.system.permission.dto.DeptDataPermissionRespDTO;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.system.api.org.OrgMemberApi;
import cn.iocoder.yudao.module.system.api.org.dto.OrgMemberStatusRespDTO;
import cn.iocoder.yudao.module.system.api.permission.PermissionApi;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Set;

import static cn.iocoder.yudao.framework.common.exception.enums.GlobalErrorCodeConstants.FORBIDDEN;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception0;

/**
 * 考勤跨用户读取的数据范围解析（A2 契约 §3A.1 / §5.1）。
 *
 * <p>规则：
 * <ul>
 *   <li>本人恒可；</li>
 *   <li>看他人必须同时满足：① 专用只读权限 {@code foray:attendance:week:team:query}；
 *       ② 按该权限过滤角色后的组织范围（all 或 deptIds 命中目标当前部门）；</li>
 *   <li>缺少任一条件、目标不存在、权限服务异常一律拒绝（fail-closed），不泄漏目标是否存在。</li>
 * </ul>
 */
@Component
@Slf4j
public class ForayAttendanceDataScopeResolver {

    public static final String TEAM_QUERY_PERMISSION = "foray:attendance:week:team:query";

    @Resource
    private PermissionApi permissionApi;

    @Resource
    private OrgMemberApi orgMemberApi;

    /**
     * 是否具备跨用户查看的专用只读能力。
     */
    public boolean canViewOthers(Long loginUserId) {
        if (loginUserId == null) {
            return false;
        }
        try {
            CommonResult<Boolean> result = permissionApi.hasAnyPermissions(loginUserId, TEAM_QUERY_PERMISSION);
            return result != null && !result.isError() && Boolean.TRUE.equals(result.getData());
        } catch (Exception ex) {
            log.warn("[canViewOthers][用户({}) 查询权限异常，按无权限处理]", loginUserId, ex);
            return false;
        }
    }

    /**
     * 解析当前登录用户在本权限下的组织范围。
     *
     * <p>范围来自 {@code getDeptDataPermissionByPermission}，只取授予 team:query 的启用角色，
     * 不会并入财务等其他角色的 ALL 范围。</p>
     */
    public Scope resolve(Long loginUserId) {
        if (loginUserId == null || !canViewOthers(loginUserId)) {
            return Scope.SELF;
        }
        try {
            CommonResult<DeptDataPermissionRespDTO> result = permissionApi.getDeptDataPermissionByPermission(
                    loginUserId, TEAM_QUERY_PERMISSION);
            if (result == null || result.isError() || result.getData() == null) {
                return Scope.SELF;
            }
            DeptDataPermissionRespDTO permission = result.getData();
            if (Boolean.TRUE.equals(permission.getAll())) {
                return Scope.ALL;
            }
            if (permission.getDeptIds() != null && !permission.getDeptIds().isEmpty()) {
                return new Scope(false, Set.copyOf(permission.getDeptIds()));
            }
            return Scope.SELF;
        } catch (Exception ex) {
            log.warn("[resolve][用户({}) 查询数据范围异常，按仅本人处理]", loginUserId, ex);
            return Scope.SELF;
        }
    }

    /**
     * 校验登录人是否有权查看目标用户的考勤；无权或异常抛 FORBIDDEN（不泄漏目标存在性）。
     */
    public void checkUserAccess(Long loginUserId, Long targetUserId) {
        if (loginUserId == null || targetUserId == null) {
            throw exception0(FORBIDDEN.getCode(), "无权查看该成员考勤");
        }
        if (loginUserId.equals(targetUserId)) {
            return;
        }
        Scope scope = resolve(loginUserId);
        if (!scope.all() && scope.deptIds().isEmpty()) {
            throw exception0(FORBIDDEN.getCode(), "无权查看该成员考勤");
        }
        // 目标必须先落在当前租户的组织视图里（orgMemberApi 按当前租户过滤，跨租户/不存在时
        // userStatus 为 null）；ALL 范围也不例外，避免跨租户或猜 id 读到他人数据。
        // 组织服务异常同样按不可查看处理（fail-closed），不泄漏目标是否存在。
        OrgMemberStatusRespDTO status;
        try {
            status = orgMemberApi.getMemberStatus(targetUserId);
        } catch (Exception ex) {
            log.warn("[checkUserAccess][目标({}) 查询组织状态异常，拒绝访问]", targetUserId, ex);
            throw exception0(FORBIDDEN.getCode(), "无权查看该成员考勤");
        }
        if (status == null || status.getUserStatus() == null) {
            throw exception0(FORBIDDEN.getCode(), "无权查看该成员考勤");
        }
        if (scope.all()) {
            return;
        }
        if (status.getDeptId() == null || !scope.deptIds().contains(status.getDeptId())) {
            throw exception0(FORBIDDEN.getCode(), "无权查看该成员考勤");
        }
    }

    /**
     * 组织范围：all=true 或 deptIds 非空；两者皆空即仅本人。
     */
    public record Scope(boolean all, Set<Long> deptIds) {

        public static final Scope ALL = new Scope(true, Set.of());

        public static final Scope SELF = new Scope(false, Set.of());

    }

}
