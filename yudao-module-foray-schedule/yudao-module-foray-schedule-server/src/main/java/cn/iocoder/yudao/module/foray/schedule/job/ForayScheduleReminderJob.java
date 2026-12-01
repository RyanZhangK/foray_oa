package cn.iocoder.yudao.module.foray.schedule.job;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.tenant.core.job.TenantJob;
import cn.iocoder.yudao.module.foray.schedule.dal.dataobject.schedule.ForayScheduleDO;
import cn.iocoder.yudao.module.foray.schedule.dal.dataobject.schedule.ForayScheduleReminderDO;
import cn.iocoder.yudao.module.foray.schedule.dal.mysql.schedule.ForayScheduleMapper;
import cn.iocoder.yudao.module.foray.schedule.dal.mysql.schedule.ForayScheduleParticipantMapper;
import cn.iocoder.yudao.module.foray.schedule.dal.mysql.schedule.ForayScheduleReminderMapper;
import cn.iocoder.yudao.module.foray.schedule.service.time.ForayScheduleStatusEnum;
import cn.iocoder.yudao.module.system.api.notify.NotifyMessageSendApi;
import cn.iocoder.yudao.module.system.api.notify.dto.NotifySendSingleToUserReqDTO;
import com.xxl.job.core.handler.annotation.XxlJob;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 日程提醒投放 Job。
 *
 * <p>这是「纯时间语义 + 提醒外挂」的落地处：主表<b>没有</b> notify 字段，是否该提醒完全由
 * 提醒表的 {@code trigger_time + status} 决定。所以本类只做三件事：
 * <ol>
 *   <li>捞到点的提醒编号（{@link ForayScheduleReminderMapper#selectDueIds}）；</li>
 *   <li>对每条<b>先抢占</b>（{@code 待发送 → 发送中}），抢到才发——这是幂等的关键，
 *       多实例并行、任务重跑、Job 手动触发都只会有一个赢家；</li>
 *   <li>发成功就置已发送，失败就登记下次重试时刻；重试耗尽则停在失败态等人工处理。</li>
 * </ol>
 *
 * <p>另外两个兜底：
 * <ul>
 *   <li>发送前复核日程仍「有效且未被改期」——抢占与发送之间可能刚被人取消或改期；</li>
 *   <li>把卡在「发送中」超过阈值的记录拉回「待发送」——进程崩溃不会让提醒永远丢失。</li>
 * </ul>
 *
 * @author foray
 */
@Component
@Slf4j
public class ForayScheduleReminderJob {

    /**
     * 每轮最多处理条数：防止单次任务跑太久超过调度周期。
     */
    private static final int BATCH_SIZE = 200;

    /**
     * 失败重试上限：超过后停在「失败」态，等人工介入，避免无限重试打爆通知通道。
     */
    private static final int MAX_RETRY = 3;

    /**
     * 重试退避（分钟）：第 1/2/3 次重试分别等 1/5/15 分钟，避免通知服务抖动时立即再失败。
     */
    private static final int[] RETRY_DELAY_MINUTES = {1, 5, 15};

    /**
     * 「发送中」超时阈值：超过这个时长仍未回写状态，视为进程崩溃遗留，回收为待发送。
     */
    private static final long SENDING_TIMEOUT_MINUTES = 10;

    /**
     * 外挂通知的模板编码（在 system 模块的通知模板里配置）。
     */
    static final String NOTIFY_TEMPLATE_CODE = "foray_schedule_reminder";

    @Resource
    private ForayScheduleReminderMapper reminderMapper;

    @Resource
    private ForayScheduleMapper scheduleMapper;

    @Resource
    private ForayScheduleParticipantMapper participantMapper;

    @Resource
    private NotifyMessageSendApi notifyMessageSendApi;

    @XxlJob("forayScheduleReminderJob")
    @TenantJob
    public String execute() {
        LocalDateTime now = LocalDateTime.now();
        // 先回收超时未回写的「发送中」，再捞候选：否则这些记录会一直卡住，既不重发也不失败
        int recycled = reminderMapper.resetStuckSending(now, now.minusMinutes(SENDING_TIMEOUT_MINUTES));
        if (recycled > 0) {
            log.warn("[execute][回收 {} 条超时的发送中提醒]", recycled);
        }

        List<Long> dueIds = reminderMapper.selectDueIds(now, MAX_RETRY, BATCH_SIZE);
        if (dueIds == null || dueIds.isEmpty()) {
            return "本次没有到点提醒";
        }
        int success = 0;
        int skipped = 0;
        int failed = 0;
        for (Long id : dueIds) {
            // 抢占失败 = 别人抢先（多实例 / 手动重跑），静默跳过，绝不能再发一次
            if (reminderMapper.claim(id, now, MAX_RETRY) != 1) {
                skipped++;
                continue;
            }
            try {
                if (send(id, now)) {
                    success++;
                } else {
                    failed++;
                }
            } catch (Exception ex) {
                // 单条异常不能中断整批：其它人的提醒还要发
                log.error("[execute][提醒({}) 投放异常]", id, ex);
                handleFailure(id, now, ex.getMessage());
                failed++;
            }
        }
        return String.format("到点 %d 条，成功 %d 条，失败 %d 条，跳过 %d 条", dueIds.size(), success, failed, skipped);
    }

    /**
     * @return 是否发送成功
     */
    private boolean send(Long reminderId, LocalDateTime now) {
        ForayScheduleReminderDO reminder = reminderMapper.selectById(reminderId);
        if (reminder == null) {
            // 抢占后被人逻辑删除（改期重建）：回到失败态让后续逻辑自然收尾，不静默成功
            reminderMapper.markFailedGiveUp(reminderId, "提醒记录已不存在", now);
            return false;
        }
        ForayScheduleDO schedule = scheduleMapper.selectById(reminder.getScheduleId());
        // 发送前复核：抢占到发送之间，日程可能刚被取消或改期
        if (schedule == null || !ForayScheduleStatusEnum.isEffective(schedule.getStatus())) {
            reminderMapper.markFailedGiveUp(reminderId, "日程已取消或已删除", now);
            log.info("[send][提醒({}) 因日程失效而放弃发送]", reminderId);
            return false;
        }
        List<Long> receivers = participantMapper.selectUserIdsByScheduleId(reminder.getScheduleId());
        if (receivers == null || receivers.isEmpty()) {
            reminderMapper.markFailedGiveUp(reminderId, "日程没有可通知的参与人", now);
            return false;
        }

        boolean allSuccess = true;
        String lastError = null;
        for (Long userId : receivers) {
            try {
                NotifySendSingleToUserReqDTO reqDTO = new NotifySendSingleToUserReqDTO();
                reqDTO.setUserId(userId);
                reqDTO.setTemplateCode(NOTIFY_TEMPLATE_CODE);
                reqDTO.setTemplateParams(templateParams(schedule));
                CommonResult<Long> result = notifyMessageSendApi.sendSingleMessageToAdmin(reqDTO);
                // Feign 返回包装体：业务失败不会抛异常，必须显式判断
                if (result == null || result.isError()) {
                    allSuccess = false;
                    lastError = result == null ? "通知服务返回空" : result.getMsg();
                }
            } catch (Exception ex) {
                // 一个人失败不影响其他人：提醒是「尽力通知」，不是分布式事务
                allSuccess = false;
                lastError = ex.getMessage();
                log.warn("[send][提醒({}) 通知用户({}) 失败]", reminderId, userId, ex);
            }
        }
        if (allSuccess) {
            reminderMapper.markSent(reminderId, now);
            return true;
        }
        handleFailure(reminderId, now, lastError);
        return false;
    }

    private void handleFailure(Long reminderId, LocalDateTime now, String error) {
        ForayScheduleReminderDO reminder = reminderMapper.selectById(reminderId);
        int retryCount = reminder == null || reminder.getRetryCount() == null ? 0 : reminder.getRetryCount();
        if (retryCount >= MAX_RETRY) {
            reminderMapper.markFailedGiveUp(reminderId, truncate(error), now);
            log.error("[handleFailure][提醒({}) 重试耗尽，停发：{}]", reminderId, error);
            return;
        }
        int delay = RETRY_DELAY_MINUTES[Math.min(retryCount, RETRY_DELAY_MINUTES.length - 1)];
        reminderMapper.markFailed(reminderId, now.plusMinutes(delay), truncate(error), now);
    }

    private static Map<String, Object> templateParams(ForayScheduleDO schedule) {
        Map<String, Object> params = new HashMap<>(8);
        params.put("scheduleId", schedule.getId());
        params.put("name", schedule.getName());
        params.put("startTime", schedule.getStartTime() == null ? "" : schedule.getStartTime().toString());
        params.put("endTime", schedule.getEndTime() == null ? "" : schedule.getEndTime().toString());
        params.put("type", schedule.getType());
        params.put("precision", schedule.getPrecision());
        return params;
    }

    /**
     * 错误信息落库要截断：某些驱动异常会带上整条 SQL，几千字符塞进 last_error 会让表膨胀。
     */
    private static String truncate(String error) {
        if (error == null) {
            return null;
        }
        return error.length() <= 500 ? error : error.substring(0, 500);
    }

}