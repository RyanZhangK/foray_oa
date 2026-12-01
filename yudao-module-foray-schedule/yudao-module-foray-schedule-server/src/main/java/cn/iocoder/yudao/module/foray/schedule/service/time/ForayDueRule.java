package cn.iocoder.yudao.module.foray.schedule.service.time;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * 截止时刻与 72 小时临期规则（纯函数，无 Spring、无数据库；旧 {@code ForayDueRule} 的移植）。
 *
 * <p>口径严格沿用旧门户 {@code app/portal/compute.py}：
 * <ul>
 *   <li>{@code DUE_SOON_HOURS = 72}；</li>
 *   <li>{@link #dueBoundary(LocalDate, LocalDateTime, ForayTimePrecisionEnum)}：
 *       <b>纯日期固定取「截止日次日 00:00（Asia/Shanghai）」</b>，
 *       精确时刻直接取时间戳本身——两精度都参与临期判定，区别只在边界怎么算；</li>
 *   <li>逾期 / 临期都<b>先要求日程仍正常</b>（{@code status = 正常}），
 *       已取消的日程没有截止概念。</li>
 * </ul>
 *
 * <p>把这些规则收在一处，是因为它们在 SQL（列表筛选）、Java（列表渲染）、前端（徽标）
 * 三处都要用，一处写歪就会出现「列表说临期、详情说正常」这种自相矛盾。
 *
 * <p>本类还被提醒外挂复用：{@code foray_schedule_reminder.trigger_time} 就是以
 * {@link #dueBoundary} 为锚点倒推出来的，时间精度一变提醒时刻必须跟着变。
 */
public final class ForayDueRule {

    /**
     * 临期阈值：距截止边界 72 小时以内算临期。
     */
    public static final long DUE_SOON_HOURS = 72L;

    private static final long MILLIS_PER_HOUR = 3_600_000L;

    /**
     * 业务时区固定为 Asia/Shanghai：战队的截止、考勤周、签到都在这个时区下判定，
     * 不能跟着服务器默认时区走（容器默认是 UTC，会整体差 8 小时）。
     */
    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private ForayDueRule() {
    }

    /**
     * 计算截止边界（epoch 毫秒）。
     *
     * @param dueDate   截止日期，纯日期精度时使用；可为 null
     * @param dueTime   截止时刻，精确时刻精度时使用；可为 null
     * @param precision 精度口径，null 按 {@link ForayTimePrecisionEnum#DEFAULT} 处理
     * @return 截止边界毫秒；没有任何截止信息时返回 {@code null}（日程没有截止，不参与逾期与临期）
     */
    public static Long dueBoundary(LocalDate dueDate, LocalDateTime dueTime,
                                   ForayTimePrecisionEnum precision) {
        ForayTimePrecisionEnum actual = ForayTimePrecisionEnum.of(
                precision == null ? null : precision.getValue());
        if (actual == ForayTimePrecisionEnum.DATE_ONLY) {
            return nextMidnightMillis(dueDate);
        }
        if (dueTime == null) {
            // 精确时刻精度但只填了日期：退化成纯日期边界，而不是把当天 00:00 当截止
            return nextMidnightMillis(dueDate);
        }
        return dueTime.atZone(ZONE).toInstant().toEpochMilli();
    }

    /**
     * 计算提醒触发时刻（epoch 毫秒）：截止边界往前推 {@code advanceMinutes} 分钟。
     *
     * <p>提醒锚点是截止边界而不是原始输入：纯日期的日程截止边界是次日 00:00，
     * 那么「提前 60 分钟提醒」就是截止日前一天 23:00，而不是截止日 00:00 的前一小时。
     *
     * @param boundary       截止边界，来自 {@link #dueBoundary}；null 表示没有截止，不生成提醒
     * @param advanceMinutes 提前分钟数，必须 &gt;= 0
     * @return 触发时刻毫秒；{@code boundary} 为 null 时返回 null
     */
    public static Long reminderTriggerTime(Long boundary, Integer advanceMinutes) {
        if (boundary == null) {
            return null;
        }
        long advance = advanceMinutes == null ? 0L : advanceMinutes;
        if (advance < 0) {
            throw new IllegalArgumentException("advanceMinutes 不能为负数：" + advanceMinutes);
        }
        return boundary - advance * 60_000L;
    }

    /**
     * 是否逾期：日程仍正常，且当前时刻已达或越过截止边界。
     *
     * <p>边界相等算逾期（{@code now >= boundary}），与旧门户一致。
     */
    public static boolean isOverdue(Integer status, Long boundary, long nowMillis) {
        if (!ForayScheduleStatusEnum.isEffective(status) || boundary == null) {
            return false;
        }
        return nowMillis >= boundary;
    }

    /**
     * 是否临期：日程仍正常，尚未逾期，且距截止边界不超过 72 小时。
     *
     * <p>与逾期互斥（{@code now < boundary} 是前置条件），因此不会出现同时打两个徽标的情况。
     */
    public static boolean isDueSoon(Integer status, Long boundary, long nowMillis) {
        if (!ForayScheduleStatusEnum.isEffective(status) || boundary == null) {
            return false;
        }
        if (nowMillis >= boundary) {
            return false;
        }
        return boundary - nowMillis <= DUE_SOON_HOURS * MILLIS_PER_HOUR;
    }

    /**
     * 便捷重载：直接把 {@link Instant} 交给判定。
     */
    public static boolean isOverdue(Integer status, Long boundary, Instant now) {
        return isOverdue(status, boundary, now.toEpochMilli());
    }

    /**
     * 便捷重载：直接把 {@link Instant} 交给判定。
     */
    public static boolean isDueSoon(Integer status, Long boundary, Instant now) {
        return isDueSoon(status, boundary, now.toEpochMilli());
    }

    private static Long nextMidnightMillis(LocalDate dueDate) {
        if (dueDate == null) {
            return null;
        }
        // 纯日期：这一天结束前都算没到期，边界取次日零点
        return dueDate.plusDays(1).atStartOfDay(ZONE).toInstant().toEpochMilli();
    }

}