package cn.iocoder.yudao.module.foray.schedule.service.reminder;

import cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo.ForayScheduleReminderCreateReqVO;
import cn.iocoder.yudao.module.foray.schedule.dal.dataobject.schedule.ForayScheduleDO;
import cn.iocoder.yudao.module.foray.schedule.dal.dataobject.schedule.ForayScheduleReminderDO;
import jakarta.validation.Valid;

import java.util.List;

/**
 * 日程提醒 Service。
 *
 * <p>提醒的全部真值都在独立表 {@code foray_schedule_reminder} 里；
 * <b>日程主表没有任何 notify 字段</b>——想「关掉提醒」就是删掉 / 取消提醒记录，
 * 不存在「主表说提醒、提醒表说别提醒」这种双写。
 *
 * <p>什么时候重建提醒：
 * <ul>
 *   <li>新建日程：按默认提前量建一条；</li>
 *   <li>改时间 / 改精度：旧提醒全部取消，按新的截止边界重建（同一事务，主行加锁）；</li>
 *   <li>取消 / 删除日程：旧提醒全部取消，不再发；</li>
 *   <li>改负责人或参与人：<b>不重建</b>——触发时刻没变，收件人是发送时现算的。</li>
 * </ul>
 *
 * @author foray
 */
public interface ForayScheduleReminderService {

    /**
     * 拿到日程的截止边界（毫秒）：纯日期 = 次日 00:00，精确时刻 = 结束时刻。
     *
     * <p>这个边界是全模块唯一的「什么时候算到期」口径，供逾期判定 / 临期提示 / 提醒倒推共用。
     */
    Long getDueBoundaryMillis(ForayScheduleDO schedule);

    /**
     * 按默认提前量重建该日程的全部提醒（先取消旧的，再按当前截止边界建新的）。
     */
    void rebuildReminder(ForayScheduleDO schedule);

    /**
     * 取消该日程的全部待发提醒（日程取消 / 删除时调用）。
     */
    void cancelReminderByScheduleId(Long scheduleId);

    Long createReminder(@Valid ForayScheduleReminderCreateReqVO createReqVO);

    /**
     * 按「日程 + 提醒」双主键删除：只拿提醒编号删除会让越权者把别人的提醒当参数试。
     */
    void deleteReminder(Long scheduleId, Long id);

    List<ForayScheduleReminderDO> getReminderListByScheduleId(Long scheduleId);

    ForayScheduleReminderDO getReminder(Long id);

}