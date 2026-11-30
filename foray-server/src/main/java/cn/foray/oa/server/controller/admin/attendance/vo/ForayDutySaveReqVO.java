package cn.foray.oa.server.controller.admin.attendance.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;
import java.util.List;

/**
 * 值日登记保存 Request VO。
 *
 * <p>{@code dutyDate} 与 {@code weekday} <b>二选一</b>，都填或都不填都由服务层报
 * {@code ATTENDANCE_DUTY_MODE_INVALID}（1100006005），数据库 CHECK 约束再兜一层。
 * 判断用 {@code ForayAttendanceDutyModeEnum.of} 而不是在这里写两个 {@code @NotNull}，
 * 因为「二选一的非空」不是单字段约束，写注解反而会造出一个永远不成立的分支。
 */
@Schema(description = "管理后台 - 值日登记保存 Request VO")
@Data
public class ForayDutySaveReqVO {

    @Schema(description = "登记编号（修改时必填）", example = "1")
    private Long id;

    @Schema(description = "按具体日期登记", example = "2026-12-05")
    private LocalDate dutyDate;

    @Schema(description = "按星期登记：1=周一 … 7=周日", example = "2")
    private Integer weekday;

    @Schema(description = "同日多组的展示顺序", example = "1")
    private Integer sort;

    @Schema(description = "说明", example = "加练日调整")
    private String remark;

    @Schema(description = "值日人员（用户编号，按顺序展示）", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "[285, 286]")
    private List<Long> userIds;

}