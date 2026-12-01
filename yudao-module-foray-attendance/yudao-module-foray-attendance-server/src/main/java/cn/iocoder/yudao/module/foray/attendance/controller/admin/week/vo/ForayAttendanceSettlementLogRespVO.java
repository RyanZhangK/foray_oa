package cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 结算批次日志 Response VO。
 */
@Schema(description = "管理后台 - 考勤结算批次日志 Response VO")
@Data
public class ForayAttendanceSettlementLogRespVO {

    @Schema(description = "编号", example = "1024")
    private Long id;

    @Schema(description = "考勤周周一", example = "2026-11-30")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate weekStartDate;

    @Schema(description = "触发来源：1 定时任务 / 2 手动", example = "1")
    private Integer triggerSource;

    @Schema(description = "处理人数", example = "12")
    private Integer userTotal;

    @Schema(description = "新增版本数", example = "3")
    private Integer createdVersions;

    @Schema(description = "复用版本数", example = "9")
    private Integer reusedVersions;

    @Schema(description = "失败的用户编号（逗号分隔）", example = "3,5")
    private String failedUserIds;

    @Schema(description = "开始时间", example = "2026-12-07 02:00:00")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime startTime;

    @Schema(description = "结束时间", example = "2026-12-07 02:00:03")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime endTime;

}
