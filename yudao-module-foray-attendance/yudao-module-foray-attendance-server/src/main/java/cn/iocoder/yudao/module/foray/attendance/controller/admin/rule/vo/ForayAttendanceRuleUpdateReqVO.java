package cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 考勤规则修改 Request VO。
 *
 * <p>改规则只影响<b>之后</b>的结算：已结算的周把当时的 {@code required_minutes_per_week} 快照在
 * 自己的版本行上，不会被追溯篡改。这正是「规则与结论分离」的意义。
 */
@Schema(description = "管理后台 - 考勤规则修改 Request VO")
@Data
public class ForayAttendanceRuleUpdateReqVO {

    @Schema(description = "编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    @NotNull(message = "编号不能为空")
    private Long id;

    @Schema(description = "规则名", example = "default")
    @Size(max = 64, message = "规则名长度不能超过 64")
    private String name;

    @Schema(description = "每周最低有效工时（分钟），必须大于 0", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "1800")
    @NotNull(message = "每周最低有效工时不能为空")
    @Min(value = 1, message = "每周最低有效工时必须大于 0")
    @Max(value = 10080, message = "每周最低有效工时不合法（上限一周分钟数）")
    private Integer requiredMinutesPerWeek;

    @Schema(description = "状态：0 开启 / 1 关闭", example = "0")
    @Min(value = 0, message = "状态不正确")
    @Max(value = 1, message = "状态不正确")
    private Integer status;

    @Schema(description = "备注", example = "每周 30 小时")
    @Size(max = 255, message = "备注长度不能超过 255")
    private String remark;

}
