package cn.foray.oa.server.controller.admin.core.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 项目 Response VO。
 *
 * <p>{@code done}/{@code total}/{@code percent}/{@code progressDisplay} 由服务层用
 * {@code ForayProjectProgressCalculator} 填好——前端不再自己算，避免前端用
 * {@code project_id} 单值过滤把「1/2」算成「1/1」。
 */
@Schema(description = "管理后台 - Foray 项目 Response VO")
@Data
public class ForayProjectRespVO {

    @Schema(description = "项目编号", example = "1024")
    private Long id;

    @Schema(description = "项目名称", example = "三自由度云台")
    private String name;

    @Schema(description = "项目说明")
    private String description;

    @Schema(description = "主责组部门编号", example = "155")
    private Long ownerDeptId;

    @Schema(description = "主责组名称", example = "机械")
    private String ownerDeptName;

    @Schema(description = "计划开始日期", example = "2026-12-01")
    private LocalDate planStart;

    @Schema(description = "计划结束日期", example = "2027-03-01")
    private LocalDate planEnd;

    @Schema(description = "项目状态", example = "筹备中")
    private String status;

    @Schema(description = "协作组部门编号数组", example = "[156]")
    private List<Long> collabDeptIds;

    @Schema(description = "负责人用户编号数组", example = "[1]")
    private List<Long> ownerUserIds;

    @Schema(description = "已完成事项数（验收通过）", example = "3")
    private Integer done;

    @Schema(description = "有效事项数（排除验收取消）", example = "5")
    private Integer total;

    @Schema(description = "整数百分比，零分母时为 null", example = "60")
    private Integer percent;

    @Schema(description = "展示文案：百分比或「暂无事项」", example = "60%")
    private String progressDisplay;

    @Schema(description = "来源：旧飞书记录编号；为空表示新系统内新建", example = "recmc-proj-001")
    private String legacyId;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

}
