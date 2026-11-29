package cn.foray.oa.server.controller.admin.feishu.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

/**
 * 飞书登录回调 Request VO。
 *
 * <p>飞书回调是 {@code GET} 带 query（{@code code} + {@code state}），
 * 但前端也可能把 code 交回本工程再换 token，所以这里同时兼容 query 与 body：
 * 控制器用 {@code @RequestParam} 收 GET，用本 VO 收 POST body。
 */
@Schema(description = "管理后台 - 飞书登录回调 Request VO")
@Data
public class ForayFeishuCallbackReqVO {

    @Schema(description = "飞书授权码（一次性，5 分钟有效）", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "b2d4f6...")
    @NotEmpty(message = "授权码不能为空")
    private String code;

    @Schema(description = "防 CSRF 的 state，必须与授权时下发的一致", example = "9f1c...")
    private String state;

}