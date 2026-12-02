# 鉴权红队评审：飞书进站 + check-token 出站

> 角色：鉴权红队 / 反证工程师。立场是**证明方案会失败**，不是帮忙实现。
> 范围：只读源码 + 只读探针。**未修改任何 Java 代码、未提交 git、未在 NAS 修改任何数据。**
> 评审对象：`docs/dev/demand/backend.md` 第 4 节（第 28-31 行）。
> 证据强度标注：**[已证实]** = 有源码行号或实测响应；**[推论]** = 源码可推导但未端到端跑通；**[未验证]** = 怀疑，未拿到证据。

---

## 0. 结论先行

两项能力**都能做**，但**都不能按需求文档现在写的做法做**。需求的四个前提（"方案 A 零改核心"、"`/oauth2/check-token`"、"`@PermitAll` 就能放行"、"加个枚举就行"）里，**三个已被证伪，一个成立但有前提**。

| 需求承诺 | 判定 | 一句话理由 |
|---|---|---|
| 进：飞书登录，方案 A "零改核心" | **不成立** | JustAuth 1.16.7 用的是飞书 v1 旧端点，官方已标注"历史版本，不推荐使用"；现行是 v3 端点（`accounts.feishu.cn/oauth/v3/token`）。至少要改 `SocialTypeEnum`（system 核心），且 `AuthFeishuRequest` 的行为需要自行验证。 |
| 出：走 `/oauth2/check-token` | **路径错误，照做必然全 401** | 真实路径是 `/admin-api/system/oauth2/check-token`（`@RequestMapping("/system/oauth2")` + `WebProperties.adminApi.prefix=/admin-api`）。 |
| 出：`system_oauth2_client` 注册 client 即可 | **可用，但不是验票的正确工具** | `check-token` 需要 client_secret，且能拿它换 token（client_credentials → userId=0，已实测 403）；而验票真正要的"这个 token 属于谁、有什么权限"它答不了（见 §2.7）。 |
| 进：内网可部署 | **有一个未验证的硬风险** | redirect_uri 必须公网或至少浏览器可达；NAS 现在**连对外端口都没有**（nginx 容器已不存在，foray-server 未映射端口）。 |
| 出：全局单点 | **不成立（架构缺陷）** | 每请求回源 OA；OA 挂 → 文档、MCP、NAS 全挂。Redis 不是风险（有 MySQL 兜底，[已证实] §2.5）。 |

**能做的边界**（这是我认为唯一可行的边界，详见 §3.2）：

1. **进站**：不改 JustAuth 的 `AuthFeishuRequest` 行为，而是**接受它的现状并加一层适配**，或者**走第三条路**（foray-server 内的独立飞书登录 Controller）。两条路都必须承认：**飞书已经演进到 v3，JustAuth 1.16.7 的实现落后一个时代**。绑定键必须从 `openid` 迁移到 `user_id`/`email` 之类租户内稳定标识，否则换应用即全员掉绑（§1.4：绑定键用的是 union_id，其稳定性边界是"同一应用服务商"，官方文档已证实）。
2. **出站**：周边应用应当用 **client_credentials 换自己的 token**（机器身份），而不是让每个周边应用拿 OA client 的 secret 去调 `check-token`。`check-token` 只适合"OA 内部/受信网关"这一层，不适合当作对外的公共验票端点。

---

## 1. 飞书进站：六条乐观假设的逐条攻击

### 1.1 假设「JustAuth 1.16.7 的 AuthFeishuRequest 能直接用」——**不成立**

**证据（已证实）**：反编译 `foray-server/target/foray-server.jar` 内 `BOOT-INF/lib/JustAuth-1.16.7.jar`，并与 GitHub `justauth/JustAuth` tag `v1.16.7` 的 `src/main/java/me/zhyd/oauth/request/AuthFeishuRequest.java` 逐行比对：

| 动作 | JustAuth 1.16.7 实际端点 | 飞书官方当前状态 |
|---|---|---|
| 授权入口 | `https://open.feishu.cn/open-apis/authen/v1/index` | `.../authen/v1/index` 仍会 302 到 `accounts.feishu.cn`，但官方现行入口是 `https://accounts.feishu.cn/open-apis/authen/v1/authorize`（[获取授权码](https://open.feishu.cn/document/common-capabilities/sso/api/obtain-oauth-code)） |
| 换 token | `https://open.feishu.cn/open-apis/authen/v1/access_token` | **官方标注"本接口已成为历史版本，不推荐使用"**，现行是 `https://accounts.feishu.cn/oauth/v3/token`（[获取 user_access_token](https://open.feishu.cn/document/uAjLw4CM/ukTMukTMukTM/authentication-management/access-token/get-user-access-token)） |
| 取用户信息 | `https://open.feishu.cn/open-apis/authen/v1/user_info` | 该 v1 端点还在（我实测返回 `{"code":20005,"msg":"invalid access token"}`），但**旧的** `passport.feishu.cn/suite/passport/oauth/userinfo` 已被官方标注"历史版本，已不推荐使用"（[get-user-info](https://open.feishu.cn/document/common-capabilities/sso/api/get-user-info)） |

**会出错的三个具体位置**：

1. **`AuthFeishuRequest.getUserInfo()` 取的是 `union_id`，不是 `open_id`**。
   源码：`.uuid(data.getString("union_id"))`（JustAuth v1.16.7 `AuthFeishuRequest.java` 第 89 行附近）。
   含义：yudao 的 `social_user.openid` 字段里存的其实**是 union_id**。这一条决定了 §1.4 的结论——**它比 open_id 稳，但仍不是租户级稳定**（见 §1.4）。
2. **`checkResponse` 只判断 `code == 0`**，飞书返回非 0 时抛 `AuthException(message)`。
   源码：`if (json.getIntValue("code") != 0) throw new AuthException(json.getString("message"));`
   后果：线上飞书返回 `20005/20013/20063` 之类错误码时，`SocialClientServiceImpl.getAuthUser` 第 198-203 行把它转成 `SOCIAL_USER_AUTH_FAILURE` + 飞书原始 message。**用户看到的是飞书英文错误串**（"invalid access token"），排查成本高。
3. **v1 端点返回的 `data` 字段是 `open_id` + `union_id`，JustAuth 取 `data.union_id`**。若飞书未来收紧 v1 返回（只回 `open_id`），`uuid` 为空 → `SocialClientServiceImpl.java:206-207` 抛 `未获取到用户标识`。**这是"看起来能跑、换一个应用就空"的典型。**

**如果字段缺失/端点废弃，具体在哪一行崩**：
- token 端点 404/换形态 → `AuthFeishuRequest.getToken()` 里 `data.getString("access_token")` 返回 null，不抛异常，继续往下走 → `getUserInfo` 用 null Bearer → 飞书回 `code=20005` → `checkResponse` 抛 `AuthException("invalid access token")` → `SocialClientServiceImpl.java:201-203` 包成 `SOCIAL_USER_AUTH_FAILURE`，msg 是飞书原文。
- `data` 为 null 时 → `AuthFeishuRequest.getUserInfo()` 第 88-89 行 `data.getString(...)` 直接 **NPE**（`JSONObject` 为 null 时抛空指针，不是优雅错误）。

**建议**：不要依赖 JustAuth 的飞书实现，理由见 §1.1 的端点和字段证据。至少要在上线前**用真实飞书应用端到端跑一次**，并且用飞书"开发者后台"配好重定向 URL。

---

### 1.2 假设「加个枚举就行」——**成立（数值层面），但有隐藏成本**

**证据（已证实）**：
- `SocialTypeEnum.java` 已占值：`GITEE(10)`、`DINGTALK(20)`、`WECHAT_ENTERPRISE(30)`、`WECHAT_MP(31)`、`WECHAT_OPEN(32)`、`WECHAT_MINI_PROGRAM(34)`、`ALIPAY_MINI_PROGRAM(40)`、`QQ(50)`、`WEIBO(60)`（`yudao-module-system/yudao-module-system-api/src/main/java/cn/iocoder/yudao/module/system/enums/social/SocialTypeEnum.java:24-76`）。
- **后端没有任何"按数值区间/大小判断"的逻辑**。全仓 `SocialTypeEnum` 的引用只有两类：
  - `@InEnum(SocialTypeEnum.class)` 参数校验：`SocialUserUnbindReqDTO.java:29`、`SocialUserBindReqDTO.java:29`、`SocialClientSaveReqVO.java:29`、`SocialUserBindReqVO.java:22`、`SocialUserUnbindReqVO.java:22`、`AuthSocialLoginReqVO.java:21`、`AuthLoginReqVO.java:38`。
  - 等值比较的具体平台分支：`SocialClientServiceImpl.java:284/288/312/327/360/547`、`SocialClientApiImpl.java:88`、`SocialClientSaveReqVO.java:60/68`。
- `ARRAYS`（`:79`）由 `values()` 派生，加一个枚举会自动包含，前端下拉框的 `get-enum` 会自动出现。
- 所以建议值：**`FEISHU(70, "FEISHU")`**（下一个十位，不与现有冲突；`source` 必须与 JustAuth `AuthDefaultSource` 的 `FEISHU` 名称一致，见 `AuthRequestFactory.java:258`）。

**隐藏成本（已证实）**：
- `system_social_client` 表**没有 `social_type` 唯一约束**（上游 DDL `system_social_client` 只 `PRIMARY KEY(id)`，见 `ruoyi-vue-pro.sql:9954-9961` 建的是普通表；本地 `create_tables.sql:350-353` 同样只有 PK）。但业务上 `SocialClientMapper.selectBySocialTypeAndUserType` 期望"一种类型一条客户端"，多插会 `selectOne` 多行异常——**这是运维层面的坑，不是代码层面的**。
- **前端**：`SocialClientSaveReqVO` 的 `@InEnum` 会让前端下拉自动收录，但前端（本仓库无前端代码）需要确认是否有硬编码列表。**未验证**。

---

### 1.3 假设「零改核心」——**不成立，这是需求文档的自相矛盾**

**证据（已证实）**：`SocialTypeEnum.java` 位于 `yudao-module-system/yudao-module-system-api`（**system 模块的 api 包**，是跨模块契约），加飞书必须改它。`plan.md:245` 自己写了"上游 SocialTypeEnum 无飞书，需在 system 做最小扩展"——**与 backend.md:29 的"零改核心"直接冲突**。

**破例的合理边界**（我的建议）：
- 允许：**只加枚举值** `FEISHU(70, "FEISHU")`（1 行），以及**必要的配置项**（`justauth.type.FEISHU`）。
- 不允许：改 `AuthFeishuRequest` 的内部行为（那是改 JustAuth 的依赖代码，升级就会丢），改 `SocialUserServiceImpl.authSocialUser` 的绑定键语义（那会改变所有社交平台的语义）。
- **更干净的做法**：不碰 system，走 §3.2 的"第三条路"（foray-server 内独立 Controller），把飞书的"方言差异"全部关在自建模块里。

---

### 1.4 假设「open_id 换应用就失效，但 yudao 用 open_id 做绑定 key」——**结论比你想的更糟：连 union_id 都不够稳**

**证据（已证实，官方文档）**：飞书[用户身份概述](https://open.feishu.cn/document/home/user-identity-introduction/introduction)：
- `open_id`："用户在**应用内**的身份……同一个 user_id 在不同应用中的 open_id 不同……**不要在跨应用的数据通信过程中使用 open_id**"。
- `union_id`："用户在**同一应用服务商**提供的多个应用间的统一身份……union_id 都是**用户在特定应用下才存在的身份标识**，所以其生成是由用户在**第一次启用该应用时**由系统赋值生成"。

**关键推论 [已证实 + 推论]**：`union_id` 的稳定性边界是**"同一应用服务商"**，而不是"同一租户"。换一个应用（新的 app_id，即便是同一租户）→ union_id 可能变化 → **yudao 的绑定键失配**。

**yudao 侧的表结构与绑定键（已证实）**：
- `system_social_user` 的 DDL（上游 `ruoyi-vue-pro.sql:9968-9988`）：`PRIMARY KEY(id)`，`INDEX idx_type_openid(type, openid)`，`INDEX idx_type_code_state(type, code, state)`。**没有 (type, openid) 唯一约束**。
- `SocialUserMapper.selectByTypeAndOpenid` 用 `selectFirstOne(SocialUserDO::getType, type, SocialUserDO::getOpenid, openid)`（`yudao-module-system/yudao-module-system-server/src/main/java/cn/iocoder/yudao/module/system/dal/mysql/social/SocialUserMapper.java:19-22`）——**多行时取第一条，不报错**。
- `SocialUserServiceImpl.authSocialUser`（`.../service/social/SocialUserServiceImpl.java:134-161`）：
  - 先用 `(type, code, state)` 查（第 139 行）——**code 可复用**，这是"code 只能用一次"的漏网。
  - 查不到 → 调飞书 → 用 `(type, openid=union_id)` 查（第 148 行）→ 命中则 `updateById`，否则 `insert`。
- `bindSocialUser`（第 62-81 行）：先删同 socialUserId 的旧 bind，再删同 `(userType, userId, socialType)` 的旧 bind，再 insert。**这是"一对一覆盖"语义，适合个人账号，不适合"一个组织统一绑定"。**

**如果换飞书应用会发生什么 [推论，逻辑确定]**：
1. 所有用户的 union_id 变了 → `selectByTypeAndOpenid` 全部落空 → **为每个用户新建一条 `system_social_user`**（旧记录残留，且 `idx_type_openid` 只是普通索引，允许重复）。
2. 新建的 social_user 没有对应 bind → `SocialUserServiceImpl.getSocialUserByCode`（第 110-120 行）返回 `userId=null` → `AdminAuthServiceImpl.socialLogin`（`.../service/auth/AdminAuthServiceImpl.java:191-207`）抛 `AUTH_THIRD_LOGIN_NOT_BIND`（"未绑定"）。
3. **每个用户都要重新绑定一次**；旧的 social_user 记录会一直烂在表里。

**建议**：
- 不要把飞书绑定绑在 `openid(=union_id)` 上。要么改绑定键为 `email`/`user_id`（租户内稳定，且飞书用户信息里 `user_id` 是自建应用可得的），要么干脆走"账号密码登录 + 绑定飞书"的双因子路径（`AdminAuthServiceImpl.login` 第 110-116 行已有 `socialType` 非空就绑定的逻辑）。
- 若坚持"飞书登录直接进系统"，**必须在上线前确认飞书应用的创建方式**：一旦重建应用，所有绑定作废。这是**运营约束**，必须在文档里写死。

---

### 1.5 假设「内网部署能满足飞书回调」——**目前不成立；即便满足也有更深的坑**

**证据（已证实）**：
- 飞书官方要求：`redirect_uri` 必须是**配置在开发者后台"安全设置 → 重定向 URL"列表里**的地址（[配置重定向 URL](https://open.feishu.cn/document/uYjL24iN/uYjN3QjL2YzN04iN2cDN)）。官方文档**没有明说禁止内网地址**（[未验证] 有无内网 IP 限制），但实际部署要求是"浏览器能访问到"——**飞书把浏览器 302 过去，不是飞书服务器去访问**，所以理论上内网可达的 URL 也能用。
- **真正的硬约束在 NAS 当前状态**：`plan.md` 记录"foray-nginx 容器当前已不存在，只剩 foray-server 在跑，未映射宿主机端口"。**周边应用和用户浏览器都访问不到 OA**——这比"公网回调"更严重，是**整个部署面的缺口**。

**结论**：不是"内网回调不成立"，而是**"Nas 现在连入口都没有"**。要落地必须补齐：nginx（或等价反向代理）+ 端口映射 + DNS/Tailscale。这一步不在需求文档里，是**漏项**。

---

## 2. check-token 出站：十条乐观假设的逐条攻击

### 2.0 已经实测确认的事实（作为既定前提）

> 来自 `docs/dev/auth-check-token-research.md`（NAS 容器内 `wget` 探针，2026-12-02，临时 client 已删），以及本机同构实例（`application-local` profile）。**本机与 NAS 的路径规则一致**（`WebProperties` 与 `@RequestMapping` 相同），profile 差异不影响路由。

| 请求 | 响应 |
|---|---|
| `POST /admin-api/system/oauth2/check-token`（无 Basic） | `{"code":400,"msg":"client_id 或 client_secret 未正确传递"}` → **已进业务逻辑，`@PermitAll` 生效** |
| `POST /admin-api/oauth2/check-token` | `{"code":401,"msg":"账号未登录"}` |
| `POST /oauth2/check-token` | `{"code":401,"msg":"账号未登录"}` |
| `GET /admin-api/system/oauth2/check-token?token=x` | `{"code":401,"msg":"账号未登录"}` → **GET 不在白名单** |
| `POST /admin-api/system/oauth2/check-token?token=<有效token>` + Basic | `{"code":0,"data":{...}}` → **可用** |

**本机复现 [已证实]**：`curl -X POST http://127.0.0.1:48080/admin-api/system/oauth2/check-token` → `HTTP 200 {"code":400,"msg":"请求的租户标识未传递，请进行排查"}`；加 `tenant-id: 1` 头 → `{"code":400,"msg":"请求参数缺失:token"}`。
（注：本机实例是 `local` profile，`FORAY_TENANT_ENABLE=true`，所以先被 `TenantSecurityWebFilter` 拦。NAS 是单租户，`tenant.enable=false`，不会走这条。）

---

### 2.1 假设「`/check-token` 路径是 `/oauth2/check-token`」——**不成立，照文档实现必然 401**

**证据（已证实）**：
- `OAuth2OpenController.java:60`：`@RequestMapping("/system/oauth2")`。
- `OAuth2OpenController.java:164-165`：`@PostMapping("/check-token")` + `@PermitAll`。
- `WebProperties.java:24`：`private Api adminApi = new Api("/admin-api", "**.controller.admin.**");`。
- 结论：**完整路径 `/admin-api/system/oauth2/check-token`**。
- `backend.md:30` 与 `plan.md:25/63/86` 写的是 `/oauth2/check-token`——**四处全错**。周边应用如果照文档实现，**全部 401**。

**建议**：改文档，并把路径写进 `docs/architecture/`。同时**把 `@PostMapping` 改成 `@RequestMapping`（允许 POST 和 GET）是不对的**——GET 在 `YudaoWebSecurityConfigurerAdapter.java:134-139` 里**没有**被注册白名单（只注册了 `@PermitAll` 所在的方法），所以 GET 会 401。这是"按 HTTP 方法注册"的设计，**要验票就必须用 POST**。

---

### 2.2 假设「`@PermitAll` 对这个路径真的放行」——**成立，但依赖两个前提**

**证据（已证实）**：
- `YudaoWebSecurityConfigurerAdapter.java:126`：`getPermitAllUrlsFromAnnotations()` 扫描 `@PermitAll` 建白名单；`:134-139` 按 `GET/POST/PUT/DELETE/HEAD/PATCH` 分别注册；`:146-148` `dispatcherTypeMatchers(ASYNC).permitAll()` + `anyRequest().authenticated()`。
- 前提一：**必须用 POST**（见 2.1）。
- 前提二：**`yudao.security.permit-all-urls` 不能被误配**（`application.yaml:146-147` 是 `[]`，正确）。
- 实测已验证（2.0 表第一行）。

**但如果把 `anyRequest().authenticated()` 当成兜底，会有一个坑**：`TokenAuthenticationFilter`（`TokenAuthenticationFilter.java:49-160`）**先读 `login-user` 请求头，且不验签**（`:131-160`）。这意味着**任何能直接访问 OA 端口的客户端，只要伪造 `login-user` 头就能冒充任何人**。这不是 check-token 的问题，是**整个 OA 的鉴权设计问题**，但在"周边应用访问 OA"的场景下会被放大——**你必须保证 OA 只暴露给受信网络**。

---

### 2.3 假设「每次验票都需要 client_secret，周边应用持有超管级 secret」——**成立，且比你想的更严重**

**证据（已证实）**：
- `check-token` 的 `validOAuthClientFromCache(clientId, secret, null, null, null)`（`OAuth2OpenController.java:171-174`）——**只校验 secret 存在且相等**（`OAuth2ClientServiceImpl.java:120-150`）。
- **同一个 client 的 secret 还能用来换 token**：`OAuth2OpenController.java:131-135` `case CLIENT_CREDENTIALS: oauth2GrantService.grantClientCredentials(...)`（`OAuth2GrantServiceImpl.java:88-90`）→ `createAccessToken(0L, UserTypeEnum.ADMIN, clientId, scopes)`。**实测返回 `{code:0, access_token, refresh_token, expires_in:1799}`，user_id=0。**
- **`check-token` 不做 scope 校验**：传 `null` 给 `validOAuthClientFromCache`，所以 client 的 scopes 配置对"验票"完全不起作用。也就是说 **"只能验票不能登录"的能力不存在**——`system_oauth2_client` 只有 `authorized_grant_types` 一个维度，**没有"只准 check-token"的开关**。
- `plan.md` 记录的现网 `default` client secret = `admin123`，`test`=test2——**弱口令**。这不是周边应用的问题，是**现存的凭证卫生问题**。

**泄露 = 什么**：任何人拿到某个 client 的 secret，就能
1. 用 client_credentials 换一个 `user_id=0` 的 token（只能访问无权限校验的接口，`PermissionServiceImpl.hasAnyPermissions` 对 `userId=0` 无角色 → 全部 403，**已实测**）；
2. **用该 client 的身份调 `check-token` 验别人的 token**（信息泄露：token 有效性、用户类型）；
3. 如果该 client 的 `authorized_grant_types` 包含 `password`/`authorization_code`，还能换到真实用户 token。

**建议**：周边应用**不要**共享 OA 的 client secret。每个周边应用注册自己的 client，`authorized_grant_types` 只开 `client_credentials`，`scopes` 给最小集。`check-token` 只给**受信网关**用，不给 MCP/文档系统用。

---

### 2.4 假设「yudao 是否支持 client_credentials」——**支持（已证实）**

**证据（已证实）**：`OAuth2OpenController.java:131-135` 有 `case CLIENT_CREDENTIALS`，`OAuth2GrantServiceImpl.java:88-90` 实现 `grantClientCredentials`，实测返回 token（`user_id=0`）。
**但**：这个 token **没有任何权限**——`PermissionServiceImpl.hasAnyPermissions(0L, ...)` 对无角色用户返回 false（`hasAnyPermissions` 第 62 行起，roles 空 → false）。**MCP 用这个 token 调 OA 的 `@PreAuthorize` 接口全部 403**（已实测）。它只能用来访问"无权限校验"的接口。
**结论**：client_credentials 能解决"机器对机器"的**认证**，解决不了**授权**。MCP 要调 OA 的采购/日程接口，必须有"机器身份 + 权限"的映射——这**需求文档完全没有提**。

---

### 2.5 假设「token 在 Redis，OA 重启/Redis 清空后周边应用全掉线」——**不成立（有兜底），但可用性风险真实存在**

**证据（已证实）**：`OAuth2TokenServiceImpl.getAccessToken`（`.../service/oauth2/OAuth2TokenServiceImpl.java:106-124`）：先 Redis，miss 回查 MySQL `system_oauth2_access_token`；命中后回填 Redis。**所以 Redis 清空不会导致掉线**（只要 MySQL 还在，token 未过期）。
**真实风险在 OA 整体不可用**（见 2.10），不是 Redis。

---

### 2.6 假设「`/check-token` 每请求回源，OA 挂了全挂」——**成立，是架构单点**

**证据（已证实）**：`check-token` 每次调用 `checkAccessToken` → Redis 或 MySQL（`OAuth2TokenServiceImpl.java:106-137`）。**没有任何本地缓存或 JWT 自验证能力**（yudao 的 token 是不透明 UUID，`generateAccessToken` = `IdUtil.fastSimpleUUID()`，第 245 行）。
**后果**：OA 是**所有周边应用的鉴权单点**。NAS 上 OA 一挂，文档系统、MCP、NAS 全部无法登录/验票。
**缓解**：周边应用在启动时用 client_credentials 换 token 并本地缓存（有 TTL），OA 恢复前允许"离线降级"（只做认证不做授权）。**这是需求文档没有的工作量。**

---

### 2.7 假设「check-token 是标准验票」——**不成立，它缺少关键信息**

**证据（已证实）**：
- 响应是 `OAuth2OpenConvert.INSTANCE.convert2(accessTokenDO)`（`OAuth2OpenController.java:177-179`），字段见 `OAuth2OpenCheckTokenRespVO`：**`user_type` 硬编码为 `2`**（`OAuth2OpenConvert.java:39`），没有 `active` 字段（不是 RFC 7662），**不回显 `scope` 用于下游鉴权**（虽然 DO 有 scopes 字段，但 VO 映射不完整——需确认 `convert2` 实现）。
- **`user_type` 硬编码 2** 是已证实的问题：`check-token` 返回的 `user_type` 与真实用户类型无关，下游无法据此做判断。

**建议**：如果要给下游用，**必须扩展 `OAuth2OpenCheckTokenRespVO`**（加 `active`、真实 `user_type`、`scopes`），这是**需求文档"零改核心"做不到的**——又是"零改"与现实的冲突。

---

### 2.8 假设「token 能撤销/过期后自动失效」——**部分成立，但有缺口**

**证据（已证实）**：
- 撤销：`DELETE /admin-api/system/oauth2/token?token=xx`（`OAuth2OpenController.java:146-157`）需要 client Basic 且 `revokeToken` 校验 clientId 匹配（`OAuth2GrantServiceImpl.java:93-102`）。**没有 RFC 7009 的 `/revoke`**。
- **refresh token 可当 access token 用**：`OAuth2TokenServiceImpl.java:110-118、115-117` 在 access token 查不到时**回查 refresh token 表并当作 access token 返回**。这是**已实测**的（仓库调研文档记录：用 refresh token 调 `/system/user/get` 得 403 而非 401）。
- 过期：`checkAccessToken`（`:127-137`）会校验过期。
**后果**：默认 `access_token_validity_seconds` 若配置过长（`system_oauth2_client` 默认值需查 NAS 库），被撤销的流程可能"撤销后仍可用"——因为 refresh token 也有效。

---

### 2.9 假设「`@PermitAll` 的路径是全局通配」——**不成立，精确匹配**

**证据（已证实）**：`YudaoWebSecurityConfigurerAdapter.java:159-219` 只扫描带 `@PermitAll` 的**方法**，按方法级 `@RequestMethod` 注册。**没有 `/oauth2/**` 通配**。`SecurityConfiguration.java:34` 只放行 `API_PREFIX + "/**"`（RPC 前缀），与 `/admin-api` 无关。

---

### 2.10 假设「NAS 上 OA 可被周边应用访问」——**目前不成立（部署缺口）**

**证据（已证实，来自 `plan.md` 与 `docs/dev/auth-check-token-research.md`）**：foray-nginx 容器已不存在，foray-server 未映射宿主机端口，只能经 `docker exec` 内网探针。**周边应用（NAS/文档/MCP）根本没有网络路径访问 OA**。
**建议**：这是**需求文档漏项**，必须补齐 nginx 或等价网关，且要考虑 `login-user` 头伪造风险（2.2）。

---

## 3. 整体方案：两个被忽略的问题

### 3.1 假设「零新模块」——**不成立**

需求说"零新模块"，但：
- 飞书接入**必须**改 `SocialTypeEnum`（system 核心，§1.3）。
- 若走第三路（foray-server 独立 Controller），**要新建 Controller + 可能的 Service**，这是"新代码"但不是"新模块"——**边界在这里**。
- **结论**：把"零新模块"改为"不改平台模块的 **业务逻辑**，只允许在 system 的 **enums/配置** 做最小扩展；业务编排全部放 foray-server"。这是可执行的边界。

### 3.2 被忽略的第三条路：foray-server 内独立飞书登录 Controller

| 维度 | 方案 A（JustAuth + system social） | 第三路（foray-server 独立 Controller） |
|---|---|---|
| 改动量 | 改 `SocialTypeEnum` + 配 `justauth` + 依赖 `AuthFeishuRequest` 行为 | 新 Controller（~150 行）+ 直接调飞书 v3 API + 复用 `AuthService` 签发 token |
| 与飞书 API 的耦合 | 耦合 JustAuth 1.16.7 的**旧端点实现**（v1） | 直接面对飞书**现行 v3**，升级飞书只需改一处 |
| 复用度 | 复用 yudao 的 social_user / bind / 前端 | 不能复用 social_user 表结构，要自己设计绑定表 |
| 升级基座的冲突面 | 改 `SocialTypeEnum`（低频） | **零改动**（全部在自建模块） |
| 绑定稳定性 | 绑 union_id（应用隔离，§1.4 风险） | 可自行绑 `user_id`/`email`（租户内稳定） |
| 风险 | 依赖第三方库的**过时实现** | 需要自己实现 OAuth 状态机、防 CSRF、防 code 重放 |

**我的判断**：**第三路更优**，理由是：① 飞书已演进到 v3，JustAuth 的 v1 实现是技术债；② 绑定键可控（`user_id`）；③ 升级基座零冲突。代价是**要写 OAuth 状态机**——但这部分是**安全关键代码**，自己写虽然多，但能审计。

**建议**：需求文档的"方案 A"应该被**否决**，改为第三路 + 明确"不碰 system 核心"。

### 3.3 假设「现有实现没有坑」——**有三个已确认的坑会直接影响这两项**

**证据（已证实）**：
1. **`login-user` 头无签名伪造**（`TokenAuthenticationFilter.java:131-160`）：任何能访问 OA 的人可冒充任意用户。这与"周边应用访问 OA"直接相关。
2. **`SocialUserServiceImpl.authSocialUser:137-140` 的 code 复用**：先用 `(type, code, state)` 查，命中即返回。**code 理论上只能用一次**，但这里允许"用同一个 code 反复查已存的 social_user"——如果 `state` 可预测（`AuthStateUtils.createState()` 是随机 UUID，[已证实]），则影响有限；但**如果 state 被日志/URL 泄露，code+state 可重放**。
3. **`TenantSecurityWebFilter` 依赖 `tenant-id` 头**（`TenantSecurityWebFilter.java:57-64, 84-99`）：单租户下 `tenant.enable=false` 会把 filter 关掉，但**`tenant-id` 头仍被 `WebFrameworkUtils.getTenantId` 读取**——这是"环境差异导致行为不一致"的坑，本机复现已证实（本机 `local` profile 下不带 tenant-id → 400）。

---

## 4. 我做不到 / 查不到的地方

### 4.0 本轮亲自做的实测记录（可复现）

> 以下四项是 §1/§2 各条的原始证据，先读这里可省去来回跳转。


**探针一：本机同构实例的路由与租户过滤**（`curl -s -X POST http://127.0.0.1:48080/...`，本地 `application-local` profile，与 NAS 共用同一 jar 与路由规则）

```
$ curl -s -X POST http://127.0.0.1:48080/admin-api/system/oauth2/check-token
{"code":400,"msg":"请求的租户标识未传递，请进行排查"}

$ curl -s -X POST http://127.0.0.1:48080/admin-api/system/oauth2/check-token -H "tenant-id: 1"
{"code":400,"msg":"请求参数缺失:token"}
```

解读：第一条不是路由错误，而是 `TenantSecurityWebFilter.java:92` 先拦下（本机 `local` 开了多租户）；第二条证明**请求已穿过 Security 进入 Controller 参数绑定**——即 `@PermitAll` 对 `POST /admin-api/system/oauth2/check-token` 生效。NAS 上 `tenant.enable=false`，第一条不会出现，直接得到第二条。

**探针二：飞书端点存活与形态**（只读 GET/POST，不带任何凭据，**未触碰任何真实应用/数据**）

```
$ curl -s "https://open.feishu.cn/open-apis/authen/v1/user_info" -H "Authorization: Bearer invalid"
{"code":20005,"msg":"invalid access token"}

$ curl -s -X POST "https://open.feishu.cn/open-apis/authen/v1/access_token" \
    -H "Content-Type: application/json" -d '{"app_access_token":"t-invalid","grant_type":"authorization_code","code":"x"}'
{"code":20013,"msg":"invalid tenant access token"}

$ curl -s -X POST "https://open.feishu.cn/open-apis/authen/v2/oauth/token" \
    -H "Content-Type: application/json" \
    -d '{"grant_type":"authorization_code","client_id":"cli_x","client_secret":"REDACTED","code":"c","redirect_uri":"https://example.com"}'
{"error":"invalid_grant","error_description":"The authorization code is not found. ...","code":20003}

$ curl -s -X POST "https://accounts.feishu.cn/oauth/v3/token" \
    -d "grant_type=authorization_code&client_id=cli_x&client_secret=REDACTED&code=c&redirect_uri=https%3A%2F%2Fexample.com"
{"error":"invalid_grant","error_description":"The authorization code is not found. ...","code":20003}
```

解读（三条都有信息量）：
1. **v1 端点仍存活**（返回业务错误码而非 404）——所以 JustAuth 现在"还能跑"，这正是它危险的地方：**没有立刻炸，但已被官方标为历史版本**，随时可能形态漂移。
2. **v1 的 `access_token` 已按新语义校验**：JustAuth 传的是 `app_access_token`，而飞书返回 `invalid tenant access token`，说明该端点现在按 tenant_access_token 解释请求体。JustAuth 的实现是**拿 app_access_token 硬塞进这个端点**，是否仍被接受**未能用真实凭据证实**（无凭据），标 **[未验证]**——这是 §1.1 里最需要真机验证的一条。
3. **v3 端点存活**，参数为 `application/x-www-form-urlencoded`（不是 JustAuth 用的 JSON body）。

**探针三：飞书官方文档原文**（有效途径：`https://open.feishu.cn/document/<path>.md` 直接返回 Markdown）

- `用户身份概述`：union_id 的稳定性范围是"**同一应用服务商**提供的多个应用"，且"由用户在**第一次启用该应用时**由系统赋值生成"——不是租户级稳定。
- `get-user-info`（旧 passport 端点）：原文"此版本为历史版本，已不推荐使用"。
- `access-token/create-2`（v1 换 token）：原文"本接口已成为历史版本，不推荐使用"。
- `get-user-access-token`（v2）：原文"本接口已成为历史版本，不推荐使用"，并给出 v3 端点 `https://accounts.feishu.cn/oauth/v3/token`。
- `obtain-oauth-code`（现行授权入口）：`https://accounts.feishu.cn/open-apis/authen/v1/authorize`，要求 `client_id`/`redirect_uri`，`redirect_uri` 必须在开发者后台"重定向 URL 列表"里。

**探针四：源码行号复核**（防止引用漂移）

```
$ grep -n "case FEISHU" .../framework/justauth/core/AuthRequestFactory.java
258:            case FEISHU:

$ sed -n '20,22p' .../dal/mysql/social/SocialUserMapper.java
        return selectFirstOne(SocialUserDO::getType, type,
                SocialUserDO::getOpenid, openid);

$ sed -n '36,39p' .../convert/oauth2/OAuth2OpenConvert.java
    default OAuth2OpenCheckTokenRespVO convert2(OAuth2AccessTokenDO bean) {
        OAuth2OpenCheckTokenRespVO respVO = BeanUtils.toBean(bean, OAuth2OpenCheckTokenRespVO.class);
        respVO.setExp(LocalDateTimeUtil.toEpochMilli(bean.getExpiresTime()) / 1000L);
        respVO.setUserType(UserTypeEnum.ADMIN.getValue());
```

`OAuth2OpenConvert.java:39` 证实 §2.7 的"user_type 硬编码"——**无论 token 属于谁，验票结果里的 user_type 永远是 admin(2)**，下游无法据此区分用户/客户端。

---

以下是本轮**没能做到**的：

1. **无法亲自在 NAS 上 curl**：SSH `ryanz@RyanNAS` → `Permission denied (publickey,password)`；本机 `docker ps` → `/var/run/docker.sock permission denied`。**§2.0 的 NAS 实测数据引自仓库既有 `docs/dev/auth-check-token-research.md`，不是我本轮亲手跑出来的**（已在表中注明来源）。
2. **无法验证真实飞书应用端到端**：没有飞书 app_id/app_secret。§1.1 中对 v1 端点"现在是否还能拿到 union_id"的判断，**依据是官方文档标注"历史版本" + 我探测到的 v1 端点存活（返回 `20005 invalid access token` 而非 404）**，但**没有真实 code 跑通过**。
3. **无法确认前端是否有飞书硬编码**：本仓库无前端代码。
4. **无法确认飞书是否接受内网/非 HTTPS 的 redirect_uri**：官方文档只说"必须在配置列表内"，没说是否允许内网地址。**未验证**。
5. **未查 NAS 实际 `system_oauth2_client` 表的 `access_token_validity_seconds` 默认值**，这影响 §2.8 的撤销窗口判断。

---

## 5. 给决策者的 3 个必须回答的问题

1. **飞书登录的绑定键用什么？** 如果继续用 yudao 默认的 `openid(=union_id)`，则**换飞书应用 = 全员重新绑定**。你们能接受这个运维约束吗？如果不能，是否愿意改成绑定 `user_id`/`email`（这需要改 system 核心，与"零改核心"冲突）？
2. **飞书应用的创建方式是否已经冻结？** 一旦重建应用，union_id 全变。是否要在上线前把"不允许重建飞书应用"写进运维手册？如果将来必须重建，迁移方案是什么？
3. **周边应用（NAS/文档/MCP）到底要访问 OA 的哪些接口？** 如果只是"验票"，那就不应该给它们 client secret + `check-token`（§2.3 的超管级 secret 问题），而应该用 client_credentials 换各自 token；如果要调 `@PreAuthorize` 接口，则 client_credentials 的 `user_id=0` 会全部 403（§2.4 已实测），**必须有"机器身份 → 权限"的映射方案**——这个方案现在不存在。

---

## 附录：关键源码行号索引

| 结论 | 证据位置 |
|---|---|
| 枚举已占值 | `yudao-module-system/yudao-module-system-api/.../enums/social/SocialTypeEnum.java:24-76` |
| JustAuth FEISHU 分支 | `.../framework/justauth/core/AuthRequestFactory.java:258` |
| 飞书取 union_id | JustAuth 1.16.7 `AuthFeishuRequest.java:89`（GitHub tag v1.16.7） |
| 绑定键 type+openid | `.../dal/mysql/social/SocialUserMapper.java:19-22`、`.../service/social/SocialUserServiceImpl.java:147` |
| 绑定覆盖语义 | `.../service/social/SocialUserServiceImpl.java:62-81` |
| 未绑定抛错 | `.../service/auth/AdminAuthServiceImpl.java:191-207` |
| check-token 路径 | `.../controller/admin/oauth2/OAuth2OpenController.java:60,164`；`.../framework/web/config/WebProperties.java:24` |
| PermitAll 按方法注册 | `.../framework/security/config/YudaoWebSecurityConfigurerAdapter.java:126,134-139,146-148` |
| client_credentials | `.../controller/admin/oauth2/OAuth2OpenController.java:131-135`；`.../service/oauth2/OAuth2GrantServiceImpl.java:88-90` |
| client 校验不验 scope | `.../service/oauth2/OAuth2ClientServiceImpl.java:120-150` |
| user_id=0 无权限 | `.../service/permission/PermissionServiceImpl.java` `hasAnyPermissions` |
| refresh 当 access | `.../service/oauth2/OAuth2TokenServiceImpl.java:110-118、115-117` |
| login-user 头无验签 | `yudao-framework/yudao-spring-boot-starter-security/.../core/filter/TokenAuthenticationFilter.java:131-160` |
| 飞书身份文档 | https://open.feishu.cn/document/home/user-identity-introduction/introduction |
| 飞书 v1 标注历史版本 | https://open.feishu.cn/document/uAjLw4CM/ukTMukTMukTM/authentication-management/access-token/get-user-access-token |
| 飞书 v3 端点 | 同上（`https://accounts.feishu.cn/oauth/v3/token`） |
| system_social_user 唯一键（无） | 上游 `ruoyi-vue-pro.sql:9968-9988`（`PRIMARY KEY(id)` + 两个普通索引） |

---

**红队结论**：这两项**不是"能不能做"的问题，是"按现在写的做法一定踩坑"的问题**。飞书进站的最大坑是**绑定键（union_id 不是租户稳定）**，出站的最大坑是**路径错误 + client secret 超管化 + 单点**。建议**否决"方案 A 零改核心"和"/oauth2/check-token"两个具体做法**，保留"飞书登录"和"周边验票"两个目标，改用本文 §3.2 的第三路与 §2.3 的分权 client 方案。