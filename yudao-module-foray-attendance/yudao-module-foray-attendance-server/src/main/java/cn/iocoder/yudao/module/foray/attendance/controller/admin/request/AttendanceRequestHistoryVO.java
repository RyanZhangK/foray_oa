package cn.iocoder.yudao.module.foray.attendance.controller.admin.request;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

import static cn.iocoder.yudao.framework.common.util.date.DateUtils.FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND;

/**
 * 假勤申请历史条目 VO。
 *
 * <p>由申请自身的提交/终态字段构造（不维护独立历史表）：一条申请只会有一条终态记录，
 * 「驳回后修改重提」是新申请 + originalId 关联，历史天然不可改写。
 * {@code status} 取值与申请状态一致：提交步骤记 PENDING，终态步骤记 APPROVED / REJECTED / WITHDRAWN。
 */
@Schema(description = "管理后台 - 假勤申请历史 Response VO")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AttendanceRequestHistoryVO {

    @Schema(description = "状态：PENDING / APPROVED / REJECTED / WITHDRAWN", example = "APPROVED")
    private String status;

    @Schema(description = "操作人用户编号", example = "2")
    private Long userId;

    @Schema(description = "发生时间", example = "2026-11-30 10:00:00")
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)
    private LocalDateTime time;

    @Schema(description = "说明（驳回原因 / 撤回原因）")
    private String reason;

}
