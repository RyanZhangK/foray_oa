package cn.iocoder.yudao.module.foray.procurement.api.event;

import lombok.Getter;
import org.springframework.context.ApplicationEvent;

import java.util.Map;

/**
 * 采购申请「创建 / 更新」后置动作事件。
 *
 * <p>为什么需要它？采购申请在更新时会清空审批状态（回到草稿），此时 BPM 里上一个流程实例若仍在运行，
 * 必须做「按流程实例取消」。但 BPM 的 {@code BpmProcessInstanceApi} 只提供了
 * {@code cancelProcessInstanceByStartUser}（会销毁整个流程实例），而业务侧的「催办 / 驳回」，也应该通过 BPM 的
 * 任务操作完成。
 *
 * <p>因此本模块只发布「事务内事件」（AFTER_COMMIT），由外部编排方（当前由 bpm-server 侧统一注册的监听器，
 * 见 platform-lead 接入点）决定如何取消旧流程实例。这样：
 * <ul>
 *     <li>foray-procurement-server 不依赖 bpm-server，保持 server 间零依赖；</li>
 *     <li>流程实例取消仍然走 BPM 自己的任务服务，不是绕过审批直接改状态。</li>
 * </ul>
 *
 * @author foray
 */
@Getter
public class ProcurementProcessCancelEvent extends ApplicationEvent {

    /**
     * 采购申请编号（ApplicationDO.id）
     */
    private final Long applicationId;
    /**
     * 采购申请编号（业务编号，例如 2027-BZJ-0001）
     */
    private final String applicationNo;
    /**
     * 需要取消的流程实例编号
     */
    private final String processInstanceId;
    /**
     * 流程发起人
     */
    private final Long startUserId;
    /**
     * 取消原因
     */
    private final String reason;
    /**
     * 流程变量（仅日志 / 追踪用途，不参与审批判定）
     */
    private final Map<String, Object> variables;

    public ProcurementProcessCancelEvent(Object source, Long applicationId, String applicationNo,
                                         String processInstanceId, Long startUserId, String reason,
                                         Map<String, Object> variables) {
        super(source);
        this.applicationId = applicationId;
        this.applicationNo = applicationNo;
        this.processInstanceId = processInstanceId;
        this.startUserId = startUserId;
        this.reason = reason;
        this.variables = variables;
    }

}