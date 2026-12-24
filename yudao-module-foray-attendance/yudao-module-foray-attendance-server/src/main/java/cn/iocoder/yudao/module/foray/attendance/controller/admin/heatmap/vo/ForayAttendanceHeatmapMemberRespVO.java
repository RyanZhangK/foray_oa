package cn.iocoder.yudao.module.foray.attendance.controller.admin.heatmap.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 热力图成员选择器对象（OA-30/31）。仅授权对象，不含任何工时/统计/排名。
 */
@Schema(description = "管理后台 - 考勤热力图成员 Response VO")
@Data
public class ForayAttendanceHeatmapMemberRespVO {

    @Schema(description = "用户编号", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long userId;

    @Schema(description = "昵称", requiredMode = Schema.RequiredMode.REQUIRED)
    private String nickname;

    @Schema(description = "当前部门编号")
    private Long deptId;

    @Schema(description = "当前部门名称")
    private String deptName;

    @Schema(description = "用户状态：0 启用 / 1 停用")
    private Integer userStatus;

    @Schema(description = "是否当前登录人", requiredMode = Schema.RequiredMode.REQUIRED)
    private Boolean self;

}
