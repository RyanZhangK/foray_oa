package cn.iocoder.yudao.module.foray.attendance.controller.admin.heatmap.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 考勤日详情响应（OA-30/31）。
 *
 * <p>字段口径见 `.dsh-tmp/phase3/contracts/a2-attendance-contract.md` §4。</p>
 */
@Schema(description = "管理后台 - 考勤日详情 Response VO")
@Data
public class ForayAttendanceHeatmapDayRespVO {

    @Schema(description = "目标用户编号")
    private Long userId;

    @Schema(description = "日期", example = "2026-06-15")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate date;

    @Schema(description = "周几：1=周一…7=周日")
    private Integer weekday;

    @Schema(description = "今天（Asia/Shanghai）", example = "2026-06-15")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate today;

    @Schema(description = "时区", example = "Asia/Shanghai")
    private String timezone;

    @Schema(description = "状态：PRESENT / LEAVE / EXCEPTION / REST_DAY / NO_DATA / NOT_JOINED / LEFT / FUTURE")
    private String status;

    @Schema(description = "数据来源：SETTLED / REALTIME / NONE")
    private String dataSource;

    @Schema(description = "等级 0-4")
    private Integer level;

    @Schema(description = "最新快照版本（无快照 null）")
    private Integer calculationVersion;

    @Schema(description = "实际分钟（等于 effectiveMinutes）")
    private Integer actualMinutes;

    @Schema(description = "有效分钟")
    private Integer effectiveMinutes;

    @Schema(description = "有效秒（权威值）")
    private Long effectiveSeconds;

    @Schema(description = "实时重算有效秒")
    private Long realtimeEffectiveSeconds;

    @Schema(description = "仅 SETTLED 日：realtimeEffectiveSeconds == effectiveSeconds")
    private Boolean reconciled;

    @Schema(description = "当日有效打卡条数（status=0）")
    private Integer punchCount;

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

    @Schema(description = "首次签到时间")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime firstCheckInAt;

    @Schema(description = "最后签退时间")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime lastCheckOutAt;

    @Schema(description = "所在周")
    private Week week;

    @Schema(description = "组织成员时间线")
    private Membership membership;

    @Schema(description = "当日全部状态打卡（含作废）")
    private List<Punch> punches;

    @Schema(description = "当前有效会话中与目标日相关的会话")
    private List<Session> sessions;

    @Schema(description = "当日已生效请假")
    private List<Leave> leaves;

    @Schema(description = "当日补卡申请（全状态）")
    private List<Correction> corrections;

    @Schema(description = "异常清单")
    private List<ExceptionEntry> exceptions;

    @Schema(description = "异常处理入口（无异常为 null）")
    private ExceptionRef exception;

    @Schema(description = "所在周")
    @Data
    public static class Week {

        @Schema(description = "周开始日期")
        @JsonFormat(pattern = "yyyy-MM-dd")
        private LocalDate weekStartDate;

        @Schema(description = "周结束日期")
        @JsonFormat(pattern = "yyyy-MM-dd")
        private LocalDate weekEndDate;

        @Schema(description = "该周是否存在可用快照")
        private Boolean settled;

        @Schema(description = "该周数据来源：SETTLED / REALTIME")
        private String dataSource;

        @Schema(description = "该周最新快照版本（无快照 null）")
        private Integer calculationVersion;

        @Schema(description = "该周最新快照落库时间")
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
        private LocalDateTime settledAt;

    }

    @Schema(description = "组织成员时间线")
    @Data
    public static class Membership {

        @Schema(description = "状态：ACTIVE / LEFT / UNKNOWN")
        private String status;

        @Schema(description = "最近一次 JOIN 业务日")
        @JsonFormat(pattern = "yyyy-MM-dd")
        private LocalDate joinedAt;

        @Schema(description = "当前为 LEFT 时最近一次 LEAVE 业务日")
        @JsonFormat(pattern = "yyyy-MM-dd")
        private LocalDate leftAt;

        @Schema(description = "来源：AUDIT / CURRENT_ONLY / UNAVAILABLE")
        private String source;

    }

    @Schema(description = "打卡记录")
    @Data
    public static class Punch {

        private Long id;

        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
        private LocalDateTime punchTime;

        @Schema(description = "1 签到 / 2 签退")
        private Integer punchType;

        @Schema(description = "来源：1 WEB / 2 考勤机 / 3 更正 / 4 管理员")
        private Integer source;

        @Schema(description = "状态：0 有效 / 1 作废")
        private Integer status;

        private Long correctedFromId;

        private String correctionNote;

    }

    @Schema(description = "考勤会话（跨日/跨周完整区间）")
    @Data
    public static class Session {

        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
        private LocalDateTime checkInAt;

        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
        private LocalDateTime checkOutAt;

        @Schema(description = "VALID / OPEN / ORPHAN / INVALID")
        private String state;

        @Schema(description = "整个会话秒数")
        private Long durationSeconds;

        @Schema(description = "归属本日的区间起点")
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
        private LocalDateTime startAt;

        @Schema(description = "归属本日的区间终点")
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
        private LocalDateTime endAt;

        @Schema(description = "归属本日的秒数")
        private Long attributedSeconds;

    }

    @Schema(description = "请假记录")
    @Data
    public static class Leave {

        private Long id;

        @JsonFormat(pattern = "yyyy-MM-dd")
        private LocalDate leaveDate;

        @Schema(description = "请假类型：1 事假 / 2 病假 / 3 公出 / 4 其他")
        private Integer leaveKind;

        private String reason;

    }

    @Schema(description = "补卡申请")
    @Data
    public static class Correction {

        private Long id;

        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
        private LocalDateTime punchTime;

        @Schema(description = "1 签到 / 2 签退")
        private Integer punchType;

        @Schema(description = "申请状态：PENDING/APPROVED/REJECTED/CANCELED")
        private String status;

        private String reason;

        private Long originalPunchId;

        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
        private LocalDateTime createdAt;

    }

    @Schema(description = "异常项")
    @Data
    public static class ExceptionEntry {

        @Schema(description = "MISSING_CHECKOUT / ORPHAN_CHECK_OUT")
        private String type;

        @Schema(description = "是否计入异常（请假当日为 false）")
        private Boolean counted;

        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
        private LocalDateTime checkInAt;

        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
        private LocalDateTime checkOutAt;

    }

    @Schema(description = "异常处理入口")
    @Data
    public static class ExceptionRef {

        @Schema(description = "异常类型（exceptions[] 第一条 counted=true）")
        private String type;

        @Schema(description = "处理方式：CORRECTION")
        private String handleType;

        @Schema(description = "当日报补卡申请 id（无 PENDING 时为 null）")
        private Long refId;

    }

}
