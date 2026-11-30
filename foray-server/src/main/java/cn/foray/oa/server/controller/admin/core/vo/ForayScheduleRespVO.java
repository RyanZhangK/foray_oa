package cn.foray.oa.server.controller.admin.core.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 日程 Response VO。
 *
 * <p>{@code statusText} 是派生文案（待进行 / 进行中 / 已结束 / 已取消），
 * 由 {@code ForayScheduleStatusEnum.derive} 现算，不落库。
 */
@Schema(description = "管理后台 - Foray 日程 Response VO")
@Data
public class ForayScheduleRespVO {

    @Schema(description = "日程编号", example = "256")
    private Long id;

    @Schema(description = "日程名称", example = "机械组周会")
    private String name;

    @Schema(description = "开始时间")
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

    @Schema(description = "关联项目名称", example = "三自由度云台")
    private String projectName;

    @Schema(description = "状态：1正常/2已取消", example = "1")
    private Integer status;

    @Schema(description = "派生状态文案：待进行/进行中/已结束/已取消", example = "进行中")
    private String statusText;

    @Schema(description = "相关组部门编号数组", example = "[155]")
    private List<Long> groupDeptIds;

    @Schema(description = "参与人用户编号数组", example = "[1, 2]")
    private List<Long> participantUserIds;

    @Schema(description = "说明")
    private String description;

    @Schema(description = "来源：旧飞书记录编号；为空表示新系统内新建", example = "recmc-proj-001")
    private String legacyId;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

}
