package cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

import static cn.iocoder.yudao.framework.common.util.date.DateUtils.FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND;
import static cn.iocoder.yudao.framework.common.util.date.DateUtils.TIME_ZONE_DEFAULT;

/**
 * 日程提醒响应 VO。
 *
 * <p>暴露 {@link #retryCount} / {@link #nextRetryTime} / {@link #lastError}，是为了让运维能直接回答
 * 「这条提醒为什么没发出去」——只给一个状态码是不够的。
 *
 * @author foray
 */
@Data
@Schema(description = "管理后台 - 日程提醒 Response VO")
public class ForayScheduleReminderRespVO {

    @Schema(description = "提醒编号", example = "1")
    private Long id;

    @Schema(description = "日程编号", example = "1024")
    private Long scheduleId;

    @Schema(description = "提前分钟数", example = "60")
    private Integer advanceMinutes;

    @Schema(description = "触发时刻", example = "2026-03-01 08:00:00")
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, timezone = TIME_ZONE_DEFAULT)
    private LocalDateTime triggerTime;

    @Schema(description = "状态：0 待发送 / 1 发送中 / 2 已发送 / 3 发送失败 / 4 已取消", example = "0")
    private Integer status;

    @Schema(description = "状态名", example = "待发送")
    private String statusName;

    @Schema(description = "已重试次数", example = "0")
    private Integer retryCount;

    @Schema(description = "下次重试时刻")
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, timezone = TIME_ZONE_DEFAULT)
    private LocalDateTime nextRetryTime;

    @Schema(description = "最近一次失败原因", example = "notify gateway timeout")
    private String lastError;

    @Schema(description = "发送成功时刻")
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, timezone = TIME_ZONE_DEFAULT)
    private LocalDateTime sentTime;

}