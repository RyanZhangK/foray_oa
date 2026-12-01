package cn.iocoder.yudao.module.foray.attendance.controller.admin.duty.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 值日登记 Response VO。
 */
@Schema(description = "管理后台 - 考勤值日 Response VO")
@Data
public class ForayAttendanceDutyRespVO {

    @Schema(description = "编号", example = "1024")
    private Long id;

    @Schema(description = "值日日期；按星期登记时为空", example = "2026-11-30")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate dutyDate;

    @Schema(description = "星期；按日期登记时为空", example = "2")
    private Integer weekday;

    @Schema(description = "值日人员", example = "1")
    private Long userId;

    @Schema(description = "值日人员昵称", example = "芋道")
    private String nickname;

    @Schema(description = "排序值", example = "1")
    private Integer sort;

    @Schema(description = "备注", example = "器材组")
    private String remark;

    @Schema(description = "创建时间", example = "2026-11-30 09:00:00")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTime;

}
