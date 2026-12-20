package cn.iocoder.yudao.module.foray.procurement.service.application;

import cn.iocoder.yudao.framework.common.biz.system.permission.PermissionCommonApi;
import cn.iocoder.yudao.framework.common.biz.system.permission.dto.DeptDataPermissionRespDTO;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementApplicationDO;
import cn.iocoder.yudao.module.foray.procurement.util.ProcurementDataScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * OA-07 统一数据范围函数测试。
 *
 * <p>五个身份夹具（本人 / 本组 / 全队 / 财务 / 系统维护）在同一范围函数上的可见性矩阵：
 * <ul>
 *     <li>本人（无 query 权限）→ SELF：只看自己的申请</li>
 *     <li>本组（query + data_scope=3，deptIds={30}）→ DEPT：本部门成员含本人</li>
 *     <li>全队（query + data_scope=1，all=true）→ ALL：全租户</li>
 *     <li>财务（query + all + invoice query）→ ALL：全部只读</li>
 *     <li>系统维护（夹具 data_scope=3）→ DEPT：本部门只读，不因维护身份放大</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class ProcurementDataScopeResolverTest {

    private static final Long SELF_USER_ID = 100L;
    private static final Long DEPT_LEADER_ID = 101L;
    private static final Long ALL_SCOPE_USER_ID = 102L;
    private static final Long FINANCE_USER_ID = 103L;
    private static final Long MAINTAINER_USER_ID = 104L;

    private static final String QUERY_PERMISSION = "foray:procurement:query";
    private static final Long DEPT_A = 30L;
    private static final Long DEPT_B = 31L;

    @Mock
    private PermissionCommonApi permissionCommonApi;

    @InjectMocks
    private ProcurementDataScopeResolver dataScopeResolver;

    @Test
    void user_without_query_permission_only_sees_own_application() {
        when(permissionCommonApi.hasAnyPermissions(SELF_USER_ID, QUERY_PERMISSION))
                .thenReturn(CommonResult.success(false));

        ProcurementDataScope scope = dataScopeResolver.resolve(SELF_USER_ID);

        assertFalse(scope.isAll());
        assertTrue(scope.isSelfOnly());
        assertTrue(scope.canRead(application(1000L, SELF_USER_ID, DEPT_A)));
        assertFalse(scope.canRead(application(1001L, 200L, DEPT_A)));
        verify(permissionCommonApi, never()).getDeptDataPermission(SELF_USER_ID);
    }

    @Test
    void query_user_with_all_data_scope_sees_every_application() {
        when(permissionCommonApi.hasAnyPermissions(ALL_SCOPE_USER_ID, QUERY_PERMISSION))
                .thenReturn(CommonResult.success(true));
        when(permissionCommonApi.getDeptDataPermission(ALL_SCOPE_USER_ID))
                .thenReturn(CommonResult.success(deptDataPermission(true, false, Set.of())));

        ProcurementDataScope scope = dataScopeResolver.resolve(ALL_SCOPE_USER_ID);

        assertTrue(scope.isAll());
        assertFalse(scope.isSelfOnly());
        assertTrue(scope.canRead(application(1000L, SELF_USER_ID, DEPT_A)));
        assertTrue(scope.canRead(application(1002L, 300L, DEPT_B)));
    }

    @Test
    void query_user_with_dept_data_scope_sees_dept_members_including_self() {
        when(permissionCommonApi.hasAnyPermissions(DEPT_LEADER_ID, QUERY_PERMISSION))
                .thenReturn(CommonResult.success(true));
        when(permissionCommonApi.getDeptDataPermission(DEPT_LEADER_ID))
                .thenReturn(CommonResult.success(deptDataPermission(false, false, Set.of(DEPT_A))));

        ProcurementDataScope scope = dataScopeResolver.resolve(DEPT_LEADER_ID);

        assertFalse(scope.isAll());
        assertFalse(scope.isSelfOnly());
        assertTrue(scope.getDeptIds().contains(DEPT_A));
        // 本部门成员（含本人）
        assertTrue(scope.canRead(application(1000L, SELF_USER_ID, DEPT_A)));
        assertTrue(scope.canRead(application(1001L, 200L, DEPT_A)));
        assertTrue(scope.canRead(application(1003L, DEPT_LEADER_ID, DEPT_B)), "本人数据始终可见");
        // 他部门成员不可见
        assertFalse(scope.canRead(application(1002L, 300L, DEPT_B)));
    }

    @Test
    void query_user_with_self_only_data_scope_stays_self() {
        when(permissionCommonApi.hasAnyPermissions(DEPT_LEADER_ID, QUERY_PERMISSION))
                .thenReturn(CommonResult.success(true));
        when(permissionCommonApi.getDeptDataPermission(DEPT_LEADER_ID))
                .thenReturn(CommonResult.success(deptDataPermission(false, true, Set.of())));

        ProcurementDataScope scope = dataScopeResolver.resolve(DEPT_LEADER_ID);

        assertTrue(scope.isSelfOnly());
        assertTrue(scope.canRead(application(1000L, DEPT_LEADER_ID, DEPT_A)));
        assertFalse(scope.canRead(application(1001L, 200L, DEPT_A)));
    }

    @Test
    void permission_service_error_fails_closed_to_self() {
        when(permissionCommonApi.hasAnyPermissions(DEPT_LEADER_ID, QUERY_PERMISSION))
                .thenReturn(CommonResult.success(true));
        when(permissionCommonApi.getDeptDataPermission(DEPT_LEADER_ID))
                .thenReturn(CommonResult.error(500, "system unavailable"));

        ProcurementDataScope scope = dataScopeResolver.resolve(DEPT_LEADER_ID);

        assertTrue(scope.isSelfOnly());
        assertFalse(scope.canRead(application(1001L, 200L, DEPT_A)));
    }

    @Test
    void query_permission_check_error_fails_closed_to_self() {
        when(permissionCommonApi.hasAnyPermissions(DEPT_LEADER_ID, QUERY_PERMISSION))
                .thenReturn(CommonResult.error(500, "system unavailable"));

        ProcurementDataScope scope = dataScopeResolver.resolve(DEPT_LEADER_ID);

        assertTrue(scope.isSelfOnly());
        verify(permissionCommonApi, never()).getDeptDataPermission(DEPT_LEADER_ID);
    }

    @Test
    void null_login_user_is_self_with_no_data() {
        ProcurementDataScope scope = dataScopeResolver.resolve(null);

        assertTrue(scope.isSelfOnly());
        assertFalse(scope.canRead(application(1000L, SELF_USER_ID, DEPT_A)));
    }

    /**
     * 五身份可见性矩阵（OA-07 验收夹具）。使用同一范围函数 + 同一组申请数据，
     * 覆盖「本人 / 本组 / 全队 / 财务 / 系统维护」。
     */
    @Test
    void five_identity_visibility_matrix() {
        ProcurementApplicationDO own = application(2000L, SELF_USER_ID, DEPT_A);
        ProcurementApplicationDO deptPeer = application(2001L, 200L, DEPT_A);
        ProcurementApplicationDO otherDept = application(2002L, 300L, DEPT_B);

        // 1. 本人：采购 create（无 query 权限）→ 仅本人
        when(permissionCommonApi.hasAnyPermissions(SELF_USER_ID, QUERY_PERMISSION))
                .thenReturn(CommonResult.success(false));
        ProcurementDataScope self = dataScopeResolver.resolve(SELF_USER_ID);
        assertTrue(self.isSelfOnly());
        assertTrue(self.canRead(own));
        assertFalse(self.canRead(deptPeer));
        assertFalse(self.canRead(otherDept));

        // 2. 本组：query + data_scope=3（deptIds={DEPT_A}）
        when(permissionCommonApi.hasAnyPermissions(DEPT_LEADER_ID, QUERY_PERMISSION))
                .thenReturn(CommonResult.success(true));
        when(permissionCommonApi.getDeptDataPermission(DEPT_LEADER_ID))
                .thenReturn(CommonResult.success(deptDataPermission(false, false, Set.of(DEPT_A))));
        ProcurementDataScope team = dataScopeResolver.resolve(DEPT_LEADER_ID);
        assertFalse(team.isAll());
        assertTrue(team.canRead(own));
        assertTrue(team.canRead(deptPeer));
        assertFalse(team.canRead(otherDept));

        // 3. 全队：query + data_scope=1（all=true）
        when(permissionCommonApi.hasAnyPermissions(ALL_SCOPE_USER_ID, QUERY_PERMISSION))
                .thenReturn(CommonResult.success(true));
        when(permissionCommonApi.getDeptDataPermission(ALL_SCOPE_USER_ID))
                .thenReturn(CommonResult.success(deptDataPermission(true, false, Set.of())));
        ProcurementDataScope all = dataScopeResolver.resolve(ALL_SCOPE_USER_ID);
        assertTrue(all.isAll());
        assertTrue(all.canRead(own));
        assertTrue(all.canRead(deptPeer));
        assertTrue(all.canRead(otherDept));

        // 4. 财务：query + all + invoice query（数据范围仍统一为 ALL，只读由写接口 owner 校验约束）
        when(permissionCommonApi.hasAnyPermissions(FINANCE_USER_ID, QUERY_PERMISSION))
                .thenReturn(CommonResult.success(true));
        when(permissionCommonApi.getDeptDataPermission(FINANCE_USER_ID))
                .thenReturn(CommonResult.success(deptDataPermission(true, false, Set.of())));
        ProcurementDataScope finance = dataScopeResolver.resolve(FINANCE_USER_ID);
        assertTrue(finance.isAll());
        assertTrue(finance.canRead(own));
        assertTrue(finance.canRead(deptPeer));
        assertTrue(finance.canRead(otherDept));

        // 5. 系统维护：夹具 data_scope=3（deptIds={DEPT_A}），不因维护身份放大为全部
        when(permissionCommonApi.hasAnyPermissions(MAINTAINER_USER_ID, QUERY_PERMISSION))
                .thenReturn(CommonResult.success(true));
        when(permissionCommonApi.getDeptDataPermission(MAINTAINER_USER_ID))
                .thenReturn(CommonResult.success(deptDataPermission(false, false, Set.of(DEPT_A))));
        ProcurementDataScope maintainer = dataScopeResolver.resolve(MAINTAINER_USER_ID);
        assertFalse(maintainer.isAll());
        assertTrue(maintainer.canRead(own));
        assertTrue(maintainer.canRead(deptPeer));
        assertFalse(maintainer.canRead(otherDept));
    }

    private static ProcurementApplicationDO application(Long id, Long startUserId, Long deptId) {
        return ProcurementApplicationDO.builder()
                .id(id)
                .applicationNo("2027-BZJ-" + id)
                .startUserId(startUserId)
                .deptId(deptId)
                .build();
    }

    private static DeptDataPermissionRespDTO deptDataPermission(boolean all, boolean self, Set<Long> deptIds) {
        DeptDataPermissionRespDTO dto = new DeptDataPermissionRespDTO();
        dto.setAll(all);
        dto.setSelf(self);
        dto.setDeptIds(new java.util.HashSet<>(deptIds));
        return dto;
    }

}
