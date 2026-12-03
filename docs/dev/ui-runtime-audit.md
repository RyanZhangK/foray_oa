# 前端联调就绪度审计

> 审计对象：`foray-ui`（Vue 3.5 + TS + Vite 5.4 + Element Plus），目标后端 `NAS http://192.168.15.163:18080`
> 审计方式：只读静态分析 + 真实构建 + 真实起 dev server 探测 + 真实 HTTP 打后端。**未修改任何 `src` 源码**。
> 审计时间：2026-12-03 21:06–21:13（Asia/Shanghai）

---

## 致命阻塞（必须先解决才能联调）

### 阻塞 1：`USE_MOCK = true` 让「登录失败」静默降级成演示态，真实后端永远不生效

**现象**：登录页随便填什么都"能进"，进去后概述/日程/采购全部是假数据；即便后端登录成功，失败分支同样被吞。

**根因链**：

1. `foray-ui/src/mock/index.ts:102` — `export const USE_MOCK = true`
2. `foray-ui/src/mock/mode.ts:10` — `const enabled = ref(USE_MOCK)`，模块级单例，初始值即 `true`
3. `foray-ui/src/views/login/LoginView.vue:47` —
   ```js
   if (mockMode.value || isBackendUnreachable(message) || !(error instanceof Error)) {
   ```
   **或**的第一个条件 `mockMode.value` 为 `true` 时**短路**，另外两个条件永远不被求值。

**所以「mockMode 初始为 true 时登录是否根本不发请求？」——答案是：请求会发，但仍然致命。**

- 请求**会发出**：`LoginView.vue:42` → `userStore.login()`（`stores/user.ts:71-81`）→ `api/auth.ts:46` `POST /system/auth/login`。
- 但登录失败时进入 `catch`，`mockMode.value === true` 立刻短路 → 走 `LoginView.vue:48-62`：写 `mock-access-token`（:49）、伪造 `roles: ['super_admin']`（:56）、弹「后端未连接，已进入演示数据。」（:60）、跳转（:61）。
- 即使后端登录**成功**（`LoginView.vue:42` 不抛），`userStore.login` 内部还会 `await fetchInfo()`（`stores/user.ts:77`）；`GET /system/auth/get-permission-info` 一旦出错同样抛出 → 依旧落进 `catch` → 依旧被 mock 分支吞掉。

**不解决的后果**：
- 密码错误、账号不存在、后端 500、permission-info 500 —— **全部显示成功并进入系统**，联调时完全无法定位真实错误。
- 进入系统后 `mockMode` 恒为 `true`，所有读 `mockMode` 的页面（考勤、采购、打卡）**永远走 mock 分支**。
- `disableMock`（`mode.ts:18-20`）在全仓库**零调用**，运行时无法关闭 mock（`grep -rn "disableMock" src/` 仅命中定义处）。

> **附带的第二致命点**：登录页预填账号是 `foray / admin123`（`LoginView.vue:24`），而 NAS 实测该账号**不存在**：
> ```
> $ curl -s -X POST http://192.168.15.163:18080/admin-api/system/auth/login \
>     -H 'Content-Type: application/json' -H 'tenant-id: 1' \
>     -d '{"username":"foray","password":"admin123"}'
> {"code":1002000000,"msg":"登录失败，账号密码不正确","data":null}      # HTTP 200
> ```
> 因阻塞 1，这个错误**根本不会显示给用户**。联调前必须先拿到 NAS 上真实的 `system_users` 账号（后端侧 seed 未在 `sql/` 中找到可用的明文口令）。

---

### 阻塞 2：所有业务页面无条件是 mock，「后端通了也显示假数据」

**现象**：即使在登录页旁路掉 mock，进系统后概述、日程仍 100% 假数据，采购页混排真假数据。

**根因（逐文件）**：

| 页面 | file:line | 性质 | 说明 |
|---|---|---|---|
| 概述 Overview | `views/overview/OverviewView.vue:36-42` (import), `:381`, `:482`, `:495-539`, `:549-550`, `:582`, `:622-623` | **无条件使用** | 整页无任何 API 调用，`const week = mockMyWeek`、`openSchedules = mockSchedules.filter(...)`、`announcements = mockAnnouncements`、审批数/金额取 `mockPendingApprovals` |
| 日程 Schedule | `views/schedule/ScheduleView.vue:17-18` (import), `:69-78` (`loadMock`), `:80` (`immediate: true`), `:137` (`[...mockSchedules]`) | **无条件使用** | **完全不读 `mockMode`**，也**从不调用** `api/schedule.ts:116 getSchedulesInRangeApi`；`:217` 还硬写「演示数据」 |
| 采购 Procurement | `views/procurement/ProcurementView.vue:36-37`, `:55`, `:86`, `:90`, `:132-148` | **半无条件** | 列表受 `mockMode` 控制，但 `:86` 昵称 `mockNickname(id)`、`:90` 审批轨迹 `mockApprovalTrails[id] ?? []` 恒为 mock；`:132-148` 里 `records = page.list?.length ? page.list : mock` —— **后端返回空列表时照样显示假数据**；`catch` 再回落 mock |
| 采购新建 | `views/procurement/ProcurementCreate.vue:23`, `:80`, `:221` | 无条件 | 季节默认值 `mockCurrentSeason`、昵称 `mockNickname` |
| 考勤 Attendance | `views/attendance/AttendanceView.vue:28-36`, `:45`, `:54-57`, `:112`, `:126-171`, `:235-264` | 兜底型（但被阻塞 1 变成无条件） | `:112 dutyRows = mockDutyRows` 无 API 替换；`:235-264` 模板直传 `mockTodayIso` / `mockLeaves`，**请假列表永远 mock**；`:126-148` / `:155-171` 逻辑本身正确（非 mock 时调 API，失败才回落） |
| 考勤打卡 | `views/attendance/AttendanceToday.vue:14`, `:30`, `:95` | 受 mockMode 控制 | `if (!mockMode.value) await punchApi(...)`，mock 时只弹提示不调接口 |
| 考勤侧栏 | `views/attendance/AttendanceSide.vue:14`, `:39` | 兜底 | `nickname || memberName(userId)` |
| 日程详情 | `views/schedule/ScheduleDetail.vue:14`, `:66` | 无条件 | `memberName` 恒取 mock 花名册 |
| 采购详情 | `views/procurement/ProcurementDetail.vue:19` | 仅类型 | `import type { ApprovalStep } from '@/mock'`，无运行时影响，但耦合在 mock 模块上 |

**不解决的后果**：
- 概述页、日程页是「假页面」，联调时看不到任何真实数据，也无法验证后端这两个模块（`/foray/schedule/*`）是否可用。
- 采购页在数据为空时**用假数据掩盖空态**，会让人误判后端接口正常。
- 昵称/审批轨迹/参与人来自 mock 花名册，真实用户 id（如 101、203）查不到就显示为空或错误人名。

---

### 阻塞 3：dev proxy 指向 `localhost:48080`，而该端口上跑着一个「假死后端」，返回 `HTTP 500 + 空 body`

**现象**：`npm run dev` 后所有 `/admin-api/*` 请求返回 `500` 且响应体为空，前端拿到 `msg = '请求失败（HTTP 500）。'`。

**证据**：

```
$ ss -lntp | grep 48080
LISTEN 0 100 *:48080 *:* users:(("java",pid=679428,fd=317))

$ ps -o pid,etime,cmd -p 679428
  PID  ELAPSED CMD
679428  2-02:38:27 java -Xmx768m -jar foray-server/target/foray-server-0.1.0-SNAPSHOT.jar --spring.profiles.active=local

$ curl -s -o /dev/null -w "%{http_code}\n" -m 3 http://localhost:48080/actuator/health
500
$ curl -s -o /dev/null -w "%{http_code}\n" -m 3 -X POST http://localhost:48080/admin-api/system/auth/login -d '{}'
500
$ curl -s -o /dev/null -w "http=%{http_code}\n" http://127.0.0.1:3100/admin-api/system/auth/get-permission-info
http=500   # 经 vite proxy 转发后同样 500，size=0
```

**重要更正**：任务线索 3 说「本机 48080 端口是空的」——**实测不成立**。端口在监听，进程是 12 月 1 日启动的 `foray-server`（已运行 2 天），只是处于**异常态**：所有请求返回 500 且 body 长度 0（连 `/actuator/health` 都 500）。此外该进程 `/proc/679428/cwd` → `/home/ryanz/Projects/foray_oa`，指向的是已被删除或改名的 jar（现存的是 `foray-server.jar`，不是 `foray-server-0.1.0-SNAPSHOT.jar`），`--spring.profiles.active=local` 大概率连不上 MySQL/Redis 或上下文启动失败。

**不解决的后果**：
- 前端永远拿不到真实数据；且因为是 **500 而非连接拒绝**，`LoginView.vue:71-73` 的 `isBackendUnreachable` 正则（`/Network Error|ECONNREFUSED|502|504|Failed to fetch|timeout|未连接/i`）**匹配不到**「请求失败（HTTP 500）」——本来「后端不可达就降级」的设计在这条路径上也失效了（只是因为阻塞 1，这一点被掩盖）。
- `vite.config.ts:34` 的 target 是 `http://localhost:48080`，而真实后端在 `192.168.15.163:18080`，**这本身就是需要改的配置**，不能靠本机重启后端绕过。

---

### 阻塞 4：`env.d.ts` 声明了未实现的变量，`VITE_USE_MOCK` 从未被任何代码读取

**现象**：以为改环境变量就能关 mock，实际改什么都没用。

**证据**：
- `foray-ui/env.d.ts:9-12` 只声明两个变量：
  ```ts
  readonly VITE_API_BASE_URL?: string
  readonly VITE_APP_TITLE?: string
  ```
  且都是 **optional**，所以 TypeScript 不会报「未配置」。
- 全仓库 `VITE_*` 实际使用点仅两处：
  - `src/api/request.ts:36` `const BASE_URL = import.meta.env.VITE_API_BASE_URL || '/admin-api'`（**没有 .env 文件 → 恒为 `undefined` → 恒回落 `/admin-api`**）
  - `src/router/index.ts:57` `import.meta.env.BASE_URL`（Vite 内建常量，非自定义变量，恒为 `/`）
- `VITE_APP_TITLE` 声明了但**零使用**。
- `views/login/LoginView.vue:6` 注释写着「`VITE_USE_MOCK=true` 时…」，但该变量**既未在 `env.d.ts` 声明、也无任何代码读取**，mock 开关实际由硬编码常量 `USE_MOCK`（`mock/index.ts:102`）控制。
- `foray-ui` 目录下 **不存在任何 `.env` / `.env.local` / `.env.[mode]` 文件**（`ls -a` 只有 `env.d.ts`）。

**不解决的后果**：所有"改配置就能联调"的期望落空；任何依赖环境变量的开关（API 地址、mock 开关）都不可配置，只能改源码。

---

## 需要改的配置

| 文件 | 当前值 | 应该改成 | 为什么 |
|---|---|---|---|
| `foray-ui/vite.config.ts:34` | `target: 'http://localhost:48080'` | `target: process.env.VITE_PROXY_TARGET \|\| 'http://192.168.15.163:18080'` | 本机 48080 上是异常进程（见阻塞 3）；真实后端在 NAS。用环境变量可同时支持「本机起后端」与「连 NAS」两种模式 |
| `foray-ui/vite.config.ts:33-37`（proxy 块） | 仅 `changeOrigin: true` | 追加 `rewrite` 无需（路径一致）；建议加 `configure` 打印代理错误 | 当前代理失败时浏览器只看到 500/502，看不到 ECONNREFUSED 根因 |
| 新建 `foray-ui/.env.development` | 不存在 | `VITE_API_BASE_URL=/admin-api`（走 proxy） | 显式化，避免 `undefined` 隐式回落；也便于将来直连 |
| 新建 `foray-ui/.env.development.local`（不入库） | 不存在 | 切 NAS/本机后端时覆盖 `VITE_PROXY_TARGET` | `.gitignore` 已含 `*.local` |
| `foray-ui/env.d.ts:9-12` | 声明 `VITE_API_BASE_URL?` / `VITE_APP_TITLE?` | 删掉无用的 `VITE_APP_TITLE`；补充 `readonly VITE_PROXY_TARGET?: string`；若确实要环境变量控制 mock，则声明 `readonly VITE_USE_MOCK?: string` | 声明的值和用到的值不一致，误导后来人 |
| `foray-ui/src/mock/index.ts:102` | `export const USE_MOCK = true` | `export const USE_MOCK = import.meta.env.VITE_USE_MOCK === 'true'`（默认 false） | 硬编码常量导致线上/联调无法关闭 mock |
| 后端 NAS 环境变量 | `yudao.tenant.enable: false`（`application.yaml:168-170`） | 保持 `false`；若将来开启，前端 `TENANT_ID` 必须改为动态 | 见下方「代码级问题 #5」 |
| NAS 侧账号 | `foray/admin123` 不存在 | 提供真实 `system_users` 账号，或修正 `LoginView.vue:24` 的预填值 | 否则登录必然失败，且被 mock 静默掩盖 |
| 部署路径 | `vite.config.ts` 无 `base`，dist 里是 `/assets/...` 绝对路径 | 若部署到子路径需设 `base: '/foray/'`，并同步 `public/fonts` 的引用（`src/styles/fonts.css:12` 硬写 `/fonts/*.woff2`） | 现状只能部署在根路径 |

---

## 代码级问题

| # | 文件:行号 | 问题 | 影响 |
|---|---|---|---|
| 1 | `src/views/login/LoginView.vue:47` | `mockMode.value \|\| ...` 使降级条件恒真，真实错误（密码错/500/后端异常）全被吞 | **致命**：联调时无法区分"后端挂了"和"密码错了"，日志与界面都不报错 |
| 2 | `src/mock/mode.ts:18-20` + 全仓库 | `disableMock()` 定义了但**零调用**；`enabled` 初始 `true` 且不可从外部关闭 | 运行时无法退出 mock 模式；若 `USE_MOCK` 为 true 则任何页面都退不出 |
| 3 | `src/views/overview/OverviewView.vue:36-42, 381, 482, 495-539, 549-550, 582, 622-623` | 概览页 100% 使用 mock 常量，**无一处 API 调用** | 概览页在联调中是死页面 |
| 4 | `src/views/schedule/ScheduleView.vue:69-78, 80, 137` | 日程页 `loadMock()` 是唯一数据源，`watch(..., { immediate: true })` 每次翻周都重读 mock；`getSchedulesInRangeApi` 从未被调用 | 日程模块（`/foray/schedule/list-by-time-range`）**完全未被前端验证过**；`:217` 的「演示数据」标签是写死的 |
| 5 | `src/api/request.ts:36-38, 56` | `TENANT_ID = '1'` 硬编码并在拦截器里**无条件** `config.headers.set('tenant-id', TENANT_ID)` | 后端 `yudao.tenant.enable=false` 时完全多余（见下「租户头核实」）；一旦开启多租户，`TenantSecurityWebFilter` 会拿 header 与 `LoginUser.tenantId` 比对，非 1 的用户直接 **403「您无权访问该租户的数据」**。属于埋雷，非当前故障 |
| 6 | `src/views/procurement/ProcurementView.vue:86, 90` | `nickname()` 与审批轨迹 `trail` 恒取 mock（`mockNickname` / `mockApprovalTrails`） | 真实审批流在详情页**永远显示为空轨迹**，无法联调审批链路 |
| 7 | `src/views/procurement/ProcurementView.vue:132-148` | `records = page.list?.length ? page.list : mock` | 后端返回空列表时显示假数据，掩盖后端空态/分页错误 |
| 8 | `src/views/attendance/AttendanceView.vue:112` | `dutyRows = mockDutyRows`，无 API 替换（`api/attendance.ts:146 duty/list` 存根存在但未接） | 值班表永远假数据 |
| 9 | `src/views/attendance/AttendanceView.vue:235-264` | 模板直传 `mockTodayIso` / `mockLeaves` | 请假列表永远假数据（`api/attendance.ts:142 leave/my-page` 未接） |
| 10 | `src/views/procurement/ProcurementView.vue:253-273` | 提交后 `patchLocal` 本地伪造 ID 与单号 | 非 mock 模式下真实创建后仍显示本地拼的假单号，误导联调 |
| 11 | `src/api/procurement.ts:184` | `GET /foray/procurement/invoice/page` 已封装但**无任何页面调用** | 发票功能前端缺 UI，后端接口无人验证 |
| 12 | `src/stores/user.ts:34` | `isLoggedIn = computed(() => Boolean(storageGet(...)))` —— computed 内读非响应式 `localStorage`，依赖集为空，首次求值后**永久缓存** | 退出登录/切账号后 `isLoggedIn` 可能不更新，影响路由守卫（`router/index.ts:62-79`）判断 |
| 13 | `src/api/auth.ts:50` `refreshTokenApi` | 已封装但**全仓库零调用** | token 过期后直接跳登录，无静默续期；联调时一过 30 分钟就被踢出，且未保存的采购表单会丢（首次登录场景丢失较小，但体验差） |
| 14 | `src/api/request.ts:72` vs `:9` | 实现按 `body.code === 401` 判断（**正确**），但文件头注释写「code 401 / HTTP 401」两者并提 | 误导后续维护者；见下「401 核实」 |
| 15 | `src/api/request.ts:75-80` | `status === 401` 的 HTTP 分支在 yudao 上**永不触发**（后端恒返 200） | 无害但是死代码，会让人误以为两套机制都在工作 |
| 16 | `src/mock/index.ts:95-102` 等 | mock 数据在**模块顶层**求值（`const now = new Date()`、`monday = startOfWeek(now)`、`hoursAgo(...)`） | 即使 `USE_MOCK=false`，这些 mock 数据仍会被打包进主 chunk 并在任意页面 import 时求值 → 包体增大、跨天不刷新 |
| 17 | `src/views/procurement/ProcurementDetail.vue:19`、`ScheduleDetail.vue:14`、`AttendanceSide.vue:14`、`ProcurementCreate.vue:23` | 业务组件反过来依赖 `@/mock` 的导出 | 删除 mock 时会产生级联编译错误，是「mock 无法安全移除」的结构性原因 |
| 18 | `src/views/login/LoginView.vue:24` | 预填 `foray/admin123` | NAS 上该账号不存在（实测 `1002000000 登录失败，账号密码不正确`） |

### 租户头核实（线索 5 结论：**不需要，写死 '1' 当前无害但是埋雷**）

- `foray-server/src/main/resources/application.yaml:168-170`：`yudao.tenant.enable: false`，`ignore-urls: []`；`application-nas.yaml:53-54` 同样 `enable: false`。
- `yudao-framework/yudao-spring-boot-starter-biz-tenant/.../config/YudaoTenantAutoConfiguration.java:52-53`：
  ```java
  @AutoConfiguration
  @ConditionalOnProperty(prefix = "yudao.tenant", value = "enable", matchIfMissing = true)
  ```
  → `enable=false` 时**整个配置类不加载**，`TenantContextWebFilter`(≈:87-92)、`TenantSecurityWebFilter`(≈:116-125)、`TenantLineInnerInterceptor`(≈:75-82) 全部不注册。
- **结论**：`request.ts:37` 注释「后端 `yudao.tenant.enable=false`，仍要求头存在」**与源码不符**——头完全不需要。
- **若将来开启**：`TenantSecurityWebFilter.java:67-84` 会把 header 的 tenantId 与 `LoginUser.tenantId` 比对，不一致抛 `FORBIDDEN` 并提示「您无权访问该租户的数据」；未带头则返回 `BAD_REQUEST`「请求的租户标识未传递」。所以写死 `'1'` 在单租户下无害，开多租户后就是隐形故障源。
- 附带：`foray-server/.../security/filter/ExternalLoginUserHeaderStripFilter.java:65-66` 只剥离 `login-user` 和 `data-permission-enable`，**不剥离 `tenant-id`**（单测 `ExternalLoginUserHeaderStripFilterTest.java:135-142` 明确断言保留），所以头会原样到达后端。

### 401 处理核实（线索 6 结论：**前端判断正确，但注释误导**）

- 后端 `AuthenticationEntryPointImpl.java:26-33` → `ServletUtils.writeJSON(response, CommonResult.error(UNAUTHORIZED))`，**没有任何 `response.setStatus(401)`**；`ServletUtils.java:34-37` 只是内容转换。
- 实测（NAS）：`GET /admin-api/system/auth/get-permission-info`（无 token 或错误 token）→
  ```
  HTTP/1.1 200
  {"code":401,"msg":"账号未登录","data":null}
  ```
- **结论**：yudao 返回 **HTTP 200 + `{"code":401}`**。`request.ts:72` 的 `body.code === 401` 判断**是对的**；`request.ts:75-80` 的 `status === 401` 分支是死代码。
- 也就是说「token 过期后卡在页面不跳转」在当前实现下**不会发生**——只要走的是 axios 响应成功路径。但注意：`main.ts:40-46` 的 handler 只做 `clearSession()` + `router.replace`，**没有取消后续请求、没有 refresh 重试**，同一页面的其它并发请求仍会带着旧 token 打一遍后端。

### 更正：线索 1 的表述需修正

线索 1 原文断言「mockMode 初始为 true 时，登录是不是根本不会发 HTTP 请求」——**实测与源码都表明请求会发**（`LoginView.vue:42` 无条件先 `await userStore.login(...)`）。真正的问题是「无论请求结果如何，失败分支都被 `mockMode.value` 短路吞掉」，严重后果等价，但机制不同。报告按实际机制记录。

---

## 构建与运行状态

### `npm run typecheck`

```
> foray-ui@0.1.0 typecheck
> vue-tsc --noEmit

real	0m7.069s   exit 0（无错误、无警告）
```

### `npm run lint`

```
> foray-ui@0.1.0 lint
> eslint . --max-warnings 0

real	0m2.820s   exit 0（无错误、无警告）
```

### `npm run build`

```
> vue-tsc --noEmit && vite build
vite v5.4.21 building for production...
DEPRECATION WARNING [legacy-js-api]: The legacy JS API is deprecated and will be removed in Dart Sass 2.0.0.
   （大量重复，来自 sass 的 legacy API，非代码问题；共 20+ 次，属 vite 5 + sass 组合的已知提示）

dist/index.html                                       1.05 kB │ gzip:   0.82 kB
dist/assets/index-FcUwoBc9.css                      403.71 kB │ gzip:  55.72 kB
dist/assets/index-DoxJzilK.js                     1,115.00 kB │ gzip: 372.42 kB   ← 超 500kB 阈值
dist/assets/ProcurementView-Chg2bjJG.js              29.86 kB │ gzip:  11.50 kB
dist/assets/ScheduleView-B8Fx2h48.js                 26.56 kB │ gzip:  10.48 kB
dist/assets/OverviewView-C8ByJGPH.js                 22.92 kB │ gzip:   8.82 kB
dist/assets/AttendanceView-D9DIYaXI.js               19.52 kB │ gzip:   8.30 kB
✓ built in 8.55s

real	0m15.560s   exit 0
```

- **结果**：通过。0 error。唯一的非代码警告是 Dart Sass legacy JS API 弃用提示。
- **耗时**：typecheck 7.1s + vite build 8.6s ≈ 15.6s 总计（含 vue-tsc 阶段）。
- **产物大小**：`dist/` 共 **2.3M**；主 JS chunk **1.06 MB（gzip 372 KB）**，主 CSS **394 KB（gzip 56 KB）**。
- **注意**：`vite.config.ts:41` 把 `chunkSizeWarningLimit` 设为 `1200`，所以 1.06MB 的主包**没有触发体积警告**——阈值被调高过，掩盖了真实体积。vendor 未做 manualChunks 拆分。

### `npm run dev` + 探测

**第一次尝试失败（环境问题，非项目代码问题）**：

```
$ npm run dev
> vite
Error: EMFILE: too many open files, watch '/home/ryanz/Projects/foray_oa/foray-ui/vite.config.ts'
    code: 'EMFILE',
  path: '/home/ryanz/Projects/foray_oa/foray-ui/vite.config.ts'
Node.js v26.13.0
```
根因：`/proc/sys/fs/inotify/max_user_instances = 128`，而当前系统已用 **143 个**（wps 办公、wechat、VS Code、systemd --user 等共占，`find /proc/*/fd -lname 'anon_inode:inotify'` 统计）。`fs.inotify.max_user_watches` 是 1048576，**不是 watches 不够，是 instances 不够**。

**绕过方式（不改项目文件）**：用环境变量关闭文件监听，改用轮询：

```
$ CHOKIDAR_USEPOLLING=1 npx vite --host 127.0.0.1 --port 3100 --strictPort
  VITE v5.4.21  ready in 349 ms
  ➜  Local:   http://127.0.0.1:3100/

$ curl -s -o /tmp/idx.html -w "http=%{http_code} size=%{size_download}\n" http://127.0.0.1:3100/
http=200 size=1203
<!doctype html>
<html lang="zh-CN" class="dark" style="background: #1c1c1e; color-scheme: dark">
  <head>
    <script type="module" src="/@vite/client"></script>
```

- 首页 HTML 正常返回（200，1203 B），`/@vite/client` 注入正常。
- **代理探测**（这是联调的核心路径）：
  ```
  $ curl -s -o /dev/null -w "http=%{http_code} size=%{size_download} time=%{time_total}\n" \
      http://127.0.0.1:3100/admin-api/system/auth/get-permission-info -H 'tenant-id: 1'
  http=500 size=0 time=0.009813

  $ curl -s -o /dev/null -w "http=%{http_code} size=%{size_download}\n" \
      -X POST http://127.0.0.1:3100/admin-api/system/auth/login \
      -H 'Content-Type: application/json' -H 'tenant-id: 1' \
      -d '{"username":"foray","password":"admin123"}'
  http=500 size=0
  ```
  → **proxy 工作正常（转发成功），被代理方返回 500 空 body**。`/tmp/vite-dev3.log` 里**没有任何 proxy 错误**（vite 只对连接层错误打日志），这正说明问题在后端侧而非代理层。
- 探测完毕已 `kill`（pid 1573058），`ss -lntp | grep :3100` 已无输出。**未残留 dev server 进程**。

### 对照：直连 NAS（证明后端本身是好的）

```
$ curl -s -m 8 -X POST http://192.168.15.163:18080/admin-api/system/auth/login \
    -H 'Content-Type: application/json' -H 'tenant-id: 1' \
    -d '{"username":"foray","password":"admin123"}'
HTTP 200   {"code":1002000000,"msg":"登录失败，账号密码不正确","data":null}

$ curl -s -m 8 http://192.168.15.163:18080/admin-api/
HTTP 200   {"code":401,"msg":"账号未登录","data":null}

$ curl -s -o /dev/null -w "%{http_code}\n" -m 8 http://192.168.15.163:18080/
403          (nginx 正常，拒绝根路径)
```
响应头含 `Server: nginx/1.27.5`、`Vary: Origin`。**NAS 后端完全可用**，问题只在本机代理指向与账号。

---

## dist 产物检查

- 位置：`foray-ui/dist`，总大小 **2.3M**，重新构建后与审计前产物**逐字节一致**（`diff -rq /tmp/dist-before dist` 无输出，哈希一致），说明审计期间源码未被改动。
- 结构：`dist/index.html`、`dist/assets/`（39 个文件）、`dist/fonts/`（10 个 woff2）。
- **资源引用路径**：`dist/index.html:23-24`（构建后）
  ```html
  <script type="module" crossorigin src="/assets/index-DoxJzilK.js"></script>
  <link rel="stylesheet" crossorigin href="/assets/index-FcUwoBc9.css">
  ```
  **绝对路径 `/assets/...`**，未配置 `base`（`vite.config.ts` 全文无 `base` 字段）→ 只能部署在域名根路径。
- 字体：`src/styles/fonts.css:12` 注释说明路径固定为 `/fonts/*.woff2`，同样硬编码根路径。
- **sourcemap**：`find dist -name "*.map" | wc -l` → **0**。`vite.config.ts:39-42` 的 `build` 段没有 `sourcemap: true`。生产环境出问题无法定位到源码行。
- 其他：无 `favicon.ico`（`index.html` 未引用，浏览器会 404）；`chunkSizeWarningLimit: 1200` 让 1.06MB 主包逃过警告（见上）。

---

## 联调前检查清单

> 按顺序执行，每步都有可验证的成功判据。

**阶段 0：环境**
1. [ ] 处理本机 48080 的**僵尸后端进程**（pid 679428，12-01 启动，全 500）：
       `kill 679428` 并确认 `ss -lntp | grep 48080` 为空；或直接用任务 2 的 NAS 指向绕过它。
2. [ ] 解决 inotify 实例不足（`max_user_instances=128`，已用 143），否则 `npm run dev` 直接 EMFILE 崩溃。二选一：
       - 临时：`sysctl -w fs.inotify.max_user_instances=1024`（需 root）
       - 绕过：`CHOKIDAR_USEPOLLING=1 npm run dev`
3. [ ] 从后端处拿到 NAS 上真实可用的 `system_users` 账号（`foray/admin123` 实测不存在）。

**阶段 1：改配置（不改业务逻辑即可跑通登录）**
4. [ ] `vite.config.ts:34` 把 proxy target 改为 `process.env.VITE_PROXY_TARGET || 'http://192.168.15.163:18080'`。
5. [ ] 新建 `foray-ui/.env.development`，写 `VITE_API_BASE_URL=/admin-api`（显式化，不再依赖 `||` 兜底）。
6. [ ] 重新 `npm run dev`，用真账号登录，打开 DevTools Network，确认 `POST /admin-api/system/auth/login` 返回 **HTTP 200 + `{"code":0,...}`**（而不是 500 / `1002000000`）。

**阶段 2：拆掉 mock（这是"真正联调"的门槛）**
7. [ ] `mock/index.ts:102` 改为 `export const USE_MOCK = import.meta.env.VITE_USE_MOCK === 'true'`，默认 false；同步在 `env.d.ts` 声明该变量。
8. [ ] `LoginView.vue:47` 删除 `mockMode.value ||` 这个短路条件，只保留 `isBackendUnreachable(message) || !(error instanceof Error)`。
9. [ ] `LoginView.vue:71-73` 的 `isBackendUnreachable` 正则补上 `500` / `HTTP 5`（当前 500 不在列表里）。
10. [ ] `LoginView.vue:24` 预填账号换成真实测试账号，或清空让用户手填。
11. [ ] 概述页 `OverviewView.vue:381/482/495-539/549-550/582/622-623` 接入真实 API，去掉 6 个 mock 常量。
12. [ ] 日程页 `ScheduleView.vue:69-80` 的 `loadMock` 换成调用 `api/schedule.ts:116 getSchedulesInRangeApi`；`:137` 的 `[...mockSchedules]` 改为数据源变量；`:217` 的「演示数据」标签跟随真实状态。
13. [ ] 采购页 `ProcurementView.vue:86/90` 接入真实用户昵称与审批轨迹；`:132-148` 的 `page.list?.length ? page.list : mock` 改成 `page.list ?? []`。
14. [ ] 考勤页 `AttendanceView.vue:112` 接 `duty/list`；`:235-264` 接 `leave/my-page`。
15. [ ] 各业务组件对 `@/mock` 的**值**级 import（`ScheduleDetail.vue:14`、`AttendanceSide.vue:14`、`ProcurementCreate.vue:23`）改为真实数据源；`ProcurementDetail.vue:19` 的 `import type` 可改为本地类型。

**阶段 3：验证 401 / 租户 / 权限**
16. [ ] 登出后手动把 `localStorage.foray:accessToken` 改成 `deadbeef`，刷新任一页面 → 应被踢回登录页（验证 `request.ts:72` + `main.ts:40-46` 这条链路）。后端实测会回 `HTTP 200 {"code":401}`。
17. [ ] 确认 `yudao.tenant.enable` 仍为 `false`（`application.yaml:168-170` / `application-nas.yaml:53-54`），可以顺手删掉 `request.ts:56` 的强制 `tenant-id`，或改为从登录返回的用户信息里取。
18. [ ] 用一个**非 super_admin** 账号登录，验证 `stores/user.ts:62-68` 的 `hasPermission` 分支（当前 `permissions.length === 0` 就直接放行，等于权限校验形同虚设）。

**阶段 4：收尾**
19. [ ] `npm run typecheck && npm run lint && npm run build` 三连通过，记录主 chunk 体积（当前 1.06 MB，建议加 `manualChunks` 拆分 element-plus）。
20. [ ] 确认 `dist/` 部署路径：若 NAS 上不在根路径，需加 `base` 并同步 `public/fonts` 的绝对路径引用。
21. [ ] 补 `sourcemap` 策略（生产建议 `hidden` + 上传到错误监控）。