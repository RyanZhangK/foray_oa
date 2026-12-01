package cn.foray.oa.server.service.feishu;

import cn.foray.oa.server.enums.ForayErrorCodeConstants;
import cn.foray.oa.server.framework.feishu.config.ForayFeishuProperties;
import cn.foray.oa.server.framework.feishu.core.ForayFeishuClient;
import cn.foray.oa.server.framework.feishu.core.ForayFeishuUserIdentity;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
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
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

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

    /** state 的有效期（毫秒）：飞书授权码本身 5 分钟有效，state 跟着这个窗口走。 */
    private static final long STATE_EXPIRE_MS = 5 * 60_000L;

    /**
     * 已下发的 state → 过期时刻（epoch 毫秒）。回调时一次性消费，防登录串用与重放。
     *
     * <p>存内存即可：单体部署下 state 本就跟着进程走；重启会清空，那批没走完的
     * 登录也随之失效——用户重新点一次「用飞书登录」即可，代价可接受。
     */
    private final Map<String, Long> issuedStates = new ConcurrentHashMap<>();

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
        issuedStates.put(state, System.currentTimeMillis() + STATE_EXPIRE_MS);
        if (!feishuClient.isAvailable()) {
            if (!properties.isMockEnabled()) {
                // 没有真实凭据、又没有显式放行 mock：直接拒绝，而不是下发一个能拿 admin 令牌的地址。
                List<String> missing = properties.missingKeys();
                String reason = missing.isEmpty() ? "foray.feishu.enable=false" : "缺少 " + String.join(", ", missing);
                log.warn("[foray-feishu] 飞书登录不可用：{}。生产请配齐 FORAY_FEISHU_APP_ID / APP_SECRET / REDIRECT_URI，"
                        + "本地联调可显式设置 FORAY_FEISHU_MOCK_ENABLED=true", reason);
                throw new ServiceException(ForayErrorCodeConstants.FEISHU_UNAVAILABLE);
            }
            // mock 模式下把 state 编进本工程的 mock 端点，前端无需判断环境
            String url = "/admin-api/foray/feishu/mock-authorize?state=" + state;
            return new AuthorizeTicket(url, state, true, properties.missingKeys().isEmpty()
                    ? "foray.feishu.enable=false" : "缺少 " + String.join(", ", properties.missingKeys()));
        }
        return new AuthorizeTicket(feishuClient.buildAuthorizeUrl(state), state, false, null);
    }

    @Override
    public AuthLoginRespVO login(String code, String state) {
        // 防 CSRF / 防重放：state 必须是我们刚下发、未消费、未过期的。
        // order 关键：先 consume 再换身份——即使换身份失败，这个 state 也作废，
        // 否则攻击者能拿同一个 state 反复试。
        consumeState(state);
        ForayFeishuUserIdentity identity;
        if (feishuClient.isAvailable()) {
            identity = feishuClient.exchangeCode(code);
        } else if (properties.isMockEnabled()) {
            // 降级路径：不调飞书，直接用配置里的 mock 用户（仅显式启用 mock 时）
            identity = ForayFeishuUserIdentity.mock("mock");
            log.warn("[foray-feishu] mock 登录生效：未配置飞书凭据（缺失 {}），本次身份为 mock",
                    properties.missingKeys());
        } else {
            // 双保险：正常流程 createAuthorizeTicket 已经在 mock 未启用时拒绝，
            // 这里防的是有人绕过授权地址直接打 callback/mock-authorize。
            throw new ServiceException(ForayErrorCodeConstants.FEISHU_UNAVAILABLE);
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

    /**
     * 校验并一次性消费 state：不存在、已被用过、或已过期都拒绝。
     * 先 {@link Map#remove} 再判断，保证「一次 state 只允许一次登录」。
     */
    private void consumeState(String state) {
        if (state == null || state.isBlank()) {
            throw new ServiceException(ForayErrorCodeConstants.FEISHU_STATE_MISSING);
        }
        Long expireAt = issuedStates.remove(state);
        if (expireAt == null) {
            throw new ServiceException(ForayErrorCodeConstants.FEISHU_STATE_INVALID);
        }
        if (expireAt < System.currentTimeMillis()) {
            throw new ServiceException(ForayErrorCodeConstants.FEISHU_STATE_EXPIRED);
        }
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