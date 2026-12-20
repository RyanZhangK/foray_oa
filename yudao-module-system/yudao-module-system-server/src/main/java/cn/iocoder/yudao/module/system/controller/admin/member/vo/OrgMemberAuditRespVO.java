package cn.iocoder.yudao.module.system.controller.admin.member.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

@Schema(description = "管理后台 - 组织成员审计 Response VO")
@Data
public class OrgMemberAuditRespVO {

    @Schema(description = "审计编号")
    private Long id;
    @Schema(description = "被操作成员用户编号")
    private Long userId;
    @Schema(description = "动作：JOIN / TRANSFER / LEAVE / HANDOVER")
    private String action;
    @Schema(description = "操作人用户编号")
    private Long operatorId;
    @Schema(description = "操作原因")
    private String reason;
    @Schema(description = "变更前值（JSON）")
    private String beforeValue;
    @Schema(description = "变更后值（JSON）")
    private String afterValue;
    @Schema(description = "在途任务编号（仅 HANDOVER）")
    private String taskId;
    @Schema(description = "流程实例编号（仅 HANDOVER）")
    private String processInstanceId;
    @Schema(description = "创建时间")
    private LocalDateTime createTime;

}
