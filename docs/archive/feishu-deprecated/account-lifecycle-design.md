# Foray OA 账号生命周期设计（创建 → 绑定 → 鉴权 → 退休）

> 角色：二级【设计】子智能体（决策鱼派出）。范围：`foray-server` 单体（48080，yudao-cloud `master-jdk17` @762b2531，revision 2026.11-SNAPSHOT，JDK17 / Spring Boot 3.5.16 / 单租户 `yudao.tenant.enable=false`）。
> 版本：**v2（2026-12-02）**。v1 是"创建 → 绑定 → 鉴权 → **销户**"的开放问题稿；v2 依据用户已拍板的四条决策改写为"**退休**"模型，见文末附录「v2 修订说明」。JustAuth 1.16.7 仍在 `pom` 里，但**飞书登录不再走它**。
> 性质：**设计文档**。本文未修改任何 Java / SQL / 配置，未提交 git。仓库事实来自只读源码核对与既有调研（`docs/dev/auth-feishu-research.md`、`docs/dev/auth-check-token-research.md`、`docs/dev/auth-redteam-review.md`、`docs/dev/login-user-fix.md`）；飞书事实来自本轮联网抓取的官方文档 `.md` 版本（见 §12）。
> 证据强度沿用红队文档的标注法：**[已证实]** = 有源码行号 / 实测响应 / 官方文档原文；**[推论]** = 源码可推导、未端到端跑通；**[待确认]** = 需要运维或飞书管理员配合才能定论。

---

## 0. 结论速览（先看这 12 条）

1. **进侧只走飞书 v3 直连，不用 JustAuth**。授权页 `accounts.feishu.cn/open-apis/authen/v1/authorize`、换 token `accounts.feishu.cn/oauth/v3/token`、取用户信息 `open.feishu.cn/open-apis/authen/v1/user_info`。**任务书里给的 `open-apis/authentication/v3/access_token`、`authentication/v3/user_info`、`authentication/v1/index` 三个路径在官方文档里都不存在**，以官方为准。[已证实，§C.1]
2. **禁止自助建号（JIT），不设开关、不留白名单、不留后路**。账号只有两个创建渠道：管理员后台手工建号（P0）、飞书通讯录同步（P2）。能通过飞书认证但没有本地绑定的身份，一律停在"未绑定"引导页。[已证实：`AdminAuthServiceImpl.java:191-207` 现在就是这个行为]
3. **鉴权主键是 `tenant_key + feishu_user_id`**，不是 open_id / union_id。换 app_id 不换企业时身份不丢。[推论，§B.5]
4. **手机号 / 邮箱不能用于自动匹配账号**：本地 `system_users.mobile` 是管理员导入的副本，飞书官方也明示这两类字段"未经本人实时验证，不建议直接作为登录凭证"。只能做"疑似重复"提示。[已证实，官方原文]
5. **退休（`RETIRED`）是正式状态，不是删除**：账号**仍可登录、但只读**，数据可见范围收窄到"本人创建/参与/审批过的记录"。用户原话："这也是他们奋斗时光的见证。"[已拍板]
6. **退休由管理员手动标记**。飞书 `contact.user.deleted_v3` 离职事件**只生成待办、不改状态**——通讯录权限配错不能变成集体退休事故。退休**可恢复**，恢复时回到退休前的角色快照。[已拍板]
7. **`system_users.status` 退休后保持 0（可登录）**，退休态只记在 `foray_user_lifecycle.state`。**绝不能把退休写成 `status=1`**：`AdminAuthServiceImpl.java:95-99` 的 `validateUserStatus` 会让退休用户谁也登不进来。[已证实]
8. **`refreshToken()` 与 `TokenAuthenticationFilter` 都不校验 `status`**（`AdminAuthServiceImpl.java:252-255`、`TokenAuthenticationFilter.java:86-109`）。这个"缺口"在退休模型下**不再是漏洞，而是预期行为**：退休后本来就要能登录。它只在真正的处罚停用（`SUSPENDED`）下才是风险，那条路径仍靠"停用即删 token"兜底。
9. **"只读"用两道闸**：会话层一个 Filter 在 `RETIRED` 态拒绝一切非 GET 请求（HTTP 200 + `code=403` `"没有该操作权限"`，复用 `GlobalExceptionHandler.java:300-305`），数据层给 foray 三模块补 `@DataPermission`。[推论，§D]
10. **现状是 foray 业务模块一处 `@DataPermission` 都没用**：`grep -rn "@DataPermission"` 在 `yudao-module-foray-schedule|attendance|procurement|foray-server` 里零命中，唯一相关的是 `ProcurementCodeSeqMapper.java:36` 上把它**关掉**的 `@InterceptorIgnore(dataPermission = "true")`。补注解 = **改变在职用户现有行为**（今天大家看全量），必须逐接口回归。[已证实]
11. **不做 6 个月后 PII 脱敏**（v1 的 D.5 方案作废）。合规口径改为"业务记录与账号信息在退休后**长期保留**，风险靠 **PII 最小化收集** 而非事后脱敏来控"。PIPL 第 19/47 条的风险论证见 §D.5，**这是用户显式接受的设计取舍，法律风险由用户承担**。[已拍板]
12. **v1 端点确已被官方标为历史版本**：`authen/v1/index`（获取登录预授权码）页首原文"本接口已成为历史版本，不推荐使用"，v2 同。这是放弃 JustAuth 链路的直接依据。[已证实]

---

## 1. 术语与本地事实基线

### 1.1 飞书身份标识（官方定义）

| 标识 | 前缀/形态 | 唯一范围 | 稳定性边界 | v3 链路能否拿到 | 隐私面 |
|---|---|---|---|---|---|
| `tenant_key` | 字符串 | 企业（租户） | 企业不变则不变 | 能（`authen/v1/user_info` 返回 `tenant_key`） | 低（非个人） |
| `user_id` | 自定义，≤64 字符，不含空格 | **企业内唯一**，同一租户内所有应用（含商店应用）一致 | 企业不变、管理员不改则不变 | 能，需 `contact:user.employee_id:readonly` | 低 |
| `employee_no`（工号） | 自定义 | 企业内唯一（业务约定） | 取决于 HR 是否复用 | 能，需 `contact:user.employee:readonly` | 低 |
| `open_id` | `ou_` | **仅应用内唯一** | 应用内首次启用时生成 | 能 | 中 |
| `union_id` | `on_` | **同一应用服务商**跨应用 | 服务商维度 | 能 | 中 |
| `mobile` | E.164 | 飞书租户内不可重复 | 用户可改 | 能，需 `contact:user.phone:readonly` | **高（敏感个人信息）** |
| `email` / `enterprise_email` | 字符串 | 不一定唯一/不一定存在 | 可改 | 能，需 `contact:user.email:readonly` / `contact:user.employee:readonly` | 高 |

来源：[用户身份概述](https://open.feishu.cn/document/server-docs/contact-v3/user/field-overview)、[获取用户信息（`authen/v1/user_info`）](https://open.feishu.cn/document/uAjLw4CM/ukTMukTMukTM/reference/authen-v1/user_info/get)。

关键官方提示：[已证实]
- `user_id`「在同一个租户内，一个用户的 User ID 在所有应用（包括商店应用）中都保持一致」——这是本设计拿它做身份主键的理由。
- `authen/v1/user_info` 页首原文：「手机号和邮箱信息为管理员导入的用户联系方式，**未经过用户本人实时验证，不建议开发者直接将其作为业务系统的登录凭证**。如使用，务必自行认证。」
- 飞书 user_id 配置说明里另有一句对本设计很关键：「离职再入职场景合理设计 user_id 规则有利于维护账号体系」。

### 1.2 本地基线（只读核对）

| 事实 | 证据 | 标注 |
|---|---|---|
| `SocialTypeEnum` **没有**飞书常量（10 GITEE / 20 DINGTALK / 30 WECHAT_ENTERPRISE / 31 MP / 32 OPEN / 34 MINI / 40 ALIPAY / 50 QQ / 60 WEIBO），第二字段是 **JustAuth source 字符串** | `yudao-module-system-api/.../enums/social/SocialTypeEnum.java:84-88` | 已证实 |
| `AuthRequestFactory.java:257-258` 已有 `case FEISHU → new AuthFeishuRequest(...)`，但它是 **JustAuth 的 v1 实现**，v2 起不再使用 | `.../framework/justauth/core/AuthRequestFactory.java:257-258` | 已证实 |
| `SocialUserDO`（`system_social_user`）字段为 `id/type/openid/token/rawTokenInfo/nickname/avatar/rawUserInfo/code/state`，**与"谁去取用户信息"无关，可被自研 v3 客户端复用** | `.../dal/dataobject/social/SocialUserDO.java` | 已证实 |
| `SocialClientDO` 字段为 `id/name/socialType/userType/status/clientId/clientSecret/agentId/publicKey`，够存飞书 app_id/secret | `.../dal/dataobject/social/SocialClientDO.java:33-82` | 已证实 |
| `application-local.yaml:109-115` `justauth.enabled: false`，注释原文「社交登录（飞书走 system 模块的 OAuth2 授权码，不在此处配置 JustAuth 第三方渠道）」 | `foray-server/src/main/resources/application-local.yaml:109-115` | 已证实 |
| `socialLogin()` 未绑定抛 `AUTH_THIRD_LOGIN_NOT_BIND`，全仓无自动建号 | `AdminAuthServiceImpl.java:191-207` | 已证实 |
| `login()`/`authenticate()` 统一校验 `status`，抛 `AUTH_LOGIN_USER_DISABLED` | `AdminAuthServiceImpl.java:95-99` | 已证实 |
| `refreshToken()` 不校验 `status`，只做 `refreshAccessToken` + 转 Bean | `AdminAuthServiceImpl.java:252-255` | 已证实 |
| `OAuth2TokenServiceImpl.refreshAccessToken` 全程不查用户状态 | `OAuth2TokenServiceImpl.java:73-98` | 已证实 |
| `TokenAuthenticationFilter` 只调 `checkAccessToken`，**不查 `system_users.status`** | `TokenAuthenticationFilter.java:86-109` | 已证实 |
| `system_social_user` 无 `(type,openid)` 唯一约束，读法 `selectFirstOne` | `create_tables.sql:354-385`、`SocialUserMapper.java:19-22` | 已证实 |
| `bindSocialUser` 先删后插，**不检查冲突、静默覆盖** | `SocialUserServiceImpl.java:62-81` | 已证实 |
| `system_users` 是**逻辑删除**（`BaseDO.deleted` `@TableLogic`） | `BaseDO.java:53-54` | 已证实 |
| `deleteUser` 不删 token、不删 social bind | `AdminUserServiceImpl.java:282-297` | 已证实 |
| `updateUserStatus` 仅在**禁用**时删 token，且不允许禁用管理员 | `AdminUserServiceImpl.java:258-275` | 已证实 |
| **foray 三模块无任何 `@DataPermission`**；唯一相关是取号 Mapper 主动 `@InterceptorIgnore(dataPermission = "true")` 关掉它 | `ProcurementCodeSeqMapper.java:36` + 全模块 grep 零命中 | 已证实 |
| `@DataPermission` **不加注解也默认开启**；`DataPermissionContextHolder` 为空时返回全部规则 | `DataPermission.java`、`DataPermissionRuleFactoryImpl.getDataPermissionRule` | 已证实 |
| `DeptDataPermissionRule` 只认 `dept_id` / `user_id` 两列，且未注册任何 foray VO | `DeptDataPermissionRule.java`、`DataPermissionConfiguration.java` | 已证实 |
| `system_social_user` **无 `tenant_id`** | `create_tables.sql:354-371` | 已证实 |
| foray 业务表用 `bigint` 存用户 id、无物理外键、有 `creator/updater` 字符串审计列、有 `deleted` 逻辑删除、`tenant_id` 固定 1 | `sql/mysql/*.sql` | 已证实 |

---

## 2. 总体设计

```
                      ┌──────────────────────────────────────────────┐
   浏览器 ──1──► 飞书授权页（v3 授权码流程）                            │
     │           accounts.feishu.cn/open-apis/authen/v1/authorize      │
     │◄──2── 302 redirectUri?code&state                                │
     │                                                                │
     └──3──► POST /admin-api/foray/auth/feishu/callback {code,state}   │
                  │                                                   │
                  ├─ state：Redis GETDEL，TTL 300s，一次消费            │
                  ├─ code ：POST accounts.feishu.cn/oauth/v3/token     │
                  ├─ 取信息：GET open.feishu.cn/.../authen/v1/user_info │
                  ├─ 身份键：(tenant_key, user_id)  ──► foray_feishu_identity
                  ├─ 绑定键：(user_type, type, openid=union_id) ─► system_social_user
                  ├─ 未绑定 → 拒绝（AUTH_THIRD_LOGIN_NOT_BIND），不建号
                  └─ 生命周期态 → 决定是否签发 yudao token（RETIRED 也签发，但只读）
                                        │
   后续请求 ──► TokenAuthenticationFilter ──► ForayRetiredReadOnlyFilter（RETIRED 拒非 GET）
                                        └──► 业务层 @DataPermission（数据可见范围）
```

**三条硬原则**

- **P1 创建渠道收敛**：只允许"管理员手工建号"与"通讯录同步建号"两种来源，任何登录链路都**不得**创建账号。
- **P2 身份不复制**：`(tenant_key, feishu_user_id)` 是唯一身份键；手机号/邮箱只作提示，不作凭据。
- **P3 退休 ≠ 删除**：退休是状态迁移 + 只读约束 + 可见范围收窄，**数据一律保留**，可由管理员恢复。

---

## 3. A. 账号创建（Provisioning）

### A.1 创建渠道：只有两条

| 来源 | 触发 | 优点 | 风险 | 裁决 |
|---|---|---|---|---|
| ① 管理员后台手工建号 | `/system/user/create` | 零依赖、可控、可立即脱离飞书 | 建号慢、易漏；初始口令需走 `update-password` 重置 | **P0 必选**，主通道 |
| ② 飞书通讯录同步（部门 + 成员） | 定时 Job / 手动触发 | 人一入职即有号；部门、工号、主管自动对齐 `system_dept` | 权限范围配错会静默漏人；`contact.user.*` 事件可能因"用户在应用通讯录权限范围外"不推送 [已证实] | **P2 主通道**（只读同步，不写回飞书） |

**不提供自助建号（JIT）** [已拍板]

- 任何能通过飞书认证的身份，**必须在本地已有账号才能登录**；没有本地账号就没有本地账号，**不新建**。
- 不设开关、不设部门白名单、不设"默认无权限角色"兜底。理由：yudao 的权限模型是"角色—菜单—数据权限"，JIT 出来的账号没有角色，登录进来只能看空白页——那只是把"账号不存在"的报错换成了"登录成功但什么都看不到"，是更差的失败态。
- 安全上还有两条实打实的理由：(a) 飞书管理员误把外部协作者加进通讯录时，JIT 会把他变成内部账号；(b) JIT 建号没有"谁批准的"这条审计线，出问题时无法回溯。
- 未绑定用户的最佳体验由 **§B.1 自助绑定** 提供：他手里已有本地账号（管理员建的），只是还没绑飞书。

### A.2 飞书应用需要申请什么

| 类型 | 权限 / 配置 | 用在哪 | 必要性 |
|---|---|---|---|
| 登录 | `offline_access`（用户授权 scope） | 想拿 `refresh_token` 才需要；**本设计的登录不需要 refresh_token** | 可选 |
| 用户信息字段权限 | `contact:user.employee_id:readonly` | 让 `user_info` 返回 `user_id`——没有它就拿不到稳定身份键 | **必须** |
| 用户信息字段权限 | `contact:user.employee:readonly` | `enterprise_email`、`employee_no` | 建议 |
| 通讯录 | `contact:contact:readonly` 或 `contact:department.base:readonly` + `contact:user.base:readonly` | P2 通讯录同步 | P2 |
| 通讯录权限范围 | 只授"Foray 战队"部门树 | 同步范围；**范围外的人不会推送事件** | P2 [待确认范围值] |
| 事件订阅 | `contact.user.deleted_v3` / `created_v3` / `updated_v3` | P2 离职待办 | P2 |
| 安全设置 | 重定向 URL 必须逐字节登记在"开发者后台 → 安全设置" | 否则授权页直接报错 | **必须** |

> `scope` 名称已按官方 `authen/v1/user_info` 页逐个核对 [已证实]。官方另有一句限定：单次授权 `scope` 最多 200 个，空格分隔、区分大小写；后台没申请的 scope 会让用户看到 20027 报错。

### A.3 唯一标识裁决

**裁决：`foray_feishu_identity` 主键 `(tenant_key, feishu_user_id)`** [推论]

- 理由见 §1.1：`user_id` 跨应用一致，重建应用不变；`open_id` 只在单个应用内唯一；`union_id` 只在同一服务商下稳定。
- `system_social_user.openid` 继续存 **union_id**（yudao 历史语义，且 `SocialUserDO` 结构可复用），它只是"绑定行"的键，**不是身份主键**。
- 若某企业管理员把 `user_id` 规则从"工号"改成随机值，则等同于重建身份，需走 §B.5 的迁移脚本 [待确认：需飞书管理员确认取值规则]。

### A.4 审批边界

- 建号是**管理员动作**，不需要审批流；但每次建号必须落 `system_operate_log`（`@LogRecord`）。
- 批量同步建号属于系统动作，落 `foray_sync_job` 结果表，**只增不删**：同步漏推不得导致任何账号被停用或退休。

### A.5 员工离职时会发生什么（v2 口径）

```
飞书侧 HR 办理离职
   └─► contact.user.deleted_v3 事件（若应用在该用户权限范围内）
          └─► foray 写一条「退休待办」：target_user_id + 飞书事件原文 + 生成时间
                 └─► 管理员在后台逐条复核，点「标记退休」
                        └─► RETIRED：可登录、只读、可见范围收窄、角色快照留存
                               └─► （可逆）管理员点「恢复」→ 回到退休前的角色快照
```

**关键约束**：事件缺失（通讯录范围配错、长连接断线、多副本随机投递）时，**什么都不会自动发生**——这正是设计意图。缺少事件只会让待办清单少一条，不会让任何人在他不知道的情况下失去账号。兜底靠 P2 的对账 Job：定期比对"飞书在职名单 vs 本地 `ACTIVE` 名单"，差异输出成待办，**仍然由人点按钮**。

---

## 4. B. 绑定（Binding）

### B.1 绑定入口与取舍

| 入口 | 触发 | 风险 | 适用 |
|---|---|---|---|
| ① 个人中心自助绑定 | 已登录用户走 `/system/social-user/bind`（老流程：先 `/auth/social-login` 拿未绑定态，再 `/auth/login` 带 `socialType/socialCode/socialState` 完成绑定） | 用户可能绑到**别人的**飞书（借号/代人登录）；需要用户先有本地密码 | **P0**，未绑定引导的主路径 |
| ② 管理员代绑 | 后台 `/system/social-user/bind` | 需要可信的"飞书身份 → 本地账号"依据；管理员误配会造成冒名 | **P1** 主修复手段 |
| ③ 通讯录同步批量绑 | `user_id`（或工号）精确匹配本地账号 | **匹配键错=批量错**，一次错一片 | P2，默认 dry-run |
| ~~④ 首次登录自动绑（JIT）~~ | — | — | **取消**：不提供自助建号，见 §A.1 |

**裁决：③ 的匹配只允许 `feishu_user_id == local.feishu_user_id`（或 `employee_no == local.job_number` 且本地该字段唯一）**；手机号/邮箱只能作为"疑似重复"提示，永不自动匹配 [已证实：官方警告 + 本地字段是导入副本]。

**未绑定引导（P0 必须做）**：飞书认证成功但查不到绑定 → 返回 `AUTH_THIRD_LOGIN_NOT_BIND` → 前端引导页给出两个明确出口：①「我已用账号密码登录，去个人中心绑定飞书」；②「我没有账号，联系管理员开通」。**不提供**第三个出口。

### B.2 一对一 vs 一对多

**裁决：**
- **一个本地账号 → 最多 1 个有效飞书身份绑定**（`is_primary=1`），但**允许保留多条历史绑定**（`deleted=1` 或 `revoked_time` 非空），用于审计与"换人回溯"。
- **一个飞书身份 → 只能绑 1 个本地账号**（业务唯一约束 `(tenant_key, feishu_user_id) UNIQUE`）。
- 为什么不是多对多：本系统没有"一人多岗/多租户"场景（单租户），多绑定只会让"以谁的身份登录"变成歧义；yudao 的 `bindSocialUser`（`:62-81`）本身也是一对一覆盖语义，改多对多要动基座核心逻辑 [已证实]。

反方观点：「允许一个人用手机号注册的旧账号 + 飞书登录新账号并存」。裁决：**不允许并存登录**，但允许"旧账号由管理员做**数据归属迁移**到新账号后退休"（见 §B.6）。

### B.3 `system_social_user` 唯一键方案

| 方案 | 做法 | 结论 |
|---|---|---|
| A. 直接加 `UNIQUE(type, openid)` | 存量可能有重复行，且逻辑删除后无法再绑同一身份 | ✗ |
| B. 生成列 + 唯一键（推荐） | `deleted_flag = IF(deleted=0, 0, id)`，唯一键 `(type, openid, deleted_flag)` | ✓ 逻辑删除不阻塞重绑，历史行可留 |

**执行顺序（不可颠倒）**：先出重复清单 → 人工裁决保留哪行 → 再改 `SocialUserServiceImpl.bindSocialUser` 显式报错（不再静默覆盖）→ 最后加唯一键。**先清后加**，否则迁移脚本必然失败 [推论，基于 `SocialUserServiceImpl.java:62-81` 的覆盖语义]。

⚠️ 迁移前必须核对 `system_social_user.deleted` 的真实列类型是否为 `bit(1)`，生成列方案对类型敏感 [待确认，需 `SHOW CREATE TABLE`]。

### B.4 绑错 / 换人怎么办

| 场景 | 处理 | 审计要求 |
|---|---|---|
| 用户绑错了别人的飞书 | 管理员 `DELETE /system/social-user/unbind`（按绑定 id），随后要求本人重新绑定 | 记录：操作人、目标 userId、解绑的 social_type、解绑时刻、原因 |
| 飞书账号转给了新人（同一 union_id 换人） | **禁止直接改绑**；必须先解绑旧账号（旧账号迁 `RETIRED` 或 `SUSPENDED`），再建新账号并绑新 `(tenant_key, user_id)` | 必须留"关系转移"记录：old_user_id → new_user_id，依据（HR 通知单号） |
| 本地账号 A 与 B 都绑了同一飞书身份 | 唯一约束会阻止新增；存量靠 §B.3 对账清零 | 冲突清单进 `foray_sync_job` 结果 |
| 用户换了飞书企业 | 新 `tenant_key` = 新身份；不允许跨 tenant_key 绑定同一本地账号 | 记 WARN |

### B.5 重建飞书应用导致 union_id 全变的灾备

**这是本设计里最重要的一条**：`system_social_user.openid` 存的是 union_id，重建应用 → 所有人 union_id 变化 → 若只靠它匹配，**全员掉绑**。

| 层 | 灾备手段 | 有效性 |
|---|---|---|
| `foray_feishu_identity` | 主键用 `(tenant_key, user_id)`，**不含 union_id** | 换应用不受影响（前提：新应用仍能读到 user_id，需重新申请 `contact:user.employee_id:readonly`） |
| `system_social_user.openid` | 存 union_id，**会变** | 需要迁移脚本：`UPDATE system_social_user SET openid = :new_union_id WHERE ...`，新旧对应关系从"新应用首次登录时 user_id 相同"推导 |
| 绑定恢复 | **优先按 `user_id` 重绑**：新应用登录时拿到的 `user_id` 与身份表主键一致 → 直接落回原本地账号，**不需要人工** | ★ 这是选 user_id 做主键的最大回报 |
| 兜底 | 若新应用连 user_id 都读不到（权限没批），退回"管理员批量代绑 + 工号匹配" | 需人工 |

### B.6 账号合并（旧账号 → 新账号）

当一个人先有"手工建的旧账号"后有"同步建的新账号"时，**不要在基座里做合并**（改 `system_users.id` 会牵动全部业务外键）。建议做**数据归属迁移**：

1. 选出保留账号；
2. 把 `foray_*` 表中 `user_id = 旧` 的行改为 `user_id = 新`（逐表、带 WHERE、可回滚、记录行数）；
3. 旧账号迁生命周期态 `MERGED`，`nickname` 加后缀「(已合并至 X)」；`status` **保持 0**，但 MERGED 态在登录时被拒（见 §C.3），不影响数据可读；
4. `creator/updater` 字符串列**不重写**（保留历史操作人）；
5. `foray_attendance_weekly_summary` **不迁移**（结算快照按人按周不可变），改为在报表层做"账号族"合并展示。

---

## 5. C. 鉴权（Authentication）

### C.1 登录时序（v3 直连，标出校验点）

> **路径修正说明（重要）**：任务书给的三个 v3 路径经官方文档核对**均不存在**。真实路径如下，全部 [已证实]：
> | 用途 | 任务书给的值 | **官方真实值** | 来源 |
> |---|---|---|---|
> | 授权页 | `accounts.feishu.cn/open-apis/authentication/v1/index` | `accounts.feishu.cn/open-apis/authen/v1/authorize`（GET） | [获取授权码](https://open.feishu.cn/document/common-capabilities/sso/api/obtain-oauth-code) |
> | 换 token | `open.feishu.cn/open-apis/authentication/v3/access_token` | `accounts.feishu.cn/oauth/v3/token`（POST） | [获取 user_access_token（v3）](https://open.feishu.cn/document/uAjLw4CM/ukTMukTMukTM/authentication-management/access-token/get-user-access-token-v3) |
> | 取用户信息 | `open.feishu.cn/open-apis/authentication/v3/user_info` | `open.feishu.cn/open-apis/authen/v1/user_info`（GET） | [获取用户信息](https://open.feishu.cn/document/uAjLw4CM/ukTMukTMukTM/reference/authen-v1/user_info/get) |
>
> 注意语义分层：**授权页与 user_info 仍叫 `authen/v1`**（它们是稳定接口，v1 的"历史版本"标记打在 `authen/v1/index` 获取登录预授权码 与 `authen/v1/access_token` 上）；**只有换 token 一步升到了 v3**。也就是说"v3 直连"这个词精确指的是 **`oauth/v3/token` + 旧路径的授权页和 user_info** 这一组合。

```
浏览器                     foray-server(48080)                          飞书
  │                              │                                       │
  │ 1 GET /admin-api/foray/auth/feishu/authorize                          │
  │─────────────────────────────►│ 生成 state = base64url(32B CSPRNG)
  │                              │ Redis SET foray:oauth_state:{state} EX 300 NX
  │ ◄── 302 accounts.feishu.cn/open-apis/authen/v1/authorize ────────────►│
  │                              │   client_id, response_type=code,      │
  │                              │   redirect_uri(已登记), scope, state   │
  │ 2 用户确认授权 ───────────────────────────────────────────────────────►│
  │ ◄── 302 redirectUri?code=xxx&state=xxx ───────────────────────────────│
  │                              │                                       │
  │ 3 GET /admin-api/foray/auth/feishu/callback?code&state                │
  │─────────────────────────────►│ [校验 A] Redis GETDEL foray:oauth_state:{state}
  │                              │      不存在 → 400 STATE_INVALID（记审计+IP）
  │                              │      ★ 一次消费，state 不可能被复用
  │                              │ [校验 B] SETNX foray:oauth_code:{sha256(code)} EX 600
  │                              │      失败 → 400 CODE_REPLAYED + 告警
  │                              │ [校验 C] POST accounts.feishu.cn/oauth/v3/token
  │                              │      form: grant_type=authorization_code,
  │                              │            client_id, client_secret, code, redirect_uri
  │                              │      ★ 非 0 code → 映射中文业务错误码
  │                              │ [校验 D] GET open.feishu.cn/open-apis/authen/v1/user_info
  │                              │      Authorization: Bearer <access_token>
  │                              │      ★ 取 open_id / union_id / tenant_key / user_id
  │                              │ [校验 E] tenant_key == 期望企业？否 → 拒绝
  │                              │ [校验 F] (tenant_key, user_id) → 本地 userId
  │                              │      未命中 → AUTH_THIRD_LOGIN_NOT_BIND（**不建号**）
  │                              │ [校验 G] 生命周期态 → 决定是否签发（RETIRED 也签发）
  │ ◄── {accessToken, refreshToken, expiresTime, userId, lifecycleState}
  │ 4 后续请求 Authorization: Bearer <accessToken>
  │─────────────────────────────►│ TokenAuthenticationFilter（查 token，不查 status：退休需可登录）
  │                              │ ForayRetiredReadOnlyFilter（RETIRED 且非 GET → 403）
  │                              │ @DataPermission（RETIRED 只看到本人相关的行）
  │ ◄── 业务响应
```

**为什么不再走 JustAuth** [已证实]

| 事实 | 依据 |
|---|---|
| JustAuth 走 `authen/v1/index`（登录预授权码）+ `authen/v1/access_token`，前者页首明确标注"历史版本，不推荐使用" | 官方两页原文 |
| 换 token 的 v2 端点也已标历史版本，官方迁移指引直接指向 `accounts.feishu.cn/oauth/v3/token` | [v2 页](https://open.feishu.cn/document/uAjLw4CM/ukTMukTMukTM/authentication-management/access-token/get-user-access-token) |
| JustAuth 的 state 无服务端存储，yudao 只透传 `AuthStateUtils.createState()` | `SocialClientServiceImpl.java:188` |
| JustAuth 绑定键固定为 union_id，且失败态是英文原始错误 | `SocialServiceImpl` 链路 |

### C.2 state 怎么存 / 怎么校验 / 多久过期 / 能否重放

**设计（v1 的"第三路"，v2 起是唯一方案）**：

```
生成：GET /admin-api/foray/auth/feishu/authorize
   state = base64url(32B CSPRNG)   ← 不是时间戳、不是可预测值
   Redis SET foray:oauth_state:{state} = {tenantKeyHint, redirectUri, createdAt} EX 300 NX
   返回 302 到授权页（redirect_uri 必须与登记值逐字节相同）

回调：GET /admin-api/foray/auth/feishu/callback?code=&state=
   GETDEL foray:oauth_state:{state}      ← **一次消费**（Redis GETDEL 原子）
   1) 存在?   否 → 400 STATE_INVALID（记审计，含来源 IP）
   2) 已过期? GETDEL 返回空即等价于过期/不存在，错误码区分靠审计日志而非响应
   3) code 已用过? SETNX foray:oauth_code:{sha256(code)} EX 600 失败 →
      400 CODE_REPLAYED，并告警（同一 code 二次使用 = 重放信号）
   4) 换 token（POST accounts.feishu.cn/oauth/v3/token）
   5) 校验 user_info 里的 tenant_key == 期望企业
   6) (tenant_key,user_id) → 绑定 → 生命周期态 → 签发 yudao token
```

- **过期**：**5 分钟**。官方对 code 的原文是「授权码的有效期为 5 分钟，且只能被使用一次」，v3 错误码里也有 `20004 授权码已经过期`[已证实]。state 与 code 同寿命即可，比 code 更短没有意义，更长纯属浪费。
- **重放**：`GETDEL` 保证 state 只能成功一次；`code` 哈希 `SETNX` 二次拦截，且**重放可被检测**（不是静默失败）。飞书侧也有兜底：v3 错误码 `20065 授权码已被使用`、`20003 授权码未找到`[已证实]。
- **多标签页/多设备**：每次授权都生成新 state，各自独立，互不干扰。
- **PKCE 暂不启用** [已证实，重要]：官方在授权页文档里写明，`code_challenge` 目前「可以暂时搭配获取 user_access_token（**v2 版本**）换取 Token，后续将尽快支持最新的 Token 端点」。也就是说**授权页的 PKCE 与 v3 token 端点尚未打通**。本设计因此不传 `code_challenge`；将来官方支持后再开启，届时需同时避免"未传 `code_challenge` 却传 `code_verifier`"（v3 会按 PKCE 语义拒绝）。
- **前端配合**：`state` 必须随 `code` 原样回传；Vue hash 路由不能带 `#`，用 `redirect_uri` 的 query 形式承载。

### C.3 登录成功后本地账号状态分别是怎样

| 本地生命周期态 | 判定条件 | 响应 | 是否建 token | 数据可见范围 |
|---|---|---|---|---|
| 未绑定 | 无 `(tenant_key, user_id)` 有效绑定行 | `AUTH_THIRD_LOGIN_NOT_BIND` → 前端引导（§B.1） | 否 | — |
| `INVITED` | 已建号未首登 | 允许（首登即转 `ACTIVE`） | 是 | 全量 |
| `ACTIVE` | 正常在职 | 允许 | 是 | 全量 |
| `FROZEN` | 飞书侧冻结 | 允许 | 是 | 全量（可写） |
| `RETIRED` | 管理员标记退休 | **允许** | 是（**只读**） | 本人创建/参与/审批过的记录 |
| `SUSPENDED` | 处罚/异常停用 | **拒绝**（`AUTH_LOGIN_USER_DISABLED`） | 否，且删该用户全部 token | — |
| `MERGED` | 已并入其他账号 | 拒绝，错误体带"已合并至新账号"提示 | 否 | — |
| `DELETED` | 逻辑删除 | 拒绝（`@TableLogic` 查不到，等价"账号不存在"，避免枚举） | 否 | — |

反方观点：「飞书侧已经证明身份，本地停用不用管」。裁决：**不采纳**。飞书证明的是"这个飞书账号在工作"，不是"这个人有权访问 OA"。所以 `SUSPENDED` 必须硬拒；而 `RETIRED` 是**用户明确要求的例外**——离队的人仍然可以回来看自己的记录，只是不能再写。

### C.4 与 yudao 现有代码的对接点（v2 口径：不依赖 JustAuth 的飞书实现）

| 对接点 | 文件 | 改什么 | 风险 |
|---|---|---|---|
| **不再依赖** | `framework/justauth/core/AuthRequestFactory.java:257-258` 的 `case FEISHU` | **不动它**（死代码，只是留着不影响启动）；`application-local.yaml:109-115` 的 `justauth.enabled: false` **保持 false** | 无 |
| **复用表结构** | `system_social_user`（`SocialUserDO`） | 自研 v3 客户端直接 `insert` 一行：`type` / `openid=union_id` / `rawUserInfo` / `nickname` / `avatar` | 低 |
| **复用绑定服务** | `SocialUserServiceImpl.bindSocialUser(:62-81)`、`unbindSocialUser(:84-93)`、`getSocialUserByUserId(:96-107)` | 直接调用，不经过 `getAuthUser` | 中：`:62-81` 是覆盖语义，P1 必须改成显式报错 |
| **复用 token 签发** | `OAuth2TokenServiceImpl.createOAuth2AccessToken` | 通过 `AdminAuthServiceImpl` 内部同类逻辑签发，保证与密码登录的 token 生命周期一致 | 中：需要把 `createTokenAfterLoginSuccess` 的可见性放宽或抽公共方法 |
| **新增** | `foray-server` 内 `ForayFeishuAuthController` / `ForayFeishuClient` / `ForayOauthStateRepository` | v3 授权、换 token、取信息、state 存储、错误映射 | 低（新增模块，不改基座） |
| **新增** | `foray_user_lifecycle` 表 + `ForayRetiredReadOnlyFilter` + 生命周期拦截 | 见 §D | 低 |

**`SocialTypeEnum` 还要不要加飞书？——不加（v2 结论）** [推论，附推理]

1. `SocialTypeEnum` 的第二字段 `source`（`SocialTypeEnum.java:84-88`）**只服务于 JustAuth**：`AuthRequestFactory` 用 `AuthDefaultSource` 反射解析它来构造 `AuthRequest`。
2. 既然飞书登录不再经过 `AuthRequestFactory`，这个枚举对飞书就**没有任何消费方**。
3. 而 `system_social_user.type` 是 `Integer` 裸列（`SocialUserDO`），`SocialUserBindReqDTO` / `SocialUserBindReqVO` 也直接收 `Integer socialType`——**写入绑定不需要枚举校验**。
4. 因此只需约定一个常量值（建议 **`FORAY_SOCIAL_TYPE_FEISHU = 70`**，定义在 foray-server 的常量类里，避开 `SocialTypeEnum` 已占用的 10~60）。**不加进 `SocialTypeEnum`**，也就不存在"70 是否被上游占用"的问题。

- **风险**：[推论] admin 后台的三方绑定列表页会显示一个没有名字的 type=70；若产品要求可读名，则在 foray 前端做 `70 → 飞书` 的映射，或后续再往 `SocialTypeEnum` 加一个只用于展示的常量（那时第二字段填什么无所谓，因为没人反射它）。
- 反方（v1 曾主张加枚举）之所以成立，是因为 v1 打算继续用 JustAuth；v2 不用了，前提变了。

### C.5 出侧（周边应用验票）是什么口径

**结论不变，仍按 v1 的三段式推进** [已证实，详见 `docs/dev/auth-check-token-research.md`]：

1. **现状问题**：响应**没有 `active` 字段**、失败也 HTTP 200；`OAuth2OpenConvert.java:39` 把 `user_type` 硬编码 ADMIN(2)；不校验 scope；client_secret 可放在 query（会进日志）；撤销只有非 RFC 7009 的 `DELETE /admin-api/system/oauth2/token?token=`。
2. **P0（不改基座）**：周边应用**不要**用 `check-token`；改为每应用独立 client + `client_credentials` 换自己的 token。`check-token` 只留给"受信网关"，文档明写"只判 `code==0`"。
3. **P1**：foray-server 加 `CheckTokenAdapterController`（新路径 `/admin-api/foray/auth/introspect`），输出 RFC 7662 风格 `{"active":true,...}` 并修正 `user_type`，不改基座。
4. **P2**：向上游反馈 `active` 与 `user_type` 问题。

**v2 新增一条与退休相关的口径**：周边应用若缓存了 OA 的 token 校验结果，**退休不会使该 token 失效**（退休不删 token），所以"退休后周边 5 分钟内 401"这个 v1 验收项**作废**。周边侧若需要感知退休，必须查 `introspect` 返回的 `lifecycleState` 字段并在本地判只读——这是 P3 的验收项之一。

---

## 6. D. 退休（Retirement）

> **v2 全面重写**。v1 的"销户 = 删除 + 脱敏"方案整体作废，改为"退休 = 状态迁移 + 只读约束 + 可见范围收窄 + 数据全留"。

### D.1 触发器

| 触发器 | 来源 | 语义 | 默认动作 |
|---|---|---|---|
| **飞书离职事件** | `contact.user.deleted_v3`（长连接/Webhook） | **只是线索，不是裁决** | **生成一条「退休待办」**，`lifecycle` **不改**；待办进后台清单 |
| **管理员标记退休** | 后台按钮（需二次确认 + 填写离队日期） | 唯一真正的退休触发器 | → `RETIRED`；保存**角色快照**；不删 token、不删绑定、不删数据 |
| 飞书侧删除账号 | 与离职同一事件族 | 同离职 | 幂等写待办，**不改状态** |
| 飞书侧冻结 | `status.is_frozen = true`（updated 事件） | 冻结不是离职 | 仅标记 `FROZEN`，不删 token（可恢复） |
| 管理员停用（处罚） | `/system/user/update-status` | 临时剥夺访问 | `SUSPENDED` + 删 token（现有逻辑已覆盖"禁用即删 token"，`AdminUserServiceImpl.java:258-275` [已证实]） |
| 长期不活跃 | 定时 Job（>180 天未登录 + 无业务归属） | 清理僵尸账号 | **只输出待办清单**，不自动退休 |
| 对账 Job（P2） | 飞书在职名单 vs 本地 `ACTIVE` 名单 | 事件漏推兜底 | 差集输出为待办，**仍需人点按钮** |

**为什么离职事件不自动触发** [已拍板]：通讯录权限范围配错 / 长连接断线 / 多副本随机投递都会让事件"看起来像离职"或"根本不来"。一旦自动触发，配错一次就是**集体退休事故**。把不可逆动作交给人，是这类事件驱动设计的基本纪律。

### D.2 数据处置（全部保留）

| 数据 | 处置 | 保留什么 / 为什么 |
|---|---|---|
| `system_users` | **保留**，`status` **保持 0**（可登录），`deleted=0` | 退休仍要登录；行本身承载业务外键可解释性 |
| `system_users` 的昵称/手机号/邮箱/头像 | **全部保留，不脱敏** | 见 §D.5：PII 最小化在**收集**端做，不在事后做 |
| `system_social_user` | **保留**，`token` / `raw_user_info` **不清空** | 退休后还要能登录飞书，链路必须完整 |
| `system_social_user_bind` | **保留** | 审计"曾属于谁"，恢复退休时不用重建 |
| `system_oauth2_access_token` | **不主动删除** | 退休用户当前会话应继续可用（只读）；下次登录也不受影响 |
| `system_oauth2_refresh_token` | **不主动删除** | 退休要说能登录，refresh 链路必须保留 |
| Redis `oauth2_access_token:*` | **不删除** | 同上 |
| `foray_feishu_identity` | **保留全部列**（含手机号/邮箱副本） | 恢复退休、换应用灾备、审计都要它 |
| `foray_user_lifecycle.retired_role_snapshot` | **新增写入** | 恢复时原样回填角色，见 §D.6 |
| `foray_attendance_*` | **保留** | 工时结算是劳动记录 |
| `foray_schedule*` / `foray_procurement_*` | **保留**，展示层加"已退休"标记 | 业务记录；"这也是他们奋斗时光的见证" |
| `creator`/`updater`（字符串） | **保留原值** | 审计轨迹 |

**token 不删的理由再强调一次**：v1 的 D.3「已签发 token 立即失效」在本模型下**整节作废**——退休的人必须能登进来只读，删 token 会让他 401 而不是 403。**唯一的例外是 `SUSPENDED`**：处罚性停用仍然删 token。

**孤儿化防护**：foray 表无物理外键，靠"账号永不物理删除"保证可解释性；采购/日程等有审批人的记录，退休后审批人指向"已退休"，必须由流程侧支持"转交"而不是"改历史记录"。

### D.3 "不校验 status" 在退休语境下的正确理解

这是本文必须写清楚的一个**语义翻转**。

| 事实（v1 已证实，结论不变） | `AdminAuthServiceImpl.java:252-255` `refreshToken()` 只调 `refreshAccessToken` 再转 Bean；`OAuth2TokenServiceImpl.java:73-98` 全程不查用户状态；`TokenAuthenticationFilter.java:86-109` 只查 token 有效性 |
|---|---|
| **v1 的判断** | 这是缺口：禁用者手里的 refresh token 仍能续出新 access token |
| **v2 的判断** | **在 `RETIRED` 下这是预期行为，不是漏洞** —— 退休用户的会话**本来就应当**继续有效并可续期 |
| 仍然成立的部分 | 在 `SUSPENDED` 下它**依然是缺口**，因此处罚性停用不能只改状态，必须 `removeAccessToken` + 删 refresh + 删 Redis 键（`AdminUserServiceImpl.java:258-275` 现有逻辑已覆盖禁用分支 [已证实]） |

**结论**：不要把"补 status 校验"当成 P0 的必修项——那会让退休用户登不进去，直接违背决策 3。**要做的是把 `SUSPENDED` 与 `RETIRED` 在代码里彻底分开**：前者走停用链路（删 token），后者只写 `foray_user_lifecycle.state`（不动 `system_users.status`）。

### D.4 审计日志记什么

最小集合（写入 `system_operate_log` + 自建 `foray_user_lifecycle_log` 迁移流水）：

| 字段 | 例 |
|---|---|
| 事件类型 | `PROVISION_MANUAL` / `PROVISION_SYNC` / `BIND` / `UNBIND` / `REBIND` / `LOGIN` / `LOGIN_FAIL` / `SUSPEND` / `RETIRE` / `RESTORE` / `LEAVE_EVENT_TODO` / `LEAVE_TODO_HANDLED` / `MERGE` |
| 主体 | `target_user_id`、`feishu_user_id`、`tenant_key` |
| 操作者 | `operator_user_id`（系统动作填 0） |
| 决策依据 | 待办 id / HR 通知单号（管理员标记退休时必填） |
| 角色快照 | 退休前的 `role_ids` 快照（JSON），恢复时原样回填 |

**约定**：`foray_user_lifecycle_log` **只增不改不删**；`RETIRE` / `RESTORE` 成对出现，任何时刻的"当前态"都能从流水推出来。

### D.5 合规：PIPL 第 19/47 条与"长期保留"的正当性论证

**法条（v1 已核实原文，不变）**
- PIPL 第 19 条：*"除法律、行政法规另有规定外，个人信息的保存期限应当为实现处理目的所必要的最短时间。"*
- PIPL 第 47 条：保存期限届满等情形，个人信息处理者应当**主动删除**；未删除的，个人有权请求删除；技术难以实现的，应采取匿名化等必要安全措施。
- PIPL 释义的法定例外举例：《网络安全法》第 21 条第 3 项日志留存不少于 6 个月；《精神卫生法》病历不少于 30 年；《征信业管理条例》不良信息 5 年。
- 释义同时强调：**处理者要对"保存期限的必要性"负举证责任**——期限越长，越要能说清为什么。

**v2 的处置口径（推翻 v1 的"6 个月脱敏"）**：**业务记录与账号信息在退休后长期保留；不做事后 PII 脱敏；风险通过"PII 最小化收集"前置控制。** [已拍板]

**正当性论证（三条，供法务复核的素材，非法律意见）**

| # | 论据 | 支撑 |
|---|---|---|
| 1 | **成员对组织历史记录的利益**：本系统内的日程、考勤、采购记录是个人在组织内的工作成果与劳动记录，成员本人对其**知悉与访问**有正当利益。保留账号并允许本人只读访问，是**保障而非削弱**信息主体权益 | 用户口径："这也是他们奋斗时光的见证" |
| 2 | **业务审计与可解释性需要**：foray 表用 `bigint` 存用户 id 且**无物理外键**（`sql/mysql/*.sql`），账号一旦删除，审批人、打卡人、结算人全部变成不可解释的裸数字，劳动争议与财务审计将无法自证 | 考勤结算是劳动记录；采购审批是财务档案 |
| 3 | **PII 最小化是收集端义务，可以前置实现**：登录与业务运行只需要 `tenant_key` + `user_id` + `open_id` + `union_id` + 昵称/头像；手机号与邮箱**可以不申请对应字段权限**（`contact:user.phone:readonly`、`contact:user.email:readonly`），从源头不收集就不存在"事后必须脱敏"的问题 | 官方把这两列划为需单独授权的敏感字段 |

**必须向法务明示的残余风险** [已拍板：用户承担]

- PIPL 第 19 条的"最短必要"与第 47 条的"主动删除"在退休场景下**没有直接豁免**；本设计的论据 1、2 属于"目的必要性"的抗辩，**不是法条明文例外**。
- 因此：**这是用户显式接受的设计取舍，法律风险由用户承担。本文只负责把风险写清楚，不代替法务意见。**
- 若未来个人信息主体行使删除权（PIPL 第 47 条"个人有权请求删除"），需要一条**人工例外处置流程**（按人、按请求范围处理，走审批 + 留档），本设计**不提供自动化的删除按钮**。[待确认：处置流程归属]
- **v1 的"6 个月后 PII 脱敏"与 `foray_anonymize_job` 整体作废**，不再建设。

**留存期表（替代 v1 的建议留存策略）**

| 数据 | v2 口径 | 与 v1 的差异 |
|---|---|---|
| 会话（access/refresh token） | **不主动删**（退休可登录） | v1 是"0（立即删）" |
| `system_social_user` 的 `raw_user_info`/`token` | **长期保留** | v1 是"离职后 30 天内清空" |
| `system_users` 昵称/手机号/邮箱/头像 | **长期保留，不脱敏** | v1 是"6 个月内脱敏" |
| `system_users` 行本身 | 长期保留 | v1 是"≥2 年" |
| 考勤/工时、采购/审批记录 | 长期保留 | 一致（口径从"待确认"变为"已定"） |
| 操作日志 | ≥6 个月（《网络安全法》第 21 条） | 一致 |
| 退休事件与状态迁移流水 | 长期保留 | 一致 |

---

## 7. 只读执行与数据可见性（v2 新增，本次最重的工程内容）

### 7.1 会话层：`RETIRED` 拒写

**一个 Filter，一条规则**：登录用户生命周期态为 `RETIRED` 且请求方法**不是 GET/HEAD/OPTIONS** → 直接拒绝。

| 项 | 设计 |
|---|---|
| 位置 | `foray-server` 内，注册在 `TokenAuthenticationFilter` **之后**（需要 `LoginUser`），业务 `@DataPermission` **之前** |
| 判定 | `SecurityFrameworkUtils.getLoginUserId()` → 读 `foray_user_lifecycle.state`（带本地缓存，TTL 60s；退休/恢复时主动失效） |
| 拒绝逻辑 | `throw new AccessDeniedException("账号已退休，仅可查看本人相关记录")` |
| 响应形态 | **HTTP 200 + `{"code":403,"msg":"没有该操作权限"}`** —— 复用 `GlobalExceptionHandler.java:300-305` 的 `accessDeniedExceptionHandler`，`GlobalErrorCodeConstants.java:23` 定义 `FORBIDDEN(403, "没有该操作权限")` [已证实] |
| 错误码选择理由 | 不要造 401。401 会让前端跳登录页，而退休用户的 token 是好的；403 语义是"你有身份但没这个动作的权限"，正是本场景 |
| **必须放行** | ① `/admin-api/system/auth/refresh-token`（GET 已放行，但 `logout` 是 POST，**要显式放行**，否则退休用户点退出会被自己的 Filter 拦下来）；② `PUT /system/user/profile/update-password`？**不放行**（退休用户不需要改密码）；③ 所有 `@PermitAll` 接口天然不经过（Filter 只对已认证请求生效） |
| 豁免清单管理 | 白名单代码内常量，**不做配置项**——白名单一旦可配就会变成绕过只读的后门 |

**为什么不只用 `@PreAuthorize` 权限码**：权限码是"能不能做这个动作"，退休是"这个人整体只读"。逐接口加权限会导致漏一个就破一个；用一个 Filter 是**默认拒绝**，与 §A.1"不留后路"是同一套思维。

### 7.2 数据层：给 foray 三模块真正加上 `@DataPermission`

**现状（已证实，见 §1.2）**：`grep -rn "@DataPermission"` 在 `yudao-module-foray-schedule`、`yudao-module-foray-attendance`、`yudao-module-foray-procurement`、`foray-server` 里**零命中**。唯一相关的是 `ProcurementCodeSeqMapper.java:36` 的 `@InterceptorIgnore(tenantLine = "true", dataPermission = "true")`——那是取号表，主动关掉是**正确的**（取号必须全局串行，不能被数据权限过滤）。所以现状不是"用了但没用起来"，而是**一份业务 Mapper 都没被数据权限管过**。

**框架已具备的能力（直接用，不自己造轮子）** [已证实]

| 机制 | 位置 | 对本文的约束 |
|---|---|---|
| `@DataPermission` 注解 | `DataPermission.java` | **不加注解也默认开启**；`enable()/includeRules()/excludeRules()` |
| 规则解析 | `DataPermissionRuleFactoryImpl.getDataPermissionRule` | `DataPermissionContextHolder` 为空 → 返回**全部规则**；`@DataPermission(enable=false)` → 返回空 |
| 规则拼 SQL | `DataPermissionRuleHandler.getSqlSegment` | 按 `rule.getTableNames()` 逐规则 **AND** 拼 |
| 内置规则 | `DeptDataPermissionRule` | 只认 **`dept_id`** 与 **`user_id`** 两个列名常量；`getAll()` 为真时**不加任何条件** |
| 注册处 | `DataPermissionConfiguration.java` | 目前只注册了 `AdminUserDO` 与 `DeptDO`，**foray 表一个都没注册** |
| `userType` 门禁 | `DeptDataPermissionRule` | `userType != ADMIN` 直接返回 null（即不过滤） |

**关键结论**：内置的 `DeptDataPermissionRule` **能直接表达"本人 or 本部门"**，但**表达不了"本人 or 在参与人表里"**。后者必须新增一条自定义规则。

### 7.3 `RETIRED` 的可见范围怎么解析

**语义**：`RETIRED` 用户的可见集合 =
`{ x | x.user_id = 本人 }` **OR** `{ x | 本人在该记录的参与人/审批人中 }`

**字段映射（逐个从 SQL 核实，不是猜的）**

| 表 | 本人字段 | 参与/审批字段 | 证据 |
|---|---|---|---|
| `foray_schedule` | **`owner_user_id`** | 参与人在子表 | `sql/mysql/foray_schedule.sql:44` `owner_user_id bigint DEFAULT NULL COMMENT '负责人用户编号（冗余自参与人 role=1…）'` |
| `foray_schedule_participant` | **`user_id`** | 本表即参与人表 | `foray_schedule.sql:68` `user_id bigint NOT NULL`、`:69` `role`（1 负责人 / 2 参与人 / 3 关注者） |
| `foray_attendance_punch` | **`user_id`** | — | `sql/mysql/foray_attendance.sql:28` |
| `foray_attendance_weekly_summary` | **`user_id`** | — | `foray_attendance.sql:79` |
| `foray_attendance_leave` | **`user_id`** | — | `foray_attendance.sql:139` |
| `foray_attendance_day_row`（工时明细） | **`user_id`** | — | `foray_attendance.sql:114` |
| `foray_attendance_duty`（值日） | **`user_id`** | — | `foray_attendance.sql:166` |
| `foray_procurement_application`（采购申请主表） | **`start_user_id`**（申请人） | **`dept_leader_user_id`**（部门负责人快照，即审批人） | `sql/mysql/foray_procurement.sql:37` `start_user_id bigint NOT NULL COMMENT '申请人用户编号'`、`:39` `dept_leader_user_id` |
| `foray_procurement_item` / `_invoice` / `_code_seq` | 无用户列 | 经 `application_id` 关联主表 | `foray_procurement.sql:60/86/114` 只有 `creator` 字符串 |
| `foray_attendance_rule` | 无用户列（全局规则） | — | `foray_attendance.sql:55` 无 `user_id` |
| `foray_attendance_settlement_log` | 无用户列 | — | `foray_attendance.sql:195` 仅有 `failed_user_ids varchar(1024)` |

**注意**：`creator` 是 yudao 审计字段（`varchar`），**不能**当数据范围依据——退休用户改名/合并后它与 `bigint` 用户 id 对不上。采购的权威"创建人"是 **`start_user_id`**。

**实现方案**

1. **新增 `ForayRetiredDataPermissionRule implements DataPermissionRule`** [推论]
   - `getTableNames()` 返回上表里所有带 `user_id`/`owner_user_id`/`start_user_id`/`dept_leader_user_id` 的表名；
   - `getExpression(tableName, alias)`：
     - 若当前登录用户生命周期态 **≠ `RETIRED`** → 返回 `null`（**不加任何条件，保持今天的全量可见行为**）；
     - 若为 `RETIRED` → 返回 `user_id = {本人}`；对 `foray_schedule` 返回 `owner_user_id = {本人} OR id IN (SELECT schedule_id FROM foray_schedule_participant WHERE user_id = {本人})`；对 `foray_procurement_application` 返回 `start_user_id = {本人} OR dept_leader_user_id = {本人}`。
   - **注意 `DeptDataPermissionRule` 的 `getAll()` 优先**：如果某角色是 `DataScopeEnum.ALL(1)`，内置规则会返回 `null`（不过滤），两条规则是 **AND** 拼接，只要我们的规则返回条件，`AND null` 就等于我们的条件——**顺序无关，安全**。但必须确认 `RetiredRule` 自己不能因为 `getAll` 之类的短路逻辑放行。[推论，需 P3 联调验证]
2. **注册**：在 foray-server 新增 `DataPermissionConfiguration`，把 `ForayRetiredDataPermissionRule` 注册为 `DataPermissionRule` bean。
3. **不要用 `@DataPermission` 注解逐 Mapper 标**：注解默认开启，规则按表名生效即可；唯一的显式注解用在**必须不受过滤**的地方（如全局配置表查询、取号）——现状里 `ProcurementCodeSeqMapper` 已经正确这么做了。

### 7.4 风险：加 `@DataPermission` 会改变在职用户的现有行为

**这是本节最需要被读到的一句**：目前 foray 三模块**没有一条数据权限规则**，所以无论什么角色、什么数据范围设置，**所有人看到的都是全量数据**（`DataPermissionContextHolder` 有用户上下文时返回全部规则，但没有 foray 规则匹配到表，等于不过滤）。

一旦把 `ForayRetiredDataPermissionRule` 注册上去：

| 风险 | 说明 | 缓解 |
|---|---|---|
| 规则写错就把在职用户也收窄了 | 只要 `getExpression` 对非 `RETIRED` 没返回 `null`，全体在职用户立刻"看不到别人的数据" | 单元测试断言：`ACTIVE` 用户 → `getExpression` 恒返回 `null` |
| `dept_id` 列误命中 | `DeptDataPermissionRule` 只认 `dept_id`/`user_id`；foray 表恰好有 `dept_id`（采购申请 `:38`），若被注册进该规则会叠加部门过滤 | **不把 foray 表加进 `DeptDataPermissionRuleCustomizer`**，只走自定义规则 |
| easy-trans / 字典翻译被过滤 | `DataPermissionRuleFactoryImpl` 对翻译调用返回空规则，但自定义规则若自己读 `DataPermissionContextHolder` 要照抄这个判断 | 直接复用框架的 `DataPermissionRuleHandler`，不自建拦截 |
| 跨租户调用 | `SecurityFrameworkUtils.skipPermissionCheck()`：`visitTenantId != null && != tenantId` 时跳过 | 单租户部署下不触发，仍要在回归里跑一遍 |
| 取号表被过滤 | `foray_procurement_code_seq` 若被误纳入规则会导致取号失败 | 保持 `ProcurementCodeSeqMapper` 现有 `@InterceptorIgnore` |

### 7.5 回归清单（P3 必跑，逐条签字）

**自动化用例（建议先写成 SpringBootTest + H2/测试库）**

| # | 用例 | 期望 |
|---|---|---|
| R-01 | `ACTIVE` 用户查 `foray_schedule` 分页 | 与改动前**完全一致**（全量、条数相同） |
| R-02 | `ACTIVE` 用户查 `foray_procurement_application` 分页 | 同上 |
| R-03 | `ACTIVE` 用户查 `foray_attendance_punch` / `_weekly_summary` / `_leave` / `_day_row` / `_duty` | 同上 |
| R-04 | `RETIRED` 用户查 `foray_schedule` 分页 | 只返回 `owner_user_id=本人` 或 `foray_schedule_participant.user_id=本人` 的记录 |
| R-05 | `RETIRED` 用户查 `foray_procurement_application` 分页 | 只返回 `start_user_id=本人` 或 `dept_leader_user_id=本人` |
| R-06 | `RETIRED` 用户查考勤五表 | 只返回 `user_id=本人` |
| R-07 | `RETIRED` 用户 `POST /foray/schedule/create` | HTTP 200 + `code=403` |
| R-08 | `RETIRED` 用户 `PUT /foray/attendance/punch`（打卡） | `code=403` |
| R-09 | `RETIRED` 用户 `POST /foray/procurement/application/submit` | `code=403` |
| R-10 | `RETIRED` 用户 `POST /system/auth/logout` | 放行（白名单） |
| R-11 | `RETIRED` 用户 `GET /system/auth/get-permission-info` | 放行，返回只读菜单 |
| R-12 | 管理员把用户标记退休后 60 秒内 | 该用户下一次写请求即被拒（缓存失效验证） |
| R-13 | 管理员恢复退休 | 角色回到快照值，写能力恢复，数据可见范围回到全量 |
| R-14 | `SUSPENDED` 用户 | 登录被拒；已有 token 失效（走停用链路） |
| R-15 | 跨租户调用（`visitTenantId` 非空） | 行为与改动前一致 |

**手工接口清单（逐接口点一遍，因为 `@DataPermission` 是 SQL 级改写，看 SQL 日志最可靠）**

- 日程（`/foray/schedule`）：`POST /create`、`PUT /update`、`PUT /update-time`、`PUT /update-participants`、`PUT /cancel`、`DELETE /delete`、`GET /get`、`GET /page`、`GET /list-by-time-range`、`GET /list-by-user-and-period`、`GET /summary`；提醒 `/foray/schedule/reminder` 的 `POST /create`、`DELETE /delete`、`GET /get`、`GET /list`
- 考勤：`/foray/attendance/punch`（`POST`、`GET /my-page`、`GET /page`、`POST /{id}/correction`）、`/foray/attendance/leave`（`POST`、`DELETE /{id}`、`GET /my-page`、`GET /page`）、`/foray/attendance/week`（`GET /my`、`GET /page`、`GET /versions`、`POST /settle`、`GET /settlement-log/page`）、`/foray/attendance/duty`（`POST`、`DELETE /{id}`、`GET /list`、`GET /page`）、`/foray/attendance/rule`（`PUT`、`GET`，无用户维度，只需确认不被误过滤）
- 采购：`/foray/procurement/application` 的 `POST /create`、`PUT /update`、`DELETE /delete`、`DELETE /delete-list`、`GET /get`、`GET /page`、`POST /submit`、`POST /cancel`、`POST /purchase`、`POST /close`；发票 `/foray/procurement/invoice` 的 `/upload`、`/update`、`/delete`、`/download`、`/page`

**验收方法**：开 `mybatis-plus` SQL 日志，对每个接口抓一条 SQL，人工确认：`ACTIVE` 用户**没有任何额外 WHERE**；`RETIRED` 用户带上了期望的条件。

---

## 8. 生命周期状态机

### 8.1 状态定义（`foray_user_lifecycle.state`，与 `system_users.status/deleted` 联合判定）

| 状态 | 含义 | `system_users` 侧 | 能否登录 | 能否写 |
|---|---|---|---|---|
| `INVITED` | 已建号未首次登录 | `status=0`，`password` 为临时/未设 | 是（凭飞书） | 是 |
| `ACTIVE` | 正常在职可用 | `status=0, deleted=0` | 是 | 是 |
| `FROZEN` | 飞书侧冻结/暂停（可恢复） | `status=0`（**不建议 1**，否则解冻后要人工解禁） | 是 | 是 |
| `SUSPENDED` | **处罚 / 异常导致的不可登录** | `status=1, deleted=0`，token 全删 | **否** | 否 |
| **`RETIRED`** | **光荣离队：可登录、只读、数据全留** | **`status=0`（保持可登录）**，token **不删** | **是** | **否（只读）** |
| `MERGED` | 已并入其他账号 | `status=0`，`deleted=0`，保留占位 | 否（登录时显式拒绝） | 否 |
| `DELETED` | 逻辑删除（**v2 起不再由退休触发**） | `deleted=1` | 否 | 否 |

**`RETIRED` 与 `SUSPENDED` 的区别（必须记牢）**

| 维度 | `SUSPENDED` | `RETIRED` |
|---|---|---|
| 触发 | 处罚、安全事件、异常 | 管理员手动标记（光荣离队） |
| 登录 | **拒绝**（`validateUserStatus` 抛 `AUTH_LOGIN_USER_DISABLED`，`AdminAuthServiceImpl.java:95-99`） | **允许** |
| token | 全部删除（`AdminUserServiceImpl.java:258-275`） | 全部保留 |
| 数据 | 不可见 | 可见范围收窄到本人相关 |
| 可逆性 | 管理员启用即可 | 管理员恢复，回到**角色快照** |
| `system_users.status` | **1** | **0** |

**⚠️ 最容易犯的错**：把退休实现成 `system_users.status=1`。`validateUserStatus`（`:95-99`）和 `updateUserStatus`（`:258-275`，禁用时删 token）会联手把这个人彻底关在门外——**退休用户将永远登不进来**，直接违背决策 3。**退休态只记在 `foray_user_lifecycle.state` 里。**

**`LEFT` 状态的处置**：v1 曾列过一个"`LEFT`（离职，SUSPENDED 子类）"的可选项。v2 **删除它**——离职语义已由 `RETIRED` 承载，再留一个 `LEFT` 只会造成"这次离职该选哪个"的歧义。存量若已有 `LEFT` 数据，迁移脚本统一改为 `RETIRED` [推论：存量数据未知，需上线前 `SELECT DISTINCT state` 确认]。

### 8.2 迁移表

| 当前状态 ↓ / 事件 → | 手工建号 | 同步建号 | 飞书登录成功 | 飞书 updated | **飞书离职事件** | 管理员停用 | 管理员启用 | **管理员标记退休** | **管理员恢复** | 主动注销申请 | 管理员删除 | 账号合并 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| （无） | → `INVITED` | → `INVITED` | ✗（不建号） | — | — | — | — | — | — | — | — | — |
| `INVITED` | ✗ | 幂等 | → `ACTIVE` | → `ACTIVE`(若在职) | **只写待办** | → `SUSPENDED` | ✗ | → `RETIRED`（写快照） | ✗ | ✗ | → `DELETED` | → `MERGED` |
| `ACTIVE` | ✗ | 幂等(不改态) | 幂等(刷新 token) | 更新属性，态不变 | **只写待办** | → `SUSPENDED` | ✗ | → `RETIRED`（写快照） | ✗ | ✗ | → `DELETED` | → `MERGED` |
| `FROZEN` | ✗ | 幂等 | → `ACTIVE`(飞书解冻) | 解冻后 → `ACTIVE` | **只写待办** | → `SUSPENDED` | → `ACTIVE` | → `RETIRED`（写快照） | ✗ | ✗ | → `DELETED` | ✗ |
| `SUSPENDED` | ✗ | 幂等 | **拒绝登录** | 若事件说在职 → `ACTIVE`(需管理员确认) | 只写待办 | 幂等 | → `ACTIVE`（**不改退休**，回到停用前态） | → `RETIRED`（需先确认不是安全事故） | ✗ | ✗ | → `DELETED` | → `MERGED` |
| **`RETIRED`** | ✗ | 幂等（**不得复活**） | **允许（只读）** | 更新属性，态不变 | 幂等（只写待办） | 不允许（处罚请走"先恢复再停用"）| ✗ | 幂等 | **→ `ACTIVE`，角色回填快照** | ✗ | → `DELETED` | ✗ |
| `MERGED` | ✗ | ✗ | `SUSPENDED`(指向被并账号时) | ✗ | 只写待办 | 幂等 | ✗ | ✗ | ✗ | ✗ | → `DELETED` | 幂等 |
| `DELETED` | 新建账号（不复用 id） | ✗ | ✗ | ✗ | ✗ | ✗ | ✗ | ✗ | ✗ | ✗ | ✗ | ✗ |

约定：
- **所有迁移必须写 `foray_user_lifecycle_log`（from/to/事件/操作者/时间）**；`✗` 表示该事件在此态下应仅记审计、不改状态（幂等空操作）。
- **`RETIRED ↔ ACTIVE` 是唯一可反复横跳的边**。退休快照 `retired_role_snapshot`（JSON 存 `role_ids`）在进入 `RETIRED` 时写入，恢复时原样回填并清空快照（或保留为历史）。
- **飞书离职事件列里没有任何一个格子写"改状态"**——这是决策 4 在表格上的体现。

---

## 9. 分阶段落地计划

### P0 · 能登录（v3 直连 + 手工建号 + 自助绑定 + 未绑定引导）

目标：一个已有本地账号的人，能用飞书登录进 OA，并看到自己的数据；没有账号的人得到明确指引。

| 改动 | 文件/表 | 预估 | 风险 |
|---|---|---|---|
| 飞书 v3 登录 Controller | `foray-server` 新增 `ForayFeishuAuthController`（`/foray/auth/feishu/authorize`、`/callback`） | 8h | 新增模块，不改基座 |
| v3 客户端 | `ForayFeishuClient`：`oauth/v3/token` + `authen/v1/user_info` | 6h | 需正确映射 v3 业务错误码（20003/20004/20010/20065） |
| state 存储 | `ForayOauthStateRepository`（Redis GETDEL，TTL 300s）+ code 重放 SETNX | 4h | Redis 不可用时登录不可用（可接受） |
| 身份表 | 新表 `foray_feishu_identity`（`tenant_key` + `feishu_user_id` 唯一） | 3h | 新表，无破坏 |
| 复用绑定 | 调 `SocialUserServiceImpl.bindSocialUser/getSocialUserByUserId`，`type=70` foray 常量 | 3h | `bindSocialUser` 是覆盖语义，P1 修 |
| 生命周期表（最小版） | 新表 `foray_user_lifecycle`（`user_id`/`state`/`retired_at`/`retired_role_snapshot`） | 3h | 新表 |
| 签发 token | 复用 `createTokenAfterLoginSuccess` 的校验与签发，登录后写生命周期 `INVITED→ACTIVE` | 4h | 基座核心方法，需回归密码登录/短信 |
| 未绑定引导 | 前端引导页 + 后端返回 `AUTH_THIRD_LOGIN_NOT_BIND` | 4h | — |
| 手工建号 | `/system/user/create`（现成）+ 建号后引导绑定 | 0 | — |

**验收判据（可执行）**
1. `curl -i /admin-api/foray/auth/feishu/authorize` 返回 302，`Location` 以 `https://accounts.feishu.cn/open-apis/authen/v1/authorize?` 开头且含 `client_id`、`response_type=code`、`redirect_uri`、`state`。
2. 完成授权后，用返回的 accessToken 调用 `GET /admin-api/foray/schedule/page` 返回 HTTP 200 且 `code=0`。
3. 用**没有绑定**的飞书身份登录，返回 `AUTH_THIRD_LOGIN_NOT_BIND`，且 `SELECT COUNT(*) FROM system_users` **前后不变**（证明没有建号）。
4. 把同一 `code` 用两次：第二次返回 `CODE_REPLAYED`（或飞书 `20065`），**不能**签发第二个 token。
5. 把同一 `state` 用两次：第二次返回 `STATE_INVALID`。
6. 用另一个租户的飞书账号登录：被 `tenant_key` 校验拒绝。
7. `application-local.yaml` 的 `justauth.enabled` 仍为 `false`，应用启动日志中**没有** `AuthFeishuRequest` 相关调用。

### P1 · 绑定治理（唯一约束 + 未绑定清单 + 管理员代绑）

| 改动 | 文件/表 | 预估 | 风险 |
|---|---|---|---|
| `system_social_user` 加 `open_type` + 生成列唯一键 | `create_tables.sql`、迁移 SQL | 4h | **必须在测试库演练**；`deleted` 类型先核对（`bit(1)` 兼容性） |
| `bindSocialUser` 冲突显式报错 | `SocialUserServiceImpl.java:62-81` | 2h | 基座核心 |
| `selectFirstOne` → `selectOne` | `SocialUserMapper.java:19-22` | 1h | 重复数据未清会炸（先清后改） |
| 未绑定清单 | 新 Job + 报表：飞书通讯录成员 − 已绑定 | 4h | 依赖 P2 的通讯录读取，可先用手工名单 |
| 管理员代绑/解绑审计 | `/system/social-user/*` + `foray_user_lifecycle_log` | 3h | — |

**验收判据（可执行）**
1. 构造 `(type, openid, deleted_flag)` 冲突的插入，写入被拒且返回明确业务错误码（不是覆盖）。
2. 存量重复清单 `SELECT type, openid, COUNT(*) ... HAVING COUNT(*)>1` 返回空集。
3. `GET` 未绑定清单接口输出的每条记录，都能在后台一键发起代绑。
4. 代绑、解绑各一次，`foray_user_lifecycle_log` 中有对应行（含 `operator_user_id`）。

### P2 · 通讯录同步 + 离职待办（不自动退休）

| 改动 | 文件/表 | 预估 | 风险 |
|---|---|---|---|
| 部门同步 → `system_dept` | 新 Service + Job | 12h | 部门删除/改名映射；`open_department_id` vs `department_id` 选型 |
| 成员同步 → `system_users` | 同上 | 12h | **只增不删**（不因同步漏推就停用/退休） |
| 事件订阅（长连接） | 新 `FeishuEventListener` | 8h | 3 秒内处理完；多副本部署随机投递 → **必须幂等** |
| **离职事件 → 待办** | 写 `foray_leave_todo`（`source`/`feishu_event`/`target_user_id`/`status`） | 3h | **绝不改生命周期态**；幂等、乱序 |
| 对账 Job（在职名单 vs 本地 `ACTIVE`） | Job | 4h | 事件漏推兜底，差集同样只出待办 |
| 待办处理界面 + 一键标记退休 | 后台页面 + `POST /foray/user/{id}/retire` | 6h | 需二次确认 + 填离队日期 |

**验收判据（可执行）**
1. 构造一条 `contact.user.deleted_v3` 事件：`foray_leave_todo` 新增 1 行，`foray_user_lifecycle.state` **不变**，该用户仍能登录。
2. 同一事件重复投递 3 次：`foray_leave_todo` 仍是 1 行（幂等键 `(tenant_key, feishu_user_id, event_type, event_id)`）。
3. 从待办页点"标记退休"：`state='RETIRED'`、`retired_role_snapshot` 非空、`system_users.status` 仍为 0。
4. 通讯录新增一名成员：被同步为 `INVITED`。
5. 对账 Job 输出 `飞书在职 − 本地ACTIVE` 与 `本地ACTIVE − 飞书在职` 两个差集，均为待办清单而非状态变更。

### P3 · 退休态（只读 + 数据可见性 + 恢复）

| 改动 | 文件/表 | 预估 | 风险 |
|---|---|---|---|
| `ForayRetiredReadOnlyFilter` | `foray-server` 新增 Filter + 白名单常量 | 4h | 放行 `logout`；缓存 60s 失效 |
| `ForayRetiredDataPermissionRule` | foray-server 新增规则 + 注册配置 | 12h | **改变在职用户行为**，见 §7.4 |
| 权限缓存失效 | 退休/恢复时 evict 本地缓存 | 2h | — |
| 恢复退休 | `POST /foray/user/{id}/restore`，回填角色快照 | 3h | 快照缺失时的兜底（回 `ACTIVE` + 无角色 + 告警） |
| 出侧 `introspect` 增加 `lifecycleState` | `CheckTokenAdapterController` | 3h | 见 §C.5 |
| 回归 | §7.5 的 15 条用例 + 37 个接口手工点检 | 16h | **必做，不可跳** |

**验收判据（可执行）**
1. §7.5 的 R-01 ~ R-15 全部通过。
2. `RETIRED` 用户 `POST` 任意 foray 写接口返回 HTTP 200 + `body.code=403`；同一用户 `GET` 同模块接口返回正常数据。
3. `RETIRED` 用户能成功调用 `POST /system/auth/logout`（白名单验证）。
4. 数据面：`RETIRED` 用户 A 查询到自己作为**参与人**（`foray_schedule_participant.role=2`）的日程，查不到与他无关的日程。
5. 恢复：管理员恢复后，该用户 `ACTIVE`、角色与退休前一致（比对 `retired_role_snapshot`）、能正常创建日程、能看到全量数据。
6. 监控：抓 `RETIRED` 用户请求的 SQL 日志，确认 WHERE 中带了 `user_id=?` / `owner_user_id=?` / `start_user_id=?` 条件。
---

## 10. 与需求文档（`docs/dev/demand/backend.md`）的冲突点

| # | 需求原文 | 冲突 | 处置 |
|---|---|---|---|
| 1 | :29「飞书登录，走 OAuth2 授权码模式（**方案 A，零改核心**）」 | **v2 已不使用 JustAuth**，飞书 v3 直连是 foray 自建 Controller，所以"方案 A / 零改核心"这个提法**整个失效**；同时 `SocialTypeEnum` 也不再需要加飞书（§C.4），"必须改核心"这条理由反而消失了 | 需求文档应改为："**飞书登录走自研 v3 直连（foray-server 新增 `/foray/auth/feishu/*`），不经过 JustAuth、不修改 system 模块的社交登录枚举**；system 侧只被复用，不被修改" |
| 2 | :30「走 `/oauth2/check-token` 验票」 | 路径错误（真实 `/admin-api/system/oauth2/check-token`）；且该端点无 `active`、`user_type` 硬编码、不校验 scope、需 client_secret 过 URL | 路径改正；出侧改 `client_credentials` + foray `introspect` 适配层（§C.5） |
| 3 | :30「周边应用经 `system_oauth2_client` 注册 client」 | 每个周边应用拿 OA client 的 secret 去调验票 = 任意周边可冒充任意用户 | 每应用独立 client；验票只对受信网关开放 |
| 4 | §2「复用（零代码）：`system` 承担账号/…/飞书 SSO/审计」 | `system` 并没有"飞书 SSO"，也没有生命周期/退休能力 | 明确写："account lifecycle 属于 foray 自建能力，system 只提供账号与绑定底座" |
| 5 | §5「建表：含租户 + 审计字段」 | `system_social_user`/`system_social_user_bind`/`system_social_client` **都无 `tenant_id`** | 新增 foray 表遵循约定含 `tenant_id`；基座表不强行加 |
| 6 | §5「多租户：单组织，建议 `yudao.tenant.enable: false`」 | 关闭多租户后，`socialLogin` 里的 tenant 上下文为 null | 已确认单租户可跑；新增的 foray 表读写不能依赖 tenant 拦截器 |
| 7 | 需求未提及退休 | 退休 = 可登录 + 只读，与"账号停用即下线"的常规理解相反 | 在需求文档补一节"退休账号：可登录只读"，避免后续被当成 bug 修掉 |

---

## 11. 风险表

| ID | 风险 | 影响 | 概率 | 缓解 | 责任方 |
|---|---|---|---|---|---|
| R1 | ~~JustAuth 走 v1 端点随时下线~~ → **v2 已消除**：改 v3 直连后不再依赖 v1 预授权码接口 | — | — | 保留此行仅为记录 v1 风险的关闭原因 | — |
| R2 | ~~`socialLogin` 无状态校验~~ → **v2 语义翻转**：退休需要可登录，该缺口在 `RETIRED` 下是预期行为；但 `SUSPENDED` 下仍是缺口 | 处罚停用不彻底 | 中 | 停用必须走 `updateUserStatus`（禁用即删 token，`AdminUserServiceImpl.java:258-275`）；**不要**在登录链路统一加 status 校验，否则退休用户登不进 | 开发 |
| R3 | `(type,code,state)` 命中即跳过校验，state 可重放 | 会话劫持/重放 | 中 | v2 用 Redis GETDEL + code SETNX 双拦截（§C.2） | 开发 |
| R4 | `system_social_user` 重复行 → `selectFirstOne` 取错人 | 冒名登录 | 中 | P1 唯一键 + 先清数据 | 开发 + DBA |
| R5 | 通讯录权限范围配错 → 事件不推送、同步漏人（**无报错**） | 待办清单漏项 | 高（易错） | 对账 Job + 离职演练；**因不自动退休，漏推不会造成误伤** | 飞书管理员 |
| R6 | 重建飞书应用导致 union_id 全变 | 全员掉绑 | 低 | `(tenant_key, user_id)` 做主键（§B.5） | 架构 |
| R7 | Redis 故障时"删 Redis=失效"不成立；MySQL 回查甚至把 refresh token 当 access 用 | 处罚停用的失效不彻底 | 中 | 处罚停用走 `removeAccessToken(userId)` + 撤销缓存；**退休场景不受影响（本来就不删）** | 开发 |
| R8 | check-token 无 `active`、user_type 恒 ADMIN | 周边误判、越权 | 高 | P0 禁用 check-token；P3 introspect 增加 `lifecycleState` | 架构 |
| R9 | foray 业务表无外键 + 账号被物理删除 → 孤儿行 | 结算/审批不可解释 | 低 | v2 不删除账号，风险自然消失；仍建议对账 Job 兜底 | 开发 |
| R10 | 长连接多副本部署时事件随机投递到一个客户端 | 待办漏建 | 中 | 幂等 + 对账；只影响待办条数，不影响账号状态 | 运维/开发 |
| R11 | state 存 Redis 但部署为单实例 → 未来扩多实例需改存储 | 迁移成本 | 低 | 一开始就用 Redis，不用本地 Map | 开发 |
| R12 | ~~匿名化 Job 不可逆~~ → **v2 取消**：不做脱敏，无不可逆操作 | — | — | 关闭 | — |
| R13 | **长期保留 PII 的合规敞口**（PIPL 第 19/47 条无明文豁免） | 合规风险、被投诉/处罚 | 中 | 论据见 §D.5；**风险由用户显式承担**；另备人工删除请求处置流程 | 法务 + 用户 |
| R14 | 退休 = 只读，但**周边应用看不到这个约束** | 周边接口仍可写 | 中 | P3 在 introspect 返回 `lifecycleState`；周边接入文档写明必须判读 | 架构 |
| R15 | 补 `@DataPermission` 改变在职用户现有行为 | 在职用户突然看不到数据（P0 级事故） | **中高** | §7.4 风险表 + §7.5 的 15 条回归用例 + 逐接口 SQL 日志点检 | 开发 |
| R16 | `DeptDataPermissionRule` 的 `getAll()` 短路可能让自定义规则失效 | 退休用户仍见全量 | 中 | P3 联调时专门构造"角色为 ALL 的退休用户"用例 | 开发 |
| R17 | 退休快照丢失（`retired_role_snapshot` 为空）导致恢复后无权限 | 恢复不可用 | 低 | 恢复时若快照为空 → 回 `ACTIVE` + 无角色 + 告警给管理员 | 开发 |
| R18 | 飞书授权页的 PKCE 与 v3 token 端点尚未打通（官方原文） | 想上 PKCE 时受阻 | — | v2 不启用 PKCE；官方支持后再评估 | 飞书侧 |

---

## 12. 需要外部配合方能定论的事项（待确认清单）

> v2 已删除所有"由用户拍板"的事项（自助建号、留存期、冷静期、脱敏策略均已定案）。下表只留**必须由外部方配合**的。

**需要飞书管理员**
1. 自建应用创建、app_id/app_secret 下发方式；
2. 权限申请与审核周期：`contact:user.employee_id:readonly`（**必须**）、`contact:user.employee:readonly`（建议）、通讯录读取（P2）；
3. 通讯录数据权限范围（是否只给"Foray 战队"）；
4. 重定向 URL 登记的确切值（需与部署域名一致，逐字节匹配）；
5. 事件订阅方式（长连接 vs Webhook，取决于部署网络）；
6. 飞书企业 `tenant_key`；
7. `user_id` 的取值规则（是否等于工号；改组规则等于换身份）。

**需要运维**
8. `foray-server` 对外可达性（重定向 URL 要求浏览器可达，不能只是内网）；
9. Redis 是否与基座共用、键前缀约定、是否支持 `GETDEL`（Redis ≥ 6.2）；
10. 是否单实例部署（决定长连接与 state 存储）；
11. 数据库变更窗口与备份策略（P1 的唯一键变更）。

**需要法务**
12. **长期保留退休账号 PII 的风险承担确认**（§D.5 的三条正当性论证是否成立、是否需要补隐私政策条款）；**这是"确认风险已被告知"，不是"待你决定要不要保留"**——保留已是定案。
13. 个人信息主体行使删除权（PIPL 第 47 条）时的人工处置流程归属。

**实现层待实测**
14. `authen/v1/user_info` 在本企业应用下是否真的返回 `user_id`（需先批 `contact:user.employee_id:readonly`）[待确认]；
15. `system_social_user.deleted` 的真实列类型与生成列方案兼容性；
16. `ForayRetiredDataPermissionRule` 与 `DeptDataPermissionRule` 的 AND 组合在"角色数据范围为 ALL"时是否符合预期；
17. 飞书授权页 PKCE 对 `oauth/v3/token` 的支持时间表（当前官方明确未支持）。

---

## 13. 来源

**飞书开放平台官方文档（本轮实测抓取 `.md` 版本，2026-12-02）**
- [获取授权码（`accounts.feishu.cn/open-apis/authen/v1/authorize`）](https://open.feishu.cn/document/common-capabilities/sso/api/obtain-oauth-code)
- [获取 user_access_token（v3，`accounts.feishu.cn/oauth/v3/token`）](https://open.feishu.cn/document/uAjLw4CM/ukTMukTMukTM/authentication-management/access-token/get-user-access-token-v3)
- [获取 user_access_token（v2，页首标注"历史版本"）](https://open.feishu.cn/document/uAjLw4CM/ukTMukTMukTM/authentication-management/access-token/get-user-access-token)
- [刷新 user_access_token](https://open.feishu.cn/document/uAjLw4CM/ukTMukTMukTM/authentication-management/access-token/refresh-user-access-token-v3)
- [获取用户信息（`authen/v1/user_info`）](https://open.feishu.cn/document/uAjLw4CM/ukTMukTMukTM/reference/authen-v1/user_info/get)
- [获取登录预授权码（`authen/v1/index`，页首标注"历史版本"）](https://open.feishu.cn/document/server-docs/authentication-management/login-state-management/obtain-code)
- [获取 user_access_token（v1，`authen/v1/access_token`，JustAuth 走的旧链路）](https://open.feishu.cn/document/uAjLw4CM/ukTMukTMukTM/reference/authen-v1/authen/access_token)
- [用户身份概述（user_id / union_id / open_id）](https://open.feishu.cn/document/server-docs/contact-v3/user/field-overview)
- [获取部门直属用户列表](https://open.feishu.cn/document/server-docs/contact-v3/user/find_by_department)
- [获取子部门列表](https://open.feishu.cn/document/server-docs/contact-v3/department/children)
- [员工离职事件 `contact.user.deleted_v3`](https://open.feishu.cn/document/server-docs/contact-v3/user/events/deleted)
- [员工入职事件 `contact.user.created_v3`](https://open.feishu.cn/document/server-docs/contact-v3/user/events/created)
- [员工信息被修改事件 `contact.user.updated_v3`](https://open.feishu.cn/document/server-docs/contact-v3/user/events/updated)
- [使用长连接接收事件](https://open.feishu.cn/document/develop-a-webhook)
- [权限范围资源介绍（通讯录权限范围）](https://open.feishu.cn/document/ukTMukTMukTM/uETNz4SM1MjLxUzM/v3/guides/scope_authority)

**仓库源码（只读核对，路径均为工作区相对路径）**
- `yudao-module-system/yudao-module-system-api/src/main/java/cn/iocoder/yudao/module/system/enums/social/SocialTypeEnum.java:84-88`
- `yudao-module-system/yudao-module-system-server/src/main/java/cn/iocoder/yudao/module/system/framework/justauth/core/AuthRequestFactory.java:57-59, 257-258`
- `yudao-module-system/yudao-module-system-server/src/main/java/cn/iocoder/yudao/module/system/dal/dataobject/social/SocialUserDO.java`
- `yudao-module-system/yudao-module-system-server/src/main/java/cn/iocoder/yudao/module/system/dal/dataobject/social/SocialClientDO.java:33-82`
- `yudao-module-system/yudao-module-system-server/src/main/java/cn/iocoder/yudao/module/system/service/social/SocialUserServiceImpl.java:62-81, 84-107`
- `yudao-module-system/yudao-module-system-server/src/main/java/cn/iocoder/yudao/module/system/service/social/SocialClientServiceImpl.java:184-203`
- `yudao-module-system/yudao-module-system-server/src/main/java/cn/iocoder/yudao/module/system/service/auth/AdminAuthServiceImpl.java:95-99, 191-207, 232-233, 252-255`
- `yudao-module-system/yudao-module-system-server/src/main/java/cn/iocoder/yudao/module/system/service/oauth2/OAuth2TokenServiceImpl.java:73-98`
- `yudao-framework/yudao-spring-boot-starter-security/src/main/java/cn/iocoder/yudao/framework/security/core/filter/TokenAuthenticationFilter.java:86-109`
- `yudao-framework/yudao-spring-boot-starter-security/src/main/java/cn/iocoder/yudao/framework/security/core/util/SecurityFrameworkUtils.java:150-160`
- `yudao-framework/yudao-spring-boot-starter-biz-data-permission/src/main/java/cn/iocoder/yudao/framework/datapermission/core/annotation/DataPermission.java`
- `yudao-framework/yudao-spring-boot-starter-biz-data-permission/src/main/java/cn/iocoder/yudao/framework/datapermission/core/rule/DataPermissionRuleFactoryImpl.java`
- `yudao-framework/yudao-spring-boot-starter-biz-data-permission/src/main/java/cn/iocoder/yudao/framework/datapermission/core/rule/DataPermissionRule.java`
- `yudao-framework/yudao-spring-boot-starter-biz-data-permission/src/main/java/cn/iocoder/yudao/framework/datapermission/core/rule/dept/DeptDataPermissionRule.java`
- `yudao-framework/yudao-spring-boot-starter-biz-data-permission/src/main/java/cn/iocoder/yudao/framework/datapermission/core/db/DataPermissionRuleHandler.java`
- `yudao-module-system/yudao-module-system-server/src/main/java/cn/iocoder/yudao/module/system/framework/datapermission/config/DataPermissionConfiguration.java`
- `yudao-framework/yudao-spring-boot-starter-web/src/main/java/cn/iocoder/yudao/framework/web/core/handler/GlobalExceptionHandler.java:300-305`、`GlobalErrorCodeConstants.java:23`
- `yudao-module-foray-procurement/yudao-module-foray-procurement-server/src/main/java/cn/iocoder/yudao/module/foray/procurement/dal/mysql/code/ProcurementCodeSeqMapper.java:36`
- `foray-server/src/main/resources/application-local.yaml:109-115`
- `sql/mysql/foray_schedule.sql:44, 68, 69`
- `sql/mysql/foray_attendance.sql:28, 79, 114, 139, 166, 195`
- `sql/mysql/foray_procurement.sql:37, 38, 39, 72, 99`

**yudao 官方文档**
- [三方登录（social-user）](https://cloud.iocoder.cn/social-user/)：`/auth/social-auth-redirect` → `/auth/social-login` → `/auth/login` 绑定链路、`system_social_client` 优先级高于 yaml、不支持同类型多套配置

**合规**
- 《个人信息保护法》第 19 条释义（来源：最高人民法院数字图书馆，转载于[厚德汇法网](https://www.ahdhf.com/law/twsy/15077.html)）；第 47 条；GB/T 35273—2020 6.3；GDPR Art.5(1)(e)

---

## 附录 A：本文的证据边界

- 所有"仓库事实"均来自只读源码/既有调研文档，**未运行任何写操作**；本文**未执行**任何 SQL，§B.3 的迁移脚本是设计稿。
- 所有"飞书事实"来自官方文档的 `.md` 纯文本抓取；标注 [待确认] 的项目**未在真实企业/应用下验证**。
- 凡是无法从官方文档拿到的 scope 名、API 路径，本文一律标 [待确认]，未做推测性补全。
- 飞书文档站的 HTML 页抓不到正文，必须用 `<url>.md`；网页搜索对这类问题噪声很大（易被无关技术词污染），**结论均以 `.md` 原文为准**。

## 附录 B：v2 修订说明（2026-12-02）

### B.1 本轮依据的四条用户决策

| # | 决策 | 落地位置 |
|---|---|---|
| 1 | 进侧改 v3 直连，放弃 JustAuth 飞书 v1 链路 | §C.1、§C.2、§C.4 |
| 2 | 禁止自助建号（JIT），不设开关/白名单/后路 | §A.1、§B.1（入口④删除）、§8.2、§9 |
| 3 | 退休账号不删除、保留全部数据；退休可登录但只读，可见范围收窄；不做 6 个月脱敏 | §6 D 段、§7、§8.1 |
| 4 | 退休由管理员手动标记，离职事件只出待办；退休可恢复，回角色快照 | §D.1、§8.1、§8.2 |

### B.2 章节级改动

| 章节 | 改动 |
|---|---|
| 标题 | "销户"改为"退休" |
| §0 结论速览 | 12 条全部重写，反映新口径 |
| §1.2 本地基线 | 更新行号；补 `SocialUserDO` / `SocialClientDO` / `DataPermission` 相关事实 |
| §2 总体设计 | 图与三条硬原则重画（P3 由"销户=脱敏"改为"退休≠删除"） |
| §3 A.1 | 三条来源 → 两条；**整行删除"③ 首次登录 JIT 建号"**，改为明确的"不提供自助建号"说明 |
| §3 A.2/A.4 | 权限表按 v3 链路与 `user_info` 字段权限重写；审批边界去 JIT |
| §3 A.5 | 离职流程 ASCII 改为"事件 → 待办 → 人工标记退休" |
| §4 B.1 | 入口④（JIT 自动绑）删除；新增"未绑定引导"设计（只有两个出口） |
| §5 C.1 | 时序图整体重画为 v3；新增**路径修正表**（任务书给的三个路径均不存在） |
| §5 C.2 | 保留 GETDEL/TTL 300s/code 重放；新增 PKCE 暂不启用（官方原文） |
| §5 C.3 | 状态表加入 `RETIRED`（可登录、只读、可见范围收窄） |
| §5 C.4 | 删 JustAuth 对比；改"不再依赖 JustAuth 的飞书实现"；**给出 `SocialTypeEnum` 不加飞书的推理** |
| §5 C.5 | 原 C.6（方案 A/B 对比）删除 → 出侧验票并入本节，并新增"退休不使周边 token 失效"口径 |
| §6 D 段 | **整段重写**：D.1 触发器、D.2 数据处置、D.3 status 语义翻转、D.4 审计、D.5 合规论证 |
| §7（新） | 只读执行与数据可见性：Filter、`@DataPermission` 现状、字段映射、风险、回归清单 |
| §8 | 7.1/7.2 → 8.1/8.2；加 `RETIRED` 行/列；删 `LEFT`；加 `system_users.status` 侧说明 |
| §9 | P0~P3 按新口径重排，四列表格保留，验收判据改为可执行命令/断言 |
| §10 冲突点 | 第 1 条重写（"方案 A 零改核心"随 JustAuth 退出而失效）；新增第 7 条（需求未定义退休） |
| §11 风险表 | R1/R2/R12 改写或关闭；新增 R13~R18 |
| §12 待确认 | 删除已拍板项（JIT、留存期、冷静期）；只留外部配合项 |
| §13 来源 | 全量替换为 v3 官方链接 + 精确源码路径行号 |
| 附录 | 保留证据边界；新增本修订说明 |

### B.3 被推翻的原结论

| # | v1 结论 | v2 结论 | 推翻理由 |
|---|---|---|---|
| 1 | P0 用 JustAuth 打通，P1 再评估 v3（"可切换双轨"） | **只有 v3 直连** | 用户拍板；且官方确认 `authen/v1/index` 已标历史版本 |
| 2 | §C.6 "P0 走 A，v1 异常再切 B" | 删除双轨 | 同上 |
| 3 | `SocialTypeEnum` 必须加飞书（"零改核心"做不到） | **不加**，用 foray 侧常量 70 | 不再经 `AuthRequestFactory`，枚举对飞书无消费方 |
| 4 | JIT 建号作为 P1 兜底，配"开关 + 部门白名单 + 默认无权限角色" | **完全删除**，不建号 | 用户拍板：不设开关、不留后路 |
| 5 | 离职事件 → `SUSPENDED` + 删 token（默认动作） | **离职事件 → 只生成待办**，不自动改状态 | 用户拍板：防集体退休事故 |
| 6 | "退休/离职"是 `SUSPENDED` 的子类（`LEFT`） | `RETIRED` 是**独立状态**，与 `SUSPENDED` 语义相反 | `SUSPENDED` 不可登录，`RETIRED` 必须可登录 |
| 7 | 离职后 6 个月 PII 脱敏 + `foray_anonymize_job` | **不做脱敏，长期保留**；风险靠 PII 最小化收集前置 | 用户拍板："这也是他们奋斗时光的见证" |
| 8 | D.3「已签发 token 立即失效」是必修项 | **该节在退休场景作废**；仅 `SUSPENDED` 保留 | 退休用户必须能登录 |
| 9 | `refreshToken()`/`TokenAuthenticationFilter` 不校验 status 是**缺口** | 在 `RETIRED` 下是**预期行为**，仅在 `SUSPENDED` 下是缺口 | 语义翻转，见 §D.3 |
| 10 | "离职只改状态 = 人还能进"是要修的 bug | 退休就是要能进；要修的是**把退休错误实现成 `status=1`** | 同上 |
| 11 | 出口验收"员工离职 → 5 分钟内周边应用全部 401" | **作废**；改为周边读 `introspect.lifecycleState` | 退休不删 token |
| 12 | §11 待确认 12/13（留存期、冷静期）待法务/产品拍板 | **已定案**，移出待确认清单 | 用户拍板 |
| 13 | 生命周期状态含 `PENDING_DELETE` 冷静期流程 | 移出主流程（不删除 = 不需要冷静期） | 退休取代销户 |

### B.4 本轮新发现的问题

1. **任务书给出的三个 v3 端点路径都不存在**（详见 §C.1 路径修正表）。真实路径：授权页 `accounts.feishu.cn/open-apis/authen/v1/authorize`、换 token `accounts.feishu.cn/oauth/v3/token`、用户信息 `open.feishu.cn/open-apis/authen/v1/user_info`。后两者仍叫 `authen/v1`，"v3"只覆盖换 token 这一步。
2. **官方明确 PKCE 与 v3 token 端点尚未打通**：授权页文档原文说 `code_challenge` 目前「可以暂时搭配获取 user_access_token（**v2 版本**）换取 Token，后续将尽快支持最新的 Token 端点」。所以 v2 不启用 PKCE。
3. **`@DataPermission` 不加注解也默认开启**，而 `DataPermissionContextHolder` 有用户上下文时返回**全部规则**。这意味着 foray 模块今天"没被过滤"不是因为没有注解，而是因为**没有任何 foray 表被注册进规则**（`DataPermissionConfiguration.java` 只注册了 `AdminUserDO`/`DeptDO`）。补规则才是真正的开关。
4. **`DeptDataPermissionRule` 的列名常量只有 `dept_id` 与 `user_id`**，而 foray 侧的真实字段叫 `owner_user_id`/`start_user_id`/`dept_leader_user_id`——内置规则**表达不了**本设计需要的语义，必须新增自定义规则。
5. **`getAll()` 短路**：若退休用户所属角色数据范围为 `ALL(1)`，内置规则返回 `null`，此时只能靠自定义规则兜住；两条规则是 AND 拼接，需要专门用例验证。
6. **`ProcurementCodeSeqMapper` 关掉 `dataPermission` 是正确的**，不要"顺手统一"把它打开——取号必须全局串行。
7. **`creator` 是 `varchar` 审计列，不能当数据范围依据**；采购的权威创建人是 `start_user_id`（`foray_procurement.sql:37`）。这一点在 v1 中没有明确（v1 谈到"创建人"时未区分）。
8. **日程参与人没有"外部成员"概念**：全仓 grep `LOCAL_MEMBER|isLocalMember|external` 在 `yudao-module-foray-schedule` 下零命中，`foray_schedule_participant.user_id` 全部是本地 `system_users.id`，所以"在参与人表里"这条可见规则是安全的。

### B.5 未做的事

- 未修改任何代码、SQL、配置、迁移脚本。
- 未修改 `docs/dev/auth-*.md`（其他智能体产物）。
- 未 git add / commit。
