package cn.foray.oa.server.controller.admin.attendance.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;

/**
 * 请假记录响应。
 */
@Schema(description = "管理后台 - 考勤请假响应")
@Data
public class ForayAttendanceLeaveRespVO {

    @Schema(description = "请假记录编号", example = "1")
    private Long id;

    @Schema(description = "用户编号", example = "285")
    private Long userId;

    @Schema(description = "请假日期", example = "2026-12-01")
    private LocalDate leaveDate;

    @Schema(description = "请假类型：1 事假 / 2 病假 / 3 公出 / 4 其他", example = "1")
    private Integer kind;

    @Schema(description = "请假原因", example = "课程设计答辩")
    private String reason;

}