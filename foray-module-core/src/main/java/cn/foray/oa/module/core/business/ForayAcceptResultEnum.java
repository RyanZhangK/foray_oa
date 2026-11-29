package cn.foray.oa.module.core.business;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;

/**
 * 事项验收结果口径（{@code foray_task.accept_result}）。
 *
 * <p>旧门户没有独立的验收字段：提交验收后状态直接变成 {@code 待验收}，
 * 通过则改成 {@code 已完成}、取消改成 {@code 已取消}、退回改回 {@code 进行中}
 * （见 {@code app/portal/normalize.py::tasks} 的状态适配）。
 * 那套写法把「执行到哪」和「验收过没过」压在一个字段里，退回一次就丢失原来的执行进度。
 *
 * <p>新库拆成两列：执行状态留在 {@code exec_status}，验收结论写这里。
 * {@code accept_result} 为 {@code null} 表示「尚未提交验收」——这正是「未验收不计完成」的落库表达。
 *
 * <p>阶段 2 只落表并直接写这一列（不接 Flowable，见本轮需求「验收流先落表 + 直接写 accept_result」）。
 * 阶段 2 之后的 BPM 接入时，流程引擎写同一个字段，历史数据无需再改口径。
 */
@Getter
@AllArgsConstructor
public enum ForayAcceptResultEnum {

    /** 验收通过：事项算完成，参与完成率分子 */
    PASSED(1, "通过"),

    /** 验收退回：事项打回执行，不参与完成率分子 */
    REJECTED(2, "退回"),

    /** 验收取消：事项作废，既不参与分子也不参与分母 */
    CANCELLED(3, "取消");

    private final int value;

    private final String label;

    /**
     * 只有在通过时才算「完成」。注意这里只回答「验收结论是否为通过」，
     * 完整完成口径要走 {@link ForayProjectProgressCalculator}（还要排掉已取消的事项）。
     */
    public boolean isPassed() {
        return this == PASSED;
    }

    /**
     * 验收取消的事项要从完成率分母里剔除。
     */
    public boolean isCancelled() {
        return this == CANCELLED;
    }

    public static ForayAcceptResultEnum of(Integer value) {
        if (value == null) {
            return null;
        }
        return Arrays.stream(values())
                .filter(item -> item.value == value)
                .findFirst()
                .orElse(null);
    }

}