package cn.foray.oa.server.framework.feishu.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 飞书 SSO 配置（全部来自环境变量，字段本身不带任何默认凭据）。
 *
 * <p>为什么不用 yudao 自带的社交登录：{@code SocialTypeEnum} 里没有飞书项
 * （只有 Gitee / 钉钉 / 企业微信 / 支付宝小程序 / QQ / 微博），
 * {@code AdminAuthServiceImpl#socialLogin} 因此无法分派到飞书；
 * 虽然 JustAuth 1.16.7 里有 {@code AuthFeishuRequest}，但把社交登录表
 * {@code system_social_user} 的 type 硬塞一个枚举外值会污染数据。
 * 所以这里自建一条更薄的链路：只负责「换身份 + 认人 + 发 yudao 令牌」。
 *
 * <p>降级口径：{@link #isUsable()} 为 false 时整条链路走 mock（本地联调、CI 均可用），
 * 启动不失败，只打 warn 日志，见 {@code ForayFeishuConfiguration}。
 */
@Data
@ConfigurationProperties(prefix = "foray.feishu")
public class ForayFeishuProperties {

    /** 总开关。关掉时即使配了凭据也不走真实 OAuth。 */
    private Boolean enable = Boolean.TRUE;

    /** 飞书应用的 App ID（环境变量 FORAY_FEISHU_APP_ID）。 */
    private String appId;

    /** 飞书应用的 App Secret（环境变量 FORAY_FEISHU_APP_SECRET），不得写进仓库。 */
    private String appSecret;

    /** 回调地址，必须与飞书开放平台后台登记的一致（环境变量 FORAY_FEISHU_REDIRECT_URI）。 */
    private String redirectUri;

    /** 飞书开放平台域名，留成配置项是为了能指向测试环境。 */
    private String baseUrl = "https://open.feishu.cn";

    /** 登录成功后前端跳回的路径。 */
    private String successRedirect = "/";

    /**
     * 飞书租户键到分组名的映射，用于「一个企业多个战队」的场景。
     * 键是飞书 tenant_key，值是 {@code cn.foray.oa.module.core.group.ForayGroupEnum} 的名字。
     */
    private Map<String, String> tenantGroupMapping = new LinkedHashMap<>();

    /** 允许登录的邮箱后缀，为空表示不限制。 */
    private List<String> allowedEmailSuffixes = List.of();

    /**
     * 是否显式启用 mock 登录（环境变量 FORAY_FEISHU_MOCK_ENABLED）。
     *
     * <p><b>为什么默认 false、必须显式声明才放行：</b>凭据缺失时，如果不开关，
     * 任何未认证请求都能走 mock 身份拿令牌，而 mock 身份默认落在 admin（编号 1）上——
     * 生产一旦漏配飞书凭据，就等于留了一个「匿名登录为管理员」的后门。
     * 所以本地联调想用降级登录，得写死 {@code FORAY_FEISHU_MOCK_ENABLED=true}；
     * 生产部署不要设置它，配齐真实凭据即可。
     */
    private Boolean mockEnabled = false;

    /** mock 模式下使用的 yudao 用户编号（默认 admin=1），仅在 mock 显式启用时生效。 */
    private Long mockUserId = 1L;

    /** 调飞书的超时（毫秒）。 */
    private Integer httpTimeoutMillis = 5000;

    /**
     * 是否具备真实 OAuth 条件。
     */
    public boolean isUsable() {
        return Boolean.TRUE.equals(enable)
                && hasText(appId) && hasText(appSecret) && hasText(redirectUri);
    }

    /**
     * 是否允许 mock 降级登录：只有显式声明 {@code FORAY_FEISHU_MOCK_ENABLED=true} 才为真。
     */
    public boolean isMockEnabled() {
        return Boolean.TRUE.equals(mockEnabled);
    }

    /**
     * 缺失的配置项名（用于日志与降级原因），按环境变量名给出，方便直接照着补。
     */
    public List<String> missingKeys() {
        java.util.List<String> missing = new java.util.ArrayList<>();
        if (!Boolean.TRUE.equals(enable)) {
            missing.add("FORAY_FEISHU_ENABLE");
            return missing;
        }
        if (!hasText(appId)) {
            missing.add("FORAY_FEISHU_APP_ID");
        }
        if (!hasText(appSecret)) {
            missing.add("FORAY_FEISHU_APP_SECRET");
        }
        if (!hasText(redirectUri)) {
            missing.add("FORAY_FEISHU_REDIRECT_URI");
        }
        return missing;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

}