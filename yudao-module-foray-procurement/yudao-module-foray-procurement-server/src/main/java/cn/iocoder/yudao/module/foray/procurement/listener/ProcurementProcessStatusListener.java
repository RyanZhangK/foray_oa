package cn.iocoder.yudao.module.foray.procurement.listener;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.bpm.api.event.BpmProcessInstanceStatusEvent;
import cn.iocoder.yudao.module.bpm.api.event.BpmProcessInstanceStatusEventListener;
import cn.iocoder.yudao.module.bpm.enums.task.BpmProcessInstanceStatusEnum;
import cn.iocoder.yudao.module.foray.procurement.enums.ProcurementBusinessStatusEnum;
import cn.iocoder.yudao.module.foray.procurement.enums.ProcurementProcessConstants;
import cn.iocoder.yudao.module.foray.procurement.service.application.ProcurementApplicationService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 采购审批流程状态监听器：BPM 流程状态变化 → 采购申请业务状态。
 *
 * <p>一致性设计（BPM 双状态源）：
 * <ol>
 *   <li>流程实例状态是 BPM 的事实源，业务状态是本模块的事实源；两者只在「用户操作后的回调」里单向同步，
 *       以前端视角看 businessStatus 永远由服务端写，Controller 不暴露可写字段；</li>
 *   <li>回写前以 {@code processInstanceId == event.getId()} 做归属校验，杜绝把 A 单的审批结果写到 B 单；</li>
 *   <li>回写 SQL 自带 {@code business_status IN (SUBMITTED, APPROVING)} 前置条件，重复投递（重放）只会影响 0 行，
 *       且「已审批 → 已采购 / 已关闭」等终态不会被迟到的回调覆盖；</li>
 *   <li>事件里带了 businessKey，再与申请编号比对一次，双保险。</li>
 * </ol>
 *
 * @author foray
 */
@Component
@Slf4j
public class ProcurementProcessStatusListener extends BpmProcessInstanceStatusEventListener {

    @Resource
    private ProcurementApplicationService applicationService;

    @Override
    protected String getProcessDefinitionKey() {
        return ProcurementProcessConstants.PROCESS_KEY;
    }

    @Override
    protected void onEvent(BpmProcessInstanceStatusEvent event) {
        Integer businessStatus = mapStatus(event.getStatus());
        if (businessStatus == null) {
            log.info("[onEvent][流程({}) 状态({}) 无需同步采购申请]", event.getId(), event.getStatus());
            return;
        }
        boolean updated = applicationService.updateApplicationStatusByProcessInstance(
                event.getId(), event.getBusinessKey(), businessStatus, event.getReason());
        log.info("[onEvent][流程({}) 状态({}) → 采购申请({}) 回写{}]", event.getId(), event.getStatus(),
                businessStatus, updated ? "成功" : "忽略（重放 / 归属不匹配 / 状态不允许）");
    }

    /**
     * BPM 流程状态 → 采购业务状态
     *
     * RUNNING（含刚发起）→ APPROVING；APPROVE → APPROVED；REJECT → REJECTED；CANCEL → CANCELLED。
     * NOT_START 由发起时的 SUBMITTED 表示，不需要回写。
     */
    static Integer mapStatus(Integer processStatus) {
        if (processStatus == null) {
            return null;
        }
        if (BpmProcessInstanceStatusEnum.RUNNING.getStatus().equals(processStatus)) {
            return ProcurementBusinessStatusEnum.APPROVING.getStatus();
        }
        if (BpmProcessInstanceStatusEnum.APPROVE.getStatus().equals(processStatus)) {
            return ProcurementBusinessStatusEnum.APPROVED.getStatus();
        }
        if (BpmProcessInstanceStatusEnum.REJECT.getStatus().equals(processStatus)) {
            return ProcurementBusinessStatusEnum.REJECTED.getStatus();
        }
        if (BpmProcessInstanceStatusEnum.CANCEL.getStatus().equals(processStatus)) {
            return ProcurementBusinessStatusEnum.CANCELLED.getStatus();
        }
        return null;
    }

    /**
     * 供排障使用：把事件序列化后打日志（不打印到 INFO，避免刷屏）
     */
    static String describe(BpmProcessInstanceStatusEvent event) {
        try {
            return JsonUtils.toJsonString(event);
        } catch (Exception ex) {
            return String.valueOf(event);
        }
    }

}