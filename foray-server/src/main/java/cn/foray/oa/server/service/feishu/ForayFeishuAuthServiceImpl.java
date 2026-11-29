package cn.foray.oa.server.service.feishu;

import cn.foray.oa.server.framework.feishu.config.ForayFeishuProperties;
import cn.foray.oa.server.framework.feishu.core.ForayFeishuClient;
import cn.foray.oa.server.framework.feishu.core.ForayFeishuUserIdentity;
import cn.iocoder.yudao.framework.common.enums.UserTypeEnum;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.system.controller.admin.auth.vo.AuthLoginRespVO;
import cn.iocoder.yudao.module.system.dal.dataobject.oauth2.OAuth2AccessTokenDO;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import cn.iocoder.yudao.module.system.enums.oauth2.OAuth2ClientConstants;
import cn.iocoder.yudao.module.system.service.oauth2.OAuth2TokenService;
import cn.iocoder.yudao.module.system.service.user.AdminUserService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/**
 * 飞书 SSO 默认实现。
 *
 * <p>三条设计决定：
 * <ol>
 *   <li><b>没凭据不报错</b>：{@link #createAuthorizeTicket()} 在
 *       {@link ForayFeishuProperties#isUsable()} 为 false 时下发 mock 票据，
 *       前端拿到的永远是可用地址，本地开发不需要先申请飞书应用。</li>
 *   <li><b>发令牌复用 yudao</b>：调 {@link OAuth2TokenService#createAccessToken}，
 *       令牌、刷新、过期、登出沿用 yudao 既有链路，不自己造一套会话，
 *       避免和 {@code TokenAuthenticationFilter} 打架。</li>
 *   <li><b>绑定不猜</b>：邮箱匹配是精确比较，命中不到就报错让管理员补，
 *       而不是按姓名模糊匹配 —— 旧门户按姓名匹配踩过重名的坑。</li>
 * </ol>
 *
 * <p>绑定顺序：飞书 user_id / open_id 是首选键（见 {@link ForayFeishuUserIdentity#bindingKey()}），
 * 企业通讯录一次性拉取时会把归属写进 user 的 remark；本轮登录链路的兜底键是邮箱。
 */
@Slf4j
@Service
public class ForayFeishuAuthServiceImpl implements ForayFeishuAuthService {

    @Resource
    private ForayFeishuProperties properties;

    @Resource
    private ForayFeishuClient feishuClient;

    @Resource
    private OAuth2TokenService oauth2TokenService;

    @Resource
    private AdminUserService adminUserService;

    @Override
    public AuthorizeTicket createAuthorizeTicket() {
        String state = UUID.randomUUID().toString().replace("-", "");
        if (!feishuClient.isAvailable()) {
            List<String> missing = properties.missingKeys();
            String reason = missing.isEmpty() ? "foray.feishu.enable=false" : "缺少 " + String.join(", ", missing);
            // mock 模式下把 state 编进本工程的 mock 端点，前端无需判断环境
            String url = "/admin-api/foray/feishu/mock-authorize?state=" + state;
            return new AuthorizeTicket(url, state, true, reason);
        }
        return new AuthorizeTicket(feishuClient.buildAuthorizeUrl(state), state, false, null);
    }

    @Override
    public AuthLoginRespVO login(String code, String state) {
        ForayFeishuUserIdentity identity;
        if (feishuClient.isAvailable()) {
            identity = feishuClient.exchangeCode(code);
        } else {
            // 降级路径：不调飞书，直接用配置里的 mock 用户
            identity = ForayFeishuUserIdentity.mock("mock");
            log.warn("[foray-feishu] mock 登录生效：未配置飞书凭据（缺失 {}），本次身份为 mock",
                    properties.missingKeys());
        }
        Long userId = resolveUserId(identity);
        AdminUserDO user = adminUserService.getUser(userId);
        if (user == null) {
            throw new IllegalStateException("飞书身份绑定的用户不存在：userId=" + userId);
        }
        OAuth2AccessTokenDO accessToken = oauth2TokenService.createAccessToken(
                user.getId(), UserTypeEnum.ADMIN.getValue(),
                OAuth2ClientConstants.CLIENT_ID_DEFAULT, null);
        AuthLoginRespVO resp = BeanUtils.toBean(accessToken, AuthLoginRespVO.class);
        log.info("[foray-feishu] 登录成功：userId={} mock={} token 有效期至 {}",
                user.getId(), identity.isMock(), accessToken.getExpiresTime());
        return resp;
    }

    @Override
    public Long resolveUserId(ForayFeishuUserIdentity identity) {
        if (identity == null) {
            throw new IllegalStateException("飞书身份为空");
        }
        if (identity.isMock()) {
            // mock 只认配置里指定的那个账号，绝不按姓名去猜
            Long mockUserId = properties.getMockUserId();
            if (adminUserService.getUser(mockUserId) == null) {
                throw new IllegalStateException("foray.feishu.mock-user-id 指向的用户不存在：" + mockUserId);
            }
            return mockUserId;
        }
        String email = identity.getEmail();
        if (email == null || email.isBlank()) {
            throw new IllegalStateException("飞书身份没有邮箱，无法绑定（name=" + identity.getName() + "）");
        }
        if (!properties.getAllowedEmailSuffixes().isEmpty()) {
            boolean allowed = properties.getAllowedEmailSuffixes().stream()
                    .anyMatch(suffix -> email.toLowerCase().endsWith(suffix.toLowerCase()));
            if (!allowed) {
                throw new IllegalStateException("邮箱域不在允许列表内：" + email);
            }
        }
        Long userId = findByEmailExact(email);
        if (userId == null) {
            throw new IllegalStateException("飞书身份未能绑定到本系统用户（email=" + email
                    + ", name=" + identity.getName() + "），请管理员先为该成员补邮箱");
        }
        return userId;
    }

    /**
     * 按邮箱精确匹配用户。
     *
     * <p>yudao 的 {@link AdminUserService} 没有 getByEmail，只有按手机号/用户名/昵称的查询，
     * 所以这里遍历全量用户做 equalsIgnoreCase 比较 —— 战队规模在百级，代价可接受，
     * 且比按姓名匹配安全得多。
     */
    private Long findByEmailExact(String email) {
        for (AdminUserDO user : adminUserService.getUserListAll()) {
            if (email.equalsIgnoreCase(user.getEmail())) {
                return user.getId();
            }
        }
        return null;
    }

}