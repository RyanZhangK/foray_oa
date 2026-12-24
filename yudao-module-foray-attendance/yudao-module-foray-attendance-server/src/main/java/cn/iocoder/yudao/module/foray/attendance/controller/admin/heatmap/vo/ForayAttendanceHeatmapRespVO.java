package cn.iocoder.yudao.module.foray.attendance.controller.admin.heatmap.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 考勤热力图响应（OA-30/31）。
 *
 * <p>字段口径见 `.dsh-tmp/phase3/contracts/a2-attendance-contract.md` §2、§3。</p>
 */
@Schema(description = "管理后台 - 考勤热力图 Response VO")
@Data
public class ForayAttendanceHeatmapRespVO {

    @Schema(description = "查询开始日期", requiredMode = Schema.RequiredMode.REQUIRED, example = "2026-01-01")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate startDate;

    @Schema(description = "查询结束日期", requiredMode = Schema.RequiredMode.REQUIRED, example = "2026-12-31")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate endDate;

    @Schema(description = "今天（Asia/Shanghai）", requiredMode = Schema.RequiredMode.REQUIRED, example = "2026-06-15")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate today;

    @Schema(description = "时区", requiredMode = Schema.RequiredMode.REQUIRED, example = "Asia/Shanghai")
    private String timezone;

    @Schema(description = "目标用户编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    private Long userId;

    @Schema(description = "顶层数据来源：REALTIME / SETTLED / NONE", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "REALTIME")
    private String dataSource;

    @Schema(description = "组织成员时间线", requiredMode = Schema.RequiredMode.REQUIRED)
    private Membership membership;

    @Schema(description = "数据质量", requiredMode = Schema.RequiredMode.REQUIRED)
    private DataQuality dataQuality;

    @Schema(description = "统计摘要", requiredMode = Schema.RequiredMode.REQUIRED)
    private Summary summary;

    @Schema(description = "逐日数据", requiredMode = Schema.RequiredMode.REQUIRED)
    private List<Day> days;

    @Schema(description = "组织成员时间线")
    @Data
    public static class Membership {

        @Schema(description = "状态：ACTIVE / LEFT / UNKNOWN", example = "ACTIVE")
        private String status;

        @Schema(description = "最近一次 JOIN 业务日", example = "2026-03-02")
        @JsonFormat(pattern = "yyyy-MM-dd")
        private LocalDate joinedAt;

        @Schema(description = "当前为 LEFT 时最近一次 LEAVE 业务日", example = "2026-05-31")
        @JsonFormat(pattern = "yyyy-MM-dd")
        private LocalDate leftAt;

        @Schema(description = "来源：AUDIT / CURRENT_ONLY / UNAVAILABLE", example = "AUDIT")
        private String source;

    }

    @Schema(description = "数据质量")
    @Data
    public static class DataQuality {

        @Schema(description = "不可用快照的已结束周（按周升序）")
        private List<DegradedWeek> degradedWeeks;

        @Schema(description = "结算后实时值有差异的日期（升序）")
        private List<LocalDate> realtimeDiffDates;

    }

    @Schema(description = "降级周")
    @Data
    public static class DegradedWeek {

        @Schema(description = "周开始日期", example = "2026-06-01")
        @JsonFormat(pattern = "yyyy-MM-dd")
        private LocalDate weekStartDate;

        @Schema(description = "降级原因：DAY_ROWS_INCOMPLETE / DAY_ROW_INVALID / MINUTES_MISMATCH / WEEK_META_INVALID")
        private String reason;

        @Schema(description = "最新快照版本号", example = "2")
        private Integer calculationVersion;

        @Schema(description = "最新快照的 workedMinutes（可空）", example = "120")
        private Integer settledWorkedMinutes;

        @Schema(description = "该周实时重算总秒", example = "4200")
        private Long realtimeEffectiveSeconds;

    }

    @Schema(description = "统计摘要")
    @Data
    public static class Summary {

        @Schema(description = "出勤天数（effectiveMinutes > 0）")
        private Integer attendanceDays;

        @Schema(description = "所选范围有效秒之和")
        private Long effectiveSeconds;

        @Schema(description = "floor(effectiveSeconds / 60)")
        private Integer effectiveMinutes;

        @Schema(description = "等于 effectiveMinutes")
        private Integer actualMinutes;

        @Schema(description = "当前连续出勤天数")
        private Integer currentStreak;

        @Schema(description = "最近一次出勤日；currentStreak=0 时为 null")
        @JsonFormat(pattern = "yyyy-MM-dd")
        private LocalDate currentStreakEndDate;

        @Schema(description = "范围内最长连续出勤天数")
        private Integer longestStreak;

        @Schema(description = "平均每日有效分钟（出勤日为 0 时为 0）")
        private Integer averageDailyMinutes;

        @Schema(description = "已结束且达标周数")
        private Integer qualifiedWeeks;

        @Schema(description = "已结束且可用快照周数")
        private Integer settledWeeks;

        @Schema(description = "已结束但无可用快照周数")
        private Integer unsettledWeeks;

        @Schema(description = "未结束周数（weekEnd >= today）")
        private Integer unfinishedWeeks;

        @Schema(description = "范围内有效请假天数（非掩码）")
        private Integer leaveDays;

        @Schema(description = "今天所在自然月", example = "2026-06")
        private String month;

        @Schema(description = "本月 1 日至今天的出勤天数")
        private Integer monthAttendanceDays;

        @Schema(description = "本月 1 日至今天的有效秒之和")
        private Long monthEffectiveSeconds;

        @Schema(description = "floor(monthEffectiveSeconds / 60)")
        private Integer monthEffectiveMinutes;

    }

    @Schema(description = "逐日数据项")
    @Data
    public static class Day {

        @Schema(description = "日期", example = "2026-06-15")
        @JsonFormat(pattern = "yyyy-MM-dd")
        private LocalDate date;

        @Schema(description = "周几：1=周一…7=周日", example = "1")
        private Integer weekday;

        @Schema(description = "实际分钟（等于 effectiveMinutes）")
        private Integer actualMinutes;

        @Schema(description = "有效分钟")
        private Integer effectiveMinutes;

        @Schema(description = "有效秒（权威值）")
        private Long effectiveSeconds;

        @Schema(description = "等级 0-4")
        private Integer level;

        @Schema(description = "当日有效打卡条数（status=0）")
        private Integer punchCount;

        @Schema(description = "状态：PRESENT / LEAVE / EXCEPTION / REST_DAY / NO_DATA / NOT_JOINED / LEFT / FUTURE")
        private String status;

        @Schema(description = "是否有有效请假")
        private Boolean hasLeave;

        @Schema(description = "是否有更正打卡（source=3）")
        private Boolean hasCorrection;

        @Schema(description = "是否有计入异常")
        private Boolean hasException;

        @Schema(description = "是否休息日（周六/周日）")
        private Boolean restDay;

        @Schema(description = "是否快照口径")
        private Boolean settled;

        @Schema(description = "数据来源：SETTLED / REALTIME / NONE")
        private String dataSource;

        @Schema(description = "首次签到时间")
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
        private LocalDateTime firstCheckInAt;

        @Schema(description = "最后签退时间")
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
        private LocalDateTime lastCheckOutAt;

        @Schema(description = "实时重算有效秒")
        private Long realtimeEffectiveSeconds;

        @Schema(description = "仅 SETTLED 日：realtimeEffectiveSeconds == effectiveSeconds")
        private Boolean reconciled;

    }

}
