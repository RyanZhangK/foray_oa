package cn.iocoder.yudao.module.foray.attendance.api;

import lombok.Data;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 周结算结论（对外只读 DTO）。
 *
 * <p>字段是 {@code foray_attendance_weekly_summary} 最新版本的镜像，不含 fingerprint 之类内部字段。
 */
@Data
public class ForayAttendanceWeekDTO implements Serializable {

    /**
     * 用户编号
     */
    private Long userId;
    /**
     * 考勤周周一
     */
    private LocalDate weekStartDate;
    /**
     * 考勤周周日
     */
    private LocalDate weekEndDate;
    /**
     * 本周有效时长（小时，四位小数）
     */
    private BigDecimal workedHours;
    /**
     * 周要求（分钟）
     */
    private Integer requiredMinutesPerWeek;
    /**
     * 是否达标（整周请假记为达标）
     */
    private Boolean metRequired;
    /**
     * 是否整周请假
     */
    private Boolean onLeave;
    /**
     * 请假天数
     */
    private Integer leaveDays;
    /**
     * 异常天数（缺签退等）
     */
    private Integer anomalyDays;
    /**
     * 结算版本号，越大越新
     */
    private Integer calculationVersion;

}
