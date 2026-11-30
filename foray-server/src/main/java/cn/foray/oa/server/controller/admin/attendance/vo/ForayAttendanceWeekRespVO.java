package cn.foray.oa.server.controller.admin.attendance.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 本人某一周的考勤周视图。
 *
 * <p>{@code hours} 与 {@code ok} 都是现算结果（调 {@code ForayAttendanceCalculator.calcWeek}），
 * 与周结算 Job 落库用的是同一个函数，所以「页面看到的」和「夜里落盘的」不会打架。
 * {@code settledHours} 是库里已经结算过的数值，只在排障时要看，供页面区分「算得准不准」。
 */
@Schema(description = "管理后台 - 本人考勤周视图")
@Data
public class ForayAttendanceWeekRespVO {

    @Schema(description = "用户编号", example = "285")
    private Long userId;

    @Schema(description = "考勤周起点（周一）", example = "2026-11-30")
    private LocalDate weekStart;

    @Schema(description = "考勤周终点（周日，含）", example = "2026-12-06")
    private LocalDate weekEnd;

    @Schema(description = "本周绝对值时长", example = "31.5000")
    private BigDecimal hours;

    @Schema(description = "周初时长快照", example = "0.0000")
    private BigDecimal weekBase;

    @Schema(description = "本周增量（hours - weekBase）", example = "31.5000")
    private BigDecimal weekHours;

    @Schema(description = "达标阈值", example = "30")
    private BigDecimal threshold;

    @Schema(description = "本周是否达标（严格大于 30 小时；整周请假记为达标）", example = "true")
    private Boolean ok;

    @Schema(description = "是否整周请假", example = "false")
    private Boolean onLeave;

    @Schema(description = "请假天数", example = "0")
    private Integer leaveDays;

    @Schema(description = "异常天数（签了到没签退）", example = "0")
    private Integer anomalyCount;

    @Schema(description = "上周时长", example = "28.0000")
    private BigDecimal lastWeekHours;

    @Schema(description = "上周是否达标")
    private Boolean lastWeekOk;

    @Schema(description = "库里已结算的时长；本周尚未结算为 null")
    private BigDecimal settledHours;

    @Schema(description = "逐日明细（周一 → 周日，共 7 行）")
    private List<ForayAttendanceDayRespVO> days;

}