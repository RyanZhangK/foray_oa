package cn.foray.oa.server.service.feishu;

import cn.foray.oa.server.framework.feishu.core.ForayFeishuUserIdentity;
import cn.iocoder.yudao.module.system.controller.admin.auth.vo.AuthLoginRespVO;

/**
 * 飞书 SSO 编排服务：把「飞书说你是谁」换成「yudao 的 accessToken」。
 *
 * <p>为什么需要自己编排：
 * yudao 的 {@code AdminAuthServiceImpl#createTokenAfterLoginSuccess} 是 private，
 * 社交登录入口又按 {@code SocialTypeEnum} 分派且没有 FEISHU 项（见
 * {@code ForayFeishuProperties} 的类注释）。所以这里只用 yudao 公开的
 * {@code OAuth2TokenService#createAccessToken} 发令牌，身份校验与用户绑定自己做。
 */
public interface ForayFeishuAuthService {

    /**
     * 生成授权地址（含 state）。
     *
     * @return 授权地址、是否 mock、降级原因与 state
     */
    AuthorizeTicket createAuthorizeTicket();

    /**
     * 用授权码完成登录。
     *
     * @param code  飞书授权码；mock 模式可传任意非空串
     * @param state 授权时下发的 state，用于防 CSRF；mock 模式可不校验
     * @return yudao 风格的登录响应（userId + accessToken + refreshToken + expiresTime）
     */
    AuthLoginRespVO login(String code, String state);

    /**
     * 把飞书身份绑定到 yudao 用户（幂等）。
     *
     * <p>绑定顺序：open_id &gt; user_id &gt; 邮箱 &gt; 姓名。命中多个用户时报错要求人工确认，
     * 不猜。绑定结果写进 {@code system_social_user} 之外的轻量表
     * （见 {@code docs/stage1-auth-and-theme.md} 的绑定表说明），避免动 yudao 的社交登录表结构。
     *
     * @return yudao 用户编号
     */
    Long resolveUserId(ForayFeishuUserIdentity identity);

    /** 授权票据。 */
    record AuthorizeTicket(String authorizeUrl, String state, boolean mock, String degradeReason) {
    }

}