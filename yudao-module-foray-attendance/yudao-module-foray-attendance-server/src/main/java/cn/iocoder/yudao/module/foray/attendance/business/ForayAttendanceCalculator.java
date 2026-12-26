package cn.iocoder.yudao.module.foray.attendance.business;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 考勤周结算的纯函数实现：输入打卡与请假，输出一周的结算结论。
 *
 * <p>为什么要有这个类：旧 OA 的周时长是靠「读取当前值 → 加增量 → 写回」维护的，
 * 三条作业（换周、补录、请假日结）各自写一次，时序一乱就把总账算错，而且错账无法复现。
 * 这里把口径收敛成一个不带任何 IO 的函数——同样的打卡与请假，永远得到同样的结论；
 * 落库只写<b>绝对值</b>并以追加式版本留痕，重启、重复触发、乱序补录都只会把同一个答案再算一遍。
 *
 * <p>口径来源：{@code plan.md} §2 与 §6.3、{@code 阶段 0 字段对照} §2.5、
 * {@code .dsh-tmp/attendance-spec.md} §5。
 * <ul>
 *   <li>考勤周 = 北京时间（Asia/Shanghai）周一 00:00 到周日 24:00；</li>
 *   <li>本周时长<b>达到</b>周要求即达标（{@code >=}，恰好等于算达标；规则种子 30 小时 = 1800 分钟）；</li>
 *   <li>整周请假（七天全请假）不参与达标判定，一周记为达标（请假不算缺勤）；</li>
 *   <li>严格口径：签到签退必须成对才计时长，只来一端当天记 0 并计异常，不许手工补时长；</li>
 *   <li>跨日加班按<b>日期分界</b>切分到两天，不把整段算给签到那一天。</li>
 * </ul>
 *
 * <p><b>阈值不硬编码</b>：真正参与判定的阈值来自规则表
 * {@code foray_attendance_rule.required_minutes_per_week}，由调用方作为参数传入；
 * {@link #DEFAULT_REQUIRED_MINUTES} 只在规则表整行缺失时兜底（服务层会打 warn）。
 */
public final class ForayAttendanceCalculator {

    /**
     * 兜底用的周要求（分钟）：每周 30 小时。规则表有值时必须用规则表的值，这里只在无规则行时使用。
     */
    public static final int DEFAULT_REQUIRED_MINUTES = 30 * 60;

    /**
     * 兜底周要求（小时），等价 {@link #DEFAULT_REQUIRED_MINUTES}，仅用于展示。
     *
     * @deprecated 判定一律走参数化的分钟阈值（{@link #DEFAULT_REQUIRED_MINUTES} 或规则表），
     * 保留此常量只为旧调用方可编译；新代码不要用它做判定。
     */
    @Deprecated
    public static final BigDecimal THRESHOLD_HOURS = hoursOf(DEFAULT_REQUIRED_MINUTES);

    /** 时长保留的小数位，与 {@code foray_attendance_weekly_summary.worked_hours decimal(10,4)} 对齐。 */
    public static final int HOURS_DIGITS = 4;

    /** 业务时区标识。用 {@link ZoneId} 而不硬编码 +08:00，避免将来换时区时改一堆常量。 */
    public static final String ZONE_ID = "Asia/Shanghai";

    /** 业务时区。 */
    public static final ZoneId ZONE = ZoneId.of(ZONE_ID);

    /** 一周的天数。 */
    public static final int WEEK_DAYS = 7;

    /**
     * 配对窗口向前多取的天数。
     *
     * <p>跨周会话是真实存在的：上周日 23:30 签到、本周一 03:30 签退。只取「本周一 00:00 起」的打卡，
     * 那条签到就不在入参里，本周一的签退会被当成游离签退，本周凭空少算几小时。
     * 取 2 天：周日（最远一日）签到的会话再跨一天也能被接住，多取的一行只是浪费一次索引扫描。
     */
    public static final int PAIR_LOOKBACK_DAYS = 2;

    /** 每小时分钟数。 */
    public static final int MINUTES_PER_HOUR = 60;

    /** 每小时秒数，切分时统一换算成秒再除 3600，避免逐分钟累加的误差。 */
    public static final BigDecimal SECONDS_PER_HOUR = new BigDecimal(3600);

    /** 一天的秒数，用于按日期分界切段。 */
    private static final long SECONDS_PER_DAY = 86400L;

    private ForayAttendanceCalculator() {
        // 纯函数类，不提供实例
    }

    // ==================== 周与日历 ====================

    /**
     * 取某个日期所在考勤周的周一。
     *
     * <p>{@link DayOfWeek} 已经把周一记为 1、周日记为 7，所以「减去 (dow - 1) 天」即可；
     * 旧门户把周日当第 0 天，迁移时不要照抄那套偏移。
     */
    public static LocalDate weekStartOf(LocalDate day) {
        if (day == null) {
            throw new IllegalArgumentException("日期不能为空");
        }
        return day.minusDays(day.getDayOfWeek().getValue() - 1L);
    }

    /**
     * 把一个时刻归一到北京时间，再取「墙上时间」（不含时区），供按日切分与配对使用。
     */
    public static LocalDateTime toBusinessTime(Instant instant) {
        if (instant == null) {
            throw new IllegalArgumentException("时刻不能为空");
        }
        return LocalDateTime.ofInstant(instant, ZONE);
    }

    /** 本周起点的 00:00（含）。 */
    public static LocalDateTime weekBegin(LocalDate weekStart) {
        return weekStartOf(weekStart).atStartOfDay();
    }

    /**
     * 配对窗口的起点：本周一 00:00 再往前 {@link #PAIR_LOOKBACK_DAYS} 天。
     *
     * <p>查询打卡、以及把它们交给 {@link #pairPunches} 时都必须用这个边界，两处不一致就会出现
     * 「查到了却配对时被过滤掉」的静默少算。
     */
    public static LocalDateTime pairWindowBegin(LocalDate weekStart) {
        return weekBegin(weekStart).minusDays(PAIR_LOOKBACK_DAYS);
    }

    /** 下周一 00:00（不含）。 */
    public static LocalDateTime weekEndExclusive(LocalDate weekStart) {
        return weekStartOf(weekStart).plusDays(WEEK_DAYS).atStartOfDay();
    }

    /** 本周日 23:59:59.999999999（含），便于页面展示。 */
    public static LocalDateTime weekEndInclusive(LocalDate weekStart) {
        return weekStartOf(weekStart).plusDays(WEEK_DAYS - 1L).atTime(LocalTime.MAX);
    }

    /** 上一周的周一。 */
    public static LocalDate lastWeekStart(LocalDate today) {
        return weekStartOf(today).minusDays(WEEK_DAYS);
    }

    /** 某天的星期值（1=周一 … 7=周日）。 */
    public static int weekdayOf(LocalDate day) {
        return day.getDayOfWeek().getValue();
    }

    /** 相差天数，便于结算 Job 判断「已经过了几个考勤周」。 */
    public static long daysBetween(LocalDate from, LocalDate to) {
        return ChronoUnit.DAYS.between(from, to);
    }

    // ==================== 打卡配对 ====================

    /**
     * 把一周内的打卡事件配对成会话：按时间升序，相邻的 CHECK_IN 后第一条 CHECK_OUT 组成一段。
     *
     * <p>规则（{@code attendance-spec.md} §5.1）：
     * <ul>
     *   <li>重复 CHECK_IN 保留最早一条，后一条直接丢弃（不另起会话、不记异常）；</li>
     *   <li>游离 CHECK_OUT（前面没有待配对的 CHECK_IN）计异常：当天留一条未闭合的 0 时长会话；</li>
     *   <li>只落在 {@code [fromExclusive, toExclusive)} 内的签到参与配对，跨周部分不算这一周；</li>
     *   <li>同一时刻的多条事件按 id 排序，保证结果与输入顺序无关（可复现）。</li>
     * </ul>
     *
     * @param punches       打卡事件（可乱序；null 元素忽略）
     * @param fromExclusive 范围起点（含），用周一 00:00
     * @param toExclusive   范围终点（不含），用下周一 00:00
     * @return 会话列表，按签到时刻升序
     */
    public static List<ForayAttendancePunchRow> pairPunches(List<ForayAttendancePunchEvent> punches,
                                                            LocalDateTime fromExclusive,
                                                            LocalDateTime toExclusive) {
        if (fromExclusive == null || toExclusive == null) {
            throw new IllegalArgumentException("配对范围不能为空");
        }
        List<ForayAttendancePunchEvent> scoped = new ArrayList<>();
        if (punches != null) {
            for (ForayAttendancePunchEvent event : punches) {
                if (event != null
                        && !event.time().isBefore(fromExclusive) && event.time().isBefore(toExclusive)) {
                    scoped.add(event);
                }
            }
        }
        return pairEvents(scoped);
    }

    /**
     * 把一批打卡事件一次性配对成会话，<b>不按任何时间窗口裁剪</b>。
     *
     * <p>这是「先配对、再按自然日切分」的统一入口：跨周闭合的会话（例如周五 23:00 签到、周一 01:00 签退）
     * 必须先完整配对，才能把每一段真实时长切到它所属的自然日。按周裁剪后再配对会把跨周的签退丢掉，
     * 造成该周少计、下一周把签退当成游离签退。
     *
     * <p>事件可乱序；null 元素忽略；重复签到保留最早一条；游离签退与未闭合的签到仍按原规则产出异常行。
     *
     * @param punches 参与配对的全部打卡事件（含周界外的边界打卡）
     * @return 会话列表，按签到时刻升序
     */
    public static List<ForayAttendancePunchRow> pairAll(List<ForayAttendancePunchEvent> punches) {
        List<ForayAttendancePunchEvent> events = new ArrayList<>();
        if (punches != null) {
            for (ForayAttendancePunchEvent event : punches) {
                if (event != null) {
                    events.add(event);
                }
            }
        }
        return pairEvents(events);
    }

    private static List<ForayAttendancePunchRow> pairEvents(List<ForayAttendancePunchEvent> events) {
        List<ForayAttendancePunchEvent> sorted = new ArrayList<>(events);
        sorted.sort(Comparator.comparing(ForayAttendancePunchEvent::time)
                .thenComparing(event -> Objects.requireNonNullElse(event.id(), 0L)));

        List<ForayAttendancePunchRow> rows = new ArrayList<>();
        LocalDateTime pendingIn = null;
        for (ForayAttendancePunchEvent event : sorted) {
            if (event.isCheckIn()) {
                // 重复签到保留最早一条；未闭合的签到继续等待签退
                if (pendingIn == null) {
                    pendingIn = event.time();
                }
                continue;
            }
            // CHECK_OUT
            if (pendingIn == null) {
                // 游离签退：直接在它自己的日期挂一条 0 时长、未闭合的行，那天从而被计为异常。
                // 刻意不伪造 00:00 这种整点：伪造出来的时刻会改变“当天最早签到”，页面上的回显就是假的。
                rows.add(new ForayAttendancePunchRow(null, event.time()));
                continue;
            }
            rows.add(new ForayAttendancePunchRow(pendingIn, event.time()));
            pendingIn = null;
        }
        if (pendingIn != null) {
            // 整周最后一个签到没有签退：当天出 0 时长、计异常
            rows.add(new ForayAttendancePunchRow(pendingIn, null));
        }
        rows.sort(Comparator.comparing(ForayAttendancePunchRow::anchorDay)
                .thenComparing(row -> row.checkInAt() == null ? row.checkOutAt() : row.checkInAt()));
        return rows;
    }

    // ==================== 按日切分 ====================

    /**
     * 把一段会话按北京时间日期分界切分成若干「日期 → 秒数」。
     *
     * <p>未闭合的会话（没签退）不计时长——严格口径下，缺签退的那一段不能靠猜补齐。
     * 签退早于签到视为无效段，同样不计。
     *
     * @return 有序 Map：日期 → 该日分到的秒数（原始值，尚未四舍五入）
     */
    public static Map<LocalDate, Long> splitByDay(ForayAttendancePunchRow punch) {
        Map<LocalDate, Long> result = new LinkedHashMap<>();
        if (punch == null || !punch.isValidSession()) {
            // 未闭合、游离签退（没有签到）、倒挂 / 零长，都不计时长：这些段不能靠猜补齐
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

    // ==================== 逐日明细 ====================

    /**
     * 逐日明细：把一周内的所有会话切分、合并到 7 天里。
     *
     * <p>返回的一定是 7 行（周一 → 周日），没有打卡的日期也占一行且 hours=0，
     * 这样页面不用自己补格子，异常统计也不会漏掉「整天没打卡」。
     *
     * @param punches     一周内的打卡会话（可以乱序，函数内部排序）
     * @param weekStart   周一日期（非周一会被归一化）
     * @param onLeaveWeek 整周是否请假；整周请假时不再统计异常（人本来就不在）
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
        sorted.sort(Comparator.comparing(ForayAttendancePunchRow::anchorDay)
                .thenComparing(punch -> punch.checkInAt() == null ? punch.checkOutAt() : punch.checkInAt()));

        for (ForayAttendancePunchRow punch : sorted) {
            LocalDate inDay = punch.anchorDay();
            Map<LocalDate, Long> parts = splitByDay(punch);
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
            if (inDay.isBefore(start) || inDay.isAfter(end)) {
                continue;
            }
            if (punch.checkInAt() != null) {
                firstIn.merge(inDay, punch.checkInAt(), (left, right) -> left.isBefore(right) ? left : right);
            }
            if (punch.isValidSession()) {
                closed.merge(inDay, 1, Integer::sum);
                LocalDate outDay = punch.checkOutAt().toLocalDate();
                if (!outDay.isBefore(start) && !outDay.isAfter(end)) {
                    lastOut.merge(outDay, punch.checkOutAt(), (left, right) -> left.isAfter(right) ? left : right);
                }
            } else if (!punch.isClosed()) {
                // 只签到没签退：这天算异常（缺的那一端没人能替用户补）
                open.merge(inDay, 1, Integer::sum);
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
            rows.add(new ForayAttendanceDayRow(day, hours(totalSeconds), spans, closed.getOrDefault(day, 0),
                    openCount, firstIn.get(day), lastOut.get(day)));
        }
        return rows;
    }

    // ==================== 按日期范围筛选会话 ====================

    /**
     * 选出与日期范围 {@code [fromDateInclusive, toDateExclusive)} 有交集的会话。
     *
     * <p>判定的是「会话按自然日切分后是否落在这个范围」：跨日会话即使签到在范围之前，
     * 只要有一天切在范围内就会被选中；未闭合 / 游离签退 / 倒挂等异常行按其锚定日期判断，
     * 保证逐日视图仍能看到落在当天的异常事实。
     *
     * @param sessions        已配对的会话（可乱序）
     * @param fromDateInclusive 起始日期（含）
     * @param toDateExclusive   结束日期（不含）
     * @return 命中的会话（保持入参顺序）
     */
    public static List<ForayAttendancePunchRow> sessionsTouching(List<ForayAttendancePunchRow> sessions,
                                                                 LocalDate fromDateInclusive,
                                                                 LocalDate toDateExclusive) {
        if (fromDateInclusive == null || toDateExclusive == null) {
            throw new IllegalArgumentException("筛选范围不能为空");
        }
        List<ForayAttendancePunchRow> result = new ArrayList<>();
        if (sessions == null) {
            return result;
        }
        for (ForayAttendancePunchRow session : sessions) {
            if (session == null) {
                continue;
            }
            if (!session.isValidSession()) {
                LocalDate anchor = session.anchorDay();
                if (!anchor.isBefore(fromDateInclusive) && anchor.isBefore(toDateExclusive)) {
                    result.add(session);
                }
                continue;
            }
            for (LocalDate day : splitByDay(session).keySet()) {
                if (!day.isBefore(fromDateInclusive) && day.isBefore(toDateExclusive)) {
                    result.add(session);
                    break;
                }
            }
        }
        result.sort(Comparator.comparing(ForayAttendancePunchRow::anchorDay)
                .thenComparing(row -> row.checkInAt() == null ? row.checkOutAt() : row.checkInAt())
                .thenComparing(row -> row.checkOutAt() == null ? row.checkInAt() : row.checkOutAt()));
        return result;
    }

    // ==================== 周结算主函数 ====================

    /**
     * 周结算主函数：阈值由调用方传入（规则表来源），这是生产路径唯一的入口。
     *
     * @param punches         一周内的打卡会话
     * @param leaveDays       本周请假的日期（可乱序、可重复；函数内部去重后再判断是否整周）
     * @param weekStart       考勤周的周一日期（传非周一的日期会被归一化到该周周一）
     * @param requiredMinutes 周要求分钟数（规则表 {@code required_minutes_per_week}）
     * @param weekBase        周初时长快照；旧门户里 {@code week_hours = hours - week_base}
     * @param lastWeekHours   上周时长，仅用于对照展示，不参与达标判定
     */
    public static ForayAttendanceWeekSummary calcWeek(List<ForayAttendancePunchRow> punches,
                                                      List<LocalDate> leaveDays,
                                                      LocalDate weekStart,
                                                      int requiredMinutes,
                                                      BigDecimal weekBase,
                                                      BigDecimal lastWeekHours) {
        LocalDate start = weekStartOf(weekStart);
        LocalDate end = start.plusDays(WEEK_DAYS - 1L);
        Set<LocalDate> leave = normalizeLeaveDays(leaveDays, start, end);
        boolean onLeave = leave.size() >= WEEK_DAYS;
        List<ForayAttendanceDayRow> rows = dayRows(punches, start, onLeave);

        BigDecimal total = BigDecimal.ZERO;
        long totalSeconds = 0L;
        List<BigDecimal> dayHours = new ArrayList<>(WEEK_DAYS);
        int anomalies = 0;
        for (ForayAttendanceDayRow row : rows) {
            total = total.add(row.hours());
            totalSeconds += secondsOf(row);
            dayHours.add(row.hours());
            // 请假的那天不计异常：人本来就不在
            if (row.isAbnormal() && !leave.contains(row.day())) {
                anomalies++;
            }
        }
        total = round(total);
        // 分钟数由「原始秒数」一次换算，而不是从已经四位小数化的小时再反推：
        // 反推会把 30h00m59s 这种真实工时算成 1800 分钟，边界上得出与事实相反的达标结论。
        int totalMinutes = minutesOfSeconds(totalSeconds);
        BigDecimal threshold = hoursOf(requiredMinutes);
        // 达标判定：整周请假不参与判定（记为达标）；否则达到周要求即达标（>=，恰好等于算达标）。
        // 口径从 > 改成 >= 是因为阈值会按人漂移（档位 + 请假折算）：阈值算出来就是「本周该干的活」，
        // 干满了 1800 分钟却说没达标，用户无法理解，也让折算后的非整数阈值产生系统性偏差。
        boolean ok = onLeave || totalMinutes >= requiredMinutes;
        return new ForayAttendanceWeekSummary(start, end, total, totalMinutes, round(weekBase), requiredMinutes,
                threshold, ok, onLeave, leave.size(), anomalies, rows, dayHours, round(lastWeekHours));
    }

    /**
     * 便捷形态：阈值用兜底 {@link #DEFAULT_REQUIRED_MINUTES}、周初快照与上周时长都按 0 处理。
     *
     * <p>仅用于跨日切分、整周请假、边界对拍等不需要数据库的测试与离线校验；
     * 生产路径必须走带 {@code requiredMinutes} 的重载。
     */
    public static ForayAttendanceWeekSummary calcWeek(List<ForayAttendancePunchRow> punches,
                                                      List<LocalDate> leaveDays,
                                                      LocalDate weekStart) {
        return calcWeek(punches, leaveDays, weekStart, DEFAULT_REQUIRED_MINUTES, BigDecimal.ZERO, BigDecimal.ZERO);
    }

    // ==================== 追溯指纹 ====================

    /**
     * 参与计算的打卡集合指纹：对「会话（签到, 签退）+ 请假日期」排序后做 sha256，返回 64 位小写 hex。
     *
     * <p>用途是周结算追加版本的幂等判据：指纹与规则都未变 → 不新增版本；
     * 任一打卡被更正 / 新增 / 作废，或请假变化，指纹立刻不同，就追加一个新版本（旧版本保留）。
     *
     * @param punches   参与计算的会话（顺序无关）
     * @param leaveDays 参与计算的请假日期（顺序无关、可重复）
     */
    public static String fingerprint(List<ForayAttendancePunchRow> punches, List<LocalDate> leaveDays) {
        List<String> lines = new ArrayList<>();
        if (punches != null) {
            for (ForayAttendancePunchRow punch : punches) {
                if (punch == null) {
                    continue;
                }
                lines.add("P|" + punch.checkInAt() + "|" + (punch.isClosed() ? punch.checkOutAt() : ""));
            }
        }
        lines.sort(Comparator.naturalOrder());
        Set<LocalDate> leaves = new HashSet<>();
        if (leaveDays != null) {
            for (LocalDate day : leaveDays) {
                if (day != null) {
                    leaves.add(day);
                }
            }
        }
        List<String> leaveLines = new ArrayList<>(leaves.size());
        for (LocalDate day : leaves) {
            leaveLines.add("L|" + day);
        }
        leaveLines.sort(Comparator.naturalOrder());
        lines.addAll(leaveLines);
        return sha256Hex(String.join("\n", lines));
    }

    /**
     * SHA-256 十六进制摘要（小写 64 位）。
     */
    public static String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest((text == null ? "" : text)
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder(bytes.length * 2);
            for (byte value : bytes) {
                builder.append(Character.forDigit((value >> 4) & 0xF, 16))
                        .append(Character.forDigit(value & 0xF, 16));
            }
            return builder.toString();
        } catch (NoSuchAlgorithmException ex) {
            // JDK 必带 SHA-256，走到这里说明运行环境异常，没必要给调用方准备 fallback
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }

    // ==================== 数值换算 ====================

    /**
     * 一天的时长（秒）：由切分后的每一段相加得到，不经四位小数的中间舍入。
     */
    public static long secondsOf(ForayAttendanceDayRow row) {
        if (row == null || row.spans() == null || row.spans().isEmpty()) {
            return 0L;
        }
        long total = 0L;
        for (BigDecimal span : row.spans()) {
            if (span != null) {
                total += span.multiply(SECONDS_PER_HOUR).setScale(0, RoundingMode.HALF_UP).longValue();
            }
        }
        return total;
    }

    /**
     * 秒 → 分钟，向下取整（不足一分钟不计）。
     *
     * <p>取整方向是保守的：1810 分钟只会算成 1810，不会被凑成 1811 去跨过 {@code >=} 的线。
     * 与「达到即达标」的口径配合时，向下取整只会让人少达标、不会让人多达标。
     */
    public static int minutesOfSeconds(long seconds) {
        return (int) (seconds / 60L);
    }

    /**
     * 分钟 → 小时，保留 {@link #HOURS_DIGITS} 位小数。
     */
    public static BigDecimal minutesToHours(int minutes) {
        return new BigDecimal(minutes).divide(new BigDecimal(MINUTES_PER_HOUR), HOURS_DIGITS, RoundingMode.HALF_UP);
    }

    /**
     * 分钟 → 小时，语义别名（与 {@code hoursOf} 一致，保留是为了旧调用处可读）。
     */
    public static BigDecimal hoursOf(int minutes) {
        return minutesToHours(minutes);
    }

    /**
     * 秒 → 小时，保留 {@link #HOURS_DIGITS} 位小数（四舍五入一次，中间不截断）。
     */
    public static BigDecimal hours(long seconds) {
        return round(BigDecimal.valueOf(seconds)
                .divide(SECONDS_PER_HOUR, HOURS_DIGITS + 3, RoundingMode.HALF_UP));
    }

    /**
     * 统一四舍五入到 {@link #HOURS_DIGITS} 位，空值按 0。
     */
    public static BigDecimal round(BigDecimal value) {
        if (value == null) {
            return BigDecimal.ZERO.setScale(HOURS_DIGITS);
        }
        return value.setScale(HOURS_DIGITS, RoundingMode.HALF_UP);
    }

    /** 一天的秒数，供作业判断「上周是否已完整结束」。 */
    public static long secondsPerDay() {
        return SECONDS_PER_DAY;
    }

    private static Set<LocalDate> normalizeLeaveDays(List<LocalDate> leaveDays, LocalDate start, LocalDate end) {
        Set<LocalDate> leave = new HashSet<>();
        if (leaveDays != null) {
            for (LocalDate day : leaveDays) {
                if (day != null && !day.isBefore(start) && !day.isAfter(end)) {
                    leave.add(day);
                }
            }
        }
        return leave;
    }
}