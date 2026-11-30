package cn.foray.oa.module.attendance.business;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 一周考勤的结算结论（纯函数输出）。
 *
 * <p>这一份结论同时服务三种读法，所以把中间量都留下：
 * <ul>
 *   <li>本人周视图：{@link #totalHours()}、{@link #ok()}、{@link #dayRows()} 直接渲染；</li>
 *   <li>周结算 Job：{@link #totalHours()} 写 {@code foray_attendance_week.hours} 的<b>绝对值</b>，
 *       {@link #anomalyCount()} 写异常数，{@link #onLeave()} 写请假周标记——不做
 *       {@code total = total + delta}，这正是旧系统「三条时序错账」的根因；</li>
 *   <li>组长按组查看：{@link #lastWeekHours()} 用来对照上周。</li>
 * </ul>
 *
 * @param weekStart     周一日期（Asia/Shanghai）
 * @param weekEnd       周日日期（含）
 * @param totalHours    本周有效时长，四位小数
 * @param weekBase      周初时长快照（已结算过的部分）
 * @param threshold     达标阈值，固定 30 小时
 * @param ok            是否达标：{@code totalHours > 30} 且不是整周请假
 * @param onLeave       是否整周请假（周五天以上全请假）
 * @param leaveDays     本周已请假的天数（0~7）
 * @param anomalyCount  异常天数（缺签到 / 缺签退 / 时刻倒挂的日期数）
 * @param dayRows       逐日明细，顺序为周一 → 周日，含没有打卡的日期（hours=0）
 * @param dayHours      逐日时长，便于 {@code calcWeek(hours[] ...)} 形态对拍
 * @param lastWeekHours 上周时长（由调用方传入，便于上周/本周对照展示）
 */
public record ForayAttendanceWeekSummary(LocalDate weekStart,
                                         LocalDate weekEnd,
                                         BigDecimal totalHours,
                                         BigDecimal weekBase,
                                         BigDecimal threshold,
                                         boolean ok,
                                         boolean onLeave,
                                         int leaveDays,
                                         int anomalyCount,
                                         List<ForayAttendanceDayRow> dayRows,
                                         List<BigDecimal> dayHours,
                                         BigDecimal lastWeekHours) {

    /**
     * 压缩构造：统一成不可变副本 + 补空值，让下游不必再判空。
     */
    public ForayAttendanceWeekSummary {
        totalHours = totalHours == null ? BigDecimal.ZERO : totalHours;
        weekBase = weekBase == null ? BigDecimal.ZERO : weekBase;
        threshold = threshold == null ? ForayAttendanceCalculator.THRESHOLD_HOURS : threshold;
        dayRows = dayRows == null ? List.of() : List.copyOf(dayRows);
        dayHours = dayHours == null ? List.of() : List.copyOf(dayHours);
        lastWeekHours = lastWeekHours == null ? BigDecimal.ZERO : lastWeekHours;
    }

    /**
     * 本周去掉周初已结算部分后的增量，等价于旧门户的 {@code week_hours = hours - week_base}。
     */
    public BigDecimal weekHours() {
        return totalHours.subtract(weekBase);
    }

    /**
     * 逐日明细按业务日期索引，供「哪天异常」这类查询直接取。
     */
    public Map<LocalDate, ForayAttendanceDayRow> byDay() {
        return dayRows.stream().collect(java.util.stream.Collectors.toMap(
                ForayAttendanceDayRow::day, row -> row, (left, right) -> right,
                java.util.LinkedHashMap::new));
    }
}