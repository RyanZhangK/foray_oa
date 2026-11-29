package cn.foray.oa.module.core.business;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * 截止时刻与 72 小时临期规则（纯函数，无 Spring、无数据库）。
 *
 * <p>口径严格对齐旧门户 {@code app/portal/compute.py}：
 * <ul>
 *   <li>{@code DUE_SOON_HOURS = 72}；</li>
 *   <li>{@code due_boundary(task)}：纯日期取「截止日次日 00:00（Asia/Shanghai）」，
 *       精确时刻直接取时间戳本身——两精度都参与临期判定，区别只在边界怎么算；</li>
 *   <li>{@code is_overdue} 与 {@code is_due_soon} 都**先要求事项仍在进行中**
 *       （{@code final_status IN (0,1,2)}），已完成 / 已取消的事不参与。</li>
 * </ul>
 *
 * <p>把这些规则收在一处，是因为它们在 SQL（列表筛选）、Java（列表渲染）、前端（徽标）
 * 三处都要用，一处写歪就会出现「列表说临期、详情说正常」这种自相矛盾。
 * 有 {@code tests/test_core_business.py} 锁边界值。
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
     * @param dueDate      截止日期，纯日期精度时使用；可为 null
     * @param dueTime      截止时刻，精确时刻精度时使用；可为 null
     * @param precision    精度口径
     * @return 截止边界毫秒；两列都为空时返回 {@code null}（事项没有截止，不参与逾期与临期）
     */
    public static Long dueBoundary(LocalDate dueDate, LocalDateTime dueTime, ForayTimePrecisionEnum precision) {
        if (precision == ForayTimePrecisionEnum.DATE_ONLY) {
            if (dueDate == null) {
                return null;
            }
            // 纯日期：这一天结束前都算没到期，边界取次日零点
            LocalDateTime boundary = dueDate.plusDays(1).atStartOfDay();
            return boundary.atZone(ZONE).toInstant().toEpochMilli();
        }
        if (dueTime == null) {
            // 精确时刻精度但只填了日期：退化成纯日期边界，而不是把当天 00:00 当截止
            if (dueDate == null) {
                return null;
            }
            return dueDate.plusDays(1).atStartOfDay().atZone(ZONE).toInstant().toEpochMilli();
        }
        return dueTime.atZone(ZONE).toInstant().toEpochMilli();
    }

    /**
     * 是否逾期：仍在进行中，且当前时刻已达或越过截止边界。
     *
     * <p>边界相等算逾期（{@code now >= boundary}），与旧门户一致。
     */
    public static boolean isOverdue(Integer finalStatus, Long boundary, long nowMillis) {
        if (!ForayTaskStatusEnum.isOpen(finalStatus) || boundary == null) {
            return false;
        }
        return nowMillis >= boundary;
    }

    /**
     * 是否临期：仍在进行中，尚未逾期，且距截止边界不超过 72 小时。
     *
     * <p>与逾期互斥（{@code now < boundary} 是前置条件），因此不会出现同时打两个徽标的情况。
     */
    public static boolean isDueSoon(Integer finalStatus, Long boundary, long nowMillis) {
        if (!ForayTaskStatusEnum.isOpen(finalStatus) || boundary == null) {
            return false;
        }
        if (nowMillis >= boundary) {
            return false;
        }
        return boundary - nowMillis <= DUE_SOON_HOURS * MILLIS_PER_HOUR;
    }

    /**
     * 便捷重载：直接把毫秒时间戳交给判定。
     */
    public static boolean isOverdue(Integer finalStatus, Long boundary, Instant now) {
        return isOverdue(finalStatus, boundary, now.toEpochMilli());
    }

    /**
     * 便捷重载：直接把毫秒时间戳交给判定。
     */
    public static boolean isDueSoon(Integer finalStatus, Long boundary, Instant now) {
        return isDueSoon(finalStatus, boundary, now.toEpochMilli());
    }

}