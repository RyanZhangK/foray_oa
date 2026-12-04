package cn.iocoder.yudao.module.foray.attendance.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.List;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.duty.vo.ForayAttendanceDutyCreateReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.duty.vo.ForayAttendanceDutyDayRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleUpdateReqVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceDutyDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceRuleDO;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceDutyMapper;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceRuleMapper;
import cn.iocoder.yudao.module.foray.attendance.enums.ForayAttendanceDutyModeEnum;
import cn.iocoder.yudao.module.foray.attendance.service.duty.ForayAttendanceDutyServiceImpl;
import cn.iocoder.yudao.module.foray.attendance.service.rule.ForayAttendanceRuleServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;

import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;

import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.DUTY_MODE_INVALID;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.RULE_NOT_EXISTS;

/**
 * 值日与规则服务测试（Mockito）。
 */
class ForayAttendanceDutyAndRuleServiceTest {

    private static final LocalDate MONDAY = LocalDate.of(2026, 11, 30);

    private final ForayAttendanceDutyMapper dutyMapper = mock(ForayAttendanceDutyMapper.class);
    private final ForayAttendanceRuleMapper ruleMapper = mock(ForayAttendanceRuleMapper.class);

    private ForayAttendanceDutyServiceImpl dutyService() {
        ForayAttendanceDutyServiceImpl service = new ForayAttendanceDutyServiceImpl();
        ReflectionTestUtils.setField(service, "dutyMapper", dutyMapper);
        return service;
    }

    private ForayAttendanceRuleServiceImpl ruleService() {
        ForayAttendanceRuleServiceImpl service = new ForayAttendanceRuleServiceImpl();
        ReflectionTestUtils.setField(service, "ruleMapper", ruleMapper);
        return service;
    }

    @Test
    @DisplayName("按日期排值日：同一人重复添加被跳过，其他人照常写入")
    void dateDutySkipsDuplicates() {
        ForayAttendanceDutyCreateReqVO reqVO = new ForayAttendanceDutyCreateReqVO();
        reqVO.setDutyDate(MONDAY);
        reqVO.setUserIds(List.of(1L, 2L, 1L));
        when(dutyMapper.selectByDutyDateAndUserId(MONDAY, 1L))
                .thenReturn(ForayAttendanceDutyDO.builder().id(9L).dutyDate(MONDAY).userId(1L).build());
        when(dutyMapper.selectByDutyDateAndUserId(MONDAY, 2L)).thenReturn(null);
        when(dutyMapper.insert(any(ForayAttendanceDutyDO.class))).thenReturn(1);

        assertEquals(1, dutyService().createDuty(reqVO));
        verify(dutyMapper, times(1)).insert(any(ForayAttendanceDutyDO.class));
        // L4：duty_key 是唯一索引 uk_duty_tenant_key_user 的一部分，写错等于唯一性静默失效
        org.mockito.ArgumentCaptor<ForayAttendanceDutyDO> captor =
                org.mockito.ArgumentCaptor.forClass(ForayAttendanceDutyDO.class);
        verify(dutyMapper).insert(captor.capture());
        assertEquals("D-2026-11-30", captor.getValue().getDutyKey());
    }

    @Test
    @DisplayName("按星期排值日：duty_date 必须留空，否则同一行两种口径会打架")
    void weekdayDutyLeavesDateNull() {
        ForayAttendanceDutyCreateReqVO reqVO = new ForayAttendanceDutyCreateReqVO();
        reqVO.setWeekday(3);
        reqVO.setUserIds(List.of(5L));
        when(dutyMapper.selectByWeekdayAndUserId(3, 5L)).thenReturn(null);
        when(dutyMapper.insert(any(ForayAttendanceDutyDO.class))).thenReturn(1);

        assertEquals(1, dutyService().createDuty(reqVO));
        org.mockito.ArgumentCaptor<ForayAttendanceDutyDO> captor =
                org.mockito.ArgumentCaptor.forClass(ForayAttendanceDutyDO.class);
        verify(dutyMapper).insert(captor.capture());
        assertEquals(null, captor.getValue().getDutyDate());
        assertEquals(3, captor.getValue().getWeekday());
        assertEquals("W-3", captor.getValue().getDutyKey());
    }

    @Test
    @DisplayName("既没给日期也没给星期：拒绝")
    void dutyRequiresMode() {
        ForayAttendanceDutyCreateReqVO reqVO = new ForayAttendanceDutyCreateReqVO();
        reqVO.setUserIds(List.of(1L));
        ServiceException ex = assertThrows(ServiceException.class, () -> dutyService().createDuty(reqVO));
        assertEquals(DUTY_MODE_INVALID.getCode(), ex.getCode());
        verify(dutyMapper, never()).insert(any(ForayAttendanceDutyDO.class));
    }

    @Test
    @DisplayName("值日查询：当天有按日期安排时优先于按星期安排")
    void dutyOfDayPrefersDateRows() {
        LocalDate tuesday = MONDAY.plusDays(1); // 2026-12-01 周二 → weekday = 2
        when(dutyMapper.selectListByDutyDate(tuesday)).thenReturn(List.of(
                ForayAttendanceDutyDO.builder().dutyDate(tuesday).userId(7L).build()));
        when(dutyMapper.selectListByWeekday(2)).thenReturn(List.of(
                ForayAttendanceDutyDO.builder().weekday(2).userId(8L).build()));

        ForayAttendanceDutyDayRespVO respVO = dutyService().getDutyOfDay(tuesday);
        assertEquals(ForayAttendanceDutyModeEnum.DATE.getMode(), respVO.getMode());
        assertEquals(List.of(7L), respVO.getUserIds());
    }

    @Test
    @DisplayName("值日查询：当天没有按日期安排时回落到按星期安排")
    void dutyOfDayFallsBackToWeekday() {
        LocalDate tuesday = MONDAY.plusDays(1);
        when(dutyMapper.selectListByDutyDate(tuesday)).thenReturn(List.of());
        when(dutyMapper.selectListByWeekday(2)).thenReturn(List.of(
                ForayAttendanceDutyDO.builder().weekday(2).userId(8L).build()));

        ForayAttendanceDutyDayRespVO respVO = dutyService().getDutyOfDay(tuesday);
        assertEquals(ForayAttendanceDutyModeEnum.WEEKDAY.getMode(), respVO.getMode());
        assertEquals(List.of(8L), respVO.getUserIds());
        assertEquals(tuesday, respVO.getDutyDate());
    }

    @Test
    @DisplayName("删除不存在的值日：报业务错误")
    void deleteMissingDuty() {
        when(dutyMapper.selectById(404L)).thenReturn(null);
        assertEquals(cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.DUTY_NOT_EXISTS.getCode(),
                assertThrows(ServiceException.class, () -> dutyService().deleteDuty(404L)).getCode());
    }

    // ==================== 规则 ====================

    @Test
    @DisplayName("规则读取：本租户启用规则优先，分钟数直接作为阈值")
    void effectiveRuleFromMapper() {
        // 档位引入后「默认档」只认本租户 applies_to='ALL' 的那一批（不再是「第一条启用规则」）；
        // 多条时按 priority 大者 → 分钟内大者取一条，故这里桩 selectAllApplicableRules
        when(ruleMapper.selectAllApplicableRules()).thenReturn(java.util.List.of(ForayAttendanceRuleDO.builder()
                .id(1L).appliesTo(ForayAttendanceRuleDO.APPLIES_TO_ALL)
                .requiredMinutesPerWeek(2400).status(0).build()));
        assertEquals(2400, ruleService().getRequiredMinutesPerWeek());
    }

    @Test
    @DisplayName("规则读取：一条都没有时回落 1800 兜底并告警，而不是 0")
    void effectiveRuleFallsBackToDefault() {
        when(ruleMapper.selectAllApplicableRules()).thenReturn(java.util.List.of());
        when(ruleMapper.selectDefaultGlobalRule()).thenReturn(null);
        try (MockedStatic<TenantUtils> tenant = Mockito.mockStatic(TenantUtils.class)) {
            tenant.when(() -> TenantUtils.executeIgnore(any(java.util.concurrent.Callable.class)))
                    .thenAnswer(invocation -> ((java.util.concurrent.Callable<?>) invocation.getArgument(0)).call());
            assertEquals(1800, ruleService().getRequiredMinutesPerWeek());
        }
    }

    // 规则 CRUD（createRule / updateRule / deleteRule / getRuleList / getEffectPreview）此前由
    // be-core 冻结签名、be-api 负责实现，两边都没落地，运行期一律抛 UnsupportedOperationException。
    // 现已在 ForayAttendanceRuleServiceImpl 中实现，本组用例改为验证真实行为：
    // 「改不存在的规则」必须显式报「规则不存在」，而不是静默成功或 NPE。
    @Test
    @DisplayName("规则写入：更新不存在的档位报 ATTENDANCE_RULE_NOT_EXISTS，不静默成功")
    void updateRuleRejectsMissingRule() {
        when(ruleMapper.selectByIdForUpdate(99999L)).thenReturn(null);
        cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleSaveReqVO reqVO =
                new cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleSaveReqVO();
        reqVO.setId(99999L);
        reqVO.setName("不存在的档位");
        reqVO.setRequiredMinutesPerWeek(1500);
        reqVO.setAppliesTo("ALL");
        cn.iocoder.yudao.framework.common.exception.ServiceException ex =
                assertThrows(cn.iocoder.yudao.framework.common.exception.ServiceException.class,
                        () -> ruleService().updateRule(reqVO));
        assertEquals(1_030_001_052, ex.getCode());
    }

    @Test
    @DisplayName("规则删除：默认档（grade=default 且 appliesTo=ALL）拒绝删除")
    void deleteRuleRejectsDefaultGrade() {
        when(ruleMapper.selectByIdForUpdate(1L)).thenReturn(ForayAttendanceRuleDO.builder()
                .id(1L).grade("default").appliesTo(ForayAttendanceRuleDO.APPLIES_TO_ALL)
                .requiredMinutesPerWeek(1800).status(0).build());
        cn.iocoder.yudao.framework.common.exception.ServiceException ex =
                assertThrows(cn.iocoder.yudao.framework.common.exception.ServiceException.class,
                        () -> ruleService().deleteRule(1L));
        assertEquals(1_030_001_053, ex.getCode());
    }
}