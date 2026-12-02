# 飞书登录调研报告（OAuth2 授权码，"方案 A 零改核心"可行性核实）

> 调研范围：只读源码 + 飞书官方文档核查 + NAS 实测环境核对。**本文档不含任何代码改动，也未提交 git**。
> 分支：`feature/foray-backend`（HEAD `cea0e61`）｜基座：yudao-cloud master-jdk17 @`762b2531`，Spring Boot 3.5.16，Java 17（容器跑 JDK 21），JustAuth 1.16.7
> 环境：RyanNAS `foray-server` 容器（无端口映射、无 nginx），外挂配置 `/vol1/1000/foray-oa/config/application-nas.yaml`
> 写作时间：2026-12-02

---

## 0. 结论速览

| 问题 | 结论 |
|---|---|
| "零改核心"成立吗 | **部分成立**：`SocialTypeEnum` 属于 `system-api` 模块的**公共契约**，加一个枚举值要重新编译该 jar，但**不需要改任何一行逻辑代码**，也**不需要动 yudao 基座源码**（它是本仓的一个模块）。真实工作量：枚举 1 处 + 配置 1 处 + 未知数处（见 4 章）。 |
| JustAuth 1.16.7 能直接打通飞书吗 | **能，但走的是 SDK 自带的老链路**：授权页 `open-apis/authen/v1/index`、换票 `authen/v1/access_token`、应用票 `auth/v3/app_access_token/internal`。飞书已把换票做到 v2（`authen/v2/oauth/token`）再到 v3（`accounts.feishu.cn/oauth/v3/token`），**官方 HTML 接入指南仍在演示 v2**，JustAuth 走 v1 目前可用但属于"历史版本"。 |
| 用户绑定用哪个 ID | JustAuth **已经取的是 `union_id`**，这正好是 yudao `system_social_user.openid` 想要的语义。但飞书官方明确 `union_id`/`open_id` **都是"首次启用某应用时才产生"**，换应用/重装应用会变——见 4.3，这是最大的隐性风险。 |
| 最大阻塞 | **不是代码，是网络与飞书后台**：① NAS 当前没有任何外部可达入口（无 nginx、容器无端口映射），飞书回调 `redirect_uri` 打不进来；② 回调地址与 ID/Secret 必须在**飞书开发者后台**配置，本轮无法从 NAS 或本机验证；③ 已部署的前端包（`web/dist`）里**没有任何飞书登录入口**主入口，前端要另改。 |
| 改多少行 | 纯后端最小改动约 **3–6 行**（枚举 1 行 + `getSource` 分支 + 配置 YAML 十几行）。若沿用 JustAuth 默认链路，**AuthRequestFactory 现有 `case FEISHU` 足够**，无需再写代码。 |

---

## 1. 事实核查（带来源）

### 1.1 飞书 OAuth2 授权码三端点

| 环节 | 现行/最新 | v2（历史版本，官方指南仍在用） | v1（历史版本，JustAuth 在用） |
|---|---|---|---|
| 授权页 | `GET https://accounts.feishu.cn/open-apis/authen/v1/authorize` | 同左（官方指南即为 accounts.feishu.cn） | `GET https://open.feishu.cn/open-apis/authen/v1/index`（JustAuth `authorize()`） |
| 换 user_access_token | `POST https://accounts.feishu.cn/oauth/v3/token` | `POST https://open.feishu.cn/open-apis/authen/v2/oauth/token` | `POST https://open.feishu.cn/open-apis/authen/v1/access_token`（`Authorization: Bearer <app_access_token>`） |
| 取用户信息 | `GET https://open.feishu.cn/open-apis/authen/v1/user_info`（`Authorization: Bearer <user_access_token>`） | 同左 | 同左（JustAuth 用的就是这个） |

- 授权码接口参数（[飞书官方：获取授权码](https://open.feishu.cn/document/common-capabilities/sso/api/obtain-oauth-code)）：
  - `client_id`（必填，即 App ID）、`response_type=code`（必填）、`redirect_uri`（必填，URL 编码，**必须先在开发者后台"安全设置 > 重定向 URL"里登记**）、`scope`（可选，空格分隔，最多 200 个，**没在权限管理里申请的 scope 会报 20027**；想要 refresh_token 要加 `offline_access`）、`state`（可选）、`code_challenge`/`code_challenge_method`（可选 PKCE）、`prompt=consent`（可选）。
  - `code` **5 分钟内有效、只能用一次**，长度 ≥ 64 字符。
  - 成功回调：`redirect_uri?code=xxx&state=yyy`；用户拒绝：`redirect_uri?error=access_denied&state=yyy`。
- 换票 v3（[获取 user_access_token（现行）](https://open.feishu.cn/document/uAjLw4CM/ukTMukTMukTM/authentication-management/access-token/get-user-access-token-v3)）：
  - `POST`，`application/x-www-form-urlencoded`，参数 `grant_type=authorization_code`、`client_id`、`client_secret`、`code`、可选 `redirect_uri`、`code_verifier`、`scope`。
  - 响应**顶层带 `code: 0`** + `access_token` / `expires_in` / `refresh_token` / `refresh_token_expires_in` / `token_type=Bearer` / `scope`；失败时带 `error` / `error_description`。
- 换票 v2（[获取 user_access_token（v2，标记为历史版本）](https://open.feishu.cn/document/authentication-management/access-token/get-user-access-token)）：参数与响应结构与 v3 一致，**唯一差别是端点变成 `accounts.feishu.cn/oauth/v3/token`，并且修正了 PKCE 校验的一个兼容问题**（v2 在"授权阶段没传 code_challenge、换票却传了 code_verifier"时不拒绝，v3 会拒绝）。文档**没有给出 v2 的下线时间**。
- 换票 v1（[获取 user_access_token（v1）](https://open.feishu.cn/document/uAjLw4CM/ukTMukTMukTM/reference/authen-v1/authen/access_token)）：需要先拿 `app_access_token`（`POST https://open.feishu.cn/open-apis/auth/v3/app_access_token/internal/`，body `{app_id, app_secret}`）。响应是"外层 `code/msg` + `data{access_token, ..., open_id, union_id, user_id, name, email, mobile, ...}`"——**v1 在 data 里顺带返回了用户身份**，这也是当年 JustAuth 只调两个接口的原因。v1 文档同样标注为历史版本，**下线时间未查实**。

> **问题 2 的直接回答**：飞书确实已经把 `user_access_token` 的获取从 `/authen/v1/access_token` 迁到了 `/authen/v2/oauth/token`，又进一步迁到 `accounts.feishu.cn/oauth/v3/token`。官方 v2 页面**仍可用但已标注"历史版本，不推荐"**，迁移到 v3 的差异只有端点 + PKCE 严格化，**没有查到兼容期截止日**。JustAuth 1.16.7 用的仍然是 **v1**（反编译 `AuthFeishuRequest` 确认，见 1.6），比"v2 → v3"还落后一代。

### 1.2 用户标识：open_id / union_id / user_id

来源：[飞书官方：用户身份概述](https://open.feishu.cn/document/platform-overveiw/basic-concepts/user-identity-introduction/introduction)

| ID | 作用域 | 稳定性 | 适合做绑定 key 吗 |
|---|---|---|---|
| `open_id`（`ou_` 前缀） | **单个应用** | 同一用户在不同应用下 **不同**；首次启用某应用时生成 | ❌ 官方明确"不要在跨应用数据通信中使用 open_id" |
| `union_id`（`on_` 前缀） | **同一开发者（ISV）名下多个应用** | 跨应用一致，**但同样是"用户在该应用首次启用时才赋值"** | ⭕ 跨应用关联的正确选择；换开发者主体或同主体下"重装/新建应用"仍可能变 |
| `user_id` | **单个企业内**（可管理员指定规则） | 企业管理员可配生成规则；同一人离开后重新入职需靠规则维护 | ⭕ 适合"企业内部身份"绑定，但需额外 `contact:user.employee_id:readonly` 权限 |
| `lark_id` | 全局物理身份 | 最稳定，但**开发者拿不到** | ❌ |

**对 yudao 的含义**：`system_social_user.openid` 当前由 `socialUser.setOpenid(authUser.getUuid())` 写入，JustAuth 给的 `uuid` 就是 **`union_id`**——语义正确。真正要注意的是"**同一个人，如果以后换了一个新的飞书应用（哪怕同一个开发者），`union_id` 可能不变；但如果换了开发者主体，就会变**"，换绑时需要人工重新绑定，这一点必须在实施时告知运维。

### 1.3 应用配置项与免费版

- 需要的配置：**App ID / App Secret**（开发者后台首页）、**安全设置 > 重定向 URL**（[配置重定向 URL](https://open.feishu.cn/document/develop-web-apps/configure-redirect-urls)：一个应用最多 **300 个**；必须写完整路径，`?` 和 `#` 后缀不生效，所以 `http://host/` 能覆盖 `http://host/#/pages`；不支持动态路由；不在列表里回调会落到 `{code:2000, message:"redirect_uri unmatch"}`）、**权限管理**里申请 scope。
- 网页登录最小 scope：走 JustAuth 的 v1 链路时，默认只是"获取用户基本信息"，实测需要 `contact:user.base:readonly`（或旧名 `contact:contact`）以保证 `user_info` 能返回姓名/头像；需要手机号/邮箱再加 `contact:user.phone:readonly` / `contact:user.email:readonly`——**文档明确"手机号、邮箱由管理员导入，不是用户本人实时验证，不建议直接当登录凭证"**（[获取用户信息 API](https://open.feishu.cn/document/uAjLw4CM/ukTMukTMukTM/reference/authen-v1/user_info/get)）。
- 企业自建应用：只能在**同一企业内**发布和使用，**无需飞书团队审核**，由**企业管理员**审核（[企业自建应用开发流程](https://open.feishu.cn/document/home/introduction-to-custom-app-development/self-built-application-development-process)）；每个应用最多创建 3 个测试企业（[应用管理 FAQ](https://open.feishu.cn/document/faq/application-management)）。
- **个人版/小团队免费版能不能建网页应用**：文档没有一句话给出明确否定，从流程上看"成为企业用户 → 创建企业自建应用 → 添加网页应用能力 → 配置权限并发布"这条路径本身没有商业版门槛；**兜底方案**是创建一个**测试企业**或自行注册一个免费企业，管理员就是你自己，审核自己点。**这一点本轮没有拿到正面证据，列为未解问题**（见第 5 章）。

### 1.4 内网 / NAS 下的回调可达性

- **飞书没有 device flow 替代**：官方[应用授权登录概述](https://open.feishu.cn/document/client-docs/build-login-free-system-) 的三种形态是"小程序免登 / 浏览器内网页登录 / 客户端内网页免登"，全都依赖浏览器跳转回来的 `code`。
- **回调必须让用户的浏览器能访问到**：`code` 是通过 302 重定向落到你配置的 `redirect_uri` 上的，飞书服务器**不**会主动回调你的后端。所以只要**发起登录的那个浏览器**能访问到 `redirect_uri`（例如用户就在内网访问 NAS 的域名/IP）理论上就能完成；但：
  - 配置的重定向 URL 必须**逐条登记**，本地/内网地址能否被接受没有官方明文保证；
  - 官方教程[步骤三：开启并配置网页应用](https://open.feishu.cn/document/quickly-develop-a-web-app-nodejs/step-3-start-and-configure-the-web-app) 用 `On Your Network` 的局域网地址填主页和重定向 URL——**说明飞书**接受**用内网地址做配置**，但示例是开发调试，生产稳定性要自己掂量。
  - 因此 1.4 的结论是：**回调 URL 不一定要公网可达，但必须要"发起登录的浏览器"能访问到，并且要能在后台登记**。NAS 当前一个入口都没有（详见 3.1），这是必须解决的部署问题，**不是代码问题**。
  - 官方重定向文档示例全部使用 `http://`，**未强制 https**；**ICP 备案要求本轮未查实**（见第 5 章）。
- 20029 报错（[官方 FAQ](https://open.feishu.cn/document/faq/trouble-shooting/how-to-resolve-the-authorization-page-20029-error)）：`redirect_uri 请求不合法`，原因只有两个——**用 A 应用的 client_id 配了 B 应用的重定向 URL**，或者**压根没配**。实施时排错先看这两个。

### 1.5 是否有现成的"yudao 接飞书"实现

| 来源 | 链接 | 可信度 | 说明 |
|---|---|---|---|
| yudao 官方三方登录文档 | [cloud.iocoder.cn/social-user](https://cloud.iocoder.cn/social-user) | 高（官方） | 只讲企业微信/钉钉/微信，**没有飞书** |
| JustAuth 官方飞书接入文档 | [justauth.cn/guide/oauth/feishu](https://www.justauth.cn/guide/oauth/feishu) | 高（SDK 作者） | 讲怎么在飞书后台申请应用、拿 App ID/Secret |
| 基于飞书网页登录流程解释 OAuth2 及 JustAuth 集成实践 | [2tuan.work](https://www.2tuan.work/archives/Explain-OAuth%202-and-JustAuth-integration-practices-based-on-the-Feishu-web-login-process) | 中（个人博客，2025-03，基于 yudao-cloud） | 展示了**新版 authorize + v2 token** 的参数与响应，并给出 `AuthFeishuRequest(AuthConfig.builder()...)` 直接 `authorize/login` 的示例——与本文的改造思路一致，可作为交叉验证 |
| GitHub 搜索 "yudao 飞书 SocialTypeEnum FEISHU" | — | — | **未找到**任何把飞书加进 yudao `SocialTypeEnum` 的公开仓库/PR |

### 1.6 反编译核实：JustAuth 1.16.7 的 `AuthFeishuRequest` 到底做了什么

（从 NAS 的 maven 缓存 `/vol1/1000/foray-oa/.build-m2/repository/` 取出 `JustAuth-1.16.7.jar`，`javap` 反编译确认）

- `authorize()`：`https://open.feishu.cn/open-apis/authen/v1/index` + `app_id` / `redirect_uri`（URL 编码）/ `state`。
- `getAccessToken()`：
  1. 先拿应用票：`POST https://open.feishu.cn/open-apis/auth/v3/app_access_token/internal/`，body `{app_id, app_secret}`；
  2. 用 **`RedisStateCache`** 以 `FEISHU:app_access_token:<clientId>` 缓存，TTL = `expire * 1000` 毫秒；
  3. 再换用户票：`POST https://open.feishu.cn/open-apis/authen/v1/access_token`，body `{app_access_token, grant_type: "authorization_code", code}`；
  4. `checkResponse` 只判断**顶层 `code != 0`**，然后用 `data.access_token`。
- `getUserInfo()`：`GET https://open.feishu.cn/open-apis/authen/v1/user_info`，Header `Authorization: "Bearer " + token`。
- 身份映射：`uuid = data.union_id`，`nickname = data.name`，`avatar = avatar_url`，`email = data.email`。
- `refresh()`：走 v1 的 refresh 端点。

**结论**：JustAuth 的 v1 链路与飞书当前 v1 文档**完全一致、目前仍可工作**；但它带来两个副作用——① 每次登录多一次"应用票"请求（SDK 有缓存，问题不大）；② 未来飞书下线 v1 时必须换实现（届时 yudao 的 `AuthRequestFactory` 的 `case FEISHU` 就得改成自研或升级 JustAuth）。

### 1.7 ⚠️ 一个容易踩的坑：`justauth.enabled: false`

`foray-server/src/main/resources/application-local.yaml:110-115` 当前写的是：

```yaml
justauth:
  enabled: false
  cache:
    type: REDIS
    prefix: 'social_auth_state:'
    timeout: 24h
```

`YudaoJustAuthConfiguration` 里 `authRequestFactory` 的 bean 条件是 `@ConditionalOnProperty(prefix = "justauth", value = "enabled", havingValue = "true", matchIfMissing = true)`——**显式写 `false` 会让该 bean 不存在**，于是 `SocialClientServiceImpl.buildAuthRequest()` 的 `@Resource` 拿到 null，用户点"飞书登录"会直接走 `getAvailableSocialTypeList()` 的空列表分支（**前端看不到任何第三方登录按钮**）。注释原文是"飞书走 system 模块的 OAuth2 授权码，不在此处配置 JustAuth 第三方渠道"——这是**当时对需求的误判**：`/admin-api/oauth2/*` 那套是 yudao **作为 OAuth2 服务端**给第三方客户端发 token（"出"方向），而飞书登录是 yudao **作为 OAuth2 客户端**去访问飞书（"进"方向），两者完全不冲突。**要启用飞书登录，必须把它改回 `true`，或者在 nas profile 里覆盖。**

---

## 2. yudao 侧改动清单

### 2.1 `SocialTypeEnum` 的全部使用点（逐文件）

| 文件 | 行号 | 用途 | 加飞书后需要改吗 |
|---|---|---|---|
| `yudao-module-system/yudao-module-system-api/src/main/java/cn/iocoder/yudao/module/system/enums/social/SocialTypeEnum.java` | 76（`WEIBO(60, "WEIBO");`）、79（`ARRAYS`）、95（`valueOfType`） | 枚举本体 | **✅ 唯一必须改的代码位置**：在 :76 `WEIBO(60, "WEIBO");` 之后加 `FEISHU(70, "FEISHU");`；:79 `ARRAYS` 基于 `values()` 自动包含；:95 `valueOfType` 无需改 |
| `.../yudao-module-system-api/.../api/social/dto/SocialUserBindReqDTO.java` | 29 | `type` 字段上的 `@InEnum(SocialTypeEnum.class)` | ❌ 自动生效 |
| `.../api/social/dto/SocialUserUnbindReqDTO.java` | 29 | 同上 | ❌ 自动生效 |
| `.../server/.../controller/admin/social/vo/client/SocialClientSaveReqVO.java` | 29（`@InEnum`）、60/68（企业微信/支付宝的特殊校验分支） | 管理后台"社交客户端"配置的校验 | ❌ 自动生效；如需自定义字段校验再加分支 |
| `.../controller/admin/social/vo/user/SocialUserBindReqVO.java` | 22 | `@InEnum` | ❌ 自动生效 |
| `.../controller/admin/social/vo/user/SocialUserUnbindReqVO.java` | 22 | `@InEnum` | ❌ 自动生效 |
| `.../controller/admin/auth/vo/AuthSocialLoginReqVO.java` | 21 | `@InEnum` | ❌ 自动生效 |
| `.../controller/admin/auth/vo/AuthLoginReqVO.java` | 38 | `@InEnum` | ❌ 自动生效 |
| `.../dal/dataobject/social/SocialClientDO.java` | 41 | 字段注释 | ❌ |
| `.../dal/dataobject/social/SocialUserDO.java` | 32 | 字段注释 | ❌ |
| `.../api/social/SocialClientApiImpl.java` | 88 | `if (socialType == WECHAT_MINI_PROGRAM ...)` | ❌ 不相关 |
| `.../service/social/SocialClientService.java` | 30、55 | 接口方法签名 | ❌ |
| `.../service/social/SocialUserService.java` | 43 | 注释 | ❌ |
| `.../service/social/SocialClientServiceImpl.java` | 223（`getAvailableSocialTypeList` 遍历）、244（`buildAuthConfig`）、278（`isAuthConfigComplete`）、284/288（`buildAuthRequest` 抛错）、312、327（可用列表）、360（`buildAuthRequest`）、547 | 通用逻辑，**没有按平台分支的 if/else** | ❌ **无需改** |
| `yudao-module-system/yudao-module-system-server/.../framework/justauth/core/AuthRequestFactory.java` | 258–259 | `case FEISHU: return new AuthFeishuRequest(config, authStateCache);` | ❌ **已存在** |

> 补充：前端（`yudao-ui-admin-vue3` 的 `SocialTypeEnum` 常量、登录页）**不在本仓**，已部署的 `web/dist` 也 grep 不到任何飞书入口，所以前端需要另做（见 3.4）。

### 2.2 `AuthConfig` 需要哪些字段

`AuthConfig`（JustAuth）对飞书只需要 **`clientId`（App ID）** + **`clientSecret`（App Secret）**，`redirectUri` 可以在运行时按请求注入（`SocialClientServiceImpl.buildAuthRequest()` 里 `if (StrUtil.isNotBlank(redirectUri)) authConfig.setRedirectUri(redirectUri)`），因此**同一个飞书应用可以同时服务多个回调域名**。

- `isAuthConfigComplete()` 对飞书只检查 `clientId`、`clientSecret` 非空——**不加 `agentId`、不加 `publicKey`**。
- `state` 缓存走 `justauth.cache`（`RedisStateCache`），必须 `type: REDIS`。
- `JustAuthProperties.type` 的 key 是 `AuthDefaultSource` 的名字（如 `DINGTALK_V2`），**飞书就是 `FEISHU`**。

### 2.3 完整调用链（`/social-login`）

```
前端点击飞书登录
  └─ GET /admin-api/system/auth/social-auth-redirect?type=70&redirectUri=<前端回调页>
       AuthController.java:160  →  SocialClientServiceImpl.getAuthorizeUrl(type, userType, redirectUri):184
         └─ buildAuthRequest(...):360 → AuthRequestFactory.get("FEISHU") → AuthFeishuRequest
            └─ authRequest.authorize(state)  → 302 到 https://open.feishu.cn/open-apis/authen/v1/index?...
浏览器在飞书完成授权 → 302 回前端回调页 ?code=...&state=...
前端带着 code/state 调
  └─ POST /admin-api/system/auth/social-login  {type:70, code, state}
       AuthController.java:173  →  AdminAuthServiceImpl.socialLogin():191
         └─ SocialUserServiceImpl.getSocialUserByCode():110
            └─ SocialClientServiceImpl.getAuthUser():192
                 ├─ AuthFeishuRequest.login(AuthCallback)  ← app_access_token → user_access_token → user_info
                 └─ socialUser.setOpenid(authUser.getUuid())   // = union_id，落 system_social_user
            └─ 若该 openid 未绑定：抛 AUTH_THIRD_LOGIN_NOT_BIND
         └─ 已绑定：createTokenAfterLoginSuccess(...) 发 yudao 自己的 access_token
（首次登录）用户先用账号密码登录 → 前端调
  └─ POST /admin-api/system/social-user/bind {type:70, code, state}
       SocialUserServiceImpl.bindSocialUser():62 → 写 system_social_user.user_id
```

关键方法：`AuthController#socialAuthRedirect`(:160)、`AdminAuthServiceImpl#socialLogin`(:191)、`AdminAuthServiceImpl#login`(:112 密码登录可顺带 bind)、`SocialUserServiceImpl#getSocialUserByCode`(:110)、`#authSocialUser`(:134)、`#bindSocialUser`(:62)、`SocialClientServiceImpl#getAuthorizeUrl`(:184)、`#getAuthUser`(:192)、`#buildAuthRequest`(:360)、`#buildAuthConfig`(:244)、`#isAuthConfigComplete`(:278)。

### 2.4 自动注册策略 —— **没有**

- `system_social_user` 只存社交身份（`type` + `openid`=`union_id` + `user_id` 关联到 `system_users`）。
- `AdminAuthServiceImpl` 的注册只有 `register()`(:298)，**只支持用户名密码**；`socialLogin()` 遇到未绑定直接抛 `AUTH_THIRD_LOGIN_NOT_BIND`。
- **全仓没有"社交首次登录自动建号"的开关**。要自动建号，得在 `AdminAuthServiceImpl.socialLogin()` 里自己加（属于真正的核心改动，**与"零改核心"冲突**）。
- 战队规模小（十来人），**推荐"管理员先建好账号，各自登录后在"个人中心"绑定飞书"**——这也是 yudao 官方文档推荐的模式。

### 2.5 "零改核心"成立吗

| 判定 | 说明 |
|---|---|
| ✅ 不需要改 yudao 基座 | 基座是这个仓的模块，本来就是你们自己的代码，不是"外部依赖" |
| ✅ 不需要改业务逻辑 | 加枚举值 + 配置即可，`SocialClientServiceImpl` 一行不用动 |
| ⚠️ **但要改 `yudao-module-system-api` 这个公共契约 jar** | `SocialTypeEnum` 在 `-api` 模块，被 `system-server` 依赖；加枚举值编译后 `-api` jar 变了，**所有依赖它的模块都要跟着重新打包**（`mvn clean install` 一次即可） |
| ⚠️ 如果要做"首次登录自动建号" | 必须改 `AdminAuthServiceImpl.socialLogin()` —— 这才是真正打破"零改核心" |
| ⚠️ 如果要换 v2/v3 换票 | 必须新写一个 `AuthRequest` 实现（或升级 JustAuth）—— 也是打破"零改核心" |

**改动量估计**：
- 方案 A（沿用 JustAuth v1 链路 + 手工绑定）：**枚举 2 行（常量 + 逗号）、YAML ~10 行、前端按钮 1 处**。总计 < 20 行。
- 方案 A+（加自动建号）：再 +~30 行（一个 `register()` 复用 + 一个开关）。
- 方案 B（自研 v2/v3 `AuthRequest`）：+~150 行（新类 + `AuthRequestFactory` 换成反射/策略 + 自己处理 state 缓存）。

**所以"零改核心"作为目标基本成立，但要接受"重新打包 `-api` 模块"和"这些代码以后可能随飞书下线 v1 而失效"两个前提。**

---

## 3. 落地方案

### 3.1 现状核对（先解决部署入口，再改代码）

- NAS 上 `docker ps` 只有 `foray-server`（**无端口映射**）、`foray-mysql`、`foray-redis`，**没有 `foray-nginx`**；
- `compose/docker-compose.yml` 里 `server.environment` **已经预留**了 `FORAY_FEISHU_ENABLE` / `FORAY_FEISHU_APP_ID` / `FORAY_FEISHU_APP_SECRET` / `FORAY_FEISHU_REDIRECT_URI` 四个变量（默认全空），说明部署脚手架早就为这件事留了口子；
- 宿主机 `48080` 端口**不通**（curl 超时）。

**结论**：改代码之前，必须先把一个**浏览器可达的回调入口**定下来。三条路：

| 方案 | 做法 | 优点 | 缺点 |
|---|---|---|---|
| A. 恢复内网 nginx | 把 compose 里的 nginx 服务拉起来，`${FORAY_HTTP_PORT:-18080}:80` 映射到 NAS 局域网 IP | 最简单，飞书后台登记 `http://<NAS内网IP>:18080/...` 即可 | 只有内网能用；换网络就失效 |
| B. 内网穿透（推荐联调期用） | frp / cloudflared tunnel 把 NAS 暴露到一个公网域名 | 飞书后台配置最稳、队友从外面也能用 | 依赖隧道可用性；域名要跟着隧道变 |
| C. 直接上公网域名 | 前面挂一个反向代理 + 证书 | 生产形态 | 要买域名/证书，工作量大 |

**建议**：联调阶段走 **B**（隧道），生产走 **C**；A 只用于"自己本机验证流程"。

### 3.2 配置项清单

**飞书开发者后台**：
1. 创建**企业自建应用** → 添加「网页应用」能力；
2. 应用详情记下 **App ID** 与 **App Secret**；
3. `安全设置 > 重定向 URL` 添加（按最终入口选一条，**HTTP 协议也要写全**）：
   - 隧道方案：`https://<你的隧道域名>/admin-api/system/auth/feishu/callback`（如果有专门的回调页，见 3.4；否则填前端登录页地址）
   - 内网方案：`http://<NAS内网IP>:18080/`
   - **注意**：**只写完整路径，不带 `?` `#`**；
4. `权限管理` 申请 `contact:user.base:readonly`（拿姓名/头像），可选 `contact:user.email:readonly`、`contact:user.phone:readonly`；
5. `版本管理与发布` 创建版本 → 提交 → 管理员（自己）审核通过。

**`application-nas.yaml` 追加（占位符，**不要填真实值**）**：

```yaml
justauth:
  enabled: true            # 关键：local profile 里是 false，必须覆盖
  cache:
    type: REDIS
    prefix: 'social_auth_state:'
    timeout: 24h
  type:
    FEISHU:
      client-id: ${FORAY_FEISHU_APP_ID:cli_xxxxxxxxxxxxxxxx}
      client-secret: ${FORAY_FEISHU_APP_SECRET:xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx}
      # redirect-uri 一般留空，由前端请求参数传入；如需固定可填：
      # redirect-uri: ${FORAY_FEISHU_REDIRECT_URI:https://oa.example.com/}
```

四个环境变量已在 `compose/docker-compose.yml:106-109` 预留，对应 `.env` 里填即可（**.env 不进 git**）。

### 3.3 代码改动文件清单

| # | 文件 | 改动 | 行数 |
|---|---|---|---|
| 1 | `yudao-module-system/yudao-module-system-api/src/main/java/cn/iocoder/yudao/module/system/enums/social/SocialTypeEnum.java` | 在 :76 `WEIBO(60, "WEIBO");` 后改为 `,` 并追加 `FEISHU(70, "FEISHU");`（选 70 只是为了避开已有的 10/20/30/31/32/34/40/50/60；yudao 的 `system_oauth2_client` 那套 social_type=100 是"出"方向，与这里互不相干） | 2 |
| 2 | `foray-server/src/main/resources/application-local.yaml:110-115` | `justauth.enabled: true`（若只在 nas 覆盖则不必改，但本地开发会看不到按钮） | 1 |
| 3 | `/vol1/1000/foray-oa/config/application-nas.yaml`（NAS 外挂，**不进 git**） | 加 `justauth` 段（见 3.2） | ~10 |
| 4 | `/vol1/1000/foray-oa/compose/.env`（NAS，**不进 git**） | `FORAY_FEISHU_ENABLE=true` + App ID/Secret | 3 |
| 5 | 前端 `yudao-ui-admin-vue3`（**不在本仓**） | `src/utils/constants.ts` 的 `SocialTypeEnum` 加 `FEISHU: 70`；登录页加"飞书登录"按钮 → 调 `social-auth-redirect` | ~20 |
| 6 | `AuthRequestFactory.java:258`（`case FEISHU`）| **不改**（已存在，本仓唯一一处 FEISHU 引用） | 0 |

**DB 变更**：
- `system_social_client`：**不需要插数据**（用 `justauth.type.FEISHU` 全局配置即可）；只有在管理后台想让"社交客户端"页面能配时，才需要插一条 `social_type=70` 的记录。若插记录，`client_id`/`client_secret` 必填。
- 菜单/权限（`system_menu`）：**不需要**——`/system/auth/social-auth-redirect` 与 `/system/auth/social-login` 都在 `ignore-visit-urls` 里（`application.yaml` 的 `yudao.security.ignore-visit-urls` 含 `/admin-api/system/auth/**`），无需登录即可访问。
- 字典（`system_dict_data`）：**不需要**，`SocialTypeEnum` 不走字典。

**注意版本号**：`FEISHU(70, "FEISHU")` 的第二个参数必须是 JustAuth `AuthDefaultSource` 的枚举名（`FEISHU`），**不能写成 `"FEISHU_V2"` 之类**——`AuthRequestFactory.getDefaultRequest` 用 `EnumUtil.fromString(AuthDefaultSource.class, source.toUpperCase())` 反查。

### 3.4 联调验证路径（NAS 无公网入口时怎么办）

按**成本从低到高**给出四条：

1. **纯后端冒烟（不需要飞书后台参与，最快）**——容器内直接 curl 看"能不能生成授权 URL"：
   ```bash
   ssh RyanZ@RyanNAS
   docker exec foray-server sh -lc 'curl -s "http://127.0.0.1:48080/admin-api/system/auth/social-auth-redirect?type=70&redirectUri=http://127.0.0.1:48080/"'
   ```
   - 预期返回一个 `https://open.feishu.cn/open-apis/authen/v1/index?...` 的 URL，且 `code=0`。
   - 如果返回"社交平台未开启" → 枚举没生效（jar 没重新打包）；
   - 如果返回"社交平台未配置" → `justauth.type.FEISHU` 没读到（检查 `enabled: true` 与 YAML 层级）。
   - **这一步完全不依赖网络和飞书后台，是最值得先做的检查。**

2. **拿真实 code 换票（跳过浏览器跳转）**——在**能上外网**的本机（不是 NAS），手工拼授权链接：
   ```
   https://open.feishu.cn/open-apis/authen/v1/index?app_id=<APP_ID>&redirect_uri=<你在后台登记的URL>&state=test123
   ```
   浏览器打开 → 飞书登录 → 看地址栏里的 `code=...`（**5 分钟内一次性**）→ 立刻：
   ```bash
   curl -s -X POST https://open.feishu.cn/open-apis/auth/v3/app_access_token/internal/ \
     -H 'Content-Type: application/json' -d '{"app_id":"<ID>","app_secret":"<SECRET>"}'
   # 拿 tenant_access_token 无关，拿 app_access_token
   curl -s -X POST https://open.feishu.cn/open-apis/authen/v1/access_token \
     -H "Authorization: Bearer <app_access_token>" -H 'Content-Type: application/json' \
     -d '{"grant_type":"authorization_code","code":"<code>"}'
   ```
   → 这一步能直接验证"**App ID/Secret 是否有效、code 是否对、union_id 拿到了没有**"，完全不需要 NAS 可达。

3. **hosts 伪造回调（内网 nginx 方案下最实用）**——把飞书后台登记成 `http://oa.foray.local/`（域名而非裸 IP，更容易长期维护），在**发起登录的那台电脑**上：
   ```
   192.168.x.x   oa.foray.local
   ```
   然后浏览器访问 `http://oa.foray.local` → 走完整流程 → 飞书 302 回来时浏览器能解析到 NAS。**缺点**：每个测试者都要改自己的 hosts，且飞书是否接受该域名要试（见第 5 章）。

4. **内网穿透（最接近真实）**——用 `cloudflared tunnel` 或 `frp` 把 `foray-server` 暴露到 `https://<随机域名>`，飞书后台登记该域名，队友直接用。**这是建议的正式联调方式**。

**验收清单**（全部通过才算联调完成）：
- [ ] `social-auth-redirect?type=70` 返回飞书 URL，`state` 非空；
- [ ] 浏览器走完授权能拿到 `code`；
- [ ] `/social-login` 用该 code 返回 `AUTH_THIRD_LOGIN_NOT_BIND`（说明 `user_info` 调用成功、`union_id` 拿到了）；
- [ ] 用账号密码登录后调 `/social-user/bind` 绑定成功，`system_social_user` 里出现 `type=70` 的记录；
- [ ] 退出后用飞书再次 `/social-login`，能直接拿到 yudao 的 access_token；
- [ ] Redis 里有 `FEISHU:app_access_token:<clientId>` 键（说明应用票缓存生效）。

---

## 4. 风险与未解问题

### 4.1 已确认的风险

| 风险 | 说明 | 缓解 |
|---|---|---|
| **v1 链路依赖历史接口** | JustAuth 用的是 `authen/v1/access_token`（官方标注历史版本），飞书随时可能下线 | 上线前盯飞书更新日志；预留"自研 v2/v3 AuthRequest"作为备选（约 150 行，见 2.5 方案 B） |
| **`union_id` 稳定性** | 官方明确"首次启用应用时生成"，换开发者主体/重建应用后会变 | 文档里写死"不要随便重建飞书应用"；提供后台"解绑/重绑"入口（`/social-user/unbind` 已有） |
| **手机号/邮箱不可信** | 飞书明确说明这两项是管理员导入、未经用户实时验证 | **永远不要**用 `mobile` 自动匹配系统用户——会导致冒名登录 |
| **`justauth.enabled: false` 的坑** | 现状配置会让整个社交登录不可用，且**不报错**，只是前端看不到按钮 | 3.2 里已覆盖；上线后先做验收清单第 1 条 |
| **前端不在本仓** | 已部署的 `web/dist` 里 grep 不到飞书入口 | 前端要单独改并重新构建（约 20 行） |
| **无公网入口** | NAS 当前没有任何外部可达入口，飞书回调无法直接落地 | 3.4 方案 B/C |
| **`-api` jar 需要重打包** | 改 `SocialTypeEnum` 会改动公共契约 jar | 一次 `mvn clean install`；**部署时确认 NAS 上跑的 jar 是新的** |

### 4.2 未解问题（本轮没查到正面证据，实施前必须补）

1. **飞书个人版/小团队免费版能否建"网页应用"能力**——官方文档没有正面否定，推断可以（用测试企业兜底），但**未拿到官方确认**。
2. **重定向 URL 是否强制 https、是否允许 `localhost` / 内网 IP / `.local` 域名**——官方示例全部是 `http://`，但**没有明文许可**。实施第 0 步应该是"先在后台**试着**登记一个内网地址，看是否报错"。
3. **ICP 备案要求**——重定向 URL 文档里**完全没提**备案；但国内企业域名解析到公网通常要求备案，这是**运营层面而非飞书平台层面**的问题，实施前要跟浏览器访问方确认。
4. **飞书 v1 换票的正式下线时间**——三个版本页面都标为历史版本，但**没有一个给出截止日期**。
5. **`AuthDefaultSource.FEISHU` 的确切枚举值**——反编译确认 `AuthRequestFactory` 的 `case FEISHU` 依赖该名字，但**未反编译 `AuthDefaultSource` 确认字符串常量**（`EnumUtil.fromString` 是按 name 反查的，风险低但不为零）。实施时跑验收清单第 1 条即可确认。
6. **未在真实飞书应用上实测**——本轮所有关于飞书的结论都来自官方文档与反编译，**没有用真实 App ID 走过一次完整授权**（手上没有应用凭据，且 NAS 不可达）。

---

## 附录：本次调研的取证方式

- 飞书文档：`open.feishu.cn/document/<path>.md` 纯 Markdown 版可直接取正文（HTML 版是前端渲染，抓不到内容）。
- JustAuth 源码：从 NAS maven 缓存 `scp` 了 `JustAuth-1.16.7.jar`，`javap -p -c` 反编译 `AuthFeishuRequest` / `AuthDefaultRequest`。
- yudao 源码：`grep -rn "SocialTypeEnum\|FEISHU"` 全仓扫描 + 逐文件阅读。
- NAS：`docker ps` / `docker exec foray-server curl` / 读取 `compose/docker-compose.yml`，**全程只读，未启动任何容器**。