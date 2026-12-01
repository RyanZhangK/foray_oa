package cn.foray.oa.server.controller.admin.notice.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 通知发布结果。
 *
 * <p>字段刻意区分「解析到的收件人」与「实际送达的收件人”：本期只有站内信，
 * 两者必然相等；等到接入飞书/短信，这里就会出现差值，前端不必改。
 */
@Schema(description = "管理后台 - Foray 通知发布 Response VO")
@Data
public class ForayNoticePublishRespVO {

    @Schema(description = "通知编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    private Long noticeId;

    @Schema(description = "解析到的收件人数", requiredMode = Schema.RequiredMode.REQUIRED, example = "12")
    private Integer receiverCount;

    @Schema(description = "已送达人数（站内信写入即送达）", requiredMode = Schema.RequiredMode.REQUIRED, example = "12")
    private Integer deliveredCount;

    @Schema(description = "发送失败人数", requiredMode = Schema.RequiredMode.REQUIRED, example = "0")
    private Integer failedCount;

    @Schema(description = "尚未接入的通道：站内信之外没有可用的投递通道，前端据此提示「仅站内可见」",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "[\"feishu\"]")
    private List<String> pendingChannels;

}