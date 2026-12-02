package cn.iocoder.yudao.module.foray.schedule.service.reminder;

import cn.iocoder.yudao.module.foray.schedule.dal.dataobject.schedule.ForayScheduleDO;
import cn.iocoder.yudao.module.foray.schedule.dal.dataobject.schedule.ForayScheduleReminderDO;
import cn.iocoder.yudao.module.foray.schedule.dal.mysql.schedule.ForayScheduleReminderMapper;
import cn.iocoder.yudao.module.foray.schedule.dal.mysql.schedule.ForayScheduleMapper;
import cn.iocoder.yudao.module.foray.schedule.enums.ForayReminderStatusEnum;
import cn.iocoder.yudao.module.foray.schedule.service.schedule.ForaySchedulePermissionService;
import cn.iocoder.yudao.module.foray.schedule.service.schedule.ForayScheduleTimeHelper;
import cn.iocoder.yudao.module.foray.schedule.service.time.ForayDueRule;
import cn.iocoder.yudao.module.foray.schedule.service.time.ForayTimePrecisionEnum;
import cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo.ForayScheduleReminderCreateReqVO;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.foray.schedule.enums.ErrorCodeConstants.SCHEDULE_REMINDER_ADVANCE_INVALID;
import static cn.iocoder.yudao.module.foray.schedule.enums.ErrorCodeConstants.SCHEDULE_REMINDER_NOT_EXISTS;
import static cn.iocoder.yudao.module.foray.schedule.enums.ErrorCodeConstants.SCHEDULE_REMINDER_SEQUENCE_CONFLICT;
import static cn.iocoder.yudao.module.foray.schedule.enums.ErrorCodeConstants.SCHEDULE_TIME_REQUIRED;

/**
 * 日程提醒 Service 实现。
 *
 * <p>所有对外方法进入时都只做一件事：<b>把提醒换算成「按截止边界倒推的触发时刻」</b>。
 * 主表没有 notify 字段这件事在这里体现得最直接——{@link #getDueBoundaryMillis}
 * 只读日程的时间列，不读任何「是否提醒」列。
 *
 * @author foray
 */
@Service
@Slf4j
public class ForayScheduleReminderServiceImpl implements ForayScheduleReminderService {

    /**
     * 默认提前量（分钟）：准点提醒。需求里没有指定默认值，取 0 表示「到点才提醒」，
     * 由用户在详情里自行加「提前 1 天 / 1 小时」的额外提醒。
     */
    static final int DEFAULT_ADVANCE_MINUTES = 0;

    /**
     * 删除提醒时给 {@code sequence_key} 加的后缀格式。
     *
     * <p>精确到毫秒：同一秒内删除两次也不会撞唯一键（{@code uk_schedule_advance} 是
     * {@code (sequence_key, deleted)}）。
     */
    private static final DateTimeFormatter DELETE_SUFFIX_FORMATTER =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");

    @Resource
    private ForayScheduleReminderMapper reminderMapper;

    @Resource
    private ForaySchedulePermissionService permissionService;

    @Resource
    private ForayScheduleMapper scheduleMapper;

    @Override
    public Long getDueBoundaryMillis(ForayScheduleDO schedule) {
        if (schedule == null || schedule.getEndTime() == null) {
            return null;
        }
        ForayTimePrecisionEnum precision = ForayTimePrecisionEnum.of(schedule.getPrecision());
        // 纯日期：边界取「结束日的次日 00:00」——这一天结束前都还没到期（与旧 ForayDueRule 一致）
        // 精确时刻：边界就是结束时刻本身
        return ForayDueRule.dueBoundary(schedule.getEndTime().toLocalDate(),
                precision == ForayTimePrecisionEnum.EXACT_TIME ? schedule.getEndTime() : null, precision);
    }

    @Override
    public void rebuildReminder(ForayScheduleDO schedule) {
        if (schedule == null || schedule.getId() == null) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        // 先取消旧的：即便后面建新失败，也不会出现「旧提醒还在、时间已经改了」的错发
        reminderMapper.cancelByScheduleId(schedule.getId(), now);
        Long boundary = getDueBoundaryMillis(schedule);
        if (boundary == null) {
            log.warn("[rebuildReminder][日程({}) 缺少结束时间，跳过建提醒]", schedule.getId());
            return;
        }
        createReminderInternal(schedule.getId(), DEFAULT_ADVANCE_MINUTES, boundary, now);
    }

    @Override
    public void cancelReminderByScheduleId(Long scheduleId) {
        if (scheduleId == null) {
            return;
        }
        reminderMapper.cancelByScheduleId(scheduleId, LocalDateTime.now());
    }

    @Override
    public Long createReminder(ForayScheduleReminderCreateReqVO createReqVO) {
        validateAdvance(createReqVO.getAdvanceMinutes());
        ForayScheduleDO schedule = scheduleMapper.selectById(createReqVO.getScheduleId());
        permissionService.validateWrite(schedule, currentUserId());
        Long boundary = getDueBoundaryMillis(schedule);
        if (boundary == null) {
            throw exception(SCHEDULE_TIME_REQUIRED);
        }
        if (Boolean.FALSE.equals(createReqVO.getEnabled())) {
            // 停用语义：登记一条已取消记录，便于审计「曾经配过但这个提醒关掉了」
            return doCreateReminder(schedule.getId(), createReqVO.getAdvanceMinutes(), boundary,
                    ForayReminderStatusEnum.CANCELLED.getStatus(), false);
        }
        return createReminderInternal(schedule.getId(), createReqVO.getAdvanceMinutes(), boundary, LocalDateTime.now());
    }

    @Override
    public void deleteReminder(Long scheduleId, Long id) {
        ForayScheduleDO schedule = scheduleMapper.selectById(scheduleId);
        permissionService.validateWrite(schedule, currentUserId());
        ForayScheduleReminderDO reminder = validateReminderExists(scheduleId, id);
        ForayScheduleReminderDO update = new ForayScheduleReminderDO();
        update.setId(id);
        update.setStatus(ForayReminderStatusEnum.CANCELLED.getStatus());
        // 唯一键是 (sequence_key, deleted)：只置取消状态而不释放 sequence_key，
        // 会让「同日程同提前量」被删掉再建时撞键。这里把键让出去，旧行从此与键无关。
        // 后缀用「时间戳+主键」：同一个键被删多次时主键不同才能保证每次都不撞。
        update.setSequenceKey(reminder.getSequenceKey() + "#"
                + LocalDateTime.now().format(DELETE_SUFFIX_FORMATTER) + "#" + reminder.getId());
        reminderMapper.updateById(update);
    }

    @Override
    public List<ForayScheduleReminderDO> getReminderListByScheduleId(Long scheduleId) {
        ForayScheduleDO schedule = scheduleMapper.selectById(scheduleId);
        permissionService.validateRead(schedule, currentUserId());
        return reminderMapper.selectListByScheduleId(scheduleId);
    }

    @Override
    public ForayScheduleReminderDO getReminder(Long id) {
        ForayScheduleReminderDO reminder = reminderMapper.selectById(id);
        if (reminder == null) {
            return null;
        }
        ForayScheduleDO schedule = scheduleMapper.selectById(reminder.getScheduleId());
        permissionService.validateRead(schedule, currentUserId());
        return reminder;
    }

    // ==================== 内部方法 ====================

    /**
     * 建提醒的核心：先撞唯一键检查（同日程同提前量只允许一条有效），再算触发时刻落库。
     *
     * <p>触发时刻 = {@link ForayDueRule#reminderTriggerTime 截止边界 - 提前分钟}。
     * 用同一个边界函数而不是另写一套倒推，保证「到期判定」和「提醒时刻」永远同步。
     */
    private Long createReminderInternal(Long scheduleId, Integer advanceMinutes, Long boundary, LocalDateTime now) {
        return doCreateReminder(scheduleId, advanceMinutes, boundary,
                ForayReminderStatusEnum.PENDING.getStatus(), true);
    }

    /**
     * @param checkConflict 是否检查「同日程同提前量已存在」。重建时不做检查：
     *                      重建前已把旧提醒全部取消，历史同提前量记录本就不再发送。
     */
    private Long doCreateReminder(Long scheduleId, Integer advanceMinutes, Long boundary, Integer status,
                                  boolean checkConflict) {
        if (checkConflict && reminderMapper.selectPendingList(scheduleId).stream()
                .anyMatch(item -> advanceMinutes.equals(item.getAdvanceMinutes()))) {
            throw exception(SCHEDULE_REMINDER_SEQUENCE_CONFLICT);
        }
        Long triggerMillis = ForayDueRule.reminderTriggerTime(boundary, advanceMinutes);
        LocalDateTime triggerTime = ForayScheduleTimeHelper.toLocalDateTime(triggerMillis);
        ForayScheduleReminderDO reminder = new ForayScheduleReminderDO();
        reminder.setScheduleId(scheduleId);
        reminder.setAdvanceMinutes(advanceMinutes);
        reminder.setTriggerTime(triggerTime);
        reminder.setStatus(status);
        reminder.setRetryCount(0);
        reminder.setSequenceKey(scheduleId + "_" + advanceMinutes);
        reminderMapper.insert(reminder);
        log.info("[doCreateReminder][日程({}) 建立提醒({})，提前 {} 分钟，触发于 {}]",
                scheduleId, reminder.getId(), advanceMinutes, triggerTime);
        return reminder.getId();
    }

    private ForayScheduleReminderDO validateReminderExists(Long scheduleId, Long id) {
        ForayScheduleReminderDO reminder = reminderMapper.selectById(id);
        // 「不存在」与「存在但不属于该日程」合并成一个错误：避免把别人的提醒编号当探测口
        if (reminder == null || !reminder.getScheduleId().equals(scheduleId)) {
            throw exception(SCHEDULE_REMINDER_NOT_EXISTS);
        }
        return reminder;
    }

    private void validateAdvance(Integer advanceMinutes) {
        if (advanceMinutes == null || advanceMinutes < 0 || advanceMinutes > 43200) {
            throw exception(SCHEDULE_REMINDER_ADVANCE_INVALID);
        }
    }

    private static Long currentUserId() {
        return cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId();
    }

}