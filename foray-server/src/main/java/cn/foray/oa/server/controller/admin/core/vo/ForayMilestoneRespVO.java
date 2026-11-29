package cn.foray.oa.server.controller.admin.core.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 里程碑 Response VO。
 */
@Schema(description = "管理后台 - Foray 里程碑 Response VO")
@Data
public class ForayMilestoneRespVO {

    @Schema(description = "里程碑编号", example = "512")
    private Long id;

    @Schema(description = "里程碑名称", example = "区域赛第一场")
    private String name;

    @Schema(description = "节点类型", example = "比赛")
    private String kind;

    @Schema(description = "关联项目编号", example = "1")
    private Long projectId;

    @Schema(description = "关联项目名称", example = "三自由度云台")
    private String projectName;

    @Schema(description = "目标时刻")
    private LocalDateTime targetTime;

    @Schema(description = "目标日期")
    private LocalDate targetDate;

    @Schema(description = "时间精度：1 纯日期 / 2 精确时刻", example = "2")
    private Integer timePrecision;

    @Schema(description = "展示状态", example = "1")
    private Integer visibility;

    @Schema(description = "说明")
    private String description;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

}
