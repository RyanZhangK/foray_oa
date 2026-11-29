package cn.foray.oa.server.controller.admin.core.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 事项截止判定 Response VO（透出 {@code CoreBusinessApi.getTaskDue} 的结果）。
 */
@Schema(description = "管理后台 - Foray 事项截止判定 Response VO")
@Data
public class ForayTaskDueRespVO {

    @Schema(description = "事项编号", example = "2048")
    private Long taskId;

    @Schema(description = "截止时刻（由日期精度折算，纯日期取次日 00:00）")
    private Long dueTime;

    @Schema(description = "判定边界的毫秒时间戳")
    private Long dueBoundary;

    @Schema(description = "是否逾期", example = "false")
    private Boolean overdue;

    @Schema(description = "是否 72h 内临期", example = "true")
    private Boolean dueSoon;

    @Schema(description = "是否仍在执行中", example = "true")
    private Boolean open;

}
