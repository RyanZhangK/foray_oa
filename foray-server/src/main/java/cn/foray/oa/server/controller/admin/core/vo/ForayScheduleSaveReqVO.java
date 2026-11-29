package cn.foray.oa.server.controller.admin.core.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 日程 新增/修改 Request VO。
 *
 * <p>状态只接受 1 正常 / 2 已取消；「待进行 / 进行中 / 已结束」是派生文案，不接受写入。
 */
@Schema(description = "管理后台 - Foray 日程 新增/修改 Request VO")
@Data
public class ForayScheduleSaveReqVO {

    @Schema(description = "日程编号，新增时为空", example = "256")
    private Long id;

    @Schema(description = "日程名称", requiredMode = Schema.RequiredMode.REQUIRED, example = "机械组周会")
    @NotBlank(message = "日程名称不能为空")
    @Size(max = 200, message = "日程名称长度不能超过 200")
    private String name;

    @Schema(description = "开始时间", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "开始时间不能为空")
    private LocalDateTime startTime;

    @Schema(description = "结束时间")
    private LocalDateTime endTime;

    @Schema(description = "是否全天", example = "false")
    private Boolean allDay;

    @Schema(description = "活动类型", example = "例会")
    private String kind;

    @Schema(description = "地点")
    private String location;

    @Schema(description = "关联项目编号", example = "1")
    private Long projectId;

    @Schema(description = "状态：1正常/2已取消，默认 1", example = "1")
    @Min(value = 1, message = "状态只能是 1 或 2")
    @Max(value = 2, message = "状态只能是 1 或 2")
    private Integer status;

    @Schema(description = "相关组部门编号数组", example = "[155]")
    private List<Long> groupDeptIds;

    @Schema(description = "参与人用户编号数组", example = "[1, 2]")
    private List<Long> participantUserIds;

    @Schema(description = "说明")
    private String description;

}
