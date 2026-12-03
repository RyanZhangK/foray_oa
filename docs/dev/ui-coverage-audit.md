# 前端功能覆盖审计

- 审计对象：`foray-ui`（`/home/ryanz/Projects/foray_oa/foray-ui`）
- 对照基准：`docs/dev/demand/backend.md`（44 行）、`docs/dev/demand/frontend.md`（48 行）、`foray-ui/docs/design/design-brief.md`
- 方法：只读审计。前端逐文件阅读 `src/api/*.ts`、`src/views/**`、`src/layout/**`、`src/router/**`、`src/components/ds/**`、`src/styles/**`；后端端点以各 `*Controller.java` 的 `@RequestMapping` 组合实证。
- 未修改任何代码。

---

## 一句话结论

**这个前端目前是一套「视觉完成度很高、业务闭环为零」的演示壳。** 四个页面（概览 / 日程 / 考勤 / 采购）的排版、暗色令牌、空态与键盘可达性都按契约做到了（`design-brief.md` §9 的 7 条硬约束抽查基本合规）；但除「登录」「考勤打卡」两处外，所有业务操作都不落库——日程读的是前端常量（`src/views/schedule/ScheduleView.vue:74`），概览整页读的是 mock（`src/views/overview/OverviewView.vue:35-42`），采购的新建/提交/审批动作不采纳服务端返回、审批轨迹是写死的样例（`src/views/procurement/ProcurementView.vue:90`），请假与值日根本没有申请入口（`src/views/attendance/AttendanceView.vue:112,262`）。按后端 39 个业务端点计，前端真正可用约 **10 个（26%）**；按 3 大业务域的可闭环程度计，**0 个域能闭环**。

---

## 表 A：后端端点覆盖

图例：✅ 真调后端并经服务端返回驱动 UI ｜ ⚠️ 有调用但结果被丢弃/被本地状态覆盖 ｜ ❌ 未实现 ｜ 🎭 后端有、前端完全没有概念

> 前置事实：`src/mock/index.ts:102` `export const USE_MOCK = true` 为默认值；`src/views/login/LoginView.vue:47-49` 在后端不可达时自动 `enableMock()`。以下"前端是否调用"一列均以**关闭 mock 时**的代码路径为准。

### A.1 日程 `/foray/schedule`

| 后端端点 | 前端是否调用 | 调用位置 file:line | 状态 |
|---|---|---|---|
| POST `/create` | 否 | `src/api/schedule.ts`（仅 5 个导出，`grep createSchedule` 无结果） | ❌ |
| PUT `/update` | 否 | 同上 | ❌ |
| PUT `/update-time` | 否 | 同上 | ❌ |
| PUT `/update-participants` | 否 | 同上 | ❌ |
| PUT `/cancel` | 定义了但**全仓无调用** | 定义 `src/api/schedule.ts:128`；按钮 `src/views/schedule/ScheduleDetail.vue:100-107` 只 `ElMessage` | ⚠️ 死代码 |
| DELETE `/delete` | 否 | `src/api/schedule.ts` 无导出 | ❌ |
| GET `/get` | 否 | `src/api/schedule.ts:124` 定义，无调用 | ❌ 死代码 |
| GET `/page` | 否 | `src/api/schedule.ts:112` 定义，`ScheduleView.vue:68` 注释只说"接后端后换成 getSchedulesInRangeApi" | ❌ 死代码 |
| GET `/list-by-time-range` | 否 | `src/api/schedule.ts:116` 定义，无调用 | ❌ 死代码 |
| GET `/list-by-user-and-period` | 否 | 无导出 | ❌ |
| GET `/summary` | 否 | `src/api/schedule.ts:120` 定义，无调用；页头摘要由前端现算 `ScheduleView.vue:94-111` | ❌ 死代码 |
| reminder POST/GET/LIST/DELETE | 否 | 无任何导出 | 🎭 |

**小结**：日程页的 5 个 API 函数**全部是死代码**，页面数据源是 `mockSchedules`（`ScheduleView.vue:74`）。

### A.2 考勤

| 后端端点 | 前端是否调用 | 调用位置 file:line | 状态 |
|---|---|---|---|
| GET `/attendance/punch/my-page` | 是 | `src/api/attendance.ts:127` → `src/views/attendance/AttendanceView.vue:162` | ✅ |
| GET `/attendance/punch/page` | 否 | 无导出 | ❌ |
| POST `/attendance/punch` | 是（唯一真写操作） | `src/api/attendance.ts:150` → `src/views/attendance/AttendanceToday.vue:96` | ✅ |
| POST `/attendance/punch/{id}/correction` | 否 | 无导出；入口 `AttendanceView.vue:197-206` 只弹"补卡表单在下一阶段接入" | ❌ |
| GET `/attendance/leave/my-page` | 定义了但无调用 | 定义 `src/api/attendance.ts:141`；请假数据恒取 mock `AttendanceView.vue:262 :leaves="mockLeaves"` | ⚠️ 死代码 |
| GET `/attendance/leave/page` | 否 | 无导出 | ❌ |
| GET `/attendance/leave/{id}` | 否 | 无导出 | ❌ |
| POST `/attendance/leave` | 否 | 无导出；`AttendanceSide.vue:8` 注释自述"侧栏只读" | ❌ |
| DELETE `/attendance/leave/{id}` | 否 | 无导出 | ❌ |
| GET `/attendance/duty/list` | 定义了但无调用 | 定义 `src/api/attendance.ts:145`；值日数据恒取 mock `AttendanceView.vue:112 :dutyRows = mockDutyRows` | ⚠️ 死代码 |
| GET `/attendance/duty/page` | 否 | 无导出 | ❌ |
| GET `/attendance/duty/{id}` | 否 | 无导出 | ❌ |
| POST `/attendance/duty` | 否 | 无导出 | ❌ |
| DELETE `/attendance/duty/{id}` | 否 | 无导出 | ❌ |
| GET `/attendance/rule` | 否 | 无导出 | ❌ |
| PUT `/attendance/rule`（**后端实际存在**，`ForayAttendanceRuleController.java:38`） | 否 | 无导出 | ❌ |
| GET `/attendance/week/my` | 是 | `src/api/attendance.ts:92` → `AttendanceView.vue:135` | ✅（失败即回落 mock，`AttendanceView.vue:141-144`） |
| GET `/attendance/week/page` | 定义了但无调用 | 定义 `src/api/attendance.ts:96` | ⚠️ 死代码 |
| GET `/attendance/week/versions` | 是（但 userId 写死 1） | `src/api/attendance.ts:109` → `AttendanceView.vue:136` `getWeekVersionsApi(1, …)` | ⚠️ 只看 1 号的版本历史 |
| POST `/attendance/week/settle` | 否 | 无导出 | ❌ |
| GET `/attendance/week/settlement-log/page` | 否 | 无导出；`AttendanceHistory.vue` 只展示 `/versions` 返回的结算字段 | ❌ |

### A.3 采购

| 后端端点 | 前端是否调用 | 调用位置 file:line | 状态 |
|---|---|---|---|
| POST `/application/create` | 是 | `src/api/procurement.ts:146` → `ProcurementView.vue:258` | ⚠️ 返回值被丢弃，本地 `applyLocalSave` 自造 id 与单号（`ProcurementView.vue:279-315`） |
| PUT `/application/update` | 是 | `src/api/procurement.ts:151` → `ProcurementView.vue:257` | ⚠️ 同上 |
| DELETE `/application/delete` | 定义了但无调用 | 定义 `src/api/procurement.ts:155`；`helpers.ts:77-120` 的动作表里没有"删除" | ⚠️ 死代码 |
| DELETE `/application/delete-list` | 否 | 无导出 | ❌ |
| GET `/application/get` | 是 | `src/api/procurement.ts:141` → `ProcurementView.vue`（详情打开路径） | ✅ |
| GET `/application/page` | 是（无筛选参数） | `src/api/procurement.ts:137` → `ProcurementView.vue:139` 固定 `pageNo:1,pageSize:50`；状态筛选全在前端 `ProcurementView.vue:70-73` | ⚠️ 只取前 50 条，无分页控件 |
| POST `/application/submit` | 定义了但**从不被调用** | 定义 `src/api/procurement.ts:160`；`ProcurementView.vue:207-214` 的 `api` 表含 `submit`，但"提交审批"走的是 `onCreateSubmit(..., 'submit')` → 只 `createProcurementApi`（`:257-258`），**从不调 submit** | ⚠️ **假提交** |
| POST `/application/cancel` | 是（仅非 mock） | `src/api/procurement.ts:165` → `ProcurementView.vue:210` | ⚠️ 随后本地 `businessStatus=5`（`:225-232`） |
| POST `/application/purchase` | 是（仅非 mock） | `src/api/procurement.ts:170` → `ProcurementView.vue:212` | ⚠️ 同上 |
| POST `/application/close` | 是（仅非 mock） | `src/api/procurement.ts:175` → `ProcurementView.vue:213` | ⚠️ 同上 |
| POST `/invoice/upload` | 否 | 无导出；`ProcurementDetail.vue:217-230` 只读 `record.invoices`（后端 page/get 不返回此字段，见 `src/api/procurement.ts:96-100` 注释自述） | ❌ |
| PUT `/invoice/update` | 否 | 无导出 | ❌ |
| DELETE `/invoice/delete` | 否 | 无导出 | ❌ |
| GET `/invoice/download` | 否 | 无导出 | ❌ |
| GET `/invoice/page`（后端**存在**，`ProcurementInvoiceController.java:103`） | 定义了但无调用 | 定义 `src/api/procurement.ts:183` | ⚠️ 死代码 |

### A.4 系统 / 平台

| 后端端点 | 前端是否调用 | 调用位置 file:line | 状态 |
|---|---|---|---|
| POST `/system/auth/login` | 是 | `src/api/auth.ts` → `src/stores/user.ts` → `LoginView.vue` | ✅ |
| POST `/system/auth/refresh-token` | 是 | `src/api/auth.ts` → `src/stores/user.ts` | ✅ |
| POST `/system/auth/logout` | 是 | `src/api/auth.ts` → `src/stores/user.ts`；入口 `src/layout/ShellSidebar.vue:224` | ✅ |
| GET `/system/auth/get-permission-info` | 是 | `src/api/auth.ts` → `src/stores/user.ts:9` | ✅（但**全站不做权限判定**，见下） |
| `/system/notify-message/my-page` `/get-unread-count` `/update-read` `/update-all-read` | 否 | 全仓 grep `notify` 零命中；`ShellTopbar.vue` 只有汉堡键与标题 | 🎭 **通知中心完全缺失** |
| `/admin-api/bpm/task/approve`（PUT，`BpmTaskController.java:156`） | 否 | 全仓无 bpm 调用（仅 `src/mock/procurement.ts:79` 的 `processInstanceId: 'bpm-10231'` 等假数据） | 🎭 **无任何审批入口** |
| `/admin-api/bpm/task/todo-page` `/reject` `/return` 等 | 否 | 同上 | 🎭 |

**表 A 汇总**：后端业务端点 39 个（日程 16、考勤 22、采购 15、通知 4，按用户清单计），前端能真正驱动 UI 的：考勤 3（my-page / punch / week/my / versions 折算 3.5）+ 采购 2（get / page）= **约 10 个，26%**。另有 6 个函数"定义了但全仓零调用"（日程 5 个 + 采购 1 个），属于**写了接口层却没接线的死代码**。

---

## 表 B：需求功能覆盖

| 需求条目（引用 backend.md 行号） | 前端实现情况 | 证据 |
|---|---|---|
| §3 `schedule`：维护时间点与时间段、挂人挂状态 | 仅**只读展示**；创建/编辑/删除/改时间/改参与人**全无** | `src/api/schedule.ts` 无对应导出；`ScheduleView.vue:185-187` 新建按钮只弹 toast |
| §3 `schedule`：「纯时间语义；提醒外挂 infra 的 XXL-Job + 通知，表不自带 notify 字段」 | 提醒**既无 UI 也无接口**；首页"最近提醒"格只是日程过滤结果 | `OverviewView.vue:554-575`（由 `openSchedules` 现算，非提醒数据）；`src/api/schedule.ts` 无 reminder 导出 |
| §3 `attendance`：考勤打卡 → 工时核算 | 打卡 ✅、工时表 ✅ | `AttendanceToday.vue:96`、`AttendanceView.vue:135` |
| §3 `attendance`：周结算 **>30h** | 只在展示层算门槛，**无结算触发** | 进度计算 `AttendanceWeekTable.vue:34-55`；`POST /week/settle` 无导出 |
| §3 `attendance`：请假 | **只有展示，没有申请** | `AttendanceView.vue:262 :leaves="mockLeaves"`；`AttendanceSide.vue:8` 注释"侧栏只读" |
| §3 `attendance`：值日 | **只有展示，没有排班** | `AttendanceView.vue:112 dutyRows = ref(mockDutyRows)`，全文件无 duty API 调用 |
| §3 `procurement`：发起 / 审批 + 发票上传与管理 | 发起 ⚠️（能填写、能存库，但**提交动作不触发审批**）；审批 🎭；发票上传/下载 ❌ | `ProcurementView.vue:250-271`（提交只 create）、`ProcurementDetail.vue:217-230`（发票只读本地字段）、`ProcurementDetail.vue:260`（"真实节点要等流程引擎接上后替换"） |
| §3 `procurement`：接 BPM 组长批复 | 无 BPM 调用；审批轨迹是写死样例 | `ProcurementView.vue:90 mockApprovalTrails[active.value.id]`；`src/mock/procurement.ts:231` 注释自述"页面用这组 mock 展示'轨迹长什么样'" |
| §3 `procurement`：含金额、编号 | 金额前端算 ✅；单据号**前端拼**（`season-catAbbr-seq`），与后端生成规则重复 | `src/api/procurement-rules.ts`（纯前端镜像）、`ProcurementView.vue:303-313` |
| §3 `procurement`：**报销不做** | 未实现，符合边界 | — |
| §4 鉴权：`/system/auth/login` 自持账号 | ✅ | `src/stores/user.ts` + `LoginView.vue` |
| §4 账号状态：增加「退休」态，只可读本人数据、可恢复 | 前端只做**透传与展示**，无任何只读约束逻辑 | `src/stores/user.ts:35,46`（注释自述"退休态标记随鉴权方案 Phase 5 落地"）；全站无 `isRetired` 守卫 |
| §5 `@PreAuthorize('foray:xxx:yyy')` | **前端不按权限隐藏任何入口**：有权限信息却不消费 | `getPermissionInfoApi` 被调用（`src/stores/user.ts:9`），但 `src/views/**` 中 grep `hasPermission` 零命中 |
| frontend.md §1 暗黑主题 / Bento / 可拖拽持久化 | ✅ 首页拖拽 + Alt+方向键 + localStorage 持久化是真的 | `OverviewView.vue:300-335`、`src/views/overview/layout.ts:18-19` |
| frontend.md §3 首页 Bento 自定义总览 | 布局是真功能，**数据全是 mock** | `OverviewView.vue:35-42`（导入 7 个 mock 常量）、`:482`、`:622-623`（"待我审批 N 张、合计 X"来自 `mockPendingApprovals`） |
| frontend.md §3 schedule（日历 / 看板） | ✅ 月/周/看板三视图完成度高，但数据是常量 | `ScheduleView.vue:74`、`ScheduleBoard.vue:216-219`（自述"拖拽只在这个页面里挪位置，不会改到库里的优先级"） |
| frontend.md §3 attendance（工时表） | ✅ 周表/历史/今日卡完成度高 | `AttendanceWeekTable.vue`、`AttendanceHistory.vue` |
| frontend.md §3 procurement（单据流） | ⚠️ 列表/看板/详情/表单齐全，流转是本地状态机 | `src/views/procurement/helpers.ts:77-120` |

**表 B 结论**：`backend.md` 三个自建模块 + 鉴权共 **9 条核心业务能力**，前端可闭环的只有「打卡」与「账号登录」**2 条（22%）**；「周结算 →30h」只有展示没有结算；「请假」「值日」「日程维护」「采购审批」「发票管理」「通知」「退休只读」「权限隐藏」**8 项完全没有或只有皮**。

---

## 表 C：假功能清单（最危险）

> 判定标准：用户点击后**产生了"已完成"的反馈**（成功 toast / 状态变色 / 列表出现新行），但**服务端没有任何变更**，或者变更与用户预期不符。这一类比"没有按钮"危险得多，因为它会在后端接入后继续骗人，并且让联调测试误判通过。

| # | 页面 file:line | 看上去能做什么 | 实际做了什么 | 后果 |
|---|---|---|---|---|
| C1 | `src/views/schedule/ScheduleDetail.vue:100-107`（按钮由 `ScheduleDetail.vue` 模板渲染；`cancellable` 判定 `:93-98`） | 点「取消这条日程」取消日程 | 只 `ElMessage` 提示"取消接口接好后才会生效…不会改动库里的记录"。`cancelScheduleApi` 虽在 `src/api/schedule.ts:128` 定义，**全仓零调用** | 用户以为取消了，实际日程照常；若同时有提醒任务，提醒仍会推送 |
| C2 | `src/views/schedule/ScheduleView.vue:185-187`（页头主按钮）+ `:287-288`（空态按钮 `action-text="新建日程"`） | 新建日程 | 只 `ElMessage` "新建日程的表单在下一阶段接入" | **日程模块无法新增任何数据**——这是 3 大业务域里唯一一个连"写入口"都不存在的模块 |
| C3 | `src/views/procurement/ProcurementView.vue:257-258` + `:261-267` | 在新建表单里点「提交审批」 | 只调用 `createProcurementApi(payload)`（草稿语义），**从不调用 `submitProcurementApi`**（`:210` 的 api 表里的 `submit` 分支仅服务详情页的 `runAction`，而 `helpers.ts:88-93` 把 status=0 的"提交审批"映射到 `key:'submit'`… 但详情页同样只发 create 路径外的动作，且 `ProcurementCreate.vue:176-179` 把 `action:'submit'` 传给父组件后父组件在 `onCreateSubmit` 中丢掉了 `action` 的业务含义）。随后弹 toast "已提交，组长会收到审批提醒。" | **最危险**：单据被存成 `businessStatus: 0` 草稿（`ProcurementView.vue:296-300`），组长永远收不到审批任务；用户看到"已提交"，后端库里是草稿 |
| C4 | `src/views/procurement/ProcurementView.vue:90` + `ProcurementDetail.vue:240-260` | 详情页「审批轨迹」显示谁在哪一步批了 | `trail` 恒取 `mockApprovalTrails[active.value.id]`，后端 `page/get` 不返回该字段；无任何 BPM 调用 | 审批历史是**编造的**。联调时"轨迹看起来对"会让 BPM 未接线的缺陷被掩盖 |
| C5 | `src/views/overview/OverviewView.vue:622-623` + `:1081` | 首页「在途采购」卡片显示"待我审批 N 张、合计 ¥X" | 数字来自 `mockPendingApprovals` 常量；点进去也没有审批入口 | 用户看到一个**恒定不变**的待办数字，且无法处理它 |
| C6 | `src/views/attendance/AttendanceView.vue:197-206` | 点周表某一天 → 补卡 | 只弹"补卡：… 补卡表单在下一阶段接入"；`POST /punch/{id}/correction` 在 `src/api/attendance.ts` 无导出 | 漏打卡无法修正，工时核算结果无法被纠正 |
| C7 | `src/views/overview/OverviewView.vue:366-368`（`goTodoCreate`）+ `:516-523`（`toSchedule`） | 待办卡「新建」、日程条目点击进详情 | 均只 `ElMessage` 信息条 | 首页所有"点进去"的路径都是**死路**，没有一条能跳到日程/采购的对应记录 |
| C8 | `src/views/procurement/ProcurementBoard.vue`（拖拽，配合 `ProcurementView.vue:53,70-73`） | 看板里把单据拖到别的列 | 拖拽只改本地 `filter`/视觉分组；状态筛选也全在前端（`page` 调用不带 status 参数，`ProcurementView.vue:139`） | 拖完以为状态变了，刷新即回原样 |
| C9 | `src/views/schedule/ScheduleBoard.vue:31-37,98-108,216-219` | 日程看板拖拽排序 = 调优先级 | 只改 `localOrder`，不持久化；页脚自述"不会改到库里的优先级" | 与 C8 同类：拖拽语义在 UI 上成立、在数据上不成立 |
| C10 | `src/views/attendance/AttendanceView.vue:112,262` | 侧栏列出「我的请假」「今日/本周值日」 | 恒绑 `mockLeaves` / `mockDutyRows`，**完全没有 API 调用**（哪怕后端不可达也不会报错，因为压根没请求） | 请假与值日永远是同一份样例；用户以为"我没有请假记录" |

**附注（非假功能但同样会被误判为"已对接"）**：`src/views/attendance/AttendanceView.vue:141-144`、`src/views/procurement/ProcurementView.vue:140-141`、`src/views/schedule/ScheduleView.vue:74` 都有**请求失败静默回落 mock** 的逻辑。后端 500 或 401 时页面照常渲染样例数据、只显示一行"演示数据"提示（`AttendanceView.vue:121`、`ProcurementView.vue:129`）。联调时**必须先关掉这条回落**（或在 `import.meta.env.DEV` 下 throw），否则"页面不报错"会被误读成"接口通了"。

---

## 完全缺失的功能

按「用户完全找不到入口」计：

1. **通知中心** —— `/system/notify-message/*` 全无入口。`src/layout/ShellTopbar.vue` 只有汉堡键与页名；桌面端 `src/layout/AppShell.vue:134` 干脆没有顶栏。未读数徽标、标记已读、全部已读、消息列表 4 个能力全缺。
2. **审批中心 / BPM 操作** —— `PUT /bpm/task/approve`、`/reject`、`/todo-page` 全无对应页面或路由。`src/router/index.ts` 只有 `/login /overview /schedule /attendance /procurement` 与 404（`:12-50`），**没有任何详情子路由**。采购提交后组长在系统里无处审批。
3. **日程维护** —— 新建 / 编辑 / 改时间 / 改参与人 / 删除，五项全缺（`src/api/schedule.ts` 只有 5 个只读+取消函数，且取消未接线）。
4. **日程提醒** —— `/foray/schedule/reminder` 4 个端点全无导出、无 UI。
5. **请假申请 / 撤回** —— `POST /attendance/leave`、`DELETE /leave/{id}` 无入口；`GET /leave/my-page` 定义了却没调用。
6. **值日排班 / 撤班** —— `POST /attendance/duty`、`DELETE /duty/{id}`、`GET /duty/page` 无入口；`GET /duty/list` 定义了却没调用。
7. **补卡申请** —— `POST /punch/{id}/correction` 无导出（`ForayAttendancePunchController.java:68` 后端是 `@PostMapping("/{id}/correction")`，注意**不是 PUT**，用户给的清单此处与后端不符）。
8. **全公司打卡/请假/值日的管理视图** —— `punch/page`、`leave/page`、`duty/page` 全缺；考勤模块只有"我的"视角。
9. **周结算触发与结算日志** —— `POST /week/settle`、`GET /week/settlement-log/page` 无入口；`AttendanceHistory.vue` 仅展示 versions。
10. **考勤规则查看** —— `GET /attendance/rule` 无入口（30h 门槛在页面里是硬编码概念，读不到服务端配置）。
11. **发票上传 / 编辑 / 删除 / 下载** —— 4 个端点全缺；`ProcurementDetail.vue:217-230` 展示的是 `record.invoices`，而该字段后端根本不返回。
12. **采购批量删除 / 单条删除** —— `delete-list` 无导出；`delete` 有导出但无 UI（`helpers.ts` 注释写着"0 草稿 → 编辑 / 提交 / 删除"却在 `:77-120` 没实现删除动作）。
13. **权限驱动的入口可见性** —— 有 `get-permission-info` 却不消费；任何角色进任何页面都看到全部按钮（后端 `@PreAuthorize('foray:schedule:create')` 等会 403，前端会弹出无意义的失败 toast）。
14. **退休账号只读约束** —— `src/stores/user.ts:46` 只是把 `retired` 透传，全站没有任何一处用它禁用按钮或隐藏写操作。
15. **全局错误边界 / 404 之外的错误页** —— 全仓 grep `onErrorCaptured|errorHandler` 零命中；`src/views/error/NotFoundView.vue` 存在但仅接 `:pathMatch`。

---

## 视觉规范符合度

抽查范围：`src/styles/design-tokens.css`、`src/styles/element-theme.css`、`src/views/overview/OverviewView.vue`、`src/views/schedule/ScheduleView.vue` + `ScheduleMonth.vue`、`src/views/attendance/AttendanceWeekTable.vue`、`src/views/procurement/ProcurementDetail.vue`、`src/views/login/LoginView.vue`、`src/views/error/NotFoundView.vue`。

| 检查项（frontend.md §2 / design-brief §9） | 结果 | 证据 |
|---|---|---|
| 三层深灰 `#1c1c1e/#2c2c2e/#3a3a3c` | ✅ 完全一致 | `src/styles/design-tokens.css:16-19` |
| 系统色 蓝/绿/橙/红 | ✅ 完全一致，且只作状态不作装饰 | `design-tokens.css:46-49`；`:50-53` 状态别名 |
| 侧栏 240px + `rgba(28,28,30,.8)` + blur 40px | ✅ | `design-tokens.css:67-68`（`--blur-glass: blur(40px)`）、`:125`（`--layout-sidebar-width: 240px`） |
| 卡片**不透明**，毛玻璃只用于侧栏/浮层 | ✅ 规则写在 token 注释里并被遵守 | `design-tokens.css:18`；抽查的 `ScheduleView.vue`/`ProcurementDetail.vue` scoped 样式无 `backdrop-filter` |
| 分隔线 1px 白 8%–12% | ✅ | `design-tokens.css:41-42`（0.08 / 0.12） |
| 字体：衬线标题 / 无衬线正文 / SF Mono 数值 | ✅ | `design-tokens.css:75-79` |
| 动效 200ms ease-out、**仅改颜色** | ✅ 抽查 7 处 `transition:` 声明，全部只列 `background-color / border-color / outline-color`，无 `all`、无位移缩放 | `ProcurementBoard.vue:239-241`、`DsBentoCard.vue:132-135`、`DsDragHandle.vue:125`、`DsSegmentedControl.vue:133`、`ScheduleBoard.vue:243`、`ScheduleChip.vue:119`、`OverviewMenu.vue:191` |
| `prefers-reduced-motion` | ✅ token 层统一压时长 | `design-tokens.css:194` |
| compact 行高 44px / 字级 11–17 / 4px 栅格 | ✅ 抽查页面无一例 >17px | grep `font-size: (18|19|2x|3x)px` 在 `src/views` 与 `src/components` 零命中；`LoginView.vue:157-209`、`NotFoundView.vue:54,67` 全用 token 变量 |
| 不写裸 hex（硬约束 1） | ✅ 抽查 `src/views` 无绕过 token 的裸 hex | `grep -rn "#[0-9a-fA-F]{6}" src/views` 排除 `var(--…)` 后**零命中** |
| Element Plus 不破坏暗色主题 | ✅ 有完整映射层，且 `<html class="dark">` 在 HTML 内联与 `src/main.ts:27-28` 双保险 | `src/main.ts:18-19`（先引入 EP 原生 CSS + dark css-vars，再被 `element-theme.css` 覆写）；`src/styles/element-theme.css:147-215`（primary→`--color-blue`、bg→`--color-surface`、text 五级、border→`raised`）；`index.html:2,11-19` |
| 空态 | ✅ 抽查页面均有，且文案分场景 | `OverviewView.vue:811,881,999,1066`、`AttendanceHistory.vue:86`、`ScheduleView.vue:285-288`、`ProcurementList.vue:43-45` |
| 加载态 | ✅ 骨架/`aria-live` | `ScheduleView.vue:251`（`.skeleton` + `aria-live="polite"`）、`AttendanceView.vue`、`ProcurementView.vue`、`ProcurementList.vue`、`AttendanceHistory.vue` 均含 loading |
| 错误态 | ⚠️ **唯一明显缺口** | 全仓仅 13 处 `catch`/error toast；且**每处 `catch` 都回落 mock 而非报错**（`AttendanceView.vue:141-144`、`ProcurementView.vue:140-141`、`AttendanceView.vue:169-171`）。用户无法区分"服务端挂了"与"本来就没数据"，只有一行灰色提示（`AttendanceView.vue:121`、`ProcurementView.vue:129`） |

**视觉小结**：视觉层**高完成度、基本零违约**——token 单真源、EP 覆写层彻底、动效降级到位、字级与行高守约、无裸 hex。唯一实质缺陷是**错误态被 mock 回落吞掉**，这既是视觉问题也是联调风险（见表 C 附注）。

`foray-ui/docs/` 侧另有 `design/review-report.md`（690 行）与 `frontend-delivery-t3..t10.md`，记载的是**视觉/可访问性返工**（如 `frontend-delivery-t10.md` 的 B1/B2/B3：页头右对齐、拖拽后焦点丢失、月历日期竖排），全部是表现层问题，**没有一份文档审计过"功能是否真的接了后端"**——这直接解释了为什么视觉分很高而业务分为零。

---

## 联调优先级建议

按「阻塞其他工作的程度 × 用户可感知的欺骗程度」排序，建议按下表推进，**不要按模块顺序推**。

### P0 — 必须先做，否则联调结果不可信（0.5 人日）

1. **拆掉失败回落 mock 的静默路径，改为显式错误态。**
   涉及 `src/views/attendance/AttendanceView.vue:141-144,169-171`、`src/views/procurement/ProcurementView.vue:140-141`、`src/views/overview/OverviewView.vue:35-42`。
   做法：错误时展示 `DsEmptyState` 的错误态 + 重试按钮；mock 只在 `import.meta.env.DEV && VITE_USE_MOCK==='true'` 时启用，生产构建里把 `src/mock/index.ts:102 USE_MOCK` 默认改 `false`。
   *不做这条，后面所有联调都可能"看起来通了"。*

2. **把 `USE_MOCK` 从常量改为环境变量**，避免上线即演示数据。

### P1 — 三个业务域里唯一的写阻塞点（1.5 人日）

3. **日程：接线新建 + 改期 + 取消 + 删除。**
   - 新增 `src/api/schedule.ts` 的 `createScheduleApi / updateScheduleApi / updateScheduleTimeApi / updateParticipantsApi / deleteScheduleApi`（后端已就绪，`ForayScheduleController.java:75-119`）。
   - 把 `ScheduleView.vue:74` 的 `mockSchedules` 换成 `getSchedulesInRangeApi`（函数已存在，`src/api/schedule.ts:116`）。
   - 接上 `ScheduleDetail.vue:100-107` 的取消按钮到已存在的 `cancelScheduleApi`。
   - **优先级理由**：日程是首页"待办/提醒"两格的数据源，日程不真，首页永远真不了。

4. **采购：提交动作必须真调 `submitProcurementApi`。**
   - 在 `ProcurementView.vue:250-271` 的 `onCreateSubmit` 里按 `action` 分流：`'draft'` → create/update；`'submit'` → create/update 后再 `submitProcurementApi(新id)`（`src/api/procurement.ts:160` 已定义）。
   - 采纳服务端返回：删除 `applyLocalSave` 里前端自造 id 与 `formatApplicationNo`（`ProcurementView.vue:279-315`），改用 create 返回的真实 id + `getApplication` 回读。
   - 否则组长永远收不到审批，BPM 无法联调。

### P2 — 打通审批闭环（2 人日）

5. **新增审批入口 + BPM 接线**：`GET /bpm/task/todo-page`（首页"在途采购"卡改读它）、`PUT /bpm/task/approve`、`PUT /bpm/task/reject`。先做一个 `/approval` 路由页（现在 `src/router/index.ts` 只有 5 条路由），再考虑把审批内嵌到采购详情。同时把 `ProcurementView.vue:90` 的审批轨迹换成 `/bpm/task/list-by-process-instance-id`。

6. **采购详情接发票**：`POST /invoice/upload`（multipart）+ `GET /invoice/page?applicationId=` 替代 `ProcurementDetail.vue:66` 的 `props.record?.invoices`；补下载与删除。

### P3 — 考勤补齐（2 人日）

7. 补卡：`POST /punch/{id}/correction`（**注意是 POST 不是 PUT**，`ForayAttendancePunchController.java:68`），替换 `AttendanceView.vue:197-206` 的 toast。
8. 请假：`POST /attendance/leave`（**无 `/create` 后缀**，`ForayAttendanceLeaveController.java:43`）+ `GET /leave/my-page` 替换 `AttendanceView.vue:262` 的 `mockLeaves`。
9. 值日：`POST /attendance/duty` + `GET /duty/list` 替换 `AttendanceView.vue:112` 的 `mockDutyRows`；`GET /duty/page` 做排班日历。
10. 周结算：`POST /week/settle` + `GET /settlement-log/page`；`GET /rule` 替换页面里的 30h 硬编码概念。
11. 修正 `AttendanceView.vue:136` 的 `getWeekVersionsApi(1, …)`：userId 写死 1，应从 `userStore` 取当前用户。

### P4 — 组织级能力（1.5 人日）

12. **通知中心**：`GET /notify-message/my-page` + `get-unread-count`（轮询或 SSE）+ `update-read` / `update-all-read`。入口应放在 `ShellTopbar.vue`（移动）与 `AppShell.vue` 桌面头部（当前桌面端无顶栏，需要先补一个最小头部）。
13. **权限驱动 UI**：消费 `getPermissionInfoApi` 的结果，用 `foray:schedule:create` 等权限码控制按钮可见性，否则后端 `@PreAuthorize` 会 403，前端只能弹无意义的失败 toast。
14. **退休态只读**：`src/stores/user.ts:46` 的 `retired` 要真正用于禁用写操作按钮，否则与 backend.md §4 冲突。

### 另需与后端对齐的口径问题

- `AttendanceView.vue:136` 的 `getWeekVersionsApi(1, …)` 硬编码 userId，与多用户场景冲突。
- `ProcurementView.vue:139` 只拉 `pageSize: 50` 且不带任何筛选，超过 50 单后**看不到新单**；状态筛选全在 `:70-73` 前端做。
- `src/api/procurement-rules.ts` 在前端复制了单据号生成规则，与后端生成逻辑重复；应收敛为"服务端返回什么就展示什么"。
- 用户提供的端点清单中 `/foray/attendance/punch` 的补卡写作 `PUT /{id}/correction`，**后端实为 `POST /{id}/correction`**（`ForayAttendancePunchController.java:68`），联调前需以源码为准。