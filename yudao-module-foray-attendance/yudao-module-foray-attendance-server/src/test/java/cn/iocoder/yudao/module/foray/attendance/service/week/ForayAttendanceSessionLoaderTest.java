package cn.iocoder.yudao.module.foray.attendance.service.week;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendancePunchRow;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendancePunchDO;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendancePunchMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 统一会话加载器：跨周边界补取 + 连续配对 + 自然日归属。
 */
class ForayAttendanceSessionLoaderTest {

    private static final Long USER_ID = 1024L;
    /** 2026-11-30 周一。 */
    private static final LocalDate MONDAY = LocalDate.of(2026, 11, 30);
    private static final LocalDate FRIDAY = MONDAY.plusDays(4);
    private static final LocalDate SUNDAY = MONDAY.plusDays(6);
    private static final LocalDate NEXT_MONDAY = MONDAY.plusDays(7);

    private final ForayAttendancePunchMapper punchMapper = mock(ForayAttendancePunchMapper.class);
    private ForayAttendanceSessionLoader loader;

    @BeforeEach
    void setUp() {
        loader = new ForayAttendanceSessionLoader();
        ReflectionTestUtils.setField(loader, "punchMapper", punchMapper);
    }

    @Test
    @DisplayName("右边界：周五 23:00 后挂起，补取周一 01:00 签退后得到完整 50h 会话")
    void rightBoundaryCheckoutClosesCrossWeekSession() {
        when(punchMapper.selectListByUserIdAndTimeRange(eq(USER_ID), eq(MONDAY.atStartOfDay()),
                eq(NEXT_MONDAY.atStartOfDay()))).thenReturn(List.of(
                punch(1L, MONDAY, 9, 0, 1), punch(2L, MONDAY, 17, 0, 2),
                punch(3L, FRIDAY, 23, 0, 1)));
        when(punchMapper.selectLastValidCheckOutBefore(eq(USER_ID), any())).thenReturn(null);
        when(punchMapper.selectFirstValidCheckInAfter(eq(USER_ID), isNull(), isNull(), any())).thenReturn(null);
        when(punchMapper.selectFirstValidCheckOutAtOrAfter(eq(USER_ID), eq(NEXT_MONDAY.atStartOfDay())))
                .thenReturn(punch(4L, NEXT_MONDAY, 1, 0, 2));

        List<ForayAttendancePunchRow> sessions = loader.loadSessions(USER_ID, MONDAY, MONDAY.plusDays(6));

        assertEquals(2, sessions.size());
        ForayAttendancePunchRow crossWeek = sessions.get(1);
        assertEquals(LocalDateTime.of(FRIDAY, LocalTime.of(23, 0)), crossWeek.checkInAt());
        assertEquals(LocalDateTime.of(NEXT_MONDAY, LocalTime.of(1, 0)), crossWeek.checkOutAt());
        assertTrue(crossWeek.isValidSession());
        verify(punchMapper).selectFirstValidCheckOutAtOrAfter(USER_ID, NEXT_MONDAY.atStartOfDay());
    }

    @Test
    @DisplayName("左边界：最后一条有效签退之后的第一条签到跨入本周，配对后本周只取自然日份额")
    void leftBoundaryCheckInIsLoadedAndAttributed() {
        LocalDate tuesday = MONDAY.plusDays(1);
        when(punchMapper.selectListByUserIdAndTimeRange(eq(USER_ID), eq(tuesday.atStartOfDay()),
                eq(NEXT_MONDAY.atStartOfDay()))).thenReturn(List.of(
                punch(2L, tuesday, 1, 0, 2), punch(3L, tuesday, 9, 0, 1), punch(4L, tuesday, 17, 0, 2)));
        when(punchMapper.selectLastValidCheckOutBefore(eq(USER_ID), any())).thenReturn(null);
        when(punchMapper.selectFirstValidCheckInAfter(eq(USER_ID), isNull(), isNull(), any()))
                .thenReturn(punch(1L, MONDAY, 23, 0, 1));

        List<ForayAttendancePunchRow> sessions = loader.loadSessions(USER_ID, tuesday, MONDAY.plusDays(6));

        assertEquals(2, sessions.size());
        ForayAttendancePunchRow fromPreviousWeek = sessions.get(0);
        assertEquals(LocalDateTime.of(MONDAY, LocalTime.of(23, 0)), fromPreviousWeek.checkInAt());
        assertEquals(LocalDateTime.of(tuesday, LocalTime.of(1, 0)), fromPreviousWeek.checkOutAt());
        verify(punchMapper, never()).selectFirstValidCheckOutAtOrAfter(anyLong(), any());
    }

    @Test
    @DisplayName("无跨周边界时不做右边界查询；未闭合签到保持 OPEN 且不产生虚假会话")
    void openCheckInStaysOpenWhenNoLaterCheckout() {
        when(punchMapper.selectListByUserIdAndTimeRange(eq(USER_ID), any(), any())).thenReturn(List.of(
                punch(1L, FRIDAY, 23, 0, 1)));
        when(punchMapper.selectLastValidCheckOutBefore(eq(USER_ID), any())).thenReturn(null);
        when(punchMapper.selectFirstValidCheckInAfter(eq(USER_ID), isNull(), isNull(), any())).thenReturn(null);
        when(punchMapper.selectFirstValidCheckOutAtOrAfter(eq(USER_ID), eq(NEXT_MONDAY.atStartOfDay()))).thenReturn(null);

        List<ForayAttendancePunchRow> sessions = loader.loadSessions(USER_ID, MONDAY, MONDAY.plusDays(6));

        assertEquals(1, sessions.size());
        assertNull(sessions.get(0).checkOutAt());
        assertEquals(LocalDateTime.of(FRIDAY, LocalTime.of(23, 0)), sessions.get(0).checkInAt());
    }

    @Test
    @DisplayName("范围内普通会话：不触发边界补取，按原样返回")
    void plainWeekLoadsOnlyInRangeSessions() {
        when(punchMapper.selectListByUserIdAndTimeRange(eq(USER_ID), eq(MONDAY.atStartOfDay()),
                eq(NEXT_MONDAY.atStartOfDay()))).thenReturn(List.of(
                punch(1L, MONDAY, 9, 0, 1), punch(2L, MONDAY, 17, 0, 2)));
        when(punchMapper.selectLastValidCheckOutBefore(eq(USER_ID), any())).thenReturn(null);
        when(punchMapper.selectFirstValidCheckInAfter(eq(USER_ID), isNull(), isNull(), any())).thenReturn(null);

        List<ForayAttendancePunchRow> sessions = loader.loadSessions(USER_ID, MONDAY, MONDAY.plusDays(6));

        assertEquals(1, sessions.size());
        assertTrue(sessions.get(0).isValidSession());
        verify(punchMapper, never()).selectFirstValidCheckOutAtOrAfter(anyLong(), any());
    }

    @Test
    @DisplayName("周末闭区间：周日的闭合与未闭合会话都保留，工作日不受影响")
    void includesClosedAndOpenSundaySessions() {
        List<ForayAttendancePunchDO> punches = List.of(
                punch(1L, MONDAY, 9, 0, 1), punch(2L, MONDAY, 17, 0, 2),
                punch(3L, SUNDAY, 9, 0, 1), punch(4L, SUNDAY, 17, 0, 2), punch(5L, SUNDAY, 23, 0, 1));
        when(punchMapper.selectListByUserIdAndTimeRange(USER_ID, MONDAY.atStartOfDay(),
                NEXT_MONDAY.atStartOfDay())).thenReturn(punches);

        ForayAttendanceSessionLoader.LoadResult result = loader.load(USER_ID, MONDAY, SUNDAY);

        assertEquals(List.of(
                new ForayAttendancePunchRow(MONDAY.atTime(9, 0), MONDAY.atTime(17, 0)),
                new ForayAttendancePunchRow(SUNDAY.atTime(9, 0), SUNDAY.atTime(17, 0)),
                new ForayAttendancePunchRow(SUNDAY.atTime(23, 0), null)), result.sessions());
        assertEquals(punches, result.rangePunches());
        verify(punchMapper).selectFirstValidCheckOutAtOrAfter(USER_ID, NEXT_MONDAY.atStartOfDay());
    }

    @Test
    @DisplayName("单日闭区间：保留跨午夜进入当日的会话和当日普通会话")
    void singleDayIncludesOvernightAndSameDaySessions() {
        LocalDate tuesday = MONDAY.plusDays(1);
        LocalDate wednesday = tuesday.plusDays(1);
        when(punchMapper.selectListByUserIdAndTimeRange(USER_ID, tuesday.atStartOfDay(),
                wednesday.atStartOfDay())).thenReturn(List.of(
                punch(2L, tuesday, 1, 0, 2), punch(3L, tuesday, 9, 0, 1), punch(4L, tuesday, 17, 0, 2)));
        when(punchMapper.selectFirstValidCheckInAfter(USER_ID, null, null, tuesday.atStartOfDay()))
                .thenReturn(punch(1L, MONDAY, 23, 0, 1));

        assertEquals(List.of(
                new ForayAttendancePunchRow(MONDAY.atTime(23, 0), tuesday.atTime(1, 0)),
                new ForayAttendancePunchRow(tuesday.atTime(9, 0), tuesday.atTime(17, 0))),
                loader.loadSessions(USER_ID, tuesday, tuesday));
    }

    @Test
    @DisplayName("周界：周日跨周会话补取签退，但仅发生在下周一的会话不进入前周")
    void sharesCrossWeekSessionButExcludesMondayOnlySession() {
        LocalDate nextSunday = NEXT_MONDAY.plusDays(6);
        LocalDateTime boundary = NEXT_MONDAY.atStartOfDay();
        ForayAttendancePunchDO sundayIn = punch(1L, SUNDAY, 23, 0, 1);
        ForayAttendancePunchDO mondayOut = punch(2L, NEXT_MONDAY, 1, 0, 2);
        when(punchMapper.selectListByUserIdAndTimeRange(USER_ID, MONDAY.atStartOfDay(), boundary))
                .thenReturn(List.of(sundayIn));
        when(punchMapper.selectFirstValidCheckOutAtOrAfter(USER_ID, boundary)).thenReturn(mondayOut);
        when(punchMapper.selectFirstValidCheckInAfter(USER_ID, null, null, boundary)).thenReturn(sundayIn);
        when(punchMapper.selectListByUserIdAndTimeRange(USER_ID, boundary, nextSunday.plusDays(1).atStartOfDay()))
                .thenReturn(List.of(mondayOut, punch(3L, NEXT_MONDAY, 9, 0, 1),
                        punch(4L, NEXT_MONDAY, 17, 0, 2)));

        ForayAttendancePunchRow crossWeek = new ForayAttendancePunchRow(SUNDAY.atTime(23, 0),
                NEXT_MONDAY.atTime(1, 0));
        ForayAttendanceSessionLoader.LoadResult previousWeek = loader.load(USER_ID, MONDAY, SUNDAY);
        assertEquals(List.of(crossWeek), previousWeek.sessions());
        assertEquals(List.of(sundayIn), previousWeek.rangePunches());
        assertEquals(List.of(crossWeek,
                new ForayAttendancePunchRow(NEXT_MONDAY.atTime(9, 0), NEXT_MONDAY.atTime(17, 0))),
                loader.loadSessions(USER_ID, NEXT_MONDAY, nextSunday));
    }

    private static ForayAttendancePunchDO punch(Long id, LocalDate day, int hour, int minute, int type) {
        return ForayAttendancePunchDO.builder()
                .id(id).userId(USER_ID)
                .punchTime(LocalDateTime.of(day, LocalTime.of(hour, minute)))
                .punchType(type).status(0)
                .build();
    }

}
