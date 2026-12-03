# Foray OA 前后端联调 · 启动提示词

将以下内容**整体**作为新 agent 的首条指令粘贴，即可让该 agent 独立组织一次前后端联调。

---

## 你的任务

你是 Foray 战队 OA 项目的**联调负责人**。前端（`foray-ui/`，Vue 3.5 + TS + Vite 5 + Element Plus）与后端（`foray-server/` + 三个 `yudao-module-foray-*` 模块）都已各自完成，但**它们从未真正对接过**。你要把前端从 mock 数据切到真实后端，并修复对接过程中暴露出来的所有契约不匹配。

**这不是「跑起来看一眼」。** 三份审计已经把问题挖得清清楚楚（见第二步），你的任务是**按优先级修掉它们，并证明修好了**。

> 仓库根目录 `/home/ryanz/Projects/foray_oa`（下文简称 `<repo>`）。分支 `feature/foray-backend`。

## 第一步：先读这些文件（开工必做，顺序）

1. `<repo>/docs/dev/demand/backend.md` —— 后端需求（三大自建域、API 边界、鉴权约定）。
2. `<repo>/docs/dev/demand/frontend.md` —— 前端需求（设计基底、页面清单、交互契约）。
3. `<repo>/docs/dev/ui-api-contract-audit.md`（390 行）—— **契约审计**。6 个 ❌ + 5 个 ⚠️，每个都带 `file:line`，时间格式/返回类型/null 防护问题全在这里。
4. `<repo>/docs/dev/ui-coverage-audit.md`（250 行）—— **覆盖度审计**。哪些功能是假的（弹 toast 不干活的）、哪些页面零 API 调用。
5. `<repo>/docs/dev/ui-runtime-audit.md`（352 行）—— **运行时审计**。`USE_MOCK` 的致命链路、构建状态、环境坑。
6. `<repo>/foray-ui/docs/DELIVERY.md` —— 前端交付报告，**明确写了「真实后端联调未做」**。

> 三份审计是 2026-12-03 写的，代码若已变动，以代码为准重新核对——**不要相信审计里任何一条没亲自验证的结论**，包括它们说的「零调用」，逐个 `grep` 确认。

## 第二步：摸清敌人（这一步别省）

审计已经给出问题清单，但你需要**先建立自己的实测基线**。以下是我已经验证过的事实，可以直接用，但每条都要你自己再跑一次：

### 2.1 目标后端

| 项 | 值 |
|---|---|
| 地址 | `http://192.168.15.163:18080`（NAS，**不是** localhost） |
| 账号 | `admin` / `admin123`（前端预填的 `foray/admin123` **不存在**，见 `LoginView.vue:24`） |
| 响应包装 | `{ code, msg, data }`，`code === 0` 为成功 |
| **未认证响应** | **HTTP 200** + `{"code":401,"msg":"账号未登录"}` —— 不是 HTTP 401 |
| 租户头 | **不需要**。`yudao.tenant.enable: false` 让 `YudaoTenantAutoConfiguration.java:52-53` 整类不加载，前端写死的 `tenant-id: 1` 无害但无意义 |

### 2.2 本机 48080 是个陷阱

`localhost:48080` 上有一个 **跑了 2 天的陈旧 java 进程（pid 679428）**，所有请求（含 `/actuator/health`）返回 **HTTP 500 且 body 长度为 0**。

`foray-ui/vite.config.ts:34` 的 proxy 正指向它。**不处理这个进程，proxy 转发永远是 500，你会以为是后端代码坏了。**

联调只有两条路，**二选一，在文档里写清楚选了哪条**：

- **A. 直连 NAS（推荐，最省事）**：把 proxy 的 `target` 改成 `http://192.168.15.163:18080`。实测后端 CORS 对任意 Origin 都回显 `Access-Control-Allow-Origin` 且允许 credentials，`changeOrigin: true` 下同源转发不会触发预检，可行。
- **B. 本机起后端**：先 `kill 679428`，再在本机按 `--spring.profiles.active=local` 起服务，并确认 `/actuator/health` 返回 200。本机连的是本机 MySQL，**数据与 NAS 不通**，验收要用同一套数据才有意义——所以除非你要改后端代码并频繁重启，否则选 A。

### 2.3 三个必须先拆的 mock 开关（否则后面全是幻觉）

| # | 位置 | 现状 | 后果 |
|---|---|---|---|
| 1 | `foray-ui/src/mock/index.ts:102` | `export const USE_MOCK = true` | 全局 mock 初值 |
| 2 | `foray-ui/src/mock/mode.ts:10` | `const enabled = ref(USE_MOCK)` | 模块级单例，`disableMock` **全仓零调用**，运行时关不掉 |
| 3 | `foray-ui/src/views/login/LoginView.vue:47` | `if (mockMode.value \|\| isBackendUnreachable(message) \|\| ...)` | **短路**：mockMode 为 true 时密码错、账号不存在、后端 500 **全部显示成功**并写假 token + 伪造 `super_admin` |

**拆法要求**：`USE_MOCK` 的值必须能由环境变量控制（`VITE_USE_MOCK`），默认 `false`；`mode.ts` 保留但登录失败时**只报错、不降级**。改完 `grep -rn "USE_MOCK" foray-ui/src` 确认没有漏网。

### 2.4 静默回落必须以删除告终

`catch` 里填 mock 数据是本项目最坏的工程习惯，它会让所有联调故障看起来「一切正常」：

- `AttendanceView.vue:141-144`（周视图失败 → `mockMyWeek`）
- `AttendanceView.vue:167-169`（打卡列表失败 → `mockPunches`）
- `ProcurementView.vue:140-141`（列表失败 → `mockProcurements`）
- **`ProcurementView.vue:132-148` 的 `page.list?.length ? page.list : mock`** —— 这条最阴：后端通了但库里没数据，它照样显示 8 条假单

**要求**：联调分支上，失败必须是**可见的**——`ElMessage.error` 显示后端返回的 `msg`，页面显示空状态，不再用假数据顶。`mockMode` 仍为 true 时保留演示数据，但**走真实的 `page.list` 分支时不许回落**。

### 2.5 已经确认的 6 处契约不匹配（含修复位置）

| # | 问题 | 后端位置 | 前端位置 | 修法 |
|---|---|---|---|---|
| M2 | 日程时间参数只认 ISO，前端发空格 | `ForayScheduleController.java:151-152`、`:179-180` 的 `@RequestParam LocalDateTime` **无 `@DateTimeFormat`** | `src/utils/format.ts:27 toLocalDateTime()` 产出 `2026-12-01 00:00:00` | 后端两处各加 `@DateTimeFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)`（**改后端**，因为 `schedule/page` 的 VO 有注解能过，改前端会前后不一致） |
| M3 | 打卡按周过滤永远 400 | `ForayAttendancePunchPageReqVO.java:29-30` **只有 `@JsonFormat`**（GET query 不生效） | `AttendanceView.vue:165` 传空格 | 改成和 `ForaySchedulePageReqVO.java:54,59` 一样的 `@DateTimeFormat` |
| M4 | `week/my` 不传 `weekStart` 直接 500 | `ForayAttendanceCalculator.weekStartOf(:106)` 抛 `日期不能为空`，`ForayAttendanceWeekServiceImpl.java:332` 未防护 | `attendance.ts:93` 签名是 `weekStart?` 可选 | 后端补 null 防护（对照 `ForayAttendanceWeekServiceImpl.java:203-205` 的 `settleWeek` 写法），或前端改为必传 |
| M5 | `week/page`、`week/versions` 返回 DO 不是 VO | `ForayAttendanceWeekServiceImpl.java:346-355` | `attendance.ts:96,109` | 改返回 `ForayAttendanceWeekRespVO`；另 `ForayAttendanceWeeklySummaryMapper.java:113` 的 `BETWEEN #{reqVO.weekStartDate[0]} AND #{reqVO.weekStartDate[1]}` 只传单值会 500 |
| M6 | 采购响应 `createTime` 是**毫秒数字** | `application.yaml:21 write-dates-as-timestamps: true` + `TimestampLocalDateTimeSerializer.java:60` | `ProcurementBoard.vue:44` 的 `.localeCompare()`、`ProcurementList.vue:71`、`ProcurementBoard.vue:118` | 时区统一走 yudao 标准 `@JsonFormat`，**别改全局 `write-dates-as-timestamps`**（会波及 551 个 system 用例） |
| — | 补卡是 `POST /{id}/correction` 不是 PUT | `ForayAttendancePunchController.java:68` | 前端未实现 | 接线时注意 |

**验证口径**：每条修完后用 `curl` 复现「修之前 400/500 → 修之后 code 0」，把两条命令和输出原样贴进交付报告。

### 2.6 「假功能」清单——这些不是 bug，是**没写**

审计覆盖度表 C 列的 10 条，其中最关键的三条：

- **采购「新建并提交」是假提交**。`ProcurementView.vue:253` 的 `onCreateSubmit(payload, 'submit')` 只调 `createProcurementApi`，**后端 `ProcurementApplicationSaveVO` 里根本没有 `businessStatus` 字段**（只有 `id/season/category1/remark/items`），所以落库是未提交态的草稿；随后 `ProcurementView.vue:279` 的 `applyLocalSave` 在**前端本地把 `businessStatus` 改成 1**，于是列表显示「已提交」，**并在 `:270` 弹「已提交，组长会收到审批提醒」**。组长永远收不到——这是一条「前端自嗨」的假状态。
  - 修法：`action === 'submit'` 时必须 `await createProcurementApi(...)` 拿到 id 后再 `await submitProcurementApi(id)`，且**只有 submit 成功才改本地状态**。
  - 更正审计的一处结论：`submitProcurementApi` **不是零调用**——`ProcurementView.vue:210` 的 `runAction` 确实用它跑详情页的「提交」动作。假的是**新建流程**，不是详情页按钮。审计没走 `onCreateSubmit` 这条线。
- **日程模块零 API 调用**：`ScheduleView.vue:68-80` 的 `loadMock()` 直接过滤 `mockSchedules`，`api/schedule.ts` 5 个函数**一个都没被调**（`getSchedulesInRangeApi` 只在注释里出现过）。
- **审批轨迹是编造的**：`ProcurementView.vue:90` 恒取 `mockApprovalTrails`，全站零 BPM 调用；首页「待我审批 N 张」也是 `OverviewView.vue:622-623` 的常量。

这些属于**功能缺口**，不是契约问题。你的范围要覆盖「让它们真的干活」，不是只让现有按钮不报错。

## 第三步：拉起智能体团队

用 Agent Teams（`agent_teams_*` 工具）组织团队。**最小阵容**：

| 角色 | 职责 | 关键要求 |
|---|---|---|
| integration-lead（你） | 定方案、拆任务、守验收 | 必须先自己跑通 2.2–2.5 的实测基线再派活 |
| backend-fixer | 修 M2/M3/M4/M5/M6 五处后端契约 | 只改三个 `yudao-module-foray-*` 与 `foray-server`；**不许改 `yudao-module-system/infra/bpm`**；每处修复都要有 curl 前后对照 |
| frontend-wirer | 拆 mock、接日程/考勤/采购真实 API、补缺失写操作 | 只改 `foray-ui/src`；每接一个页面，必须证明它**在真实后端上**产出正确数据 |
| verifier（独立） | 端到端验收 | **不参与实现**，只按第四步清单逐项跑，逐条给证据 |

**纪律**：
- 后端改动要跑 `mvn -pl yudao-module-foray-* test`，前端要跑 `vue-tsc --noEmit` + `eslint . --max-warnings 0` + `vite build`，**全绿才算完**。
- 前后端两路改的文件有交集（`api/*.ts` 的调用方、`RespVO` 字段），派活时**写清楚各自边界**，合并前你亲自 review `git diff`。
- 每完成一个域（日程/考勤/采购），提交一次，commit message 里写清「修了哪个 M#」。

## 第四步：验收标准（逐条跑，贴证据）

### 4.1 环境与开关
- [ ] `grep -rn "USE_MOCK" foray-ui/src` 只剩 `mock/index.ts` 一处定义，值为 `import.meta.env.VITE_USE_MOCK === 'true'`
- [ ] 登录页不再预填 `foray/admin123`
- [ ] 输错密码 → 页面显示后端 `msg`，**不进系统**
- [ ] 输对密码 `admin/admin123` → 进系统，`localStorage['foray:accessToken']` 是真实 token（32 位 hex）

### 4.2 六大契约修复
- [ ] M2：`curl .../schedule/list-by-time-range?rangeStart=2026-12-01T00:00:00&rangeEnd=...` 与空格两种都能过（或前端统一 ISO），贴 curl
- [ ] M3：`curl .../attendance/punch/my-page?punchTime=...&punchTime=...` 空格能过
- [ ] M4：`curl .../attendance/week/my` **不带参**返回 code 0
- [ ] M5：`week/page` 的 `settled` / `requiredHours` 不再是 null
- [ ] M6：`procurement/application/page` 的 `createTime` 是 `"2026-12-02 11:14:07"` 字符串，不是 `1796184136000`

### 4.3 三大域闭环（每个域都要走完整条）
- **日程**：新建一个日程（含参与人、时间）→ 列表出现 → 周视图/日历视图都渲染正确 → 取消 → 状态变
- **考勤**：打一次卡 → 当日记录出现 → 周统计里 `workedHours` 变化 → 点击补卡（若已实现）
- **采购**：新建并「提交」→ 单据 `businessStatus` 变 1 且**真的调了 submit**（抓包或后端日志为证）→ 详情页轨迹来自真实数据
  - 特别注意：验收时**以数据库为准**。前端 `applyLocalSave` 会自己把状态改成 1，光看界面会误判成功。必须 `SELECT business_status FROM foray_procurement_application ORDER BY id DESC LIMIT 1` 确认库里也是 1。

### 4.4 不再有静默回落
- [ ] 把 proxy 的 target 改成一个空端口，刷新每个页面：**每个页面都显示明显错误**，不出现任何假数据
- [ ] 恢复 target

### 4.5 质量门
- [ ] `cd foray-ui && npx vue-tsc --noEmit && npx eslint . --max-warnings 0 && npx vite build` 全 exit 0
- [ ] 后端模块测试全绿
- [ ] 交付报告里列出**每个被改的文件**和**每条验收的原始命令+输出**

## 第五步：产出

1. `docs/dev/integration-report.md` —— 联调报告：选的是 A 还是 B、每个 M# 的修法与前后对照、三大域闭环截图/日志、剩余未解决项。
2. 代码改动（前后端各一个 commit 或多个，按域分）。
3. 给用户的**一句话结论**：能不能进下一阶段，卡在哪。

## 已知环境坑（省你半小时）

- 本机 `fs.inotify.max_user_instances=128` 已被占满 143，`npm run dev` 直接 `EMFILE` 崩溃。用 `CHOKIDAR_USEPOLLING=1 npx vite --port 3100` 绕过。
- 本机 `localhost:48080` 的陈旧进程（pid 679428）见 2.2。
- NAS 的 docker 容器名是 `foray-server`，查日志：`ssh RyanZ@RyanNAS "docker logs --since 10m foray-server"`。
- `mysql` 客户端默认 latin1，往 utf8mb4 表写中文必须 `SET NAMES utf8mb4`（之前被这个坑过，见 `sql/mysql/foray_schedule_notify.sql` 注释）。
- 前端构建主 chunk 1.06 MB / gzip 372 KB，`chunkSizeWarningLimit: 1200` 调高所以不告警——**别以为构建是干净的**，拆包是遗留优化项，不在本次范围。

## 明确不在本次范围

- 请假/值日/发票的完整 UI（后端有接口、前端没页面）——只接线不做新页面，**除非时间充裕**。
- BPM 审批流（采购提交后的真实审批）——本次只要求「提交动作真的发出去了」，审批链路另开。
- 周结算「>30 小时不达标」的真实数据验证——等考勤数据积累起来再说。
- 视觉/设计调整——前端设计已通过两遍法验收，本次不动样式。