package cn.foray.oa.server.controller.admin.notice.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 通知发布记录（管理中心的「通知」页）。
 *
 * <p>一行 = 一次发布 + 它的送达统计。失败原因在这里聚合，
 * 是为了让运维看到「12 人里 3 人没送到，原因都是 xxx」而不是逐个点开收件人。
 */
@Schema(description = "管理后台 - Foray 通知发布记录 Response VO")
@Data
public class ForayNoticePublishLogRespVO {

    @Schema(description = "通知编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    private Long id;

    @Schema(description = "标题", requiredMode = Schema.RequiredMode.REQUIRED, example = "本周六停电检修")
    private String title;

    @Schema(description = "正文", requiredMode = Schema.RequiredMode.REQUIRED, example = "9:00-17:00 全楼停电")
    private String content;

    @Schema(description = "范围类型：1 全队 / 2 按组", requiredMode = Schema.RequiredMode.REQUIRED, example = "2")
    private Integer scopeType;

    @Schema(description = "范围部门编号", example = "[155,158]")
    private List<Long> scopeDeptIds;

    @Schema(description = "范围部门名称", example = "[\"行政部\",\"运维组\"]")
    private List<String> scopeDeptNames;

    @Schema(description = "发布人编号", example = "1")
    private Long publisherId;

    @Schema(description = "发布人昵称", example = "王站长")
    private String publisherName;

    @Schema(description = "发布时间（毫秒时间戳）", requiredMode = Schema.RequiredMode.REQUIRED)
    private LocalDateTime publishTime;

    @Schema(description = "收件人数", requiredMode = Schema.RequiredMode.REQUIRED, example = "12")
    private Integer receiverCount;

    @Schema(description = "已送达人数", requiredMode = Schema.RequiredMode.REQUIRED, example = "12")
    private Integer deliveredCount;

    @Schema(description = "发送失败人数", requiredMode = Schema.RequiredMode.REQUIRED, example = "0")
    private Integer failedCount;

    @Schema(description = "已读人数", requiredMode = Schema.RequiredMode.REQUIRED, example = "5")
    private Integer readCount;

    @Schema(description = "是否已撤销", requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    private Boolean revoked;

    @Schema(description = "失败原因聚合（按原因分组计数，便于一眼看出共性）")
    private List<FailReason> failReasons;

    @Schema(description = "失败原因分组")
    @Data
    public static class FailReason {

        @Schema(description = "失败原因", requiredMode = Schema.RequiredMode.REQUIRED, example = "飞书通道未接入")
        private String reason;

        @Schema(description = "人数", requiredMode = Schema.RequiredMode.REQUIRED, example = "3")
        private Integer count;

    }

}