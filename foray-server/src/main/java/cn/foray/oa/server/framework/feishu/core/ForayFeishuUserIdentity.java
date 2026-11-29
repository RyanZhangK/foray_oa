package cn.foray.oa.server.framework.feishu.core;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 飞书用户身份：拿到「飞书说你是谁」之后的最小信息集。
 *
 * <p>字段取舍：只保留登录与绑定真正要用的项。
 * union_id / open_id / user_id 三个 ID 的语义在飞书侧不同（见各字段注释），
 * 绑定用 user_id（企业内唯一且稳定），统计展示用 name + email。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ForayFeishuUserIdentity implements Serializable {

    /** 飞书 open_id：应用内唯一，换应用会变。 */
    private String openId;

    /** 飞书 union_id：同一开发商下的应用间唯一，换开发商会变。 */
    private String unionId;

    /** 飞书 user_id：企业内唯一，管理员可见可维护。跨应用稳定，绑定优先用它。 */
    private String userId;

    /** 姓名。旧门户的成员表用姓名做展示与匹配，这里保留原名不做加工。 */
    private String name;

    /** 邮箱：作为次级绑定键（yudao 的 system_users.email）。 */
    private String email;

    /** 手机号（不带国家码时飞书给的是 +86 前缀形式）。 */
    private String mobile;

    /** 头像地址。 */
    private String avatarUrl;

    /** 所属租户键（企业标识）。用于 tenant_group_mapping 分流。 */
    private String tenantKey;

    /** 是否来自 mock 降级（true 表示没有真的调飞书，是本地联调身份）。 */
    private boolean mock;

    /**
     * 构造一个 mock 身份，参数是 yudao 侧的用户名。
     */
    public static ForayFeishuUserIdentity mock(String username) {
        ForayFeishuUserIdentity identity = new ForayFeishuUserIdentity();
        identity.setMock(true);
        identity.setUserId("mock-" + username);
        identity.setUnionId("mock-union");
        identity.setOpenId("mock-open");
        identity.setName(username);
        identity.setTenantKey("mock-tenant");
        return identity;
    }

    /**
     * 用于绑定的首选键：user_id &gt; email &gt; 姓名。
     *
     * <p>为什么姓名放最后：旧门户用姓名当人员键，重名是真实存在的坑（审计里提过），
     * 只能当最后兜底，并且命中重名时由调用方要求人工确认。
     */
    public String bindingKey() {
        if (userId != null && !userId.isBlank()) {
            return userId;
        }
        if (email != null && !email.isBlank()) {
            return email;
        }
        return name;
    }

}