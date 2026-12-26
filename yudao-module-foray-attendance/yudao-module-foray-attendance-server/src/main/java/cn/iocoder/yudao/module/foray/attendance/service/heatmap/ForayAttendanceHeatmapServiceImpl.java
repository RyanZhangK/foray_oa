package cn.iocoder.yudao.module.foray.attendance.service.heatmap;

import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendanceCalculator;
import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendanceDayRow;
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
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.iocoder.yudao.framework.common.exception.enums.GlobalErrorCodeConstants.BAD_REQUEST;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception0;

/**
 * 考勤热力图与日详情只读实现（OA-30/31）。
 *
 * <p>只读：不结算、不写库、不读规则、不调用 getMyWeek；所有数值来自可用快照或统一会话加载器的实时重算。</p>
 */
@Service
@Slf4j
public class ForayAttendanceHeatmapServiceImpl implements ForayAttendanceHeatmapService {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final String TIMEZONE = "Asia/Shanghai";
    private static final int DEFAULT_RANGE_DAYS = 364;
    private static final int MAX_RANGE_DAYS = 366;
    private static final String CORRECTION_TYPE = "CORRECTION";
    private static final String PENDING_STATUS = "PENDING";
    private static final String SOURCE_SETTLED = "SETTLED";
    private static final String SOURCE_REALTIME = "REALTIME";
    private static final String SOURCE_NONE = "NONE";

    @Resource
    private ForayAttendancePunchMapper punchMapper;
    @Resource
    private ForayAttendanceLeaveMapper leaveMapper;
    @Resource
    private ForayAttendanceWeeklySummaryMapper summaryMapper;
    @Resource
    private ForayAttendanceDayRowMapper dayRowMapper;
    @Resource
    private AttendanceRequestMapper requestMapper;
    @Resource
    private ForayAttendanceSessionLoader sessionLoader;
    @Resource
    private OrgMemberApi orgMemberApi;
    @Resource
    private ForayAttendanceDataScopeResolver dataScopeResolver;

    // ==================== 热力图 ====================

    @Override
    @Transactional(readOnly = true)
    public ForayAttendanceHeatmapRespVO getHeatmap(Long loginUserId, Long targetUserId,
                                                   LocalDate startDate, LocalDate endDate) {
        LocalDate today = LocalDate.now(ZONE);
        if (startDate == null && endDate == null) {
            endDate = today;
            startDate = today.minusDays(DEFAULT_RANGE_DAYS);
        } else if (startDate == null || endDate == null) {
            throw exception0(BAD_REQUEST.getCode(), "开始日期与结束日期必须同时提供");
        }
        if (startDate.isAfter(endDate)) {
            throw exception0(BAD_REQUEST.getCode(), "开始日期不能晚于结束日期");
        }
        if (ChronoUnit.DAYS.between(startDate, endDate) + 1 > MAX_RANGE_DAYS) {
            throw exception0(BAD_REQUEST.getCode(), "查询范围不能超过 366 天");
        }
        if (targetUserId == null) {
            throw exception0(BAD_REQUEST.getCode(), "用户编号不能为空");
        }
        dataScopeResolver.checkUserAccess(loginUserId, targetUserId);

        MemberTimeline timeline = loadTimeline(targetUserId);
        LocalDate monthStart = today.withDayOfMonth(1);
        LocalDate minWeek = ForayAttendanceCalculator.weekStartOf(startDate.isBefore(monthStart) ? startDate : monthStart);
        LocalDate maxWeek = ForayAttendanceCalculator.weekStartOf(endDate.isAfter(today) ? endDate : today);
        WeekContext ctx = loadWeeks(targetUserId, minWeek, maxWeek);

        // 有效打卡事实：覆盖所选范围与本月范围（仅用于 punchCount / hasCorrection）。
        // 复用统一会话加载器同批取回的范围有效打卡，不另发查询。
        LocalDate factFrom = startDate.isBefore(monthStart) ? startDate : monthStart;
        LocalDate factTo = endDate.isAfter(today) ? endDate : today;
        Map<LocalDate, Integer> punchCounts = new HashMap<>();
        Set<LocalDate> correctionDates = new HashSet<>();
        for (ForayAttendancePunchDO punch : ctx.rangePunches) {
            if (punch.getPunchTime() == null) {
                continue;
            }
            LocalDate day = punch.getPunchTime().toLocalDate();
            if (day.isBefore(factFrom) || day.isAfter(factTo)) {
                continue;
            }
            punchCounts.merge(day, 1, Integer::sum);
            if (Integer.valueOf(3).equals(punch.getSource())) {
                correctionDates.add(day);
            }
        }

        // 范围日数据
        Map<LocalDate, DayMetrics> rangeDays = new LinkedHashMap<>();
        for (LocalDate d = startDate; !d.isAfter(endDate); d = d.plusDays(1)) {
            rangeDays.put(d, dayMetrics(d, ctx, timeline, today, punchCounts, correctionDates));
        }

        ForayAttendanceHeatmapRespVO vo = new ForayAttendanceHeatmapRespVO();
        vo.setStartDate(startDate);
        vo.setEndDate(endDate);
        vo.setToday(today);
        vo.setTimezone(TIMEZONE);
        vo.setUserId(targetUserId);
        vo.setMembership(toMembership(timeline, today));
        vo.setDays(toDayVOs(rangeDays));
        vo.setDataSource(topDataSource(rangeDays.values()));
        vo.setSummary(buildSummary(startDate, endDate, today, monthStart, rangeDays, ctx, timeline));
        vo.setDataQuality(buildDataQuality(startDate, today, rangeDays, ctx));
        return vo;
    }

    // ==================== 日详情 ====================

    @Override
    @Transactional(readOnly = true)
    public ForayAttendanceHeatmapDayRespVO getHeatmapDay(Long loginUserId, Long targetUserId, LocalDate date) {
        if (date == null) {
            throw exception0(BAD_REQUEST.getCode(), "日期不能为空");
        }
        if (targetUserId == null) {
            targetUserId = loginUserId;
        }
        if (targetUserId == null) {
            throw exception0(BAD_REQUEST.getCode(), "用户编号不能为空");
        }
        dataScopeResolver.checkUserAccess(loginUserId, targetUserId);
        LocalDate today = LocalDate.now(ZONE);
        LocalDate weekStart = ForayAttendanceCalculator.weekStartOf(date);
        LocalDate weekEnd = weekStart.plusDays(6);
        MemberTimeline timeline = loadTimeline(targetUserId);
        WeekContext ctx = loadWeeks(targetUserId, weekStart, weekStart);

        // 当日全状态打卡
        List<ForayAttendancePunchDO> allPunches = punchMapper.selectListByUserIdAndTimeRangeIncludeVoided(
                targetUserId, date.atStartOfDay(), date.plusDays(1).atStartOfDay());
        Map<LocalDate, Integer> punchCounts = new HashMap<>();
        Set<LocalDate> correctionDates = new HashSet<>();
        for (ForayAttendancePunchDO punch : allPunches) {
            if (!Integer.valueOf(0).equals(punch.getStatus())) {
                continue;
            }
            punchCounts.merge(date, 1, Integer::sum);
            if (Integer.valueOf(3).equals(punch.getSource())) {
                correctionDates.add(date);
            }
        }
        DayMetrics metrics = dayMetrics(date, ctx, timeline, today, punchCounts, correctionDates);
        WeekState weekState = ctx.weeks.get(weekStart);

        // 当日补卡申请（全状态）
        List<AttendanceRequestDO> corrections = requestMapper.selectListByUserIdAndTypeAndPunchTimeRange(
                targetUserId, CORRECTION_TYPE, date.atStartOfDay(), date.plusDays(1).atStartOfDay());

        // 当前会话中与目标日相关者
        List<ForayAttendanceHeatmapDayRespVO.Session> sessionVOs = new ArrayList<>();
        List<ForayAttendanceHeatmapDayRespVO.ExceptionEntry> exceptionEntries = new ArrayList<>();
        for (ForayAttendancePunchRow session : ctx.sessions) {
            if (!relatedToDay(session, date)) {
                continue;
            }
            sessionVOs.add(toSessionVO(session, date));
            if (session.isClosed() && !session.isValidSession()) {
                // INVALID 不入异常
                continue;
            }
            if (session.isOrphanCheckOut()) {
                ForayAttendanceHeatmapDayRespVO.ExceptionEntry entry = new ForayAttendanceHeatmapDayRespVO.ExceptionEntry();
                entry.setType("ORPHAN_CHECK_OUT");
                entry.setCounted(!metrics.hasLeave);
                entry.setCheckOutAt(session.checkOutAt());
                exceptionEntries.add(entry);
            } else if (session.checkInAt() != null && session.checkOutAt() == null) {
                ForayAttendanceHeatmapDayRespVO.ExceptionEntry entry = new ForayAttendanceHeatmapDayRespVO.ExceptionEntry();
                entry.setType("MISSING_CHECKOUT");
                entry.setCounted(!metrics.hasLeave);
                entry.setCheckInAt(session.checkInAt());
                exceptionEntries.add(entry);
            }
        }
        sessionVOs.sort(Comparator
                .comparing((ForayAttendanceHeatmapDayRespVO.Session s) -> s.getCheckInAt() != null
                        ? s.getCheckInAt() : s.getCheckOutAt())
                .thenComparing(s -> s.getCheckOutAt() == null ? LocalDateTime.MIN : s.getCheckOutAt()));
        exceptionEntries.sort(Comparator.comparing(e -> e.getCheckInAt() != null
                ? e.getCheckInAt() : e.getCheckOutAt()));

        boolean anyCountedException = exceptionEntries.stream().anyMatch(e -> Boolean.TRUE.equals(e.getCounted()));

        // 掩码/日级字段
        ForayAttendanceHeatmapDayRespVO vo = new ForayAttendanceHeatmapDayRespVO();
        vo.setUserId(targetUserId);
        vo.setDate(date);
        vo.setWeekday(ForayAttendanceCalculator.weekdayOf(date));
        vo.setToday(today);
        vo.setTimezone(TIMEZONE);
        vo.setWeek(toWeekVO(weekState, weekStart, weekEnd));
        vo.setMembership(toDayMembership(timeline, today));
        vo.setCalculationVersion(weekState == null || weekState.latest == null
                ? null : weekState.latest.getCalculationVersion());
        if (metrics.mask != null) {
            vo.setStatus(metrics.mask);
            vo.setDataSource(SOURCE_NONE);
            vo.setLevel(0);
            vo.setActualMinutes(0);
            vo.setEffectiveMinutes(0);
            vo.setEffectiveSeconds(0L);
            vo.setRealtimeEffectiveSeconds(0L);
            vo.setReconciled(null);
            vo.setSettled(false);
            vo.setFirstCheckInAt(null);
            vo.setLastCheckOutAt(null);
            vo.setHasLeave(metrics.hasLeave);
            vo.setHasCorrection(metrics.hasCorrection);
            vo.setPunchCount(metrics.punchCount);
            vo.setHasException(anyCountedException);
            vo.setRestDay(metrics.restDay);
            vo.setExceptions(exceptionEntries);
            vo.setException(null);
        } else {
            // 日详情 hasException 以当前配对的 counted=true 为准（契约 §4.2）
            metrics.hasException = anyCountedException;
            metrics.status = computeStatus(metrics, metrics.hasLeave, anyCountedException);
            fillDayMetricFields(vo, metrics);
            vo.setExceptions(exceptionEntries);
            vo.setException(buildExceptionRef(anyCountedException, exceptionEntries, corrections));
        }
        vo.setPunches(toPunchVOs(allPunches));
        vo.setSessions(sessionVOs);
        vo.setLeaves(toLeaveVOs(ctx, date));
        vo.setCorrections(toCorrectionVOs(corrections));
        return vo;
    }

    // ==================== 成员列表 ====================

    @Override
    @Transactional(readOnly = true)
    public List<ForayAttendanceHeatmapMemberRespVO> getMembers(Long loginUserId) {
        if (loginUserId == null) {
            return new ArrayList<>();
        }
        List<OrgMemberBriefDTO> members;
        try {
            ForayAttendanceDataScopeResolver.Scope scope = dataScopeResolver.resolve(loginUserId);
            members = orgMemberApi.listMembers(scope.all(), scope.deptIds(), loginUserId);
        } catch (Exception ex) {
            log.warn("[getMembers][用户({}) 查询成员列表异常，按仅本人处理]", loginUserId, ex);
            members = null;
        }
        if (members == null) {
            // fail-closed：仅尝试返回本人
            List<OrgMemberBriefDTO> fallback = new ArrayList<>();
            try {
                OrgMemberBriefDTO self = orgMemberApi.getMemberBrief(loginUserId);
                if (self != null) {
                    fallback.add(self);
                }
            } catch (Exception ex) {
                log.warn("[getMembers][用户({}) 查询本人信息失败]", loginUserId, ex);
            }
            members = fallback;
        }
        List<ForayAttendanceHeatmapMemberRespVO> result = new ArrayList<>(members.size());
        for (OrgMemberBriefDTO member : members) {
            if (member == null) {
                continue;
            }
            ForayAttendanceHeatmapMemberRespVO item = new ForayAttendanceHeatmapMemberRespVO();
            item.setUserId(member.getUserId());
            item.setNickname(member.getNickname());
            item.setDeptId(member.getDeptId());
            item.setDeptName(member.getDeptName());
            item.setUserStatus(member.getUserStatus());
            item.setSelf(loginUserId.equals(member.getUserId()));
            result.add(item);
        }
        return result;
    }

    // ==================== 取数与周评估 ====================

    private WeekContext loadWeeks(Long userId, LocalDate minWeek, LocalDate maxWeek) {
        WeekContext ctx = new WeekContext();
        ctx.minWeek = minWeek;
        ctx.maxWeek = maxWeek;
        LocalDate lastDay = maxWeek.plusDays(6);

        // 1. 请假
        List<ForayAttendanceLeaveDO> leaves = leaveMapper.selectListByUserIdAndDateRange(userId, minWeek, lastDay);
        ctx.leaveDates = new HashSet<>();
        ctx.leaveByDate = new HashMap<>();
        for (ForayAttendanceLeaveDO leave : leaves) {
            if (leave == null || leave.getLeaveDate() == null) {
                continue;
            }
            ctx.leaveDates.add(leave.getLeaveDate());
            ctx.leaveByDate.putIfAbsent(leave.getLeaveDate(), leave);
        }

        // 2. 快照：一次取全部版本，按周选版本最大、平局 id 最大
        List<ForayAttendanceWeeklySummaryDO> summaries = summaryMapper.selectListByUserIdAndWeekStartBetween(
                userId, minWeek, maxWeek);
        Map<LocalDate, ForayAttendanceWeeklySummaryDO> latestByWeek = new HashMap<>();
        for (ForayAttendanceWeeklySummaryDO summary : summaries) {
            if (summary == null || summary.getWeekStartDate() == null) {
                continue;
            }
            latestByWeek.merge(summary.getWeekStartDate(), summary, ForayAttendanceHeatmapServiceImpl::pickLaterVersion);
        }

        // 3. 选中最新版本的逐日明细
        Map<Long, List<ForayAttendanceDayRowDO>> rowsBySummaryId = new HashMap<>();
        List<Long> chosenIds = new ArrayList<>();
        for (ForayAttendanceWeeklySummaryDO latest : latestByWeek.values()) {
            if (latest.getId() != null) {
                chosenIds.add(latest.getId());
            }
        }
        if (!chosenIds.isEmpty()) {
            for (ForayAttendanceDayRowDO row : dayRowMapper.selectListBySummaryIds(chosenIds)) {
                if (row != null && row.getSummaryId() != null) {
                    rowsBySummaryId.computeIfAbsent(row.getSummaryId(), k -> new ArrayList<>()).add(row);
                }
            }
        }

        // 4. 统一会话加载（同一批范围打卡同时供 punchCount/hasCorrection 使用）
        ForayAttendanceSessionLoader.LoadResult loaded = sessionLoader.load(userId, minWeek, lastDay);
        ctx.sessions = loaded.sessions();
        ctx.rangePunches = loaded.rangePunches();

        // 5. 逐周评估
        ctx.weeks = new LinkedHashMap<>();
        for (LocalDate weekStart = minWeek; !weekStart.isAfter(maxWeek); weekStart = weekStart.plusDays(7)) {
            ForayAttendanceWeeklySummaryDO latest = latestByWeek.get(weekStart);
            List<ForayAttendanceDayRowDO> rows = latest == null || latest.getId() == null
                    ? List.of() : rowsBySummaryId.getOrDefault(latest.getId(), List.of());
            int leaveDaysInWeek = 0;
            for (int i = 0; i < 7; i++) {
                if (ctx.leaveDates.contains(weekStart.plusDays(i))) {
                    leaveDaysInWeek++;
                }
            }
            List<ForayAttendanceDayRow> realtimeRows = ForayAttendanceCalculator.dayRows(
                    ctx.sessions, weekStart, leaveDaysInWeek >= 7);
            Map<LocalDate, ForayAttendanceDayRow> realtimeByDay = new HashMap<>();
            for (ForayAttendanceDayRow row : realtimeRows) {
                realtimeByDay.put(row.day(), row);
            }
            ctx.weeks.put(weekStart, evaluateWeek(weekStart, latest, rows, realtimeByDay));
        }
        return ctx;
    }

    private static ForayAttendanceWeeklySummaryDO pickLaterVersion(ForayAttendanceWeeklySummaryDO a,
                                                                   ForayAttendanceWeeklySummaryDO b) {
        int va = a.getCalculationVersion() == null ? 0 : a.getCalculationVersion();
        int vb = b.getCalculationVersion() == null ? 0 : b.getCalculationVersion();
        if (va != vb) {
            return va > vb ? a : b;
        }
        long ida = a.getId() == null ? 0L : a.getId();
        long idb = b.getId() == null ? 0L : b.getId();
        return ida >= idb ? a : b;
    }

    private WeekState evaluateWeek(LocalDate weekStart, ForayAttendanceWeeklySummaryDO latest,
                                   List<ForayAttendanceDayRowDO> rows,
                                   Map<LocalDate, ForayAttendanceDayRow> realtimeByDay) {
        WeekState state = new WeekState();
        state.weekStart = weekStart;
        state.latest = latest;
        state.realtimeRows = realtimeByDay;
        if (latest == null) {
            return state;
        }
        if (latest.getCalculationVersion() == null || latest.getCalculationVersion() < 1
                || latest.getWorkedMinutes() == null) {
            state.degradedReason = "WEEK_META_INVALID";
            return state;
        }
        Map<LocalDate, ForayAttendanceDayRowDO> byDate = new HashMap<>();
        boolean incomplete = rows.size() != 7;
        long sumSeconds = 0L;
        boolean invalid = false;
        for (ForayAttendanceDayRowDO row : rows) {
            if (row.getWorkDate() == null) {
                incomplete = true;
                continue;
            }
            if (byDate.put(row.getWorkDate(), row) != null) {
                incomplete = true;
                continue;
            }
            Integer seconds = row.getWorkedSeconds();
            if (seconds == null || seconds < 0) {
                invalid = true;
                continue;
            }
            BigDecimal hours = row.getWorkedHours();
            if (seconds == 0 && hours != null && hours.signum() != 0) {
                invalid = true;
            }
            sumSeconds += seconds;
        }
        for (int i = 0; i < 7; i++) {
            if (!byDate.containsKey(weekStart.plusDays(i))) {
                incomplete = true;
            }
        }
        if (incomplete) {
            state.degradedReason = "DAY_ROWS_INCOMPLETE";
            return state;
        }
        if (invalid) {
            state.degradedReason = "DAY_ROW_INVALID";
            return state;
        }
        if ((int) Math.floorDiv(sumSeconds, 60L) != latest.getWorkedMinutes()) {
            state.degradedReason = "MINUTES_MISMATCH";
            return state;
        }
        state.usable = true;
        state.settledRows = byDate;
        return state;
    }

    // ==================== 组织时间线 ====================

    private MemberTimeline loadTimeline(Long userId) {
        try {
            OrgMemberStatusRespDTO status = orgMemberApi.getMemberStatus(userId);
            MemberTimeline timeline = new MemberTimeline();
            timeline.unavailable = false;
            timeline.userStatus = status == null ? null : status.getUserStatus();
            timeline.deptId = status == null ? null : status.getDeptId();
            List<OrgMemberEventDTO> events = new ArrayList<>();
            if (status != null && status.getEvents() != null) {
                for (OrgMemberEventDTO event : status.getEvents()) {
                    if (event == null || event.getHappenedAt() == null) {
                        continue;
                    }
                    if ("JOIN".equals(event.getAction()) || "LEAVE".equals(event.getAction())) {
                        events.add(event);
                    }
                }
            }
            timeline.events = events;
            return timeline;
        } catch (Exception ex) {
            log.warn("[loadTimeline][用户({}) 查询组织成员状态异常，按 UNAVAILABLE 降级]", userId, ex);
            MemberTimeline timeline = new MemberTimeline();
            timeline.unavailable = true;
            timeline.events = new ArrayList<>();
            return timeline;
        }
    }

    private static String orgMask(MemberTimeline timeline, LocalDate date, LocalDate today) {
        if (date.isAfter(today)) {
            return "FUTURE";
        }
        if (timeline.unavailable || timeline.events.isEmpty()) {
            return null;
        }
        String state = timeline.auditState(date);
        if ("NOT_JOINED".equals(state) || "LEFT".equals(state)) {
            return state;
        }
        return null;
    }

    private ForayAttendanceHeatmapRespVO.Membership toMembership(MemberTimeline timeline, LocalDate today) {
        ForayAttendanceHeatmapRespVO.Membership membership = new ForayAttendanceHeatmapRespVO.Membership();
        membership.setStatus(timeline.statusAt(today));
        membership.setSource(timeline.source());
        membership.setJoinedAt(timeline.unavailable || timeline.events.isEmpty() ? null : timeline.joinedAt(today));
        membership.setLeftAt(timeline.unavailable || timeline.events.isEmpty() ? null : timeline.leftAt(today));
        return membership;
    }

    private ForayAttendanceHeatmapDayRespVO.Membership toDayMembership(MemberTimeline timeline, LocalDate today) {
        ForayAttendanceHeatmapDayRespVO.Membership membership = new ForayAttendanceHeatmapDayRespVO.Membership();
        membership.setStatus(timeline.statusAt(today));
        membership.setSource(timeline.source());
        membership.setJoinedAt(timeline.unavailable || timeline.events.isEmpty() ? null : timeline.joinedAt(today));
        membership.setLeftAt(timeline.unavailable || timeline.events.isEmpty() ? null : timeline.leftAt(today));
        return membership;
    }

    // ==================== 日指标 ====================

    private DayMetrics dayMetrics(LocalDate date, WeekContext ctx, MemberTimeline timeline, LocalDate today,
                                  Map<LocalDate, Integer> punchCounts, Set<LocalDate> correctionDates) {
        DayMetrics metrics = new DayMetrics();
        metrics.date = date;
        metrics.mask = orgMask(timeline, date, today);
        metrics.hasLeave = ctx.leaveDates.contains(date);
        metrics.punchCount = punchCounts.getOrDefault(date, 0);
        metrics.hasCorrection = correctionDates.contains(date);
        metrics.restDay = ForayAttendanceCalculator.weekdayOf(date) >= 6;

        WeekState weekState = ctx.weeks.get(ForayAttendanceCalculator.weekStartOf(date));
        ForayAttendanceDayRow realtime = weekState == null ? null : weekState.realtimeRows.get(date);
        long realtimeSeconds = realtime == null ? 0L : ForayAttendanceCalculator.secondsOf(realtime);
        int realtimeOpen = realtime == null ? 0 : realtime.openSessions();

        if (metrics.mask != null) {
            metrics.status = metrics.mask;
            metrics.dataSource = SOURCE_NONE;
            metrics.effectiveSeconds = 0L;
            metrics.realtimeEffectiveSeconds = 0L;
            metrics.reconciled = null;
            metrics.firstCheckInAt = null;
            metrics.lastCheckOutAt = null;
            metrics.hasException = !metrics.hasLeave && realtimeOpen > 0;
        } else if (weekState != null && weekState.usable) {
            ForayAttendanceDayRowDO row = weekState.settledRows.get(date);
            metrics.dataSource = SOURCE_SETTLED;
            metrics.effectiveSeconds = row == null || row.getWorkedSeconds() == null
                    ? 0L : row.getWorkedSeconds().longValue();
            metrics.firstCheckInAt = row == null ? null : row.getFirstCheckInAt();
            metrics.lastCheckOutAt = row == null ? null : row.getLastCheckOutAt();
            metrics.realtimeEffectiveSeconds = realtimeSeconds;
            metrics.reconciled = realtimeSeconds == metrics.effectiveSeconds;
            int open = row == null || row.getAnomalySessions() == null ? 0 : row.getAnomalySessions();
            metrics.hasException = !metrics.hasLeave && open > 0;
        } else {
            metrics.dataSource = SOURCE_REALTIME;
            metrics.effectiveSeconds = realtimeSeconds;
            metrics.firstCheckInAt = realtime == null ? null : realtime.firstCheckInAt();
            metrics.lastCheckOutAt = realtime == null ? null : realtime.lastCheckOutAt();
            metrics.realtimeEffectiveSeconds = realtimeSeconds;
            metrics.reconciled = null;
            metrics.hasException = !metrics.hasLeave && realtimeOpen > 0;
        }
        metrics.effectiveMinutes = (int) (metrics.effectiveSeconds / 60L);
        metrics.actualMinutes = metrics.effectiveMinutes;
        metrics.level = levelOf(metrics.effectiveMinutes);
        metrics.settled = SOURCE_SETTLED.equals(metrics.dataSource);
        metrics.status = metrics.mask != null ? metrics.mask
                : computeStatus(metrics, metrics.hasLeave, metrics.hasException);
        return metrics;
    }

    private static String computeStatus(DayMetrics metrics, boolean hasLeave, boolean hasException) {
        if (metrics.mask != null) {
            return metrics.mask;
        }
        if (hasException) {
            return "EXCEPTION";
        }
        if (hasLeave) {
            return "LEAVE";
        }
        if (metrics.effectiveMinutes > 0) {
            return "PRESENT";
        }
        if (metrics.restDay) {
            return "REST_DAY";
        }
        return "NO_DATA";
    }

    private static int levelOf(int effectiveMinutes) {
        if (effectiveMinutes <= 0) {
            return 0;
        }
        if (effectiveMinutes < 120) {
            return 1;
        }
        if (effectiveMinutes < 240) {
            return 2;
        }
        if (effectiveMinutes < 360) {
            return 3;
        }
        return 4;
    }

    private ForayAttendanceHeatmapRespVO.Day toDayVO(DayMetrics metrics) {
        ForayAttendanceHeatmapRespVO.Day day = new ForayAttendanceHeatmapRespVO.Day();
        day.setDate(metrics.date);
        day.setWeekday(ForayAttendanceCalculator.weekdayOf(metrics.date));
        day.setActualMinutes(metrics.actualMinutes);
        day.setEffectiveMinutes(metrics.effectiveMinutes);
        day.setEffectiveSeconds(metrics.effectiveSeconds);
        day.setLevel(metrics.level);
        day.setPunchCount(metrics.punchCount);
        day.setStatus(metrics.status);
        day.setHasLeave(metrics.hasLeave);
        day.setHasCorrection(metrics.hasCorrection);
        day.setHasException(metrics.hasException);
        day.setRestDay(metrics.restDay);
        day.setSettled(metrics.settled);
        day.setDataSource(metrics.dataSource);
        day.setFirstCheckInAt(metrics.firstCheckInAt);
        day.setLastCheckOutAt(metrics.lastCheckOutAt);
        day.setRealtimeEffectiveSeconds(metrics.realtimeEffectiveSeconds);
        day.setReconciled(metrics.reconciled);
        return day;
    }

    private List<ForayAttendanceHeatmapRespVO.Day> toDayVOs(Map<LocalDate, DayMetrics> days) {
        List<ForayAttendanceHeatmapRespVO.Day> result = new ArrayList<>(days.size());
        for (DayMetrics metrics : days.values()) {
            result.add(toDayVO(metrics));
        }
        return result;
    }

    private void fillDayMetricFields(ForayAttendanceHeatmapDayRespVO vo, DayMetrics metrics) {
        vo.setStatus(metrics.status);
        vo.setDataSource(metrics.dataSource);
        vo.setLevel(metrics.level);
        vo.setActualMinutes(metrics.actualMinutes);
        vo.setEffectiveMinutes(metrics.effectiveMinutes);
        vo.setEffectiveSeconds(metrics.effectiveSeconds);
        vo.setRealtimeEffectiveSeconds(metrics.realtimeEffectiveSeconds);
        vo.setReconciled(metrics.reconciled);
        vo.setSettled(metrics.settled);
        vo.setFirstCheckInAt(metrics.firstCheckInAt);
        vo.setLastCheckOutAt(metrics.lastCheckOutAt);
        vo.setPunchCount(metrics.punchCount);
        vo.setHasLeave(metrics.hasLeave);
        vo.setHasCorrection(metrics.hasCorrection);
        vo.setHasException(metrics.hasException);
        vo.setRestDay(metrics.restDay);
    }

    private static String topDataSource(Iterable<DayMetrics> days) {
        boolean anySettled = false;
        boolean anyRealtime = false;
        for (DayMetrics day : days) {
            if (SOURCE_REALTIME.equals(day.dataSource)) {
                anyRealtime = true;
            } else if (SOURCE_SETTLED.equals(day.dataSource)) {
                anySettled = true;
            }
        }
        if (anyRealtime) {
            return SOURCE_REALTIME;
        }
        if (anySettled) {
            return SOURCE_SETTLED;
        }
        return SOURCE_NONE;
    }

    // ==================== summary / dataQuality ====================

    private ForayAttendanceHeatmapRespVO.Summary buildSummary(LocalDate startDate, LocalDate endDate, LocalDate today,
                                                              LocalDate monthStart, Map<LocalDate, DayMetrics> rangeDays,
                                                              WeekContext ctx, MemberTimeline timeline) {
        ForayAttendanceHeatmapRespVO.Summary summary = new ForayAttendanceHeatmapRespVO.Summary();
        int attendanceDays = 0;
        long effectiveSeconds = 0L;
        long attendanceSeconds = 0L;
        int leaveDays = 0;
        for (DayMetrics day : rangeDays.values()) {
            if (day.effectiveMinutes > 0) {
                attendanceDays++;
                // 日均只统计“出勤日”（有效满 1 分钟）的秒数；不足 1 分钟的零碎打卡
                // 仍计入 effectiveSeconds 总量，但不降低日均分母/分子口径（AUD-13.1）。
                attendanceSeconds += day.effectiveSeconds;
            }
            effectiveSeconds += day.effectiveSeconds;
            if (day.hasLeave && day.mask == null) {
                leaveDays++;
            }
        }
        summary.setAttendanceDays(attendanceDays);
        summary.setEffectiveSeconds(effectiveSeconds);
        summary.setEffectiveMinutes((int) (effectiveSeconds / 60L));
        summary.setActualMinutes(summary.getEffectiveMinutes());
        summary.setLeaveDays(leaveDays);

        // 连续出勤：范围 ∩ (-∞, today]
        LocalDate cursorEnd = endDate.isAfter(today) ? today : endDate;
        LocalDate lastAttendance = null;
        for (LocalDate d = cursorEnd; !d.isBefore(startDate); d = d.minusDays(1)) {
            DayMetrics day = rangeDays.get(d);
            if (day != null && day.effectiveMinutes > 0) {
                lastAttendance = d;
                break;
            }
        }
        int currentStreak = 0;
        if (lastAttendance != null) {
            for (LocalDate d = lastAttendance; !d.isBefore(startDate); d = d.minusDays(1)) {
                DayMetrics day = rangeDays.get(d);
                if (day != null && day.effectiveMinutes > 0) {
                    currentStreak++;
                } else {
                    break;
                }
            }
        }
        summary.setCurrentStreak(currentStreak);
        summary.setCurrentStreakEndDate(currentStreak == 0 ? null : lastAttendance);

        int longestStreak = 0;
        int run = 0;
        for (LocalDate d = startDate; !d.isAfter(cursorEnd); d = d.plusDays(1)) {
            DayMetrics day = rangeDays.get(d);
            if (day != null && day.effectiveMinutes > 0) {
                run++;
                longestStreak = Math.max(longestStreak, run);
            } else {
                run = 0;
            }
        }
        summary.setLongestStreak(longestStreak);
        summary.setAverageDailyMinutes(attendanceDays > 0
                ? (int) (attendanceSeconds / attendanceDays / 60L) : 0);

        // 周桶：ctx.weeks 已是所选范围与本月范围各自相交日历周的并集。
        // 与区间相交的周按“整周”的最新版本统计（AUD-13.3）：不按查询区间裁剪周内日期，
        // 已结束周直接取 settlement 版本，未结束周只计 unfinishedWeeks、不参与达标判定。
        int qualifiedWeeks = 0;
        int settledWeeks = 0;
        int unsettledWeeks = 0;
        int unfinishedWeeks = 0;
        for (WeekState week : ctx.weeks.values()) {
            LocalDate weekEnd = week.weekStart.plusDays(6);
            if (weekEnd.isBefore(startDate) || week.weekStart.isAfter(endDate)) {
                continue;
            }
            boolean ended = weekEnd.isBefore(today);
            if (!ended) {
                unfinishedWeeks++;
                continue;
            }
            if (week.usable) {
                settledWeeks++;
                if (Boolean.TRUE.equals(week.latest.getMetRequired())) {
                    qualifiedWeeks++;
                }
            } else {
                unsettledWeeks++;
            }
        }
        summary.setQualifiedWeeks(qualifiedWeeks);
        summary.setSettledWeeks(settledWeeks);
        summary.setUnsettledWeeks(unsettledWeeks);
        summary.setUnfinishedWeeks(unfinishedWeeks);

        // 月统计：自然日 [monthStart, today]
        Map<LocalDate, Integer> noPunchCounts = Map.of();
        Set<LocalDate> noCorrections = Set.of();
        long monthSeconds = 0L;
        int monthAttendanceDays = 0;
        for (LocalDate d = monthStart; !d.isAfter(today); d = d.plusDays(1)) {
            DayMetrics day = dayMetrics(d, ctx, timeline, today, noPunchCounts, noCorrections);
            monthSeconds += day.effectiveSeconds;
            if (day.effectiveMinutes > 0 && day.mask == null) {
                monthAttendanceDays++;
            }
        }
        summary.setMonth(today.toString().substring(0, 7));
        summary.setMonthAttendanceDays(monthAttendanceDays);
        summary.setMonthEffectiveSeconds(monthSeconds);
        summary.setMonthEffectiveMinutes((int) (monthSeconds / 60L));
        return summary;
    }

    private ForayAttendanceHeatmapRespVO.DataQuality buildDataQuality(LocalDate startDate, LocalDate today,
                                                                       Map<LocalDate, DayMetrics> rangeDays,
                                                                       WeekContext ctx) {
        ForayAttendanceHeatmapRespVO.DataQuality quality = new ForayAttendanceHeatmapRespVO.DataQuality();
        List<ForayAttendanceHeatmapRespVO.DegradedWeek> degradedWeeks = new ArrayList<>();
        for (WeekState week : ctx.weeks.values()) {
            LocalDate weekEnd = week.weekStart.plusDays(6);
            if (!weekEnd.isBefore(today) || week.latest == null || week.degradedReason == null) {
                continue;
            }
            ForayAttendanceHeatmapRespVO.DegradedWeek degraded = new ForayAttendanceHeatmapRespVO.DegradedWeek();
            degraded.setWeekStartDate(week.weekStart);
            degraded.setReason(week.degradedReason);
            degraded.setCalculationVersion(week.latest.getCalculationVersion());
            degraded.setSettledWorkedMinutes(week.latest.getWorkedMinutes());
            long realtimeSeconds = 0L;
            for (ForayAttendanceDayRow row : week.realtimeRows.values()) {
                realtimeSeconds += ForayAttendanceCalculator.secondsOf(row);
            }
            degraded.setRealtimeEffectiveSeconds(realtimeSeconds);
            degradedWeeks.add(degraded);
        }
        degradedWeeks.sort(Comparator.comparing(ForayAttendanceHeatmapRespVO.DegradedWeek::getWeekStartDate));
        quality.setDegradedWeeks(degradedWeeks);

        List<LocalDate> diffDates = new ArrayList<>();
        for (DayMetrics day : rangeDays.values()) {
            if (SOURCE_SETTLED.equals(day.dataSource) && Boolean.FALSE.equals(day.reconciled)) {
                diffDates.add(day.date);
            }
        }
        diffDates.sort(Comparator.naturalOrder());
        quality.setRealtimeDiffDates(diffDates);
        return quality;
    }

    // ==================== 日详情辅助 ====================

    private boolean relatedToDay(ForayAttendancePunchRow session, LocalDate date) {
        if (session.isValidSession()) {
            Map<LocalDate, Long> split = ForayAttendanceCalculator.splitByDay(session);
            Long seconds = split.get(date);
            return seconds != null && seconds > 0;
        }
        return date.equals(session.anchorDay());
    }

    private ForayAttendanceHeatmapDayRespVO.Session toSessionVO(ForayAttendancePunchRow session, LocalDate date) {
        ForayAttendanceHeatmapDayRespVO.Session vo = new ForayAttendanceHeatmapDayRespVO.Session();
        vo.setCheckInAt(session.checkInAt());
        vo.setCheckOutAt(session.checkOutAt());
        if (session.isValidSession()) {
            long duration = Duration.between(session.checkInAt(), session.checkOutAt()).getSeconds();
            Map<LocalDate, Long> split = ForayAttendanceCalculator.splitByDay(session);
            LocalDateTime dayStart = date.atStartOfDay();
            LocalDateTime dayEnd = date.plusDays(1).atStartOfDay();
            vo.setState("VALID");
            vo.setDurationSeconds(duration);
            vo.setAttributedSeconds(split.getOrDefault(date, 0L));
            vo.setStartAt(session.checkInAt().isBefore(dayStart) ? dayStart : session.checkInAt());
            vo.setEndAt(session.checkOutAt().isAfter(dayEnd) ? dayEnd : session.checkOutAt());
        } else if (session.isOrphanCheckOut()) {
            vo.setState("ORPHAN");
            vo.setDurationSeconds(0L);
            vo.setAttributedSeconds(0L);
            vo.setStartAt(null);
            vo.setEndAt(session.checkOutAt());
        } else if (session.checkInAt() != null && session.checkOutAt() == null) {
            vo.setState("OPEN");
            vo.setDurationSeconds(0L);
            vo.setAttributedSeconds(0L);
            vo.setStartAt(session.checkInAt());
            vo.setEndAt(null);
        } else {
            vo.setState("INVALID");
            vo.setDurationSeconds(0L);
            vo.setAttributedSeconds(0L);
            vo.setStartAt(null);
            vo.setEndAt(null);
        }
        return vo;
    }

    private ForayAttendanceHeatmapDayRespVO.Week toWeekVO(WeekState weekState, LocalDate weekStart, LocalDate weekEnd) {
        ForayAttendanceHeatmapDayRespVO.Week week = new ForayAttendanceHeatmapDayRespVO.Week();
        week.setWeekStartDate(weekStart);
        week.setWeekEndDate(weekEnd);
        boolean usable = weekState != null && weekState.usable;
        week.setSettled(usable);
        week.setDataSource(usable ? SOURCE_SETTLED : SOURCE_REALTIME);
        ForayAttendanceWeeklySummaryDO latest = weekState == null ? null : weekState.latest;
        week.setCalculationVersion(latest == null ? null : latest.getCalculationVersion());
        week.setSettledAt(latest == null ? null : latest.getCreateTime());
        return week;
    }

    private ForayAttendanceHeatmapDayRespVO.ExceptionRef buildExceptionRef(
            boolean anyCountedException, List<ForayAttendanceHeatmapDayRespVO.ExceptionEntry> entries,
            List<AttendanceRequestDO> corrections) {
        if (!anyCountedException) {
            return null;
        }
        ForayAttendanceHeatmapDayRespVO.ExceptionRef ref = new ForayAttendanceHeatmapDayRespVO.ExceptionRef();
        for (ForayAttendanceHeatmapDayRespVO.ExceptionEntry entry : entries) {
            if (Boolean.TRUE.equals(entry.getCounted())) {
                ref.setType(entry.getType());
                break;
            }
        }
        ref.setHandleType(CORRECTION_TYPE);
        for (AttendanceRequestDO correction : corrections) {
            if (PENDING_STATUS.equals(correction.getStatus())) {
                ref.setRefId(correction.getId());
                break;
            }
        }
        return ref;
    }

    private List<ForayAttendanceHeatmapDayRespVO.Punch> toPunchVOs(List<ForayAttendancePunchDO> punches) {
        List<ForayAttendanceHeatmapDayRespVO.Punch> result = new ArrayList<>(punches.size());
        for (ForayAttendancePunchDO punch : punches) {
            ForayAttendanceHeatmapDayRespVO.Punch vo = new ForayAttendanceHeatmapDayRespVO.Punch();
            vo.setId(punch.getId());
            vo.setPunchTime(punch.getPunchTime());
            vo.setPunchType(punch.getPunchType());
            vo.setSource(punch.getSource());
            vo.setStatus(punch.getStatus());
            vo.setCorrectedFromId(punch.getCorrectedFromId());
            vo.setCorrectionNote(punch.getCorrectionNote());
            result.add(vo);
        }
        return result;
    }

    private List<ForayAttendanceHeatmapDayRespVO.Leave> toLeaveVOs(WeekContext ctx, LocalDate date) {
        List<ForayAttendanceHeatmapDayRespVO.Leave> result = new ArrayList<>();
        for (LocalDate d : ctx.leaveByDate.keySet()) {
            if (!date.equals(d)) {
                continue;
            }
            ForayAttendanceLeaveDO leave = ctx.leaveByDate.get(d);
            ForayAttendanceHeatmapDayRespVO.Leave vo = new ForayAttendanceHeatmapDayRespVO.Leave();
            vo.setId(leave.getId());
            vo.setLeaveDate(leave.getLeaveDate());
            vo.setLeaveKind(leave.getLeaveKind());
            vo.setReason(leave.getReason());
            result.add(vo);
        }
        return result;
    }

    private List<ForayAttendanceHeatmapDayRespVO.Correction> toCorrectionVOs(List<AttendanceRequestDO> corrections) {
        List<ForayAttendanceHeatmapDayRespVO.Correction> result = new ArrayList<>(corrections.size());
        for (AttendanceRequestDO request : corrections) {
            ForayAttendanceHeatmapDayRespVO.Correction vo = new ForayAttendanceHeatmapDayRespVO.Correction();
            vo.setId(request.getId());
            vo.setPunchTime(request.getPunchTime());
            vo.setPunchType(request.getPunchType());
            vo.setStatus(request.getStatus());
            vo.setReason(request.getReason());
            vo.setOriginalPunchId(request.getPunchId());
            vo.setCreatedAt(request.getCreateTime());
            result.add(vo);
        }
        return result;
    }

    // ==================== 内部类型 ====================

    private static final class WeekContext {
        LocalDate minWeek;
        LocalDate maxWeek;
        List<ForayAttendancePunchRow> sessions;
        List<ForayAttendancePunchDO> rangePunches;
        Set<LocalDate> leaveDates;
        Map<LocalDate, ForayAttendanceLeaveDO> leaveByDate;
        Map<LocalDate, WeekState> weeks;
    }

    private static final class WeekState {
        LocalDate weekStart;
        ForayAttendanceWeeklySummaryDO latest;
        boolean usable;
        String degradedReason;
        Map<LocalDate, ForayAttendanceDayRowDO> settledRows;
        Map<LocalDate, ForayAttendanceDayRow> realtimeRows;
    }

    private static final class DayMetrics {
        LocalDate date;
        String mask;
        String status;
        String dataSource;
        long effectiveSeconds;
        int effectiveMinutes;
        int actualMinutes;
        int level;
        int punchCount;
        boolean hasLeave;
        boolean hasCorrection;
        boolean hasException;
        boolean restDay;
        boolean settled;
        LocalDateTime firstCheckInAt;
        LocalDateTime lastCheckOutAt;
        Long realtimeEffectiveSeconds;
        Boolean reconciled;
    }

    private static final class MemberTimeline {
        boolean unavailable;
        Integer userStatus;
        Long deptId;
        List<OrgMemberEventDTO> events = new ArrayList<>();

        String source() {
            if (unavailable) {
                return "UNAVAILABLE";
            }
            return events.isEmpty() ? "CURRENT_ONLY" : "AUDIT";
        }

        String statusAt(LocalDate date) {
            if (unavailable) {
                return "UNKNOWN";
            }
            if (events.isEmpty()) {
                if (userStatus == null) {
                    return "UNKNOWN";
                }
                return userStatus == 0 ? "ACTIVE" : "LEFT";
            }
            return auditState(date);
        }

        String auditState(LocalDate date) {
            boolean firstIsJoin = "JOIN".equals(events.get(0).getAction());
            String state = firstIsJoin ? "NOT_JOINED" : "ACTIVE";
            for (OrgMemberEventDTO event : events) {
                LocalDate eventDate = event.getHappenedAt().toLocalDate();
                if (eventDate.isAfter(date)) {
                    break;
                }
                if ("JOIN".equals(event.getAction())) {
                    state = "ACTIVE";
                } else if ("LEAVE".equals(event.getAction())) {
                    state = date.isAfter(eventDate) ? "LEFT" : "ACTIVE";
                }
            }
            return state;
        }

        LocalDate joinedAt(LocalDate date) {
            LocalDate latest = null;
            for (OrgMemberEventDTO event : events) {
                LocalDate eventDate = event.getHappenedAt().toLocalDate();
                if (eventDate.isAfter(date)) {
                    break;
                }
                if ("JOIN".equals(event.getAction())) {
                    latest = eventDate;
                }
            }
            return latest;
        }

        LocalDate leftAt(LocalDate date) {
            if (events.isEmpty() || !"LEFT".equals(auditState(date))) {
                return null;
            }
            LocalDate latest = null;
            for (OrgMemberEventDTO event : events) {
                LocalDate eventDate = event.getHappenedAt().toLocalDate();
                if (eventDate.isAfter(date)) {
                    break;
                }
                if ("LEAVE".equals(event.getAction())) {
                    latest = eventDate;
                }
            }
            return latest;
        }
    }

}
