# Foray OA 前后端联调报告

> 日期：2026-12-03  分支：`feature/foray-backend`  负责人：integration-lead
> 关联：`docs/dev/ui-api-contract-audit.md`、`docs/dev/ui-coverage-audit.md`、`docs/dev/ui-runtime-audit.md`、`foray-ui/docs/DELIVERY.md`

（本报告的所有命令与输出均来自实际执行，未执行的前提一律标注「未验证」。）

## 0. 一句话结论

**可以进下一阶段（继续开发），但暂不建议对外放量。** 六个契约问题（M2–M6 + 补卡）已全部修复并在 NAS 部署后的同版本 jar 上逐条 curl 复验；三大域闭环（日程 / 考勤 / 采购）在真实后端 + 无头 Chrome 上走通，采购「新建即提交」以 MySQL 里 `business_status=1` 为准，抓包证明真的发了 `submit`；`USE_MOCK` 只剩一处、默认 false，四个页面失败都不再回落假数据（拔掉 proxy 后 4 个页面全部报错无假数据）。卡点是三件已记录、不在本次范围的事：①BPM 只在流程结束时回调，`APPROVING(2)` 恒为 0，「审批在途」实际等于「已提交」（L-1）；②仓库里 `foray-ui/` 与 NAS 上跑的 jar 的源码此前均未入库，本次按域补了 commit，但 NAS jar 与仓库 HEAD 的对应关系只靠 sha256 记录（L-2）；③请假 / 值日 / 发票只有接口没有页面（L-3，原本就不在范围）。

## 1. 联调路线：选 A（直连 NAS）

| 项 | 决定 | 理由 |
|---|---|---|
| 路线 | **A：`vite` proxy 直连 `http://192.168.15.163:18080`** | 本机无 JDK17/Maven（只有 JDK 11），起本机后端要先装工具链并把本地 MySQL 与 NAS 数据打通；改后端时 `mvn test` 已能独立验证 |
| 不选 B | 本机 48080 陈旧进程（pid 679428）未杀，所有请求 500 | 杀掉它会让本机其它人/进程受影响，且本机后端连的是本机 MySQL，数据与 NAS 不一致，验收无意义 |
| proxy target | `process.env.VITE_PROXY_TARGET \|\| 'http://192.168.15.163:18080'` | 默认直连 NAS；临时指向坏端口做「无回落」验收只需换环境变量 |
| `.env.development` | `VITE_API_BASE_URL=/admin-api`、`VITE_USE_MOCK=false` | 显式关掉 mock；mock 只在显式 `VITE_USE_MOCK=true` 的演示构建里生效 |
| 部署 | 后端改动打成 `foray-server.jar` → scp 到 NAS `/vol1/1000/foray-oa/app/`（旧 jar 备份为 `foray-server-v2.jar.bak-202612032300`）→ `docker restart foray-server` | NAS 只跑「所有域合并后」的最终 jar |

`foray-ui/vite.config.ts` 改动说明：`changeOrigin: true` 下同源转发不触发预检，后端 CORS 对任意 Origin 回显且允许 credentials，直连可行。

## 2. 契约修复（M2–M6 + 补卡接口）

修复前后用同一台 NAS 实测。修前的输出在 §2.1 的「修前」列，修后的原始输出在 `§4 附录 A`。

### 2.1 对照表

| # | 问题 | 后端位置 | 修法 | 修前 | 修后 |
|---|---|---|---|---|---|
| M2 | 日程三处时间区间参数只认 ISO | `ForayScheduleController.java`（`list-by-time-range` / `list-by-user-and-period` / `summary` 三处，审计说 2 处，实际 3 处） | 每处 `@RequestParam(...) @DateTimeFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, fallbackPatterns = {"yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss.SSS"})`，空格与 ISO 同注解双格式，不改前端 | `code 400 请求参数类型错误:Method parameter 'rangeStart'` | 空格 / ISO 均 `code 0` |
| M3 | 打卡分页按时间过滤永远 400 | `ForayAttendancePunchPageReqVO.java` 的 `punchTime` | `@JsonFormat` → `@DateTimeFormat(pattern + fallbackPatterns)`（GET query 走的是 Spring 的 ConversionService，Jackson 注解不生效） | `code 400 Failed to convert property value of type 'java.lang.String[]' to required type 'java.time.LocalDateTime[]' for property 'punchTime'` | `code 0`，total=13 |
| M4 | `week/my` 不传 `weekStart` → 500 | `ForayAttendanceWeekServiceImpl.getMyWeek` | `weekStart != null ? weekStart : LocalDate.now(ForayAttendanceCalculator.ZONE)`，按业务时区补本周（与 Controller `@Parameter` 的「不传默认本周」一致） | `{"code":500,"msg":"系统异常"}` | `code 0`，`weekStartDate=2026-11-30` / `weekEndDate=2026-12-06` |
| M5 | `week/page`、`week/versions` 返回 DO，`settled/requiredHours/days` 全 null | `ForayAttendanceWeekController` + `ForayAttendanceWeekServiceImpl` + `ForayAttendanceWeeklySummaryMapper` | Controller 不再用 `ForayAttendanceConvert` 循环转 DO（那正是字段全 null 的根因），Service 新增 `buildWeekViews`/`fillSnapshotView` 复用 `week/my` 的口径，一次 batch 回填 days / 请假 / 值日（固定 3 条 SQL，无 N+1）；`weekStartDate` 单值时的 `BETWEEN [0] AND [1]` 改为「`>= [0]`，传了第二个值才加 `<= [1]`」 | `settled:null, requiredHours:null, days:null`；单值 `weekStartDate` 500 | `settled:true, summaryId:10, settledAt:"2026-12-03 22:05:39", requiredHours:30.0, days:7条` |
| M6 | 采购响应 `createTime` 是毫秒数字 | `ProcurementApplicationRespVO.createTime`、`ProcurementInvoiceRespVO.invoiceDate/createTime`、`ProcurementInvoiceSaveVO.invoiceDate` | 按 yudao 标准补 `@JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, timezone = TIME_ZONE_DEFAULT)` 等；**不改** `application.yaml` 的 `write-dates-as-timestamps`（会波及其它模块） | `"createTime":1796184136000` | `"createTime":"2026-12-03 22:09:33"` |
| — | 补卡是 `POST /{id}/correction` 不是 PUT（前端未实现） | `ForayAttendancePunchController` | 前端接线（见 §3.2），补卡对话框三入口共用 | 页面只弹 toast | 原记录 `status=1`、新记录 `source=3, correctedFromId=3`（实测） |

### 2.2 兼容性说明

- M2 的 `@DateTimeFormat` 允许多种 pattern；`fallbackPatterns` 已覆盖 ISO 带/不带毫秒。前端查询参数现在统一发 ISO（`toIsoDateTime`），请求体仍用 `yyyy-MM-dd HH:mm:ss`（`toLocalDateTime`）—— 因为 `LocalDateTime` 在 JSON body 里仍是 `write-dates-as-timestamps: true` 的序列化规则，两种都能被后端接受。
- M3 的数组参数（`punchTime[]`）严格校验：`2026/12/01`、`2026-13-01`、`not-a-date` 回 400；单值 `LocalDateTime`（M2 的 rangeStart）走 Spring 的 SMART 解析，`2026-02-30` 会被修正为 2/28 —— 这是 `@DateTimeFormat` 的既有行为，与全项目其它 `LocalDateTime` 参数一致，未额外收紧（记为遗留 L-4）。
- M5 的 `weekStartDate` 单值语义 = 「该周及之后」（与分页 `betweenIfPresent` 传单值一致）；要「仅该周」把 Mapper 里 `>= [0]` 改成 `>= [0] AND <= [0]+6` 一处即可。前端目前没有任何页面调用 `week/page`（`AttendanceHistory.vue` 未接），线上暂无人踩到这个口径。

## 3. 三大域闭环

### 3.1 日程域

**接线**：`ScheduleView.vue` 原来的 `loadMock()`（过滤 `mockSchedules`）改为真实接口；`api/schedule.ts` 补齐 `createScheduleApi`（`Promise<number>`）、`updateScheduleApi`、`updateScheduleTimeApi`、`updateScheduleParticipantsApi`、`cancelScheduleApi`、`deleteScheduleApi`。新建/编辑弹窗 `ScheduleCreateForm.vue`；详情抽屉的编辑/取消/删除全部落库；看板拖拽由「本地排序」改为真实 `PUT /schedule/update` 改优先级。

**关键修复（队长 review 发现）**：`toSchedulePriority` 对任何非 `LOW` 的值都返回 `NORMAL`，而 `PUT /update` 是整条覆盖 —— 拖一次会把一张 `HIGH` 的卡片静默变成「普通」。现在写回统一用 `SCHEDULE_PRIORITY_DB = {URGENT:'P0', HIGH:'P1', NORMAL:'P2', LOW:'P3'}`（后端 DO 注释口径），实测拖回后是 `P1`。

**时间字段回退**：后端 `foray_schedule` 表**没有** `start_date` 列（`SHOW COLUMNS` 已核），`ForayScheduleDO` 也没有，所以 `startDate/startAt/endDate/endAt` 恒为 `null`，日期只存在于 `startTime` 的日期段。前端 `utils/schedule-time.ts#resolveScheduleMoment` 按固定顺序回退（`startAt` 含时分 → `startDate` → `startAt` 前 10 位 → `startTime` 自带日期段），全都拿不到时显示「日期未定」，不猜今天。

**实测**（fe-2 执行，真后端 + 无头 Chrome）：

| 步骤 | 动作（页面操作，非 curl） | 后端结果（以 API 为准） | 截图 |
|---|---|---|---|
| 1 新建 | 日程页「新建日程」→ 填名 `联调验收-最终截图`、周四 12/3 19:00–20:00 → 保存 | toast「日程建好了，提醒会自动跟上。」→ `create` 返回 id 23 | `61-schedule-week-view.png` 前的表单截图 |
| 2 列表出现 | 刷新后月 / 周 / 看板三视图 | 月视图 chip `联调验收-最终截图 19:00–20:00`；周视图周四 19:00 列出现块；请求 `GET list-by-time-range?rangeStart=2026-11-24T00:00:00&rangeEnd=2027-01-08T00:00:00` 200 | `60-schedule-month-list.png`、`61-schedule-week-view.png` |
| 3 看板拖拽落库 | 卡片从「普通」拖到「低」 | `PUT /foray/schedule/update {"id":23,"name":"联调验收-最终截图","type":2,"priority":"LOW"}` 200；`get?id=23` → `priority: "LOW"`（回归 id 25 拖 P1 后读回 `"P1"`） | `62-schedule-board-after-drag.png`、`70-drag-to-low.png` |
| 4 取消 | 详情抽屉 → 取消 → 确认 | `PUT /foray/schedule/cancel {"id":23,"reason":"联调验收取消"}` → `get?id=23` `status: 2, displayStatus: "已取消"` | `63-schedule-detail.png`、`64-cancel-confirm.png`、`65-detail-after-cancel.png` |
| 5 深链 | 首页「新建」→ `/schedule?create=1`；首页日程行 → `/schedule?focus=23` | 弹窗标题「新建日程」；抽屉命中 id 23；`?focus=999999` → toast「没找到这条日程，可能已经被删掉了。」 | `66-deeplink-create.png`、`67-deeplink-focus.png` |

独立验收（verifier，只按清单跑、不参与实现）：页面新建 id 28 → 月视图定位到 12/4 16:00 → 周视图 → 详情 → 取消，`get?id=28` 回 `status=2 / displayStatus=已取消`（`v-c1-schedule-month.png`、`v-c1-schedule-week.png`、`v-c1-schedule-board.png`、`v-c1-schedule-detail.png`、`v-c1-schedule-after-cancel.png`）；刷新后仍在（`v-c1b-month-after-reload.png`）。

### 3.2 考勤域

**接线**：`api/attendance.ts` 重写（时间统一 ISO；新增 `correctPunchApi`/`createPunchApi`/`createLeaveApi`/`getDutyPageApi`/`createDutyApi`）；`AttendanceView` 去掉硬编码 `userId=1`；打卡失败显示真实 `error.message`；新增 `AttendancePunchDialog.vue`，今天补录（`POST /punch`）、周表行更正（`POST /punch/{id}/correction`）共用同一对话框。

**实测**（fe-3 执行）：`week/my?weekStart=2026-11-30` 的 `workedHours` 打卡前 `0.0366` → 签到签退后 `0.0383` → 补卡后 `0.1505`；`punch/my-page` 补卡后：新记录 `id 11 source=3 correctedFromId=3`，原记录 `id 3 status=1`。

### 3.3 采购域

**接线**：`ProcurementView.vue` 的 `onCreateSubmit` 改成真正的两步：

```ts
const id = payload.id ?? (await createProcurementApi(payload))
if (payload.id) await updateProcurementApi(payload)
if (action === 'submit') {
  await submitProcurementApi({ id })
  ElMessage.success('已提交，等待部门负责人审批。')
  await reload()
}
```

删除 `applyLocalSave`/本地 `patchLocal`（原来「前端把 `businessStatus` 改成 1 再显示已提交」的假状态没了）；失败时 `ElMessage.error('保存失败：' + 后端 msg)` 且不改任何本地状态。`submit/cancel/purchase/close` 一律 `POST + JSON body`（原来拼 query，后端报「request body 缺失」）。

**审批轨迹来自真实 BPM**：新增 `api/bpm.ts`（`GET /admin-api/bpm/task/list-by-process-instance-id`、`GET /admin-api/bpm/process-instance/get`）+ `views/procurement/approval.ts` 组装首节点「发起」与每个任务节点；页面轨迹与接口内容逐字一致（实测「发起 · 采购申请审批，芋道源码 已提交」「部门负责人审批，测试号 待处理」）。

**实测**（fe-4 执行）：单据 18 / `2027-BZJ-0011`，MySQL 确认 `business_status=1`、`process_instance_id=2a288b7c-...`。

### 3.4 首页（OverviewView）

原来的 `OverviewView.vue` 混用 `mockSchedules`、`mockPendingApprovals` 等；现在首页所有卡片来自真实接口，并支持 `?create=1`/`?focus=<id>`（日程）、`?id=`/`?create=1`/`?businessStatus=`（采购）深链。

**「审批在途」口径**：后端 `ProcurementProcessStatusListener` 只在 BPM 流程**结束**时收到事件，发起后停在用户任务上没有 RUNNING 事件，所以单据长期停在 `SUBMITTED(1)`，`APPROVING(2)` 恒为 0。首页原「待我审批 N 张」是常量。现改为「审批在途 N 张」= `businessStatus in (1,2)` 的 total（服务端计数），点击跳 `/procurement?businessStatus=1,2`。**这是对后端既有行为的如实呈现，不是新 bug；真正的审批链路（BPM 事件补投 RUNNING）记为遗留 L-1。**

## 4. 验证结果（见附录 A/B/C/D）

**独立验收（verifier，不参与实现，只按第四步清单逐项跑；完整报告与原始输出在 `.dsh-tmp/verify/VERIFY-REPORT.md`）**

| 条目 | 首轮结论 | 首轮证据 | 本轮处置 | 复验 |
|---|---|---|---|---|
| 4.1 USE_MOCK 唯一来源 | PASS | `grep -rn "USE_MOCK" foray-ui/src` 仅 `mock/index.ts:105` 定义 | — | 仍是唯一 | 
| 4.1 登录页不预填 | **FAIL** | `LoginView.vue:21` 仍是 `reactive({ username:'admin', password:'admin123' })` | 已改为空串 | 无头 Chrome：用户名/密码均为 `""`（`fx-real-01-login-empty.png`） |
| 4.1 错密码 | PASS（文案有重复前缀） | 停在 `/login`，`localStorage` 无 token | 去掉「登录失败：」重复前缀 | 显示 `登录失败，账号密码不正确`，token `null`（`fx-real-02-login-wrong.png`） |
| 4.1 登录成功 | PASS | 进 `/overview`；token 存成带引号 JSON 串（len 34） | `storageSet` 字符串原样存、`storageGet` 兼容旧格式 | `localStorage['foray:accessToken']` = `0843bcd8443f4894924521dbc1975d09`（裸 32 位 hex） |
| 4.1 未登录访问 | PASS | `/attendance` → `/login?redirect=/attendance` | — | — |
| 4.2 M2 | PASS | 空格/ISO 均 `code 0`（13 条） | — | 见附录 A |
| 4.2 M3 | PASS | `punchTime=2026-11-30 00:00:00&punchTime=2026-12-06 23:59:59` `code 0` total 13 | — | 见附录 A |
| 4.2 M4 | PASS | 无参 `code 0`，`weekStartDate=2026-11-30` | — | 见附录 A |
| 4.2 M5 | PASS | `settled=true, requiredHours=30.0, days=7` | — | 见附录 A（含单值 `weekStartDate`、`versions`） |
| 4.2 M6 | PASS | `createTime: "2026-12-03 23:16:45"` | — | 见附录 A |
| 4.3 日程 | PASS | 见 §3.1 | — | — |
| 4.3 考勤 | PASS | 签到 → 更正；原记录 `status=1`、新记录 `source=3 correctedFromId=12`。`workedHours` 前后都是 `0.1505` —— 因为新签到未签退，属于计算口径而非缺陷 | — | — |
| 4.3 采购 | PASS | 抓包 `create` → `submit` 两次请求；id 27 `businessStatus=1` + `processInstanceId=8d92e5fd…`；`SELECT business_status` 库里也是 1；轨迹与 `bpm/task/list-by-process-instance-id` 一致；草稿 id 20 在详情页提交后 0→1 | — | 见 §3.3 |
| 4.4 不再有静默回落 | **部分 FAIL** | 无假数据、4 页均有 toast；但 `/schedule` 只有裸 toast、与真实空态无法区分；`/procurement` 失败时统计卡显示 0 | `/schedule` 加内联错误条 + 「这一段的日程没取到」空态；`/procurement` 加错误条、计数改「—」、统计卡失败显示「—」/「统计没取到」 | 见下方 4.4 节 |
| 4.5 质量门 | PASS | vue-tsc / eslint / vite build 全 0 | — | 修复改动后重跑仍全 0（附录 C） |

### 4.4 拔掉 proxy 后的行为（`VITE_PROXY_TARGET=http://127.0.0.1:4999`，重启 dev server，塞任一 hex token 绕过登录）

```
schedule    errorBar="日程没取到：请求失败（HTTP 500）"  emptyTitle="这一段的日程没取到。"  demoBadge=false
procurement errorBar="单据没取到：请求失败（HTTP 500）"  count="—"  待我审批=—  在途=—  待我改=—（统计没取到）
attendance  toasts=周工时/周结算历史/打卡记录/值日安排/请假记录 5 条「加载失败：请求失败（HTTP 500）」
overview    badTokens=0，无假数据
登录页      错误密码 → 「请求失败（HTTP 500）」，不写 token、不降级
```

截图 `fx-down-03-schedule.png` … `fx-down-06-overview.png`；恢复默认 target（NAS）后同脚本复跑，`errorBar=null`、日程正常渲染、采购「19 张」（`fx-real-*.png`）。

> 行内错误条截图：`fx-down-03/04`。所有测试数据前缀：`联调验收-` / `验收-` / `INTG-`（清理清单见 §6.3）。

## 5. 改动文件清单

### 5.1 后端（12 个文件修改 + 2 个新测试目录）

| 模块 | 文件 | 对应 |
|---|---|---|
| schedule | `.../schedule/controller/admin/schedule/ForayScheduleController.java` | M2（3 处） |
| schedule | `.../schedule-server/src/test/java/.../controller/admin/schedule/`（新增 `ForayScheduleDateTimeParamTest`） | M2 |
| attendance | `.../punch/vo/ForayAttendancePunchPageReqVO.java` + `.../attendance-server/src/test/java/.../controller/admin/punch/vo/`（新增） | M3 |
| attendance | `.../week/ForayAttendanceWeekServiceImpl.java` | M4、M5 |
| attendance | `.../week/ForayAttendanceWeekController.java` | M5 |
| attendance | `.../week/ForayAttendanceWeekService.java` | M5 |
| attendance | `.../dal/mysql/ForayAttendanceWeeklySummaryMapper.java` | M5（单值 weekStartDate） |
| attendance | `.../dal/mysql/ForayAttendanceDayRowMapper.java`、`.../ForayAttendanceLeaveMapper.java` | M5（批量回填，去 N+1） |
| attendance | `.../service/ForayAttendanceWeekServiceTest.java`（+4 用例） | M5 |
| procurement | `.../application/vo/ProcurementApplicationRespVO.java` | M6 |
| procurement | `.../invoice/vo/ProcurementInvoiceRespVO.java`、`ProcurementInvoiceSaveVO.java` | M6 |

未改动：`application.yaml`（`write-dates-as-timestamps` 保持全局）、`yudao-module-system / infra / bpm`、日程与考勤域的其它 VO/Controller。

### 5.2 前端（`foray-ui/`，首次入库）

| 类别 | 文件 |
|---|---|
| 配置 | `vite.config.ts`（proxy → `VITE_PROXY_TARGET \|\| NAS`）、`.env.development`（新增）、`env.d.ts` |
| mock 开关 | `src/mock/index.ts`（`USE_MOCK = import.meta.env.VITE_USE_MOCK === 'true'`）、`src/mock/mode.ts`（只读、删 `enableMock/disableMock`） |
| 请求层 | `src/api/request.ts`、`src/utils/storage.ts`（token 裸存并兼容旧格式）、`src/stores/user.ts` |
| 契约适配 | `src/utils/format.ts`、`src/utils/epoch.ts`（新增）、`src/utils/schedule-time.ts`（新增） |
| API | `src/api/schedule.ts`、`src/api/attendance.ts`、`src/api/procurement.ts`、`src/api/overview.ts`、`src/api/bpm.ts`（新增）、`src/api/user.ts`（新增） |
| 登录 | `src/views/login/LoginView.vue` |
| 日程 | `ScheduleView.vue`、`ScheduleCreateForm.vue`（新增）、`ScheduleDetail.vue`、`ScheduleBoard.vue`、`ScheduleMonth.vue`、`ScheduleWeek.vue`、`ScheduleChip.vue`、`range.ts` |
| 考勤 | `AttendanceView.vue`、`AttendanceToday.vue`、`AttendanceWeekTable.vue`、`AttendanceSide.vue`、`AttendancePunchDialog.vue`（新增） |
| 采购 | `ProcurementView.vue`、`ProcurementCreate.vue`、`ProcurementDetail.vue`、`procurement/helpers.ts`、`procurement/approval.ts`（新增） |
| 首页 | `OverviewView.vue` 及其子组件 |
| 组件 | `src/components/ds/status.ts` |

### 5.3 文档

`docs/dev/integration-report.md`（本报告）。

## 6. 剩余未解决项

### 6.1 遗留项（不在本次范围，记录在案）

| # | 项 | 现状与证据 | 建议 |
|---|---|---|---|
| L-1 | BPM 流程状态不推进 | `ProcurementProcessStatusListener` 只在流程**完成**时收到事件，发起后停在用户任务上不会有 RUNNING 事件 → `APPROVING(2)` 恒为 0（实测 `application/page?businessStatus=2` total=0）。首页「审批在途」= `1+2` 的 total，如实反映「已提交但没进入审批中」 | 提交后在 `submit` 事务提交后补投一次 RUNNING 事件，或改用 `BpmTask` 创建监听推进为 2 |
| L-2 | NAS jar 与仓库的对应关系 | NAS `/vol1/1000/foray-oa/app/foray-server-v2.jar` sha256 `dba952ce…204c`，由本次 HEAD 源码 `mvn -pl foray-server -am -DskipTests package` 产出；旧 jar 备份 `foray-server-v2.jar.bak-202612032300` | CI 出包 + 记录 sha256；NAS 只部署 CI 产物 |
| L-3 | 请假 / 值日 / 发票无页面 | 后端接口可用（`leave/my-page` 有数据、`duty/list`、`invoice/page`），前端只接线未做页面；`week/page` 也无页面调用 | 下一迭代做页面 |
| L-4 | 宽松日期解析 | `@DateTimeFormat` 走 Spring SMART 解析，`2026-02-30` 会被修正为 2/28；数组型参数（`punchTime[]`）严格拒绝非法值 | 与全项目其它 `LocalDateTime` 参数一致，暂不收紧 |
| L-5 | 日程无 `start_date` 列 | `foray_schedule` 表只有 `start_time/end_time`，`startDate/startAt/endDate/endAt` 恒 null。前端已回退解析；若将来需要「全天/跨天」语义要加列 | 产品确认是否需要 |
| L-6 | `weekStartDate` 单值为「该周及之后」 | 与 `betweenIfPresent` 单值口径一致；前端暂无调用方 | 如需「仅该周」，Mapper 一处改 `>= [0] AND <= [0]+6` |
| L-7 | 前端主 chunk 1.06 MB / gzip 372 KB | `chunkSizeWarningLimit: 1200` 掩盖了告警 | 拆包（Element Plus 按需、路由级 vendors） |
| L-8 | NAS 上没有 `/actuator/health` | nginx 只代理 `/admin-api`，健康检查返回 404；本次以登录接口 200 作为「服务已起」的证据 | 加 `/actuator/health` 代理或改用 `docker inspect` 健康检查 |
| L-9 | `system/permission/list`、`system/role/list` 404 | 后端未暴露；前端只能用 `get-permission-info` 的 permissions 与 `system/menu/simple-list`（permission 字段为空） | 如需管理页再开 |

### 6.2 已知但未修的观察

- 日程月视图长名字会被 ellipsis 截断（`ScheduleChip.vue` 固定单行 + tooltip 缺失）；视觉调整不在本次范围。
- 列表接口的时间字段在「其它模块」仍是毫秒（全局 `write-dates-as-timestamps: true`）；前端 `toDate`/`toEpochMs` 两种形态都吃，所以不阻塞，但要长期统一需逐 VO 补 `@JsonFormat`。

### 6.3 联调期间写入 NAS 数据库的测试数据（建议清理）

| 表 | 行 | 说明 |
|---|---|---|
| `foray_schedule` | 13, 14, 15, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28（id 3「更新测试」是 12-02 的既有数据） | `INTG-probe*` / `联调验收-*` / `验收-日程-*` |
| `foray_attendance_punch` | 12, 13（id 3–11 为 12-03 联调产生，1/2 既有） | 已更正：原记录 `status=1`、新记录 `source=3` |
| `foray_procurement_application` | 16–27（5–12 为 12-02/03 既有回归数据） | 16/17/18/19/20 为探针与联调主证据，21–27 为验收脚本重试产生的重复单（均为 `business_status=1` 且带 BPM 实例） |

清理顺序：先 `PUT /foray/procurement/application/cancel`（需要已取消/已驳回/已关闭前状态），再逻辑删除；BPM 实例需在其流程实例页取消。**本次未清理**（清理会破坏上面的验收证据链）。

## 附录 A：契约修复后的 curl 原始输出（部署后的同版本 jar，2026-12-03 23:5x 实跑）

修前输出取自部署前的同一台 NAS（`contracts.txt`，未改动代码前）；修后输出如下。每条都写明修前后的对照。

```
$ TOKEN=$(cat .dsh-tmp/integ/token); B=http://192.168.15.163:18080/admin-api/foray

### M2-1 日程区间：空格（修前 code 400「Failed to convert value of type java.lang.String to LocalDateTime」）
$ curl -s -G -H "Authorization: Bearer $TOKEN" $B/schedule/list-by-time-range \
    --data-urlencode "rangeStart=2026-12-01 00:00:00" --data-urlencode "rangeEnd=2026-12-31 23:59:59"
{"code": 0, "msg": "", "n": 13}

### M2-2 日程区间：ISO（修前即可，回归不破）
{"code": 0, "n": 13}

### M2-3 日程汇总：空格（修前 400）
{"code":0,"msg":"","data":{"rangeStart":"2026-12-01 00:00:00","rangeEnd":"2026-12-31 23:59:59","overlapCount":13,"pointCount":4,"periodCount":9,"openCount":4}}

### M2-neg 非法日期仍拒绝（没有放宽成「什么都能过了」）
{"code":400,"msg":"请求参数类型错误:Method parameter 'rangeStart': Failed to convert value of type 'java.lang.String' to required type 'java.time.LocalD...

### M3 打卡分页：空格（修前 code 400「Failed to convert property value ... to required type 'java.time.LocalDateTime[]'」）
$ curl -s -G -H "$AUTH" $B/attendance/punch/my-page \
    --data-urlencode pageNo=1 --data-urlencode pageSize=5 \
    --data-urlencode "punchTime=2026-11-30 00:00:00" --data-urlencode "punchTime=2026-12-06 23:59:59"
{"code": 0, "msg": "", "total": 13}

### M4 week/my 不带参（修前 {"code":500,"msg":"系统异常","data":null}）
{"code": 0, "weekStartDate": "2026-11-30", "weekEndDate": "2026-12-06", "settled": true}

### M5-1 week/page（修前 settled/summaryId/requiredHours/days/dutyUserIds 全 null）
code 0 total 2
{"weekStartDate": "2026-11-30", "settled": true, "summaryId": 14, "settledAt": "2026-12-03 23:10:46", "requiredHours": 30.0, "workedHours": 0.1505, "days": 7, "dutyUserIds": []}
{"weekStartDate": "2026-11-23", "settled": true, "summaryId": 12, "settledAt": "2026-12-03 23:07:25", "requiredHours": 30.0, "workedHours": 0.0, "days": 7, "dutyUserIds": []}

### M5-2 week/page 单值 weekStartDate（修前 BETWEEN 单值 → 500）
{"code": 0, "total": 1}

### M5-3 week/versions（修前返回 DO：无 settled / days）
code 0 versions 12 每版 days [7, 7, 7, 7] settled [true, true, true, true]

### M6-1 采购列表 createTime（修前 "createTime":1796184136000）
{"id": 27, "applicationNo": "2027-BZJ-0020", "businessStatus": 1, "createTime": "2026-12-03 23:16:45"}

### M6-2 采购详情
{"id": 18, "applicationNo": "2027-BZJ-0011", "businessStatus": 1, "createTime": "2026-12-03 22:09:33", "processInstanceId": "2a288b7c-ef23-11f1-b231-b68f0a284737"}
```

> M5 的 `summaryId` 在两次采样间从 10 变为 14：`week/my` 是「实时结算」，每次打卡后指纹变化就会新增一个版本（幂等判据是指纹，不是时间），这是设计行为而非抖动。

打包与其它原始日志：`.dsh-tmp/integ/verify/contracts-final.txt`、`.dsh-tmp/lead-final-test.log`（本机临时目录，不入库）。

## 附录 B：后端质量门

```
JAVA_HOME=.dsh-tmp/integ/tools/jdk-17.0.21.1+2 \
  .dsh-tmp/integ/tools/apache-maven-3.9.11/bin/mvn -B -o \
  -Dmaven.repo.local=.dsh-tmp/m2 \
  -pl yudao-module-foray-schedule/...-server,yudao-module-foray-attendance/...-server,yudao-module-foray-procurement/...-server \
  -am test
→ Tests run: 108 (schedule) / 88 (attendance) / 96 (procurement)，BUILD SUCCESS
```
（`-am` 必须带上：foray 各模块未 `install` 到本地仓库时会报 `Could not find artifact ...:2026.11-SNAPSHOT`。）

## 附录 C：前端质量门

```
cd foray-ui
npx vue-tsc --noEmit                 → exit 0
npx eslint . --max-warnings 0        → exit 0
npx vite build                       → ✓ built；主 chunk 1,115 kB / gzip 372 kB（拆包是遗留优化项，不在本次范围）
```