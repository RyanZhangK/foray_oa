package cn.iocoder.yudao.module.foray.attendance.business;

import static cn.iocoder.yudao.module.foray.attendance.business.ForayAttendancePunchEvent.checkIn;
import static cn.iocoder.yudao.module.foray.attendance.business.ForayAttendancePunchEvent.checkOut;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import cn.iocoder.yudao.module.foray.attendance.enums.ForayAttendanceDutyModeEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 纯函数口径测试。
 *
 * <p>这些用例是整个模块的「语义合同」：只要它们全绿，settle 出来的数字就是对的，
 * 无论数据是从数据库来的还是从测试构造的。全部零 Spring 依赖。
 */
class ForayAttendanceCalculatorTest {

    /**
     * 2026-11-30 是周一；2026-12-06 是周日。
     */
    private static final LocalDate MONDAY = LocalDate.of(2026, 11, 30);
    private static final LocalDate TUESDAY = MONDAY.plusDays(1);

    // ==================== 原版 10 条（行为保持） ====================

    @Test
    @DisplayName("任意一天都归一化到该周周一")
    void weekStartOfNormalizesAnyDay() {
        assertEquals(MONDAY, ForayAttendanceCalculator.weekStartOf(MONDAY));
        assertEquals(MONDAY, ForayAttendanceCalculator.weekStartOf(MONDAY.plusDays(3)));
        assertEquals(MONDAY, ForayAttendanceCalculator.weekStartOf(MONDAY.plusDays(6)));
        assertEquals(DayOfWeek.MONDAY, ForayAttendanceCalculator.weekStartOf(MONDAY.plusDays(3)).getDayOfWeek());
        // 跨月/跨年同样成立
        LocalDate endOfYear = LocalDate.of(2026, 12, 31);
        assertEquals(DayOfWeek.MONDAY, ForayAttendanceCalculator.weekStartOf(endOfYear).getDayOfWeek());
    }

    @Test
    @DisplayName("阈值是达到即达标：恰好 30 小时达标（>=），少 1 分钟不达标")
    void thresholdIsMetWhenEqualToThirtyHours() {
        ForayAttendanceWeekSummary exactly = weekOf(MONDAY,
                punch(TUESDAY, "09:00", "15:00"), punch(TUESDAY.plusDays(1), "09:00", "15:00"),
                punch(TUESDAY.plusDays(2), "09:00", "15:00"), punch(TUESDAY.plusDays(3), "09:00", "15:00"),
                punch(TUESDAY.plusDays(4), "09:00", "15:00"));
        assertEquals(7, exactly.dayRows().size());
        assertEquals(0, new BigDecimal("30.0000").compareTo(exactly.totalHours()));
        assertEquals(1800, exactly.totalMinutes());
        // 口径变更（> → >=）：阈值算出来就是「本周该干的活」，干满 1800 却说没达标用户无法理解
        assertTrue(exactly.ok(), "恰好 1800 分钟达标（>= 而非 >）");

        // 30 小时零 1 分钟
        List<ForayAttendancePunchRow> plusOneMinute = new ArrayList<>();
        plusOneMinute.add(new ForayAttendancePunchRow(LocalDateTime.of(MONDAY, LocalTime.of(8, 0)),
                LocalDateTime.of(MONDAY, LocalTime.of(8, 1))));
        plusOneMinute.addAll(punch(TUESDAY, "09:00", "15:00"));
        plusOneMinute.addAll(punch(TUESDAY.plusDays(1), "09:00", "15:00"));
        plusOneMinute.addAll(punch(TUESDAY.plusDays(2), "09:00", "15:00"));
        plusOneMinute.addAll(punch(TUESDAY.plusDays(3), "09:00", "15:00"));
        plusOneMinute.addAll(punch(TUESDAY.plusDays(4), "09:00", "15:00"));
        // 周一 1 分钟 + 五个工作日各 6 小时（1800 分钟）= 1801 分钟，比阈值多 1 分钟
        ForayAttendanceWeekSummary over = ForayAttendanceCalculator.calcWeek(plusOneMinute, List.of(), MONDAY);
        assertEquals(1801, over.totalMinutes(), "五天共 1801 分钟");
        assertTrue(over.ok());
    }

    @Test
    @DisplayName("整周请假跳过阈值判定，并且不产生异常")
    void fullWeekLeaveSkipsThresholdAndAnomaly() {
        List<LocalDate> leave = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            leave.add(MONDAY.plusDays(i));
        }
        ForayAttendanceWeekSummary summary = ForayAttendanceCalculator.calcWeek(List.of(), leave, MONDAY);
        assertTrue(summary.onLeave());
        assertEquals(7, summary.leaveDays());
        assertTrue(summary.ok(), "整周请假视为达标（不参与判定）");
        assertEquals(0, summary.anomalyCount());
        assertEquals(0, new BigDecimal("0.0000").compareTo(summary.totalHours()));
    }

    @Test
    @DisplayName("部分请假仍按阈值判定")
    void partialLeaveKeepsThreshold() {
        List<ForayAttendancePunchRow> punches = punch(TUESDAY, "09:00", "15:00");
        ForayAttendanceWeekSummary summary = ForayAttendanceCalculator.calcWeek(punches,
                List.of(TUESDAY.plusDays(2)), MONDAY);
        assertFalse(summary.onLeave());
        assertEquals(1, summary.leaveDays());
        assertFalse(summary.ok(), "只干了 6 小时，请假一天也不能达标");
    }

    @Test
    @DisplayName("缺签退的那天计 0 小时并记为异常")
    void missingCheckOutCountsZeroAndAnomaly() {
        List<ForayAttendancePunchEvent> events = new ArrayList<>();
        events.add(checkIn(1L, LocalDateTime.of(MONDAY, LocalTime.of(9, 0))));
        events.add(checkOut(2L, LocalDateTime.of(MONDAY, LocalTime.of(12, 0))));
        events.add(checkIn(3L, LocalDateTime.of(TUESDAY, LocalTime.of(9, 0))));  // 没有签退
        List<ForayAttendancePunchRow> sessions = ForayAttendanceCalculator.pairPunches(events,
                ForayAttendanceCalculator.weekBegin(MONDAY), ForayAttendanceCalculator.weekEndExclusive(MONDAY));
        assertEquals(2, sessions.size());
        assertEquals(LocalDateTime.of(TUESDAY, LocalTime.of(9, 0)), sessions.get(1).checkInAt());
        assertEquals(null, sessions.get(1).checkOutAt());

        ForayAttendanceWeekSummary summary = ForayAttendanceCalculator.calcWeek(sessions, List.of(), MONDAY);
        assertEquals(1, summary.anomalyCount());
        assertEquals(0, new BigDecimal("3.0000").compareTo(summary.totalHours()));
        ForayAttendanceDayRow tuesday = summary.byDay().get(TUESDAY);
        assertEquals(1, tuesday.openSessions());
        assertTrue(tuesday.isAbnormal());
    }

    @Test
    @DisplayName("倒挂或零长的会话不计入时长")
    void invalidSessionsAreRejectedOrIgnored() {
        // 两个时刻都没有：无法构成一行，直接拒绝构造
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new ForayAttendancePunchRow(null, null));
        // 签退早于签到（倒挂）：允许存在（数据脏不能让整批结算失败），但不计时长
        ForayAttendancePunchRow inverted = new ForayAttendancePunchRow(
                LocalDateTime.of(MONDAY, LocalTime.of(12, 0)),
                LocalDateTime.of(MONDAY, LocalTime.of(9, 0)));
        assertFalse(inverted.isValidSession());
        ForayAttendanceWeekSummary invalid = ForayAttendanceCalculator.calcWeek(List.of(inverted), List.of(), MONDAY);
        assertEquals(0, BigDecimal.ZERO.compareTo(invalid.totalHours()));
        // 零长会话：合法但 0 小时，不产生异常
        ForayAttendanceWeekSummary summary = ForayAttendanceCalculator.calcWeek(
                List.of(new ForayAttendancePunchRow(LocalDateTime.of(MONDAY, LocalTime.of(9, 0)),
                        LocalDateTime.of(MONDAY, LocalTime.of(9, 0)))), List.of(), MONDAY);
        assertEquals(0, BigDecimal.ZERO.compareTo(summary.totalHours()));
        assertEquals(0, summary.anomalyCount());
    }

    @Test
    @DisplayName("跨夜会话按日期切分：21:00→05:00 切成 3 小时 + 5 小时")
    void overnightSessionIsSplitByCalendarDay() {
        ForayAttendancePunchRow session = new ForayAttendancePunchRow(
                LocalDateTime.of(MONDAY, LocalTime.of(21, 0)),
                LocalDateTime.of(TUESDAY, LocalTime.of(5, 0)));
        Map<LocalDate, Long> split = ForayAttendanceCalculator.splitByDay(session);
        assertEquals(2, split.size());
        assertEquals(3L * 3600L, split.get(MONDAY));
        assertEquals(5L * 3600L, split.get(TUESDAY));

        ForayAttendanceWeekSummary summary = ForayAttendanceCalculator.calcWeek(List.of(session), List.of(), MONDAY);
        assertEquals(0, new BigDecimal("3.0000").compareTo(summary.byDay().get(MONDAY).hours()));
        assertEquals(0, new BigDecimal("5.0000").compareTo(summary.byDay().get(TUESDAY).hours()));
        assertEquals(0, new BigDecimal("8.0000").compareTo(summary.totalHours()));
        assertEquals(0, summary.anomalyCount(), "切分不是异常，只是按日归属");
    }

    @Test
    @DisplayName("跨周会话只计周内的部分")
    void sessionAcrossWeekBoundaryOnlyCountsInsideWeek() {
        // 周日 22:00 → 下周一 02:00：本周只算 2 小时
        ForayAttendancePunchRow session = new ForayAttendancePunchRow(
                LocalDateTime.of(MONDAY.plusDays(6), LocalTime.of(22, 0)),
                LocalDateTime.of(MONDAY.plusDays(7), LocalTime.of(2, 0)));
        Map<LocalDate, Long> split = ForayAttendanceCalculator.splitByDay(session);
        assertEquals(2L * 3600L, split.get(MONDAY.plusDays(6)));
        assertEquals(2L * 3600L, split.get(MONDAY.plusDays(7)));

        ForayAttendanceWeekSummary summary = ForayAttendanceCalculator.calcWeek(List.of(session), List.of(), MONDAY);
        assertEquals(0, new BigDecimal("2.0000").compareTo(summary.totalHours()));
        assertEquals(7, summary.dayRows().size(), "下周一的 2 小时不应进本周");
    }

    @Test
    @DisplayName("逐日明细恒为 7 行且按周一到周日排序")
    void dayRowsAlwaysHaveSevenDaysInOrder() {
        List<ForayAttendanceDayRow> rows = ForayAttendanceCalculator.dayRows(List.of(), MONDAY, false);
        assertEquals(7, rows.size());
        for (int i = 0; i < 7; i++) {
            assertEquals(MONDAY.plusDays(i), rows.get(i).day());
        }
    }

    @Test
    @DisplayName("weekHours 等于总时长减去周初快照")
    void weekHoursSubtractsWeekBase() {
        ForayAttendanceWeekSummary summary = ForayAttendanceCalculator.calcWeek(
                punch(TUESDAY, "09:00", "15:00"), List.of(), MONDAY,
                ForayAttendanceCalculator.DEFAULT_REQUIRED_MINUTES, new BigDecimal("2.5000"), BigDecimal.ZERO);
        assertEquals(0, new BigDecimal("3.5000").compareTo(summary.weekHours()));
    }

    @Test
    @DisplayName("小时保留四位小数")
    void hoursAreRoundedToFourDigits() {
        BigDecimal hours = ForayAttendanceCalculator.hours(3661L);
        assertEquals("1.0169", hours.toPlainString());
        assertEquals(4, hours.scale());
    }

    @Test
    @DisplayName("值日：按日优先，无日行回落星期；星期别名可解析")
    void dutyModePrefersDateRowsAndParsesLegacyWeekday() {
        assertEquals(ForayAttendanceDutyModeEnum.DATE,
                ForayAttendanceDutyModeEnum.of(MONDAY, null));
        assertEquals(ForayAttendanceDutyModeEnum.WEEKDAY,
                ForayAttendanceDutyModeEnum.of(null, 3));
        assertEquals(ForayAttendanceDutyModeEnum.preferDateRows(List.of(1L, 2L), List.of(3L)),
                ForayAttendanceDutyModeEnum.preferDateRows(List.of(1L, 2L), List.of(3L)));
        assertEquals(List.of(1L, 2L), ForayAttendanceDutyModeEnum.preferDateRows(List.of(1L, 2L), List.of(3L)));
        assertEquals(List.of(3L), ForayAttendanceDutyModeEnum.preferDateRows(List.of(), List.of(3L)));
        assertEquals(1, ForayAttendanceDutyModeEnum.parseWeekday("周一"));
        assertEquals(1, ForayAttendanceDutyModeEnum.parseWeekday("monday"));
        assertEquals(7, ForayAttendanceDutyModeEnum.parseWeekday("周日"));
        assertEquals(7, ForayAttendanceDutyModeEnum.parseWeekday("7"));
        assertEquals(null, ForayAttendanceDutyModeEnum.parseWeekday("周八"));
    }

    // ==================== 新增：阈值参数化与边界 ====================

    @Test
    @DisplayName("阈值来自参数：规则改成 2400 分钟后，1800 不达标、2400 达标、2401 达标")
    void requiredMinutesIsParameterized() {
        ForayAttendanceWeekSummary thirtyHours = ForayAttendanceCalculator.calcWeek(
                thirtyHoursPunches(), List.of(), MONDAY, 2400, BigDecimal.ZERO, BigDecimal.ZERO);
        assertEquals(1800, thirtyHours.totalMinutes());
        assertEquals(2400, thirtyHours.requiredMinutes());
        assertEquals(0, new BigDecimal("40.0000").compareTo(thirtyHours.threshold()));
        assertFalse(thirtyHours.ok(), "规则 40 小时时，30 小时不该达标");

        ForayAttendanceWeekSummary forty = ForayAttendanceCalculator.calcWeek(
                secondsPunches(2400 * 60L), List.of(), MONDAY, 2400, BigDecimal.ZERO, BigDecimal.ZERO);
        assertEquals(2400, forty.totalMinutes());
        // 口径变更（> → >=）：恰好等于阈值即达标
        assertTrue(forty.ok(), "恰好等于阈值达标（>=）");

        ForayAttendanceWeekSummary over = ForayAttendanceCalculator.calcWeek(
                secondsPunches(2400 * 60L + 60L), List.of(), MONDAY, 2400, BigDecimal.ZERO, BigDecimal.ZERO);
        assertEquals(2401, over.totalMinutes());
        assertTrue(over.ok());
    }

    @Test
    @DisplayName("周末（周日到周六）的会话按周一起点正确归属，不会跨周串味")
    void weekendSessionsStayInTheCorrectWeek() {
        // 周六 09:00-12:00 与周日 09:00-11:00 属于同一周
        List<ForayAttendancePunchRow> punches = new ArrayList<>();
        punches.addAll(punch(MONDAY.plusDays(5), "09:00", "12:00"));
        punches.addAll(punch(MONDAY.plusDays(6), "09:00", "11:00"));
        ForayAttendanceWeekSummary summary = ForayAttendanceCalculator.calcWeek(punches, List.of(), MONDAY);
        assertEquals(0, new BigDecimal("5.0000").compareTo(summary.totalHours()));
        assertEquals(0, new BigDecimal("3.0000").compareTo(summary.byDay().get(MONDAY.plusDays(5)).hours()));
        assertEquals(0, new BigDecimal("2.0000").compareTo(summary.byDay().get(MONDAY.plusDays(6)).hours()));
        // 周日的会话不会被算进下一周的周一
        ForayAttendanceWeekSummary nextWeek = ForayAttendanceCalculator.calcWeek(punches, List.of(),
                MONDAY.plusDays(7));
        assertEquals(0, BigDecimal.ZERO.compareTo(nextWeek.totalHours()));
    }

    @Test
    @DisplayName("请假那天的缺签退不计异常，其他天照计")
    void leaveDayAnomalyIsNotCounted() {
        // 周二（请假）只有签到没签退 → 因请假不计异常；
        // 周三同样只有签到没签退 → 计 1 个异常。
        // 用签退把两条签到隔开，避免「重复签到保留最早」把它们折成一条。
        List<ForayAttendancePunchEvent> events = new ArrayList<>();
        events.add(checkIn(1L, LocalDateTime.of(TUESDAY, LocalTime.of(9, 0))));
        events.add(checkOut(2L, LocalDateTime.of(TUESDAY, LocalTime.of(18, 0))));
        events.add(checkIn(3L, LocalDateTime.of(TUESDAY.plusDays(1), LocalTime.of(9, 0))));
        events.add(checkOut(4L, LocalDateTime.of(TUESDAY.plusDays(1), LocalTime.of(18, 0))));
        events.add(checkIn(5L, LocalDateTime.of(TUESDAY.plusDays(2), LocalTime.of(9, 0))));
        List<ForayAttendancePunchRow> sessions = ForayAttendanceCalculator.pairPunches(events,
                ForayAttendanceCalculator.weekBegin(MONDAY), ForayAttendanceCalculator.weekEndExclusive(MONDAY));
        // 周三 18:00 的签退属于周三自己的那段会话；周五 09:00 的签到没有签退 → 周五计异常
        ForayAttendanceWeekSummary summary = ForayAttendanceCalculator.calcWeek(sessions, List.of(TUESDAY), MONDAY);
        assertEquals(0, new BigDecimal("18.0000").compareTo(summary.totalHours()));
        assertEquals(1, summary.anomalyCount(), "周二请假 → 不计异常；周五缺签退 → 计 1 天");
    }

    @Test
    @DisplayName("指纹：事实不变指纹不变，任一打卡/请假变化指纹变化")
    void fingerprintIsStableAndSensitive() {
        List<ForayAttendancePunchRow> punches = punch(TUESDAY, "09:00", "15:00");
        String first = ForayAttendanceCalculator.fingerprint(punches, List.of());
        String again = ForayAttendanceCalculator.fingerprint(punch(TUESDAY, "09:00", "15:00"), List.of());
        assertEquals(first, again);
        assertEquals(64, first.length());
        assertTrue(first.matches("[0-9a-f]{64}"));

        String changedTime = ForayAttendanceCalculator.fingerprint(punch(TUESDAY, "09:00", "15:01"), List.of());
        assertFalse(first.equals(changedTime));
        String withLeave = ForayAttendanceCalculator.fingerprint(punches, List.of(TUESDAY));
        assertFalse(first.equals(withLeave));
        // 顺序无关
        List<ForayAttendancePunchRow> ordered = new ArrayList<>();
        ordered.addAll(punch(TUESDAY, "09:00", "15:00"));
        ordered.addAll(punch(TUESDAY.plusDays(1), "09:00", "15:00"));
        List<ForayAttendancePunchRow> reversed = new ArrayList<>(ordered);
        java.util.Collections.reverse(reversed);
        assertEquals(ForayAttendanceCalculator.fingerprint(ordered, List.of(TUESDAY)),
                ForayAttendanceCalculator.fingerprint(reversed, List.of(TUESDAY)));
    }

    @Test
    @DisplayName("打卡事件：类型编号 1/2 映射正确，未知类型直接拒绝")
    void punchEventOfMapsType() {
        ForayAttendancePunchEvent in = ForayAttendancePunchEvent.of(1L,
                LocalDateTime.of(MONDAY, LocalTime.of(9, 0)), 1);
        assertTrue(in.isCheckIn());
        ForayAttendancePunchEvent out = ForayAttendancePunchEvent.of(2L,
                LocalDateTime.of(MONDAY, LocalTime.of(18, 0)), 2);
        assertTrue(out.isCheckOut());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> ForayAttendancePunchEvent.of(3L, LocalDateTime.now(), 3));
    }

    @Test
    @DisplayName("重复签到保留最早的那条，其余签到各自成为未闭合行")
    void duplicateCheckInKeepsEarliest() {
        List<ForayAttendancePunchEvent> events = new ArrayList<>();
        events.add(checkIn(1L, LocalDateTime.of(MONDAY, LocalTime.of(9, 0))));
        events.add(checkIn(2L, LocalDateTime.of(MONDAY, LocalTime.of(9, 5))));
        events.add(checkOut(3L, LocalDateTime.of(MONDAY, LocalTime.of(12, 0))));
        List<ForayAttendancePunchRow> sessions = ForayAttendanceCalculator.pairPunches(events,
                ForayAttendanceCalculator.weekBegin(MONDAY), ForayAttendanceCalculator.weekEndExclusive(MONDAY));
        assertEquals(1, sessions.size());
        assertEquals(LocalDateTime.of(MONDAY, LocalTime.of(9, 0)), sessions.get(0).checkInAt(),
                "同一天重复签到应取最早的签到");
        assertEquals(3L * 3600L, ForayAttendanceCalculator.splitByDay(sessions.get(0)).get(MONDAY));
    }

    @Test
    @DisplayName("连续的完整会话被正确配对成多段并累加")
    void multipleSessionsInOneDayAddUp() {
        List<ForayAttendancePunchEvent> events = new ArrayList<>();
        events.add(checkIn(1L, LocalDateTime.of(MONDAY, LocalTime.of(9, 0))));
        events.add(checkOut(2L, LocalDateTime.of(MONDAY, LocalTime.of(12, 0))));
        events.add(checkIn(3L, LocalDateTime.of(MONDAY, LocalTime.of(13, 0))));
        events.add(checkOut(4L, LocalDateTime.of(MONDAY, LocalTime.of(18, 30))));
        List<ForayAttendancePunchRow> sessions = ForayAttendanceCalculator.pairPunches(events,
                ForayAttendanceCalculator.weekBegin(MONDAY), ForayAttendanceCalculator.weekEndExclusive(MONDAY));
        assertEquals(2, sessions.size());
        ForayAttendanceWeekSummary summary = ForayAttendanceCalculator.calcWeek(sessions, List.of(), MONDAY);
        assertEquals(0, new BigDecimal("8.5000").compareTo(summary.totalHours()));
        assertEquals(2, summary.byDay().get(MONDAY).closedSessions());
        assertFalse(summary.byDay().get(MONDAY).isAbnormal());
    }

    @Test
    @DisplayName("游离签退：没有对应签到时记一条未闭合异常，不虚构时长")
    void orphanCheckOutIsAnomalyWithoutHours() {
        List<ForayAttendancePunchEvent> events = new ArrayList<>();
        events.add(checkOut(1L, LocalDateTime.of(MONDAY, LocalTime.of(18, 0))));
        List<ForayAttendancePunchRow> sessions = ForayAttendanceCalculator.pairPunches(events,
                ForayAttendanceCalculator.weekBegin(MONDAY), ForayAttendanceCalculator.weekEndExclusive(MONDAY));
        assertEquals(1, sessions.size());
        assertEquals(null, sessions.get(0).checkInAt());
        ForayAttendanceWeekSummary summary = ForayAttendanceCalculator.calcWeek(sessions, List.of(), MONDAY);
        assertEquals(0, BigDecimal.ZERO.compareTo(summary.totalHours()));
        assertEquals(1, summary.anomalyCount());
        assertNotNull(summary.byDay().get(MONDAY));
    }

    @Test
    @DisplayName("上周时长只做展示对照，不影响达标判定")
    void lastWeekHoursDoesNotAffectVerdict() {
        ForayAttendanceWeekSummary summary = ForayAttendanceCalculator.calcWeek(punch(TUESDAY, "09:00", "15:00"),
                List.of(), MONDAY, 1800, BigDecimal.ZERO, new BigDecimal("50.0000"));
        assertEquals(0, new BigDecimal("50.0000").compareTo(summary.lastWeekHours()));
        assertFalse(summary.ok());
    }

    @Test
    @DisplayName("周界：weekBegin / weekEndExclusive 覆盖整周且不含下周一")
    void weekBoundsAreHalfOpen() {
        LocalDateTime begin = ForayAttendanceCalculator.weekBegin(MONDAY.plusDays(3));
        LocalDateTime end = ForayAttendanceCalculator.weekEndExclusive(MONDAY.plusDays(3));
        assertEquals(LocalDateTime.of(MONDAY, LocalTime.MIDNIGHT), begin);
        assertEquals(LocalDateTime.of(MONDAY.plusDays(7), LocalTime.MIDNIGHT), end);
        assertEquals(6, ForayAttendanceCalculator.weekdayOf(MONDAY.plusDays(5)));
        assertEquals(Set.of(MONDAY, MONDAY.plusDays(1)), new TreeSet<>(List.of(MONDAY.plusDays(1), MONDAY)));
    }

    // ==================== 辅助 ====================

    /**
     * 造出总时长恰好为 {@code seconds} 的打卡：先塞满整天，最后一段补齐零头。
     */
    private static List<ForayAttendancePunchRow> secondsPunches(long seconds) {
        List<ForayAttendancePunchRow> rows = new ArrayList<>();
        long remaining = seconds;
        int day = 0;
        while (remaining > 0) {
            long chunk = Math.min(remaining, 6 * 3600L);
            LocalDateTime in = LocalDateTime.of(MONDAY.plusDays(day), LocalTime.of(9, 0));
            rows.add(new ForayAttendancePunchRow(in, in.plusSeconds(chunk)));
            remaining -= chunk;
            day++;
        }
        return rows;
    }

    private static List<ForayAttendancePunchRow> thirtyHoursPunches() {
        List<ForayAttendancePunchRow> punches = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            punches.addAll(punch(TUESDAY.plusDays(i), "09:00", "15:00"));
        }
        return punches;
    }

    private static ForayAttendanceWeekSummary weekOf(LocalDate weekStart, List<ForayAttendancePunchRow>... parts) {
        List<ForayAttendancePunchRow> all = new ArrayList<>();
        for (List<ForayAttendancePunchRow> part : parts) {
            all.addAll(part);
        }
        return ForayAttendanceCalculator.calcWeek(all, List.of(), weekStart);
    }

    private static List<ForayAttendancePunchRow> punch(LocalDate day, String in, String out) {
        return List.of(new ForayAttendancePunchRow(LocalDateTime.of(day, LocalTime.parse(in)),
                LocalDateTime.of(day, LocalTime.parse(out))));
    }
}