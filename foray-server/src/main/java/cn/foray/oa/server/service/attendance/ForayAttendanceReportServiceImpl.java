package cn.foray.oa.server.service.attendance;

import cn.foray.oa.module.attendance.business.ForayAttendanceCalculator;
import cn.foray.oa.module.attendance.business.ForayAttendanceDayRow;
import cn.foray.oa.module.attendance.business.ForayAttendancePunchRow;
import cn.foray.oa.server.controller.admin.attendance.vo.ForayAttendanceHeatmapRespVO;
import cn.foray.oa.server.controller.admin.attendance.vo.ForayAttendanceRankRespVO;
import cn.foray.oa.server.dal.dataobject.attendance.ForayAttendanceLeaveDO;
import cn.foray.oa.server.dal.dataobject.attendance.ForayAttendancePunchDO;
import cn.foray.oa.server.dal.dataobject.attendance.ForayAttendanceWeekDO;
import cn.foray.oa.server.dal.mysql.attendance.ForayAttendanceLeaveMapper;
import cn.foray.oa.server.dal.mysql.attendance.ForayAttendancePunchMapper;
import cn.foray.oa.server.dal.mysql.attendance.ForayAttendanceWeekMapper;
import cn.foray.oa.server.service.support.ForayDataScopeHelper;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.security.core.service.SecurityFrameworkService;
import cn.iocoder.yudao.module.system.dal.dataobject.dept.DeptDO;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import cn.iocoder.yudao.module.system.service.dept.DeptService;
import cn.iocoder.yudao.module.system.service.user.AdminUserService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static cn.foray.oa.server.service.attendance.ForayAttendanceReportErrorCodes.ATTENDANCE_REPORT_RANGE_INVALID;
import static cn.foray.oa.server.service.attendance.ForayAttendanceReportErrorCodes.ATTENDANCE_REPORT_RANGE_TOO_LONG;
import static cn.foray.oa.server.service.attendance.ForayAttendanceReportErrorCodes.ATTENDANCE_REPORT_TEAM_PERMISSION_REQUIRED;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.ATTENDANCE_USER_NOT_IN_SCOPE;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.NO_DATA_PERMISSION;

/**
 * 考勤报表实现。
 *
 * <p>三条实现原则：
 * <ol>
 *   <li><b>按天切分只走计算器</b>：{@code dayRows} 是唯一的分界来源。本类只负责
 *       「把区间按周切开、把每周的 7 行里落在区间内的挑出来」，不另写切分逻辑。</li>
 *   <li><b>查询一次、内存摊开</b>：区间内的打卡 / 请假一次查完（按用户集合批量查），
 *       然后按周调用纯函数。排行榜因此只有 3 条 SQL，不随人数线性增长。</li>
 *   <li><b>区间边界是硬约束</b>：366 天、from &gt; to 都直接报错而不是截断——
 *       静默截断会让页面上的「总工时」和用户自己数的数不一样，那是一个查不出来的 bug。</li>
 * </ol>
 */
@Slf4j
@Service
public class ForayAttendanceReportServiceImpl implements ForayAttendanceReportService {

    /** 业务时区：与计算器、周结算 Job 保持一致。 */
    private static final ZoneId ZONE = ZoneId.of(ForayAttendanceCalculator.ZONE_ID);

    /** 请假类型白名单：1 事假 2 病假 3 年假 4 其它（与 {@code ForayAttendanceServiceImpl} 同步）。 */
    private static final Set<Integer> LEAVE_KINDS = Set.of(1, 2, 3, 4);

    /** 排行榜区间上限（天）。 */
    private static final int MAX_RANGE_DAYS = 366;

    /** 团队视角权限码：查他人考勤必须有它。 */
    private static final String PERM_ATTENDANCE_TEAM = "foray:attendance:team";

    private static final String RANK_RULE = "按统计区间内总工时降序；同分并列同名次（竞争排名）";

    @Resource
    private ForayAttendancePunchMapper punchMapper;

    @Resource
    private ForayAttendanceLeaveMapper leaveMapper;

    @Resource
    private ForayAttendanceWeekMapper weekMapper;

    @Resource
    private ForayAttendanceService attendanceService;

    @Resource
    private ForayDataScopeHelper dataScopeHelper;

    @Resource
    private AdminUserService adminUserService;

    @Resource
    private DeptService deptService;

    /**
     * 程序化校验权限码。这里不走 {@code @PreAuthorize} 是因为「同一个人可以看自己，
     * 但看别人要额外权限」这种条件授权用注解表达会变成两个端点或一段 SpEL 宏，
     * 直接在服务里判断更清楚，也让服务层自己就成了安全的唯一入口。
     */
    @Resource
    private SecurityFrameworkService securityFrameworkService;

    // ============================== 热力图 ==============================

    @Override
    public ForayAttendanceHeatmapRespVO getHeatmap(Long operatorId, LocalDate from, LocalDate to, Long userId) {
        LocalDate end = to != null ? to : LocalDate.now(ZONE);
        LocalDate begin = from != null ? from : end.withDayOfMonth(1);
        validateRange(begin, end);

        Long targetId = resolveTargetUser(operatorId, userId);

        List<ForayAttendancePunchDO> punches = punchMapper.selectListByUserAndRange(targetId,
                begin.atStartOfDay(), end.plusDays(1).atStartOfDay());
        List<ForayAttendanceLeaveDO> leaves = leaveMapper.selectListByUserAndRange(targetId,
                begin, end.plusDays(1));
        Set<LocalDate> leaveDays = toLeaveDays(leaves);
        Map<LocalDate, List<Long>> dutyRoster = attendanceService.listDutyRoster(begin, end.plusDays(1));

        Map<LocalDate, DayAgg> daily = aggregateByDay(toPunchRows(punches), begin, end);
        List<ForayAttendanceHeatmapRespVO.Day> days = new ArrayList<>(daily.size());
        BigDecimal total = BigDecimal.ZERO;
        int okDays = 0;
        int anomalyDays = 0;
        int leaveCount = 0;
        for (Map.Entry<LocalDate, DayAgg> entry : daily.entrySet()) {
            LocalDate day = entry.getKey();
            DayAgg agg = entry.getValue();
            boolean onLeave = leaveDays.contains(day);
            boolean anomaly = agg.openSessions() > 0 && !onLeave;
            boolean ok = onLeave || (agg.hours().signum() > 0 && agg.openSessions() == 0);
            ForayAttendanceHeatmapRespVO.Day row = new ForayAttendanceHeatmapRespVO.Day();
            row.setDate(day);
            row.setHours(formatHours(agg.hours()));
            row.setOk(ok);
            row.setOnLeave(onLeave);
            row.setAnomaly(anomaly);
            row.setClosedSessions(agg.closedSessions());
            row.setOpenSessions(agg.openSessions());
            row.setDuty(dutyRoster.getOrDefault(day, List.of()).contains(targetId));
            days.add(row);
            total = total.add(agg.hours());
            if (ok && !onLeave) {
                okDays++;
            }
            if (anomaly) {
                anomalyDays++;
            }
            if (onLeave) {
                leaveCount++;
            }
        }
        ForayAttendanceHeatmapRespVO.Summary summary = new ForayAttendanceHeatmapRespVO.Summary();
        summary.setTotalHours(ForayAttendanceCalculator.round(total));
        summary.setOkDays(okDays);
        summary.setAnomalyDays(anomalyDays);
        summary.setLeaveDays(leaveCount);

        ForayAttendanceHeatmapRespVO respVO = new ForayAttendanceHeatmapRespVO();
        respVO.setUserId(targetId);
        respVO.setFrom(begin);
        respVO.setTo(end);
        respVO.setDays(days);
        respVO.setSummary(summary);
        return respVO;
    }

    /**
     * 目标用户校验：默认本人；查他人需要团队视角权限码 <b>并且</b> 对方在可见组内。
     *
     * <p>两道关都不能省：权限码回答「你这类岗位能不能看别人」，
     * 可见组回答「这一个人你该不该看」——只查权限码会让一个跨组组长看到全集团。
     */
    private Long resolveTargetUser(Long operatorId, Long userId) {
        if (userId == null || Objects.equals(userId, operatorId)) {
            return operatorId;
        }
        if (!securityFrameworkService.hasPermission(PERM_ATTENDANCE_TEAM)) {
            throw new ServiceException(ATTENDANCE_REPORT_TEAM_PERMISSION_REQUIRED);
        }
        AdminUserDO target = adminUserService.getUser(userId);
        if (target == null) {
            throw new ServiceException(ATTENDANCE_USER_NOT_IN_SCOPE);
        }
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(operatorId);
        if (!dataScopeHelper.canViewDept(scope, target.getDeptId())) {
            throw new ServiceException(ATTENDANCE_USER_NOT_IN_SCOPE);
        }
        return userId;
    }

    // ============================== 排行榜 ==============================

    @Override
    public ForayAttendanceRankRespVO getRank(Long operatorId, LocalDate from, LocalDate to, Long deptId) {
        LocalDate today = LocalDate.now(ZONE);
        LocalDate end = to != null ? to : today;
        LocalDate begin = from != null ? from : end.withDayOfMonth(1);
        validateRange(begin, end);

        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(operatorId);
        Set<Long> deptIds;
        if (deptId != null) {
            // 指定组必须在可见范围内：排行榜是「看别人」的接口，越界必须报错而不是静默空榜。
            if (!dataScopeHelper.canViewDept(scope, deptId)) {
                throw new ServiceException(NO_DATA_PERMISSION);
            }
            deptIds = Set.of(deptId);
        } else {
            deptIds = dataScopeHelper.viewableDeptIds(scope);
        }
        String scopeLabel = (deptId == null && scope.isAllGroups()) ? "ALL" : "GROUP";

        List<AdminUserDO> members = deptIds.isEmpty() ? List.of()
                : adminUserService.getUserListByDeptIds(deptIds);
        Map<Long, AdminUserDO> memberById = new LinkedHashMap<>();
        for (AdminUserDO member : members) {
            if (member != null && member.getId() != null && Integer.valueOf(0).equals(member.getStatus())
                    && member.getDeptId() != null && deptIds.contains(member.getDeptId())) {
                memberById.putIfAbsent(member.getId(), member);
            }
        }
        Map<Long, String> deptNames = loadDeptNames(deptIds);

        ForayAttendanceRankRespVO respVO = new ForayAttendanceRankRespVO();
        respVO.setPeriodFrom(begin);
        respVO.setPeriodTo(end);
        respVO.setScope(scopeLabel);
        respVO.setRule(RANK_RULE);
        if (memberById.isEmpty()) {
            respVO.setItems(List.of());
            return respVO;
        }

        Set<Long> userIds = memberById.keySet();
        // 一次查完整个区间：三个 Mapper 各一条 SQL，与人数无关。
        List<ForayAttendancePunchDO> punches = punchMapper.selectListByUsersAndRange(userIds,
                begin.atStartOfDay(), end.plusDays(1).atStartOfDay());
        List<ForayAttendanceLeaveDO> leaves = leaveMapper.selectListByUsersAndRange(userIds,
                begin, end.plusDays(1));
        Map<Long, List<ForayAttendancePunchRow>> punchByUser = groupPunches(punches);
        Map<Long, Set<LocalDate>> leaveByUser = groupLeaveDates(leaves);

        List<ForayAttendanceRankRespVO.Item> items = new ArrayList<>(userIds.size());
        for (Map.Entry<Long, AdminUserDO> entry : memberById.entrySet()) {
            Long uid = entry.getKey();
            AdminUserDO member = entry.getValue();
            Set<LocalDate> leaveDays = leaveByUser.getOrDefault(uid, Set.of());
            Map<LocalDate, DayAgg> daily = aggregateByDay(punchByUser.getOrDefault(uid, List.of()), begin, end);

            BigDecimal total = BigDecimal.ZERO;
            int anomalyDays = 0;
            for (Map.Entry<LocalDate, DayAgg> day : daily.entrySet()) {
                total = total.add(day.getValue().hours());
                if (day.getValue().openSessions() > 0 && !leaveDays.contains(day.getKey())) {
                    anomalyDays++;
                }
            }
            ForayAttendanceRankRespVO.Item item = new ForayAttendanceRankRespVO.Item();
            item.setUserId(uid);
            item.setNickname(member.getNickname());
            item.setDeptName(deptNames.get(member.getDeptId()));
            item.setTotalHours(ForayAttendanceCalculator.round(total));
            item.setOkWeeks(countOkWeeks(uid, begin, end));
            item.setLeaveDays((int) leaveDays.stream().filter(d -> !d.isBefore(begin) && !d.isAfter(end)).count());
            item.setAnomalyDays(anomalyDays);
            items.add(item);
        }
        // 总工时降序；同分按 userId 升序，保证同样的数据每次刷出来的顺序完全一样
        items.sort(Comparator.comparing(ForayAttendanceRankRespVO.Item::getTotalHours).reversed()
                .thenComparing(ForayAttendanceRankRespVO.Item::getUserId));
        assignRanks(items);
        respVO.setItems(items);
        return respVO;
    }

    /**
     * 竞争排名：1,2,2,4。
     *
     * <p>不是「1,2,2,3」那种密集排名——第三名的名次会跳号，才配得上「并列第二」这句话；
     * 否则页面上的「第 3 名」和「两个人并列第 2」会自相矛盾。
     *
     * <p>包内可见是为了单测能直接验证排名规则：这条规则的错误不会被任何编译期检查发现，
     * 而它恰好是前端「排行榜口径」文案承诺给用户的东西。
     */
    void assignRanks(List<ForayAttendanceRankRespVO.Item> items) {
        int rank = 0;
        BigDecimal previous = null;
        for (int i = 0; i < items.size(); i++) {
            BigDecimal hours = items.get(i).getTotalHours();
            if (previous == null || hours.compareTo(previous) != 0) {
                rank = i + 1;
                previous = hours;
            }
            items.get(i).setRank(rank);
        }
    }

    /**
     * 达标周数：周起点落在区间内、且那一周已结算为 ok。
     *
     * <p>按 weekStart 而不是按「本周有没有打卡」来数，是为了和考勤页的周结算表对齐——
     * 榜上的「达标 4 周」点进去必须正好能看到那 4 行。
     */
    private int countOkWeeks(Long userId, LocalDate from, LocalDate to) {
        List<LocalDate> weeks = weekStartsIn(from, to);
        if (weeks.isEmpty()) {
            return 0;
        }
        List<ForayAttendanceWeekDO> settled = weekMapper.selectListByUserAndWeeks(userId, weeks);
        int ok = 0;
        for (ForayAttendanceWeekDO week : settled) {
            if (Boolean.TRUE.equals(week.getOk())) {
                ok++;
            }
        }
        return ok;
    }

    /** 周起点落在 {@code [from, to]} 内的所有周一。 */
    private List<LocalDate> weekStartsIn(LocalDate from, LocalDate to) {
        List<LocalDate> weeks = new ArrayList<>();
        LocalDate cursor = ForayAttendanceCalculator.weekStartOf(from);
        if (cursor.isBefore(from)) {
            cursor = cursor.plusDays(ForayAttendanceCalculator.WEEK_DAYS);
        }
        while (!cursor.isAfter(to)) {
            weeks.add(cursor);
            cursor = cursor.plusDays(ForayAttendanceCalculator.WEEK_DAYS);
        }
        return weeks;
    }

    // ============================== 按天聚合（核心复用点） ==============================

    /**
     * 把一段区间摊成「每天一行」。
     *
     * <p>做法：按周切块 → 每块交给 {@link ForayAttendanceCalculator#dayRows} →
     * 只保留落在区间内的那几天。跨日会话由计算器内部按日期分界切开，
     * 所以这里每次都把「整段打卡」传进去、由计算器自己按周窗口过滤，
     * 夜班从周日 23:00 跨到周一 02:00 的那两小时一定能落到周一那一格。
     *
     * <p>区间内每一天都有一行：没有打卡的日子记 0 小时，前端热力图的格子要有底才能上色。
     */
    private Map<LocalDate, DayAgg> aggregateByDay(List<ForayAttendancePunchRow> punches,
                                                  LocalDate from, LocalDate to) {
        Map<LocalDate, DayAgg> result = new LinkedHashMap<>();
        LocalDate cursor = from;
        while (!cursor.isAfter(to)) {
            LocalDate weekStart = ForayAttendanceCalculator.weekStartOf(cursor);
            LocalDate weekEnd = weekStart.plusDays(ForayAttendanceCalculator.WEEK_DAYS - 1L);
            List<ForayAttendancePunchRow> weekPunches = punchesForWeek(punches, weekStart, weekEnd);
            List<ForayAttendanceDayRow> rows = weekPunches.isEmpty()
                    ? List.of()
                    : ForayAttendanceCalculator.dayRows(weekPunches, weekStart, false);
            for (ForayAttendanceDayRow row : rows) {
                LocalDate day = row.day();
                if (day.isBefore(from) || day.isAfter(to)) {
                    continue;
                }
                result.put(day, new DayAgg(row.hours(), row.closedSessions(), row.openSessions()));
            }
            cursor = weekEnd.plusDays(1);
        }
        // 计算器为每周固定产出 7 行，区间内的日子都已覆盖；这里再兜一次底，防止
        // 某天因为「当天连打卡记录都没有」而被漏掉（理论上不会，但热力图缺格子是显性缺陷）。
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            result.putIfAbsent(day, new DayAgg(BigDecimal.ZERO, 0, 0));
        }
        return result;
    }

    /**
     * 挑出「可能与这一周有关」的打卡：签到落在周内，或签退跨进了这一周。
     */
    private List<ForayAttendancePunchRow> punchesForWeek(List<ForayAttendancePunchRow> punches,
                                                        LocalDate weekStart, LocalDate weekEnd) {
        LocalDateTime lower = weekStart.atStartOfDay();
        LocalDateTime upper = weekEnd.plusDays(1).atStartOfDay();
        List<ForayAttendancePunchRow> kept = new ArrayList<>();
        for (ForayAttendancePunchRow punch : punches) {
            LocalDateTime in = punch.checkInAt();
            if (in.isBefore(upper) && (punch.checkOutAt() == null || !punch.checkOutAt().isBefore(lower))) {
                kept.add(punch);
            }
        }
        return kept;
    }

    /** 单日聚合值：小时数已由计算器四舍五入过，不再二次加工。 */
    private record DayAgg(BigDecimal hours, int closedSessions, int openSessions) {
    }

    // ============================== 小工具 ==============================

    private void validateRange(LocalDate from, LocalDate to) {
        if (from.isAfter(to)) {
            throw new ServiceException(ATTENDANCE_REPORT_RANGE_INVALID);
        }
        if (from.plusDays(MAX_RANGE_DAYS - 1L).isBefore(to)) {
            throw new ServiceException(ATTENDANCE_REPORT_RANGE_TOO_LONG);
        }
    }

    private List<ForayAttendancePunchRow> toPunchRows(List<ForayAttendancePunchDO> punches) {
        if (punches == null || punches.isEmpty()) {
            return List.of();
        }
        List<ForayAttendancePunchRow> rows = new ArrayList<>(punches.size());
        for (ForayAttendancePunchDO punch : punches) {
            if (punch != null && punch.getCheckInAt() != null) {
                rows.add(new ForayAttendancePunchRow(punch.getCheckInAt(), punch.getCheckOutAt()));
            }
        }
        return rows;
    }

    private Map<Long, List<ForayAttendancePunchRow>> groupPunches(List<ForayAttendancePunchDO> punches) {
        Map<Long, List<ForayAttendancePunchRow>> grouped = new HashMap<>();
        if (punches == null) {
            return grouped;
        }
        for (ForayAttendancePunchDO punch : punches) {
            if (punch == null || punch.getUserId() == null || punch.getCheckInAt() == null) {
                continue;
            }
            grouped.computeIfAbsent(punch.getUserId(), key -> new ArrayList<>())
                    .add(new ForayAttendancePunchRow(punch.getCheckInAt(), punch.getCheckOutAt()));
        }
        return grouped;
    }

    private Set<LocalDate> toLeaveDays(List<ForayAttendanceLeaveDO> leaves) {
        Set<LocalDate> days = new LinkedHashSet<>();
        if (leaves == null) {
            return days;
        }
        for (ForayAttendanceLeaveDO leave : leaves) {
            if (leave != null && leave.getLeaveDate() != null && leave.getKind() != null
                    && LEAVE_KINDS.contains(leave.getKind())) {
                days.add(leave.getLeaveDate());
            }
        }
        return days;
    }

    private Map<Long, Set<LocalDate>> groupLeaveDates(List<ForayAttendanceLeaveDO> leaves) {
        Map<Long, Set<LocalDate>> grouped = new HashMap<>();
        if (leaves == null) {
            return grouped;
        }
        for (ForayAttendanceLeaveDO leave : leaves) {
            if (leave == null || leave.getUserId() == null || leave.getLeaveDate() == null
                    || leave.getKind() == null || !LEAVE_KINDS.contains(leave.getKind())) {
                continue;
            }
            grouped.computeIfAbsent(leave.getUserId(), key -> new HashSet<>()).add(leave.getLeaveDate());
        }
        return grouped;
    }

    private Map<Long, String> loadDeptNames(Set<Long> deptIds) {
        if (deptIds.isEmpty()) {
            return Map.of();
        }
        List<DeptDO> depts = deptService.getDeptList(deptIds);
        if (depts == null) {
            return Map.of();
        }
        return depts.stream().filter(Objects::nonNull)
                .filter(d -> d.getId() != null)
                .collect(Collectors.toMap(DeptDO::getId, DeptDO::getName, (left, right) -> left,
                        LinkedHashMap::new));
    }

    /**
     * 小时数格式化成两位字符串。
     *
     * <p>只用于页面格子。{@code HALF_UP} 与计算器一致——这里如果用了默认的
     * {@code HALF_EVEN}，6.085 会变成 6.08 而汇总里是 6.09，页面和脚对不上账。
     */
    private String formatHours(BigDecimal hours) {
        BigDecimal value = hours == null ? BigDecimal.ZERO : hours;
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

}