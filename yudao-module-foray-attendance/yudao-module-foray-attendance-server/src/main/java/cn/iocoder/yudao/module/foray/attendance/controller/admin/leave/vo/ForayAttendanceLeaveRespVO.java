package cn.iocoder.yudao.module.foray.attendance.controller.admin.leave.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 请假记录 Response VO。
 */
@Schema(description = "管理后台 - 考勤请假 Response VO")
@Data
public class ForayAttendanceLeaveRespVO {

    @Schema(description = "编号", example = "1024")
    private Long id;

    @Schema(description = "用户编号", example = "1")
    private Long userId;

    @Schema(description = "请假日期", example = "2026-11-30")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate leaveDate;

    @Schema(description = "请假类型：1 事假 / 2 病假 / 3 公假 / 4 其它", example = "1")
    private Integer leaveKind;

    @Schema(description = "请假原因", example = "家中有事")
    private String reason;

    @Schema(description = "创建时间", example = "2026-11-30 09:00:00")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTime;

}
