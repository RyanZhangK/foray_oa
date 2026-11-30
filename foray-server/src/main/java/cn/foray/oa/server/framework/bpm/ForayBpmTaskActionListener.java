package cn.foray.oa.server.framework.bpm;

import cn.iocoder.yudao.module.bpm.enums.task.BpmTaskStatusEnum;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.flowable.common.engine.api.delegate.event.FlowableEngineEventType;
import org.flowable.common.engine.api.delegate.event.FlowableEvent;
import org.flowable.common.engine.api.delegate.event.FlowableEventListener;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.history.HistoricActivityInstance;
import org.flowable.engine.runtime.ProcessInstance;
import org.springframework.context.ApplicationListener;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Objects;

/**
 * 把「组长点了通过还是退回」写进流程变量 {@link ForayProcessKeys#VAR_FORAY_PASSED}。
 *
 * <h2>为什么需要这一层</h2>
 * yudao 的「通过」和「退回」是两个不同接口（{@code approveTask} / {@code rejectTask}），
 * 二者都只是把内部状态 {@code BpmTaskStatusEnum} 写成 APPROVE / REJECT，
 * <b>并不改流程变量</b>。本工程的 BPMN 用排他网关分流，网关必须读一个能反映「这次点击」的变量。
 *
 * <p>早先在发起流程时按 {@code result} 把变量写死，后果是网关永远只走发起时那条分支——
 * 组长点「退回」，事项照样被标成验收通过、执行状态直接置完成（实测踩到过）。
 *
 * <h2>坑：不能用 H2 时代的 TaskListener 写法</h2>
 * Flowable 8 里 {@code org.flowable.engine.delegate.TaskListener} 已不存在，
 * {@code DelegateTask} 也搬到了 {@code org.flowable.task.service.delegate}。
 * 这里改用引擎级 {@link FlowableEventListener} 监听 {@code TASK_COMPLETED}，
 * 用户任务结束时引擎都会发这个事件，且发生在事务内，随流程一起回滚。
 *
 * <h2>结论从哪来</h2>
 * yudao 的 {@code updateTaskStatus} 把状态写进<b>任务局部变量</b>
 * {@code TASK_STATUS}（见 {@code BpmTaskServiceImpl#updateTaskStatus}：
 * {@code taskService.setVariableLocal(id, "TASK_STATUS", status)}），
 * 值取自 {@code BpmTaskStatusEnum}：APPROVE(2) / REJECT(5) / RETURN(6)。
 *
 * <p>不要去找 {@code ACT_HI_ACTINST.TASK_STATUS_}：本工程这张表没有该列，
 * 实测 SHOW COLUMNS 只有 ID_/ACT_ID_/…/DELETE_REASON_ 这些标准列。
 * 这是排查时最容易走偏的一步。
 *
 * <h2>宁可失败也要大声</h2>
 * 写不出结论时不兜底：网关读不到变量会抛「Unknown property」，流程停在网关等人处理，
 * 比静默把退回记成通过要好得多。
 */
@Slf4j
@Component
public class ForayBpmTaskActionListener implements ApplicationListener<ContextRefreshedEvent> {

    /**
     * 审批节点登记表：流程定义 key → 审批节点的 taskDefinitionKey。
     *
     * <p>只登记本工程自己的两个流程，避免把 yudao 自带的流程也卷进来。
     */
    /**
     * yudao 存「任务审批状态」的任务局部变量名。
     *
     * <p>直接写字符串而不是引用 {@code BpmnVariableConstants}：后者在 bpm-server 的
     * {@code framework} 包里，跨模块引用会把「我以为它是什么」变成编译期耦合。
     * 值必须与 yudao 保持一致，改动时看 {@code BpmTaskServiceImpl#updateTaskStatus}。
     */
    private static final String TASK_VARIABLE_STATUS = "TASK_STATUS";

    private static final Map<String, String> APPROVAL_NODES = Map.of(
            ForayProcessKeys.TASK_ACCEPT, "approve",
            ForayProcessKeys.PROCUREMENT_APPROVE, "leader_approval");

    @Resource
    private RuntimeService runtimeService;

    @Resource
    private HistoryService historyService;

    @Resource
    private org.flowable.engine.impl.cfg.ProcessEngineConfigurationImpl processEngineConfiguration;

    @Override
    public void onApplicationEvent(ContextRefreshedEvent event) {
        processEngineConfiguration.getEventDispatcher().addEventListener(new ApproveDecisionListener());
        log.info("[onApplicationEvent][已注册审批结论监听器：审批节点 {}]", APPROVAL_NODES);
    }

    /**
     * 任务完成事件 → 写 forayPassed。
     */
    private final class ApproveDecisionListener implements FlowableEventListener {

        @Override
        public void onEvent(FlowableEvent event) {
            if (!FlowableEngineEventType.TASK_COMPLETED.equals(event.getType())) {
                return;
            }
            if (!(event instanceof org.flowable.common.engine.api.delegate.event.FlowableEngineEvent engineEvent)) {
                return;
            }
            // TASK_COMPLETED 事件的 scopeId 就是 taskDefinitionKey；用历史活动反查最近办结的那个审批节点，
            // 避免依赖 TaskEntity 这类引擎内部类型（Flowable 8 里实体不在事件接口上暴露）
            String processInstanceId = engineEvent.getProcessInstanceId();
            ProcessInstance instance = runtimeService.createProcessInstanceQuery()
                    .processInstanceId(processInstanceId).singleResult();
            if (instance == null) {
                // 流程已结束（例如被撤回）：没有网关要读变量
                return;
            }
            String expectedTaskKey = APPROVAL_NODES.get(instance.getProcessDefinitionKey());
            if (expectedTaskKey == null) {
                return;
            }
            Boolean passed = resolvePassed(processInstanceId, engineEvent.getExecutionId(), expectedTaskKey);
            if (passed == null) {
                log.error("[onEvent][流程实例({}) 审批节点({}) 办结但读不到结论，网关将无法分流]",
                        processInstanceId, expectedTaskKey);
                return;
            }
            runtimeService.setVariable(processInstanceId, ForayProcessKeys.VAR_FORAY_PASSED, passed);
            log.info("[onEvent][流程实例({}) 审批结论 forayPassed={}]", processInstanceId, passed);
        }

        @Override
        public boolean isFailOnException() {
            // 判定失败必须让事务回滚：流程已经走到网关却没人知道结论，比直接报错更难查
            return true;
        }

        @Override
        public boolean isFireOnTransactionLifecycleEvent() {
            return false;
        }

        @Override
        public String getOnTransaction() {
            return null;
        }
    }

    /**
     * 从历史活动记录里读出这次办结的结论。
     *
     * @param processInstanceId 流程实例编号
     * @param taskDefinitionKey 审批节点标识
     * @return true=通过，false=退回/退回修改，null=读不到
     */
    private Boolean resolvePassed(String processInstanceId, String executionId, String taskDefinitionKey) {
        // 任务局部变量挂在「任务自己的执行」上，而事件里的 executionId 是流程实例那条执行，
        // 两者不是同一个，按 executionId 读必然为空（实测踩到，网关因此抛 Unknown property）。
        // 可靠来源只有历史：先按节点找最近办结的任务编号，再用任务编号读历史变量。
        Object raw = resolveStatusFromHistory(processInstanceId, taskDefinitionKey);
        if (raw == null) {
            return null;
        }
        Integer status;
        try {
            status = Integer.valueOf(String.valueOf(raw));
        } catch (NumberFormatException ex) {
            return null;
        }
        if (Objects.equals(BpmTaskStatusEnum.APPROVE.getStatus(), status)) {
            return Boolean.TRUE;
        }
        if (Objects.equals(BpmTaskStatusEnum.REJECT.getStatus(), status)
                || Objects.equals(BpmTaskStatusEnum.RETURN.getStatus(), status)) {
            return Boolean.FALSE;
        }
        return null;
    }

    /**
     * 按历史活动找最近一次审批节点的任务，再取它写下的 TASK_STATUS 任务局部变量。
     *
     * @param processInstanceId 流程实例编号
     * @param taskDefinitionKey 审批节点标识
     * @return 原始状态值，读不到返回 null
     */
    private Object resolveStatusFromHistory(String processInstanceId, String taskDefinitionKey) {
        // 注意：不要加 .finished()。事件是在 complete 的过程中发出的，
        // 那一刻 ACT_HI_ACTINST 的 END_TIME_ 可能还没落库，加了就一条都查不到（实测踩到）。
        HistoricActivityInstance latest = historyService.createHistoricActivityInstanceQuery()
                .processInstanceId(processInstanceId)
                .activityId(taskDefinitionKey)
                .orderByHistoricActivityInstanceEndTime().desc()
                .list().stream().findFirst().orElse(null);
        if (latest == null || latest.getTaskId() == null) {
            return null;
        }
        return historyService.createHistoricVariableInstanceQuery()
                .taskId(latest.getTaskId()).variableName(TASK_VARIABLE_STATUS).singleResult() == null
                ? null
                : historyService.createHistoricVariableInstanceQuery()
                        .taskId(latest.getTaskId()).variableName(TASK_VARIABLE_STATUS)
                        .singleResult().getValue();
    }

}