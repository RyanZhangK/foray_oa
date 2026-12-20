package cn.iocoder.yudao.module.foray.attendance.controller.admin.request;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

import static cn.iocoder.yudao.framework.common.util.date.DateUtils.FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND;

/**
 * 假勤申请 Response VO（OA-11a 契约 §4）。
 *
 * <p>时间字段显式标注 {@code @JsonFormat}，与打卡 VO 同一约定：返回人可读的北京墙上时间字符串。
 */
@Schema(description = "管理后台 - 假勤申请 Response VO")
@Data
public class AttendanceRequestRespVO {

    @Schema(description = "编号", example = "1024")
    private Long id;

    @Schema(description = "申请人用户编号", example = "1")
    private Long userId;

    @Schema(description = "申请类型：LEAVE 请假 / CORRECTION 补卡", example = "LEAVE")
    private String type;

    @Schema(description = "状态：PENDING / APPROVED / REJECTED / WITHDRAWN", example = "PENDING")
    private String status;

    @Schema(description = "原申请编号（驳回后重提时关联）", example = "1023")
    private Long originalId;

    @Schema(description = "请假开始时间", example = "2026-11-30 09:00:00")
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)
    private LocalDateTime startTime;

    @Schema(description = "请假结束时间", example = "2026-11-30 18:00:00")
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)
    private LocalDateTime endTime;

    @Schema(description = "补卡关联的原打卡编号", example = "1024")
    private Long punchId;

    @Schema(description = "补卡目标打卡时刻", example = "2026-11-30 09:00:00")
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)
    private LocalDateTime punchTime;

    @Schema(description = "补卡打卡类型：1 签到 / 2 签退", example = "1")
    private Integer punchType;

    @Schema(description = "申请原因", example = "身体不适")
    private String reason;

    @Schema(description = "服务端解析出的审批人（直属负责人上溯结果）", example = "2")
    private Long approverId;

    @Schema(description = "当前处理人（审批中取 BPM 运行任务的实时 assignee；不可得时回退 approverId）", example = "2")
    private Long currentHandlerId;

    @Schema(description = "BPM 流程实例编号", example = "b6f3c0e2-...")
    private String processInstanceId;

    @Schema(description = "终态决策说明（驳回原因 / 撤回原因）")
    private String decisionReason;

    @Schema(description = "创建时间", example = "2026-11-30 09:00:00")
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)
    private LocalDateTime createTime;

    @Schema(description = "申请历史（提交 + 终态决策）")
    private List<AttendanceRequestHistoryVO> history;

}
