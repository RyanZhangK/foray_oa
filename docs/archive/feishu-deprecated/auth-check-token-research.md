# 周边应用接入 `check-token` 调研报告

> 调研范围：只读源码 + NAS 实测（临时 `TEST-foray-mcp` client，已删除）。
> 分支：`feature/foray-backend`。本文档不含任何代码改动。
> 实测时间：2026-12-02，环境：RyanNAS `foray-server` 容器（未映射宿主机端口，只能经 `docker exec` 内网探针）。

---

## 0. 结论速览

| 问题 | 结论 |
|---|---|
| 需求文档写的 `/oauth2/check-token` | **错误**。真实路径是 `POST /admin-api/system/oauth2/check-token` |
| 响应里有 `active` 字段吗 | **没有**。判断"有效"只能看 `code == 0`；无效时是 `code=401` 的业务错误 |
| `client_credentials` 支持吗 | **支持**，但发的是 `user_id=0` 的"无主"token，且**会连带发一个 refresh_token** |
| scope 有效吗 | **基本是摆设**。全仓只有 `OAuth2UserController` 两个接口真正校验 scope |
| 最大风险 | 拿到任一有效用户 token（或 client secret）即可通过 forged `login-user` 头 / 直接代理绕过验票，验票本身防不住"拿 token 直接打 OA" |

---

## 1. 确切的接口契约

### 1.1 完整路径

**可用 URL**：

```
POST /admin-api/system/oauth2/check-token
```

推导链（三层前缀叠加，不是 context-path）：

1. `OAuth2OpenController` 位于 `...controller.admin.oauth2` 包 → 被 `yudao.web.admin-api.controller` 规则匹配
   （`yudao-framework/yudao-spring-boot-starter-web/src/main/java/cn/iocoder/yudao/framework/web/config/WebProperties.java:24`，前缀默认 `/admin-api`；
   应用到 Controller 的逻辑见 `yudao-framework/yudao-spring-boot-starter-web/src/main/java/cn/iocoder/yudao/framework/web/config/YudaoWebAutoConfiguration.java:84-88`）
2. 类级 `@RequestMapping("/system/oauth2")`（`yudao-module-system/yudao-module-system-server/src/main/java/cn/iocoder/yudao/module/system/controller/admin/oauth2/OAuth2OpenController.java:60`）
3. 方法级 `@PostMapping("/check-token")`（`yudao-module-system/yudao-module-system-server/src/main/java/cn/iocoder/yudao/module/system/controller/admin/oauth2/OAuth2OpenController.java:164`）

**注意**：`server.servlet.context-path` 在 `foray-server/src/main/resources/application-local.yaml` / `application-nas.yaml` 中**均未配置**（`dev` profile 里有 `context-path: /admin`，但 Foray 不用该 profile）。所以 `/admin-api` 是 Controller 路径前缀，不是 context-path。当前没有 nginx，容器对外监听即 `http://foray-server:48080/admin-api/...`。

**实测对照**（`docker exec foray-server sh -c "wget -q -O - --post-data=token=x http://127.0.0.1:48080<path>"`）：

| 路径 | 响应 | 判定 |
|---|---|---|
| `/admin-api/system/oauth2/check-token` | `{"code":400,"msg":"client_id 或 client_secret 未正确传递"}` | ✅ 已进业务逻辑 |
| `/admin-api/oauth2/check-token` | `{"code":401,"msg":"账号未登录"}` | ❌ 未匹配，被 Security 拦截 |
| `/oauth2/check-token` | `{"code":401,"msg":"账号未登录"}` | ❌ 同上 |
| `/admin-api/nonexistent`（对照） | `{"code":401,"msg":"账号未登录"}` | 证明"401 账号未登录"= 路由未命中，而非业务拒绝 |

> 需求文档 `docs/dev/demand/backend.md:30` 写的 `/oauth2/check-token` 需要修正为 `/admin-api/system/oauth2/check-token`。

### 1.2 `@PermitAll` 放行机制

`@PermitAll` 不是靠拦截器读注解，而是**启动时扫描全部 `@RequestMapping` 方法生成白名单**：

- `yudao-framework/yudao-spring-boot-starter-security/src/main/java/cn/iocoder/yudao/framework/security/config/YudaoWebSecurityConfigurerAdapter.java:126` `getPermitAllUrlsFromAnnotations()`
- 同文件 `:134-139` 按 HTTP 方法分别注册 `permitAll()`

**重要副作用**：由于走的是 `requestMatchers(POST, "/admin-api/system/oauth2/check-token")`，**只有 POST 放行，GET 不放行**。实测 `GET /admin-api/system/oauth2/check-token?token=x` 返回 `{"code":401,"msg":"账号未登录"}`。周边应用必须用 POST。

### 1.3 请求格式

源码 `yudao-module-system/yudao-module-system-server/src/main/java/cn/iocoder/yudao/module/system/controller/admin/oauth2/OAuth2OpenController.java:168-169`：

```java
public CommonResult<OAuth2OpenCheckTokenRespVO> checkToken(HttpServletRequest request,
                                                           @RequestParam("token") String token)
```

- **方法**：必须 POST（GET 被 Security 拦）。
- **token 位置**：`@RequestParam`，即 **query string 或 `application/x-www-form-urlencoded` body 均可**。实测 `--post-data=token=<t>` 可用。
- **不能**用 JSON body：`--post-data` + `Content-Type: application/json` 会拿不到 `@RequestParam`（会走 `请求参数缺失:token`）。
- **客户端凭据**：`obtainBasicAuthorization(request)`（同文件 `:171`、定义在 `:292-298`），委托到
  `yudao-framework/yudao-common/src/main/java/cn/iocoder/yudao/framework/common/util/http/HttpUtils.java:195-216`：
  - **优先**读 `Authorization: Basic base64(clientId:clientSecret)`
  - **回退**读 query/body 的 `client_id` + `client_secret`（`:207-208`）
  - 两者都空 → 抛 `400 / client_id 或 client_secret 未正确传递`

> ⚠️ 回退分支意味着：**client secret 可以放在 URL query 里**，会进 access log / 反向代理日志。不推荐，但要知道它存在。

**示例**（Basic 方式）：

```bash
curl -s -X POST \
  -u 'foray-mcp:TEST-secret-4f8a2c' \
  -d 'token=803455ffe3c84a83a77a5a1c58c3c8c5' \
  'http://foray-server:48080/admin-api/system/oauth2/check-token'
```

### 1.4 响应结构

`yudao-module-system/yudao-module-system-server/src/main/java/cn/iocoder/yudao/module/system/controller/admin/oauth2/vo/open/OAuth2OpenCheckTokenRespVO.java`：

| 字段 | 类型 | 含义 | 备注 |
|---|---|---|---|
| `user_id` | Long | 用户编号 | `client_credentials` 时为 **0** |
| `user_type` | Integer | 用户类型 | **硬编码为 2（ADMIN）**，见 `OAuth2OpenConvert.java:39`，即便原始 token 是 MEMBER 也返回 2 |
| `tenant_id` | Long | 租户编号 | 实测 client_credentials token 返回 **null** 或 **0**（见 §4.4），不可靠 |
| `client_id` | String | 签发该 token 的客户端 | |
| `scopes` | List\<String\> | 授权范围 | |
| `access_token` | String | **回显的 token 原文** | 把 token 又回吐一遍，见安全审计 |
| `exp` | Long | 过期**时间戳（秒）** | 由 `expiresTime` 换算，见 `OAuth2OpenConvert.java:38` |

**没有 `active` 字段，没有 `sub`、没有 `aud`、没有 `iat`。** 这与 RFC 7662 的 introspection 响应不兼容——它不是标准 introspection 端点。

实测成功响应：

```json
{
  "code": 0,
  "msg": "",
  "data": {
    "scopes": ["foray.mcp"],
    "exp": 1796196262,
    "user_id": 0,
    "user_type": 2,
    "tenant_id": null,
    "client_id": "TEST-foray-mcp",
    "access_token": "803455ffe3c84a83a77a5a1c58c3c8c5"
  }
}
```

> 字段顺序不稳定（MapStruct 生成），周边应用必须按 key 解析，不能按位置。

### 1.5 三类失败场景

| 场景 | HTTP 状态 | body | 触发点 |
|---|---|---|---|
| 未带 Basic | **200** | `{"code":400,"msg":"client_id 或 client_secret 未正确传递","data":null}` | `OAuth2OpenController.java:295` |
| client_secret 错 | **200** | `{"code":1002020006,"msg":"无效 client_secret: {}","data":null}` | `OAuth2ClientServiceImpl.java:134` |
| client 不存在 | **200** | `{"code":1002020000,"msg":"OAuth2 客户端不存在","data":null}` | `OAuth2ClientServiceImpl.java:126` |
| client 被禁用（status=0） | **200** | `{"code":1002020002,"msg":"OAuth2 客户端已禁用","data":null}` | `OAuth2ClientServiceImpl.java:129` |
| token 不存在 | **200** | `{"code":401,"msg":"访问令牌不存在","data":null}` | `OAuth2TokenServiceImpl.java:131` |
| token 已过期 | **200** | `{"code":401,"msg":"访问令牌已过期","data":null}` | `OAuth2TokenServiceImpl.java:134` |

**关键点**：

1. **HTTP 状态码恒为 200**（实测 `wget -S` 收到 `HTTP/1.1 200`）。业务结果全部在 `code` 里。周边应用如果只判断 HTTP 200 会**全部判为成功**——这是接入最容易踩的坑。
2. 三类 token 失败都抛 `ServiceException`，被 `GlobalExceptionHandler.allExceptionHandler` 兜住转成 `CommonResult`（`yudao-framework/yudao-spring-boot-starter-web/src/main/java/cn/iocoder/yudao/framework/web/core/handler/GlobalExceptionHandler.java:121-122`），**不会** 5xx。
3. `check-token` **不校验 token 是否属于该 client**。`OAuth2OpenController.java:172-173` 传的 grantType/scopes/redirectUri 全是 `null`，`OAuth2ClientServiceImpl.java:133-148` 对 `null` 一律跳过；`:176` 的 `checkAccessToken` 也没比对 clientId。
   → **任何合法 client 都能验任意 token。** 一个 NAS 服务可以验出 MCP 服务的 token 内容。
4. token 不存在与 token 已过期返回不同 msg，**可枚举**（见 §3.6）。

### 1.6 token 存储与过期

| 维度 | 结论 |
|---|---|
| 格式 | **不透明随机串**，`IdUtil.fastSimpleUUID()`（`OAuth2TokenServiceImpl.java:252-258`），32 位 hex。**不是 JWT** |
| Redis key | `oauth2_access_token:<accessToken>`（`yudao-module-system/yudao-module-system-server/src/main/java/cn/iocoder/yudao/module/system/dal/redis/RedisKeyConstants.java:76`） |
| Redis value | `OAuth2AccessTokenDO` 的 JSON，TTL = 距过期的剩余秒数（`OAuth2AccessTokenRedisDAO.java:35-43`） |
| Redis 未命中 | 回查 MySQL `system_oauth2_access_token`，命中则回填 Redis（`OAuth2TokenServiceImpl.java:108-123`） |
| **refresh token 可当 access token 用** | ⚠️ 是。`OAuth2TokenServiceImpl.java:110-118`：access token 查不到时**回查 refresh token**，命中且未过期则**直接当作 access token 返回**。实测确认（§4.3） |
| MySQL | `system_oauth2_access_token` / `system_oauth2_refresh_token` 两张表 |
| 有效期来源 | client 上的 `access_token_validity_seconds` / `refresh_token_validity_seconds`（`OAuth2TokenServiceImpl.java:185`、`:203`） |
| tenant 维度 | token 表继承 `TenantBaseDO`；但 `yudao.tenant.enable=false`（`foray-server/src/main/resources/application-nas.yaml:53-54`），tenantId 事实固定 1。**client_credentials 时实测为 null/0，不可用** |

### 1.7 其他验票入口对比

| 入口 | 形态 | 优点 | 缺点 |
|---|---|---|---|
| `POST /admin-api/system/oauth2/check-token` | 自有接口 | 语义明确，能拿到 userId/scopes；可给周边应用用 | 非 RFC 7662；`code` 判断易错；先 Basic 再查 token，**每请求 2 次客户端校验 + 1 次 token 查询** |
| `Authorization: Bearer <token>` 直接调 OA 业务 API | `TokenAuthenticationFilter`（`yudao-framework/yudao-spring-boot-starter-security/src/main/java/cn/iocoder/yudao/framework/security/core/filter/TokenAuthenticationFilter.java:70-101`） | 零改造，OA 自身标准 | 只能调 OA 接口；外站无法解析身份 |
| `POST /admin-api/system/oauth2/token`（`grant_type=refresh_token`） | 换新 token | 标准续期 | 不是验票 |
| 网关鉴权（Spring Cloud Gateway） | 未启用（`spring.cloud.nacos` 已关，`foray-server/src/main/resources/application.yaml` Spring Cloud 段） | — | 当前架构没有网关 |
| Spring Security OAuth2 Resource Server（JWT） | 未配置 | 免回源 | **不可用**：token 是不透明串，非 JWT |

> 结论：现网**只有** `check-token` 一个能对外提供"验票"语义的入口，除此之外只能自己直连 Redis/MySQL 或直接调 OA API。

---

## 2. 三类周边应用接入方案

### 2.1 关键前提：yudao 的 `client_credentials` 到底是什么

**支持**。`OAuth2GrantTypeEnum`（`yudao-module-system/yudao-module-system-api/src/main/java/cn/iocoder/yudao/module/system/enums/oauth2/OAuth2GrantTypeEnum.java`）含 `CLIENT_CREDENTIALS("client_credentials")`，`OAuth2OpenController.java:133-135` 有对应分支。

但实现是"假的"：

```java
// yudao-module-system/yudao-module-system-server/src/main/java/cn/iocoder/yudao/module/system/service/oauth2/OAuth2GrantServiceImpl.java:85-88
public OAuth2AccessTokenDO grantClientCredentials(String clientId, List<String> scopes) {
    // 特殊：https://yuanbao.tencent.com/bot/app/share/chat/wFj642xSZHHx
    return oauth2TokenService.createAccessToken(0L, UserTypeEnum.ADMIN.getValue(), clientId, scopes);
}
```

- `userId = 0`，`userType = ADMIN(2)`
- 走的是 `createAccessToken`，**同时生成 refresh token**（不符合 RFC 6749 §4.4.3 的"client_credentials 不得发 refresh_token"）
- 实测返回里确实带 `refresh_token`（§4.3）

**含义**：
- ✅ 适合纯 M2M 场景（MCP）：不需要用户，`user_id=0` 天然表示"服务自身"
- ❌ 它**不是 OA 用户**。用它调任何 `@ss.hasPermission` 的接口都是 **403**（实测），调 `getUserId()` 相关接口会 **500**（`OAuth2TokenServiceImpl.buildUserInfo` 对 userId<=0 返回空 Map，但下游 `getUser(0L)` 会 NPE）
- ❌ 不能代表"某个员工在 MCP 里操作 OA"。若要代用户行为，必须用该用户的授权码/密码 token

### 2.2 三类场景推荐

| 场景 | 推荐方式 | 用 `check-token` 吗 | 理由 |
|---|---|---|---|
| **NAS 自有服务**（内网、同机、有浏览器） | **A. 授权码 + 用户 token** | 是（或直接共享 Redis） | 需要知道"是谁"，要按人审计。内网可用 `http://` + 严格 IP 白名单 |
| **文档系统**（公开/半公开站点） | **A. 授权码 + 用户 token**，文档本身走"登录后跳 SSO" | 是 | 有浏览器、有用户，天然适合授权码。**不要**用 client_credentials（会被所有人共享，等于无鉴权） |
| **MCP 服务**（M2M、无浏览器、需长期凭证） | **B. `client_credentials` + 服务身份**，或 **C. 代理用户 token** | 是 | 无用户上下文，只能用 client_credentials。若要"以某用户身份操作"，必须由 DSH/IDE 侧持有用户 token 并传给 MCP（方案 C） |

### 2.3 方案 A：授权码模式（NAS 服务 / 文档系统）

```
用户浏览器 → 文档系统 /login → 302 到 OA 前端 sso 页 (client_id, redirect_uri, scope, state)
          → 用户在 OA 登录并授权 → 302 回 redirect_uri?code=xxx&state=yyy
文档系统后端 → POST /admin-api/system/oauth2/token
              Basic(clientId:secret) + grant_type=authorization_code&code&redirect_uri
          ← access_token / refresh_token / expires_in
文档系统后端 → 后续每个请求 POST /admin-api/system/oauth2/check-token 验证（或本地缓存）
```

要点：
- `authorize` 端点（`OAuth2OpenController.java:184-196`）**要求用户已登录**（`getLoginUserId()`），且 `approveOrDeny` 在 `:232-233` 校验 `redirect_uri` 必须在白名单里。
- 授权码 `code` 有一次性消费（`OAuth2GrantServiceImpl.java:53` `consumeAuthorizationCode`）。

### 2.4 方案 B：client_credentials（MCP 服务）

```bash
# 1. 拿服务 token（缓存，不要每请求换）
curl -s -X POST -u 'foray-mcp:<secret>' \
  -d 'grant_type=client_credentials' -d 'scope=foray.mcp' \
  http://foray-server:48080/admin-api/system/oauth2/token

# 2. 验票（一般不需要——自己刚拿的 token 自己知道）
curl -s -X POST -u 'foray-mcp:<secret>' \
  -d "token=$ACCESS_TOKEN" \
  http://foray-server:48080/admin-api/system/oauth2/check-token
```

- 注意：MCP **自己持有 client_secret 时，check-token 对它没有意义**（它已经证明了自己）。check-token 的真实用途是"**第三方应用验证别人递来的 token**"。
- 若 MCP 只想确认 token 是谁的，直接解析响应里的 `user_id` 即可。`user_id=0` → 服务身份；`user_id>0` → 某员工。
- MCP 拿服务 token 后**不能**直接调 OA 业务 API（403，见 §4.2）。若 MCP 需要操作 OA 数据，必须走方案 C 或由 OA 侧提供专门的 `/open-api` 接口（当前不存在）。

### 2.5 方案 C：MCP 代理用户 token（推荐用于"以员工身份操作"）

DSH / IDE 侧已经有用户 token，直接透传给 MCP：

```
DSH → MCP:  Authorization: Bearer <user access token>
MCP → OA:   POST check-token  Basic(clientId:secret) + token=<user token>
          ← user_id = 某个员工 → 以此身份操作
```

优点：不引入服务身份、审计落到人。
缺点：MCP 必须持有自己的 client_secret 才能调 check-token；**或者** MCP 直接拿 token 打 OA API（省掉 check-token）。

### 2.6 性能与可用性：要不要每请求回源？

**现状**：`check-token` 每调用一次 = 1 次 client 缓存查（Redis `oauth_client`，miss 回源 MySQL）+ 1 次 token 查（Redis `oauth2_access_token:*`，miss 回源 MySQL）。都是单机 Redis，内网延迟 <1ms。**单机量级下每请求回源不是瓶颈。**

**真实风险不在性能，在可用性**：

- Redis 挂 → 回源 MySQL，还能用（只是慢）
- MySQL 挂 → 全部 500
- `foray-server` 挂 → **周边应用全部无法验票**。若周边应用把 `check-token` 当"每个请求的登录检查"，OA 一挂，NAS/文档/MCP **一起 500 或一起 401**

**推荐缓存策略**（周边应用侧）：

1. **本地缓存 token → 验票结果**，TTL 取 `min(exp - now, 60s)`。
2. **收到 `code=401` 立刻清缓存**（撤销要能生效）。
3. **OA 不可达时（连接失败/超时）降级**：
   - 安全的做法：**fail-closed**（拒绝），但给运维告警。
   - 可用性优先：在本地缓存仍有效期内继续放行，缓存过期即拒绝。**不要**设计成"OA 挂了就放行所有人"。
4. **不要**在网关/nginx 层做 token 校验缓存（nginx 无法安全解析 yudao 的 `code` 语义且 Basic 头需要转发）。

### 2.7 端到端调用样例（周边应用侧，伪代码）

```python
def verify(token: str) -> dict | None:
    now = time.time()
    hit = cache.get(token)
    if hit and hit["exp"] > now:
        return hit
    try:
        r = requests.post(
            f"{OA}/admin-api/system/oauth2/check-token",
            auth=(CLIENT_ID, CLIENT_SECRET),
            data={"token": token},
            timeout=(1.0, 2.0),
        )
    except requests.RequestException:
        return fail_open_within_grace(cache.get(token))   # 见上文降级策略
    body = r.json()
    if r.status_code != 200 or body.get("code") != 0:      # ⚠️ 必须判断 code
        cache.pop(token, None)
        return None
    data = body["data"]
    ttl = min(data["exp"] - now, 60)
    if ttl > 0:
        cache[token] = {"user_id": data["user_id"], "scopes": data["scopes"], "exp": data["exp"]}
    return data
```

---

## 3. 安全审计

### 3.1 客户端密钥强度

- **生成**：无。`OAuth2ClientSaveReqVO.secret` 只有 `@NotNull`（`yudao-module-system/yudao-module-system-server/src/main/java/cn/iocoder/yudao/module/system/controller/admin/oauth2/vo/client/OAuth2ClientSaveReqVO.java:25-26`），**没有长度/复杂度校验，也没有随机生成入口**。全部靠人在前端手填。
- **存储**：明文 MD5 无（也不哈希）——`system_oauth2_client.secret` 是明文 `varchar`。
- **比较**：`OAuth2ClientServiceImpl.java:133` 用 `ObjectUtil.notEqual`，**非常量时间比较**，理论上有时序侧信道（内网可忽略）。
- **现状实测**：库里 `default` 的 secret 是 **`admin123`**，`test` 是 `test2`，两个 SSO demo 是 `test`。所幸四条记录 `status=0`（已禁用），当前不可用；但**一旦有人把 `default` 打开，就是公网可猜的 `admin:admin123` 级凭据**。
- **建议**：新 client 的 secret 一律用 `openssl rand -base64 32` 生成，并写进后续需求（给 client 表单加"随机生成"+"强度校验"）。

### 3.2 重定向 URI 白名单

- `OAuth2ClientServiceImpl.java:144-148`：**严格全等匹配**（`CollUtil.contains`），注释明确写了参考 RFC 9700 §4.1.3。
- 白名单内容本身由 `OAuth2ClientSaveReqVO.redirectUris` 的 `@URL` 校验格式，但**没有禁止 `http://`、没有禁止通配、没有禁止 `localhost`**。
- 开放重定向风险：**低**。全等匹配堵住了 `evil.com` 前缀/后缀拼接。剩余风险是**配置错误**（把 `https://doc.example.com/*` 之外的宽 URL 填进去）。
- ⚠️ 但 `authorize` 分支的 `POST /system/oauth2/authorize` 是**用户已登录 + 前端传 redirect_uri**，校验在 `:232-233` 是同一函数，可靠。

### 3.3 `/check-token` 用 Basic 传 secret

- Secret 在每个请求里以 `Authorization: Basic ...` 出现 → **明文 HTTP 下相当于每个请求都泄露一次**。
- 还有回退分支（§1.3）：`client_id/client_secret` 可以放 query，**会进 nginx/access log**。
- 当前 nginx 已不存在，`foray-server` 未映射宿主机端口，暂未暴露。**但一旦 nginx 回来并以 `http://` 对外**，需要：
  - nginx 层强制 HTTPS（或至少限制 `allow <内网网段>; deny all;`）
  - `proxy_hide_header` / 关闭 access log 里的 Authorization（nginx 默认不记 Authorization，但要确认 `$request_uri` 不含 query 凭据）

### 3.4 scope 是否真正生效

**结论：基本是摆设。**

- 全仓 `@ss.hasScope(...)` **只出现在 2 处**：`OAuth2UserController.java:53`（`user.read`）、`:73`（`user.write`），对应 `/admin-api/system/oauth2/user/get` 和 `/update` 两个接口。
- 其余所有 `@PreAuthorize` 都是 `@ss.hasPermission(...)`（RBAC 菜单权限），**与 token 的 scopes 完全无关**。
- `hasAnyScopes` 实现（`yudao-framework/yudao-spring-boot-starter-security/src/main/java/cn/iocoder/yudao/framework/security/core/service/SecurityFrameworkServiceImpl.java:102-119`）读的是 `LoginUser.scopes`——只来自 token 的 scopes 字段。

**实测**：`TEST-foray-mcp` 的 token scope 只有 `foray.mcp`，调 `/admin-api/system/user/page` 返回 **403**（因为没有该用户的 RBAC 权限，而不是因为 scope）。

**含义**：scope **不能**用来做"周边应用只能读、不能写"这种最小权限。要限制，只能靠：
- 给周边应用发**专用用户**（低权限角色），或
- 走方案 B（`user_id=0`）调不到业务 API，天然受限，或
- OA 侧新增 `/open-api` 前缀 + `@ss.hasScope` 的专门开放接口（属于新需求）

### 3.5 token 泄露后的撤销能力

| 路径 | 能力 | 说明 |
|---|---|---|
| `DELETE /admin-api/system/oauth2/token?token=xx`（`OAuth2OpenController.java:146-159`） | client **自己**撤销自己的 token | 校验 Basic 且 `revokeToken` 会比对 clientId（`OAuth2GrantServiceImpl.java:91-97`）。实测 `code=0, data=true`，撤销后 check-token 立即 401 ✅ |
| `DELETE /admin-api/system/oauth2-token/delete?accessToken=xx`（`OAuth2TokenController.java:44-48`） | 管理员强踢 | 需 `system:oauth2-token:delete` 权限，走 `authService.logout` |
| `DELETE /admin-api/system/oauth2-client/delete?id=xx` | 删除整个 client | 删除后 `oauth_client` 缓存全清，token 仍存在但 check-token 会因 client 不存在而 400 |
| 禁用 client（`status=0`） | 阻断新签发 + check-token | `validOAuthClientFromCache` 先查 client 状态 |
| 改密码 / 退出登录 | 会清该用户全部 token（`OAuth2TokenServiceImpl.removeAccessToken(userId, userType)`） | |

**不足**：
- 没有标准 `/revoke`（RFC 7009）端点，没有 `token_type_hint`。
- 没有"按 client 批量踢人"的管理端操作（只能删 client）。
- **关键**：**撤销只对 check-token 生效，对"直接拿 token 打 OA API"同样生效**（因为走同一个 `checkAccessToken`）——这点是好的。

### 3.6 其他发现（对抗性视角）

1. **token 可枚举**：`访问令牌不存在` vs `访问令牌已过期` 两条 msg 不同。虽然 uuid 随机性够高，不足以爆破，但会让攻击者区分"随机无效"与"曾有效"，便于判断泄露是否仍在有效期内。建议统一为 `访问令牌无效`。
2. **`check-token` 响应回吐 `access_token` 原文**：若周边应用把响应体打日志/回传前端，等于二次泄露。
3. **任何 client 能验任何 token**（§1.5 第 3 点）。若某周边应用被攻破，攻击者能用一个自己的 client 去验出他人 token 的 userId/scopes——但**拿不到 OA 数据**（除非该 client 也能直接调 OA）。危险性中等。
4. **refresh token 当 access token 用**（§1.6）：`OAuth2TokenServiceImpl.java:110-118` 让 refresh_token 也能过 `Authorization: Bearer`。实测用 refresh token 调 `/system/user/get?id=1` 得到 **403**（不是 401），说明它**通过了认证**，只是没权限。这意味着：**refresh token 的有效期（默认 30 天）实际上成了"访问凭证有效期"**，撤销 access token 时也会连带删除（`:148-154`），但**只是撤销 access token 时**。
5. **`user_type` 硬编码为 2**（`OAuth2OpenConvert.java:39`）：即便 token 属于 MEMBER(1)，check-token 也报 ADMIN。周边应用不能信任此字段做用户类型判断。
6. **forged `login-user` 头**（重要，见 §3.7）：`TokenAuthenticationFilter.java:49` 先读 `login-user` 头（URL 编码的 LoginUser JSON），**完全不校验签名**。容器内实测用 `login-user: %7B%22id%22%3A1...%7D` 直接以 **admin** 身份调 `/admin-api/system/user/get?id=1` 成功返回数据。这个头**不受 token 撤销影响**，check-token 对它完全无效。

### 3.7 最大的安全隐患

**这套接入方式最大的隐患不是 check-token 本身，而是"验票 ≠ 鉴权边界"：周边应用和 OA 在同一个信任域内，谁拿到 token（甚至只要能在网络层伪造 `login-user` 头），就可以绕过周边应用、直接以该身份打 OA 全部接口。**

具体三条链路：
1. **token 直连绕过**：哪怕周边应用老老实实调 check-token 拒绝了某人，只要这个人手里有 token（例如从浏览器 DevTools、从 NAS 服务日志、从 MCP 配置里拿到），就能跳过周边应用，直接 `curl -H "Authorization: Bearer <token>" http://foray-server:48080/admin-api/...`。周边应用的"验票"是**协作式**的，不是安全边界。
2. **`login-user` 头无签名**：任何能触达 `foray-server:48080` 的进程都能伪造任意用户。实测以 admin 成功读取用户详情。
3. **scope 无效**：即使签了一个"只读"client，token 的实际能力也只受签发用户的 RBAC 限制，不受 scope 限制。

**缓解**（按优先级）：

| # | 措施 | 说明 |
|---|---|---|
| 1 | **网络隔离**：OA 的 48080 只允许 nginx / 指定白名单访问 | 当前 `foray-server` 未映射宿主机端口，这层暂时存在；nginx 恢复后必须配 `allow <nginx_ip>; deny all;`，或用 docker network 只让 nginx 加入 |
| 2 | **`login-user` 头只在 `/rpc-api/**` 生效** | 参考 `DataPermissionRpcWebFilter` 的做法（`yudao-framework/yudao-spring-boot-starter-biz-data-permission/src/main/java/cn/iocoder/yudao/framework/datapermission/core/rpc/DataPermissionRpcWebFilter.java:30-35`），把 `buildLoginUserByHeader` 限制到 RPC 路径。**属于代码改动，不在本次只读范围** |
| 3 | **周边应用用专用低权限账号**签发 token | 不用 admin 的 token；用只含所需菜单权限的角色账号 |
| 4 | **缩短 access_token 有效期** | 见 §4.1，建议 900s（15 分钟），配合刷新 |
| 5 | **统一失败 msg**、不回吐 `access_token` | 均属代码改动 |
| 6 | **周边应用本地缓存 + 严格 code==0 判断** | 见 §2.7 |

---

## 4. 落地步骤与验证

### 4.1 注册 client 的字段建议值

| 字段 | 建议值 | 注意点 |
|---|---|---|
| `client_id` | 小写短横线，如 `foray-mcp` / `foray-docs` / `foray-nas` | 唯一，会进日志 |
| `secret` | `openssl rand -base64 32` | 系统**不做**强度校验，必须人工保证；不要用 `admin123`/`test` 这类 |
| `name` / `logo` | 中文名 / 任一可访问 `https` 图片 URL | `logo` 有 `@URL` 校验，必填 |
| `status` | `0`（开启） | 枚举 `CommonStatusEnum.ENABLE=0`；**0 是开启，1 是禁用**，别填反 |
| `access_token_validity_seconds` | MCP/NAS：`1800`；文档系统：`900` | 默认 1800 |
| `refresh_token_validity_seconds` | `43200`（12h）～`2592000`（30d） | ⚠️ 因 §3.6 第 4 点，refresh token 可当 access token，这个值实际决定了长期凭证寿命 |
| `redirect_uris` | 精确全等，如 `https://doc.example.com/oauth/callback` | 支持 `http://`（无强校验），但生产用 `https` |
| `authorized_grant_types` | MCP：`["client_credentials"]`；NAS/文档：`["authorization_code","refresh_token"]` | **不要**给 `password`，除非确需 |
| `scopes` | 自定义命名空间，如 `["foray.mcp"]` | 想清楚：§3.4 说了 scope 基本不生效；但**填了才有区分度**，将来接 `/open-api` 时靠它控权 |
| `auto_approve_scopes` | 同 scopes（授权码模式免二次确认） | 仅影响体验 |
| `authorities` / `resource_ids` | `[]` | 当前未使用 |

### 4.2 周边应用侧

1. 读环境变量 `OA_BASE=http://foray-server:48080`、`CLIENT_ID`、`CLIENT_SECRET`。
2. 验票函数**必须**判断 `HTTP 200 && body.code == 0`（见 §2.7）。
3. 本地缓存 TTL = `min(exp - now, 60)`，收到 401 立即失效。
4. 所有日志**屏蔽** `token`、`Authorization`、`client_secret`。
5. 如需"以用户身份"操作：走授权码，不要用 `client_credentials`。

### 4.3 nginx 层

当前 **nginx 容器不存在**（`foray-nginx` 已下线），`foray-server` 未映射端口。若恢复 nginx：

```nginx
location /admin-api/system/oauth2/ {
    # 只允许周边应用网段；OA 前端也需要，按需放行
    allow 172.20.0.0/16;   # 与 foray-oa_foray 网络同段
    deny all;
    proxy_set_header Authorization $http_authorization;
    client_max_body_size 64k;
    proxy_pass http://foray-server:48080;
}
```

必做：
- 对外（18080）**只**给 OA 前端 `/admin-api/system/oauth2/token` 和业务 API，**不要**把 `check-token` 暴露到公网。
- 对 `check-token` 限流（如 `limit_req zone=oauth burst=10`），它是 Basic 认证 + 无验证码的爆破面。

### 4.4 端到端验证方法（已执行，可复现）

> 以下命令在 NAS 上执行。因 `foray-server` 未映射端口，只能进容器做内网探针。

**0. 建 TEST client**（直接落库，避免走登录；生产应走管理端 UI）

```bash
ssh RyanZ@RyanNAS "docker exec foray-mysql sh -c 'mysql -uroot -p\"\$MYSQL_ROOT_PASSWORD\" foray_oa -e \"
INSERT INTO system_oauth2_client
 (client_id,secret,name,logo,description,status,access_token_validity_seconds,refresh_token_validity_seconds,
  redirect_uris,authorized_grant_types,scopes,auto_approve_scopes,authorities,resource_ids,
  additional_information,creator,create_time,updater,update_time,deleted)
VALUES (\\\"TEST-foray-mcp\\\",\\\"TEST-secret-4f8a2c\\\",\\\"TEST foray mcp\\\",\\\"https://example.com/logo.png\\\",\\\"TEST ONLY\\\",
  0,1800,43200,JSON_ARRAY(\\\"https://example.com/cb\\\"),
  JSON_ARRAY(\\\"client_credentials\\\",\\\"authorization_code\\\",\\\"refresh_token\\\"),JSON_ARRAY(\\\"foray.mcp\\\"),
  JSON_ARRAY(),JSON_ARRAY(),JSON_ARRAY(),NULL,\\\"1\\\",NOW(),\\\"1\\\",NOW(),0);\"'"
```

**1. 拿 client_credentials token**

```bash
ssh RyanZ@RyanNAS "docker exec foray-server sh -c '
B=\$(printf %s \"TEST-foray-mcp:TEST-secret-4f8a2c\" | base64 | tr -d \"\n\")
wget -q -O - --post-data=\"grant_type=client_credentials&scope=foray.mcp\" \
  --header=\"Authorization: Basic \$B\" --header=\"Content-Type: application/x-www-form-urlencoded\" \
  http://127.0.0.1:48080/admin-api/system/oauth2/token; echo'"
```

→ 实测：`{"code":0,...,"access_token":"803455...","refresh_token":"1e2ffd...","expires_in":1799}`

**2. 验票成功**

```bash
ssh RyanZ@RyanNAS "docker exec foray-server sh -c '
B=\$(printf %s \"TEST-foray-mcp:TEST-secret-4f8a2c\" | base64 | tr -d \"\n\")
wget -q -O - --post-data=token=803455ffe3c84a83a77a5a1c58c3c8c5 \
  --header=\"Authorization: Basic \$B\" http://127.0.0.1:48080/admin-api/system/oauth2/check-token; echo'"
```

→ 实测：`{"code":0,"data":{"scopes":["foray.mcp"],"exp":1796196262,"user_id":0,"user_type":2,"tenant_id":null,"client_id":"TEST-foray-mcp","access_token":"803455..."}}`

**3. 负例**（三种）

| 用例 | 实测结果 |
|---|---|
| 错 token | `{"code":401,"msg":"访问令牌不存在"}` |
| 错 secret | `{"code":1002020006,"msg":"无效 client_secret: {}"}` |
| 无 Basic | `{"code":400,"msg":"client_id 或 client_secret 未正确传递"}` |
| 错路径 `/oauth2/check-token` | `{"code":401,"msg":"账号未登录"}` |
| GET 方法 | `{"code":401,"msg":"账号未登录"}` |

**4. 撤销**

```bash
ssh RyanZ@RyanNAS "docker exec foray-server sh -c '
B=\$(printf %s \"TEST-foray-mcp:TEST-secret-4f8a2c\" | base64 | tr -d \"\n\")
wget -q -O - --method=DELETE --header=\"Authorization: Basic \$B\" \
  \"http://127.0.0.1:48080/admin-api/system/oauth2/token?token=803455ffe3c84a83a77a5a1c58c3c8c5\"; echo'"
```

→ 实测：`{"code":0,"data":true}`；之后 check-token 返回 `{"code":401,"msg":"访问令牌不存在"}`

**5. 清理（必做）**

```bash
ssh RyanZ@RyanNAS "docker exec foray-mysql sh -c 'mysql -uroot -p\"\$MYSQL_ROOT_PASSWORD\" foray_oa -e \"
DELETE FROM system_oauth2_access_token  WHERE client_id LIKE \\\"TEST-%\\\";
DELETE FROM system_oauth2_refresh_token WHERE client_id LIKE \\\"TEST-%\\\";
DELETE FROM system_oauth2_client        WHERE client_id LIKE \\\"TEST-%\\\";
SELECT COUNT(*) FROM system_oauth2_client WHERE client_id LIKE \\\"TEST-%\\\";\"'"
```

→ 本次已执行，`leftover_tokens = 0`，`system_oauth2_client` 中无 `TEST-%` 记录。

> ⚠️ 注意：client 有 Redis 缓存 `oauth_client:<clientId>`。**本轮实测时 Redis 里没有该 key**（直接落库未经读路径），但若生产走管理端创建/修改，`updateOAuth2Client` / `deleteOAuth2Client` 会 `CacheEvict(allEntries)`（`OAuth2ClientServiceImpl.java:52-53`、`:66-67`）。**直接改库时必须手动清 Redis `oauth_client*`**，否则最长 1 小时后才生效（`spring.cache.redis.time-to-live: 1h`，`foray-server/src/main/resources/application.yaml`）。

---

## 5. 风险与未解问题

### 5.1 已确认风险（按严重度）

| 级别 | 风险 | 证据 | 缓解 |
|---|---|---|---|
| **高** | `login-user` 头无签名，可伪造任意用户（实测以 admin 读取成功） | `TokenAuthenticationFilter.java:132-158`；实测 §3.6 | 加到 `/rpc-api` 限定；网络隔离 |
| **高** | 验票不是安全边界：有 token 即可绕开周边应用直打 OA | §3.7 | 网络隔离 + 低权限专用账号 |
| 中 | 现网 `default` client 的 secret = `admin123`，4 个 client 明文弱密钥 | `system_oauth2_client` 只读查询 | 确认 `status=0` 保持禁用；上线前删除 |
| 中 | scope 不生效，最小权限做不到 | 全仓仅 2 处 `hasScope` | 专用低权限账号；新增 `/open-api` |
| 中 | refresh token 可当 access token（实测通过认证，403 而非 401） | `OAuth2TokenServiceImpl.java:110-118` | 缩短 refresh 有效期 |
| 中 | 失败响应恒 HTTP 200 + `code` 语义，周边应用易误判成功 | §1.5 实测 | 接入方强制 `code==0` |
| 低 | token 可枚举（不存在 vs 已过期 msg 不同） | `OAuth2TokenServiceImpl.java:131`、`:134` | 统一 msg |
| 低 | `check-token` 回吐 `access_token`；`user_type` 硬编码 2 | `OAuth2OpenConvert.java:36-40` | 接入方忽略该字段、不打日志 |
| 低 | Basic 可回退到 query 传 secret，易进日志 | `HttpUtils.java:206-209` | 接入方只用 Header |
| 低 | secret 非常量时间比较 | `OAuth2ClientServiceImpl.java:133` | 内网可接受 |
| — | 无标准 `/revoke`（RFC 7009） | 只有 `DELETE /token` | 用现有接口 |

### 5.2 未解问题

1. **OA 前端 `sso.vue` 当前的授权码回调地址**：现有 client 里 `yudao-sso-demo-by-code` 的 redirect 是 `http://127.0.0.1:18080/callback.html`，说明基座 SSO 页还在。Foray 的前端（如 `foray-console`）是否已部署、回调页在哪，**未确认**。这直接决定方案 A 能否落地。
2. **周边应用"以用户身份操作 OA 数据"的接口契约**：当前没有任何 `/open-api` 接口，MCP 代理用户 token 后能调什么？是否要新增受 scope 保护的数据接口？**属于新需求**，本文档不做设计。
3. **nginx 恢复后的暴露面**：当前 `foray-nginx` 不存在，无法验证 18080 的实际路由与鉴权。恢复时需要重测 `check-token` 是否被误暴露到公网。
4. **Redis `oauth_client` 缓存的清理时序**：直接改库不会触发 `CacheEvict`。需要确认是否存在独立的缓存清理任务/脚本。
5. **`tenant_id` 在 client_credentials 下返回 null/0**：周边应用不要依赖该字段。`yudao.tenant.enable=false` 下其它路径的 tenantId 行为未全部验证。
6. **`OAuth2OpenControllerTest`**：`yudao-module-system/yudao-module-system-server/src/test/java/cn/iocoder/yudao/module/system/controller/admin/oauth2/OAuth2OpenControllerTest.java` 现有用例是否覆盖了 client_credentials 的 `user_id=0` 语义，未阅读（只读调研未跑测试）。