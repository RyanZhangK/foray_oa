package cn.iocoder.yudao.module.foray.schedule.api.reminder.dto;

import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 日程提醒 DTO（只读）。
 *
 * <p>用于排查「为什么没收到提醒」：外部系统按编号或按日程查提醒的执行轨迹。
 *
 * @author foray
 */
@Data
public class ForayScheduleReminderRespDTO implements Serializable {

    private Long id;

    private Long scheduleId;

    /**
     * 提醒提前分钟数（相对截止边界倒推）
     */
    private Integer advanceMinutes;

    /**
     * 触发时刻
     */
    private LocalDateTime triggerTime;

    /**
     * 状态：0 待发送 / 1 发送中 / 2 已发送 / 3 发送失败 / 4 已取消
     */
    private Integer status;

    /**
     * 已重试次数
     */
    private Integer retryCount;

    /**
     * 下次重试时刻
     */
    private LocalDateTime nextRetryTime;

    /**
     * 最近一次错误
     */
    private String lastError;

    /**
     * 发送成功时刻
     */
    private LocalDateTime sentTime;

}