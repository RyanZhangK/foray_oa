package cn.foray.oa.module.core.business;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;

/**
 * 事项优先级口径。
 *
 * <p>取值来自旧门户 {@code app/portal/normalize.py} 的 {@code PRIORITIES = ["P0","P1","P2","P3"]}，
 * 落库是 {@code foray_task.priority varchar(2)}。旧门户对优先级只做展示与排序
 * （P0 最先、P3 最后），没有等级语义上的阻断规则，这里也只保留排序能力。
 */
@Getter
@AllArgsConstructor
public enum ForayPriorityEnum {

    P0("P0", "紧急", 0),
    P1("P1", "高", 1),
    P2("P2", "中", 2),
    P3("P3", "低", 3);

    /**
     * 落库值。旧门户的原始字符串直接沿用到新库，不做数值化——迁移脚本按字符串比对更不容易错。
     */
    private final String value;

    private final String label;

    /**
     * 排序号，数值越小越紧急。用于「按优先级排序」时避免字符串比较把 P10 排到 P2 前面
     * （当前只有四位，但排序口径要按数值走才稳妥）。
     */
    private final int order;

    /**
     * 默认优先级。旧门户在字段为空时按 P2 展示，落库默认值同样是 P2。
     */
    public static final ForayPriorityEnum DEFAULT = P2;

    public static ForayPriorityEnum of(String value) {
        if (value == null) {
            return DEFAULT;
        }
        String trimmed = value.trim();
        return Arrays.stream(values())
                .filter(item -> item.value.equalsIgnoreCase(trimmed))
                .findFirst()
                .orElse(DEFAULT);
    }

}