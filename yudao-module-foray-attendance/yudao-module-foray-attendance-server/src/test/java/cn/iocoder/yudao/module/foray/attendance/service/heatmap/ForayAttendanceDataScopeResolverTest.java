package cn.iocoder.yudao.module.foray.attendance.service.heatmap;

import static cn.iocoder.yudao.framework.common.exception.enums.GlobalErrorCodeConstants.FORBIDDEN;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Set;

import cn.iocoder.yudao.framework.common.biz.system.permission.dto.DeptDataPermissionRespDTO;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.system.api.org.OrgMemberApi;
import cn.iocoder.yudao.module.system.api.org.dto.OrgMemberStatusRespDTO;
import cn.iocoder.yudao.module.system.api.permission.PermissionApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 跨用户查看：week:team:query 专用权限 ∩ 按该权限过滤角色后的组织范围，fail-closed。
 */
class ForayAttendanceDataScopeResolverTest {

    private static final String TEAM = ForayAttendanceDataScopeResolver.TEAM_QUERY_PERMISSION;
    private static final Long LOGIN = 9103L;

    private final PermissionApi permissionApi = mock(PermissionApi.class);
    private final OrgMemberApi orgMemberApi = mock(OrgMemberApi.class);
    private ForayAttendanceDataScopeResolver resolver;

    @BeforeEach
    void setUp() {
        resolver = new ForayAttendanceDataScopeResolver();
        ReflectionTestUtils.setField(resolver, "permissionApi", permissionApi);
        ReflectionTestUtils.setField(resolver, "orgMemberApi", orgMemberApi);
    }

    @Test
    @DisplayName("本人恒可：不查权限、不查组织")
    void selfAlwaysAllowed() {
        assertDoesNotThrow(() -> resolver.checkUserAccess(LOGIN, LOGIN));
        verifyNoInteractions(permissionApi, orgMemberApi);
    }

    @Test
    @DisplayName("财务角色数据范围 ALL 但无 week:team:query：不自动获得全队，本人之外 403")
    void financeAllWithoutTeamPermissionIsSelfOnly() {
        when(permissionApi.hasAnyPermissions(eq(LOGIN), eq(TEAM))).thenReturn(CommonResult.success(false));
        // 即使按权限解析返回 all（模拟财务 ALL 误并），也必须先过能力判断
        when(permissionApi.getDeptDataPermissionByPermission(eq(LOGIN), eq(TEAM)))
                .thenReturn(CommonResult.success(allPermission()));

        ForayAttendanceDataScopeResolver.Scope scope = resolver.resolve(LOGIN);
        assertFalse(scope.all());
        assertTrue(scope.deptIds().isEmpty());

        ServiceException ex = assertThrows(ServiceException.class, () -> resolver.checkUserAccess(LOGIN, 9107L));
        assertEquals(FORBIDDEN.getCode(), ex.getCode());
        verify(permissionApi, never()).getDeptDataPermissionByPermission(anyLong(), eq(TEAM));
    }

    @Test
    @DisplayName("队长：team:query + ALL，可看本租户任意目标")
    void teamAllCanViewAnyTargetInCurrentTenant() {
        when(permissionApi.hasAnyPermissions(eq(LOGIN), eq(TEAM))).thenReturn(CommonResult.success(true));
        when(permissionApi.getDeptDataPermissionByPermission(eq(LOGIN), eq(TEAM)))
                .thenReturn(CommonResult.success(allPermission()));
        OrgMemberStatusRespDTO member = new OrgMemberStatusRespDTO();
        member.setUserStatus(0);
        member.setDeptId(7102L);
        when(orgMemberApi.getMemberStatus(9107L)).thenReturn(member);

        assertTrue(resolver.resolve(LOGIN).all());
        assertDoesNotThrow(() -> resolver.checkUserAccess(LOGIN, 9107L));
        verify(orgMemberApi).getMemberStatus(9107L);
    }

    @Test
    @DisplayName("队长 ALL 也必须先过当前租户组织校验：跨租户/不存在/组织不可用一律 403")
    void teamAllRejectsTargetOutsideTenantOrOrgUnavailable() {
        when(permissionApi.hasAnyPermissions(eq(LOGIN), eq(TEAM))).thenReturn(CommonResult.success(true));
        when(permissionApi.getDeptDataPermissionByPermission(eq(LOGIN), eq(TEAM)))
                .thenReturn(CommonResult.success(allPermission()));

        // 组织接口按当前租户过滤：跨租户或不存在时 userStatus 为 null
        when(orgMemberApi.getMemberStatus(9107L)).thenReturn(new OrgMemberStatusRespDTO());
        assertEquals(FORBIDDEN.getCode(), assertThrows(ServiceException.class,
                () -> resolver.checkUserAccess(LOGIN, 9107L)).getCode());

        when(orgMemberApi.getMemberStatus(9108L)).thenReturn(null);
        assertEquals(FORBIDDEN.getCode(), assertThrows(ServiceException.class,
                () -> resolver.checkUserAccess(LOGIN, 9108L)).getCode());

        when(orgMemberApi.getMemberStatus(9109L)).thenThrow(new IllegalStateException("org down"));
        assertEquals(FORBIDDEN.getCode(), assertThrows(ServiceException.class,
                () -> resolver.checkUserAccess(LOGIN, 9109L)).getCode());
    }

    @Test
    @DisplayName("组长：team:query + 部门范围，目标当前部门命中才可看，否则 403")
    void deptScopeMustContainTargetCurrentDept() {
        when(permissionApi.hasAnyPermissions(eq(LOGIN), eq(TEAM))).thenReturn(CommonResult.success(true));
        DeptDataPermissionRespDTO dept = new DeptDataPermissionRespDTO();
        dept.setDeptIds(Set.of(7101L));
        when(permissionApi.getDeptDataPermissionByPermission(eq(LOGIN), eq(TEAM)))
                .thenReturn(CommonResult.success(dept));

        OrgMemberStatusRespDTO member = new OrgMemberStatusRespDTO();
        member.setUserStatus(0);
        member.setDeptId(7101L);
        when(orgMemberApi.getMemberStatus(9107L)).thenReturn(member);
        assertDoesNotThrow(() -> resolver.checkUserAccess(LOGIN, 9107L));

        OrgMemberStatusRespDTO other = new OrgMemberStatusRespDTO();
        other.setUserStatus(0);
        other.setDeptId(7102L);
        when(orgMemberApi.getMemberStatus(9108L)).thenReturn(other);
        ServiceException ex = assertThrows(ServiceException.class, () -> resolver.checkUserAccess(LOGIN, 9108L));
        assertEquals(FORBIDDEN.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("fail-closed：组织接口异常、目标不存在、权限接口异常都拒绝且不泄漏目标存在性")
    void failClosedOnErrors() {
        when(permissionApi.hasAnyPermissions(eq(LOGIN), eq(TEAM))).thenReturn(CommonResult.success(true));
        DeptDataPermissionRespDTO dept = new DeptDataPermissionRespDTO();
        dept.setDeptIds(Set.of(7101L));
        when(permissionApi.getDeptDataPermissionByPermission(eq(LOGIN), eq(TEAM)))
                .thenReturn(CommonResult.success(dept));

        when(orgMemberApi.getMemberStatus(9107L)).thenThrow(new IllegalStateException("org down"));
        assertEquals(FORBIDDEN.getCode(), assertThrows(ServiceException.class,
                () -> resolver.checkUserAccess(LOGIN, 9107L)).getCode());

        when(orgMemberApi.getMemberStatus(9108L)).thenReturn(null);
        assertEquals(FORBIDDEN.getCode(), assertThrows(ServiceException.class,
                () -> resolver.checkUserAccess(LOGIN, 9108L)).getCode());

        when(orgMemberApi.getMemberStatus(9109L)).thenReturn(new OrgMemberStatusRespDTO());
        assertEquals(FORBIDDEN.getCode(), assertThrows(ServiceException.class,
                () -> resolver.checkUserAccess(LOGIN, 9109L)).getCode());

        // 权限接口异常 → 视为无权限（仅本人）
        when(permissionApi.hasAnyPermissions(eq(LOGIN), eq(TEAM))).thenThrow(new IllegalStateException("perm down"));
        assertFalse(resolver.canViewOthers(LOGIN));
        assertFalse(resolver.resolve(LOGIN).all());
        assertEquals(FORBIDDEN.getCode(), assertThrows(ServiceException.class,
                () -> resolver.checkUserAccess(LOGIN, 9107L)).getCode());
    }

    private static DeptDataPermissionRespDTO allPermission() {
        DeptDataPermissionRespDTO dto = new DeptDataPermissionRespDTO();
        dto.setAll(true);
        return dto;
    }

}
