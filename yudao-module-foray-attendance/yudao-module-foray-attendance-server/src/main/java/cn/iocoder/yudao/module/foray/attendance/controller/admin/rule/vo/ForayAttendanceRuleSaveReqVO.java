package cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo;

import cn.iocoder.yudao.framework.common.validation.InEnum;
import cn.iocoder.yudao.module.foray.attendance.enums.ForayAttendanceRuleAppliesToEnum;
import cn.iocoder.yudao.module.foray.attendance.enums.ForayAttendanceRuleTargetTypeEnum;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 考勤规则新建 / 修改 Request VO（契约 §2.2）。
 *
 * <p>PUT 是<b>全量覆盖</b>：{@code targets} 传空数组即清空挂靠；{@code appliesTo='ALL'} 时
 * {@code targets} 必须为空——两者同时出现属于语义歧义，直接在参数层拒掉，不留给 Service 猜。
 *
 * <p>{@code targets} 里的元素只接受 {@code targetType} 与 {@code targetId}；{@code targetName}
 * 由后端回显时自己查，前端即使传了也会被忽略（本 VO 里根本没有这个字段）。
 */
@Schema(description = "管理后台 - 考勤规则新建 / 修改 Request VO")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ForayAttendanceRuleSaveReqVO {

    @Schema(description = "编号（新增时不传，修改时必填）", example = "1")
    private Long id;

    @Schema(description = "规则名", requiredMode = Schema.RequiredMode.REQUIRED, example = "默认周出勤要求")
    @NotBlank(message = "规则名不能为空")
    @Size(max = 64, message = "规则名长度不能超过 64")
    private String name;

    @Schema(description = "档位键：稳定英文标识，如 default / rookie / manager / long_leave",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "default")
    @NotBlank(message = "档位键不能为空")
    @Size(max = 32, message = "档位键长度不能超过 32")
    private String grade;

    @Schema(description = "每周最低有效工时（分钟），1 ~ 10080", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "1800")
    @NotNull(message = "每周最低有效工时不能为空")
    @Min(value = 1, message = "每周最低有效工时必须大于 0")
    @Max(value = 10080, message = "每周最低有效工时不合法（上限一周分钟数）")
    private Integer requiredMinutesPerWeek;

    @Schema(description = "适用范围：ALL 所有人 / USERS 指定用户 / DEPTS 指定部门",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "ALL")
    @NotBlank(message = "适用范围不能为空")
    @InEnum(value = ForayAttendanceRuleAppliesToEnum.class, message = "适用范围只能为 ALL / USERS / DEPTS")
    private String appliesTo;

    @Schema(description = "优先级，大者优先；同优先级取阈值大者", example = "0")
    @Min(value = 0, message = "优先级不能为负")
    private Integer priority;

    @Schema(description = "状态：0 开启 / 1 关闭", example = "0")
    @Min(value = 0, message = "状态不正确")
    @Max(value = 1, message = "状态不正确")
    private Integer status;

    @Schema(description = "备注", example = "默认周出勤要求：不少于 30 小时")
    @Size(max = 255, message = "备注长度不能超过 255")
    private String remark;

    @Schema(description = "挂靠列表；appliesTo='ALL' 时必须为空")
    @Valid
    private List<Target> targets;

    /**
     * 挂靠项（仅接受 targetType 与 targetId）。
     */
    @Schema(description = "管理后台 - 考勤规则挂靠项")
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Target {

        @Schema(description = "挂靠类型：USER 用户 / DEPT 部门", requiredMode = Schema.RequiredMode.REQUIRED, example = "USER")
        @NotBlank(message = "挂靠类型不能为空")
        @InEnum(value = ForayAttendanceRuleTargetTypeEnum.class, message = "挂靠类型只能为 USER / DEPT")
        private String targetType;

        @Schema(description = "用户编号或部门编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "12")
        @NotNull(message = "挂靠目标编号不能为空")
        private Long targetId;

    }

}