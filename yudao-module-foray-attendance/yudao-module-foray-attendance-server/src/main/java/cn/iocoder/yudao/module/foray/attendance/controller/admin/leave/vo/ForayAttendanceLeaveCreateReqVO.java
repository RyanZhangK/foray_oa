package cn.iocoder.yudao.module.foray.attendance.controller.admin.leave.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDate;

/**
 * 请假申请 Request VO。
 *
 * <p>同样<b>没有 {@code userId}</b>：只能给自己请假，管理端代录走另一套显式接口（本期不做）。
 * 跨天请假由服务层展开成「一天一行」落库，避免区间运算在周边界上出错。
 */
@Schema(description = "管理后台 - 考勤请假申请 Request VO")
@Data
public class ForayAttendanceLeaveCreateReqVO {

    @Schema(description = "请假开始日期", requiredMode = Schema.RequiredMode.REQUIRED, example = "2026-11-30")
    @NotNull(message = "请假开始日期不能为空")
    private LocalDate startDate;

    @Schema(description = "请假结束日期（含），不传等于开始日期", example = "2026-11-30")
    private LocalDate endDate;

    @Schema(description = "请假类型：1 事假 / 2 病假 / 3 公假 / 4 其它", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "1")
    @NotNull(message = "请假类型不能为空")
    @Min(value = 1, message = "请假类型不正确")
    @Max(value = 4, message = "请假类型不正确")
    private Integer leaveKind;

    @Schema(description = "请假原因", example = "家中有事")
    @Size(max = 255, message = "请假原因长度不能超过 255")
    private String reason;

}
