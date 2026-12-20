package cn.iocoder.yudao.module.system.service.org;

import cn.iocoder.yudao.framework.common.biz.system.permission.dto.DeptDataPermissionRespDTO;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.security.core.LoginUser;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.system.api.org.OrgMemberHandoverApi;
import cn.iocoder.yudao.module.system.api.org.dto.OrgMemberHandoverReqDTO;
import cn.iocoder.yudao.module.system.api.org.dto.OrgMemberHandoverRespDTO;
import cn.iocoder.yudao.module.system.controller.admin.member.vo.*;
import cn.iocoder.yudao.module.system.dal.dataobject.dept.DeptDO;
import cn.iocoder.yudao.module.system.service.dept.DeptService;
import cn.iocoder.yudao.module.system.service.oauth2.OAuth2TokenService;
import cn.iocoder.yudao.module.system.service.permission.PermissionService;
import cn.iocoder.yudao.module.system.service.user.AdminUserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static cn.iocoder.yudao.framework.common.exception.enums.GlobalErrorCodeConstants.FORBIDDEN;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/**
 * OA-15：成员生命周期幂等、审计留痕、数据范围、离队停用与明确交接（交接不代批）
 */
class OrgMemberServiceImplTest {

    private FakeDb db;
    private AdminUserService adminUserService;
    private DeptService deptService;
    private PermissionService permissionService;
    private OAuth2TokenService oauth2TokenService;
    private OrgMemberHandoverApi handoverApi;
    private OrgMemberServiceImpl service;
    private MockedStatic<SecurityFrameworkUtils> auth;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        db = new FakeDb();
        adminUserService = mock(AdminUserService.class);
        deptService = mock(DeptService.class);
        permissionService = mock(PermissionService.class);
        oauth2TokenService = mock(OAuth2TokenService.class);
        handoverApi = mock(OrgMemberHandoverApi.class);
        ObjectProvider<OrgMemberHandoverApi> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(handoverApi);
        DeptDO dept = mock(DeptDO.class);
        when(dept.getStatus()).thenReturn(0);
        when(deptService.getDept(anyLong())).thenReturn(dept);
        service = new OrgMemberServiceImpl(db, adminUserService, deptService, permissionService, oauth2TokenService, provider);
    }

    @Test
    void transferMovesDeptAndWritesAudit() {
        db.userDept = 1L;
        db.userStatus = 0;
        withLogin(10L, 9L);

        OrgMemberTransferReqVO req = new OrgMemberTransferReqVO();
        req.setUserId(7L);
        req.setDeptId(2L);
        req.setReason("组织调整");
        assertTrue(service.transfer(req));

        Object[] updateArgs = db.argsOf("UPDATE system_users SET dept_id=?");
        assertEquals(2L, updateArgs[0]);
        assertEquals(10L, updateArgs[1]);
        assertEquals(9L, updateArgs[2]);
        assertEquals(7L, updateArgs[3]);
        Object[] auditArgs = db.argsOf("INSERT INTO foray_member_audit");
        assertEquals(9L, auditArgs[0]);
        assertEquals(7L, auditArgs[1]);
        assertEquals("TRANSFER", auditArgs[2]);
        assertEquals(10L, auditArgs[3]);
        assertEquals("组织调整", auditArgs[4]);
        assertEquals("{\"deptId\":1,\"status\":0}", auditArgs[5]);
        assertEquals("{\"deptId\":2,\"status\":0}", auditArgs[6]);
        verify(oauth2TokenService).removeAccessToken(7L, 2);
        verifyNoInteractions(adminUserService);
    }

    @Test
    void transferToSameDeptIsIdempotent() {
        db.userDept = 2L;
        db.userStatus = 0;
        withLogin(10L, 9L);

        OrgMemberTransferReqVO req = new OrgMemberTransferReqVO();
        req.setUserId(7L);
        req.setDeptId(2L);
        req.setReason("重复提交");
        assertFalse(service.transfer(req));

        verifyNoInteractions(oauth2TokenService);
        assertEquals(0, db.countUpdates("UPDATE system_users SET dept_id=?"));
        assertEquals(0, db.countUpdates("INSERT INTO foray_member_audit"));
    }

    @Test
    void joinCreatesAccountWithoutGrantingRoles() {
        withLogin(10L, 9L);
        when(adminUserService.createUser(any())).thenReturn(55L);

        OrgMemberJoinReqVO req = new OrgMemberJoinReqVO();
        req.setDeptId(2L);
        req.setReason("新成员入职");
        req.setUsername("qa_new");
        req.setPassword("123456");
        req.setNickname("新成员");
        assertEquals(55L, service.join(req));

        verify(adminUserService).createUser(any());
        verify(adminUserService, never()).updateUser(any());
        Object[] tenantArgs = db.argsOf("UPDATE system_users SET tenant_id=?");
        assertEquals(9L, tenantArgs[0]);
        assertEquals(55L, tenantArgs[1]);
        Object[] auditArgs = db.argsOf("INSERT INTO foray_member_audit");
        assertEquals(55L, auditArgs[1]);
        assertEquals("JOIN", auditArgs[2]);
        assertNull(auditArgs[7], "入队不写 taskId");
    }

    @Test
    void joinExistingUserOnlyBindsDeptAndAudits() {
        db.userDept = null;
        db.userStatus = 1; // 曾离队，重新入队
        withLogin(10L, 9L);

        OrgMemberJoinReqVO req = new OrgMemberJoinReqVO();
        req.setUserId(7L);
        req.setDeptId(2L);
        req.setReason("重新入职");
        assertEquals(7L, service.join(req));
        assertEquals(1, db.countUpdates("UPDATE system_users SET dept_id=?, status=?"));
        Object[] auditArgs = db.argsOf("INSERT INTO foray_member_audit");
        assertEquals("JOIN", auditArgs[2]);
        assertEquals("{\"deptId\":null,\"status\":1}", auditArgs[5]);
        assertEquals("{\"deptId\":2,\"status\":0}", auditArgs[6]);
        verifyNoInteractions(adminUserService);
    }

    @Test
    void leaveDisablesAccountKeepsHistoryAndIsIdempotent() {
        db.userDept = 2L;
        db.userStatus = 0;
        withLogin(10L, 9L);

        OrgMemberLeaveReqVO req = new OrgMemberLeaveReqVO();
        req.setUserId(7L);
        req.setReason("离职");
        assertTrue(service.leave(req));

        verify(adminUserService).updateUserStatus(7L, 1);
        verify(adminUserService, never()).deleteUser(anyLong());
        Object[] auditArgs = db.argsOf("INSERT INTO foray_member_audit");
        assertEquals("LEAVE", auditArgs[2]);
        assertEquals("{\"deptId\":2,\"status\":0}", auditArgs[5]);
        assertEquals("{\"deptId\":2,\"status\":1}", auditArgs[6], "离队保留部门历史、只停用");

        // 再次离队：幂等，不重复停用/审计（此时账号已停用）
        db.resetUpdates();
        db.userStatus = 1;
        assertFalse(service.leave(req));
        verify(adminUserService, times(1)).updateUserStatus(7L, 1);
        assertEquals(0, db.countUpdates("INSERT INTO foray_member_audit"));
    }

    @Test
    void handoverReassignsAndAuditsWithoutApproval() {
        withLogin(10L, 9L);
        OrgMemberHandoverRespDTO resp = new OrgMemberHandoverRespDTO();
        resp.setChanged(true);
        resp.setOldAssigneeUserId(8L);
        resp.setProcessInstanceId("proc-1");
        when(handoverApi.handoverTask(any())).thenReturn(resp);

        OrgMemberHandoverReqVO req = new OrgMemberHandoverReqVO();
        req.setTaskId(" task-1 ");
        req.setAssigneeUserId(11L);
        req.setReason("原负责人离队");
        assertTrue(service.handover(req));

        ArgumentCaptor<OrgMemberHandoverReqDTO> captor = ArgumentCaptor.forClass(OrgMemberHandoverReqDTO.class);
        verify(handoverApi).handoverTask(captor.capture());
        assertEquals(10L, captor.getValue().getOperatorUserId(), "记录真实操作人");
        assertEquals("task-1", captor.getValue().getTaskId());
        assertEquals(11L, captor.getValue().getAssigneeUserId());
        Object[] auditArgs = db.argsOf("INSERT INTO foray_member_audit");
        assertEquals(8L, auditArgs[1], "审计记在原处理人名下");
        assertEquals("HANDOVER", auditArgs[2]);
        assertEquals("{\"assigneeUserId\":8}", auditArgs[5]);
        assertEquals("{\"assigneeUserId\":11}", auditArgs[6]);
        assertEquals("task-1", auditArgs[7]);
        assertEquals("proc-1", auditArgs[8]);
    }

    @Test
    void handoverToCurrentAssigneeIsIdempotent() {
        withLogin(10L, 9L);
        OrgMemberHandoverRespDTO resp = new OrgMemberHandoverRespDTO();
        resp.setChanged(false);
        when(handoverApi.handoverTask(any())).thenReturn(resp);

        OrgMemberHandoverReqVO req = new OrgMemberHandoverReqVO();
        req.setTaskId("task-1");
        req.setAssigneeUserId(11L);
        req.setReason("重复交接");
        assertFalse(service.handover(req));
        assertEquals(0, db.countUpdates("INSERT INTO foray_member_audit"));
    }

    @Test
    void handoverRejectsInactiveAssigneeAndUnknownTask() {
        withLogin(10L, 9L);
        OrgMemberHandoverReqVO req = new OrgMemberHandoverReqVO();
        req.setTaskId("task-1");
        req.setAssigneeUserId(99L); // 非在职成员（queryForObject 返回 0）
        req.setReason("交接");
        assertThrows(ServiceException.class, () -> service.handover(req));
        verifyNoInteractions(handoverApi);

        req.setAssigneeUserId(11L);
        when(handoverApi.handoverTask(any())).thenThrow(new ServiceException(500, "任务不存在或已结束"));
        assertThrows(ServiceException.class, () -> service.handover(req));
        assertEquals(0, db.countUpdates("INSERT INTO foray_member_audit"), "交接失败不写审计");
    }

    @Test
    void pageHonorsDeptDataScope() {
        withLogin(10L, 9L);
        when(permissionService.getDeptDataPermission(10L)).thenReturn(new DeptDataPermissionRespDTO()); // 无角色：all/self/deptIds 空
        PageResult<OrgMemberRespVO> empty = service.getMemberPage(new OrgMemberPageReqVO());
        assertEquals(0L, empty.getTotal());
        assertEquals(0, db.countQueries("SELECT COUNT(*) FROM system_users u"), "无数据范围直接返回空，不查库");

        DeptDataPermissionRespDTO self = new DeptDataPermissionRespDTO();
        self.setSelf(true);
        when(permissionService.getDeptDataPermission(10L)).thenReturn(self);
        db.countResult = 1L;
        service.getMemberPage(new OrgMemberPageReqVO());
        String countSql = db.querySql("SELECT COUNT(*) FROM system_users u");
        assertTrue(countSql.contains("AND (u.id=?)"), "仅本人范围按登录人过滤");
        assertTrue(db.queryArgsOf("SELECT COUNT(*) FROM system_users u")[1].equals(10L));
    }

    @Test
    void inactiveOperatorIsRejected() {
        withLogin(77L, 9L); // 77 不在职：ACTIVE_USER_SQL 返回 0
        assertThrows(ServiceException.class, () -> service.transfer(new OrgMemberTransferReqVO()));
        assertEquals(FORBIDDEN.getCode(), assertThrows(ServiceException.class,
                () -> service.getMemberPage(new OrgMemberPageReqVO())).getCode());
    }

    @AfterEach
    void tearDown() {
        if (auth != null) {
            auth.close();
        }
    }

    private void withLogin(Long loginUserId, Long tenantId) {
        auth = mockStatic(SecurityFrameworkUtils.class);
        LoginUser loginUser = new LoginUser();
        loginUser.setId(loginUserId);
        loginUser.setTenantId(tenantId);
        auth.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(loginUserId);
        auth.when(SecurityFrameworkUtils::getLoginUser).thenReturn(loginUser);
    }

    private static class FakeDb extends JdbcTemplate {
        final List<String> updates = new ArrayList<>();
        final List<Object[]> updateArgs = new ArrayList<>();
        final List<String> queries = new ArrayList<>();
        final List<Object[]> queryArgs = new ArrayList<>();
        Long userDept;
        Integer userStatus;
        long countResult;

        @Override
        public int update(String sql, Object... args) {
            updates.add(sql);
            updateArgs.add(args);
            return 1;
        }

        @Override
        public <T> T queryForObject(String sql, Class<T> requiredType, Object... args) {
            queries.add(sql);
            queryArgs.add(args);
            if (sql.contains("SELECT COUNT(*) FROM system_users WHERE tenant_id=? AND id=? AND status=0")) {
                Long id = (Long) args[1];
                return requiredType.cast(id == 10L || id == 11L ? 1L : 0L);
            }
            return requiredType.cast(countResult);
        }

        @Override
        public List<Map<String, Object>> queryForList(String sql, Object... args) {
            queries.add(sql);
            queryArgs.add(args);
            if (sql.contains("FROM system_users WHERE tenant_id=? AND id=?")) {
                Map<String, Object> row = new HashMap<>();
                row.put("id", args[1]);
                row.put("deptId", userDept);
                row.put("status", userStatus);
                return List.of(row);
            }
            return List.of();
        }

        @Override
        public <T> List<T> query(String sql, RowMapper<T> rowMapper, Object... args) {
            queries.add(sql);
            queryArgs.add(args);
            return List.of();
        }

        int countUpdates(String fragment) {
            return (int) updates.stream().filter(sql -> sql.contains(fragment)).count();
        }

        int countQueries(String fragment) {
            return (int) queries.stream().filter(sql -> sql.contains(fragment)).count();
        }

        Object[] argsOf(String fragment) {
            for (int i = 0; i < updates.size(); i++) {
                if (updates.get(i).contains(fragment)) {
                    return updateArgs.get(i);
                }
            }
            throw new AssertionError("没有执行包含 [" + fragment + "] 的 SQL");
        }

        String querySql(String fragment) {
            for (String sql : queries) {
                if (sql.contains(fragment)) {
                    return sql;
                }
            }
            throw new AssertionError("没有查询包含 [" + fragment + "] 的 SQL");
        }

        Object[] queryArgsOf(String fragment) {
            for (int i = 0; i < queries.size(); i++) {
                if (queries.get(i).contains(fragment)) {
                    return queryArgs.get(i);
                }
            }
            throw new AssertionError("没有查询包含 [" + fragment + "] 的 SQL");
        }

        void resetUpdates() {
            updates.clear();
            updateArgs.clear();
        }
    }

}
