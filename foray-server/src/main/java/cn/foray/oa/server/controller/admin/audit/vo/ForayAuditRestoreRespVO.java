package cn.foray.oa.server.controller.admin.audit.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 恢复结果。
 *
 * <p>回 {@code restored} + {@code action} 而不是只回 success：页面上要说清
 * 「恢复的是哪条记录的哪个动作」，否则用户只能凭信任点确认。
 */
@Schema(description = "管理后台 - Foray 审计恢复 Response VO")
@Data
public class ForayAuditRestoreRespVO {

    @Schema(description = "被恢复的审计日志编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    private Long sourceLogId;

    @Schema(description = "恢复的动作标识", requiredMode = Schema.RequiredMode.REQUIRED, example = "procurement.leader_approval")
    private String action;

    @Schema(description = "恢复的目标主键", example = "88")
    private Long targetId;

    @Schema(description = "恢复时新写入的审计日志编号（恢复本身也被审计）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "1025")
    private Long restoreLogId;

    @Schema(description = "实际被写回的字段", requiredMode = Schema.RequiredMode.REQUIRED, example = "leaderApproval")
    private String restoredFields;

}