package cn.foray.oa.server.controller.admin.feishu.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 飞书授权地址 Response VO。
 *
 * <p>{@code mock=true} 时 {@code authorizeUrl} 指向本工程的 mock 登录端点，
 * 前端不需要判断环境，一律导航过去即可；只是 mock 模式下不会真的跳飞书。
 */
@Schema(description = "管理后台 - 飞书授权地址 Response VO")
@Data
public class ForayFeishuAuthorizeUrlRespVO {

    @Schema(description = "授权地址，浏览器直接导航", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "https://open.feishu.cn/open-apis/authen/v1/authorize?app_id=cli_xxx&state=abc")
    private String authorizeUrl;

    @Schema(description = "是否 mock 降级（true 表示没有真实飞书凭据）", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "true")
    private Boolean mock;

    @Schema(description = "降级原因，便于运维补齐环境变量；真实模式为空", example = "缺少 FORAY_FEISHU_APP_ID")
    private String degradeReason;

    @Schema(description = "防 CSRF 的 state，回调时需要原样带回", requiredMode = Schema.RequiredMode.REQUIRED)
    private String state;

}