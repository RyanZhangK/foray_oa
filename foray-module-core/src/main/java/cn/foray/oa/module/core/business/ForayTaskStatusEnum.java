package cn.foray.oa.module.core.business;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;
import java.util.Set;

/**
 * 事项执行状态口径（{@code foray_task.exec_status}）。
 *
 * <p>这是「执行侧」的状态，和 {@link ForayAcceptResultEnum}（验收侧）分开存：
 * 事项被提交验收但还没结论时，执行状态不变，只有验收结果为空——
 * 这样「提交了没」与「过没过」两件事不会互相覆盖，验收被退回也不用把执行进度清零。
 *
 * <p>旧门户是单字符串状态（{@code 未开始/进行中/受阻/已完成/已取消}），
 * 迁移时按下表换算，其中 {@code 已完成/已取消} 若来自验收流则改为写 {@code accept_result}。
 * <table>
 *   <tr><th>旧门户 status</th><th>新库</th></tr>
 *   <tr><td>未开始</td><td>exec_status = 0</td></tr>
 *   <tr><td>进行中</td><td>exec_status = 1</td></tr>
 *   <tr><td>受阻</td><td>exec_status = 2</td></tr>
 *   <tr><td>已完成（accept_result=通过）</td><td>accept_result = 1，exec_status 保留原值</td></tr>
 *   <tr><td>已取消（accept_result=取消）</td><td>accept_result = 3，exec_status 保留原值</td></tr>
 * </table>
 *
 * <p>「是否算完成」不再看 exec_status，而是看生成列 {@code final_status}
 * （{@code accept_result = 1 → 3；= 3 → 4；否则取 exec_status}），口径见
 * docs/stage0-field-mapping.md 2.2 节。
 */
@Getter
@AllArgsConstructor
public enum ForayTaskStatusEnum {

    NOT_STARTED(0, "未开始"),
    IN_PROGRESS(1, "进行中"),
    BLOCKED(2, "受阻"),
    DONE(3, "已完成"),
    CANCELLED(4, "已取消");

    private final int value;

    private final String label;

    /**
     * 默认执行状态。新建事项尚未动工，从「未开始」起步。
     */
    public static final ForayTaskStatusEnum DEFAULT = NOT_STARTED;

    /**
     * 「未完成」集合：逾期与临期判定只对这三种状态生效。
     *
     * <p>为什么必须是集合而不是「不等于已完成」：旧门户 {@code compute.py::is_overdue} 用的是
     * {@code task["status"] in OPEN_STATUSES}，历史上曾有版本漏了这个前置过滤，
     * 导致已完成且早已超期的事项一直显示「逾期」，把数据质量页的逾期数撑到失真。
     * 这里同时排除已完成与已取消——取消的事项没有截止概念。
     */
    public static final Set<Integer> OPEN_STATUSES = Set.of(NOT_STARTED.value, IN_PROGRESS.value, BLOCKED.value);

    /**
     * 判断某个 {@code final_status} 是否仍在进行中（参与逾期 / 临期统计）。
     */
    public static boolean isOpen(Integer finalStatus) {
        return finalStatus != null && OPEN_STATUSES.contains(finalStatus);
    }

    public static ForayTaskStatusEnum of(Integer value) {
        if (value == null) {
            return DEFAULT;
        }
        return Arrays.stream(values())
                .filter(item -> item.value == value)
                .findFirst()
                .orElse(DEFAULT);
    }

}