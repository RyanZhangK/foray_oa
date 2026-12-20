package cn.iocoder.yudao.module.foray.attendance.controller.admin.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 撤回假勤申请 Request VO。
 */
@Schema(description = "管理后台 - 撤回假勤申请 Request VO")
@Data
public class AttendanceWithdrawVO {

    @Schema(description = "申请编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    @NotNull(message = "申请编号不能为空")
    private Long id;

}
