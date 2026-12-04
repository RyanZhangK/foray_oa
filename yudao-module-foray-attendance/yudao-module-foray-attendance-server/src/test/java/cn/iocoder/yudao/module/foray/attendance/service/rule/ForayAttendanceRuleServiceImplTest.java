package cn.iocoder.yudao.module.foray.attendance.service.rule;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceRuleDO;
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

import java.util.Collection;
import java.util.List;
import java.util.concurrent.Callable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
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