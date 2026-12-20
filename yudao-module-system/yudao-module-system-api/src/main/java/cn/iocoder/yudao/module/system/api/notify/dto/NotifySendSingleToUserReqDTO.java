package cn.iocoder.yudao.module.system.api.notify.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.Map;

@Schema(description = "RPC 服务 - 站内信发送给 Admin 或者 Member 用户 Request DTO")
@Data
public class NotifySendSingleToUserReqDTO {

    @Schema(description = "用户编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    @NotNull(message = "用户编号不能为空")
    private Long userId;

    @Schema(description = "站内信模板编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "USER_SEND")
    @NotEmpty(message = "站内信模板编号不能为空")
    private String templateCode;
    @Schema(description = "邮件模板参数")
    private Map<String, Object> templateParams;

    // ========== OA-18 扩展：消息分类与业务深链（均可选，缺省按 REMINDER 无深链） ==========

    @Schema(description = "消息分类：NOTICE / TODO / REMINDER", example = "REMINDER")
    private String category;

    @Schema(description = "深链业务类型白名单：NOTICE / REQUEST / PROCESS_INSTANCE", example = "PROCESS_INSTANCE")
    private String businessType;

    @Schema(description = "深链业务编号", example = "1024")
    private String businessId;
}
