package cn.iocoder.yudao.module.foray.attendance.controller.admin.duty.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;
import java.util.List;

/**
 * 某一天的实际值日安排 Response VO。
 *
 * <p>{@code mode} 说明这一天的结果来自哪种登记：{@code DATE} 表示当天有临时安排（优先），
 * {@code WEEKDAY} 表示回落到长期规则，{@code null} 表示这天没人值日。
 */
@Schema(description = "管理后台 - 考勤某天值日安排 Response VO")
@Data
public class ForayAttendanceDutyDayRespVO {

    @Schema(description = "日期", example = "2026-12-01")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate dutyDate;

    @Schema(description = "生效的登记方式：1 按日期 / 2 按星期；无安排为空", example = "1")
    private Integer mode;

    @Schema(description = "值日人员编号", example = "[1,2]")
    private List<Long> userIds;

}
