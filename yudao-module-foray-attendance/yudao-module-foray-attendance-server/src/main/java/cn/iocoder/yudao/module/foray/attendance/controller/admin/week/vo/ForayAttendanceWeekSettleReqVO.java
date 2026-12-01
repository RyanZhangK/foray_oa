package cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.time.LocalDate;

/**
 * 手动触发周结算 Request VO。
 *
 * <p>只允许指定「周一」：传周三会被服务层归一化到本周周一，避免「我以为是结这周，结果结的是那周」。
 * 同一周重复触发是安全的——指纹未变不会新增版本。
 */
@Schema(description = "管理后台 - 考勤周结算 Request VO")
@Data
public class ForayAttendanceWeekSettleReqVO {

    @Schema(description = "考勤周内的任意一天（内部按周一归一化）", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "2026-11-30")
    @NotNull(message = "考勤周不能为空")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate weekStartDate;

    /**
     * 只结算这个人（可空）。
     *
     * <p>为空 = 整租户（默认，与定时任务一致）；非空 = 单用户补算，走与整租户完全相同的
     * {@code settleUserWeek}，因此同样「指纹未变不新增版本」。
     * 线上单个用户的打卡被更正后，管理员不该为了一个人把整周重算一遍。
     */
    @Schema(description = "只结算该用户；不传表示整租户", example = "1")
    private Long userId;

}
