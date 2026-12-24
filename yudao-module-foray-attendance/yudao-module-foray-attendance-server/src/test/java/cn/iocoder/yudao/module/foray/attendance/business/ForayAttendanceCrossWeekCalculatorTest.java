package cn.iocoder.yudao.module.foray.attendance.business;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * t8 / OA-30：统一配对（pairAll）与跨周自然日归属（sessionsTouching）的语义测试。
 *
 * <p>与旧 {@code pairPunches} 的区别：不再按周窗口裁剪，周五 23:00 签到、周一 01:00 签退
 * 的 50 小时会话必须完整保留，再按自然日切分归属，跨周不丢不重。</p>
 */
class ForayAttendanceCrossWeekCalculatorTest {

    /** 2026-11-30 是周一。 */
    private static final LocalDate MONDAY = LocalDate.of(2026, 11, 30);
    private static final LocalDate FRIDAY = MONDAY.plusDays(4);
    private static final LocalDate NEXT_MONDAY = MONDAY.plusDays(7);

    @Test
    @DisplayName("跨周 50 小时：pairAll 不被周界切断，splitByDay 按自然日切分且总和相等")
    void crossWeekFiftyHoursKeptAndSplitByNaturalDay() {
        List<ForayAttendancePunchRow> rows = ForayAttendanceCalculator.pairAll(List.of(
                ForayAttendancePunchEvent.checkIn(1L, LocalDateTime.of(FRIDAY, java.time.LocalTime.of(23, 0))),
                ForayAttendancePunchEvent.checkOut(2L, LocalDateTime.of(NEXT_MONDAY, java.time.LocalTime.of(1, 0)))));

        assertEquals(1, rows.size());
        ForayAttendancePunchRow session = rows.get(0);
        assertTrue(session.isValidSession());
        assertEquals(50 * 3600L, java.time.Duration.between(session.checkInAt(), session.checkOutAt()).getSeconds());

        Map<LocalDate, Long> split = ForayAttendanceCalculator.splitByDay(session);
        assertEquals(3600L, split.get(FRIDAY));
        assertEquals(86400L, split.get(FRIDAY.plusDays(1)));
        assertEquals(86400L, split.get(FRIDAY.plusDays(2)));
        assertEquals(3600L, split.get(NEXT_MONDAY));
        long total = split.values().stream().mapToLong(Long::longValue).sum();
        assertEquals(50 * 3600L, total);
        assertEquals(4, split.size());
    }

    @Test
    @DisplayName("跨周会话两周都可见、各周只计本周自然日份额（不丢不重）")
    void crossWeekSessionIsAttributedToBothWeeksWithoutLossOrDuplicate() {
        List<ForayAttendancePunchRow> session = ForayAttendanceCalculator.pairAll(List.of(
                ForayAttendancePunchEvent.checkIn(1L, LocalDateTime.of(FRIDAY, java.time.LocalTime.of(23, 0))),
                ForayAttendancePunchEvent.checkOut(2L, LocalDateTime.of(NEXT_MONDAY, java.time.LocalTime.of(1, 0)))));

        assertEquals(1, ForayAttendanceCalculator.sessionsTouching(session, MONDAY, MONDAY.plusDays(6)).size());
        assertEquals(1, ForayAttendanceCalculator.sessionsTouching(session, NEXT_MONDAY, NEXT_MONDAY.plusDays(6)).size());
        assertTrue(ForayAttendanceCalculator.sessionsTouching(session, MONDAY.minusWeeks(1), MONDAY.minusDays(1)).isEmpty());

        List<ForayAttendanceDayRow> week1 = ForayAttendanceCalculator.dayRows(session, MONDAY, false);
        List<ForayAttendanceDayRow> week2 = ForayAttendanceCalculator.dayRows(session, NEXT_MONDAY, false);
        assertEquals(7, week1.size());
        long week1Seconds = week1.stream().mapToLong(ForayAttendanceCalculator::secondsOf).sum();
        long week2Seconds = week2.stream().mapToLong(ForayAttendanceCalculator::secondsOf).sum();
        assertEquals(49 * 3600L, week1Seconds, "周五 1h + 周六 24h + 周日 24h");
        assertEquals(1 * 3600L, week2Seconds, "周一 1h");
        assertEquals(50 * 3600L, week1Seconds + week2Seconds, "跨周不丢不重");

        ForayAttendanceDayRow fridayRow = week1.get(4);
        assertEquals(0, new java.math.BigDecimal("1.0000").compareTo(fridayRow.hours()));
        assertEquals(1, fridayRow.closedSessions());
        assertEquals(LocalDateTime.of(FRIDAY, java.time.LocalTime.of(23, 0)), fridayRow.firstCheckInAt());
        assertNull(fridayRow.lastCheckOutAt(), "签退落在下周一，不属于本周");
        assertEquals(0, new java.math.BigDecimal("24.0000").compareTo(week1.get(5).hours()));
        assertEquals(0, new java.math.BigDecimal("24.0000").compareTo(week1.get(6).hours()));

        ForayAttendanceDayRow nextMondayRow = week2.get(0);
        assertEquals(0, new java.math.BigDecimal("1.0000").compareTo(nextMondayRow.hours()));
        assertEquals(0, nextMondayRow.openSessions(), "跨周闭合的会话不是异常");
    }

    @Test
    @DisplayName("pairAll：重复签到保留最早、游离签退、未闭合签到都按原语义产出")
    void pairAllHandlesDuplicateOrphanAndOpen() {
        List<ForayAttendancePunchRow> rows = ForayAttendanceCalculator.pairAll(List.of(
                ForayAttendancePunchEvent.checkIn(1L, LocalDateTime.of(FRIDAY, java.time.LocalTime.of(9, 0))),
                ForayAttendancePunchEvent.checkIn(2L, LocalDateTime.of(FRIDAY, java.time.LocalTime.of(9, 5))),
                ForayAttendancePunchEvent.checkOut(3L, LocalDateTime.of(FRIDAY, java.time.LocalTime.of(10, 0))),
                ForayAttendancePunchEvent.checkOut(4L, LocalDateTime.of(FRIDAY, java.time.LocalTime.of(18, 0)))));
        // 第一条会话 09:00–10:00（重复签到保留最早），18:00 成为游离签退
        assertEquals(2, rows.size());
        ForayAttendancePunchRow paired = rows.get(0);
        assertEquals(LocalDateTime.of(FRIDAY, java.time.LocalTime.of(9, 0)), paired.checkInAt());
        assertEquals(LocalDateTime.of(FRIDAY, java.time.LocalTime.of(10, 0)), paired.checkOutAt());
        assertTrue(paired.isValidSession());
        assertTrue(rows.get(1).isOrphanCheckOut());

        List<ForayAttendancePunchRow> open = ForayAttendanceCalculator.pairAll(List.of(
                ForayAttendancePunchEvent.checkIn(1L, LocalDateTime.of(FRIDAY, java.time.LocalTime.of(23, 0)))));
        assertEquals(1, open.size());
        assertNull(open.get(0).checkOutAt());
        assertEquals(1, ForayAttendanceCalculator.dayRows(open, MONDAY, false).get(4).openSessions());
        assertEquals(1, ForayAttendanceCalculator.sessionsTouching(open, MONDAY, MONDAY.plusDays(6)).size());
        assertTrue(ForayAttendanceCalculator.sessionsTouching(open, NEXT_MONDAY, NEXT_MONDAY.plusDays(6)).isEmpty(),
                "未闭合签到的锚定日是周五，不归入下一周");
    }

    @Test
    @DisplayName("指纹包含完整会话（含跨周边界签退），边界签退变化即改变指纹")
    void fingerprintIncludesBoundaryCheckOut() {
        List<ForayAttendancePunchRow> base = ForayAttendanceCalculator.pairAll(List.of(
                ForayAttendancePunchEvent.checkIn(1L, LocalDateTime.of(FRIDAY, java.time.LocalTime.of(23, 0))),
                ForayAttendancePunchEvent.checkOut(2L, LocalDateTime.of(NEXT_MONDAY, java.time.LocalTime.of(1, 0)))));
        List<ForayAttendancePunchRow> changed = ForayAttendanceCalculator.pairAll(List.of(
                ForayAttendancePunchEvent.checkIn(1L, LocalDateTime.of(FRIDAY, java.time.LocalTime.of(23, 0))),
                ForayAttendancePunchEvent.checkOut(2L, LocalDateTime.of(NEXT_MONDAY, java.time.LocalTime.of(2, 0)))));
        String fp1 = ForayAttendanceCalculator.fingerprint(base, List.of());
        String fp2 = ForayAttendanceCalculator.fingerprint(changed, List.of());
        assertNotEquals(fp1, fp2);
        assertEquals(fp1, ForayAttendanceCalculator.fingerprint(base, List.of()));
    }

    @Test
    @DisplayName("周日 23–周一 01：前周周日 1h、次周周一 1h，按自然日各归其周，无未闭合/游离异常")
    void sundayNightToMondaySplitsOneHourEachWeek() {
        LocalDate sunday = MONDAY.plusDays(6);
        List<ForayAttendancePunchRow> rows = ForayAttendanceCalculator.pairAll(List.of(
                ForayAttendancePunchEvent.checkIn(1L, LocalDateTime.of(sunday, java.time.LocalTime.of(23, 0))),
                ForayAttendancePunchEvent.checkOut(2L, LocalDateTime.of(NEXT_MONDAY, java.time.LocalTime.of(1, 0)))));

        ForayAttendanceWeekSummary week1 = ForayAttendanceCalculator.calcWeek(rows, List.of(), MONDAY, 1800,
                java.math.BigDecimal.ZERO, java.math.BigDecimal.ZERO);
        ForayAttendanceWeekSummary week2 = ForayAttendanceCalculator.calcWeek(rows, List.of(), NEXT_MONDAY, 1800,
                java.math.BigDecimal.ZERO, java.math.BigDecimal.ZERO);
        assertEquals(1 * 3600L, week1.dayRows().stream().mapToLong(ForayAttendanceCalculator::secondsOf).sum());
        assertEquals(1 * 3600L, week2.dayRows().stream().mapToLong(ForayAttendanceCalculator::secondsOf).sum());
        assertEquals(3600L, ForayAttendanceCalculator.secondsOf(week1.dayRows().get(6)));
        assertEquals(3600L, ForayAttendanceCalculator.secondsOf(week2.dayRows().get(0)));
        assertEquals(0, week1.anomalyCount());
        assertEquals(0, week2.anomalyCount());
    }

    @Test
    @DisplayName("周五 23–周一 01 的 50 小时周结算：本周 49h、下周 1h，无异常日")
    void crossWeekFiftyHoursSettlesIntoTwoWeeks() {
        List<ForayAttendancePunchRow> rows = ForayAttendanceCalculator.pairAll(List.of(
                ForayAttendancePunchEvent.checkIn(1L, LocalDateTime.of(FRIDAY, java.time.LocalTime.of(23, 0))),
                ForayAttendancePunchEvent.checkOut(2L, LocalDateTime.of(NEXT_MONDAY, java.time.LocalTime.of(1, 0)))));
        ForayAttendanceWeekSummary week1 = ForayAttendanceCalculator.calcWeek(rows, List.of(), MONDAY, 1800, java.math.BigDecimal.ZERO, java.math.BigDecimal.ZERO);
        ForayAttendanceWeekSummary week2 = ForayAttendanceCalculator.calcWeek(rows, List.of(), NEXT_MONDAY, 1800, java.math.BigDecimal.ZERO, java.math.BigDecimal.ZERO);
        assertEquals(49 * 3600L, week1.dayRows().stream().mapToLong(ForayAttendanceCalculator::secondsOf).sum());
        assertEquals(1 * 3600L, week2.dayRows().stream().mapToLong(ForayAttendanceCalculator::secondsOf).sum());
        assertEquals(0, week1.anomalyCount());
        assertEquals(0, week2.anomalyCount());
        assertTrue(week1.ok());
        assertFalse(week2.ok(), "按既有规则，下周仅有 1 小时，不满足 1800 分钟要求");
    }

}
