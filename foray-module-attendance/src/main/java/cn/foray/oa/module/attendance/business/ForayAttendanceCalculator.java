package cn.foray.oa.module.attendance.business;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 考勤周结算的纯函数实现：输入打卡与请假，输出一周的结算结论。
 *
 * <p>为什么要有这个类：旧 OA 的周时长是靠「读取当前值 → 加增量 → 写回」维护的，
 * 三条作业（换周、补录、请假日结）各自写一次，时序一乱就把总账算错，而且错账无法复现。
 * 这里把口径收敛成一个不带任何 IO 的函数——同样的打卡与请假，永远得到同样的结论；
 * 落库只写<b>绝对值</b>并配乐观锁，重启、重复触发、乱序补录都只会把同一个答案再算一遍。
 *
 * <p>口径来源：{@code plan.md} §2 与 §6.3、{@code docs/stage0-field-mapping.md} §2.5。
 * <ul>
 *   <li>考勤周 = 北京时间（Asia/Shanghai）周一 00:00 到周日 24:00；</li>
 *   <li>本周时长 <b>大于</b> 30 小时才算达标，<b>恰好 30 小时不算</b>；</li>
 *   <li>整周请假（七天全请假）不参与达标判定，一周记为达标（请假不算缺勤）；</li>
 *   <li>严格口径：签到签退必须成对才计时长，只来一端当天记 0 并计异常，不许手工补时长；</li>
 *   <li>跨日加班按<b>日期分界</b>切分到两天，不把整段算给签到那一天。</li>
 * </ul>
 */
public final class ForayAttendanceCalculator {

    /** 达标阈值（小时）：本周时长必须大于它才算达标。 */
    public static final BigDecimal THRESHOLD_HOURS = new BigDecimal("30");

    /** 时长保留的小数位，与 {@code foray_attendance_week.hours decimal(10,4)} 对齐。 */
    public static final int HOURS_DIGITS = 4;

    /** 业务时区标识。用 {@code ZoneId} 而不硬编码 +08:00，避免将来换时区时改一堆常量。 */
    public static final String ZONE_ID = "Asia/Shanghai";

    /** 一周的天数。 */
    public static final int WEEK_DAYS = 7;

    /** 每小时秒数，切分时统一换算成秒再除 3600，避免逐分钟累加的误差。 */
    private static final BigDecimal SECONDS_PER_HOUR = new BigDecimal(3600);

    /** 一天的秒数，用于按日期分界切段。 */
    private static final long SECONDS_PER_DAY = 86400L;

    private ForayAttendanceCalculator() {
        // 纯函数类，不提供实例
    }

    /**
     * 取某个时刻所在考勤周的周一。
     *
     * <p>{@link LocalDate#with(java.time.DayOfWeek)} 会把周日当成一周的第七天，
     * 所以这里用「距离本周一的偏移」反算，周日（7）减 1 得周一，语义与旧门户一致。
     */
    public static LocalDate weekStartOf(LocalDate day) {
        if (day == null) {
            throw new IllegalArgumentException("日期不能为空");
        }
        return day.minusDays(day.getDayOfWeek().getValue() - 1L);
    }

    /**
     * 把一段会话按北京时间日期分界切分成若干「日期 → 分钟数」。
     *
     * <p>未闭合的会话（没签退）不计时长——严格口径下，缺签退的那一段不能靠猜补齐。
     * 签退早于签到视为无效段，同样不计。
     *
     * @return 有序 Map：日期 → 该日分到的秒数（原始值，尚未四舍五入）
     */
    public static Map<LocalDate, Long> splitByDay(ForayAttendancePunchRow punch) {
        Map<LocalDate, Long> result = new LinkedHashMap<>();
        if (punch == null || !punch.isClosed()) {
            return result;
        }
        LocalDateTime from = punch.checkInAt();
        LocalDateTime to = punch.checkOutAt();
        if (!to.isAfter(from)) {
            return result;
        }
        LocalDateTime cursor = from;
        while (cursor.isBefore(to)) {
            LocalDate day = cursor.toLocalDate();
            LocalDateTime dayEnd = day.plusDays(1).atStartOfDay();
            LocalDateTime end = to.isBefore(dayEnd) ? to : dayEnd;
            long seconds = Duration.between(cursor, end).getSeconds();
            if (seconds > 0) {
                result.merge(day, seconds, Long::sum);
            }
            cursor = end;
        }
        return result;
    }

    /**
     * 逐日明细：把一周内的所有会话切分、合并到 7 天里。
     *
     * <p>返回的一定是 7 行（周一 → 周日），没有打卡的日期也占一行且 hours=0，
     * 这样页面不用自己补格子，异常统计也不会漏掉「整天没打卡」。
     *
     * @param punches        一周内的打卡会话（可以乱序，函数内部排序）
     * @param weekStart      周一日期
     * @param onLeaveWeek    整周是否请假；整周请假时不再统计异常（人本来就不在）
     */
    public static List<ForayAttendanceDayRow> dayRows(List<ForayAttendancePunchRow> punches,
                                                      LocalDate weekStart,
                                                      boolean onLeaveWeek) {
        LocalDate start = weekStartOf(weekStart);
        LocalDate end = start.plusDays(WEEK_DAYS - 1L);
        Map<LocalDate, List<Long>> spanSeconds = new LinkedHashMap<>();
        Map<LocalDate, Integer> closed = new LinkedHashMap<>();
        Map<LocalDate, Integer> open = new LinkedHashMap<>();
        Map<LocalDate, LocalDateTime> firstIn = new LinkedHashMap<>();
        Map<LocalDate, LocalDateTime> lastOut = new LinkedHashMap<>();

        List<ForayAttendancePunchRow> sorted = new ArrayList<>();
        if (punches != null) {
            for (ForayAttendancePunchRow punch : punches) {
                if (punch != null) {
                    sorted.add(punch);
                }
            }
        }
        sorted.sort(Comparator.comparing(ForayAttendancePunchRow::checkInAt));

        for (ForayAttendancePunchRow punch : sorted) {
            LocalDate inDay = punch.checkInAt().toLocalDate();
            Map<LocalDate, Long> parts = splitByDay(punch);
            // 签到日落在本周内才算这一周的打卡；跨日部分若已越过周日 24:00 由 splitByDay 归到下周日期，这里过滤掉
            if (!parts.isEmpty()) {
                parts.forEach((day, seconds) -> {
                    if (!day.isBefore(start) && !day.isAfter(end)) {
                        spanSeconds.computeIfAbsent(day, key -> new ArrayList<>()).add(seconds);
                    }
                });
            } else if (!inDay.isBefore(start) && !inDay.isAfter(end)) {
                // 只有签到没有签退：该日仍要出一行，计 0 并记异常
                spanSeconds.computeIfAbsent(inDay, key -> new ArrayList<>());
            }
            if (!inDay.isBefore(start) && !inDay.isAfter(end)) {
                firstIn.merge(inDay, punch.checkInAt(), (left, right) -> left.isBefore(right) ? left : right);
                if (punch.isClosed()) {
                    if (punch.checkOutAt().isAfter(punch.checkInAt())) {
                        closed.merge(inDay, 1, Integer::sum);
                        LocalDate outDay = punch.checkOutAt().toLocalDate();
                        if (!outDay.isBefore(start) && !outDay.isAfter(end)) {
                            lastOut.merge(outDay, punch.checkOutAt(), (left, right) -> left.isAfter(right) ? left : right);
                        }
                    }
                } else {
                    open.merge(inDay, 1, Integer::sum);
                }
            }
        }

        List<ForayAttendanceDayRow> rows = new ArrayList<>(WEEK_DAYS);
        for (int i = 0; i < WEEK_DAYS; i++) {
            LocalDate day = start.plusDays(i);
            List<Long> seconds = spanSeconds.getOrDefault(day, List.of());
            List<BigDecimal> spans = new ArrayList<>(seconds.size());
            long totalSeconds = 0L;
            for (Long value : seconds) {
                totalSeconds += value == null ? 0L : value;
                spans.add(hours(value));
            }
            int openCount = onLeaveWeek ? 0 : open.getOrDefault(day, 0);
            int closedCount = closed.getOrDefault(day, 0);
            rows.add(new ForayAttendanceDayRow(day, hours(totalSeconds), spans, closedCount, openCount,
                    firstIn.get(day), lastOut.get(day)));
        }
        return rows;
    }

    /**
     * 周结算主函数：{@code calcWeek(hours[], leaveDays[], weekStart) -> WeekSummary}。
     *
     * <p>plan.md §6.3 把这块定成「纯函数对拍」：不碰数据库、不读系统时钟，
     * 同样的输入永远同一结论，测试里可以直接摆出边界用例（恰好 30 小时、整周请假、跨日加班）。
     *
     * @param punches         一周内的打卡会话
     * @param leaveDays       本周请假的日期（可乱序、可重复，函数内部去重后再判断是否整周）
     * @param weekStart       考勤周的周一日期（传非周一的日期会被归一化到该周周一）
     * @param weekBase        周初时长快照；旧门户里 {@code week_hours = hours - week_base}
     * @param lastWeekHours   上周时长，仅用于对照展示，不参与达标判定
     */
    public static ForayAttendanceWeekSummary calcWeek(List<ForayAttendancePunchRow> punches,
                                                      List<LocalDate> leaveDays,
                                                      LocalDate weekStart,
                                                      BigDecimal weekBase,
                                                      BigDecimal lastWeekHours) {
        LocalDate start = weekStartOf(weekStart);
        LocalDate end = start.plusDays(WEEK_DAYS - 1L);
        Set<LocalDate> leave = new HashSet<>();
        if (leaveDays != null) {
            for (LocalDate day : leaveDays) {
                if (day != null && !day.isBefore(start) && !day.isAfter(end)) {
                    leave.add(day);
                }
            }
        }
        boolean onLeave = leave.size() >= WEEK_DAYS;
        List<ForayAttendanceDayRow> rows = dayRows(punches, start, onLeave);

        BigDecimal total = BigDecimal.ZERO;
        List<BigDecimal> dayHours = new ArrayList<>(WEEK_DAYS);
        int anomalies = 0;
        for (ForayAttendanceDayRow row : rows) {
            total = total.add(row.hours());
            dayHours.add(row.hours());
            if (row.isAbnormal() && !leave.contains(row.day())) {
                anomalies++;
            }
        }
        total = round(total);
        // 达标判定：整周请假不参与判定（记为达标）；否则必须严格大于 30 小时，恰好 30 不算
        boolean ok = onLeave || total.compareTo(THRESHOLD_HOURS) > 0;
        return new ForayAttendanceWeekSummary(start, end, total, round(weekBase), THRESHOLD_HOURS,
                ok, onLeave, leave.size(), anomalies, rows, dayHours, round(lastWeekHours));
    }

    /**
     * 两参数便捷形态，周初快照与上周时长都按 0 处理。
     */
    public static ForayAttendanceWeekSummary calcWeek(List<ForayAttendancePunchRow> punches,
                                                      List<LocalDate> leaveDays,
                                                      LocalDate weekStart) {
        return calcWeek(punches, leaveDays, weekStart, BigDecimal.ZERO, BigDecimal.ZERO);
    }

    /**
     * 秒 → 小时，保留 {@link #HOURS_DIGITS} 位小数（四舍五入一次，中间不截断）。
     */
    public static BigDecimal hours(long seconds) {
        return round(BigDecimal.valueOf(seconds).divide(SECONDS_PER_HOUR, HOURS_DIGITS + 3, java.math.RoundingMode.HALF_UP));
    }

    /**
     * 统一四舍五入到位数，空值按 0。
     */
    public static BigDecimal round(BigDecimal value) {
        if (value == null) {
            return BigDecimal.ZERO.setScale(HOURS_DIGITS);
        }
        return value.setScale(HOURS_DIGITS, java.math.RoundingMode.HALF_UP);
    }

    /**
     * 相差天数，便于结算 Job 判断「已经过了几个考勤周」。
     */
    public static long daysBetween(LocalDate from, LocalDate to) {
        return ChronoUnit.DAYS.between(from, to);
    }

    /**
     * 一天的秒数，供作业判断「上周是否已完整结束」。
     */
    public static long secondsPerDay() {
        return SECONDS_PER_DAY;
    }
}