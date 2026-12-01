package cn.foray.oa.server.controller.admin.notice.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 「我的通知」条目。
 */
@Schema(description = "管理后台 - Foray 我的通知 Response VO")
@Data
public class ForayNoticeRespVO {

    @Schema(description = "通知编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    private Long id;

    @Schema(description = "标题", requiredMode = Schema.RequiredMode.REQUIRED, example = "本周六停电检修")
    private String title;

    @Schema(description = "正文", requiredMode = Schema.RequiredMode.REQUIRED, example = "9:00-17:00 全楼停电")
    private String content;

    @Schema(description = "发布时间（毫秒时间戳）", requiredMode = Schema.RequiredMode.REQUIRED)
    private LocalDateTime publishTime;

    @Schema(description = "已读时间（毫秒时间戳）；未读为 null")
    private LocalDateTime readTime;

    @Schema(description = "是否已读", requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    private Boolean read;

    @Schema(description = "发布人昵称（发布人已注销时为空）", example = "王站长")
    private String publisherName;

}