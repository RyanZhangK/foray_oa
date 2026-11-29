package cn.foray.oa.server.controller.admin.core.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 里程碑 新增/修改 Request VO。
 */
@Schema(description = "管理后台 - Foray 里程碑 新增/修改 Request VO")
@Data
public class ForayMilestoneSaveReqVO {

    @Schema(description = "里程碑编号，新增时为空", example = "512")
    private Long id;

    @Schema(description = "里程碑名称", requiredMode = Schema.RequiredMode.REQUIRED, example = "区域赛第一场")
    @NotBlank(message = "里程碑名称不能为空")
    @Size(max = 200, message = "里程碑名称长度不能超过 200")
    private String name;

    @Schema(description = "节点类型：比赛 / 关键检查", example = "比赛")
    private String kind;

    @Schema(description = "关联项目编号", example = "1")
    private Long projectId;

    @Schema(description = "目标时刻（精确时刻精度时使用）")
    private LocalDateTime targetTime;

    @Schema(description = "目标日期（纯日期精度时使用）")
    private LocalDate targetDate;

    @Schema(description = "时间精度：1 纯日期 / 2 精确时刻，默认 2", example = "2")
    @Min(value = 1, message = "时间精度只能是 1 或 2")
    @Max(value = 2, message = "时间精度只能是 1 或 2")
    private Integer timePrecision;

    @Schema(description = "展示状态：1展示/2隐藏/3已取消", example = "1")
    @Min(value = 1, message = "展示状态只能是 1/2/3")
    @Max(value = 3, message = "展示状态只能是 1/2/3")
    private Integer visibility;

    @Schema(description = "说明")
    private String description;

}
