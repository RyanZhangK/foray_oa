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
     * 审批人上送的流程变量：审批通过还是退回。
     *
     * <p>用 {@code approved} 一个布尔变量同时驱动两条出线，
     * 而不是两个变量，避免「两个都填了」时排他网关只能取先命中的那条。
     */
    public static final String VAR_APPROVED = "approved";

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
