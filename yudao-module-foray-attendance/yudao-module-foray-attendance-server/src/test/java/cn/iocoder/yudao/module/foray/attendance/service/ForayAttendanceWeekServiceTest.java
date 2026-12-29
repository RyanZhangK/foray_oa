package cn.iocoder.yudao.module.foray.attendance.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendanceCalculator;
import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendancePunchRow;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceSettleResultRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceWeekPageReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceWeekRespVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceDayRowDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceLeaveDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendancePunchDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceRuleDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceSettlementLogDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceWeeklySummaryDO;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceDayRowMapper;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceLeaveMapper;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendancePunchMapper;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceSettlementLogMapper;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceWeeklySummaryMapper;
import cn.iocoder.yudao.module.foray.attendance.service.duty.ForayAttendanceDutyService;
import cn.iocoder.yudao.module.foray.attendance.service.rule.ForayAttendanceRuleResolution;
import cn.iocoder.yudao.module.foray.attendance.service.rule.ForayAttendanceRuleService;
import cn.iocoder.yudao.module.foray.attendance.service.rule.ForayAttendanceRuleServiceImpl;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceSettlementSourceEnum;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceSessionLoader;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceUserWeek;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceWeekServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import com.baomidou.mybatisplus.core.metadata.IPage;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.mapping.SqlSource;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.scripting.xmltags.XMLLanguageDriver;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 周结算 Service 的行为测试（Mockito，不连库）。
 *
 * <p>覆盖的是「结算语义」而不是「SQL 是否正确」：快照只追加、指纹未变不新增、
 * 单用户失败隔离、整周请假、跨日切分。断言都打在"插入了几条、版本号是多少、数字对不对"上。
 */
class ForayAttendanceWeekServiceTest {

    private static final LocalDate MONDAY = LocalDate.of(2026, 11, 30);
    private static final Long USER_ID = 1024L;

    private final ForayAttendancePunchMapper punchMapper = mock(ForayAttendancePunchMapper.class);
    private final ForayAttendanceLeaveMapper leaveMapper = mock(ForayAttendanceLeaveMapper.class);
    private final ForayAttendanceWeeklySummaryMapper summaryMapper = mock(ForayAttendanceWeeklySummaryMapper.class);
    private final ForayAttendanceDayRowMapper dayRowMapper = mock(ForayAttendanceDayRowMapper.class);
    private final ForayAttendanceSettlementLogMapper settlementLogMapper = mock(ForayAttendanceSettlementLogMapper.class);
    private final ForayAttendanceRuleService ruleService = mock(ForayAttendanceRuleService.class);
    private final ForayAttendanceDutyService dutyService = mock(ForayAttendanceDutyService.class);

    private ForayAttendanceWeekServiceImpl weekService;

    @BeforeEach
    void setUp() {
        weekService = new ForayAttendanceWeekServiceImpl();
        ReflectionTestUtils.setField(weekService, "punchMapper", punchMapper);
        ReflectionTestUtils.setField(weekService, "leaveMapper", leaveMapper);
        ReflectionTestUtils.setField(weekService, "summaryMapper", summaryMapper);
        ReflectionTestUtils.setField(weekService, "dayRowMapper", dayRowMapper);
        ReflectionTestUtils.setField(weekService, "settlementLogMapper", settlementLogMapper);
        ReflectionTestUtils.setField(weekService, "ruleService", ruleService);
        ReflectionTestUtils.setField(weekService, "dutyService", dutyService);
        // R2：生产环境 self 是 Spring 事务代理；纯 Mockito 单测无代理，指向自身以保持语义
        ReflectionTestUtils.setField(weekService, "self", weekService);
        // t8：结算/预览改走统一会话加载器；用真实组件 + 同一 punchMapper mock，保持既有桩语义
        ForayAttendanceSessionLoader sessionLoader = new ForayAttendanceSessionLoader();
        ReflectionTestUtils.setField(sessionLoader, "punchMapper", punchMapper);
        ReflectionTestUtils.setField(weekService, "sessionLoader", sessionLoader);

        // 生产路径已改为「按用户解析档位」，默认档 stub 只留给 Controller 的 /effective 端点
        when(ruleService.resolveForUser(anyLong()))
                .thenReturn(new ForayAttendanceRuleResolution(1800, 1L, "default", "ALL"));
        when(ruleService.getEffectiveRule()).thenReturn(ForayAttendanceRuleDO.builder()
                .id(1L).name("default").requiredMinutesPerWeek(1800).status(0).build());
        AtomicLong ids = new AtomicLong(1000);
        when(summaryMapper.insert(any(ForayAttendanceWeeklySummaryDO.class))).thenAnswer(invocation -> {
            ForayAttendanceWeeklySummaryDO record = invocation.getArgument(0);
            record.setId(ids.incrementAndGet());
            return 1;
        });
        when(dayRowMapper.insert(any(ForayAttendanceDayRowDO.class))).thenAnswer(invocation -> {
            ForayAttendanceDayRowDO row = invocation.getArgument(0);
            row.setId(ids.incrementAndGet());
            return 1;
        });
        when(settlementLogMapper.insert(any(ForayAttendanceSettlementLogDO.class))).thenReturn(1);
        // R2-2：默认「没有请假」，而不是依赖生产代码对 null 的兜底——
        // 否则哪天生产去掉了 null 保护，这里会以 NPE 的形式惊动无关的用例
        when(leaveMapper.selectListByUserIdAndDateRange(anyLong(), any(), any())).thenReturn(List.of());
    }

    // ==================== 快照追加 ====================

    @Test
    @DisplayName("首次结算：写入版本 1 + 7 行逐日明细")
    void firstSettlementCreatesVersionOneWithSevenDayRows() {
        stubPunches(USER_ID, thirtyHours(MONDAY));
        stubLeaves(USER_ID, List.of());
        when(summaryMapper.selectByFingerprint(eq(USER_ID), eq(MONDAY), anyLong(), any(), anyInt(), any())).thenReturn(null);
        when(summaryMapper.selectListByUserIdAndWeekStart(USER_ID, MONDAY)).thenReturn(List.of());

        ForayAttendanceWeeklySummaryDO summary = weekService.settleUserWeek(USER_ID, MONDAY.plusDays(3),
                ForayAttendanceSettlementSourceEnum.JOB.getSource());

        assertEquals(1, summary.getCalculationVersion());
        assertEquals(MONDAY, summary.getWeekStartDate());
        assertEquals(MONDAY.plusDays(6), summary.getWeekEndDate());
        assertEquals(1800, summary.getWorkedMinutes());
        assertEquals(0, new BigDecimal("30.0000").compareTo(summary.getWorkedHours()));
        assertEquals(1800, summary.getRequiredMinutesPerWeek());
        // 口径变更（> → >=）：恰好 30 小时即达标
        assertTrue(summary.getMetRequired(), "恰好 30 小时达标（>=）");
        assertEquals(1, summary.getSettlementSource());
        assertNotNull(summary.getPunchFingerprint());
        ArgumentCaptor<ForayAttendanceDayRowDO> rows = ArgumentCaptor.forClass(ForayAttendanceDayRowDO.class);
        verify(dayRowMapper, times(7)).insert(rows.capture());
        assertEquals(7, rows.getAllValues().stream().map(ForayAttendanceDayRowDO::getWorkDate).distinct().count());
        assertEquals(summary.getId(), rows.getAllValues().get(0).getSummaryId());
    }

    @Test
    @DisplayName("指纹未变：不新增版本，直接复用已有快照（重复执行 Job 安全）")
    void unchangedFingerprintReusesExistingVersion() {
        stubPunches(USER_ID, thirtyHours(MONDAY));
        stubLeaves(USER_ID, List.of());
        ForayAttendanceWeeklySummaryDO existing = ForayAttendanceWeeklySummaryDO.builder()
                .id(500L).userId(USER_ID).weekStartDate(MONDAY).calculationVersion(1).build();
        when(summaryMapper.selectByFingerprint(eq(USER_ID), eq(MONDAY), anyLong(), any(), anyInt(), any())).thenReturn(existing);

        ForayAttendanceWeeklySummaryDO result = weekService.settleUserWeek(USER_ID, MONDAY,
                ForayAttendanceSettlementSourceEnum.JOB.getSource());

        assertEquals(500L, result.getId());
        verify(summaryMapper, never()).insert(any(ForayAttendanceWeeklySummaryDO.class));
        verify(dayRowMapper, never()).insert(any(ForayAttendanceDayRowDO.class));
    }

    @Test
    @DisplayName("打卡变了：追加版本 2，且从不更新/删除旧快照")
    void changedPunchAppendsNewVersionWithoutTouchingOldOne() {
        stubPunches(USER_ID, thirtyHours(MONDAY));
        stubLeaves(USER_ID, List.of());
        when(summaryMapper.selectByFingerprint(eq(USER_ID), eq(MONDAY), anyLong(), any(), anyInt(), any())).thenReturn(null);
        ForayAttendanceWeeklySummaryDO version1 = ForayAttendanceWeeklySummaryDO.builder()
                .id(1L).userId(USER_ID).weekStartDate(MONDAY).calculationVersion(1).build();
        ForayAttendanceWeeklySummaryDO version2 = ForayAttendanceWeeklySummaryDO.builder()
                .id(2L).userId(USER_ID).weekStartDate(MONDAY).calculationVersion(2).build();
        when(summaryMapper.selectListByUserIdAndWeekStart(USER_ID, MONDAY)).thenReturn(List.of(version1, version2));

        ForayAttendanceWeeklySummaryDO result = weekService.settleUserWeek(USER_ID, MONDAY,
                ForayAttendanceSettlementSourceEnum.MANUAL.getSource());

        assertEquals(3, result.getCalculationVersion());
        assertEquals(2, result.getSettlementSource());
        verify(summaryMapper, never()).updateById(any(ForayAttendanceWeeklySummaryDO.class));
        verify(summaryMapper, never()).deleteById(anyLong());
        verify(summaryMapper).insert(any(ForayAttendanceWeeklySummaryDO.class));
    }

    @Test
    @DisplayName("周日新增会话：变更重算追加正确指纹的版本，相同事实重跑复用它")
    void sundayPunchesAppendOneVersionAndAreIdempotentOnRecalculation() {
        LocalDate saturday = MONDAY.plusDays(5);
        LocalDate sunday = MONDAY.plusDays(6);
        ForayAttendancePunchDO saturdayIn = punchRow(1L, saturday.atTime(9, 0), 1);
        ForayAttendancePunchDO saturdayOut = punchRow(2L, saturday.atTime(10, 0), 2);
        ForayAttendancePunchDO sundayIn = punchRow(3L, sunday.atTime(9, 0), 1);
        ForayAttendancePunchDO sundayOut = punchRow(4L, sunday.atTime(11, 0), 2);
        String originalFingerprint = ForayAttendanceCalculator.fingerprint(List.of(
                new ForayAttendancePunchRow(saturdayIn.getPunchTime(), saturdayOut.getPunchTime())), List.of());
        String changedFingerprint = ForayAttendanceCalculator.fingerprint(List.of(
                new ForayAttendancePunchRow(saturdayIn.getPunchTime(), saturdayOut.getPunchTime()),
                new ForayAttendancePunchRow(sundayIn.getPunchTime(), sundayOut.getPunchTime())), List.of());
        stubPunches(USER_ID, List.of(saturdayIn, saturdayOut));
        ForayAttendanceWeeklySummaryDO original = weekService.settleUserWeek(USER_ID, MONDAY,
                ForayAttendanceSettlementSourceEnum.JOB.getSource());
        assertEquals(1, original.getCalculationVersion());
        assertEquals(60, original.getWorkedMinutes());
        assertEquals(originalFingerprint, original.getPunchFingerprint());
        when(summaryMapper.selectLatestByUserIdAndWeekStart(USER_ID, MONDAY)).thenReturn(original);
        when(summaryMapper.selectListByUserIdAndWeekStart(USER_ID, MONDAY)).thenReturn(List.of(original));
        when(summaryMapper.selectByFingerprint(USER_ID, MONDAY, 1L, 1800, 1800, originalFingerprint))
                .thenReturn(original);
        stubPunches(USER_ID, List.of(saturdayIn, saturdayOut, sundayIn, sundayOut));
        var target = List.of(new ForayAttendanceUserWeek(USER_ID, MONDAY));

        ForayAttendanceSettleResultRespVO changed = weekService.recalculateSettledUserWeeks(target);

        assertEquals(0, changed.getFailedUsers());
        assertEquals(1, changed.getCreatedVersions());
        ArgumentCaptor<ForayAttendanceWeeklySummaryDO> summaries =
                ArgumentCaptor.forClass(ForayAttendanceWeeklySummaryDO.class);
        verify(summaryMapper, times(2)).insert(summaries.capture());
        ForayAttendanceWeeklySummaryDO updated = summaries.getAllValues().get(1);
        assertEquals(2, updated.getCalculationVersion());
        assertEquals(180, updated.getWorkedMinutes());
        assertEquals(changedFingerprint, updated.getPunchFingerprint());
        assertNotEquals(original.getPunchFingerprint(), updated.getPunchFingerprint());
        ArgumentCaptor<ForayAttendanceDayRowDO> rows = ArgumentCaptor.forClass(ForayAttendanceDayRowDO.class);
        verify(dayRowMapper, times(14)).insert(rows.capture());
        List<ForayAttendanceDayRowDO> sundays = rows.getAllValues().stream()
                .filter(row -> sunday.equals(row.getWorkDate())).toList();
        assertEquals(2, sundays.size());
        assertEquals(original.getId(), sundays.get(0).getSummaryId());
        assertEquals(0, sundays.get(0).getWorkedSeconds());
        assertEquals(updated.getId(), sundays.get(1).getSummaryId());
        assertEquals(7200, sundays.get(1).getWorkedSeconds());
        assertEquals(sundayIn.getPunchTime(), sundays.get(1).getFirstCheckInAt());
        assertEquals(sundayOut.getPunchTime(), sundays.get(1).getLastCheckOutAt());

        when(summaryMapper.selectLatestByUserIdAndWeekStart(USER_ID, MONDAY)).thenReturn(updated);
        when(summaryMapper.selectByFingerprint(USER_ID, MONDAY, 1L, 1800, 1800, changedFingerprint))
                .thenReturn(updated);
        ForayAttendanceSettleResultRespVO unchanged = weekService.recalculateSettledUserWeeks(target);
        assertEquals(0, unchanged.getFailedUsers());
        assertEquals(0, unchanged.getCreatedVersions());
        assertEquals(1, unchanged.getReusedVersions());
        verify(summaryMapper, times(2)).insert(any(ForayAttendanceWeeklySummaryDO.class));
        verify(dayRowMapper, times(14)).insert(any(ForayAttendanceDayRowDO.class));
        verify(summaryMapper, never()).updateById(any(ForayAttendanceWeeklySummaryDO.class));
        verify(summaryMapper, never()).deleteById(anyLong());
        assertEquals(originalFingerprint, original.getPunchFingerprint());
        assertEquals(60, original.getWorkedMinutes());
    }

    @Test
    @DisplayName("周预览：周日工时和指纹使用实时会话，但不写结算")
    void unsettledPreviewIncludesSundayWithoutWritingSnapshot() {
        LocalDate sunday = MONDAY.plusDays(6);
        LocalDateTime in = sunday.atTime(9, 0);
        LocalDateTime out = sunday.atTime(11, 0);
        stubPunches(USER_ID, List.of(punchRow(1L, in, 1), punchRow(2L, out, 2)));

        ForayAttendanceWeekRespVO preview = weekService.buildWeekView(USER_ID, MONDAY);

        assertFalse(preview.getSettled());
        assertEquals(120, preview.getWorkedMinutes());
        assertEquals(ForayAttendanceCalculator.fingerprint(List.of(new ForayAttendancePunchRow(in, out)), List.of()),
                preview.getPunchFingerprint());
        verify(summaryMapper, never()).insert(any(ForayAttendanceWeeklySummaryDO.class));
        verify(dayRowMapper, never()).insert(any(ForayAttendanceDayRowDO.class));
    }

    @Test
    @DisplayName("并发结算撞唯一键：回落到赢家版本，不报错")
    void concurrentSettlementFallsBackToWinnerVersion() {
        stubPunches(USER_ID, thirtyHours(MONDAY));
        stubLeaves(USER_ID, List.of());
        when(summaryMapper.selectByFingerprint(eq(USER_ID), eq(MONDAY), anyLong(), any(), anyInt(), any())).thenReturn(null);
        when(summaryMapper.selectListByUserIdAndWeekStart(USER_ID, MONDAY)).thenReturn(List.of());
        when(summaryMapper.insert(any(ForayAttendanceWeeklySummaryDO.class)))
                .thenThrow(new DuplicateKeyException("uk_summary_tenant_user_week_version"));
        ForayAttendanceWeeklySummaryDO winner = ForayAttendanceWeeklySummaryDO.builder()
                .id(900L).userId(USER_ID).weekStartDate(MONDAY).calculationVersion(1).build();
        when(summaryMapper.selectLatestByUserIdAndWeekStart(USER_ID, MONDAY)).thenReturn(winner);

        ForayAttendanceWeeklySummaryDO result = weekService.settleUserWeek(USER_ID, MONDAY,
                ForayAttendanceSettlementSourceEnum.JOB.getSource());

        assertEquals(900L, result.getId());
        verify(dayRowMapper, never()).insert(any(ForayAttendanceDayRowDO.class));
    }

    // ==================== 口径 ====================

    @Test
    @DisplayName("整周请假：on_leave 置位、达标、0 异常、不计工时")
    void fullWeekLeaveSettlesAsMet() {
        stubPunches(USER_ID, List.of());
        List<LocalDate> leave = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            leave.add(MONDAY.plusDays(i));
        }
        stubLeaves(USER_ID, leave);
        when(summaryMapper.selectByFingerprint(eq(USER_ID), eq(MONDAY), anyLong(), any(), anyInt(), any())).thenReturn(null);
        when(summaryMapper.selectListByUserIdAndWeekStart(USER_ID, MONDAY)).thenReturn(List.of());

        ForayAttendanceWeeklySummaryDO summary = weekService.settleUserWeek(USER_ID, MONDAY,
                ForayAttendanceSettlementSourceEnum.JOB.getSource());

        assertTrue(summary.getOnLeave());
        assertEquals(7, summary.getLeaveDays());
        assertTrue(summary.getMetRequired());
        assertEquals(0, summary.getWorkedMinutes());
        assertEquals(0, summary.getAnomalyDays());
    }

    @Test
    @DisplayName("跨日会话：周一 21:00 → 周二 05:00 切分成 3 + 5 小时，逐日明细各自落库")
    void overnightSessionIsSplitAcrossDayRows() {
        LocalDateTime in = LocalDateTime.of(MONDAY, LocalTime.of(21, 0));
        LocalDateTime out = LocalDateTime.of(MONDAY.plusDays(1), LocalTime.of(5, 0));
        // 跨日会话按「签到 → 下一条签退」配对：两条签退之间的 1 秒缝隙不是工时
        stubPunches(USER_ID, List.of(punchRow(1L, in, 1), punchRow(2L, out, 2)));
        stubLeaves(USER_ID, List.of());
        when(summaryMapper.selectByFingerprint(eq(USER_ID), eq(MONDAY), anyLong(), any(), anyInt(), any())).thenReturn(null);
        when(summaryMapper.selectListByUserIdAndWeekStart(USER_ID, MONDAY)).thenReturn(List.of());

        ForayAttendanceWeeklySummaryDO summary = weekService.settleUserWeek(USER_ID, MONDAY,
                ForayAttendanceSettlementSourceEnum.JOB.getSource());

        // 21:00→24:00 = 3 小时，00:00→05:00 = 5 小时，合计 8 小时 = 480 分钟
        assertEquals(480, summary.getWorkedMinutes());
        assertEquals(0, new BigDecimal("8.0000").compareTo(summary.getWorkedHours()));
        assertEquals(0, summary.getAnomalyDays());
        ArgumentCaptor<ForayAttendanceDayRowDO> rows = ArgumentCaptor.forClass(ForayAttendanceDayRowDO.class);
        verify(dayRowMapper, times(7)).insert(rows.capture());
        ForayAttendanceDayRowDO monday = rows.getAllValues().get(0);
        ForayAttendanceDayRowDO tuesday = rows.getAllValues().get(1);
        assertEquals(MONDAY, monday.getWorkDate());
        assertEquals(0, new BigDecimal("3.0000").compareTo(monday.getWorkedHours()));
        assertEquals(3 * 3600, monday.getWorkedSeconds());
        assertEquals(MONDAY.plusDays(1), tuesday.getWorkDate());
        assertEquals(0, new BigDecimal("5.0000").compareTo(tuesday.getWorkedHours()));
        assertEquals(in, monday.getFirstCheckInAt());
        assertEquals(out, tuesday.getLastCheckOutAt());
    }

    @Test
    @DisplayName("缺签退：异常天数计入快照，工时不虚增")
    void missingCheckOutMarksAnomaly() {
        LocalDateTime in = LocalDateTime.of(MONDAY, LocalTime.of(16, 0));
        LocalDateTime out = LocalDateTime.of(MONDAY, LocalTime.of(12, 0));
        // 上午这段正常闭合（3 小时）；下午 16:00 签了到却没签退 → 这天记 1 个异常
        List<ForayAttendancePunchDO> punches = new ArrayList<>(slice(MONDAY, "09:00", "12:00"));
        punches.add(punchRow(2L, in, 1));
        stubPunches(USER_ID, punches);
        stubLeaves(USER_ID, List.of());
        when(summaryMapper.selectByFingerprint(eq(USER_ID), eq(MONDAY), anyLong(), any(), anyInt(), any())).thenReturn(null);
        when(summaryMapper.selectListByUserIdAndWeekStart(USER_ID, MONDAY)).thenReturn(List.of());

        ForayAttendanceWeeklySummaryDO summary = weekService.settleUserWeek(USER_ID, MONDAY,
                ForayAttendanceSettlementSourceEnum.JOB.getSource());

        // 09:00→12:00 这一段闭合，计 3 小时；10:00 的签到没有签退 → 0 小时 + 1 个异常日
        assertEquals(180, summary.getWorkedMinutes());
        assertEquals(1, summary.getAnomalyDays());
        assertNotNull(out);
    }

    @Test
    @DisplayName("阈值来自规则表：规则改成 2400 时，30 小时不达标")
    void thresholdComesFromRule() {
        when(ruleService.resolveForUser(anyLong()))
                .thenReturn(new ForayAttendanceRuleResolution(2400, 9L, "manager", "DEPT:103"));
        stubPunches(USER_ID, thirtyHours(MONDAY));
        stubLeaves(USER_ID, List.of());
        when(summaryMapper.selectByFingerprint(eq(USER_ID), eq(MONDAY), anyLong(), any(), anyInt(), any())).thenReturn(null);
        when(summaryMapper.selectListByUserIdAndWeekStart(USER_ID, MONDAY)).thenReturn(List.of());

        ForayAttendanceWeeklySummaryDO summary = weekService.settleUserWeek(USER_ID, MONDAY,
                ForayAttendanceSettlementSourceEnum.JOB.getSource());

        assertEquals(2400, summary.getRequiredMinutesPerWeek());
        assertEquals(9L, summary.getRuleId());
        assertFalse(summary.getMetRequired());
    }

    // ==================== 批量结算 ====================

    @Test
    @DisplayName("批量结算：单用户失败不影响其他人，失败者记入批次日志")
    void batchSettlementIsolatesFailures() {
        LocalDate start = MONDAY;
        LocalDateTime from = ForayAttendanceCalculator.weekBegin(start);
        LocalDateTime to = ForayAttendanceCalculator.weekEndExclusive(start);
        when(punchMapper.selectDistinctUserIdsByTimeRange(eq(from), eq(to))).thenReturn(List.of(1L, 2L));
        when(leaveMapper.selectDistinctUserIdsByDateRange(eq(start), eq(start.plusDays(6))))
                .thenReturn(List.of(3L));
        // 用户 1、3 正常；用户 2 的数据有问题（规则缺失 + 打卡查询抛异常）
        when(punchMapper.selectListByUserIdAndTimeRange(eq(1L), any(), any()))
                .thenReturn(thirtyHours(start));
        when(punchMapper.selectListByUserIdAndTimeRange(eq(3L), any(), any())).thenReturn(List.of());
        when(punchMapper.selectListByUserIdAndTimeRange(eq(2L), any(), any()))
                .thenThrow(new IllegalStateException("bad data"));
        when(leaveMapper.selectListByUserIdAndDateRange(eq(1L), any(), any())).thenReturn(List.of());
        when(leaveMapper.selectListByUserIdAndDateRange(eq(3L), any(), any())).thenReturn(List.of(
                leaveRow(start), leaveRow(start.plusDays(1)), leaveRow(start.plusDays(2)), leaveRow(start.plusDays(3)),
                leaveRow(start.plusDays(4)), leaveRow(start.plusDays(5)), leaveRow(start.plusDays(6))));
        when(summaryMapper.selectByFingerprint(any(), any(), anyLong(), any(), anyInt(), any())).thenReturn(null);
        when(summaryMapper.selectListByUserIdAndWeekStart(any(), any())).thenReturn(List.of());

        ForayAttendanceSettleResultRespVO result = weekService.settleWeekForTenant(start,
                ForayAttendanceSettlementSourceEnum.JOB.getSource(), 1L);

        assertEquals(3, result.getUserTotal());
        assertEquals(2, result.getCreatedVersions());
        assertEquals(0, result.getReusedVersions());
        assertEquals(1, result.getFailedUsers());
        assertEquals(List.of(2L), result.getFailedUserIds());
        verify(settlementLogMapper).insert(any(ForayAttendanceSettlementLogDO.class));
    }

    @Test
    @DisplayName("重复执行批量结算：全部复用、0 新增版本")
    void repeatedBatchSettlementCreatesNoNewVersions() {
        LocalDateTime from = ForayAttendanceCalculator.weekBegin(MONDAY);
        LocalDateTime to = ForayAttendanceCalculator.weekEndExclusive(MONDAY);
        when(punchMapper.selectDistinctUserIdsByTimeRange(eq(from), eq(to))).thenReturn(List.of(USER_ID));
        when(leaveMapper.selectDistinctUserIdsByDateRange(any(), any())).thenReturn(List.of());
        when(punchMapper.selectListByUserIdAndTimeRange(eq(USER_ID), any(), any())).thenReturn(thirtyHours(MONDAY));
        when(leaveMapper.selectListByUserIdAndDateRange(eq(USER_ID), any(), any())).thenReturn(List.of());
        ForayAttendanceWeeklySummaryDO existing = ForayAttendanceWeeklySummaryDO.builder()
                .id(700L).userId(USER_ID).weekStartDate(MONDAY).calculationVersion(1).build();
        when(summaryMapper.selectByFingerprint(eq(USER_ID), eq(MONDAY), anyLong(), any(), anyInt(), any())).thenReturn(existing);
        when(summaryMapper.selectLatestByUserIdAndWeekStart(USER_ID, MONDAY)).thenReturn(existing);

        ForayAttendanceSettleResultRespVO result = weekService.settleWeekForTenant(MONDAY,
                ForayAttendanceSettlementSourceEnum.JOB.getSource(), 1L);

        assertEquals(0, result.getCreatedVersions());
        assertEquals(1, result.getReusedVersions());
        verify(summaryMapper, never()).insert(any(ForayAttendanceWeeklySummaryDO.class));
        verify(dayRowMapper, never()).insert(any(ForayAttendanceDayRowDO.class));
    }

    @Test
    @DisplayName("没人打卡也没人请假：仍然写入一条批次日志（0 人也要留痕）")
    void emptyBatchStillWritesLog() {
        when(punchMapper.selectDistinctUserIdsByTimeRange(any(), any())).thenReturn(List.of());
        when(leaveMapper.selectDistinctUserIdsByDateRange(any(), any())).thenReturn(List.of());

        ForayAttendanceSettleResultRespVO result = weekService.settleWeekForTenant(MONDAY,
                ForayAttendanceSettlementSourceEnum.JOB.getSource(), 1L);

        assertEquals(0, result.getUserTotal());
        ArgumentCaptor<ForayAttendanceSettlementLogDO> captor =
                ArgumentCaptor.forClass(ForayAttendanceSettlementLogDO.class);
        verify(settlementLogMapper).insert(captor.capture());
        assertEquals(MONDAY, captor.getValue().getWeekStartDate());
        assertEquals(1, captor.getValue().getTriggerSource());
        assertNotNull(captor.getValue().getEndTime());
    }

    @Test
    @DisplayName("版本号取已有最大值 +1，不因中间版本缺失而回退")
    void versionIsMaxPlusOne() {
        stubPunches(USER_ID, thirtyHours(MONDAY));
        stubLeaves(USER_ID, List.of());
        when(summaryMapper.selectByFingerprint(eq(USER_ID), eq(MONDAY), anyLong(), any(), anyInt(), any())).thenReturn(null);
        when(summaryMapper.selectListByUserIdAndWeekStart(USER_ID, MONDAY)).thenReturn(List.of(
                ForayAttendanceWeeklySummaryDO.builder().id(1L).calculationVersion(1).build(),
                ForayAttendanceWeeklySummaryDO.builder().id(2L).calculationVersion(5).build()));

        ForayAttendanceWeeklySummaryDO summary = weekService.settleUserWeek(USER_ID, MONDAY,
                ForayAttendanceSettlementSourceEnum.MANUAL.getSource());
        assertEquals(6, summary.getCalculationVersion());
        assertNotEquals(1, summary.getCalculationVersion());
    }

    @Test
    @DisplayName("规则缺失时回落默认 1800 分钟，而不是算成全员达标")
    void missingRuleFallsBackToDefaultThreshold() {
        // 四级链路走到底仍为空时，Service 自身会给出 1800 / ruleId=0 的兜底结论
        when(ruleService.resolveForUser(anyLong()))
                .thenReturn(new ForayAttendanceRuleResolution(1800, 0L, "fallback", "FALLBACK"));
        stubPunches(USER_ID, List.of());
        stubLeaves(USER_ID, List.of());
        when(summaryMapper.selectByFingerprint(eq(USER_ID), eq(MONDAY), anyLong(), any(), anyInt(), any())).thenReturn(null);
        when(summaryMapper.selectListByUserIdAndWeekStart(USER_ID, MONDAY)).thenReturn(List.of());

        ForayAttendanceWeeklySummaryDO summary = weekService.settleUserWeek(USER_ID, MONDAY,
                ForayAttendanceSettlementSourceEnum.JOB.getSource());
        assertEquals(1800, summary.getRequiredMinutesPerWeek());
        // L1：规则整行缺失时写 0 哨兵而不是 NULL——快照必须能回答"这条结论是按哪条规则算的"
        assertEquals(ForayAttendanceRuleServiceImpl.FALLBACK_RULE_ID, summary.getRuleId());
        assertNotNull(summary.getRuleId());
        assertFalse(summary.getMetRequired());
    }

    // ==================== H1：单用户重算 ====================

    @Test
    @DisplayName("H1 单用户重算：首次落一个版本，重复执行不涨版本")
    void singleUserSettlementCreatesOneVersionAndIsIdempotent() {
        when(punchMapper.selectListByUserIdAndTimeRange(eq(USER_ID), any(), any())).thenReturn(thirtyHours(MONDAY));
        when(leaveMapper.selectListByUserIdAndDateRange(eq(USER_ID), any(), any())).thenReturn(List.of());
        // 用一个独立的 Mapper mock 模拟「库」：指纹相同的行确实能被查回来
        ForayAttendanceWeeklySummaryMapper db = mock(ForayAttendanceWeeklySummaryMapper.class);
        java.util.Map<String, ForayAttendanceWeeklySummaryDO> stored = new java.util.HashMap<>();
        AtomicLong versionIds = new AtomicLong(9000);
        // 复刻真实实现的判据：只与「最新版本」比对，而不是在历史里找同指纹
        when(db.selectByFingerprint(eq(USER_ID), eq(MONDAY), anyLong(), any(), anyInt(), any()))
                .thenAnswer(invocation -> {
                    ForayAttendanceWeeklySummaryDO latest = stored.values().stream()
                            .max(java.util.Comparator.comparing(ForayAttendanceWeeklySummaryDO::getId))
                            .orElse(null);
                    if (latest == null) {
                        return null;
                    }
                    return invocation.getArgument(5, String.class).equals(latest.getPunchFingerprint())
                            ? latest : null;
                });
        when(db.insert(any(ForayAttendanceWeeklySummaryDO.class))).thenAnswer(invocation -> {
            ForayAttendanceWeeklySummaryDO record = invocation.getArgument(0);
            record.setId(versionIds.incrementAndGet());
            stored.put(record.getPunchFingerprint(), record);
            return 1;
        });
        when(db.selectListByUserIdAndWeekStart(eq(USER_ID), eq(MONDAY)))
                .thenAnswer(invocation -> new ArrayList<>(stored.values()));
        when(db.selectLatestByUserIdAndWeekStart(eq(USER_ID), eq(MONDAY)))
                .thenAnswer(invocation -> stored.isEmpty() ? null
                        : new ArrayList<>(stored.values()).get(stored.size() - 1));
        ReflectionTestUtils.setField(weekService, "summaryMapper", db);

        ForayAttendanceSettleResultRespVO first = weekService.settleSingleUser(USER_ID, MONDAY,
                ForayAttendanceSettlementSourceEnum.JOB.getSource());
        assertEquals(1, first.getUserTotal());
        assertEquals(1, first.getCreatedVersions());
        assertEquals(0, first.getReusedVersions());
        assertEquals(0, first.getFailedUsers());
        assertEquals(1, stored.size(), "首次单用户结算只落一个版本");

        ForayAttendanceSettleResultRespVO second = weekService.settleSingleUser(USER_ID, MONDAY,
                ForayAttendanceSettlementSourceEnum.JOB.getSource());
        assertEquals(0, second.getCreatedVersions(), "重复执行不应新增版本");
        assertEquals(1, second.getReusedVersions());
        assertEquals(1, stored.size(), "重复执行不新增版本");
        verify(db, times(1)).insert(any(ForayAttendanceWeeklySummaryDO.class));
        // 单用户补算绝不该碰整租户结算路径
        verify(settlementLogMapper, never()).insert(any(ForayAttendanceSettlementLogDO.class));
    }

    // ==================== H3：GET /week/my 实时结算 ====================

    @Test
    @DisplayName("H3 无快照时 /week/my 先结算再返回：落 1 行且 settled=true，再调一次版本数仍为 1")
    void myWeekSettlesOnDemandWhenNoSnapshot() {
        when(punchMapper.selectListByUserIdAndTimeRange(eq(USER_ID), any(), any())).thenReturn(thirtyHours(MONDAY));
        when(leaveMapper.selectListByUserIdAndDateRange(eq(USER_ID), any(), any())).thenReturn(List.of());
        // 独立 mock 模拟「库」：第一次访问前没有任何版本，settle 落一版，第二次访问命中同指纹
        ForayAttendanceWeeklySummaryMapper db = mock(ForayAttendanceWeeklySummaryMapper.class);
        java.util.List<ForayAttendanceWeeklySummaryDO> versions = new java.util.ArrayList<>();
        AtomicLong versionIds = new AtomicLong(7000);
        when(db.selectLatestByUserIdAndWeekStart(eq(USER_ID), eq(MONDAY))).thenAnswer(invocation ->
                versions.isEmpty() ? null : versions.get(versions.size() - 1));
        // 复刻真实实现的判据：只与「最新版本」比对，而不是在历史里找同指纹
        when(db.selectByFingerprint(eq(USER_ID), eq(MONDAY), anyLong(), any(), anyInt(), any())).thenAnswer(invocation -> {
            if (versions.isEmpty()) {
                return null;
            }
            ForayAttendanceWeeklySummaryDO latest = versions.get(versions.size() - 1);
            String fingerprint = invocation.getArgument(5, String.class);
            return fingerprint.equals(latest.getPunchFingerprint()) ? latest : null;
        });
        when(db.insert(any(ForayAttendanceWeeklySummaryDO.class))).thenAnswer(invocation -> {
            ForayAttendanceWeeklySummaryDO record = invocation.getArgument(0);
            record.setId(versionIds.incrementAndGet());
            versions.add(record);
            return 1;
        });
        when(db.selectListByUserIdAndWeekStart(eq(USER_ID), eq(MONDAY)))
                .thenAnswer(invocation -> new ArrayList<>(versions));
        when(dayRowMapper.selectListBySummaryId(anyLong())).thenReturn(List.of());
        ReflectionTestUtils.setField(weekService, "summaryMapper", db);

        ForayAttendanceWeekRespVO first;
        ForayAttendanceWeekRespVO second;
        try (org.mockito.MockedStatic<SecurityFrameworkUtils> security =
                     org.mockito.Mockito.mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
            first = weekService.getMyWeek(MONDAY.plusDays(2));
            second = weekService.getMyWeek(MONDAY.plusDays(2));
        }

        assertEquals(1, versions.size(), "第一次访问即落一个版本");
        assertTrue(first.getSettled(), "契约：/week/my 返回的是结算结论，不是预览");
        assertEquals(versions.get(0).getId(), first.getSummaryId());
        assertEquals(1800, first.getWorkedMinutes());
        assertTrue(second.getSettled());
        assertEquals(1, versions.size(), "第二次访问指纹未变，版本数仍为 1");
        verify(db, times(1)).insert(any(ForayAttendanceWeeklySummaryDO.class));
    }

    @Test
    @DisplayName("P0-1 回归：结算后 /week/my 的 matchedBy 必须非空且等于结算时的命中依据")
    void myWeekReturnsMatchedByAfterSettle() {
        // 终审原始证据：GET /week/my?weekStart=2026-12-01 返回 matchedBy=null。
        // 根因是 getMyWeek 先 settle 再 buildWeekView，永远走已结算分支，
        // 而该分支只反查了 grade、没回填 matchedBy。这里从「落库」到「读回」整条链路断言一遍。
        when(ruleService.resolveForUser(USER_ID))
                .thenReturn(new ForayAttendanceRuleResolution(1800, 3L, "manager", "DEPT:103"));
        when(punchMapper.selectListByUserIdAndTimeRange(eq(USER_ID), any(), any())).thenReturn(thirtyHours(MONDAY));
        when(leaveMapper.selectListByUserIdAndDateRange(eq(USER_ID), any(), any())).thenReturn(List.of());
        ForayAttendanceWeeklySummaryMapper db = mock(ForayAttendanceWeeklySummaryMapper.class);
        List<ForayAttendanceWeeklySummaryDO> versions = new ArrayList<>();
        AtomicLong versionIds = new AtomicLong(7100);
        when(db.selectLatestByUserIdAndWeekStart(eq(USER_ID), eq(MONDAY))).thenAnswer(invocation ->
                versions.isEmpty() ? null : versions.get(versions.size() - 1));
        when(db.selectByFingerprint(eq(USER_ID), eq(MONDAY), anyLong(), any(), anyInt(), any())).thenAnswer(invocation -> {
            if (versions.isEmpty()) {
                return null;
            }
            ForayAttendanceWeeklySummaryDO latest = versions.get(versions.size() - 1);
            String fingerprint = invocation.getArgument(5, String.class);
            return fingerprint.equals(latest.getPunchFingerprint()) ? latest : null;
        });
        when(db.insert(any(ForayAttendanceWeeklySummaryDO.class))).thenAnswer(invocation -> {
            ForayAttendanceWeeklySummaryDO record = invocation.getArgument(0);
            record.setId(versionIds.incrementAndGet());
            versions.add(record);
            return 1;
        });
        when(db.selectListByUserIdAndWeekStart(eq(USER_ID), eq(MONDAY)))
                .thenAnswer(invocation -> new ArrayList<>(versions));
        when(dayRowMapper.selectListBySummaryId(anyLong())).thenReturn(List.of());
        ReflectionTestUtils.setField(weekService, "summaryMapper", db);

        ForayAttendanceWeekRespVO respVO;
        try (org.mockito.MockedStatic<SecurityFrameworkUtils> security =
                     org.mockito.Mockito.mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
            respVO = weekService.getMyWeek(MONDAY);
        }

        assertEquals(1, versions.size(), "先结算落一版");
        // 落库侧：命中依据、档位键、口径都必须写进快照（而不是只存在于内存里的 resolution）
        ForayAttendanceWeeklySummaryDO stored = versions.get(0);
        assertEquals("DEPT:103", stored.getMatchedBy(), "matched_by 必须落库");
        assertEquals("manager", stored.getGrade(), "grade 必须落库");
        assertEquals("gte", stored.getCaliber(), "新结算一律写当前口径");
        // 读侧：已结算分支必须把这些值原样回填
        assertTrue(respVO.getSettled());
        assertNotNull(respVO.getMatchedBy(), "P0-1：已结算分支的 matchedBy 不能是 null");
        assertEquals("DEPT:103", respVO.getMatchedBy());
        assertEquals("manager", respVO.getGrade());
        assertEquals("gte", respVO.getCaliber());
        assertEquals("大于等于", respVO.getCaliberDesc());
        assertEquals(3L, respVO.getRuleId());
    }

    @Test
    @DisplayName("P1-2/P1-3 回归：加列前的历史快照（grade/matchedBy/caliber 全 null）如实返回 null")
    void myWeekKeepsNullsForLegacySnapshot() {
        // 模拟迁移前就存在、且没有被迁移打标的历史行：不能因为规则表里 id=1 叫 default
        // 就把这行显示成「默认档」，也不能凭空给出「大于等于」口径
        ForayAttendanceWeeklySummaryDO legacy = ForayAttendanceWeeklySummaryDO.builder()
                .id(900L).userId(USER_ID).weekStartDate(MONDAY).weekEndDate(MONDAY.plusDays(6))
                .calculationVersion(1).ruleId(1L).baseRequiredMinutesPerWeek(1800)
                .requiredMinutesPerWeek(1800).workedMinutes(0).workedHours(BigDecimal.ZERO)
                .anomalyMinutes(0).anomalyDays(0).leaveDays(0).onLeave(false)
                .metRequired(false).punchFingerprint("legacy").settlementSource(1).build();
        when(summaryMapper.selectLatestByUserIdAndWeekStart(USER_ID, MONDAY)).thenReturn(legacy);
        when(dayRowMapper.selectListBySummaryId(900L)).thenReturn(List.of());
        when(leaveMapper.selectListByUserIdAndDateRange(eq(USER_ID), any(), any())).thenReturn(List.of());
        // 规则表里 id=1 是 default 档——读侧不许拿它来填历史
        when(ruleService.getRule(1L)).thenReturn(ForayAttendanceRuleDO.builder()
                .id(1L).grade("default").appliesTo("ALL").requiredMinutesPerWeek(1800).build());

        ForayAttendanceWeekRespVO respVO = weekService.buildWeekView(USER_ID, MONDAY);

        assertEquals(1L, respVO.getRuleId());
        assertNull(respVO.getGrade());
        assertNull(respVO.getMatchedBy());
        assertNull(respVO.getCaliber());
        assertNull(respVO.getCaliberDesc());
        verify(ruleService, never()).getRule(anyLong());
    }

    @Test
    @DisplayName("H3 结算失败时降级为只读预览（settled=false），绝不落库")
    void myWeekFallsBackToPreviewWhenSettleFails() {
        // 让 settle 抛错、但预览还能跑：settle 里读规则时失败（第一次调用），预览随后能读到规则
        when(ruleService.resolveForUser(anyLong()))
                .thenThrow(new IllegalStateException("规则表不可用"))
                .thenReturn(new ForayAttendanceRuleResolution(1800, 1L, "default", "ALL"));
        when(summaryMapper.selectLatestByUserIdAndWeekStart(USER_ID, MONDAY)).thenReturn(null);
        when(punchMapper.selectListByUserIdAndTimeRange(eq(USER_ID), any(), any())).thenReturn(List.of());
        when(leaveMapper.selectListByUserIdAndDateRange(eq(USER_ID), any(), any())).thenReturn(List.of());

        ForayAttendanceWeekRespVO respVO;
        try (org.mockito.MockedStatic<SecurityFrameworkUtils> security =
                     org.mockito.Mockito.mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
            respVO = weekService.getMyWeek(MONDAY);
        }

        assertFalse(respVO.getSettled(), "结算失败的周只能返回只读预览");
        assertEquals(0, respVO.getWorkedMinutes());
        verify(summaryMapper, never()).insert(any(ForayAttendanceWeeklySummaryDO.class));
    }

    // ==================== W1：week/my 不传 weekStart 默认本周（缺陷修复回归） ====================

    @Test
    @DisplayName("week/my 不传 weekStart：不抛异常，按业务时区取本周并返回与传本周一相同的数据")
    void myWeekWithoutWeekStartDefaultsToCurrentWeek() {
        // 用例与"当前时间"无关：日历周是稳定的，用业务时区的今天反推本周一作为期望值
        LocalDate today = LocalDate.now(ForayAttendanceCalculator.ZONE);
        LocalDate thisMonday = today.minusDays(today.getDayOfWeek().getValue() - 1L);
        stubPunches(USER_ID, thirtyHours(thisMonday));
        stubLeaves(USER_ID, List.of());
        when(summaryMapper.selectByFingerprint(eq(USER_ID), eq(thisMonday), anyLong(), any(), anyInt(), any())).thenReturn(null);
        // settle 落地后 getMyWeek 会按快照拼视图，所以这条快照必须存在，否则拿到的是空壳预览
        ForayAttendanceWeeklySummaryDO snapshot = summaryRow(800L, USER_ID, thisMonday, 1, 1800, 1800, "w1");
        // 本用例会真的落一条快照（settleUserWeek 不被 mock），所以读取时给它一条快照，
        // 否则 getMyWeek 拼出的是空壳预览。会话切分、留痕归 settle 的用例管，这里只验「周起点对不对」。
        when(summaryMapper.selectListByUserIdAndWeekStart(eq(USER_ID), eq(thisMonday))).thenReturn(List.of(snapshot));

        ForayAttendanceWeekRespVO respVO;
        try (org.mockito.MockedStatic<SecurityFrameworkUtils> security =
                     org.mockito.Mockito.mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
            respVO = weekService.getMyWeek(null);
        }

        assertEquals(thisMonday, respVO.getWeekStartDate(), "不传 weekStart 应落在本周一");
        assertEquals(thisMonday.plusDays(6), respVO.getWeekEndDate());
        assertEquals(DayOfWeek.MONDAY, thisMonday.getDayOfWeek(), "夹具按周一起算");
        assertNotNull(respVO.getDays());
        assertEquals(7, respVO.getDays().size());
        assertNotNull(respVO.getWorkedMinutes(), "周视图必须带上工时字段，而不是返回空壳");
    }

    @Test
    @DisplayName("week/my 传本周任意一天：与不传结果一致（都归一到周一起算）")
    void myWeekWithAnyDayOfCurrentWeekMatchesDefault() {
        LocalDate today = LocalDate.now(ForayAttendanceCalculator.ZONE);
        LocalDate thisMonday = today.minusDays(today.getDayOfWeek().getValue() - 1L);
        stubPunches(USER_ID, List.of());
        stubLeaves(USER_ID, List.of());
        when(summaryMapper.selectByFingerprint(eq(USER_ID), eq(thisMonday), anyLong(), any(), anyInt(), any())).thenReturn(null);
        when(summaryMapper.selectListByUserIdAndWeekStart(USER_ID, thisMonday)).thenReturn(List.of());

        ForayAttendanceWeekRespVO noParam;
        ForayAttendanceWeekRespVO withParam;
        try (org.mockito.MockedStatic<SecurityFrameworkUtils> security =
                     org.mockito.Mockito.mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
            noParam = weekService.getMyWeek(null);
            withParam = weekService.getMyWeek(thisMonday.plusDays(3));
        }

        assertEquals(withParam.getWeekStartDate(), noParam.getWeekStartDate());
        assertEquals(withParam.getWeekEndDate(), noParam.getWeekEndDate());
        assertEquals(withParam.getRequiredMinutesPerWeek(), noParam.getRequiredMinutesPerWeek());
        assertEquals(withParam.getWorkedMinutes(), noParam.getWorkedMinutes());
    }

    // ==================== M4：跨周会话只计本周部分 ====================

    @Test
    @DisplayName("M4 上周日 23:30 签到 / 本周一 03:30 签退：只把本周一那部分计进本周")
    void crossWeekSessionCountsOnlyThisWeeksPart() {
        LocalDate lastSunday = MONDAY.minusDays(1);
        stubPunches(USER_ID, List.of(
                punchRow(1L, LocalDateTime.of(lastSunday, LocalTime.of(23, 30)), 1),
                punchRow(2L, LocalDateTime.of(MONDAY, LocalTime.of(3, 30)), 2)));
        stubLeaves(USER_ID, List.of());
        when(summaryMapper.selectByFingerprint(eq(USER_ID), eq(MONDAY), anyLong(), any(), anyInt(), any())).thenReturn(null);
        when(summaryMapper.selectListByUserIdAndWeekStart(USER_ID, MONDAY)).thenReturn(List.of());

        ForayAttendanceWeeklySummaryDO summary = weekService.settleUserWeek(USER_ID, MONDAY,
                ForayAttendanceSettlementSourceEnum.JOB.getSource());

        // 会话全长 4 小时，但周日 24:00 之前的部分属于上周：本周只应记 3.5 小时
        assertEquals(210, summary.getWorkedMinutes());
        assertEquals(0, new BigDecimal("3.5000").compareTo(summary.getWorkedHours()));
        ArgumentCaptor<ForayAttendanceDayRowDO> rows = ArgumentCaptor.forClass(ForayAttendanceDayRowDO.class);
        verify(dayRowMapper, times(7)).insert(rows.capture());
        ForayAttendanceDayRowDO mondayRow = rows.getAllValues().stream()
                .filter(row -> MONDAY.equals(row.getWorkDate())).findFirst().orElseThrow();
        assertEquals(210 * 60, mondayRow.getWorkedSeconds());
        assertTrue(rows.getAllValues().stream().noneMatch(row -> lastSunday.equals(row.getWorkDate())),
                "上周日不在本周明细里");
    }

    // ==================== M6：快照分支回填 onLeave ====================

    @Test
    @DisplayName("快照视图回填档位三件套：ruleId / grade / matchedBy 全部取自快照，不反查规则")
    void snapshotViewFillsGradeFields() {
        ForayAttendanceWeeklySummaryDO summary = ForayAttendanceWeeklySummaryDO.builder()
                .id(889L).userId(USER_ID).weekStartDate(MONDAY).weekEndDate(MONDAY.plusDays(6))
                .calculationVersion(1).ruleId(3L).requiredMinutesPerWeek(1500).workedMinutes(0)
                .workedHours(BigDecimal.ZERO).anomalyMinutes(0).anomalyDays(0).leaveDays(0).onLeave(false)
                .metRequired(false).punchFingerprint("fixture-grade").settlementSource(1)
                .grade("manager").matchedBy("DEPT:103").caliber("gte").build();
        when(summaryMapper.selectLatestByUserIdAndWeekStart(USER_ID, MONDAY)).thenReturn(summary);
        when(dayRowMapper.selectListBySummaryId(889L)).thenReturn(List.of());
        when(leaveMapper.selectListByUserIdAndDateRange(eq(USER_ID), any(), any())).thenReturn(List.of());

        ForayAttendanceWeekRespVO respVO = weekService.buildWeekView(USER_ID, MONDAY);

        assertTrue(respVO.getSettled());
        assertEquals(3L, respVO.getRuleId(), "快照的 ruleId 必须回填");
        assertEquals("manager", respVO.getGrade(), "档位键必须取自快照");
        assertEquals("DEPT:103", respVO.getMatchedBy(), "命中依据必须取自快照，不能是 null");
        assertEquals("gte", respVO.getCaliber());
        assertEquals("大于等于", respVO.getCaliberDesc());
        // P1-3：读侧不得再反查规则——规则改名不能让历史跟着变
        verify(ruleService, never()).getRule(anyLong());
    }

    @Test
    @DisplayName("快照视图：规则已被删掉也不影响展示，历史行 grade/matchedBy 如实返回 null（不伪装成 default）")
    void snapshotViewFallsBackWhenRuleDeleted() {
        ForayAttendanceWeeklySummaryDO summary = ForayAttendanceWeeklySummaryDO.builder()
                .id(890L).userId(USER_ID).weekStartDate(MONDAY).weekEndDate(MONDAY.plusDays(6))
                .calculationVersion(1).ruleId(99L).requiredMinutesPerWeek(1800).workedMinutes(0)
                .workedHours(BigDecimal.ZERO).anomalyMinutes(0).anomalyDays(0).leaveDays(0).onLeave(false)
                .metRequired(false).punchFingerprint("fixture-gone").settlementSource(1).build();
        when(summaryMapper.selectLatestByUserIdAndWeekStart(USER_ID, MONDAY)).thenReturn(summary);
        when(dayRowMapper.selectListBySummaryId(890L)).thenReturn(List.of());
        when(leaveMapper.selectListByUserIdAndDateRange(eq(USER_ID), any(), any())).thenReturn(List.of());
        when(ruleService.getRule(99L)).thenReturn(null);

        ForayAttendanceWeekRespVO respVO = weekService.buildWeekView(USER_ID, MONDAY);

        assertEquals(99L, respVO.getRuleId());
        // 「不知道当时是哪档」比「假装它是默认档」诚实：NULL 就是 NULL
        assertNull(respVO.getGrade(), "加列前的历史行 grade 为 null，不能回落成 default");
        assertNull(respVO.getMatchedBy(), "历史行没有命中依据，不能凭空造一个");
        assertNull(respVO.getCaliber());
        assertNull(respVO.getCaliberDesc());
        verify(ruleService, never()).getRule(anyLong());
    }

    @Test
    @DisplayName("M6 快照视图按本周请假日期集合回填 onLeave")
    void snapshotViewBackfillsOnLeave() {
        ForayAttendanceWeeklySummaryDO summary = ForayAttendanceWeeklySummaryDO.builder()
                .id(888L).userId(USER_ID).weekStartDate(MONDAY).weekEndDate(MONDAY.plusDays(6))
                .calculationVersion(1).ruleId(1L).requiredMinutesPerWeek(1800).workedMinutes(0)
                .workedHours(BigDecimal.ZERO).anomalyMinutes(0).anomalyDays(0).leaveDays(2).onLeave(false)
                .metRequired(false).punchFingerprint("fixture").settlementSource(1).build();
        when(summaryMapper.selectLatestByUserIdAndWeekStart(USER_ID, MONDAY)).thenReturn(summary);
        List<ForayAttendanceDayRowDO> dayRows = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            dayRows.add(ForayAttendanceDayRowDO.builder().id((long) (100 + i)).summaryId(888L)
                    .userId(USER_ID).workDate(MONDAY.plusDays(i)).workedHours(BigDecimal.ZERO)
                    .workedSeconds(0).anomalySessions(0).build());
        }
        when(dayRowMapper.selectListBySummaryId(888L)).thenReturn(dayRows);
        when(leaveMapper.selectListByUserIdAndDateRange(eq(USER_ID), any(), any()))
                .thenReturn(List.of(leaveRow(MONDAY), leaveRow(MONDAY.plusDays(1))));

        ForayAttendanceWeekRespVO respVO = weekService.buildWeekView(USER_ID, MONDAY);

        assertTrue(respVO.getSettled());
        assertEquals(7, respVO.getDays().size());
        assertEquals(2, respVO.getLeaveDates().size());
        assertTrue(respVO.getDays().get(0).getOnLeave(), "周一请假 → onLeave=true");
        assertTrue(respVO.getDays().get(1).getOnLeave(), "周二请假 → onLeave=true");
        assertFalse(respVO.getDays().get(2).getOnLeave(), "周三未请假 → onLeave=false");
    }

    // ==================== M5：week/page 与 week/versions 返回周视图 VO ====================

    @Test
    @DisplayName("M5 week/page 元素是周视图：settled / requiredHours / days / leaveDates / dutyUserIds 都有值")
    void weekPageReturnsAssembledWeekViews() {
        when(dutyService.getDutyUserIdsOfDay(any())).thenReturn(List.of(7L, 8L));
        ForayAttendanceWeeklySummaryDO first = summaryRow(900L, USER_ID, MONDAY, 1, 1950, 1800, "f1");
        ForayAttendanceWeeklySummaryDO second = summaryRow(901L, USER_ID + 1, MONDAY, 2, 2400, 2400, "f2");
        when(summaryMapper.selectLatestVersionPage(any(), any())).thenAnswer(invocation -> {
            IPage<ForayAttendanceWeeklySummaryDO> page = invocation.getArgument(0);
            page.setRecords(List.of(first, second));
            page.setTotal(2);
            return page;
        });
        when(dayRowMapper.selectListBySummaryIds(any())).thenReturn(sevenDayRows(900L, MONDAY, 1));
        // 只有用户 1 在周二请假：分桶必须按「用户|周」分开，不能串到用户 2 身上
        when(leaveMapper.selectListByUserIdsAndDateRange(any(), any(), any()))
                .thenReturn(List.of(leaveRow(MONDAY.plusDays(1))));

        PageResult<ForayAttendanceWeekRespVO> page = weekService.getWeekPage(new ForayAttendanceWeekPageReqVO());

        assertEquals(2, page.getTotal());
        assertEquals(2, page.getList().size());
        ForayAttendanceWeekRespVO row = page.getList().get(0);
        assertTrue(row.getSettled(), "有快照的周必须是 settled=true，而不是 DO 复制出来的 null");
        assertEquals(900L, row.getSummaryId());
        assertEquals(0, new BigDecimal("30.0000").compareTo(row.getRequiredHours()));
        assertEquals(7, row.getDays().size(), "逐日明细必须回填");
        assertEquals(List.of(MONDAY.plusDays(1)), row.getLeaveDates());
        assertTrue(row.getDays().get(1).getOnLeave(), "周二请假 → 该行 onLeave=true");
        assertFalse(row.getDays().get(0).getOnLeave());
        assertEquals(List.of(7L, 8L), row.getDutyUserIds());
        // 批量：值日 / 请假 / 明细各只查一次，不随行数增长
        verify(dutyService, times(1)).getDutyUserIdsOfDay(any());
        verify(leaveMapper, times(1)).selectListByUserIdsAndDateRange(any(), any(), any());
        verify(dayRowMapper, times(1)).selectListBySummaryIds(any());
        verify(dayRowMapper, never()).selectListBySummaryId(anyLong());
    }

    @Test
    @DisplayName("M5 week/page 里没有逐日明细的行（未结算）降级为只读预览：settled=false 且不落库")
    void weekPageFallsBackToPreviewForUnsettledRow() {
        when(dutyService.getDutyUserIdsOfDay(any())).thenReturn(List.of());
        // 这个用例会真的走预览路径（预览要读规则与请假），而前一个用例把 ruleService 打过桩：
        // 同一个 mock 在多个 @Test 间共享，这里必须重新打桩，否则 getMyWeek 的桩顺序会被污染
        when(ruleService.resolveForUser(anyLong()))
                .thenReturn(new ForayAttendanceRuleResolution(1800, 1L, "default", "ALL"));
        // 同一个 mock 在多个 @Test 间共享：上一个用例给 selectListByUserIdAndWeekStart 留过版本列表，
        // 不清掉的话这里会读到那份残留、直接走快照分支，根本进不了预览
        when(summaryMapper.selectListByUserIdAndWeekStart(anyLong(), any())).thenReturn(List.of());
        when(leaveMapper.selectListByUserIdAndDateRange(any(), any(), any())).thenReturn(List.of());
        ForayAttendanceWeeklySummaryDO summary = summaryRow(902L, USER_ID, MONDAY, 1, 1800, 1800, "f3");
        when(summaryMapper.selectLatestVersionPage(any(), any())).thenAnswer(invocation -> {
            IPage<ForayAttendanceWeeklySummaryDO> page = invocation.getArgument(0);
            page.setRecords(List.of(summary));
            page.setTotal(1);
            return page;
        });
        when(dayRowMapper.selectListBySummaryIds(any())).thenReturn(List.of());
        when(punchMapper.selectListByUserIdAndTimeRange(eq(USER_ID), any(), any())).thenReturn(List.of());

        PageResult<ForayAttendanceWeekRespVO> page = weekService.getWeekPage(new ForayAttendanceWeekPageReqVO());

        assertFalse(page.getList().get(0).getSettled());
        verify(summaryMapper, never()).insert(any(ForayAttendanceWeeklySummaryDO.class));
    }

    @Test
    @DisplayName("M5 week/versions 每个版本各自带自己的逐日明细，且绝不现算预览")
    void weekVersionsKeepEachVersionOwnDetail() {
        when(dutyService.getDutyUserIdsOfDay(any())).thenReturn(List.of());
        ForayAttendanceWeeklySummaryDO newest = summaryRow(910L, USER_ID, MONDAY, 2, 1800, 1800, "new");
        ForayAttendanceWeeklySummaryDO older = summaryRow(909L, USER_ID, MONDAY, 1, 1800, 1800, "old");
        when(summaryMapper.selectListByUserIdAndWeekStart(USER_ID, MONDAY)).thenReturn(List.of(newest, older));
        List<ForayAttendanceDayRowDO> olderRows = sevenDayRows(909L, MONDAY, 3);
        when(dayRowMapper.selectListBySummaryIds(any())).thenReturn(olderRows);

        List<ForayAttendanceWeekRespVO> versions = weekService.getWeekVersions(USER_ID, MONDAY);

        assertEquals(2, versions.size());
        assertEquals(910L, versions.get(0).getSummaryId());
        assertTrue(versions.get(0).getSettled());
        assertEquals(909L, versions.get(1).getSummaryId());
        assertEquals(7, versions.get(1).getDays().size(), "历史版本要带自己的逐日明细");
        assertEquals(0, new BigDecimal("0.0000").compareTo(versions.get(1).getDays().get(0).getWorkedHours()));
        // 没有明细的版本不能被预览数据冒充（预览会读打卡）
        assertNull(versions.get(0).getDays());
        verify(punchMapper, never()).selectListByUserIdAndTimeRange(anyLong(), any(), any());
    }

    @Test
    @DisplayName("P1-2 回归：批量路径（week/versions、week/page）也要给出 caliberDesc，与单周视图同口径")
    void weekVersionsCarryCaliberDesc() {
        ForayAttendanceWeeklySummaryDO legacy = summaryRow(921L, USER_ID, MONDAY, 1, 1800, 1800, "legacy");
        legacy.setCaliber("gt");
        ForayAttendanceWeeklySummaryDO current = summaryRow(920L, USER_ID, MONDAY, 2, 1800, 1800, "current");
        current.setCaliber("gte");
        // 未记录口径的行：两个字段都必须是 null，不能硬补一个
        ForayAttendanceWeeklySummaryDO unknown = summaryRow(922L, USER_ID, MONDAY, 0, 1800, 1800, "unknown");
        when(summaryMapper.selectListByUserIdAndWeekStart(USER_ID, MONDAY))
                .thenReturn(List.of(current, legacy, unknown));
        when(dayRowMapper.selectListBySummaryIds(any())).thenReturn(List.of());
        when(dutyService.getDutyUserIdsOfDay(any())).thenReturn(List.of());

        List<ForayAttendanceWeekRespVO> versions = weekService.getWeekVersions(USER_ID, MONDAY);

        assertEquals("gte", versions.get(0).getCaliber());
        assertEquals("大于等于", versions.get(0).getCaliberDesc(), "批量路径漏了 caliberDesc 就等于两个口径");
        assertEquals("gt", versions.get(1).getCaliber());
        assertEquals("严格大于（已废弃）", versions.get(1).getCaliberDesc());
        assertNull(versions.get(2).getCaliber());
        assertNull(versions.get(2).getCaliberDesc());
    }

    // ==================== OA-11b：三口径（实际 / 有效 / 目标 / 缺口 / 达标）与版本历史 ====================

    @Test
    @DisplayName("OA-11b 三口径：week/versions 每个版本各自带 actualMinutes/effectiveMinutes/targetMinutes/gapMinutes/qualified")
    void weekVersionsExposeThreeCalibers() {
        when(dutyService.getDutyUserIdsOfDay(any())).thenReturn(List.of());
        // 20h 目标 − 4h 请假 = 16h 目标；15h 有效 → 缺口 1h 不达标
        ForayAttendanceWeeklySummaryDO shortfall = summaryRow(959L, USER_ID, MONDAY, 2, 900, 960, "v2-shortfall");
        shortfall.setBaseRequiredMinutesPerWeek(1200);
        // 16h 有效 = 16h 目标 → 缺口 0 达标
        ForayAttendanceWeeklySummaryDO satisfied = summaryRow(960L, USER_ID, MONDAY, 3, 960, 960, "v3-satisfied");
        satisfied.setBaseRequiredMinutesPerWeek(1200);
        // 加列前的历史快照只有 workedHours（15.0000）：不能因为缺 workedMinutes 就显示 0
        ForayAttendanceWeeklySummaryDO legacy = summaryRow(958L, USER_ID, MONDAY, 1, null, 960, "v1-legacy");
        legacy.setBaseRequiredMinutesPerWeek(1200);
        legacy.setWorkedHours(new BigDecimal("15.0000"));
        when(summaryMapper.selectListByUserIdAndWeekStart(USER_ID, MONDAY))
                .thenReturn(List.of(satisfied, shortfall, legacy));
        when(dayRowMapper.selectListBySummaryIds(any())).thenReturn(List.of());

        List<ForayAttendanceWeekRespVO> versions = weekService.getWeekVersions(USER_ID, MONDAY);

        ForayAttendanceWeekRespVO v3 = versions.get(0);
        assertEquals(960, v3.getActualMinutes(), "实际 = 有效（本系统异常会话按 0 计）");
        assertEquals(960, v3.getEffectiveMinutes());
        assertEquals(960, v3.getTargetMinutes(), "请假只折减目标：1200 − 4h = 960");
        assertEquals(0, v3.getGapMinutes());
        assertTrue(v3.getQualified());

        ForayAttendanceWeekRespVO v2 = versions.get(1);
        assertEquals(900, v2.getActualMinutes());
        assertEquals(900, v2.getEffectiveMinutes());
        assertEquals(960, v2.getTargetMinutes());
        assertEquals(60, v2.getGapMinutes(), "缺口 = max(目标 − 有效, 0)");
        assertFalse(v2.getQualified(), "15h < 16h 不达标");

        ForayAttendanceWeekRespVO v1 = versions.get(2);
        assertEquals(900, v1.getEffectiveMinutes(), "历史快照缺 workedMinutes 时用 workedHours 换算，不冒充 0");
        assertEquals(960, v1.getTargetMinutes());
        assertEquals(60, v1.getGapMinutes());
        assertFalse(v1.getQualified(), "历史版本保留自己当时的结论，不随新版本变化");
    }

    @Test
    @DisplayName("OA-11b 三口径：week/page 每一行同样带 actual/effective/target/gap/qualified（批量路径同一口径）")
    void weekPageExposesThreeCalibers() {
        when(dutyService.getDutyUserIdsOfDay(any())).thenReturn(List.of());
        ForayAttendanceWeeklySummaryDO row = summaryRow(950L, USER_ID, MONDAY, 1, 900, 960, "page-caliber");
        row.setBaseRequiredMinutesPerWeek(1200);
        when(summaryMapper.selectLatestVersionPage(any(), any())).thenAnswer(invocation -> {
            IPage<ForayAttendanceWeeklySummaryDO> page = invocation.getArgument(0);
            page.setRecords(List.of(row));
            page.setTotal(1);
            return page;
        });
        // 有逐日明细才是「已结算快照」：缺明细的行在 week/page 会降级为现算预览
        when(dayRowMapper.selectListBySummaryIds(any())).thenReturn(sevenDayRows(950L, MONDAY, 60));
        when(leaveMapper.selectListByUserIdsAndDateRange(any(), any(), any())).thenReturn(List.of());

        PageResult<ForayAttendanceWeekRespVO> page = weekService.getWeekPage(new ForayAttendanceWeekPageReqVO());

        ForayAttendanceWeekRespVO view = page.getList().get(0);
        assertEquals(900, view.getActualMinutes());
        assertEquals(900, view.getEffectiveMinutes());
        assertEquals(960, view.getTargetMinutes());
        assertEquals(60, view.getGapMinutes());
        assertFalse(view.getQualified());
    }

    @Test
    @DisplayName("M5 weekStartDate 只传一天：分页 SQL 生成 >= 上界不带 <= ，不再出现 BETWEEN 空上界")
    void weekStartDateSingleElementSqlHasNoNullUpperBound() throws Exception {
        ForayAttendanceWeekPageReqVO reqVO = new ForayAttendanceWeekPageReqVO();
        reqVO.setWeekStartDate(new LocalDate[]{MONDAY});
        String single = renderLatestVersionPageSql(reqVO);
        assertFalse(single.contains("BETWEEN"), "单值不应再走 BETWEEN");
        assertTrue(single.contains(">= ?"), "单值下界必须保留：" + single);
        assertFalse(single.contains("<= ?"), "单值不应生成上界：" + single);

        reqVO.setWeekStartDate(new LocalDate[]{MONDAY, MONDAY.plusDays(6)});
        String range = renderLatestVersionPageSql(reqVO);
        assertTrue(range.contains(">= ?") && range.contains("<= ?"), "区间时上下界都要有：" + range);
    }

    // ==================== T2：请假按工作日折算阈值 ====================

    @Test
    @DisplayName("折算：请 1 个工作日 → 1800 折算成 1440，且快照同时写原值与折算值")
    void oneWorkdayLeaveProratesThresholdTo1440() {
        // 30 小时全勤时长，但周三请了一天假
        stubPunches(USER_ID, thirtyHours(MONDAY));
        stubLeaves(USER_ID, List.of(MONDAY.plusDays(2)));
        when(summaryMapper.selectByFingerprint(eq(USER_ID), eq(MONDAY), anyLong(), any(), anyInt(), any())).thenReturn(null);
        when(summaryMapper.selectListByUserIdAndWeekStart(USER_ID, MONDAY)).thenReturn(List.of());

        ForayAttendanceWeeklySummaryDO summary = weekService.settleUserWeek(USER_ID, MONDAY,
                ForayAttendanceSettlementSourceEnum.JOB.getSource());

        assertEquals(1800, summary.getBaseRequiredMinutesPerWeek(), "档位原值必须原样落库，才能解释阈值从哪来");
        assertEquals(1440, summary.getRequiredMinutesPerWeek(), "1800 × (5 − 1) / 5 = 1440");
        assertEquals(1800, summary.getWorkedMinutes());
        assertTrue(summary.getMetRequired(), "1800 >= 1440");
    }

    @Test
    @DisplayName("折算：周末请假不计入工作日，阈值保持 1800")
    void weekendLeaveDoesNotProrate() {
        stubPunches(USER_ID, thirtyHours(MONDAY));
        stubLeaves(USER_ID, List.of(MONDAY.plusDays(5), MONDAY.plusDays(6)));
        when(summaryMapper.selectByFingerprint(eq(USER_ID), eq(MONDAY), anyLong(), any(), anyInt(), any())).thenReturn(null);
        when(summaryMapper.selectListByUserIdAndWeekStart(USER_ID, MONDAY)).thenReturn(List.of());

        ForayAttendanceWeeklySummaryDO summary = weekService.settleUserWeek(USER_ID, MONDAY,
                ForayAttendanceSettlementSourceEnum.JOB.getSource());

        assertEquals(1800, summary.getBaseRequiredMinutesPerWeek());
        assertEquals(1800, summary.getRequiredMinutesPerWeek(), "周六周日请假不该扣阈值");
    }

    @Test
    @DisplayName("折算：整周工作日全请假 → 阈值 0，走 onLeave 短路判达标")
    void fullWeekLeaveProratesToZero() {
        stubPunches(USER_ID, List.of());
        List<LocalDate> workdays = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            workdays.add(MONDAY.plusDays(i));
        }
        stubLeaves(USER_ID, workdays);
        when(summaryMapper.selectByFingerprint(eq(USER_ID), eq(MONDAY), anyLong(), any(), anyInt(), any())).thenReturn(null);
        when(summaryMapper.selectListByUserIdAndWeekStart(USER_ID, MONDAY)).thenReturn(List.of());

        ForayAttendanceWeeklySummaryDO summary = weekService.settleUserWeek(USER_ID, MONDAY,
                ForayAttendanceSettlementSourceEnum.JOB.getSource());

        assertEquals(1800, summary.getBaseRequiredMinutesPerWeek());
        assertEquals(0, summary.getRequiredMinutesPerWeek(), "5 个工作日全请假 → 1800 × 0 / 5 = 0");
        assertTrue(summary.getMetRequired(), "整周请假由 onLeave 短路判为达标");
    }

    @Test
    @DisplayName("折算纯函数：上限 5、重复日期去重、跨周日期忽略、除不尽向上取整")
    void effectiveMinutesOfCoversEdgeCases() {
        // 7 天全请假（含周末）：上限 5 → 0
        List<LocalDate> wholeWeek = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            wholeWeek.add(MONDAY.plusDays(i));
        }
        assertEquals(0, ForayAttendanceWeekServiceImpl.effectiveMinutesOf(1800, wholeWeek, MONDAY));

        // 同一工作日重复请假只算一天
        assertEquals(1440, ForayAttendanceWeekServiceImpl.effectiveMinutesOf(1800,
                List.of(MONDAY.plusDays(1), MONDAY.plusDays(1)), MONDAY));

        // 不在本周的日期忽略
        assertEquals(1800, ForayAttendanceWeekServiceImpl.effectiveMinutesOf(1800,
                List.of(MONDAY.minusDays(3)), MONDAY));

        // 无请假 → 原值
        assertEquals(1800, ForayAttendanceWeekServiceImpl.effectiveMinutesOf(1800, List.of(), MONDAY));

        // 1810 × 3/5 = 1086（整除）；1500 × 4/5 = 1200
        assertEquals(1086, ForayAttendanceWeekServiceImpl.effectiveMinutesOf(1810,
                List.of(MONDAY, MONDAY.plusDays(1)), MONDAY));
        assertEquals(1200, ForayAttendanceWeekServiceImpl.effectiveMinutesOf(1500,
                List.of(MONDAY), MONDAY));
    }

    @Test
    @DisplayName("读侧回落：base_required_minutes_per_week 为 NULL 的旧数据回落到 required_minutes_per_week")
    void baseMinutesFallsBackForLegacyRows() {
        ForayAttendanceWeeklySummaryDO legacy = ForayAttendanceWeeklySummaryDO.builder()
                .id(1L).userId(USER_ID).weekStartDate(MONDAY).requiredMinutesPerWeek(1500).build();
        assertEquals(1500, ForayAttendanceWeekServiceImpl.baseMinutesOf(legacy));

        ForayAttendanceWeeklySummaryDO fresh = ForayAttendanceWeeklySummaryDO.builder()
                .id(2L).userId(USER_ID).weekStartDate(MONDAY)
                .baseRequiredMinutesPerWeek(1800).requiredMinutesPerWeek(1440).build();
        assertEquals(1800, ForayAttendanceWeekServiceImpl.baseMinutesOf(fresh), "新数据必须读原值而不是折算值");
    }

    @Test
    @DisplayName("请假折算进指纹：阈值变了即使打卡没变也要追加新版本")
    void prorationChangeAppendsNewVersion() {
        stubPunches(USER_ID, thirtyHours(MONDAY));
        stubLeaves(USER_ID, List.of(MONDAY.plusDays(2)));
        when(summaryMapper.selectByFingerprint(any(), any(), anyLong(), any(), anyInt(), any())).thenReturn(null);
        ForayAttendanceWeeklySummaryDO version1 = ForayAttendanceWeeklySummaryDO.builder()
                .id(1L).userId(USER_ID).weekStartDate(MONDAY).calculationVersion(1).build();
        when(summaryMapper.selectListByUserIdAndWeekStart(USER_ID, MONDAY)).thenReturn(List.of(version1));

        ForayAttendanceWeeklySummaryDO summary = weekService.settleUserWeek(USER_ID, MONDAY,
                ForayAttendanceSettlementSourceEnum.MANUAL.getSource());

        assertEquals(2, summary.getCalculationVersion());
        assertEquals(1440, summary.getRequiredMinutesPerWeek());
        // 指纹查询必须带上 ruleId 与「折算前的原值」：档位变了但阈值数值相同也要能识别出来
        verify(summaryMapper).selectByFingerprint(eq(USER_ID), eq(MONDAY), eq(1L), eq(1800), eq(1440), any());
    }

    // ==================== 辅助 ====================

    private static ForayAttendanceWeeklySummaryDO summaryRow(Long id, Long userId, LocalDate weekStart,
                                                             Integer version, Integer workedMinutes,
                                                             Integer requiredMinutes, String fingerprint) {
        return ForayAttendanceWeeklySummaryDO.builder()
                .id(id).userId(userId).weekStartDate(weekStart).weekEndDate(weekStart.plusDays(6))
                .calculationVersion(version).ruleId(1L).requiredMinutesPerWeek(requiredMinutes)
                .workedMinutes(workedMinutes).workedHours(BigDecimal.ZERO).anomalyMinutes(0).anomalyDays(0)
                .leaveDays(1).onLeave(false).metRequired(false).punchFingerprint(fingerprint)
                .settlementSource(1).build();
    }

    private static List<ForayAttendanceDayRowDO> sevenDayRows(Long summaryId, LocalDate monday, int minutesPerDay) {
        List<ForayAttendanceDayRowDO> rows = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            rows.add(ForayAttendanceDayRowDO.builder().id(summaryId * 10 + i).summaryId(summaryId)
                    .userId(USER_ID).workDate(monday.plusDays(i))
                    .workedHours(BigDecimal.ZERO).workedSeconds(minutesPerDay * 60).anomalySessions(0).build());
        }
        return rows;
    }

    /**
     * 用 MyBatis 的 XML（注解里的 {@code <script>}）+ 反射把 {@code reqVO} 的取值喂进去，
     * 渲染出真正会下发的 SQL —— 这样断言的是「SQL 里有没有空上界」，而不是对 mock 的假设。
     */
    private static String renderLatestVersionPageSql(ForayAttendanceWeekPageReqVO reqVO) throws Exception {
        Method method = ForayAttendanceWeeklySummaryMapper.class.getMethod("selectLatestVersionPage",
                IPage.class, ForayAttendanceWeekPageReqVO.class);
        String script = method.getAnnotation(Select.class).value()[0];
        SqlSource sqlSource = new XMLLanguageDriver().createSqlSource(new Configuration(), script,
                ForayAttendanceWeeklySummaryMapper.class);
        Map<String, Object> params = new HashMap<>();
        params.put("reqVO", reqVO);
        return sqlSource.getBoundSql(params).getSql();
    }

    private void stubPunches(Long userId, List<ForayAttendancePunchDO> punches) {
        when(punchMapper.selectListByUserIdAndTimeRange(eq(userId), any(), any())).thenReturn(punches);
    }

    private void stubLeaves(Long userId, List<LocalDate> dates) {
        List<ForayAttendanceLeaveDO> rows = new ArrayList<>(dates.size());
        for (LocalDate date : dates) {
            rows.add(leaveRow(date));
        }
        when(leaveMapper.selectListByUserIdAndDateRange(eq(userId), any(), any())).thenReturn(rows);
    }

    private static ForayAttendanceLeaveDO leaveRow(LocalDate date) {
        return ForayAttendanceLeaveDO.builder().userId(USER_ID).leaveDate(date).leaveKind(1).build();
    }

    private static List<ForayAttendancePunchDO> thirtyHours(LocalDate monday) {
        List<ForayAttendancePunchDO> punches = new ArrayList<>();
        long id = 1;
        for (int i = 0; i < 5; i++) {
            for (ForayAttendancePunchDO punch : slice(monday.plusDays(1 + i), "09:00", "15:00")) {
                punch.setId(id++);
                punches.add(punch);
            }
        }
        return punches;
    }

    private static List<ForayAttendancePunchDO> slice(LocalDate day, String in, String out) {
        return List.of(punch(day, in, 1), punch(day, out, 2));
    }

    private static ForayAttendancePunchDO punch(LocalDate day, String time, Integer type) {
        return punchRow(0L, LocalDateTime.of(day, LocalTime.parse(time)), type);
    }

    private static ForayAttendancePunchDO punchRow(Long id, LocalDateTime time, Integer punchType) {
        return ForayAttendancePunchDO.builder().id(id).userId(USER_ID).punchTime(time).punchType(punchType)
                .status(0).build();
    }
}