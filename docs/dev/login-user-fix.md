# login-user 请求头鉴权绕过 —— 问题、修复与残余风险

> 分支：`feature/foray-backend`　状态：已修复并部署验证（NAS 测试环境）
> 涉及文件：`foray-server`（新增过滤器 + 配置类 + 单测）、`yudao-spring-boot-starter-security`（仅注释）

## 一、问题

yudao 基座的 `TokenAuthenticationFilter#doFilterInternal` 第一条分支是：

```java
// 情况一，基于 header[login-user] 获得用户，例如说来自 Gateway 或者其它服务透传
LoginUser loginUser = buildLoginUserByHeader(request);
```

`buildLoginUserByHeader` 对该头只做 `URLDecoder.decode` + `JsonUtils.parseObject(..., LoginUser.class)`，
**没有任何签名或来源校验**。这是为 Spring Cloud 网关透传准备的：网关先校验 JWT，再把 `LoginUser` 序列化后透传给下游。

Foray 是**单体部署**（`foray-server:48080`，`spring.cloud.nacos.discovery.enabled=false`，前面没有网关），
于是任何外部请求只要自带该头，就直接获得对应身份：

```bash
# 修复前，带上下面这个头即可拿到 admin(id=1) 的数据
wget -q -O - --header="login-user: %7B%22id%22%3A1%2C%22userType%22%3A2%7D" \
  "http://127.0.0.1:48080/admin-api/system/user/get?id=1"
# => {"code":0, ... "username":"admin", "mobile":"..."}
```

危害：任意未登录请求可冒充任意用户（含管理员），读取/修改业务数据。

## 二、为什么不能简单地全局剥掉这个头

`/rpc-api/**` 上的同名头是**合法的进程内 RPC 约定**：

- 生产方：`LoginUserRequestInterceptor`（feign `RequestInterceptor`），把当前 `LoginUser` JSON + URLEncode 写进 `login-user`；
  另有 `DataPermissionRequestInterceptor` 写 `data-permission-enable`。
- 消费方：`TokenAuthenticationFilter`（恢复登录态）、`DataPermissionRpcWebFilter`（按 `data-permission-enable` 关闭数据权限）、
  各 `*ApiImpl` 里依赖 `SecurityContext` 的数据权限/操作日志 `creator/updater`。
- 单体里的 RPC 仍然**走 HTTP**：`*-api` 模块里的 `@FeignClient(name = "system-server")` 等接口，服务发现关闭后由 feign 直连
  打到本进程的 `/rpc-api/**`。部署包 `BOOT-INF/lib` 里确实存在 `feign-core-13.6.1.jar`（feign 没有被真正排除干净）。

若粗暴地把所有路径上的该头都剥掉，一旦生产构建里 feign 自调用真的生效，RPC 侧的"调用者身份"会全部丢失（数据权限、操作日志受影响），
属于不可接受的回归风险。因此选择**按路径划定可信边界**：只信任 `/rpc-api/**`，其余一切路径剥离。

## 三、修复方案

新增 `ExternalLoginUserHeaderStripFilter`（`foray-server/src/main/java/cn/iocoder/yudao/server/security/filter/`）：

1. **顺序** `ORDER = Integer.MIN_VALUE + 10`：早于 Spring Security（-100）与其内部的 `TokenAuthenticationFilter`（-99），
   保证伪造头在被读取之前就已消失；晚于 CORS（`Integer.MIN_VALUE`）与 TRACE，不影响跨域预检与链路追踪。
2. **可信边界判定** `shouldTrust()`：`requestURI` 去掉 `contextPath` 后，严格前缀匹配 `/rpc-api` 与 `/rpc-api/`；
   `/rpc-api-fake/**`、`/admin-api/rpc-api/**` 之类相似路径**不算**可信，同样剥头。
3. **剥离方式**：用 `HttpServletRequestWrapper` 同时覆盖 `getHeader` / `getHeaders` / `getHeaderNames` / `getIntHeader`
   （头名大小写不敏感比较），不依赖容器的 `allowHeaderFilter` 之类行为；原始请求对象不被修改。
4. **剥离范围**：`login-user` 与 `data-permission-enable` 两个"RPC 专用头"。
   后者框架自带的 `DataPermissionRpcWebFilter` 已限定只在 `/rpc-api` 生效，这里再剥一层是纵深防御，避免将来有人改窄判断。
5. **开关**：`foray.security.login-user-strip.enable`（默认 `true`）与 `foray.security.login-user-strip.trust-rpc-headers`（默认 `true`）。
   后者置为 `false` 即"全路径剥离"（见回滚小节）。
6. 命中剥离时打一条 info 日志：`[doFilterInternal][URI(...) 来自外部请求，已剥离伪造的请求头 [login-user]]`，便于安全运营发现探测行为。
7. `TokenAuthenticationFilter.buildLoginUserByHeader` 仅补充"只在可信边界内使用"的注释，**行为未改**。

## 四、验证证据（NAS 测试环境，foray-server 容器内执行）

| 用例 | 命令要点 | 修复前 | 修复后 |
| --- | --- | --- | --- |
| 伪造 `login-user`(userType=2) → `/admin-api/system/user/get?id=1` | `wget --header="login-user: %7B%22id%22%3A1%2C%22userType%22%3A2%7D"` | `{"code":0,..."username":"admin",...}` | `{"code":401,"msg":"账号未登录","data":null}` |
| 伪造 `login-user`(userType=1) → `/admin-api/system/user/page` | 同上 | — | `401 账号未登录` |
| 大小写变体 `Login-User` → `/admin-api/infra/file/list` | — | — | `401 账号未登录` |
| 伪造 `login-user` → `/app-api/member/user/get` | — | — | `401 账号未登录` |
| 伪造 `data-permission-enable: false` → `/admin-api/system/user/page` | — | — | `401 账号未登录` |
| 无任何头 → `/admin-api/system/user/get` | — | `401` | `401`（行为不变） |
| 正常登录 `POST /admin-api/system/auth/login` | `--post-file` 提交 JSON | `code=0` + accessToken | `code=0` + accessToken |
| 三业务接口（`/admin-api/system/user/get`、`/admin-api/system/user/profile/get`、`/admin-api/infra/file-config/page`、`/admin-api/system/dict-data/list-all-simple`、`/admin-api/system/dept/list`） | `Authorization: Bearer <token>` + `tenant-id` | `code=0` | `code=0` |

单测（`ExternalLoginUserHeaderStripFilterTest`，JUnit5 + Mockito + Spring `MockHttpServletRequest`，14 个用例全绿）覆盖：
外部请求（admin-api / app-api / 大小写 / 相似前缀）剥头、`/rpc-api` 放行、开关关闭后全剥、无头与正常 token 请求不受影响、
常量（`/rpc-api` 与 `RpcConstants.RPC_API_PREFIX`、`ORDER` 早于 -100）一致性。

回归期间日志中可见 5 条剥离记录，与 5 次伪造请求一一对应。

## 五、同类"信任外部请求头"排查结论

| 头 | 生产者/消费者 | 结论 |
| --- | --- | --- |
| `login-user` | `LoginUserRequestInterceptor` → `TokenAuthenticationFilter` | **本次修复**：非 `/rpc-api` 一律剥离 |
| `data-permission-enable` | `DataPermissionRequestInterceptor` → `DataPermissionRpcWebFilter`（已限定 `/rpc-api`） | **一并剥离**（纵深防御） |
| `tenant-id` / `visit-tenant-id` | 前端正常携带，租户上下文过滤器**按用户态/客户端校验** | 不剥离（外部携带未授权租户会被租户过滤器拦截） |
| `terminal` | 仅用于展示/统计（`WebFrameworkUtils.getTerminal`） | 无提权价值，不处理 |
| `authorization`（token） | `TokenAuthenticationFilter` 走 Redis 校验真实 token | 合法入口，不处理 |
| `user-type` | 不存在该头；用户类型由 URL 前缀 `/admin-api`、`/app-api` 推导（`WebFrameworkUtils.getLoginUserType`） | 无风险 |
| `tag`（环境标签） | `EnvWebFilter` 写入 `EnvContextHolder`，仅影响 `EnvLoadBalancerClient`/`EnvRequestInterceptor` 的服务实例筛选；`yudao.env.tag` 未配置，单体无网关 | 无直接提权，**记为后续观察项**（见第六节） |
| mock token | `SecurityProperties.mockEnable`：`application-nas.yaml` 取 `${FORAY_SECURITY_MOCK_ENABLE:false}`，部署 env 为 `false` | NAS 已关闭；**本地 profile（`application-local.yaml`）为 `true`**，属 yudao 原始配置，仅限本机开发，不建议在共享环境启动 `local` profile |
| `app-id`/`sign`/`nonce`/`timestamp` | `ApiSignatureAspect` 校验签名 | 有签名校验，不处理 |
| feign 的头（`feign.*`） | 仅 feign 客户端使用 | 无服务端消费，不处理 |

## 六、残余风险与后续对策

1. **`/rpc-api/**` 本身没有额外鉴权（重要）**。本次选择"按路径放行"，因此：
   - 在本部署（feign 自调用未生效）下实测 `/rpc-api/...` 实际不可达（404）；
   - 但**一旦 feign 自调用恢复**（例如未来去掉 exclusion、引入服务发现或指向本进程的 client url），
     `/rpc-api/**` 就会可达，而此时攻击者可直接请求该前缀并自带 `login-user` 伪造身份——与本次修复前的漏洞等价。
   对策（按优先级，均未在本次实施）：
   1. 由容器/nginx 层只允许本机或集群网段访问 `/rpc-api/**`（网络边界）；
   2. 在 `ExternalLoginUserHeaderStripFilter#shouldTrust` 中增加来源校验（`127.0.0.1`/内网网段）；
   3. 给 RPC 调用加 API 签名（`app-id` + `sign` + `nonce`），无签名时不允许 RPC 头生效。
   另外：单体下 RPC 若真要走 HTTP，需要给每个 `@FeignClient` 显式配置
   `spring.cloud.openfeign.client.config.<name>.url = http://127.0.0.1:48080`；在那之前不建议再做其它调整。
2. **`BOOT-INF/lib` 里仍有 feign jar**：`foray-server/pom.xml` 只排除了 `starter-rpc` 传递来的 `spring-cloud-starter-openfeign`，
   各 `*-api` 模块又直接声明了它。本次未改动依赖（避免引入启动期 bean 变化），建议后续统一收敛 exclude，并在收敛后把
   `/rpc-api` 改为网络层白名单。
3. **`tag` 头**：若将来引入多环境/多实例路由，外部可伪造 `tag` 影响 feign 的实例选择，届时需并入本过滤器的剥离列表。
4. **`local` profile 的 mock 登录**：`yudao.security.mock-enable=true` 时，带 mock secret 前缀的 token 可伪造登录，
   仅限本机；共享环境只用 `nas`/`prod` profile（已默认关闭）。

## 七、回滚方式

- 单点回滚（只关掉本次加固）：在配置文件加
  ```yaml
  foray:
    security:
      login-user-strip:
        enable: false
  ```
  （即恢复修复前行为，会重新暴露漏洞，仅用于紧急排障）
- 只放宽 RPC 侧（排查"RPC 身份丢失"类问题时先试这个）：`foray.security.login-user-strip.trust-rpc-headers: false`，
  让全路径都剥头。
- 发布级回滚：`/vol1/1000/foray-oa/app/` 下保留着修复前的 jar 备份
  `foray-server-v2.jar.bak-<时间戳>`，复制回 `foray-server-v2.jar` 后
  `cd /vol1/1000/foray-oa/compose && docker compose --env-file ../env/foray.env up -d --force-recreate server`。