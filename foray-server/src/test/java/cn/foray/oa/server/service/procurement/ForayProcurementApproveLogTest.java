package cn.foray.oa.server.service.procurement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import cn.foray.oa.module.core.business.ForayDueRule;
import cn.foray.oa.module.core.group.ForayRoleEnum;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import cn.iocoder.yudao.module.system.service.user.AdminUserService;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementApproveLogRespVO;
import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementApproveLogDO;
import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementDO;
import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementGroupDO;
import cn.foray.oa.server.dal.mysql.procurement.ForayProcurementApproveLogMapper;
import cn.foray.oa.server.dal.mysql.procurement.ForayProcurementGroupMapper;
import cn.foray.oa.server.dal.mysql.procurement.ForayProcurementMapper;
import cn.foray.oa.server.service.support.ForayDataScopeHelper;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import java.lang.reflect.Field;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 审批时间线的两条契约：<b>字段带全</b>与<b>姓名查不到不能连累整条时间线</b>。
 *
 * <p>姓名这一层的容错不是洁癖：操作人可能属于别的 tenant_id、账号可能已删，
 * 一旦这里抛异常，前端时间线整块空白，比少一个名字严重得多。
 */
class ForayProcurementApproveLogTest {

    private static final Long PROCUREMENT_ID = 12L;
    private static final Long MECHANICAL_DEPT = 155L;

    private ForayProcurementServiceImpl service;
    private ForayProcurementMapper procurementMapper;
    private ForayProcurementApproveLogMapper approveLogMapper;
    private ForayProcurementGroupMapper groupMapper;
    private ForayDataScopeHelper dataScopeHelper;
    private AdminUserService adminUserService;

    @BeforeEach
    void setUp() throws Exception {
        service = new ForayProcurementServiceImpl();
        procurementMapper = mock(ForayProcurementMapper.class);
        approveLogMapper = mock(ForayProcurementApproveLogMapper.class);
        groupMapper = mock(ForayProcurementGroupMapper.class);
        dataScopeHelper = mock(ForayDataScopeHelper.class);
        adminUserService = mock(AdminUserService.class);

        inject(service, "procurementMapper", procurementMapper);
        inject(service, "approveLogMapper", approveLogMapper);
        inject(service, "dataScopeHelper", dataScopeHelper);
        inject(service, "adminUserService", adminUserService);

        ForayProcurementAccessGuard guard = new ForayProcurementAccessGuard();
        inject(guard, "groupMapper", groupMapper);
        inject(service, "accessGuard", guard);

        ForayProcurementDO procurement = new ForayProcurementDO();
        procurement.setId(PROCUREMENT_ID);
        when(procurementMapper.selectById(PROCUREMENT_ID)).thenReturn(procurement);
        ForayProcurementGroupDO group = new ForayProcurementGroupDO();
        group.setProcurementId(PROCUREMENT_ID);
        group.setDeptId(MECHANICAL_DEPT);
        when(groupMapper.selectListByProcurementId(PROCUREMENT_ID)).thenReturn(List.of(group));

        ForayDataScopeHelper.DataScope scope = new ForayDataScopeHelper.DataScope();
        scope.setRole(ForayRoleEnum.ADMIN);
        scope.setAllGroups(true);
        scope.setDeptIds(Set.of(MECHANICAL_DEPT));
        when(dataScopeHelper.resolve(285L)).thenReturn(scope);
    }

    @Test
    @DisplayName("时间线：操作人/姓名/毫秒时间/结论文案一次带全，缺的人姓名给 null")
    void approveLogs_carryFullTimeline() {
        ForayProcurementApproveLogDO approved = log(2L, 285L, 1, LocalDateTime.of(2026, 11, 29, 19, 39, 4, 981_000_000));
        approved.setComment("同意采购");
        approved.setProcessInstanceId("proc-inst-1");
        ForayProcurementApproveLogDO ghost = log(3L, 286L, 2, LocalDateTime.of(2026, 11, 30, 10, 0, 0));
        when(approveLogMapper.selectListByProcurementId(PROCUREMENT_ID)).thenReturn(List.of(approved, ghost));
        when(adminUserService.getUserMap(any())).thenReturn(Map.of(285L, user(285L, "机械小王", "mec001")));

        List<ForayProcurementApproveLogRespVO> list = service.getApproveLogs(PROCUREMENT_ID, 285L);

        assertEquals(2, list.size());
        ForayProcurementApproveLogRespVO head = list.get(0);
        assertEquals(Long.valueOf(285L), head.getOperatorId());
        assertEquals("机械小王", head.getOperatorName());
        assertEquals(Long.valueOf(approved.getOperateTime().atZone(ForayDueRule.ZONE).toInstant().toEpochMilli()),
                head.getOperateTime());
        assertEquals(1, head.getResult());
        assertEquals("通过", head.getResultText());
        assertEquals("同意采购", head.getComment());
        assertEquals("proc-inst-1", head.getProcessInstanceId());
        // 查不到的人：姓名 null，其余字段照出
        ForayProcurementApproveLogRespVO tail = list.get(1);
        assertEquals(Long.valueOf(286L), tail.getOperatorId());
        assertNull(tail.getOperatorName());
        assertEquals("退回", tail.getResultText());
    }

    @Test
    @DisplayName("时间线：用户服务整个报错时降级为空姓名，不抛异常")
    void approveLogs_userServiceFailureDegrades() {
        when(approveLogMapper.selectListByProcurementId(PROCUREMENT_ID))
                .thenReturn(List.of(log(2L, 285L, 1, LocalDateTime.of(2026, 11, 29, 19, 39, 4))));
        when(adminUserService.getUserMap(any())).thenThrow(new IllegalStateException("system_users 表缺列"));

        List<ForayProcurementApproveLogRespVO> list = service.getApproveLogs(PROCUREMENT_ID, 285L);

        assertEquals(1, list.size());
        assertNull(list.get(0).getOperatorName());
        assertEquals(Long.valueOf(285L), list.get(0).getOperatorId());
    }

    @Test
    @DisplayName("时间线：采购单不存在时报采购单不存在")
    void approveLogs_missingProcurement() {
        when(procurementMapper.selectById(999L)).thenReturn(null);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.getApproveLogs(999L, 285L));

        assertEquals(1_100_005_001, ex.getCode());
    }

    private static ForayProcurementApproveLogDO log(Long id, Long operatorId, Integer result, LocalDateTime operateTime) {
        ForayProcurementApproveLogDO log = new ForayProcurementApproveLogDO();
        log.setId(id);
        log.setProcurementId(PROCUREMENT_ID);
        log.setOperatorId(operatorId);
        log.setResult(result);
        log.setOperateTime(operateTime);
        return log;
    }

    private static AdminUserDO user(Long id, String nickname, String username) {
        AdminUserDO user = new AdminUserDO();
        user.setId(id);
        user.setNickname(nickname);
        user.setUsername(username);
        return user;
    }

    private static void inject(Object target, String fieldName, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }

}