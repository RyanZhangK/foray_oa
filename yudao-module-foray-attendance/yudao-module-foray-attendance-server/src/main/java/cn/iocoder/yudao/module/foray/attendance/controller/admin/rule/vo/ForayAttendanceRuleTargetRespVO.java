package cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 考勤规则挂靠项 Response VO（契约 §2.1 的 {@code targets} 元素）。
 *
 * <p>{@code targetName} 由后端补齐（昵称 / 部门名），前端直接显示，避免二次查询。
 */
@Schema(description = "管理后台 - 考勤规则挂靠项 Response VO")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ForayAttendanceRuleTargetRespVO {

    @Schema(description = "挂靠类型：USER 用户 / DEPT 部门", requiredMode = Schema.RequiredMode.REQUIRED, example = "USER")
    private String targetType;

    @Schema(description = "用户编号或部门编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "12")
    private Long targetId;

    @Schema(description = "名称（昵称或部门名），查不到时为「#编号」而不是 null 以外的空串", example = "张三")
    private String targetName;

}