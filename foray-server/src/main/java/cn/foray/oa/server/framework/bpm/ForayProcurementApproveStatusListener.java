package cn.foray.oa.server.framework.bpm;

import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementApproveLogDO;
import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementDO;
import cn.foray.oa.server.dal.mysql.procurement.ForayProcurementApproveLogMapper;
import cn.foray.oa.server.dal.mysql.procurement.ForayProcurementMapper;
import cn.iocoder.yudao.module.bpm.api.event.BpmProcessInstanceStatusEvent;
import cn.iocoder.yudao.module.bpm.api.event.BpmProcessInstanceStatusEventListener;
import cn.iocoder.yudao.module.bpm.enums.task.BpmProcessInstanceStatusEnum;
import jakarta.annotation.Resource;
import org.springframework.jdbc.core.JdbcTemplate;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 采购批复流程（{@link ForayProcessKeys#PROCUREMENT_APPROVE}）结束后回写 {@code leader_approval}。
 *
 * <p>为什么采购要和事项验收分成两个监听器：yudao 的
 * {@link BpmProcessInstanceStatusEventListener#onApplicationEvent} 是 final 的，
 * 只放行与 {@code getProcessDefinitionKey()} 相等的流程事件，一个子类只能盯一条流程。
 *
 * <p>回写口径：
 * <ul>
 *   <li>通过 → {@code leader_approval = 1}；</li>
 *   <li>退回 → {@code leader_approval = 0}，并把意见落进 {@code foray_procurement_approve_log}；</li>
 *   <li>取消 → 同样是 0，结论记为 3，避免「先通过又取消」时残留 1。</li>
 * </ul>
 * 也就是说：{@code leader_approval} 只认流程结论，不认谁点过按钮。
 */
@Slf4j
@Component
public class ForayProcurementApproveStatusListener extends BpmProcessInstanceStatusEventListener {

    @Resource
    private ForayProcurementMapper procurementMapper;

    @Resource
    private ForayProcurementApproveLogMapper approveLogMapper;

    @Resource
    private JdbcTemplate jdbcTemplate;

    @Override
    protected String getProcessDefinitionKey() {
        return ForayProcessKeys.PROCUREMENT_APPROVE;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    protected void onEvent(BpmProcessInstanceStatusEvent event) {
        Long procurementId = parseBusinessKey(event.getBusinessKey());
        if (procurementId == null) {
            log.warn("[onEvent][流程({}) 的 businessKey 无法解析为采购单编号：{}]",
                    event.getId(), event.getBusinessKey());
            return;
        }
        ForayProcurementDO procurement = procurementMapper.selectById(procurementId);
        if (procurement == null) {
            log.warn("[onEvent][采购单({}) 已不存在，跳过回写]", procurementId);
            return;
        }
        Integer status = event.getStatus();
        Integer result;
        if (BpmProcessInstanceStatusEnum.APPROVE.getStatus().equals(status)) {
            result = 1;
        } else if (BpmProcessInstanceStatusEnum.REJECT.getStatus().equals(status)) {
            result = 2;
        } else if (BpmProcessInstanceStatusEnum.CANCEL.getStatus().equals(status)) {
            result = 3;
        } else {
            // RUNNING 等中间态不回写：流程还没结束，批复状态应当保持原样
            return;
        }
        ForayProcurementDO update = new ForayProcurementDO();
        update.setId(procurementId);
        update.setLeaderApproval(result == 1);
        // total_price 标了 updateStrategy = ALWAYS（单价清空时总价必须能真的写成 null），
        // 代价是任何一次部分 updateById 都会把它一起写成 null。监听器只该动 leader_approval，
        // 所以必须显式把读到的那份总价带回去——漏了这一步，批复通过后对账金额凭空消失（实测踩过）。
        update.setTotalPrice(procurement.getTotalPrice());
        procurementMapper.updateById(update);

        ForayProcurementApproveLogDO logRow = new ForayProcurementApproveLogDO();
        logRow.setProcurementId(procurementId);
        logRow.setResult(result);
        // 审批意见与审批人都不在流程结束事件里：事件只带实例号/状态/原因/业务键。
        // 组长填的意见由 yudao 写进 ACT_HI_COMMENT，这里回查最后一条（理由同事项验收监听器）。
        logRow.setComment(ForayBpmProcessStatusListener.lastCommentOf(jdbcTemplate, event.getId(), "MESSAGE_"));
        Long operatorId = lastCommentUserIdOf(event.getId());
        logRow.setOperatorId(operatorId != null ? operatorId : DEFAULT_OPERATOR_USER_ID);
        logRow.setOperateTime(LocalDateTime.now());
        logRow.setProcessInstanceId(event.getId());
        approveLogMapper.insert(logRow);
        log.info("[onEvent][采购单({}) 流程({}) 结束，status={}，leader_approval={}]",
                procurementId, event.getId(), status, result == 1);
    }

    /**
     * businessKey 统一用业务主键的十进制字符串；解析失败返回 null，让调用方跳过而不是抛错。
     *
     * @param businessKey 业务标识
     * @return 采购单编号
     */
    private Long parseBusinessKey(String businessKey) {
        if (businessKey == null || businessKey.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(businessKey.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /**
     * 流程结束事件不带审批人，日志先用超管编号占位；
     * 真正的审批人由 foray_procurement_approve_log 的接口路径（人工批复）记录。
     */
    private static final Long DEFAULT_OPERATOR_USER_ID = 1L;


    /**
     * 取流程实例最后一条审批评论的操作人。
     *
     * @param processInstanceId 流程实例编号
     * @return 用户编号；没有评论时返回 null
     */
    private Long lastCommentUserIdOf(String processInstanceId) {
        if (processInstanceId == null) {
            return null;
        }
        try {
            java.util.List<String> rows = jdbcTemplate.queryForList(
                    "SELECT USER_ID_ FROM ACT_HI_COMMENT WHERE PROC_INST_ID_ = ? "
                            + "ORDER BY TIME_ DESC LIMIT 1",
                    String.class, processInstanceId);
            return rows.isEmpty() ? null : Long.valueOf(rows.get(0));
        } catch (RuntimeException ex) {
            log.warn("[lastCommentUserIdOf][流程实例({}) 的审批人读取失败]", processInstanceId, ex);
            return null;
        }
    }
}