package cn.foray.oa.server.framework.bpm;

import cn.foray.oa.module.core.business.ForayAcceptResultEnum;
import cn.foray.oa.module.core.business.ForayTaskStatusEnum;
import cn.foray.oa.server.dal.dataobject.task.ForayTaskAcceptLogDO;
import cn.foray.oa.server.dal.dataobject.task.ForayTaskDO;
import cn.foray.oa.server.dal.mysql.task.ForayTaskAcceptLogMapper;
import cn.foray.oa.server.dal.mysql.task.ForayTaskMapper;
import cn.iocoder.yudao.module.bpm.api.event.BpmProcessInstanceStatusEvent;
import cn.iocoder.yudao.module.bpm.api.event.BpmProcessInstanceStatusEventListener;
import cn.iocoder.yudao.module.bpm.enums.task.BpmProcessInstanceStatusEnum;
import jakarta.annotation.Resource;
import org.springframework.jdbc.core.JdbcTemplate;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 流程结束后把审批结论回写到业务列。
 *
 * <p>回写点只有一个地方，是刻意设计的：如果让「审批接口」直接写业务列，
 * 那么任何绕过接口的路径（流程设计器里手动通过、管理员强制结束、超时自动通过）
 * 都会让业务列和流程状态永久不一致，而这种脏数据事后无法倒推。
 * 因此业务列只认流程结束事件。
 *
 * <p>本类只声明事项验收流程这一个 key：yudao 的
 * {@link BpmProcessInstanceStatusEventListener#onApplicationEvent} 是 final 的，
 * 且只放行「与 getProcessDefinitionKey() 相等」的事件，一个子类收不了两条流程。
 * 采购批复因此单独成类 {@link ForayProcurementApproveStatusListener}。
 * 两条流程分成两个类而不是硬塞进一个，副作用是：将来再加流程就必须显式新增一个监听器，
 * 漏加会表现为「流程跑完了业务列没变」，而不是「串到了别的流程上」。
 */
@Slf4j
@Component
public class ForayBpmProcessStatusListener extends BpmProcessInstanceStatusEventListener {

    @Resource
    private ForayTaskMapper taskMapper;

    @Resource
    private ForayTaskAcceptLogMapper taskAcceptLogMapper;

    @Resource
    private JdbcTemplate jdbcTemplate;

    @Override
    protected String getProcessDefinitionKey() {
        return ForayProcessKeys.TASK_ACCEPT;
    }

    /**
     * 事项验收流程结束：通过 → 已完成；退回 → 只清结论；取消 → 已取消。
     *
     * @param event 流程状态事件
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    protected void onEvent(BpmProcessInstanceStatusEvent event) {
        Long taskId = parseBusinessKey(event.getBusinessKey());
        if (taskId == null) {
            log.warn("[onEvent][流程({}) 的 businessKey 无法解析为事项编号：{}]",
                    event.getId(), event.getBusinessKey());
            return;
        }
        ForayTaskDO task = taskMapper.selectById(taskId);
        if (task == null) {
            log.warn("[onEvent][事项({}) 已不存在，跳过回写]", taskId);
            return;
        }
        Integer status = event.getStatus();
        LocalDateTime now = LocalDateTime.now();
        ForayTaskDO update = new ForayTaskDO();
        update.setId(taskId);
        if (BpmProcessInstanceStatusEnum.APPROVE.getStatus().equals(status)) {
            update.setAcceptResult(ForayAcceptResultEnum.PASSED.getValue());
            update.setExecStatus(ForayTaskStatusEnum.DONE.getValue());
            if (task.getSubmitTime() == null) {
                update.setSubmitTime(now);
            }
            update.setDoneTime(now);
        } else if (BpmProcessInstanceStatusEnum.REJECT.getStatus().equals(status)) {
            update.setAcceptResult(ForayAcceptResultEnum.REJECTED.getValue());
            // 退回不置完成：执行状态保持原样，成员接着改
        } else if (BpmProcessInstanceStatusEnum.CANCEL.getStatus().equals(status)) {
            update.setAcceptResult(ForayAcceptResultEnum.CANCELLED.getValue());
            update.setExecStatus(ForayTaskStatusEnum.CANCELLED.getValue());
        } else {
            // RUNNING 等中间态不该走到这里，来了也什么都不写
            return;
        }
        taskMapper.updateById(update);

        ForayTaskAcceptLogDO logRow = new ForayTaskAcceptLogDO();
        logRow.setTaskId(taskId);
        logRow.setResult(update.getAcceptResult());
        logRow.setComment(resolveComment(event));
        logRow.setOperatorId(resolveOperator(event));
        logRow.setOperateTime(now);
        logRow.setProcessInstanceId(event.getId());
        taskAcceptLogMapper.insert(logRow);
        log.info("[onEvent][事项({}) 流程({}) 结束，status={}，已回写]", taskId, event.getId(), status);
    }

    /**
     * businessKey 统一用业务主键的十进制字符串，解析失败返回 null 让调用方跳过。
     *
     * @param businessKey 业务标识
     * @return 业务主键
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
     * 审批意见从 Flowable 的评论表里取最后一条。
     *
     * <p>流程状态事件只带 businessKey 与 reason —— yudao 在发事件前没有把流程变量表塞进事件，
     * 通过时 reason 恒为 null，所以不能指望事件本身携带组长填写的意见；
     * 真正的意见由 yudao 的 approveTask → commentService.createComment 写进 ACT_HI_COMMENT，
     * 这里补一次查询把它取回来。
     *
     * @param event 流程状态事件
     * @return 日志里的意见文本
     */
    private String resolveComment(BpmProcessInstanceStatusEvent event) {
        // 事件自带的 reason 只承载「驳回/取消」的由头，正常通过时恒为 null；
        // 组长真正填的审批意见由 yudao 写进 ACT_HI_COMMENT（approveTask → commentService.createComment），
        // 所以这里补一次查询，取本次流程实例最后一条评论的正文。
        return lastCommentOf(jdbcTemplate, event.getId(), "MESSAGE_");
    }

    /**
     * 取流程实例最后一条审批评论。
     *
     * <p>为什么查 ACT_HI_COMMENT 而不是看事件：Flowable 的流程结束事件
     * （{@link BpmProcessInstanceStatusEvent}）只带实例号/状态/原因/业务键，
     * 审批意见落在评论表里，事件不复述它。
     *
     * @param processInstanceId 流程实例编号
     * @param column            评论正文列名，本工程固定用 MESSAGE_（FULL_MSG_ 是 longblob，按字符串取会乱码）
     * @return 最后一条评论正文；没有评论返回 null
     */
    static String lastCommentOf(JdbcTemplate jdbcTemplate, String processInstanceId, String column) {
        if (processInstanceId == null) {
            return null;
        }
        try {
            // 两处易踩的列口径（都在 ACT_HI_COMMENT 上，实测确认）：
            // 1) TYPE_ 存的是 yudao BpmCommentTypeEnum 的字符串值——"0" 评论、"1" 审批通过、
            //    "2" 不通过、"3" 取消、"4" 退回…… 不是 Flowable 文档里那个 "comment"；
            // 2) 正文要读 MESSAGE_（varchar，已是「审批通过，原因是：xxx」这种成型句子），
            //    FULL_MSG_ 是 longblob，直接按 String 取会得到乱码。
            List<String> rows = jdbcTemplate.queryForList(
                    "SELECT " + column + " FROM ACT_HI_COMMENT WHERE PROC_INST_ID_ = ? "
                            + "ORDER BY TIME_ DESC LIMIT 1",
                    String.class, processInstanceId);
            return rows.isEmpty() ? null : rows.get(0);
        } catch (RuntimeException ex) {
            // 评论取不到不该回滚业务回写：验收结论本身是流程事件给的，评论只是备注
            log.warn("[lastCommentOf][流程实例({}) 的审批意见读取失败]", processInstanceId, ex);
            return null;
        }
    }

    /**
     * 流程结束事件不带审批人，取最后一条评论的 USER_ID_，取不到退回超管。
     *
     * @param event 流程状态事件
     * @return 操作人编号
     */
    private Long resolveOperator(BpmProcessInstanceStatusEvent event) {
        // 同上：流程结束事件不带操作人，取最后一条评论的 USER_ID_（ACT_HI_COMMENT 里是审批人）。
        Long userId = lastCommentUserIdOf(event.getId());
        return userId != null ? userId : DEFAULT_OPERATOR_USER_ID;
    }

    /**
     * 取流程实例最后一条审批评论的操作人。
     *
     * @param processInstanceId 流程实例编号
     * @return 用户编号；没有评论时返回 null
     */
    Long lastCommentUserIdOf(String processInstanceId) {
        if (processInstanceId == null) {
            return null;
        }
        try {
            List<String> rows = jdbcTemplate.queryForList(
                    "SELECT USER_ID_ FROM ACT_HI_COMMENT WHERE PROC_INST_ID_ = ? "
                            + "ORDER BY TIME_ DESC LIMIT 1",
                    String.class, processInstanceId);
            return rows.isEmpty() ? null : Long.valueOf(rows.get(0));
        } catch (RuntimeException ex) {
            log.warn("[lastCommentUserIdOf][流程实例({}) 的审批人读取失败]", processInstanceId, ex);
            return null;
        }
    }

    /**
     * 无法识别审批人时的兜底操作人：超管。
     */
    private static final Long DEFAULT_OPERATOR_USER_ID = 1L;

}