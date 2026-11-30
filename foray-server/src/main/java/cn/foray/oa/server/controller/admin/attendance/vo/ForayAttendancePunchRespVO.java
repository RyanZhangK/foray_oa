package cn.foray.oa.server.controller.admin.attendance.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 打卡记录响应（签到 / 签退都返回它）。
 */
@Schema(description = "管理后台 - 考勤打卡响应")
@Data
public class ForayAttendancePunchRespVO {

    @Schema(description = "打卡记录编号", example = "1")
    private Long id;

    @Schema(description = "用户编号", example = "285")
    private Long userId;

    @Schema(description = "签到时刻")
    private LocalDateTime checkInAt;

    @Schema(description = "签退时刻；为空表示还没签退")
    private LocalDateTime checkOutAt;

    @Schema(description = "备注", example = "赛前加练")
    private String remark;

    @Schema(description = "是否已闭合（签到签退都完整）", example = "true")
    private Boolean closed;

}