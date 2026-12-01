package cn.iocoder.yudao.module.foray.attendance.controller.admin.duty.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDate;
import java.util.List;

/**
 * 值日登记 Request VO：一次提交一批人。
 *
 * <p>两种登记方式二选一：{@code dutyDate} 或 {@code weekday}，都填或都不填由服务层报错
 * （{@code ForayAttendanceDutyModeEnum.of} 返回 null 即非法）。
 */
@Schema(description = "管理后台 - 考勤值日登记 Request VO")
@Data
public class ForayAttendanceDutyCreateReqVO {

    @Schema(description = "值日日期；与 weekday 二选一", example = "2026-11-30")
    private LocalDate dutyDate;

    @Schema(description = "星期（1=周一 … 7=周日）；与 dutyDate 二选一", example = "2")
    @Min(value = 1, message = "星期不正确")
    @Max(value = 7, message = "星期不正确")
    private Integer weekday;

    @Schema(description = "值日人员编号列表", requiredMode = Schema.RequiredMode.REQUIRED, example = "[1,2]")
    @NotNull(message = "值日人员不能为空")
    @Size(min = 1, max = 50, message = "一次最多登记 50 人")
    private List<Long> userIds;

    @Schema(description = "备注", example = "器材组")
    @Size(max = 255, message = "备注长度不能超过 255")
    private String remark;

}
