package cn.iocoder.yudao.module.system.api.notify.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * OA-18 业务事件（待办/提醒）投递请求
 *
 * <p>由业务方在<b>自己的业务事务内</b>调用 {@code ForayNotifyEventApi#publishNotifyEvent} 写入事件箱；
 * 事件按「租户 + 事件键 + 收件人」唯一去重，事务提交后才真正投递站内信。
 */
@Schema(description = "RPC 服务 - OA 业务站内信事件投递 Request DTO")
@Data
public class ForayNotifyEventCreateReqDTO {

    @Schema(description = "事件键：同一业务事件重试、并发、重复触发时必须保持一致", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "bpm-task:123:assigned")
    @NotBlank(message = "事件键不能为空")
    @Size(max = 128, message = "事件键长度不能超过 128")
    private String eventKey;

    @Schema(description = "收件人（Admin 用户编号）", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    @NotNull(message = "收件人不能为空")
    private Long userId;

    @Schema(description = "站内信分类：NOTICE / TODO / REMINDER", requiredMode = Schema.RequiredMode.REQUIRED, example = "TODO")
    @NotBlank(message = "消息分类不能为空")
    private String category;

    @Schema(description = "业务深链类型：NOTICE / REQUEST / PROCESS_INSTANCE", example = "PROCESS_INSTANCE")
    private String businessType;

    @Schema(description = "业务深链编号", example = "proc-inst-1")
    private String businessId;

    @Schema(description = "站内信正文（纯文本）", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "消息内容不能为空")
    @Size(max = 1024, message = "消息内容长度不能超过 1024")
    private String content;

    @Schema(description = "最早重试时间；为空时事务提交后立即投递", example = "2026-12-20T08:00:00")
    private LocalDateTime nextRetryAt;

}
