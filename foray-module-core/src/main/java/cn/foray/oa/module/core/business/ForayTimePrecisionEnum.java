package cn.foray.oa.module.core.business;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;

/**
 * 时间精度口径（{@code foray_task.due_precision} / {@code foray_milestone.time_precision}）。
 *
 * <p>旧门户的 {@code due_precision} 缺省是「精确时刻」（{@code normalize.py::tasks} 在字段为空时补
 * {@code 精确时刻}），这一步很关键：纯日期与精确时刻的截止边界不是同一个时刻
 * （纯日期取「次日 00:00」，精确时刻取时间戳本身），精度判错会让临期提示整体偏一天。
 */
@Getter
@AllArgsConstructor
public enum ForayTimePrecisionEnum {

    /**
     * 纯日期：用户只填了年月日。落库进 {@code DATE} 列，
     * 截止边界按「截止日次日 00:00（Asia/Shanghai）」算，即「这一天结束前」。
     */
    DATE_ONLY(1, "纯日期"),

    /**
     * 精确时刻：用户填了时分。落库进 {@code DATETIME(3)} 列，截止边界就是那个时刻本身。
     */
    EXACT_TIME(2, "精确时刻");

    private final int value;

    private final String label;

    /**
     * 默认精度。与旧门户一致：缺省按精确时刻处理（宁可早提醒，不要漏提醒）。
     */
    public static final ForayTimePrecisionEnum DEFAULT = EXACT_TIME;

    public static ForayTimePrecisionEnum of(Integer value) {
        if (value == null) {
            return DEFAULT;
        }
        return Arrays.stream(values())
                .filter(item -> item.value == value)
                .findFirst()
                .orElse(DEFAULT);
    }

}