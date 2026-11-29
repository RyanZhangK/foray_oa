package cn.foray.oa.server.controller.admin.core.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDate;
import java.util.List;

/**
 * 项目 新增/修改 Request VO。
 *
 * <p>日期字段是 {@link LocalDate}（纯日期），不是 {@code LocalDateTime}：
 * plan.md 硬约束要求「纯日期不得虚构小时精度」，接口层就不接受时刻。
 */
@Schema(description = "管理后台 - Foray 项目 新增/修改 Request VO")
@Data
public class ForayProjectSaveReqVO {

    @Schema(description = "项目编号，新增时为空", example = "1024")
    private Long id;

    @Schema(description = "项目名称", requiredMode = Schema.RequiredMode.REQUIRED, example = "三自由度云台")
    @NotBlank(message = "项目名称不能为空")
    @Size(max = 100, message = "项目名称长度不能超过 100")
    private String name;

    @Schema(description = "项目说明")
    private String description;

    @Schema(description = "主责组部门编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "155")
    @NotNull(message = "主责组不能为空")
    private Long ownerDeptId;

    @Schema(description = "计划开始日期（纯日期）", example = "2026-12-01")
    private LocalDate planStart;

    @Schema(description = "计划结束日期（纯日期）", example = "2027-03-01")
    private LocalDate planEnd;

    @Schema(description = "项目状态：筹备中/进行中/已结束/已归档", example = "筹备中")
    private String status;

    @Schema(description = "协作组部门编号数组", example = "[156, 157]")
    private List<Long> collabDeptIds;

    @Schema(description = "负责人用户编号数组", example = "[1, 2]")
    private List<Long> ownerUserIds;

}
