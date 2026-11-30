package cn.foray.oa.server.controller.admin.attendance.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 组长按组查看的团队周视图。
 *
 * <p>{@code deptId} 是本次查看的组，{@code members} 只含可见范围内的组员——
 * 跨组请求在服务层就被 1100009001 挡住，不会出现「查了别人的组、返回空列表」这种似而非的行为。
 */
@Schema(description = "管理后台 - 组长按组查看的团队周视图")
@Data
public class ForayTeamWeekRespVO {

    @Schema(description = "组部门编号", example = "155")
    private Long deptId;

    @Schema(description = "考勤周起点（周一）", example = "2026-11-30")
    private LocalDate weekStart;

    @Schema(description = "考勤周终点（周日，含）", example = "2026-12-06")
    private LocalDate weekEnd;

    @Schema(description = "达标阈值", example = "30")
    private BigDecimal threshold;

    @Schema(description = "组员周视图")
    private List<ForayAttendanceWeekRespVO> members;

}