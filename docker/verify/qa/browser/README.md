# Issue #5 / #6 浏览器验收（A–F）

真实 Chrome + 真实前端 + 真实后端的端到端验收，与 `docker/verify/qa/api/`（接口与夹具）互补。
只连接已启动的服务：不启停 Compose、不改库、不建身份；故障与乱序只用 CDP 拦截请求模拟。

- 由 `docker/verify/qa/run.sh` 在四容器 healthy、server/actuator 与 UI 就绪、API 夹具载入后调用。
- 零 npm 依赖：Node 20+ 内置 `fetch`；CDP 走 `--remote-debugging-pipe`（不依赖 WebSocket / Playwright）。
- 需要系统 Chrome（`google-chrome` / `google-chrome-stable` / `chromium` / `chromium-browser`，或环境变量 `BROWSER_CHROME_BIN` 指定）。
  中文截图需 CJK 字体（workflow 已安装 `fonts-noto-cjk`）。

## 运行

从仓库根无参数即可：

```bash
QA_EVIDENCE_DIR=$EVIDENCE_DIR/browser bash docker/verify/qa/browser/run.sh
```

本地排查可只跑部分场景：`bash docker/verify/qa/browser/run.sh --scenarios=procurement,race`
（也可用 `BROWSER_SCENARIOS=...`）。

`roles`/`race` 断言 qa9002 的真实采购待办成功，单独跑 browser 前需先由 `docker/verify/qa/api/prepare_browser.py`
预置（CI 由 `api/run.sh` 自动执行）。未预置时 `total=0` 会被直接判失败——这是有意为之：不再接受「待办未知」的降级分支。

| 环境变量 | 默认值 | 说明 |
| --- | --- | --- |
| `FORAY_UI_URL` | `http://127.0.0.1:18080` | 真实前端地址（会先等就绪，上限 `BROWSER_READY_TIMEOUT_MS`=120s） |
| `FORAY_API_URL` | `http://127.0.0.1:48080` | 真实后端地址（oracle 直连 `/admin-api`） |
| `QA_EVIDENCE_DIR` | `$EVIDENCE_DIR/browser`；都没有则 `/tmp/foray-qa-browser` | 证据输出目录 |
| `BROWSER_CHROME_BIN` | 自动探测 | Chrome 可执行文件 |
| `BROWSER_HEADLESS` | `1`（`0` 为有头） | 是否无头 |
| `BROWSER_DEFAULT_PASSWORD` | `admin123` | QA 夹具账号密码 |
| `BROWSER_TIMEOUT_MS` | `25000` | 单次等待/接口超时 |
| `BROWSER_READY_TIMEOUT_MS` | `120000` | 等 UI/API 就绪上限 |
| `BROWSER_TZ` | `Asia/Shanghai` | 与夹具/服务端一致的「今日/本周」口径（run.sh 固定） |
| `BROWSER_USERS` | QA 默认账号 | `self=qa9001,dept=qa9002,...` 覆盖 |

退出码：`0` 全部断言通过；`1` 有断言失败（仍写报告与已采集截图）；`2` 环境/配置错误（缺 Node 20+、缺 Chrome、UI/API 不可达）。

## 夹具约定（QA `docker/verify/qa/api/`）

账号 `qa9001`(9001, SELF) / `qa9002`(9002, DEPT 9001) / `qa9003`(9003, ALL) / `qa9004`(9004, ALL, 财务) /
`qa9005`(9005, DEPT 9001, 维护) / `qa9006`(9006) / `qa9007`(9007, SELF) / `qa9008`(9008, DEPT)，密码 `admin123`；
另有 `admin`。角色/菜单/数据范围由 `gen_fixtures.py` 生成，browser 不创建/不修改。

- 采购：138 张（`30001–30138`），五身份 total/统计为 `60/100/138/138/100`（SELF/DEPT/ALL/财务/维护）。
- 日程：9001 的 1000 条历史（`20001–21000`）、边界行（取消/草稿/跨日/全天/私有/参与人 role）与 9007 参与的 40 条未来行。
  **不要硬编码本周/今日总数**（API 测试会留 1 条已取消的本周日程，列表不显示）——用同会话 API 值计算。
- 接口测试在 browser 之前跑，结束恢复干净基线；browser 不改库，故障/乱序只用 CDP 拦截（暂停/延迟/伪造 500 或旧响应）。
- 浏览器前置：`docker/verify/qa/api/prepare_browser.py` 先用真实接口提交夹具单 `30001`（qa9001 草稿 → 审批中，leader/审批人 qa9002），给 qa9002 留一条真实采购待办；`api/run.sh` 等它成功（`PREP` 全过）后写 `QA_READY_FLAG` 才跑 browser。138 张单/276 项明细数量不变。
- 待办权限：`qa9001`/`qa9003`/`qa9004`/`qa9005` 没有 `bpm:task:query`，`/bpm/task/todo-page` 返回 HTTP 200 + JSON、业务码 403（`没有该操作权限`）——脚本按「权限拒绝」显式断言，UI 显示 `—`/「待办没取到」且重试可见，**不是 0**。
- `qa9002`（DEPT 9001）有 `bpm:task:query`：其 todo-page 被断言为**真实成功**——HTTP 200、`content-type: application/json`、响应非空（length > 0）、业务码 0、`total` 是数字且非零（前置已留真实待办）、UI「待我审批」等于该 `total`、无重试按钮。空 body / 非 JSON / 缺 total / 为 0 一律判**失败**，不接受回落到「待办未知」的降级分支。
- 重试按钮：`.toolbar` 的「统计没取到，重试」在 `statsError || todoError` 时可见；有权限且待办成功时不显示，无权限（待办 403）时显示。

## 直连 api client 与 UI 的差异（t36 核查）

两侧访问的是同一接口、同一 token、同一查询参数：`GET /admin-api/bpm/task/todo-page?pageNo=1&pageSize=1&processDefinitionKey=foray_procurement`。
`foray-ui/src/api/overview.ts` 的 `getMyTodoCountApi` 与 `lib/api.mjs` 的 `apiTodo` 的路径/参数一致；差异只在传输与解析层，不改变服务端判定：

| 项 | UI（`foray-ui/src/api/request.ts`） | 直连 oracle（`lib/api.mjs`） |
| --- | --- | --- |
| 基地址 | 相对 `/admin-api`（Vite dev proxy / nginx 同源转发） | 绝对 `${FORAY_API_URL}/admin-api` |
| 超时 | 15000ms | `BROWSER_TIMEOUT_MS`（默认 25000ms） |
| 请求头 | 始终 `Content-Type: application/json`；`Accept: application/json, text/plain, */*`；`Authorization: Bearer`、`tenant-id: 1` | 仅 `Accept: application/json`（GET 不带 Content-Type）；`Authorization: Bearer`、`tenant-id: 1` |
| 响应解析 | 仅当 body 为对象且 `code` 为 number 才按 `CommonResult` 处理；`code 0` 解出 `data`，其余业务码 reject；`total` 非 number 抛「待办总数缺失」 | `response.text()` + `JSON.parse`；`ok = HTTP 2xx && code === 0`；`total` 缺失视为未知 |

服务端**没有**「HTTP 200 空 body」路径：`BpmTaskController.todo-page` 每个分支都 `success(...)` 返回 `CommonResult`（空列表为 `{"code":0,"data":{"list":[],"total":0}}`）；无权限由 `GlobalExceptionHandler` 返回 `CommonResult.error(403, "没有该操作权限")`，即 HTTP 200 + JSON、业务码 403。
早前对 qa9002 的「HTTP 200 空 body」观察无法在源码/接口测试中复现（QA `test_lifecycle.py` 已证 qa9002 真实 todo 成功、其余身份 403），未纳入判定依据；因此本脚本不再把有权限身份的任何失败归为「待办未知」，而是直接判失败，并输出脱敏 `status / content-type / 字节长度 / 业务码` 供复核（`report.json` 的 `observations`、`report.md` 同名小节；**不记录 body、token**）。

## 场景（固定 6 个，`main()` 全部调用）

| id | 覆盖 |
| --- | --- |
| `auth` | 真实登录流程（`/login` → `/overview`，token 真实下发）；登录前在文档创建时清本地存储 |
| `overview` | 概览真实数据：3 个区间请求（本周 `[周一 00:00, 下周一 00:00)` / 今日 `[今日 00:00, 明日 00:00)` / 提醒 `[now, 9999-12-31 23:59:59)`）、空格时间格式、不再调 `/schedule/page`；采购卡/待办/提醒/页脚与真实 API 对账（OA-03/05/12）；qa9001 待办 403 → 页脚「我的采购待办 — 个」、记录脱敏响应元数据 |
| `procurement` | 采购页真实列表/服务端分页/聚合/多值筛选（OA-04/05）：20 条分页、跨页无重复、在途 `businessStatuses=1&businessStatuses=2` 重复 key、单值也用 `businessStatuses`、切筛选回第 1 页、翻页不重发统计/待办、金额用服务端字符串；qa9001 待办 403 → 「待我审批 —」+ 重试可见 |
| `race` | CDP 拦截乱序：旧「全部」成功/失败延迟不覆盖新「在途」；最新列表失败覆盖旧成功、重试恢复；qa9002 旧统计（999）/旧待办（77）延迟成功不覆盖最新成功（**先断言 qa9002 真实待办成功、total 数字非零**）；最新统计失败覆盖旧成功、旧待办失败不污染最新待办（OA-13） |
| `roles` | 五身份实登（qa9001..9005）：摘要/列表/分页与各自 API 对账、无错误条；**dept(qa9002) 真实采购待办成功（200/JSON/非空/code 0/total 数字非零）且 UI 待我审批 = total、无重试；其余身份待办 403 → 显示未知 —/待办没取到、重试可见**；ALL 翻到最后一页（138 → 7 页、末页 18 条）、多值筛选；`self < dept < all`、`finance == all`、`maint == dept` |
| `faults` | 概览三块 + 页脚全失败 → 未知/没取到/重试，逐卡重试后恢复且无「暂未取到」「没取到不等于」残留；采购列表/统计/待办全失败 → 错误条含后端原文、`—`、无分页、无假列表，重试清错；仅统计失败 → 列表照常、摘要未知、工具栏重试后刷新列表/统计/待办各一次 |

## 请求计数口径（t43：概览请求翻倍定位）

- 每个场景开始时清空已记录的 `/admin-api` 请求（`scenario()` 里 `page.clearApiRequests()`），请求计数断言只统计本场景内的请求。
- 此前 `loginAs` 先 `goto('/')` 再 `localStorage.clear()`：上一场景的 token 还在时，路由守卫把 `/` 重定向到 `/overview` 并先发出一整套概览请求（3 个日程区间 + 列表 + 统计 + 待办各 1）；生产构建由 nginx 直出、应用启动快于清理脚本，这一套会被计入 `overview` 场景，使 3/1/1/1 恰好翻倍成 6/2/2/2（CI run 50517831380 实测）。本地 Vite dev 模块加载慢，清理脚本常抢在守卫前，故本地未暴露——属测试脚手架跨导航计数污染，不是产品重复请求（产品每次进入概览只发一套；采购场景 `clearRequests`+直达 `/procurement` 及后续场景均为单次）。
- 现在登录前通过 CDP `Page.addScriptToEvaluateOnNewDocument` 注入清理脚本：`/login` 文档创建时、任何页面脚本执行前清空 `localStorage`/`sessionStorage`，随后直接进入 `/login`，不会再触发已登录页请求；脚本在 `goto('/login')` 后即卸下，不影响后续文档。`auth` 的「登录前本地无 token」断言照旧。
- 单次请求断言（3 个区间请求、列表/统计/待办各 1 次）与 138 张单/276 项明细基线保持不变；修复只在 `docker/verify/qa/browser/`。

截图（脱敏：只含合成用户名/单号/状态/金额，无 token/cookie/密码；`shots/` 下）：

`01-login.png`、`02-overview-self.png`、`03-overview-todo-today.png`、`05-procurement-self.png`、`06-procurement-inflight.png`、
`07-procurement-page2.png`、`08-procurement-fault.png`、`09-procurement-retry.png`、`10-procurement-race.png`、
`11-overview-fault.png`、`12-overview-retry.png`、`13-role-{self,dept,all,finance,maint}.png`、`15-role-all-page7.png`、`16-role-all-inflight.png`。
（编号沿用约定，04/14 未采集。）

## 文件

| 文件 | 说明 |
| --- | --- |
| `run.sh` | 入口；检查 Node 20+，固定 `TZ=Asia/Shanghai`，`exec node browser.mjs "$@"` |
| `browser.mjs` | 6 个场景、断言、截屏、报告（`report.md`/`report.json`/`console.log`） |
| `lib/cdp.mjs` | 找 Chrome、`--remote-debugging-pipe` 启动与最小 CDP 连接/attach |
| `lib/page.mjs` | 页面封装：`eval`/`waitFor`/`waitSettled`（只跟踪 `/admin-api`）/`click`/`fill`/`clickText`/`waitForText` 等；`addInitScript`/`removeInitScript`（导航前清存储）；控制台与异常记录、`redact` |
| `lib/net.mjs` | CDP `Fetch` 拦截：`hook(match, handler)` → `continue` / `fail` / `fulfill` / `delay`；`createGate`（hold/释放） |
| `lib/api.mjs` | 真实 `/admin-api` 直连（oracle 用）；`login`/`get`/`getData`/`post`；响应含脱敏 `status/contentType/length/code`（不返回 body） |
| `lib/oracle.mjs` | 期望值推导：时间窗口/日程分桶/提醒/采购聚合/金额格式（与服务端同样的规则） |

## 证据

证据只写 `QA_EVIDENCE_DIR`，`workflow` 白名单为 `report.md`、`report.json`、`console.log`、`shots/*.png`
（兼容 `screenshots/*.png`）。Chrome profile 在系统临时目录，退出清理；失败时也写报告与已采集截图。

报告里 `summary.exitCode/passed/failed/total/scenarios`、逐条 `checks`（name/ok/detail/scenario）与脱敏 `observations`
（`label/ok/status/contentType/length/code`，不含 body/token）可在 CI artifact 中复核；
本文件与脚本不记录密码、token、Cookie；`localStorage` 读写只发生在登录/取 token 断言内，不落盘。
