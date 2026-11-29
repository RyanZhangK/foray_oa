package cn.foray.oa.server.controller.admin.core.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 事项 新增/修改 Request VO。
 *
 * <p>截止时间用双字段表达精度：{@code duePrecision = 1} 时只认 {@code dueDate}，
 * 忽略 {@code dueTime}；{@code = 2} 时只认 {@code dueTime}。
 * 之所以不在服务层把纯日期补成 00:00，是因为那会让「12-01 截止」在 12-01 当天就已经逾期
 * （审计里抓过这类口径漂移）。
 */
@Schema(description = "管理后台 - Foray 事项 新增/修改 Request VO")
@Data
public class ForayTaskSaveReqVO {

    @Schema(description = "事项编号，新增时为空", example = "2048")
    private Long id;

    @Schema(description = "事项名称", requiredMode = Schema.RequiredMode.REQUIRED, example = "云台结构件打样")
    @NotBlank(message = "事项名称不能为空")
    @Size(max = 200, message = "事项名称长度不能超过 200")
    private String name;

    @Schema(description = "主责组部门编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "155")
    @NotNull(message = "主责组不能为空")
    private Long ownerDeptId;

    @Schema(description = "优先级：P0/P1/P2/P3，默认 P2", example = "P1")
    private String priority;

    @Schema(description = "执行状态：0未开始/1进行中/2受阻/3已完成/4已取消", example = "1")
    private Integer execStatus;

    @Schema(description = "开始时间")
    private LocalDateTime startTime;

    @Schema(description = "截止时刻（精确时刻精度时使用）")
    private LocalDateTime dueTime;

    @Schema(description = "截止日期（纯日期精度时使用）")
    private LocalDate dueDate;

    @Schema(description = "截止精度：1 纯日期 / 2 精确时刻，默认 2", example = "2")
    @Min(value = 1, message = "截止精度只能是 1 或 2")
    @Max(value = 2, message = "截止精度只能是 1 或 2")
    private Integer duePrecision;

    @Schema(description = "关联项目编号数组（含主项目）", example = "[1, 2]")
    private List<Long> projectIds;

    @Schema(description = "协作组部门编号数组", example = "[156]")
    private List<Long> collabDeptIds;

    @Schema(description = "负责人用户编号数组", example = "[1]")
    private List<Long> ownerUserIds;

    @Schema(description = "事项说明")
    private String description;

    @Schema(description = "阻塞说明，execStatus=2 时必填")
    private String blockerNote;

}
