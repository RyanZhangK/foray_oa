package cn.foray.oa.server.framework.bpm;

/**
 * Foray 流程标识常量。
 *
 * <p>刻意集中在一处：这三个字符串同时出现在
 * BPMN 的 {@code <process id>}、{@code ForayProcessDeployer} 的部署清单、
 * 以及各回写监听器的 {@code getProcessDefinitionKey()} 里，
 * 散在多处的字面量迟早会有一处漏改，而漏改的表现是「流程跑完了但业务列没回写」——
 * 这种错在测试里很难被发现，只能靠单一来源来防。
 */
public final class ForayProcessKeys {

    /**
     * 事项验收流程：提交验收 → 组长审批 → 通过 / 退回。
     */
    public static final String TASK_ACCEPT = "foray_task_accept";

    /**
     * 物资采购批复流程：提交采购申请 → 组长批复 → 通过 / 退回。
     */
    public static final String PROCUREMENT_APPROVE = "foray_procure_approve";

    /**
     * 排他网关读的流程变量：本次审批是「通过」还是「退回」。
     *
     * <p><b>这个变量只能在待办办结时写，不能在发起时写。</b>
     * 早先发起时就按 {@code result} 把 {@code approved} 写死，结果网关永远只走
     * 发起时那一条分支 —— 组长点「退回」也走通过出口（实测把事项直接标成验收通过）。
     * 根因是 yudao 里「通过」和「退回」是两个不同的接口
     * （{@code approveTask} / {@code rejectTask}），二者都不改 {@code approved}，
     * 靠的是把内部状态 {@code BpmTaskStatusEnum} 写成 APPROVE / REJECT。
     *
     * <p>所以：本工程的 BPMN 网关读 {@code forayPassed}，
     * 由 {@code ForayBpmTaskActionListener} 在任务办结时按真实点击写入 ——
     * 它监听 Activiti 的 complete 事件，是「谁点了哪个按钮」的唯一可靠来源。
     */
    public static final String VAR_FORAY_PASSED = "forayPassed";

    /**
     * 审批意见的流程变量名（仅留档，不参与流转）。
     */
    public static final String VAR_COMMENT = "comment";

    /**
     * 事项名称的流程变量名。
     *
     * <p>只用于渲染流程实例标题（{@code titleSetting.title} = 「事项验收：{taskName}」），
     * 不参与流转。没有它的话组长在待办列表里只看到「Foray 事项验收」，
     * 分不清要验收的是哪一条事项。
     */
    public static final String VAR_TASK_NAME = "taskName";

    /**
     * 采购单名称的流程变量名，用途同 {@link #VAR_TASK_NAME}。
     */
    public static final String VAR_PROCUREMENT_NAME = "procurementName";

    private ForayProcessKeys() {
    }

}
