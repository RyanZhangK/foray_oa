package cn.foray.oa.server.controller.admin.audit.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 操作审计列表项。
 *
 * <p>快照以 JSON <b>文本</b> 原样返回，不在服务端反序列化后再序列化：
 * 审计的用途是「和当时到底改了什么对账」，中间多一次转换就多一次把数字变成
 * double、把 null 变成空串的机会。前端展示时自己 parse，出错也能原样展示原文。
 */
@Schema(description = "管理后台 - Foray 操作审计 Response VO")
@Data
public class ForayAuditLogRespVO {

    @Schema(description = "日志编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    private Long id;

    @Schema(description = "动作标识", requiredMode = Schema.RequiredMode.REQUIRED, example = "procurement.leader_approval")
    private String action;

    @Schema(description = "目标类型", requiredMode = Schema.RequiredMode.REQUIRED, example = "procurement")
    private String targetType;

    @Schema(description = "目标主键", example = "88")
    private Long targetId;

    @Schema(description = "变更前快照（JSON 文本）", example = "{\"leaderApproval\":false}")
    private String beforeJson;

    @Schema(description = "变更后快照（JSON 文本）", example = "{\"leaderApproval\":true}")
    private String afterJson;

    @Schema(description = "操作者用户编号", example = "285")
    private Long operatorId;

    @Schema(description = "操作者名称快照", example = "机械小王")
    private String operatorName;

    @Schema(description = "来源 IP", example = "10.20.30.40")
    private String ip;

    @Schema(description = "操作时间（毫秒时间戳）", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "1793600000000")
    private LocalDateTime createTime;

    @Schema(description = "该动作是否支持恢复（前端据此决定是否显示「恢复」按钮）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean restorable;

}