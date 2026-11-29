package cn.foray.oa.module.core.business;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;

/**
 * 日程状态口径（{@code foray_schedule.status tinyint}）。
 *
 * <p><b>这里有个必须记清楚的历史坑</b>：旧门户的日程状态枚举只有「正常 / 已取消」两种，
 * 「待进行 / 进行中 / 已结束」是**新数据源**（飞书公共日程）给的别名，
 * 由源端归一后落成「正常」，不是库里的第三、四种取值。
 * 迁移时如果把别名当独立状态存下来，就会出现旧门户根本不会出现的取值，
 * 后续按状态过滤的报表与前端徽标都会错位。
 *
 * <p>因此新库只保留两个取值；「进行中 / 已结束」是**派生**关系（按 {@code start_time} /
 * {@code end_time} 与当前时间比较算出），见 {@link #derive(Long, Long, long)}。
 */
@Getter
@AllArgsConstructor
public enum ForayScheduleStatusEnum {

    NORMAL(1, "正常"),
    CANCELLED(2, "已取消");

    private final int value;

    private final String label;

    /**
     * 默认状态：新建日程默认「正常」。
     */
    public static final ForayScheduleStatusEnum DEFAULT = NORMAL;

    public static ForayScheduleStatusEnum of(Integer value) {
        if (value == null) {
            return DEFAULT;
        }
        return Arrays.stream(values())
                .filter(item -> item.value == value)
                .findFirst()
                .orElse(DEFAULT);
    }

    /**
     * 派生展示态：把「正常 / 已取消」映射成用户看得懂的进度词。
     *
     * <p>为什么派生而不落库：这三个词完全由时间决定，落库就要跑定时任务刷新，
     * 一旦任务漏跑数据就与事实不符；而且旧门户本来也没存它们。
     *
     * @param status       落库状态
     * @param startTime    开始时刻（epoch 毫秒），null 视为未知
     * @param endTime      结束时刻（epoch 毫秒），可为 null（表示瞬时日程）
     * @param nowMillis    当前时刻（epoch 毫秒），由调用方传入，便于测试
     * @return 待进行 / 进行中 / 已结束 / 已取消
     */
    public static String derive(Integer status, Long startTime, Long endTime, long nowMillis) {
        if (of(status) == CANCELLED) {
            return "已取消";
        }
        if (startTime == null) {
            return "待进行";
        }
        if (nowMillis < startTime) {
            return "待进行";
        }
        long boundary = endTime != null ? endTime : startTime;
        return nowMillis <= boundary ? "进行中" : "已结束";
    }

}