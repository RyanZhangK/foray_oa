package cn.foray.oa.module.attendance.business;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 周结算纯函数的口径单测。
 *
 * <p>这一组用例就是 {@code plan.md} §6.3 说的「可对拍」：不需要 Spring、不需要数据库，
 * 摆出边界条件就能证明口径没跑偏——尤其是「恰好 30 小时不算达标」「整周请不参与判定」
 * 「缺签退计 0」「跨日加班按日期切分」这四条最容易在实现里被悄悄改掉的规则。
 */
class ForayAttendanceCalculatorTest {

    /** 2026-11-30 是周一，作为所有用例的考勤周起点。 */
    private static final LocalDate MONDAY = LocalDate.of(2026, 11, 30);

    private static ForayAttendancePunchRow punch(LocalDate day, int inHour, int inMinute,
                                                 LocalDate outDay, int outHour, int outMinute) {
        return new ForayAttendancePunchRow(
                LocalDateTime.of(day, java.time.LocalTime.of(inHour, inMinute)),
                outDay == null ? null : LocalDateTime.of(outDay, java.time.LocalTime.of(outHour, outMinute)));
    }

    /** 造「同一天签到签退，时长 hours 小时」的会话。 */
    private static ForayAttendancePunchRow session(LocalDate day, String hours) {
        LocalDateTime in = day.atTime(9, 0);
        long seconds = new BigDecimal(hours).multiply(new BigDecimal(3600)).longValue();
        return new ForayAttendancePunchRow(in, in.plusSeconds(seconds));
    }

    @Test
    @DisplayName("一周边界：任何一天都能归到北京时间所在周的周一")
    void weekStartOfNormalizesAnyDay() {
        assertEquals(MONDAY, ForayAttendanceCalculator.weekStartOf(MONDAY));
        assertEquals(MONDAY, ForayAttendanceCalculator.weekStartOf(LocalDate.of(2026, 12, 6)));
        assertEquals(MONDAY, ForayAttendanceCalculator.calcWeek(List.of(), List.of(),
                LocalDate.of(2026, 12, 3)).weekStart());
        assertEquals(LocalDate.of(2026, 12, 6), ForayAttendanceCalculator.calcWeek(List.of(), List.of(), MONDAY).weekEnd());
        assertThrows(IllegalArgumentException.class, () -> ForayAttendanceCalculator.weekStartOf(null));
    }

    @Test
    @DisplayName("恰好 30 小时不达标，31 小时达标")
    void thresholdIsStrictlyGreaterThanThirtyHours() {
        ForayAttendanceWeekSummary exact = ForayAttendanceCalculator.calcWeek(
                List.of(session(MONDAY, "30")), List.of(), MONDAY);
        assertEquals(0, exact.totalHours().compareTo(new BigDecimal("30.0000")));
        assertFalse(exact.ok(), "恰好 30 小时不算达标");

        ForayAttendanceWeekSummary over = ForayAttendanceCalculator.calcWeek(
                List.of(session(MONDAY, "30"), session(LocalDate.of(2026, 12, 1), "1")), List.of(), MONDAY);
        assertEquals(0, over.totalHours().compareTo(new BigDecimal("31.0000")));
        assertTrue(over.ok(), "31 小时达标");
    }

    @Test
    @DisplayName("整周请不参与达标判定，按达标处理，且不计异常")
    void fullWeekLeaveSkipsThresholdAndAnomaly() {
        List<LocalDate> leave = new ArrayList<>();
        for (int i = 0; i < ForayAttendanceCalculator.WEEK_DAYS; i++) {
            leave.add(MONDAY.plusDays(i));
        }
        // 一条只有签到没签退的会话：正常情况下该日算异常，整周请假的周不该算
        ForayAttendanceWeekSummary summary = ForayAttendanceCalculator.calcWeek(
                List.of(punch(MONDAY, 9, 0, null, 0, 0)), leave, MONDAY);
        assertTrue(summary.onLeave());
        assertEquals(7, summary.leaveDays());
        assertTrue(summary.ok());
        assertEquals(0, summary.anomalyCount());
        assertEquals(0, summary.totalHours().signum());
    }

    @Test
    @DisplayName("部分请假不触发整周请假，仍按 30 小时判定")
    void partialLeaveKeepsThreshold() {
        ForayAttendanceWeekSummary summary = ForayAttendanceCalculator.calcWeek(
                List.of(session(MONDAY, "20")),
                List.of(MONDAY, LocalDate.of(2026, 12, 1)), MONDAY);
        assertFalse(summary.onLeave());
        assertEquals(2, summary.leaveDays());
        assertFalse(summary.ok());
        // 请假的那天即使没有打卡，也不该被算成异常
        assertEquals(0, summary.anomalyCount());
    }

    @Test
    @DisplayName("严格口径：只有签到没签退，当天计 0 并计异常，不许补时长")
    void missingCheckOutCountsZeroAndAnomaly() {
        ForayAttendanceWeekSummary summary = ForayAttendanceCalculator.calcWeek(
                List.of(punch(MONDAY, 9, 0, null, 0, 0)), List.of(), MONDAY);
        ForayAttendanceDayRow row = summary.byDay().get(MONDAY);
        assertNotNull(row);
        assertEquals(0, row.hours().signum());
        assertTrue(row.isAbnormal());
        assertEquals(1, row.openSessions());
        assertEquals(1, summary.anomalyCount());
        assertEquals(0, summary.totalHours().signum());
    }

    @Test
    @DisplayName("签到时刻非法直接拒绝；签退早于签到不计时长但记异常")
    void invalidSessionsAreRejectedOrIgnored() {
        assertThrows(IllegalArgumentException.class,
                () -> new ForayAttendancePunchRow(null, LocalDateTime.of(2026, 11, 30, 18, 0)));
        ForayAttendancePunchRow reversed = new ForayAttendancePunchRow(
                LocalDateTime.of(2026, 11, 30, 18, 0), LocalDateTime.of(2026, 11, 30, 9, 0));
        assertEquals(0, reversed.checkOutAt().compareTo(LocalDateTime.of(2026, 11, 30, 9, 0)));
        ForayAttendanceWeekSummary summary = ForayAttendanceCalculator.calcWeek(List.of(reversed), List.of(), MONDAY);
        assertEquals(0, summary.totalHours().signum());
        assertEquals(0, summary.anomalyCount(), "倒挂的段没有有效时长，也没留下未闭合会话");
    }

    @Test
    @DisplayName("跨日加班按日期分界切分到两天")
    void overnightSessionIsSplitByCalendarDay() {
        // 周一 21:00 → 周二 05:00，应切成周一 3 小时 + 周二 5 小时
        ForayAttendanceWeekSummary summary = ForayAttendanceCalculator.calcWeek(
                List.of(punch(MONDAY, 21, 0, LocalDate.of(2026, 12, 1), 5, 0)), List.of(), MONDAY);
        assertEquals(0, summary.byDay().get(MONDAY).hours().compareTo(new BigDecimal("3.0000")));
        assertEquals(0, summary.byDay().get(LocalDate.of(2026, 12, 1)).hours().compareTo(new BigDecimal("5.0000")));
        assertEquals(0, summary.totalHours().compareTo(new BigDecimal("8.0000")));
        assertEquals(0, summary.anomalyCount());
        Map<LocalDate, Long> parts = ForayAttendanceCalculator.splitByDay(
                punch(MONDAY, 21, 0, LocalDate.of(2026, 12, 1), 5, 0));
        assertEquals(3L * 3600, parts.get(MONDAY));
        assertEquals(5L * 3600, parts.get(LocalDate.of(2026, 12, 1)));
    }

    @Test
    @DisplayName("跨周的会话只按日期落在本周内的部分计入本周")
    void sessionAcrossWeekBoundaryOnlyCountsInsideWeek() {
        // 周日 23:00 → 下周一 02:00：本周只算 1 小时
        LocalDate sunday = MONDAY.plusDays(6);
        ForayAttendanceWeekSummary summary = ForayAttendanceCalculator.calcWeek(
                List.of(punch(sunday, 23, 0, MONDAY.plusDays(7), 2, 0)), List.of(), MONDAY);
        assertEquals(0, summary.totalHours().compareTo(new BigDecimal("1.0000")));
        assertEquals(0, summary.byDay().get(MONDAY).hours().compareTo(new BigDecimal("0.0000")));
    }

    @Test
    @DisplayName("没有打卡的日期也出 0 小时行，共 7 行且按周一→周日排序")
    void dayRowsAlwaysHaveSevenDaysInOrder() {
        ForayAttendanceWeekSummary summary = ForayAttendanceCalculator.calcWeek(List.of(), List.of(), MONDAY);
        assertEquals(7, summary.dayRows().size());
        assertEquals(7, summary.dayHours().size());
        for (int i = 0; i < 7; i++) {
            assertEquals(MONDAY.plusDays(i), summary.dayRows().get(i).day());
            assertEquals(0, summary.dayRows().get(i).hours().signum());
        }
        assertEquals(0, summary.anomalyCount());
        assertFalse(summary.ok());
    }

    @Test
    @DisplayName("本周时长 = 绝对值 - 周初快照，逐日时长可直接对拍")
    void weekHoursSubtractsWeekBase() {
        ForayAttendanceWeekSummary summary = ForayAttendanceCalculator.calcWeek(
                List.of(session(MONDAY, "12.5")), List.of(), MONDAY,
                new BigDecimal("4"), new BigDecimal("28"));
        assertEquals(0, summary.totalHours().compareTo(new BigDecimal("12.5000")));
        assertEquals(0, summary.weekHours().compareTo(new BigDecimal("8.5000")));
        assertEquals(0, summary.threshold().compareTo(new BigDecimal("30")));
        assertEquals(0, summary.lastWeekHours().compareTo(new BigDecimal("28.0000")));
        assertEquals(0, summary.dayHours().get(0).compareTo(new BigDecimal("12.5000")));
    }

    @Test
    @DisplayName("时长统一 4 位小数，秒转小时不丢精度")
    void hoursAreRoundedToFourDigits() {
        assertEquals(new BigDecimal("0.5000"), ForayAttendanceCalculator.hours(1800));
        assertEquals(new BigDecimal("1.0000"), ForayAttendanceCalculator.hours(3600));
        assertEquals(new BigDecimal("0.0003"), ForayAttendanceCalculator.hours(1));
        assertEquals(new BigDecimal("0.0000"), ForayAttendanceCalculator.round(null));
        assertEquals(ForayAttendanceCalculator.HOURS_DIGITS, ForayAttendanceCalculator.hours(1).scale());
    }

    @Test
    @DisplayName("值日两种登记方式：按日期优先，按星期兜底，旧写法都能解析")
    void dutyModePrefersDateRowsAndParsesLegacyWeekday() {
        LocalDate tuesday = MONDAY.plusDays(1);
        assertEquals(ForayAttendanceDutyModeEnum.DATE,
                ForayAttendanceDutyModeEnum.of(tuesday, null));
        assertEquals(ForayAttendanceDutyModeEnum.WEEKDAY,
                ForayAttendanceDutyModeEnum.of(null, 2));
        assertNull(ForayAttendanceDutyModeEnum.of(tuesday, 2), "两者都填属于非法登记");
        assertNull(ForayAttendanceDutyModeEnum.of(null, null), "两者都不填属于非法登记");

        assertTrue(ForayAttendanceDutyModeEnum.WEEKDAY.covers(null, 2, tuesday));
        assertFalse(ForayAttendanceDutyModeEnum.WEEKDAY.covers(null, 3, tuesday));
        assertTrue(ForayAttendanceDutyModeEnum.DATE.covers(tuesday, null, tuesday));

        assertEquals(List.of(285L, 286L),
                ForayAttendanceDutyModeEnum.preferDateRows(List.of(285L, 286L), List.of(287L)));
        assertEquals(List.of(287L),
                ForayAttendanceDutyModeEnum.preferDateRows(List.of(), List.of(287L)));
        assertEquals(List.of(), ForayAttendanceDutyModeEnum.preferDateRows(null, null));

        assertEquals(2, ForayAttendanceDutyModeEnum.parseWeekday("周二"));
        assertEquals(2, ForayAttendanceDutyModeEnum.parseWeekday(" Tue "));
        assertEquals(7, ForayAttendanceDutyModeEnum.parseWeekday("周日"));
        assertEquals(7, ForayAttendanceDutyModeEnum.parseWeekday("sunday"));
        assertNull(ForayAttendanceDutyModeEnum.parseWeekday("周五晚"));
        assertNull(ForayAttendanceDutyModeEnum.parseWeekday("  "));
    }
}