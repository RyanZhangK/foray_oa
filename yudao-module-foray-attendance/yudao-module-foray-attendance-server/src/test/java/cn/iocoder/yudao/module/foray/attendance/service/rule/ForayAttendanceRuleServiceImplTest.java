package cn.iocoder.yudao.module.foray.attendance.service.rule;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleEffectPreviewRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleSaveReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceWeekRespVO;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceWeekService;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceRuleDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceRuleTargetDO;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceRuleMapper;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceRuleTargetMapper;
import cn.iocoder.yudao.module.system.api.dept.DeptApi;
import cn.iocoder.yudao.module.system.api.dept.dto.DeptRespDTO;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import cn.iocoder.yudao.module.system.api.user.dto.AdminUserRespDTO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.Callable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 档位解析（{@code docs/dev/threshold-grades-spec.md} §5）的取值链路测试。
 *
 * <p>测的是「给定候选集与目标行，最终取哪一条、为什么」，因此全部走 Mockito：
 * 不连库，也不依赖 SQL 是否正确（那是 Mapper 的事）。
 *
 * <p>真实库的形态（NAS 上核对过，见 {@code sql/mysql/foray_attendance_rule_grades.sql}）：
 * id=1 default/ALL/0/1800/tenant_id=0；id=2 rookie/ALL/0/1800；id=3 manager/USERS/10/1500；
 * id=4 long_leave/USERS/20/0；目标表当前 0 行。下面的用例按这个形态构造，
 * 保证「空目标表 + 全局档存在」这条最常见的线上路径被直接覆盖。
 */
class ForayAttendanceRuleServiceImplTest {

    private static final Long USER_ID = 12L;
    private static final Long DEPT_ID = 200L;

    private final ForayAttendanceRuleMapper ruleMapper = mock(ForayAttendanceRuleMapper.class);
    private final ForayAttendanceRuleTargetMapper targetMapper = mock(ForayAttendanceRuleTargetMapper.class);
    private final DeptApi deptApi = mock(DeptApi.class);
    private final AdminUserApi adminUserApi = mock(AdminUserApi.class);

    private ForayAttendanceRuleServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ForayAttendanceRuleServiceImpl();
        ReflectionTestUtils.setField(service, "ruleMapper", ruleMapper);
        ReflectionTestUtils.setField(service, "ruleTargetMapper", targetMapper);
        ReflectionTestUtils.setField(service, "deptApi", deptApi);
        ReflectionTestUtils.setField(service, "adminUserApi", adminUserApi);

        // 默认：目标表为空（与真实库一致），没有全局档，部门链只有自身
        when(targetMapper.selectRuleIdsByUser(anyLong())).thenReturn(List.of());
        when(targetMapper.selectRuleIdsByDepts(any())).thenReturn(List.of());
        when(deptApi.getParentDeptList(anyLong())).thenReturn(CommonResult.success(List.of()));
        when(ruleMapper.selectDefaultGlobalRule()).thenReturn(null);
    }

    // ==================== 一级：本租户候选集 ====================

    @Test
    @DisplayName("ALL 命中：本租户只有全员档时按它给阈值，matchedBy=ALL")
    void resolveHitsAllRule() {
        when(ruleMapper.selectEnabledRules(eq(USER_ID), anyCollection())).thenReturn(List.of(
                rule(2L, "rookie", ForayAttendanceRuleDO.APPLIES_TO_ALL, 0, 1800)));

        ForayAttendanceRuleResolution resolution = service.resolveForUser(USER_ID, DEPT_ID);

        assertEquals(1800, resolution.minutes());
        assertEquals(2L, resolution.ruleId());
        assertEquals("rookie", resolution.grade());
        assertEquals("ALL", resolution.matchedBy());
    }

    @Test
    @DisplayName("USER 命中：用户挂靠档优先级更高时压过全员档，matchedBy=USER:12")
    void resolveHitsUserRule() {
        when(targetMapper.selectRuleIdsByUser(USER_ID)).thenReturn(List.of(3L));
        when(ruleMapper.selectEnabledRules(eq(USER_ID), anyCollection())).thenReturn(List.of(
                rule(2L, "rookie", ForayAttendanceRuleDO.APPLIES_TO_ALL, 0, 1800),
                rule(3L, "manager", ForayAttendanceRuleDO.APPLIES_TO_USERS, 10, 1500)));

        ForayAttendanceRuleResolution resolution = service.resolveForUser(USER_ID, DEPT_ID);

        assertEquals(1500, resolution.minutes());
        assertEquals(3L, resolution.ruleId());
        assertEquals("manager", resolution.grade());
        assertEquals("USER:12", resolution.matchedBy());
    }

    @Test
    @DisplayName("DEPT 子树命中：规则挂在用户所在部门的<b>祖先</b>上也算命中，matchedBy 回报命中的那个部门")
    @SuppressWarnings("unchecked")
    void resolveHitsDeptAncestorRule() {
        // 用户在前端组(300)，规则挂在研发部(200)。祖先链 = [300, 200, 100]
        when(deptApi.getParentDeptList(300L)).thenReturn(CommonResult.success(List.of(
                dept(200L, "研发部"), dept(100L, "总部"))));
        // 部门反查按部门分别返回：规则 5 挂在 200，不在 300 上
        when(targetMapper.selectRuleIdsByDepts(argThatContains(200L))).thenReturn(List.of(5L));
        when(ruleMapper.selectEnabledRules(eq(USER_ID), anyCollection())).thenReturn(List.of(
                rule(5L, "rd", ForayAttendanceRuleDO.APPLIES_TO_DEPTS, 5, 1200)));

        ForayAttendanceRuleResolution resolution = service.resolveForUser(USER_ID, 300L);

        assertEquals(1200, resolution.minutes());
        assertEquals(5L, resolution.ruleId());
        assertEquals("DEPT:200", resolution.matchedBy(), "必须回报真正挂了规则的祖先部门，而不是用户自己的部门");
        // 祖先链必须把「自身」也带上：DeptApi 返回的 parentList 不含自身
        org.mockito.Mockito.verify(targetMapper).selectRuleIdsByDepts(
                org.mockito.ArgumentMatchers.argThat((Collection<Long> ids) ->
                        ids.containsAll(List.of(300L, 200L, 100L)) && ids.size() == 3));
    }

    // ==================== 二级/三级：优先级与宽松优先 ====================

    @Test
    @DisplayName("priority 重叠：priority 大的赢，即使它的分钟数更小")
    void resolvePrefersHigherPriority() {
        when(ruleMapper.selectEnabledRules(eq(USER_ID), anyCollection())).thenReturn(List.of(
                rule(2L, "rookie", ForayAttendanceRuleDO.APPLIES_TO_ALL, 0, 1800),
                rule(3L, "manager", ForayAttendanceRuleDO.APPLIES_TO_USERS, 10, 1500)));

        assertEquals(1500, service.getRequiredMinutesPerWeek(USER_ID, DEPT_ID));
    }

    @Test
    @DisplayName("同优先级取分钟大者（宽松优先）：1500 与 1800 同 priority=10 时取 1800")
    void resolvePrefersLargerMinutesOnTie() {
        when(ruleMapper.selectEnabledRules(eq(USER_ID), anyCollection())).thenReturn(List.of(
                rule(7L, "tierA", ForayAttendanceRuleDO.APPLIES_TO_USERS, 10, 1500),
                rule(8L, "tierB", ForayAttendanceRuleDO.APPLIES_TO_USERS, 10, 1800)));

        ForayAttendanceRuleResolution resolution = service.resolveForUser(USER_ID, DEPT_ID);

        assertEquals(1800, resolution.minutes());
        assertEquals(8L, resolution.ruleId());
        assertEquals("USER:12", resolution.matchedBy());
    }

    @Test
    @DisplayName("同 priority 同分钟：按 id 小者取胜，保证结果与行序无关")
    void resolveBreaksExactTieById() {
        when(ruleMapper.selectEnabledRules(eq(USER_ID), anyCollection())).thenReturn(List.of(
                rule(11L, "b", ForayAttendanceRuleDO.APPLIES_TO_ALL, 10, 1800),
                rule(10L, "a", ForayAttendanceRuleDO.APPLIES_TO_ALL, 10, 1800)));

        assertEquals(10L, service.resolveForUser(USER_ID, DEPT_ID).ruleId());
    }

    @Test
    @DisplayName("priority 为空按 0 处理：显式 0 与 NULL 视为同级，再比分钟数")
    void resolveTreatsNullPriorityAsZero() {
        when(ruleMapper.selectEnabledRules(eq(USER_ID), anyCollection())).thenReturn(List.of(
                rule(2L, "nullPriority", ForayAttendanceRuleDO.APPLIES_TO_ALL, null, 2000),
                rule(3L, "zeroPriority", ForayAttendanceRuleDO.APPLIES_TO_ALL, 0, 1800)));

        ForayAttendanceRuleResolution resolution = service.resolveForUser(USER_ID, DEPT_ID);
        // NULL 与 0 视为同一优先级，于是进入「分钟内大者」，2000 的档赢——这正是宽松优先的含义
        assertEquals(2L, resolution.ruleId(), "NULL 与 0 同级后按分钟数取大：2000 > 1800");
    }

    // ==================== 四级兜底 ====================

    @Test
    @DisplayName("兜底 1：本租户无命中 → 全局 ALL 档（tenant_id=0），matchedBy=GLOBAL")
    void resolveFallsBackToGlobalRule() {
        when(ruleMapper.selectEnabledRules(eq(USER_ID), anyCollection())).thenReturn(List.of());
        when(ruleMapper.selectDefaultGlobalRule()).thenReturn(
                rule(1L, "default", ForayAttendanceRuleDO.APPLIES_TO_ALL, 0, 1800));

        ForayAttendanceRuleResolution resolution = service.resolveForUser(USER_ID, DEPT_ID);

        assertEquals(1800, resolution.minutes());
        assertEquals(1L, resolution.ruleId());
        assertEquals("GLOBAL", resolution.matchedBy());
    }

    @Test
    @DisplayName("兜底 2：本租户与全局都没有 → 常量 1800、ruleId=0、matchedBy=FALLBACK")
    void resolveFallsBackToConstant() {
        when(ruleMapper.selectEnabledRules(eq(USER_ID), anyCollection())).thenReturn(List.of());
        when(ruleMapper.selectDefaultGlobalRule()).thenReturn(null);

        ForayAttendanceRuleResolution resolution = service.resolveForUser(USER_ID, DEPT_ID);

        assertEquals(ForayAttendanceRuleService.DEFAULT_REQUIRED_MINUTES, resolution.minutes());
        assertEquals(0, resolution.ruleId());
        assertEquals("fallback", resolution.grade());
        assertEquals("FALLBACK", resolution.matchedBy());
    }

    @Test
    @DisplayName("兜底：全局档的分钟的非法(0/NULL)时兜底 1800，而不是让全员自动达标")
    void resolveTreatsNonPositiveGlobalMinutesAsFallback() {
        when(ruleMapper.selectEnabledRules(eq(USER_ID), anyCollection())).thenReturn(List.of());
        when(ruleMapper.selectDefaultGlobalRule()).thenReturn(
                rule(1L, "broken", ForayAttendanceRuleDO.APPLIES_TO_ALL, 0, 0));

        assertEquals(1800, service.resolveForUser(USER_ID, DEPT_ID).minutes());
    }

    @Test
    @DisplayName("候选集为空 + 目标表为空的真实库形态：直接落到全局档，不抛异常")
    void resolveWithEmptyTargetTableFallsBackToSeedGlobal() {
        when(ruleMapper.selectEnabledRules(eq(USER_ID), anyCollection())).thenReturn(List.of());
        when(ruleMapper.selectDefaultGlobalRule()).thenReturn(
                rule(1L, "default", ForayAttendanceRuleDO.APPLIES_TO_ALL, 0, 1800));

        ForayAttendanceRuleResolution resolution = service.resolveForUser(USER_ID, DEPT_ID);

        assertEquals(1L, resolution.ruleId());
        assertEquals("GLOBAL", resolution.matchedBy());
    }

    // ==================== 部门链容错 ====================

    @Test
    @DisplayName("取部门 RPC 失败时，按无部门处理，ALL 档仍然命中")
    void resolveSurvivesDeptApiFailure() {
        when(adminUserApi.getUser(USER_ID)).thenThrow(new IllegalStateException("system 不可用"));
        when(ruleMapper.selectEnabledRules(eq(USER_ID), anyCollection())).thenReturn(List.of(
                rule(2L, "rookie", ForayAttendanceRuleDO.APPLIES_TO_ALL, 0, 1800)));

        ForayAttendanceRuleResolution resolution = service.resolveForUser(USER_ID);

        assertEquals(1800, resolution.minutes());
        assertEquals("ALL", resolution.matchedBy());
    }

    @Test
    @DisplayName("resolveForUser(userId) 自己补部门：从 AdminUserApi 取到 deptId 后参与 DEPTS 匹配")
    void resolveForUserFillsDeptFromUserApi() {
        AdminUserRespDTO user = new AdminUserRespDTO();
        user.setId(USER_ID);
        user.setDeptId(300L);
        when(adminUserApi.getUser(USER_ID)).thenReturn(CommonResult.success(user));
        when(deptApi.getParentDeptList(300L)).thenReturn(CommonResult.success(List.of(dept(200L, "研发部"))));
        when(targetMapper.selectRuleIdsByDepts(argThatContains(200L))).thenReturn(List.of(5L));
        when(ruleMapper.selectEnabledRules(eq(USER_ID), anyCollection())).thenReturn(List.of(
                rule(5L, "rd", ForayAttendanceRuleDO.APPLIES_TO_DEPTS, 5, 1200)));

        ForayAttendanceRuleResolution resolution = service.resolveForUser(USER_ID);

        assertEquals(1200, resolution.minutes());
        assertEquals("DEPT:200", resolution.matchedBy());
    }

    // ==================== 默认档（不带用户上下文） ====================

    @Test
    @DisplayName("默认档：同租户多条 ALL 规则时按 priority 大者 + 分钟内大者取一条")
    void effectiveRulePicksBestAmongAllRules() {
        when(ruleMapper.selectAllApplicableRules()).thenReturn(List.of(
                rule(2L, "rookie", ForayAttendanceRuleDO.APPLIES_TO_ALL, 0, 1800),
                rule(6L, "senior", ForayAttendanceRuleDO.APPLIES_TO_ALL, 10, 1900)));

        ForayAttendanceRuleDO rule = service.getEffectiveRule();

        assertEquals(6L, rule.getId());
        assertEquals(1900, service.getRequiredMinutesPerWeek());
    }

    @Test
    @DisplayName("默认档：本租户没有 ALL 规则时退全局档（跨租户查询需忽略租户上下文）")
    void effectiveRuleFallsBackToGlobal() {
        when(ruleMapper.selectAllApplicableRules()).thenReturn(List.of());
        when(ruleMapper.selectDefaultGlobalRule()).thenReturn(
                rule(1L, "default", ForayAttendanceRuleDO.APPLIES_TO_ALL, 0, 1800));
        try (MockedStatic<TenantUtils> tenant = Mockito.mockStatic(TenantUtils.class)) {
            tenant.when(() -> TenantUtils.executeIgnore(any(Callable.class)))
                    .thenAnswer(invocation -> ((Callable<?>) invocation.getArgument(0)).call());

            assertEquals(1800, service.getRequiredMinutesPerWeek());
            assertEquals(1L, service.getEffectiveRule().getId());
        }
    }

    @Test
    @DisplayName("默认档：都缺失时返回内置兜底行（id=null、1800），且绝不返回 null")
    void effectiveRuleNeverReturnsNull() {
        when(ruleMapper.selectAllApplicableRules()).thenReturn(List.of());
        when(ruleMapper.selectDefaultGlobalRule()).thenReturn(null);
        try (MockedStatic<TenantUtils> tenant = Mockito.mockStatic(TenantUtils.class)) {
            tenant.when(() -> TenantUtils.executeIgnore(any(Callable.class)))
                    .thenAnswer(invocation -> ((Callable<?>) invocation.getArgument(0)).call());

            ForayAttendanceRuleDO rule = service.getEffectiveRule();
            assertNotNull(rule);
            assertEquals(1800, rule.getRequiredMinutesPerWeek());
            assertEquals(1800, service.getRequiredMinutesPerWeek());
        }
    }

    // ==================== 保存：事务 / 挂靠同步 / 校验 ====================

    @Test
    @DisplayName("updateRule：挂靠 insert 阶段失败时抛出，事务由 @Transactional 回滚（规则行与挂靠都是旧值）")
    void updateRuleRollsBackWhenTargetInsertFails() {
        ForayAttendanceRuleDO exists = rule(2L, "rookie", ForayAttendanceRuleDO.APPLIES_TO_USERS, 0, 1800);
        when(ruleMapper.selectById(2L)).thenReturn(exists);
        when(ruleMapper.selectIdByGrade("rookie")).thenReturn(2L);
        // 库里现有一行挂靠：USER 12
        // 现有挂靠 = 目标挂靠的唯一差异在「还要再插一个人」，所以失败前不会走到任何 delete ——
        // 这正是要证明的点：不会被「先删后插」把已有挂靠删掉。
        ForayAttendanceRuleTargetDO oldRow = target(7L, 2L, "USER", USER_ID);
        when(targetMapper.selectListByRuleId(2L)).thenReturn(List.of(oldRow));
        // 新挂靠的目标必须存在，否则会先被「目标不存在」校验拦下，测不到 insert 失败
        when(adminUserApi.getUserList(any())).thenReturn(CommonResult.success(List.of(
                user(USER_ID, "芋道"), user(99L, "新挂靠的人"))));
        // 写入新挂靠时炸掉（模拟唯一键冲突 / 数据库拒绝）
        when(targetMapper.insert(any(ForayAttendanceRuleTargetDO.class)))
                .thenThrow(new org.springframework.dao.DuplicateKeyException("duplicate key"));

        ForayAttendanceRuleSaveReqVO reqVO = new ForayAttendanceRuleSaveReqVO();
        reqVO.setId(2L);
        reqVO.setName("新队员磨合期");
        reqVO.setGrade("rookie");
        reqVO.setRequiredMinutesPerWeek(1200);
        reqVO.setAppliesTo(ForayAttendanceRuleDO.APPLIES_TO_USERS);
        reqVO.setTargets(List.of(new ForayAttendanceRuleSaveReqVO.Target("USER", USER_ID),
                new ForayAttendanceRuleSaveReqVO.Target("USER", 99L)));

        assertThrows(org.springframework.dao.DataAccessException.class, () -> service.updateRule(reqVO));

        // 旧挂靠不能被「先删后插」删掉：这里断言根本没有发起删除已有行
        verify(targetMapper, never()).delete(any());
        verify(targetMapper, never()).deleteById(anyLong());
        // 失败的行没有被插入（后面的断言依赖这个前提）
        verify(targetMapper, times(1)).insert(any(ForayAttendanceRuleTargetDO.class));
    }

    @Test
    @DisplayName("createRule / updateRule / deleteRule 都带 @Transactional(rollbackFor = Exception.class)")
    void crudMethodsAreTransactional() throws NoSuchMethodException {
        for (String name : List.of("createRule", "updateRule")) {
            java.lang.reflect.Method method = ForayAttendanceRuleServiceImpl.class
                    .getMethod(name, ForayAttendanceRuleSaveReqVO.class);
            org.springframework.transaction.annotation.Transactional tx = method
                    .getAnnotation(org.springframework.transaction.annotation.Transactional.class);
            assertNotNull(tx, name + " 必须带 @Transactional，否则「规则已改、挂靠清空」的半截状态会落库");
            assertTrue(java.util.Arrays.asList(tx.rollbackFor()).contains(Exception.class),
                    name + " 必须声明 rollbackFor = Exception.class");
        }
        java.lang.reflect.Method delete = ForayAttendanceRuleServiceImpl.class.getMethod("deleteRule", Long.class);
        assertNotNull(delete.getAnnotation(org.springframework.transaction.annotation.Transactional.class));
    }

    @Test
    @DisplayName("updateRule：挂靠只增删差异行，没变的挂靠不动（不整表重建）")
    void updateRuleDiffsTargets() {
        ForayAttendanceRuleDO exists = rule(2L, "rookie", ForayAttendanceRuleDO.APPLIES_TO_USERS, 0, 1800);
        when(ruleMapper.selectById(2L)).thenReturn(exists);
        when(ruleMapper.selectIdByGrade("rookie")).thenReturn(2L);
        ForayAttendanceRuleTargetDO keep = target(7L, 2L, "USER", USER_ID);
        ForayAttendanceRuleTargetDO drop = target(8L, 2L, "USER", 13L);
        when(targetMapper.selectListByRuleId(2L)).thenReturn(List.of(keep, drop));
        when(adminUserApi.getUserList(any())).thenReturn(CommonResult.success(List.of(
                user(USER_ID, "芋道"), user(14L, "新人"))));

        ForayAttendanceRuleSaveReqVO reqVO = new ForayAttendanceRuleSaveReqVO();
        reqVO.setId(2L);
        reqVO.setName("新队员磨合期");
        reqVO.setGrade("rookie");
        reqVO.setRequiredMinutesPerWeek(1200);
        reqVO.setAppliesTo(ForayAttendanceRuleDO.APPLIES_TO_USERS);
        reqVO.setTargets(List.of(new ForayAttendanceRuleSaveReqVO.Target("USER", USER_ID),
                new ForayAttendanceRuleSaveReqVO.Target("USER", 14L)));

        service.updateRule(reqVO);

        // 保留的那行不删不插；只删 13、只插 14
        verify(targetMapper, never()).deleteById(eq(7L));
        verify(targetMapper).deleteById(8L);
        verify(targetMapper, times(1)).insert(org.mockito.ArgumentMatchers.argThat(
                (ForayAttendanceRuleTargetDO row) -> Long.valueOf(14L).equals(row.getTargetId())));
    }

    @Test
    @DisplayName("校验：targetType 不在白名单（user / USER 带空格 / null）一律拒绝，不落库")
    void validateRejectsIllegalTargetType() {
        when(ruleMapper.selectIdByGrade("rookie")).thenReturn(null);
        // 白名单校验必须在「存在性查询」之前执行：非法类型不该触发任何 RPC
        when(adminUserApi.getUserList(any())).thenReturn(CommonResult.success(List.of()));
        for (String type : java.util.Arrays.asList("user", " admin", "DEPT_", null, "")) {
            // 每个 case 都要重新断言「没有发起过存在性查询」
            org.mockito.Mockito.clearInvocations(adminUserApi);
            ForayAttendanceRuleSaveReqVO.Target target = new ForayAttendanceRuleSaveReqVO.Target();
            target.setTargetType(type);
            target.setTargetId(USER_ID);
            ForayAttendanceRuleSaveReqVO reqVO = saveReq("rookie", "USERS", target);
            ServiceException ex = assertThrows(ServiceException.class, () -> service.createRule(reqVO),
                    "非法 targetType=" + type + " 必须被拒绝，否则会变成一个永不命中的孤儿挂靠");

            assertEquals(1_030_001_056, ex.getCode());
            assertTrue(ex.getMessage().contains("只允许"), "错误消息要把允许值报出来，便于调用方改对");
            verify(ruleMapper, never()).insert(any(ForayAttendanceRuleDO.class));
            verify(adminUserApi, never()).getUserList(any());
        }
    }

    @Test
    @DisplayName("校验：挂靠的人 / 部门不存在时报明确错误码，且只批量查一次")
    void validateRejectsMissingTarget() {
        when(ruleMapper.selectIdByGrade("rookie")).thenReturn(null);
        when(adminUserApi.getUserList(any())).thenReturn(CommonResult.success(List.of()));
        when(deptApi.getDeptList(any())).thenReturn(CommonResult.success(List.of()));

        ForayAttendanceRuleSaveReqVO reqVO = saveReq("rookie", "USERS",
                new ForayAttendanceRuleSaveReqVO.Target("USER", USER_ID),
                new ForayAttendanceRuleSaveReqVO.Target("USER", 13L));

        ServiceException ex = assertThrows(ServiceException.class, () -> service.createRule(reqVO));

        assertEquals(1_030_001_057, ex.getCode(), "userId 不存在必须报明确错误码");
        verify(adminUserApi).getUserList(any());

        ForayAttendanceRuleSaveReqVO deptReq = saveReq("rookie", "DEPTS",
                new ForayAttendanceRuleSaveReqVO.Target("DEPT", DEPT_ID));
        when(adminUserApi.getUserList(any())).thenReturn(CommonResult.success(List.of()));
        ServiceException deptEx = assertThrows(ServiceException.class, () -> service.createRule(deptReq));
        assertEquals(1_030_001_057, deptEx.getCode());
    }

    @Test
    @DisplayName("校验：targetType 只认精确值 USER / DEPT，大小写变体一律拒绝")
    void validateRejectsCaseAndWhitespaceVariants() {
        when(ruleMapper.selectIdByGrade("rookie")).thenReturn(null);
        when(adminUserApi.getUserList(any())).thenReturn(CommonResult.success(List.of(user(USER_ID, "芋道"))));

        // 注意 "USER " 这类「仅首尾空白」的变体会被 trim 后放行——这是有意为之（前端粘贴带空格不该报错）；
        // 真正危险的是大小写变体 "user"/"User"，它们是合法的 JSON、却与落库值不相等。
        for (String type : java.util.Arrays.asList("user", "User", "dept", "Dept", " USER_", "USERS")) {
            ServiceException ex = assertThrows(ServiceException.class, () -> service.createRule(
                            saveReq("rookie", type.contains("ept") || type.contains("EPT") ? "DEPTS" : "USERS",
                                    new ForayAttendanceRuleSaveReqVO.Target(type, USER_ID))),
                    "只接受精确的 USER / DEPT，收到 [" + type + "] 必须拒绝");
            assertEquals(1_030_001_056, ex.getCode());
        }
        verify(targetMapper, never()).insert(any(ForayAttendanceRuleTargetDO.class));
    }

    @Test
    @DisplayName("校验：合法的 USER / DEPT 原样落库，不被改写")
    void validateKeepsExactTargetType() {
        when(ruleMapper.selectIdByGrade("rookie")).thenReturn(null);
        when(adminUserApi.getUserList(any())).thenReturn(CommonResult.success(List.of(user(USER_ID, "芋道"))));

        service.createRule(saveReq("rookie", "USERS",
                new ForayAttendanceRuleSaveReqVO.Target("USER", USER_ID)));

        verify(targetMapper).insert(org.mockito.ArgumentMatchers.argThat(
                (ForayAttendanceRuleTargetDO row) -> "USER".equals(row.getTargetType())));
    }

    // ==================== 效果预览：对照基准 ====================

    @Test
    @DisplayName("预览：未结算的周没有对照基准，metRequiredBefore 为 null，changedFromCurrent=0 且 baselineAvailable=false")
    void previewWithoutBaseline() {
        service = previewService(List.of(user(USER_ID, "芋道")), week(USER_ID, false, false));

        ForayAttendanceRuleEffectPreviewRespVO resp = service.getEffectPreview(LocalDate.of(2026, 12, 7));

        ForayAttendanceRuleEffectPreviewRespVO.Row row = resp.getRows().get(0);
        assertNull(row.getMetRequiredBefore(), "未结算必须给 null，不能给 false——否则前端会把每个人都算成「翻转」");
        assertEquals(Boolean.FALSE, resp.getSummary().getBaselineAvailable());
        assertEquals(0, resp.getSummary().getBaselineUsers());
        assertEquals(0, resp.getSummary().getChangedFromCurrent());
    }

    @Test
    @DisplayName("预览：已结算且结论翻转时计入 changedFromCurrent；快照结论一致时不计")
    void previewCountsOnlyFlippedSettledRows() {
        service = previewService(List.of(user(USER_ID, "芋道"), user(13L, "老李")),
                week(USER_ID, true, false), week(13L, true, true));

        ForayAttendanceRuleEffectPreviewRespVO resp = service.getEffectPreview(LocalDate.of(2026, 12, 7));

        assertEquals(2, resp.getSummary().getBaselineUsers());
        assertEquals(Boolean.TRUE, resp.getSummary().getBaselineAvailable());
        // 用户 12：快照说不达标、现算达标 → 翻转；用户 13：两边都达标 → 不计
        assertEquals(1, resp.getSummary().getChangedFromCurrent());
        assertEquals(Boolean.FALSE, resp.getRows().get(0).getMetRequiredBefore());
        assertEquals(Boolean.TRUE, resp.getRows().get(1).getMetRequiredBefore());
    }

    @Test
    @DisplayName("预览：单人拼装失败标 error 行，不再静默按 0 分钟算，也不拖垮整页")
    void previewMarksFailedUserAsError() {
        service = previewService(List.of(user(USER_ID, "芋道"), user(13L, "老李")), week(USER_ID, true, true));
        ForayAttendanceWeekService failingWeekService = mock(ForayAttendanceWeekService.class);
        when(failingWeekService.buildWeekView(13L, LocalDate.of(2026, 12, 7)))
                .thenThrow(new IllegalStateException("duty rpc timeout"));
        when(failingWeekService.buildWeekView(USER_ID, LocalDate.of(2026, 12, 7))).thenReturn(week(USER_ID, true, true));
        ReflectionTestUtils.setField(service, "weekService", failingWeekService);

        ForayAttendanceRuleEffectPreviewRespVO resp = service.getEffectPreview(LocalDate.of(2026, 12, 7));

        assertEquals(2, resp.getRows().size());
        ForayAttendanceRuleEffectPreviewRespVO.Row failed = resp.getRows().get(1);
        assertEquals(Boolean.TRUE, failed.getError());
        assertNotNull(failed.getErrorMessage());
        assertNull(failed.getWorkedMinutes(), "失败行的出勤分钟不能是 0——0 是一个有意义的结论");
        assertEquals(1, resp.getSummary().getErrorUsers());
        assertEquals(List.of(13L), resp.getSummary().getFailedUsers());
    }

    @Test
    @DisplayName("预览：取用户列表失败时抛业务异常，而不是返回「共 0 人」")
    void previewThrowsWhenUserListFails() {
        service = previewService(List.of());
        when(adminUserApi.getUserListByStatus(0)).thenThrow(new IllegalStateException("rpc down"));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.getEffectPreview(LocalDate.of(2026, 12, 7)));

        assertEquals(1_030_001_058, ex.getCode());
    }

    @Test
    @DisplayName("预览：部门名一次批量取回，人再多也只发一次 getDeptList")
    void previewBatchLoadsDeptNames() {
        service = previewService(List.of(user(USER_ID, "芋道"), user(13L, "老李")),
                week(USER_ID, true, true), week13());
        when(deptApi.getDeptList(any())).thenReturn(CommonResult.success(List.of(dept(DEPT_ID, "研发部门"))));

        ForayAttendanceRuleEffectPreviewRespVO resp = service.getEffectPreview(LocalDate.of(2026, 12, 7));

        verify(deptApi, times(1)).getDeptList(any());
        resp.getRows().forEach(row -> assertEquals("研发部门", row.getDeptName()));
    }

    private ForayAttendanceRuleServiceImpl previewService(List<AdminUserRespDTO> users,
                                                          ForayAttendanceWeekRespVO... weeks) {
        ForayAttendanceRuleServiceImpl impl = new ForayAttendanceRuleServiceImpl();
        ReflectionTestUtils.setField(impl, "ruleMapper", ruleMapper);
        ReflectionTestUtils.setField(impl, "ruleTargetMapper", targetMapper);
        ReflectionTestUtils.setField(impl, "deptApi", deptApi);
        ReflectionTestUtils.setField(impl, "adminUserApi", adminUserApi);
        ForayAttendanceWeekService weekService = mock(ForayAttendanceWeekService.class);
        ReflectionTestUtils.setField(impl, "weekService", weekService);
        when(adminUserApi.getUserListByStatus(0)).thenReturn(CommonResult.success(users));
        // 每个周视图自带 userId：按用户编号桩，和传参顺序无关
        for (ForayAttendanceWeekRespVO week : weeks) {
            when(weekService.buildWeekView(week.getUserId(), LocalDate.of(2026, 12, 7))).thenReturn(week);
        }
        // 预览里每人都会解析一次档位：统一回落到 ALL 档 1800（week 未结算路径）
        when(ruleMapper.selectEnabledRules(anyLong(), anyCollection())).thenReturn(List.of(
                rule(1L, "default", ForayAttendanceRuleDO.APPLIES_TO_ALL, 0, 1800)));
        return impl;
    }

    private static ForayAttendanceWeekRespVO week13() {
        return week(13L, true, true);
    }

    private static ForayAttendanceWeekRespVO week(Long userId, boolean settled, boolean met) {
        ForayAttendanceWeekRespVO week = new ForayAttendanceWeekRespVO();
        week.setUserId(userId);
        week.setSettled(settled);
        week.setMetRequired(met);
        week.setWorkedMinutes(1800);
        week.setRequiredMinutesPerWeek(1800);
        week.setBaseRequiredMinutes(1800);
        week.setLeaveWorkdays(0);
        week.setLeaveDates(List.of());
        return week;
    }

    private static ForayAttendanceRuleTargetDO target(Long id, Long ruleId, String type, Long targetId) {
        return ForayAttendanceRuleTargetDO.builder()
                .id(id).ruleId(ruleId).targetType(type).targetId(targetId).build();
    }

    private static AdminUserRespDTO user(Long id, String nickname) {
        AdminUserRespDTO dto = new AdminUserRespDTO();
        dto.setId(id);
        dto.setNickname(nickname);
        dto.setDeptId(DEPT_ID);
        return dto;
    }

    private static ForayAttendanceRuleSaveReqVO saveReq(String grade, String appliesTo,
                                                        ForayAttendanceRuleSaveReqVO.Target... targets) {
        ForayAttendanceRuleSaveReqVO reqVO = new ForayAttendanceRuleSaveReqVO();
        reqVO.setName("档位");
        reqVO.setGrade(grade);
        reqVO.setRequiredMinutesPerWeek(1800);
        reqVO.setAppliesTo(appliesTo);
        // 注意不能用 Arrays.asList 直接包：数组元素是可变参数收集来的，语义上没问题，
        // 但这里显式复制成 ArrayList，保证 Service 的 in-place 归一回写能落到这同一个列表上
        reqVO.setTargets(new java.util.ArrayList<>(java.util.Arrays.asList(targets)));
        return reqVO;
    }

    // ==================== 辅助 ====================

    private static ForayAttendanceRuleDO rule(Long id, String grade, String appliesTo, Integer priority,
                                              Integer minutes) {
        return ForayAttendanceRuleDO.builder()
                .id(id).name(grade).grade(grade).appliesTo(appliesTo).priority(priority)
                .requiredMinutesPerWeek(minutes).status(ForayAttendanceRuleDO.STATUS_ENABLE).build();
    }

    private static Collection<Long> argThatContains(Long deptId) {
        return org.mockito.ArgumentMatchers.argThat((Collection<Long> ids) -> ids != null && ids.contains(deptId));
    }

    private static DeptRespDTO dept(Long id, String name) {
        DeptRespDTO dto = new DeptRespDTO();
        dto.setId(id);
        dto.setName(name);
        return dto;
    }

}