package cn.foray.oa.server.controller.admin.attendance.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.time.LocalDate;

/**
 * 请假录入 Request VO。
 *
 * <p>{@code userId} 允许组长代本组队员录入；不填就是自己。
 * 是否允许代录由服务层的按组权限判定，不在这里用注解限制——
 * 权限口径只有 {@code ForayDataScopeHelper} 一个出处。
 */
@Schema(description = "管理后台 - 考勤请假录入 Request VO")
@Data
public class ForayAttendanceLeaveSaveReqVO {

    @Schema(description = "用户编号；不填表示本人", example = "285")
    private Long userId;

    @Schema(description = "请假日期（纯日期）", requiredMode = Schema.RequiredMode.REQUIRED, example = "2026-12-01")
    @NotNull(message = "请假日期不能为空")
    private LocalDate leaveDate;

    @Schema(description = "请假类型：1 事假 / 2 病假 / 3 公出 / 4 其他", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "1")
    @NotNull(message = "请假类型不能为空")
    private Integer kind;

    @Schema(description = "请假原因", example = "课程设计答辩")
    private String reason;

}