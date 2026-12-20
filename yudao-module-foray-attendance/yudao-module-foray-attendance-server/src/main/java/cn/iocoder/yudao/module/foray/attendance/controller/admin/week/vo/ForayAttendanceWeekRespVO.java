package cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 一周考勤视图 Response VO。
 *
 * <p>这是「打卡 → 工时核算 → 出勤要求」的最终呈现：本周每次结算的结论 + 逐日明细 + 本周请假 + 本周值日。
 * 数据一律来自已落库的结算快照（{@code foray_attendance_weekly_summary}），不在这里现算——
 * 页面看到的数字必须与周结算跑出来的数字完全一致，否则用户会和报表吵架。
 */
@Schema(description = "管理后台 - 考勤周视图 Response VO")
@Data
public class ForayAttendanceWeekRespVO {

    @Schema(description = "用户编号", example = "1")
    private Long userId;

    @Schema(description = "考勤周周一", example = "2026-11-30")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate weekStartDate;

    @Schema(description = "考勤周周日", example = "2026-12-06")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate weekEndDate;

    @Schema(description = "本周是否已达结算（无结算快照时为 false，前端应提示「本周待结算」）", example = "true")
    private Boolean settled;

    @Schema(description = "最新结算版本编号", example = "1024")
    private Long summaryId;

    @Schema(description = "结算版本号", example = "1")
    private Integer calculationVersion;

    @Schema(description = "本周有效小时数", example = "32.5000")
    private BigDecimal workedHours;

    @Schema(description = "本周有效分钟数", example = "1950")
    private Integer workedMinutes;

    @Schema(description = "本周出勤要求（分钟，结算时规则快照；请假折算后的实际阈值）", example = "1440")
    private Integer requiredMinutesPerWeek;

    /**
     * 以下 5 个字段是「阈值分级」新增的（契约 §3），既有字段语义不变：
     * {@code requiredMinutesPerWeek} 仍是<b>折算后的实际阈值</b>，{@code baseRequiredMinutes} 与它并列，是档位原值。
     */

    @Schema(description = "本周命中的档位键", example = "default")
    private String grade;

    @Schema(description = "命中依据：ALL / USER:12 / DEPT:103（历史行未记录时为 null）", example = "ALL")
    private String matchedBy;

    @Schema(description = "达标判定口径：gte（大于等于，当前）/ gt（严格大于，已废弃）；未记录时为 null",
            example = "gte")
    private String caliber;

    @Schema(description = "口径的展示文案（与 caliber 成对出现；未记录时为 null）", example = "大于等于")
    private String caliberDesc;

    @Schema(description = "档位原值（未按请假折算，分钟）", example = "1800")
    private Integer baseRequiredMinutes;

    @Schema(description = "本周工作日（周一~周五）请假天数", example = "1")
    private Integer leaveWorkdays;

    @Schema(description = "命中的规则编号，兜底时为 0", example = "1")
    private Long ruleId;

    @Schema(description = "本周出勤要求（小时）", example = "30.0000")
    private BigDecimal requiredHours;

    @Schema(description = "是否达标（整周请假记为达标）", example = "true")
    private Boolean metRequired;

    /**
     * OA-11b 契约 §5：明确「实际、有效、目标、缺口、达标」三口径。
     * {@code actualMinutes}/{@code effectiveMinutes} 与既有 {@code workedMinutes} 同源（本系统异常会话按 0 计），
     * {@code targetMinutes} 即折算后的 {@code requiredMinutesPerWeek}，{@code gapMinutes = max(target - effective, 0)}，
     * {@code qualified = effective >= target}。旧快照缺 {@code workedMinutes} 时读侧用 {@code workedHours} 换算，不冒充 0。
     */
    @Schema(description = "实际分钟数（含生效更正、排除作废后的有效配对时长）", example = "1200")
    private Integer actualMinutes;

    @Schema(description = "有效分钟数（实际中按现行结算规则计入的时长）", example = "900")
    private Integer effectiveMinutes;

    @Schema(description = "目标分钟数（本周要求，按请假折算后的阈值）", example = "960")
    private Integer targetMinutes;

    @Schema(description = "缺口分钟数 max(目标 − 有效, 0)", example = "60")
    private Integer gapMinutes;

    @Schema(description = "是否达标（有效 ≥ 目标）", example = "false")
    private Boolean qualified;

    @Schema(description = "是否整周请假", example = "false")
    private Boolean onLeave;

    @Schema(description = "请假天数", example = "1")
    private Integer leaveDays;

    @Schema(description = "异常天数", example = "0")
    private Integer anomalyDays;

    @Schema(description = "打卡集合指纹", example = "a3f1…")
    private String punchFingerprint;

    @Schema(description = "结算来源：1 定时任务 / 2 手动", example = "1")
    private Integer settlementSource;

    @Schema(description = "结算时间", example = "2026-12-07 02:00:00")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime settledAt;

    @Schema(description = "读时自动结算场景：1 正常周结算 / 3 变更重算；未产生新版本时为空", example = "1")
    private Integer settleScene;

    @Schema(description = "逐日明细")
    private List<DayRow> days;

    @Schema(description = "本周请假日期", example = "[\"2026-12-02\"]")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private List<LocalDate> leaveDates;

    @Schema(description = "本周值日人员（按日优先，缺省回落按星期）", example = "[1,2]")
    private List<Long> dutyUserIds;

    /**
     * 单日明细。
     */
    @Schema(description = "管理后台 - 考勤单日明细")
    @Data
    public static class DayRow {

        @Schema(description = "业务日期", example = "2026-12-01")
        @JsonFormat(pattern = "yyyy-MM-dd")
        private LocalDate workDate;

        @Schema(description = "星期（1=周一 … 7=周日）", example = "2")
        private Integer weekday;

        @Schema(description = "该日有效小时数", example = "8.5000")
        private BigDecimal workedHours;

        @Schema(description = "该日异常会话数（缺签退）", example = "0")
        private Integer anomalySessions;

        @Schema(description = "该日最早签到", example = "2026-12-01 09:00:00")
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
        private LocalDateTime firstCheckInAt;

        @Schema(description = "该日最晚签退", example = "2026-12-01 18:30:00")
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
        private LocalDateTime lastCheckOutAt;

        @Schema(description = "该日是否请假", example = "false")
        private Boolean onLeave;

    }

}
