package cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 一次结算批次的结果 Response VO。
 *
 * <p>{@code createdVersions + reusedVersions + failedUsers} 应等于 {@code userTotal}：
 * 只要这条等式不成立，说明有用户既没新增也没复用也没记失败，属于可观测性问题，值得告警。
 */
@Schema(description = "管理后台 - 考勤结算结果 Response VO")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ForayAttendanceSettleResultRespVO {

    @Schema(description = "考勤周周一", example = "2026-11-30")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate weekStartDate;

    @Schema(description = "触发来源：1 定时任务 / 2 手动", example = "2")
    private Integer triggerSource;

    @Schema(description = "处理人数", example = "12")
    private Integer userTotal;

    @Schema(description = "新增版本数", example = "3")
    private Integer createdVersions;

    @Schema(description = "复用版本数（指纹未变，未新增）", example = "9")
    private Integer reusedVersions;

    @Schema(description = "失败人数", example = "0")
    private Integer failedUsers;

    @Schema(description = "失败的用户编号", example = "[]")
    private java.util.List<Long> failedUserIds;

    @Schema(description = "开始时间", example = "2026-12-07 02:00:00")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime startTime;

    @Schema(description = "结束时间", example = "2026-12-07 02:00:03")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime endTime;

}
