package cn.foray.oa.server.controller.admin.core.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 事项 Response VO。
 *
 * <p>{@code overdue}/{@code dueSoon} 由服务层用 {@code ForayDueRule} 算好再下发：
 * 前端若自己比时间，纯日期精度就会算错（截止日当天不算逾期）。
 */
@Schema(description = "管理后台 - Foray 事项 Response VO")
@Data
public class ForayTaskRespVO {

    @Schema(description = "事项编号", example = "2048")
    private Long id;

    @Schema(description = "事项名称", example = "云台结构件打样")
    private String name;

    @Schema(description = "主项目编号", example = "1")
    private Long projectId;

    @Schema(description = "主项目名称", example = "三自由度云台")
    private String projectName;

    @Schema(description = "全部关联项目编号", example = "[1, 2]")
    private List<Long> projectIds;

    @Schema(description = "主责组部门编号", example = "155")
    private Long ownerDeptId;

    @Schema(description = "主责组名称", example = "机械")
    private String ownerDeptName;

    @Schema(description = "优先级", example = "P1")
    private String priority;

    @Schema(description = "执行状态", example = "1")
    private Integer execStatus;

    @Schema(description = "验收结果", example = "1")
    private Integer acceptResult;

    @Schema(description = "终态（生成列）", example = "3")
    private Integer finalStatus;

    @Schema(description = "开始时间")
    private LocalDateTime startTime;

    @Schema(description = "截止时刻")
    private LocalDateTime dueTime;

    @Schema(description = "截止日期")
    private LocalDate dueDate;

    @Schema(description = "截止精度：1 纯日期 / 2 精确时刻", example = "2")
    private Integer duePrecision;

    @Schema(description = "是否逾期", example = "false")
    private Boolean overdue;

    @Schema(description = "是否 72h 内临期", example = "true")
    private Boolean dueSoon;

    @Schema(description = "提交验收时间")
    private LocalDateTime submitTime;

    @Schema(description = "验收通过时间")
    private LocalDateTime doneTime;

    @Schema(description = "协作组部门编号数组", example = "[156]")
    private List<Long> collabDeptIds;

    @Schema(description = "负责人用户编号数组", example = "[1]")
    private List<Long> ownerUserIds;

    @Schema(description = "事项说明")
    private String description;

    @Schema(description = "阻塞说明")
    private String blockerNote;

    @Schema(description = "来源：旧飞书记录编号；为空表示新系统内新建", example = "recmc-proj-001")
    private String legacyId;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

}
