package cn.iocoder.yudao.module.foray.attendance.service.heatmap;

import static cn.iocoder.yudao.framework.common.exception.enums.GlobalErrorCodeConstants.BAD_REQUEST;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendanceCalculator;
import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendancePunchRow;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.heatmap.vo.ForayAttendanceHeatmapDayRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.heatmap.vo.ForayAttendanceHeatmapMemberRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.heatmap.vo.ForayAttendanceHeatmapRespVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.AttendanceRequestDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceDayRowDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceLeaveDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendancePunchDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceWeeklySummaryDO;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.AttendanceRequestMapper;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceDayRowMapper;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceLeaveMapper;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendancePunchMapper;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceWeeklySummaryMapper;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceSessionLoader;
import cn.iocoder.yudao.module.system.api.org.OrgMemberApi;
import cn.iocoder.yudao.module.system.api.org.dto.OrgMemberBriefDTO;
import cn.iocoder.yudao.module.system.api.org.dto.OrgMemberEventDTO;
import cn.iocoder.yudao.module.system.api.org.dto.OrgMemberStatusRespDTO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * OA-30 热力图 / OA-31 日详情 / 成员选择器：只读口径、统计、掩码、降级与跨周归属。
 */
class ForayAttendanceHeatmapServiceImplTest {

    private static final Long LOGIN = 9101L;
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final LocalDate TODAY = LocalDate.now(ZONE);
    private static final LocalDate THIS_MONDAY = ForayAttendanceCalculator.weekStartOf(TODAY);

    private final ForayAttendancePunchMapper punchMapper = mock(ForayAttendancePunchMapper.class);
    private final ForayAttendanceLeaveMapper leaveMapper = mock(ForayAttendanceLeaveMapper.class);
    private final ForayAttendanceWeeklySummaryMapper summaryMapper = mock(ForayAttendanceWeeklySummaryMapper.class);
    private final ForayAttendanceDayRowMapper dayRowMapper = mock(ForayAttendanceDayRowMapper.class);
    private final AttendanceRequestMapper requestMapper = mock(AttendanceRequestMapper.class);
    private final ForayAttendanceSessionLoader sessionLoader = mock(ForayAttendanceSessionLoader.class);
    private final OrgMemberApi orgMemberApi = mock(OrgMemberApi.class);
    private final ForayAttendanceDataScopeResolver dataScopeResolver = mock(ForayAttendanceDataScopeResolver.class);

    private ForayAttendanceHeatmapServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ForayAttendanceHeatmapServiceImpl();
        ReflectionTestUtils.setField(service, "punchMapper", punchMapper);
        ReflectionTestUtils.setField(service, "leaveMapper", leaveMapper);
        ReflectionTestUtils.setField(service, "summaryMapper", summaryMapper);
        ReflectionTestUtils.setField(service, "dayRowMapper", dayRowMapper);
        ReflectionTestUtils.setField(service, "requestMapper", requestMapper);
        ReflectionTestUtils.setField(service, "sessionLoader", sessionLoader);
        ReflectionTestUtils.setField(service, "orgMemberApi", orgMemberApi);
        ReflectionTestUtils.setField(service, "dataScopeResolver", dataScopeResolver);

        when(sessionLoader.load(anyLong(), any(), any()))
                .thenReturn(new ForayAttendanceSessionLoader.LoadResult(List.of(), List.of()));
        when(leaveMapper.selectListByUserIdAndDateRange(anyLong(), any(), any())).thenReturn(List.of());
        when(summaryMapper.selectListByUserIdAndWeekStartBetween(anyLong(), any(), any())).thenReturn(List.of());
        when(dayRowMapper.selectListBySummaryIds(any())).thenReturn(List.of());
        when(punchMapper.selectListByUserIdAndTimeRangeIncludeVoided(anyLong(), any(), any())).thenReturn(List.of());
        when(requestMapper.selectListByUserIdAndTypeAndPunchTimeRange(anyLong(), anyString(), any(), any()))
                .thenReturn(List.of());
        OrgMemberStatusRespDTO active = new OrgMemberStatusRespDTO();
        active.setUserStatus(0);
        active.setDeptId(7101L);
        when(orgMemberApi.getMemberStatus(anyLong())).thenReturn(active);
    }

    // ==================== 校验 ====================

    @Test
    @DisplayName("默认范围 365 天：start=today-364, end=today，逐日一项，无数据时 NONE/NO_DATA")
    void defaultRangeIs365Days() {
        ForayAttendanceHeatmapRespVO vo = service.getHeatmap(LOGIN, LOGIN, null, null);

        assertEquals(TODAY.minusDays(364), vo.getStartDate());
        assertEquals(TODAY, vo.getEndDate());
        assertEquals(365, vo.getDays().size());
        assertEquals("REALTIME", vo.getDataSource()); // 无快照且非掩码 → 实时；NONE 仅掩码日
        assertEquals(TODAY, vo.getToday());
        assertEquals("Asia/Shanghai", vo.getTimezone());
        assertEquals(LOGIN, vo.getUserId());
        assertEquals("CURRENT_ONLY", vo.getMembership().getSource());
        assertEquals("ACTIVE", vo.getMembership().getStatus());
        assertEquals(0, vo.getSummary().getAttendanceDays());
        assertEquals(0, vo.getSummary().getEffectiveMinutes());
        assertEquals(0, vo.getSummary().getCurrentStreak());
        assertNull(vo.getSummary().getCurrentStreakEndDate());
        assertEquals(TODAY.toString().substring(0, 7), vo.getSummary().getMonth());
        assertTrue(vo.getDataQuality().getDegradedWeeks().isEmpty());
        assertTrue(vo.getDataQuality().getRealtimeDiffDates().isEmpty());

        ForayAttendanceHeatmapRespVO.Day today = vo.getDays().get(364);
        assertEquals(TODAY, today.getDate());
        assertEquals(0, today.getLevel());
        assertEquals("REALTIME", today.getDataSource());
    }

    @Test
    @DisplayName("日期参数：必须成对、start<=end、不超过 366 天；目标用户必传")
    void rejectsInvalidRanges() {
        LocalDate d = LocalDate.of(2026, 3, 1);

        assertBadRequest(() -> service.getHeatmap(LOGIN, LOGIN, d, null));
        assertBadRequest(() -> service.getHeatmap(LOGIN, LOGIN, null, d));
        assertBadRequest(() -> service.getHeatmap(LOGIN, LOGIN, d, d.minusDays(1)));
        assertBadRequest(() -> service.getHeatmap(LOGIN, LOGIN, d, d.plusDays(366)));
        assertBadRequest(() -> service.getHeatmap(LOGIN, null, d, d.plusDays(366)));
        // 366 天（含端点）刚好允许
        ForayAttendanceHeatmapRespVO ok = service.getHeatmap(LOGIN, LOGIN, d, d.plusDays(365));
        assertEquals(366, ok.getDays().size());
    }

    @Test
    @DisplayName("日详情：date 必填；userId 缺省为登录人")
    void dayDetailRequiresDateAndDefaultsUser() {
        assertBadRequest(() -> service.getHeatmapDay(LOGIN, LOGIN, null));
        ForayAttendanceHeatmapDayRespVO vo = service.getHeatmapDay(LOGIN, null, TODAY.minusDays(1));
        assertEquals(LOGIN, vo.getUserId());
        assertEquals(TODAY.minusDays(1), vo.getDate());
    }

    // ==================== 已结算 / 降级 / 对账 ====================

    @Test
    @DisplayName("可用快照：日值取快照、level 五档、settled/qualified 统计、对账一致")
    void settledWeekUsesSnapshot() {
        LocalDate ws = THIS_MONDAY.minusWeeks(1);
        stubWeek(ws, 1, 480, BigDecimal.valueOf(8), true,
                rowsFor(ws, new int[]{28800, 0, 0, 0, 0, 0, 0}, new int[]{0, 0, 0, 0, 0, 0, 0}, 101L));
        stubSessions(session(ws, 9, 0, 17, 0)); // 8h，与快照一致

        ForayAttendanceHeatmapRespVO vo = service.getHeatmap(LOGIN, LOGIN, ws, ws.plusDays(6));

        assertEquals("SETTLED", vo.getDataSource());
        ForayAttendanceHeatmapRespVO.Day mon = day(vo, ws);
        assertEquals("SETTLED", mon.getDataSource());
        assertEquals(480, mon.getEffectiveMinutes());
        assertEquals(28800L, mon.getEffectiveSeconds());
        assertEquals(28800L, mon.getRealtimeEffectiveSeconds());
        assertEquals(4, mon.getLevel());
        assertEquals("PRESENT", mon.getStatus());
        assertTrue(mon.getSettled());
        assertEquals(Boolean.TRUE, mon.getReconciled());
        assertEquals(1, mon.getPunchCount());

        ForayAttendanceHeatmapRespVO.Summary summary = vo.getSummary();
        assertEquals(1, summary.getAttendanceDays());
        assertEquals(28800L, summary.getEffectiveSeconds());
        assertEquals(480, summary.getEffectiveMinutes());
        assertEquals(480, summary.getActualMinutes());
        assertEquals(1, summary.getCurrentStreak());
        assertEquals(ws, summary.getCurrentStreakEndDate());
        assertEquals(1, summary.getLongestStreak());
        assertEquals(480, summary.getAverageDailyMinutes());
        assertEquals(1, summary.getQualifiedWeeks());
        assertEquals(1, summary.getSettledWeeks());
        assertEquals(0, summary.getUnsettledWeeks());
        assertEquals(0, summary.getUnfinishedWeeks());
        assertTrue(vo.getDataQuality().getDegradedWeeks().isEmpty());
        assertTrue(vo.getDataQuality().getRealtimeDiffDates().isEmpty());
    }

    @Test
    @DisplayName("快照行不完整：整周降级 REALTIME，计入 unsettledWeeks 而非 settled，degradedWeeks 只列已结束周")
    void incompleteSnapshotDegradesToRealtime() {
        LocalDate ws = THIS_MONDAY.minusWeeks(1);
        stubWeek(ws, 1, 600, BigDecimal.valueOf(10), true,
                rowsFor(ws, new int[]{28800, 0, 0, 0, 0, 0}, new int[]{0, 0, 0, 0, 0, 0}, 101L));
        stubSessions(session(ws, 9, 0, 17, 0));

        ForayAttendanceHeatmapRespVO vo = service.getHeatmap(LOGIN, LOGIN, ws, ws.plusDays(6));

        assertEquals("REALTIME", vo.getDataSource());
        ForayAttendanceHeatmapRespVO.Day mon = day(vo, ws);
        assertEquals("REALTIME", mon.getDataSource());
        assertEquals(480, mon.getEffectiveMinutes());
        assertFalse(mon.getSettled());
        assertNull(mon.getReconciled());
        assertEquals(1, vo.getDataQuality().getDegradedWeeks().size());
        ForayAttendanceHeatmapRespVO.DegradedWeek degraded = vo.getDataQuality().getDegradedWeeks().get(0);
        assertEquals(ws, degraded.getWeekStartDate());
        assertEquals("DAY_ROWS_INCOMPLETE", degraded.getReason());
        assertEquals(600, degraded.getSettledWorkedMinutes());
        assertEquals(28800L, degraded.getRealtimeEffectiveSeconds());
        assertEquals(0, vo.getSummary().getSettledWeeks());
        assertEquals(0, vo.getSummary().getQualifiedWeeks());
        assertEquals(1, vo.getSummary().getUnsettledWeeks());
    }

    @Test
    @DisplayName("快照可用但与实时不符：日值仍取快照，reconciled=false 且进入 realtimeDiffDates")
    void settledButMismatchedIsMarked() {
        LocalDate ws = THIS_MONDAY.minusWeeks(1);
        stubWeek(ws, 1, 600, BigDecimal.valueOf(10), true,
                rowsFor(ws, new int[]{36000, 0, 0, 0, 0, 0, 0}, new int[]{0, 0, 0, 0, 0, 0, 0}, 101L));
        stubSessions(session(ws, 9, 0, 17, 0)); // 实时 480 分钟，快照 600

        ForayAttendanceHeatmapRespVO vo = service.getHeatmap(LOGIN, LOGIN, ws, ws.plusDays(6));

        ForayAttendanceHeatmapRespVO.Day mon = day(vo, ws);
        assertEquals("SETTLED", mon.getDataSource());
        assertEquals(600, mon.getEffectiveMinutes());
        assertEquals(28800L, mon.getRealtimeEffectiveSeconds());
        assertEquals(Boolean.FALSE, mon.getReconciled());
        assertEquals(List.of(ws), vo.getDataQuality().getRealtimeDiffDates());
    }

    @Test
    @DisplayName("快照周内多版本：取 calculationVersion 最大；平局取 id 最大")
    void picksHighestVersion() {
        LocalDate ws = THIS_MONDAY.minusWeeks(1);
        ForayAttendanceWeeklySummaryDO v1 = summary(ws, 1, 480, true);
        v1.setId(1L);
        ForayAttendanceWeeklySummaryDO v2 = summary(ws, 2, 480, true);
        v2.setId(2L);
        when(summaryMapper.selectListByUserIdAndWeekStartBetween(anyLong(), any(), any())).thenAnswer(inv -> {
            LocalDate from = inv.getArgument(1);
            LocalDate to = inv.getArgument(2);
            return !ws.isBefore(from) && !ws.isAfter(to) ? List.of(v2, v1) : List.of();
        });
        when(dayRowMapper.selectListBySummaryIds(any())).thenAnswer(inv -> {
            List<Long> ids = inv.getArgument(0);
            return ids.contains(2L) ? rowsFor(ws, new int[]{28800, 0, 0, 0, 0, 0, 0}, new int[]{0, 0, 0, 0, 0, 0, 0}, 2L) : List.of();
        });
        stubSessions(session(ws, 9, 0, 17, 0));

        ForayAttendanceHeatmapRespVO vo = service.getHeatmap(LOGIN, LOGIN, ws, ws.plusDays(6));
        assertEquals("SETTLED", vo.getDataSource());
        assertEquals(1, vo.getSummary().getSettledWeeks());
    }

    @Test
    @DisplayName("近 60 分钟阈值：0 分钟 level 0，1/119/120/239/240/359/360 分钟分档")
    void levelThresholds() {
        LocalDate d = TODAY.minusDays(6);
        List<ForayAttendancePunchRow> sessions = new ArrayList<>();
        // 同一周内 7 天分别 0/1/119/120/239/240/359 分钟
        int[] minutes = {0, 1, 119, 120, 239, 240, 359};
        for (int i = 0; i < minutes.length; i++) {
            if (minutes[i] == 0) {
                continue;
            }
            LocalDate day = d.plusDays(i);
            sessions.add(new ForayAttendancePunchRow(day.atTime(9, 0), day.atTime(9, 0).plusMinutes(minutes[i])));
        }
        when(sessionLoader.load(anyLong(), any(), any()))
                .thenReturn(new ForayAttendanceSessionLoader.LoadResult(sessions, List.of()));

        ForayAttendanceHeatmapRespVO vo = service.getHeatmap(LOGIN, LOGIN, d, d.plusDays(6));
        assertEquals(0, day(vo, d).getLevel());
        assertEquals(0, day(vo, d).getEffectiveMinutes());
        assertEquals(1, day(vo, d.plusDays(1)).getLevel());
        assertEquals(1, day(vo, d.plusDays(1)).getEffectiveMinutes());
        assertEquals(1, day(vo, d.plusDays(2)).getLevel());
        assertEquals(119, day(vo, d.plusDays(2)).getEffectiveMinutes());
        assertEquals(2, day(vo, d.plusDays(3)).getLevel());
        assertEquals(120, day(vo, d.plusDays(3)).getEffectiveMinutes());
        assertEquals(2, day(vo, d.plusDays(4)).getLevel());
        assertEquals(239, day(vo, d.plusDays(4)).getEffectiveMinutes());
        assertEquals(3, day(vo, d.plusDays(5)).getLevel());
        assertEquals(240, day(vo, d.plusDays(5)).getEffectiveMinutes());
        assertEquals(3, day(vo, d.plusDays(6)).getLevel());
        assertEquals(359, day(vo, d.plusDays(6)).getEffectiveMinutes());
    }

    // ==================== 状态 / 掩码 / 统计 ====================

    @Test
    @DisplayName("掩码：入队前 NOT_JOINED、未来 FUTURE、离队后 LEFT，日值归零但保留打卡事实")
    void masksNonMembershipDays() {
        OrgMemberStatusRespDTO status = new OrgMemberStatusRespDTO();
        status.setUserStatus(0);
        status.setDeptId(7101L);
        status.setEvents(List.of(event("JOIN", TODAY.minusDays(2).atTime(10, 0)),
                event("LEAVE", TODAY.minusDays(1).atTime(10, 0))));
        when(orgMemberApi.getMemberStatus(anyLong())).thenReturn(status);
        ForayAttendancePunchDO punch = ForayAttendancePunchDO.builder().id(1L).userId(LOGIN)
                .punchTime(TODAY.minusDays(4).atTime(9, 0)).punchType(1).source(1).status(0).build();
        when(sessionLoader.load(anyLong(), any(), any()))
                .thenReturn(new ForayAttendanceSessionLoader.LoadResult(List.of(), List.of(punch)));

        ForayAttendanceHeatmapRespVO vo = service.getHeatmap(LOGIN, LOGIN, TODAY.minusDays(4), TODAY.plusDays(1));

        ForayAttendanceHeatmapRespVO.Day beforeJoin = day(vo, TODAY.minusDays(4));
        assertEquals("NOT_JOINED", beforeJoin.getStatus());
        assertEquals("NONE", beforeJoin.getDataSource());
        assertEquals(0, beforeJoin.getEffectiveMinutes());
        assertEquals(0, beforeJoin.getLevel());
        assertNull(beforeJoin.getReconciled());
        assertEquals(1, beforeJoin.getPunchCount());
        assertEquals("AUDIT", vo.getMembership().getSource());
        assertEquals("LEFT", vo.getMembership().getStatus());
        assertEquals(TODAY.minusDays(2), vo.getMembership().getJoinedAt());
        assertEquals(TODAY.minusDays(1), vo.getMembership().getLeftAt());

        ForayAttendanceHeatmapRespVO.Day leaveDay = day(vo, TODAY.minusDays(1));
        assertFalse("LEFT".equals(leaveDay.getStatus())); // 离队当日仍视为 ACTIVE（次日起 LEFT）
        assertFalse("NOT_JOINED".equals(leaveDay.getStatus()));

        ForayAttendanceHeatmapRespVO.Day future = day(vo, TODAY.plusDays(1));
        assertEquals("FUTURE", future.getStatus());
        assertEquals("NONE", future.getDataSource());
        assertEquals(0, vo.getSummary().getLeaveDays()); // 未配置请假
    }

    @Test
    @DisplayName("AUD-13.2 组织不可用：沿用 membership.source=UNAVAILABLE 降级提示，本人本地数据不归零、不新增日级字段")
    void membershipUnavailableKeepsLocalDataAndSourceFlag() {
        LocalDate d = TODAY.minusDays(1);
        when(orgMemberApi.getMemberStatus(anyLong())).thenThrow(new IllegalStateException("org down"));
        when(sessionLoader.load(anyLong(), any(), any()))
                .thenReturn(new ForayAttendanceSessionLoader.LoadResult(
                        List.of(session(d, 9, 0, 17, 0)), List.of()));

        ForayAttendanceHeatmapRespVO vo = service.getHeatmap(LOGIN, LOGIN, d, d);
        assertEquals("UNAVAILABLE", vo.getMembership().getSource());
        assertEquals(480, day(vo, d).getEffectiveMinutes());
        assertEquals("PRESENT", day(vo, d).getStatus());

        ForayAttendanceHeatmapDayRespVO detail = service.getHeatmapDay(LOGIN, LOGIN, d);
        assertEquals(480, detail.getEffectiveMinutes());
        assertEquals("PRESENT", detail.getStatus());
    }

    @Test
    @DisplayName("连续出勤/最长/平均：自然日口径，当前连续截止到最近出勤日且不要求是今天")
    void streakAndSummaryStats() {
        LocalDate d = TODAY.minusDays(6);
        List<ForayAttendancePunchRow> sessions = new ArrayList<>();
        int[] minutes = {119, 120, 239, 240, 359, 360};
        for (int i = 0; i < minutes.length; i++) {
            LocalDate day = d.plusDays(i);
            sessions.add(new ForayAttendancePunchRow(day.atTime(9, 0), day.atTime(9, 0).plusMinutes(minutes[i])));
        }
        when(sessionLoader.load(anyLong(), any(), any()))
                .thenReturn(new ForayAttendanceSessionLoader.LoadResult(sessions, List.of()));

        ForayAttendanceHeatmapRespVO vo = service.getHeatmap(LOGIN, LOGIN, d, TODAY);

        ForayAttendanceHeatmapRespVO.Summary s = vo.getSummary();
        assertEquals(6, s.getAttendanceDays());
        assertEquals(1437, s.getEffectiveMinutes());
        assertEquals(86220L, s.getEffectiveSeconds());
        assertEquals(239, s.getAverageDailyMinutes());
        assertEquals(6, s.getLongestStreak());
        assertEquals(6, s.getCurrentStreak());
        assertEquals(TODAY.minusDays(1), s.getCurrentStreakEndDate());
        assertEquals(4, day(vo, TODAY.minusDays(1)).getLevel());
        assertEquals(3, day(vo, TODAY.minusDays(2)).getLevel());
        assertEquals(3, day(vo, TODAY.minusDays(3)).getLevel());
        assertEquals(2, day(vo, TODAY.minusDays(4)).getLevel());
    }

    @Test
    @DisplayName("AUD-13.1 日均只统计出勤日（满 1 分钟）的有效秒：不足 1 分钟的日子只进总量，不拉低日均")
    void averageDailyExcludesSubMinuteDays() {
        LocalDate d1 = TODAY.minusDays(3);
        LocalDate d2 = TODAY.minusDays(2);
        List<ForayAttendancePunchRow> sessions = new ArrayList<>();
        sessions.add(session(d1, 9, 0, 17, 0)); // 480 分钟，出勤日
        sessions.add(new ForayAttendancePunchRow(d2.atTime(9, 0), d2.atTime(9, 0).plusSeconds(30))); // 30 秒，不足 1 分钟
        when(sessionLoader.load(anyLong(), any(), any()))
                .thenReturn(new ForayAttendanceSessionLoader.LoadResult(sessions, List.of()));

        ForayAttendanceHeatmapRespVO vo = service.getHeatmap(LOGIN, LOGIN, d1, d2);
        ForayAttendanceHeatmapRespVO.Summary s = vo.getSummary();

        assertEquals(1, s.getAttendanceDays());
        assertEquals(28830L, s.getEffectiveSeconds()); // 总有效秒仍含 30 秒
        assertEquals(480, s.getEffectiveMinutes());
        // 旧口径 28830 / 2 / 60 = 240；新口径只除出勤日 = 480
        assertEquals(480, s.getAverageDailyMinutes());
    }

    @Test
    @DisplayName("AUD-13.3 与区间相交的已结束周按整周版本统计不裁剪；未结束周只计 unfinishedWeeks")
    void partialWeekRangeCountsWholeSettledWeek() {
        LocalDate ws = THIS_MONDAY.minusWeeks(1);
        stubWeek(ws, 2, 480, BigDecimal.valueOf(8), true,
                rowsFor(ws, new int[]{28800, 0, 0, 0, 0, 0, 0}, new int[]{0, 0, 0, 0, 0, 0, 0}, 102L));

        // 只查上周二..本周一：上周只相交 6 天（缺周一），仍按整周快照计 settled/qualified
        ForayAttendanceHeatmapRespVO vo = service.getHeatmap(LOGIN, LOGIN, ws.plusDays(1), THIS_MONDAY);
        ForayAttendanceHeatmapRespVO.Summary s = vo.getSummary();

        assertEquals(1, s.getSettledWeeks());
        assertEquals(1, s.getQualifiedWeeks());
        assertEquals(0, s.getUnsettledWeeks());
        assertEquals(1, s.getUnfinishedWeeks());
    }

    @ParameterizedTest
    @EnumSource(DayOfWeek.class)
    @DisplayName("周末：无出勤无请假 → REST_DAY；周末有出勤 → PRESENT")
    void restDayAndPresent(DayOfWeek weekday) {
        // 以最近七天分别为基准日，只查上一完整考勤周，避免周六运行时取到未来的周日。
        LocalDate reference = TODAY.with(TemporalAdjusters.previousOrSame(weekday));
        LocalDate monday = ForayAttendanceCalculator.lastWeekStart(reference);
        LocalDate saturday = monday.plusDays(5);
        LocalDate sunday = monday.plusDays(6);
        assertEquals(DayOfWeek.SATURDAY, saturday.getDayOfWeek());
        assertEquals(DayOfWeek.SUNDAY, sunday.getDayOfWeek());
        assertTrue(sunday.isBefore(reference));
        stubSessions(session(saturday, 9, 0, 10, 0));

        ForayAttendanceHeatmapRespVO vo = service.getHeatmap(LOGIN, LOGIN, monday, sunday);
        assertEquals("PRESENT", day(vo, saturday).getStatus());
        assertEquals("REST_DAY", day(vo, sunday).getStatus());
    }

    // ==================== 日详情 ====================

    @Test
    @DisplayName("只签到 + 待补卡：EXCEPTION/MISSING_CHECKOUT，exception.refId 指向当日 PENDING 补卡单")
    void openSessionWithPendingCorrection() {
        LocalDate d = TODAY.minusDays(1);
        LocalDateTime checkIn = d.atTime(9, 0);
        when(sessionLoader.load(anyLong(), any(), any()))
                .thenReturn(new ForayAttendanceSessionLoader.LoadResult(
                        List.of(new ForayAttendancePunchRow(checkIn, null)),
                        List.of(punch(checkIn, 1, 0, 1, 0L))));
        AttendanceRequestDO correction = AttendanceRequestDO.builder().id(55L).userId(LOGIN).type("CORRECTION")
                .punchTime(d.atTime(10, 0)).punchType(1).status("PENDING").reason("忘记打卡").build();
        correction.setCreateTime(d.atTime(10, 1));
        when(requestMapper.selectListByUserIdAndTypeAndPunchTimeRange(anyLong(), anyString(), any(), any()))
                .thenReturn(List.of(correction));
        when(punchMapper.selectListByUserIdAndTimeRangeIncludeVoided(anyLong(), any(), any()))
                .thenReturn(List.of(punch(checkIn, 1, 0, 1, 0L)));

        ForayAttendanceHeatmapDayRespVO vo = service.getHeatmapDay(LOGIN, LOGIN, d);

        assertEquals("EXCEPTION", vo.getStatus());
        assertEquals("REALTIME", vo.getDataSource());
        assertTrue(vo.getHasException());
        assertEquals(1, vo.getPunchCount());
        assertEquals(1, vo.getSessions().size());
        assertEquals("OPEN", vo.getSessions().get(0).getState());
        assertEquals(0L, vo.getSessions().get(0).getDurationSeconds());
        assertEquals(0L, vo.getSessions().get(0).getAttributedSeconds());
        assertEquals(1, vo.getExceptions().size());
        assertEquals("MISSING_CHECKOUT", vo.getExceptions().get(0).getType());
        assertEquals(Boolean.TRUE, vo.getExceptions().get(0).getCounted());
        assertNotNull(vo.getException());
        assertEquals("MISSING_CHECKOUT", vo.getException().getType());
        assertEquals("CORRECTION", vo.getException().getHandleType());
        assertEquals(55L, vo.getException().getRefId());
        assertEquals(1, vo.getCorrections().size());
        assertEquals("PENDING", vo.getCorrections().get(0).getStatus());
        assertEquals(Long.valueOf(55L), vo.getCorrections().get(0).getId());
        assertFalse(vo.getWeek().getSettled());
        assertEquals("REALTIME", vo.getWeek().getDataSource());
    }

    @Test
    @DisplayName("请假当日未签退：异常不计入，状态 LEAVE，exception 为 null")
    void leaveDaySuppressesException() {
        LocalDate d = TODAY.minusDays(1);
        ForayAttendanceLeaveDO leave = new ForayAttendanceLeaveDO();
        leave.setLeaveDate(d);
        leave.setLeaveKind(2);
        leave.setReason("发烧");
        when(leaveMapper.selectListByUserIdAndDateRange(anyLong(), any(), any())).thenReturn(List.of(leave));
        when(sessionLoader.load(anyLong(), any(), any()))
                .thenReturn(new ForayAttendanceSessionLoader.LoadResult(
                        List.of(new ForayAttendancePunchRow(d.atTime(9, 0), null)), List.of()));

        ForayAttendanceHeatmapDayRespVO vo = service.getHeatmapDay(LOGIN, LOGIN, d);

        assertEquals("LEAVE", vo.getStatus());
        assertTrue(vo.getHasLeave());
        assertFalse(vo.getHasException());
        assertNull(vo.getException());
        assertEquals(1, vo.getExceptions().size());
        assertEquals(Boolean.FALSE, vo.getExceptions().get(0).getCounted());
        assertEquals(1, vo.getLeaves().size());
        assertEquals(2, vo.getLeaves().get(0).getLeaveKind()); // 原样回传既有枚举值（2=病假）
        assertEquals("发烧", vo.getLeaves().get(0).getReason());
    }

    @Test
    @DisplayName("跨周会话按自然日切分：周日 23:00–周一 01:00，周一归属 3600 秒")
    void crossWeekSessionAttribution() {
        LocalDate monday = THIS_MONDAY;
        LocalDate sunday = monday.minusDays(1);
        ForayAttendancePunchRow cross = new ForayAttendancePunchRow(sunday.atTime(23, 0), monday.atTime(1, 0));
        ForayAttendancePunchRow orphan = new ForayAttendancePunchRow(null, monday.atTime(18, 0));
        when(sessionLoader.load(anyLong(), any(), any()))
                .thenReturn(new ForayAttendanceSessionLoader.LoadResult(List.of(cross, orphan), List.of()));

        ForayAttendanceHeatmapDayRespVO vo = service.getHeatmapDay(LOGIN, LOGIN, monday);

        assertEquals("EXCEPTION", vo.getStatus());
        assertEquals(2, vo.getSessions().size());
        ForayAttendanceHeatmapDayRespVO.Session first = vo.getSessions().get(0);
        assertEquals("VALID", first.getState());
        assertEquals(7200L, first.getDurationSeconds());
        assertEquals(3600L, first.getAttributedSeconds());
        assertEquals(monday.atStartOfDay(), first.getStartAt());
        assertEquals(monday.atTime(1, 0), first.getEndAt());
        ForayAttendanceHeatmapDayRespVO.Session second = vo.getSessions().get(1);
        assertEquals("ORPHAN", second.getState());
        assertEquals(0L, second.getDurationSeconds());
        assertEquals(0L, second.getAttributedSeconds());
        assertNull(second.getStartAt());
        assertEquals(monday.atTime(18, 0), second.getEndAt());
        assertEquals(1, vo.getExceptions().size());
        assertEquals("ORPHAN_CHECK_OUT", vo.getExceptions().get(0).getType());
        assertEquals("ORPHAN_CHECK_OUT", vo.getException().getType());
        assertNull(vo.getException().getRefId());
    }

    @Test
    @DisplayName("INVALID 会话（签退早于签到）：保留在 sessions，但不入异常")
    void invalidSessionNotAnException() {
        LocalDate d = TODAY.minusDays(1);
        when(sessionLoader.load(anyLong(), any(), any()))
                .thenReturn(new ForayAttendanceSessionLoader.LoadResult(
                        List.of(new ForayAttendancePunchRow(d.atTime(10, 0), d.atTime(9, 0))), List.of()));

        ForayAttendanceHeatmapDayRespVO vo = service.getHeatmapDay(LOGIN, LOGIN, d);

        assertFalse(vo.getHasException());
        assertTrue(vo.getExceptions().isEmpty());
        assertNull(vo.getException());
        assertEquals(1, vo.getSessions().size());
        assertEquals("INVALID", vo.getSessions().get(0).getState());
        assertEquals(0L, vo.getSessions().get(0).getDurationSeconds());
        assertEquals(0L, vo.getSessions().get(0).getAttributedSeconds());
        assertNull(vo.getSessions().get(0).getStartAt());
    }

    @Test
    @DisplayName("未来日期：日字段掩码 FUTURE 且保留打卡数量事实、无异常入口")
    void futureDateDetailIsMasked() {
        LocalDate d = TODAY.plusDays(1);
        when(punchMapper.selectListByUserIdAndTimeRangeIncludeVoided(anyLong(), any(), any()))
                .thenReturn(List.of(punch(d.atTime(9, 0), 1, 0, 3, 0L)));

        ForayAttendanceHeatmapDayRespVO vo = service.getHeatmapDay(LOGIN, LOGIN, d);

        assertEquals("FUTURE", vo.getStatus());
        assertEquals("NONE", vo.getDataSource());
        assertEquals(0, vo.getEffectiveMinutes());
        assertEquals(0, vo.getLevel());
        assertNull(vo.getReconciled());
        assertFalse(vo.getSettled());
        assertNull(vo.getException());
        assertEquals(1, vo.getPunchCount());
        assertTrue(vo.getHasCorrection());
        assertEquals(1, vo.getPunches().size());
    }

    @Test
    @DisplayName("可用快照周：日详情返回 week.settled/calculationVersion/settledAt，日值取快照")
    void dayDetailWithUsableSnapshot() {
        LocalDate ws = THIS_MONDAY.minusWeeks(1);
        stubWeek(ws, 3, 480, BigDecimal.valueOf(8), true,
                rowsFor(ws, new int[]{28800, 0, 0, 0, 0, 0, 0}, new int[]{0, 0, 0, 0, 0, 0, 0}, 103L));
        stubSessions(session(ws, 9, 0, 17, 0));

        ForayAttendanceHeatmapDayRespVO vo = service.getHeatmapDay(LOGIN, LOGIN, ws);

        assertEquals("SETTLED", vo.getDataSource());
        assertEquals("PRESENT", vo.getStatus());
        assertEquals(480, vo.getEffectiveMinutes());
        assertEquals(28800L, vo.getEffectiveSeconds());
        assertEquals(Boolean.TRUE, vo.getReconciled());
        assertTrue(vo.getSettled());
        assertEquals(3, vo.getCalculationVersion());
        assertTrue(vo.getWeek().getSettled());
        assertEquals("SETTLED", vo.getWeek().getDataSource());
        assertEquals(3, vo.getWeek().getCalculationVersion());
        assertEquals(ws, vo.getWeek().getWeekStartDate());
        assertEquals(ws.plusDays(6), vo.getWeek().getWeekEndDate());
        assertNotNull(vo.getWeek().getSettledAt());
    }

    // ==================== 成员选择器 ====================

    @Test
    @DisplayName("成员列表：按数据范围返回且 self 标记正确；范围失败 fail-closed 仅本人")
    void membersListAndFailClosed() {
        when(dataScopeResolver.resolve(LOGIN)).thenReturn(ForayAttendanceDataScopeResolver.Scope.ALL);
        OrgMemberBriefDTO me = brief(LOGIN, "张三", 7101L, "研发部");
        OrgMemberBriefDTO other = brief(9107L, "李四", 7102L, "市场部");
        when(orgMemberApi.listMembers(eq(true), anyCollection(), eq(LOGIN))).thenReturn(List.of(me, other));

        List<ForayAttendanceHeatmapMemberRespVO> list = service.getMembers(LOGIN);
        assertEquals(2, list.size());
        assertEquals(LOGIN, list.get(0).getUserId());
        assertTrue(list.get(0).getSelf());
        assertFalse(list.get(1).getSelf());
        assertEquals("研发部", list.get(0).getDeptName());

        when(dataScopeResolver.resolve(LOGIN)).thenThrow(new IllegalStateException("perm down"));
        when(orgMemberApi.getMemberBrief(LOGIN)).thenReturn(me);
        List<ForayAttendanceHeatmapMemberRespVO> fallback = service.getMembers(LOGIN);
        assertEquals(1, fallback.size());
        assertEquals(LOGIN, fallback.get(0).getUserId());
    }

    // ==================== helpers ====================

    private static void assertBadRequest(org.junit.jupiter.api.function.Executable executable) {
        ServiceException ex = assertThrows(ServiceException.class, executable);
        assertEquals(BAD_REQUEST.getCode(), ex.getCode());
    }

    private void stubWeek(LocalDate ws, int version, int workedMinutes, BigDecimal workedHours,
                          boolean metRequired, List<ForayAttendanceDayRowDO> rows) {
        ForayAttendanceWeeklySummaryDO summary = summary(ws, version, workedMinutes, metRequired);
        when(summaryMapper.selectListByUserIdAndWeekStartBetween(anyLong(), any(), any())).thenAnswer(inv -> {
            LocalDate from = inv.getArgument(1);
            LocalDate to = inv.getArgument(2);
            return !ws.isBefore(from) && !ws.isAfter(to) ? List.of(summary) : List.of();
        });
        when(dayRowMapper.selectListBySummaryIds(any())).thenAnswer(inv -> {
            List<Long> ids = inv.getArgument(0);
            return ids.contains(summary.getId()) ? rows : List.of();
        });
    }

    private void stubSessions(ForayAttendancePunchRow... sessions) {
        List<ForayAttendancePunchDO> punches = new ArrayList<>();
        for (ForayAttendancePunchRow row : sessions) {
            if (row.checkInAt() != null) {
                punches.add(punch(row.checkInAt(), 1, 0, 1, 0L));
            }
        }
        when(sessionLoader.load(anyLong(), any(), any()))
                .thenReturn(new ForayAttendanceSessionLoader.LoadResult(List.of(sessions), punches));
    }

    private static ForayAttendanceWeeklySummaryDO summary(LocalDate ws, int version, int workedMinutes,
                                                          boolean metRequired) {
        ForayAttendanceWeeklySummaryDO summary = ForayAttendanceWeeklySummaryDO.builder()
                .id(100L + version).userId(LOGIN).weekStartDate(ws).weekEndDate(ws.plusDays(6))
                .calculationVersion(version).workedMinutes(workedMinutes)
                .workedHours(BigDecimal.valueOf(workedMinutes).divide(BigDecimal.valueOf(60), 4, java.math.RoundingMode.HALF_UP))
                .metRequired(metRequired).baseRequiredMinutesPerWeek(1800).requiredMinutesPerWeek(1800)
                .settlementSource(1).build();
        summary.setCreateTime(ws.plusDays(6).atTime(18, 0));
        return summary;
    }

    private static List<ForayAttendanceDayRowDO> rowsFor(LocalDate ws, int[] seconds, int[] anomalies, long summaryId) {
        List<ForayAttendanceDayRowDO> rows = new ArrayList<>();
        for (int i = 0; i < seconds.length; i++) {
            rows.add(ForayAttendanceDayRowDO.builder()
                    .summaryId(summaryId).userId(LOGIN).workDate(ws.plusDays(i))
                    .workedSeconds(seconds[i])
                    .workedHours(BigDecimal.valueOf(seconds[i]).divide(BigDecimal.valueOf(3600), 4, java.math.RoundingMode.HALF_UP))
                    .anomalySessions(anomalies.length > i ? anomalies[i] : 0)
                    .build());
        }
        return rows;
    }

    private static ForayAttendanceHeatmapRespVO.Day day(ForayAttendanceHeatmapRespVO vo, LocalDate date) {
        for (ForayAttendanceHeatmapRespVO.Day d : vo.getDays()) {
            if (d.getDate().equals(date)) {
                return d;
            }
        }
        throw new AssertionError("day not found: " + date);
    }

    private ForayAttendancePunchRow session(LocalDate day, int fromHour, int fromMinute, int toHour, int toMinute) {
        return new ForayAttendancePunchRow(day.atTime(fromHour, fromMinute), day.atTime(toHour, toMinute));
    }

    private static ForayAttendancePunchDO punch(LocalDateTime time, int type, int status, int source, Long correctedFromId) {
        return ForayAttendancePunchDO.builder().id(1L).userId(LOGIN).punchTime(time).punchType(type)
                .status(status).source(source).correctedFromId(correctedFromId).build();
    }

    private static ForayAttendancePunchRow row(LocalDateTime checkIn, LocalDateTime checkOut) {
        return new ForayAttendancePunchRow(checkIn, checkOut);
    }

    private static OrgMemberEventDTO event(String action, LocalDateTime happenedAt) {
        OrgMemberEventDTO dto = new OrgMemberEventDTO();
        dto.setAction(action);
        dto.setHappenedAt(happenedAt);
        return dto;
    }

    private static OrgMemberBriefDTO brief(Long userId, String nickname, Long deptId, String deptName) {
        OrgMemberBriefDTO dto = new OrgMemberBriefDTO();
        dto.setUserId(userId);
        dto.setNickname(nickname);
        dto.setDeptId(deptId);
        dto.setDeptName(deptName);
        dto.setUserStatus(0);
        return dto;
    }
}
