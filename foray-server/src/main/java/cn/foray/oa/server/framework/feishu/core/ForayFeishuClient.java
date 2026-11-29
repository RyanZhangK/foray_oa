package cn.foray.oa.server.framework.feishu.core;

import cn.foray.oa.server.framework.feishu.config.ForayFeishuProperties;
import cn.hutool.core.util.StrUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 飞书 OAuth 客户端（薄封装，只做三件事：拼授权地址、换用户 token、取用户信息）。
 *
 * <p>为什么不用官方 SDK：官方 {@code com.larksuite.oapi:oapi-sdk} 会把整套 openapi
 * 客户端拉进来，且需要额外配置 tenant_access_token 的缓存策略；本轮只用到两个端点
 * （{@code /open-apis/authen/v1/access_token} 与 {@code /open-apis/authen/v1/user_info}），
 * 用 JDK 自带的 {@link HttpClient} 更轻，也没有额外依赖要打进单体。
 *
 * <p>实测状态（2026-11-29）：本机没有真实飞书应用凭据，{@link #isAvailable()} 为 false，
 * 全链路走 mock；真实回调尚未联调，详见 docs/stage1-auth-and-theme.md 的「未联调项」。
 */
@Slf4j
@Component
public class ForayFeishuClient {

    /** 授权页面（浏览器跳转，OAuth 2.0 授权码模式）。 */
    private static final String AUTHORIZE_PATH = "/open-apis/authen/v1/authorize";

    /** 用 code 换 user_access_token。 */
    private static final String ACCESS_TOKEN_PATH = "/open-apis/authen/v1/access_token";

    /** 用 user_access_token 取当前用户信息。 */
    private static final String USER_INFO_PATH = "/open-apis/authen/v1/user_info";

    /** 应用级 token（tenant_access_token），换 user_access_token 时必须带在请求头。 */
    private static final String TENANT_TOKEN_PATH = "/open-apis/auth/v3/tenant_access_token/internal";

    private final ForayFeishuProperties properties;

    private final ObjectMapper objectMapper;

    private final HttpClient httpClient;

    public ForayFeishuClient(ForayFeishuProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.getHttpTimeoutMillis()))
                .build();
    }

    /**
     * 是否具备真实调用条件（凭据齐备）。
     */
    public boolean isAvailable() {
        return properties.isUsable();
    }

    /**
     * 拼授权地址。前端把浏览器导航到这个地址即可开始飞书登录。
     *
     * @param state 防 CSRF 的随机串，回调时原样带回并校验
     */
    public String buildAuthorizeUrl(String state) {
        String base = StrUtil.removeSuffix(properties.getBaseUrl(), "/");
        return base + AUTHORIZE_PATH
                + "?app_id=" + encode(properties.getAppId())
                + "&redirect_uri=" + encode(properties.getRedirectUri())
                + "&state=" + encode(state);
    }

    /**
     * 用授权码换用户身份。
     *
     * @param code 飞书回调带回的 code（一次性，5 分钟内有效）
     */
    public ForayFeishuUserIdentity exchangeCode(String code) {
        String appAccessToken = fetchTenantAccessToken();
        String userAccessToken = fetchUserAccessToken(appAccessToken, code);
        return fetchUserInfo(userAccessToken);
    }

    private String fetchTenantAccessToken() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("app_id", properties.getAppId());
        body.put("app_secret", properties.getAppSecret());
        JsonNode node = postJson(TENANT_TOKEN_PATH, body, null);
        String token = node.path("tenant_access_token").asText(null);
        if (StrUtil.isBlank(token)) {
            throw new IllegalStateException("飞书 tenant_access_token 获取失败：" + node.path("msg").asText("未知原因"));
        }
        return token;
    }

    private String fetchUserAccessToken(String tenantAccessToken, String code) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("grant_type", "authorization_code");
        body.put("code", code);
        JsonNode node = postJson(ACCESS_TOKEN_PATH, body, tenantAccessToken);
        JsonNode data = node.path("data");
        String token = data.path("access_token").asText(null);
        if (StrUtil.isBlank(token)) {
            throw new IllegalStateException("飞书 user_access_token 获取失败：" + node.path("msg").asText("未知原因"));
        }
        return token;
    }

    private ForayFeishuUserIdentity fetchUserInfo(String userAccessToken) {
        String url = StrUtil.removeSuffix(properties.getBaseUrl(), "/") + USER_INFO_PATH;
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMillis(properties.getHttpTimeoutMillis()))
                .header("Authorization", "Bearer " + userAccessToken)
                .GET()
                .build();
        JsonNode node = send(request);
        JsonNode data = node.has("data") ? node.path("data") : node;
        ForayFeishuUserIdentity identity = new ForayFeishuUserIdentity();
        identity.setOpenId(data.path("open_id").asText(null));
        identity.setUnionId(data.path("union_id").asText(null));
        identity.setUserId(data.path("user_id").asText(null));
        identity.setName(data.path("name").asText(null));
        identity.setEmail(data.path("enterprise_email").asText(data.path("email").asText(null)));
        identity.setMobile(data.path("mobile").asText(null));
        identity.setAvatarUrl(data.path("avatar_url").asText(null));
        identity.setTenantKey(data.path("tenant_key").asText(null));
        identity.setMock(false);
        return identity;
    }

    private JsonNode postJson(String path, Map<String, Object> body, String bearerToken) {
        try {
            String payload = objectMapper.writeValueAsString(body);
            HttpRequest.Builder builder = HttpRequest.newBuilder(
                            URI.create(StrUtil.removeSuffix(properties.getBaseUrl(), "/") + path))
                    .timeout(Duration.ofMillis(properties.getHttpTimeoutMillis()))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8));
            if (StrUtil.isNotBlank(bearerToken)) {
                builder.header("Authorization", "Bearer " + bearerToken);
            }
            return send(builder.build());
        } catch (IOException e) {
            throw new IllegalStateException("飞书接口调用失败：" + e.getMessage(), e);
        }
    }

    private JsonNode send(HttpRequest request) {
        try {
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            JsonNode node = objectMapper.readTree(response.body());
            int code = node.path("code").asInt(0);
            if (code != 0) {
                // 飞书用 code=0 表示成功，非 0 时 msg 是可读原因（如 app_id 无效、code 已过期）
                throw new IllegalStateException("飞书返回错误码 " + code + "：" + node.path("msg").asText(""));
            }
            return node;
        } catch (IOException e) {
            throw new IllegalStateException("飞书接口调用失败：" + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("飞书接口调用被中断", e);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

}