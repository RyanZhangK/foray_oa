package cn.foray.oa.server.controller.admin.attendance.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;
import java.util.List;

/**
 * 值日登记响应。
 *
 * <p>{@code mode} 由服务层按 {@code ForayAttendanceDutyModeEnum} 回填（1 按日期 / 2 按星期），
 * 让前端不必重复推导「这一行到底是哪种登记」。
 */
@Schema(description = "管理后台 - 值日登记响应")
@Data
public class ForayDutyRespVO {

    @Schema(description = "登记编号", example = "1")
    private Long id;

    @Schema(description = "按具体日期登记", example = "2026-12-05")
    private LocalDate dutyDate;

    @Schema(description = "按星期登记：1=周一 … 7=周日", example = "2")
    private Integer weekday;

    @Schema(description = "登记方式：1 按日期 / 2 按星期", example = "2")
    private Integer mode;

    @Schema(description = "展示顺序", example = "1")
    private Integer sort;

    @Schema(description = "说明", example = "加练日调整")
    private String remark;

    @Schema(description = "值日人员", example = "[285, 286]")
    private List<Long> userIds;

}