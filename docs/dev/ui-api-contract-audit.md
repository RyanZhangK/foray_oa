# 前后端接口契约审计

- 审计对象：`foray-ui` 前端 API 层 vs `yudao-module-foray-schedule` / `-attendance` / `-procurement` 后端实现
- 后端实例：`http://192.168.15.163:18080`（nginx → 容器 48080）
- 审计方式：源码逐字段比对 + NAS 真实探测（只读 GET + 故意错误方法的 405 探测，未创建任何数据）
- 前端 API 函数总计 **22 个**；后端受审计端点 **36 个**

---

## 结论摘要

> 按严重程度排序。前 3 条已全部在 NAS 上实测复现，附带原始返回。

### 1. ❌ 日程模块整个是 mock，`src/api/schedule.ts` 5 个函数**一个都没被调用**

`foray-ui/src/views/schedule/ScheduleView.vue:68-80` 的 `loadMock()` 直接 `mockSchedules.filter(...)`，
`watch([view, anchor, weekStart], loadMock, { immediate: true })`（:81）在视图挂载时就走本地数据。
`getSchedulesInRangeApi` / `getScheduleSummaryApi` / `getSchedulePageApi` / `getScheduleApi` / `cancelScheduleApi`
全部没有调用点（`grep -rn "getSchedulesInRangeApi\|getScheduleSummaryApi" foray-ui/src` 只命中 `api/schedule.ts` 自身）。
"新建日程"按钮 `onCreate()`（:184-186）直接弹「下一阶段接入」。
**后果**：即使把 5 个函数接上，`list-by-time-range` 和 `summary` 也会立刻 400（见第 2 条）。日程功能实际不可用。

### 2. ❌ `list-by-time-range` / `summary` 的时间参数格式与前端不符，接上就 400

后端 `ForayScheduleController.java:151-152` 与 `:179-180` 用裸 `@RequestParam("rangeStart") LocalDateTime`，
**没有 `@DateTimeFormat`**，靠全局 Converter，只认 ISO `2026-12-01T00:00:00`；
前端 `src/utils/format.ts:27 toLocalDateTime()` 产出的是**空格分隔** `2026-12-01 00:00:00`。
实测（探测 D）：

```
GET /admin-api/foray/schedule/list-by-time-range?rangeStart=2026-12-01%2000:00:00&rangeEnd=2026-12-31%2023:59:59
{"code":400,"msg":"请求参数类型错误:Method parameter 'rangeStart': Failed to convert value of type
 'java.lang.String' to required type 'java.time.LocalDateTime'; ... for value [2026-12-01 00:00:00]"}
```

同一对参数换 ISO 即 200。而 `/foray/schedule/page`（`ForaySchedulePageReqVO.java:54,59` 有 `@DateTimeFormat`）
空格分隔**可以**通过（探测 M code 0）——所以「日程页能查、日程视图查询就炸」会非常迷惑。

### 3. ❌ 考勤「我的打卡」按周过滤永远 400，打卡卡片恒为假数据

`foray-ui/src/views/attendance/AttendanceView.vue:165` 传
``punchTime: [`${weekStartIso.value} 00:00:00`, `${toISODate(...)} 23:59:59`]``（空格）；
后端 `ForayAttendancePunchPageReqVO.java:29-30` 只有 `@JsonFormat`、**没有 `@DateTimeFormat`**，
GET query 上的数组走 Spring Converter，`@JsonFormat` 不生效。实测（探测 B）：

```
GET .../punch/my-page?punchTime=2026-11-30%2000:00:00&punchTime=2026-12-06%2023:59:59
{"code":400,"msg":"请求参数不正确:Failed to convert property value of type 'java.lang.String[]'
 to required type 'java.time.LocalDateTime[]' for property 'punchTime'; ...
 for value [2026-11-30 00:00:00]"}
```

`loadPunches()` 的 `catch`（:167-169）把异常静默吞成 `punches.value = mockPunches`，
所以**页面不报错、只是永远显示演示打卡**。用 ISO 传参则 code 0 正常（探测 J）。

### 4. ❌ `week/my` 不传 `weekStart` 直接 500，与后端自己的 `@Parameter("不传默认本周")` 矛盾

`ForayAttendanceWeekController.java:58-61` 声明 `required = false`、文档写"不传默认本周"，
但 `ForayAttendanceWeekServiceImpl.java:330-331` → `ForayAttendanceCalculator.weekStartOf(null)`
在 `ForayAttendanceCalculator.java:105-106` 抛 `IllegalArgumentException("日期不能为空")`。实测（探测 A）：

```
GET /admin-api/foray/attendance/week/my   →   {"code":500,"msg":"系统异常","data":null}
GET /admin-api/foray/attendance/week/my?weekStart=2026-12-03   →   {"code":0, ...}
```

`ForayAttendanceWeekServiceImpl.java:203-205` 的 `settleWeek` 里有 `weekStart == null` 判断，
说明作者知道这个问题，但 `getMyWeek` 漏了同一道防护。前端 `attendance.ts:92-94` 目前总会传值绕过去了，
但任何漏传都变成 500。

### 5. ❌ 采购单据 `createTime` 是**毫秒数字**，前端三处按字符串处理

采购模块所有 RespVO（`ProcurementApplicationRespVO.java:56`、`ProcurementInvoiceRespVO` 等）的
`LocalDateTime` 字段**没有一个带 `@JsonFormat`**；而全局配置 `foray-server/src/main/resources/application.yaml:21`
是 `write-dates-as-timestamps: true`，`TimestampLocalDateTimeSerializer.java:60` 在缺注解时
`gen.writeNumber(...toEpochMilli())`。实测（探测 H）：

```
"createTime":1796184136000     ← int，不是 "2026-12-02 11:14:07"
```

对比日程模块同一字段返回 `"createTime":"2026-12-02 11:14:07"`（`ForayScheduleRespVO.java:104` 有 `@JsonFormat`）。
前端受害者：`ProcurementBoard.vue:44` `(b.createTime ?? '').localeCompare(a.createTime ?? '')`
——数字没有 `.localeCompare`，排序直接 `TypeError`；`ProcurementList.vue:71` 的 `formatDays()`、
`ProcurementBoard.vue:118` 的 `formatWaited()` 会算出 `NaN` 天。
（`utils/format.ts:16` 的 `toDate()` 本身支持数字→Date，所以 `formatDateTime()` 是好的——问题只在直接当字符串用的那几处。）

---

## 逐接口对照表

### 基础（request.ts / auth.ts）

| # | 前端函数 | 方法+路径 | 后端真实 | 状态 | 问题 |
|---|---|---|---|---|---|
| 1 | `loginApi` `auth.ts:45` | POST `/system/auth/login` | `AuthController`（yudao 框架） | ✅一致 | 实测 code 0，返回 `data.accessToken` |
| 2 | `refreshTokenApi` `auth.ts:49` | POST `/system/auth/refresh-token` | 框架端点存在 | ✅一致 | — |
| 3 | `logoutApi` `auth.ts:53` | POST `/system/auth/logout` | 框架端点存在 | ✅一致 | — |
| 4 | `getPermissionInfoApi` `auth.ts:57` | GET `/system/auth/get-permission-info` | 框架端点 | ⚠️警告 | 实测 `permissions` 数组含空串 `""` 元素；前端若用它渲染按钮会多出空权限项，建议过滤 |
| 5 | `request.ts:60-64` 拦截器 | 统一头 | — | ✅一致 | `Authorization` + `tenant-id: 1` 与后端要求一致 |

### 日程（schedule.ts）—— 注意：**页面上一个都没调用**

| # | 前端函数 | 方法+路径 | 后端真实 | 状态 | 问题 |
|---|---|---|---|---|---|
| 6 | `getSchedulePageApi` `schedule.ts:112` | GET `/foray/schedule/page` | GET `ForayScheduleController.java:136` | ✅一致 | 路径/方法/字段全对齐；`rangeStart` 空格分隔也能过（VO 有 `@DateTimeFormat`）。**未被页面调用** |
| 7 | `getSchedulesInRangeApi` `schedule.ts:116` | GET `/foray/schedule/list-by-time-range` | GET `:144` | ❌不匹配 | 时间参数格式：前端空格 vs 后端只认 ISO，实测 400 |
| 8 | `getScheduleSummaryApi` `schedule.ts:120` | GET `/foray/schedule/summary` | GET `:177` | ❌不匹配 | 同上，实测 400 |
| 9 | `getScheduleApi` `schedule.ts:124` | GET `/foray/schedule/get` | GET `:126` | ✅一致 | 实测 code 0，字段完整 |
| 10 | `cancelScheduleApi` `schedule.ts:128` | PUT `/foray/schedule/cancel` | PUT `:107` | ✅一致 | body `{id}` 对应 `ForayScheduleCancelReqVO.id` `@NotNull`，匹配 |

日程 **响应字段**逐项核对（`ScheduleVO` `schedule.ts:52-81` vs `ForayScheduleRespVO`）：

| 前端字段 | 后端字段 | 状态 |
|---|---|---|
| `id,name,description,type,projectId` | `ForayScheduleRespVO:34-46` | ✅ |
| `startDate,endDate` (`string`) | `:49,:56` `LocalDate` → `"2026-12-03"` | ✅ |
| `startTime,endTime,startAt,endAt` | `:53,:60,:64,:68` `@JsonFormat` → `"2026-12-05 08:00:00"` | ✅ |
| `allDay,precision,status,displayStatus,priority,ownerUserId,sort` | `:71-89` | ✅ |
| `participants[]{userId,role,roleName}` | `:109-118` | ✅ |
| `canEdit` (`boolean`) | `:98` `Boolean` | ✅ |
| `currentUserRole?: string` `schedule.ts:78` | `:95` **`Integer`** | ⚠️警告 类型不符，运行时是 number（实测 `"currentUserRole":1`） |
| `reminders?` `schedule.ts:79` | `:101` 恒为 `null` | ⚠️警告 后端 `buildRespVO` 从不赋值 reminders（实测 `"reminders":null`） |
| `createTime?` | `:105` `@JsonFormat` | ✅ |

### 考勤（attendance.ts）

| # | 前端函数 | 方法+路径 | 后端真实 | 状态 | 问题 |
|---|---|---|---|---|---|
| 11 | `getMyWeekApi` `attendance.ts:92` | GET `/foray/attendance/week/my` | GET `ForayAttendanceWeekController.java:56` | ⚠️警告 | 路径/方法/响应字段全对；**不传 `weekStart` 时后端 500**（探测 A）。前端当前总传值，功能可用 |
| 12 | `getWeekPageApi` `attendance.ts:96` | GET `/foray/attendance/week/page` | GET `:65` | ❌不匹配 | 响应**不是** `AttendanceWeekVO`：后端直接返回 `ForayAttendanceWeeklySummaryDO` 分页（`ForayAttendanceWeekServiceImpl.java:346-355`），`settled/summaryId/requiredHours/settledAt/days/leaveDates/dutyUserIds` **全为 null**（探测 F）；传 `weekStartDate` 时 SQL `BETWEEN` 单值报 500（探测 G）。**当前无调用点** |
| 13 | `getWeekVersionsApi` `attendance.ts:109` | GET `/foray/attendance/week/versions` | GET `:78` | ❌不匹配 | 同样返回 `DO` 而非 `AttendanceWeekVO[]`，`settled`/`requiredHours` 恒 null |
| 14 | `getMyPunchPageApi` `attendance.ts:127` | GET `/foray/attendance/punch/my-page` | GET `ForayAttendancePunchController.java:47` | ❌不匹配 | `punchTime` 数组空格分隔 → 400（探测 B）；ISO 正常（探测 J）。页面 catch 静默降级成 mock |
| 15 | `getMyLeavePageApi` `attendance.ts:141` | GET `/foray/attendance/leave/my-page` | GET `ForayAttendanceLeaveController.java:59` | ✅一致 | `leaveDate=yyyy-MM-dd` 实测 code 0，这是唯一格式正确的日期数组参数（`@JsonFormat(pattern="yyyy-MM-dd")` + LocalDate 默认解析器恰好兼容） |
| 16 | `getDutyOfDayApi` `attendance.ts:145` | GET `/foray/attendance/duty/list` | GET `ForayAttendanceDutyController.java:63` | ✅一致 | 实测 `{"dutyDate":"2026-12-03","mode":null,"userIds":[]}`，`AttendanceDutyDayVO` 对齐；`mode` 前端已声明可空 |
| 17 | `punchApi` `attendance.ts:150` | POST `/foray/attendance/punch` | POST `ForayAttendancePunchController.java:40` | ✅一致 | 无子路径，body `{clientRequestId,punchType}` 与 `PunchCreateReqVO` 对齐 |

考勤响应字段差异：

| 前端字段 | 后端真实 | 状态 |
|---|---|---|
| `AttendanceWeekVO.settled/summaryId/requiredHours/settledAt` `attendance.ts:51-64` | `ForayAttendanceWeekRespVO` 有这些字段，**但只有 `week/my` 会赋值**（`ForayAttendanceWeekServiceImpl.java:368-380`）；`week/page`、`week/versions` 恒 null | ❌ |
| `AttendanceDayVO.workedMinutes?` `attendance.ts:17` | `ForayAttendanceWeekRespVO.DayRow` **没有 `workedMinutes`** 字段 | ⚠️警告 前端声明了不存在的字段 |
| `AttendancePunchVO` 全字段 | `ForayAttendancePunchRespVO` | ✅ |
| `AttendanceLeaveVO` 全字段 | `ForayAttendanceLeaveRespVO` | ✅ |

### 采购（procurement.ts）

| # | 前端函数 | 方法+路径 | 后端真实 | 状态 | 问题 |
|---|---|---|---|---|---|
| 18 | `getProcurementPageApi` `procurement.ts:137` | GET `/foray/procurement/application/page` | GET `ProcurementApplicationController.java:118` | ⚠️警告 | 路径/方法/`createTime` 查询参数（字符串区间，探测 I code 0）全对；**响应 `createTime` 是毫秒数字** |
| 19 | `getProcurementApi` `procurement.ts:141` | GET `.../get` | GET `:105` | ⚠️警告 | 字段齐全（实测 items 有 id/amount），`createTime` 同样是数字 |
| 20 | `createProcurementApi` `procurement.ts:146` | POST `.../create` | POST `:74` | ⚠️警告 | 返回 `Long`（单据 id），前端 `ProcurementItemSaveVO.id?`（`procurement.ts:105`）后端**无此字段**，会被静默丢弃；后端 `ProcurementApplicationSaveVO` 无任何 `@NotNull` |
| 21 | `updateProcurementApi` `procurement.ts:151` | PUT `.../update` | PUT `:81` | ✅一致 | body 结构对齐 |
| 22 | `deleteProcurementApi` `procurement.ts:155` | DELETE `.../delete?id=` | DELETE `:89` | ✅一致 | — |
| 23 | `submitProcurementApi` `procurement.ts:160` | POST `.../submit` | POST `:128` | ⚠️警告 | 后端返回 `CommonResult<String>`（流程实例 id），前端声明 `post<boolean>` |
| 24 | `cancelProcurementApi` `procurement.ts:165` | POST `.../cancel` | POST `:135` | ✅一致 | — |
| 25 | `purchaseProcurementApi` `procurement.ts:170` | POST `.../purchase` | POST `:143` | ✅一致 | — |
| 26 | `closeProcurementApi` `procurement.ts:175` | POST `.../close` | POST `:151` | ✅一致 | — |
| 27 | `getProcurementInvoicePageApi` `procurement.ts:179` | GET `/foray/procurement/invoice/page` | GET `ProcurementInvoiceController.java:103` | ⚠️警告 | 实测 code 0 total 0；`invoiceDate`(LocalDate)/`createTime` 同样无 `@JsonFormat` → 数字 |
| 28 | `ProcurementView.vue:140` mock 兜底 | — | — | ⚠️警告 | `page.list?.length ? page.list : structuredClone(mockProcurements)`：真实模式下**空列表会显示 8 条假数据** |
| 29 | `ProcurementView.vue:310` 本地新建时间 | — | — | ⚠️警告 | `new Date().toISOString().replace('T',' ').slice(0,19)` 产生 **UTC 时间**，比北京时间少 8 小时 |

`procurement-rules.ts`：纯前端常量镜像（单据号规则），无 HTTP 调用，✅ 无需比对。

---

## 不匹配详情

### ❌ M1 日程视图数据源未接后端

- **前端**：`foray-ui/src/views/schedule/ScheduleView.vue:68-81`
  ```ts
  /** mock 模式：直接取本地数据；接后端后换成 getSchedulesInRangeApi */
  function loadMock() { ... mockSchedules.filter(...) }
  watch([view, anchor, weekStart], loadMock, { immediate: true })
  ```
  `:184-186` `onCreate()` 只弹「新建日程的表单在下一阶段接入」。
- **后端**：`ForayScheduleController.java:136 / :144 / :177` 三个查询端点 + `:75` create 均已就绪。
- **实际表现**：日程页永远显示 `src/mock/schedule.ts` 的假数据，后端 1 条真实日程（id=3「更新测试」）从不出现。
- **修复**：`activeRange` 已在 `:59-66` 算好，直接换成
  `getSchedulesInRangeApi({ rangeStart: toLocalDateTime(range.start), rangeEnd: toLocalDateTime(range.end) })`，
  并注意 M2 的参数格式问题。

### ❌ M2 `list-by-time-range` / `summary` 时间参数格式不兼容

- **前端**：`foray-ui/src/api/schedule.ts:116-122`，参数由 `utils/format.ts:27 toLocalDateTime()` 生成空格分隔串。
- **后端**：`ForayScheduleController.java:151-152`
  ```java
  public CommonResult<List<ForayScheduleRespVO>> getScheduleListByTimeRange(
          @RequestParam("rangeStart") LocalDateTime rangeStart,
          @RequestParam("rangeEnd") LocalDateTime rangeEnd) {
  ```
  `:179-180` summary 同理。**均无 `@DateTimeFormat`**。
  对照：`ForaySchedulePageReqVO.java:54,59` 有 `@DateTimeFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)`，
  所以 `page` 接口空格分隔没问题。
- **实际表现**：`code 400 请求参数类型错误 ... @org.springframework.web.bind.annotation.RequestParam java.time.LocalDateTime] for value [2026-12-01 00:00:00]`
- **修复**（二选一）：
  1. 后端给这两个 `@RequestParam` 加
     `@DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")`（与 yudao PageReqVO 的既有写法一致，最小改动）；
  2. 或前端改用 `toLocalDateTime(d).replace(' ', 'T')` 生成 ISO。
  建议选 1，否则前端两套时间格式并存，后续每加一个查询端点都要重复踩坑。

### ❌ M3 `punch/my-page` 的 `punchTime` 数组

- **前端**：`foray-ui/src/views/attendance/AttendanceView.vue:162-166`
  ```ts
  const page = await getMyPunchPageApi({
    pageNo: 1, pageSize: 50,
    punchTime: [`${weekStartIso.value} 00:00:00`, `${toISODate(addDays(weekStart.value, 6))} 23:59:59`],
  })
  ```
- **后端**：`ForayAttendancePunchPageReqVO.java:29-30`
  ```java
  @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)
  private LocalDateTime[] punchTime;
  ```
  GET query 走 Spring `WebDataBinder` + Converter，`@JsonFormat` 只影响 Jackson 反序列化，**在这里完全不起作用**。
  对照同模块 `ForayAttendanceLeavePageReqVO.java:25-26` 用的是 `@JsonFormat(pattern="yyyy-MM-dd")` 也是同样问题，
  但 `LocalDate` 的默认解析器恰好接受 `yyyy-MM-dd`，才侥幸没炸。
- **实际表现**：`code 400 请求参数不正确:Failed to convert property value of type 'java.lang.String[]' to required type 'java.time.LocalDateTime[]' for property 'punchTime'`；
  前端 `:167-169` catch 后 `punches.value = mockPunches`，用户只看到「演示打卡」，无任何报错提示。
- **修复**：后端把 `@JsonFormat` 换成 `@DateTimeFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)`
  （yudao 里日期数组的惯用写法就是 `@DateTimeFormat`，见 `ProcurementApplicationPageReqVO.java:42-43`）；
  或前端改传 ISO。**同时**把 `:167` 的 catch 改成可见的错误提示——静默降级会让这类契约 bug 长期隐身。

### ❌ M4 `week/my` 缺省 `weekStart` 触发 500

- **前端**：`foray-ui/src/api/attendance.ts:92-94` 声明 `weekStart?: string`（可选）。
- **后端**：`ForayAttendanceWeekController.java:58-62`
  ```java
  @Parameter(name = "weekStart", description = "周内任意一天，不传默认本周")
  @RequestParam(value = "weekStart", required = false) LocalDate weekStart)
  return success(weekService.getMyWeek(weekStart));
  ```
  → `ForayAttendanceWeekServiceImpl.java:330-331`
  ```java
  Long userId = SecurityFrameworkUtils.getLoginUserId();
  LocalDate start = ForayAttendanceCalculator.weekStartOf(weekStart);   // ← null 直接抛
  ```
  → `ForayAttendanceCalculator.java:105-106` `if (day == null) throw new IllegalArgumentException("日期不能为空");`
  对比 `ForayAttendanceWeekServiceImpl.java:203-205` 的 `settleWeek` 有 `if (weekStart == null) { ... }` 保护，
  `getMyWeek` 漏了。
- **实际表现**：`{"code":500,"msg":"系统异常","data":null}`
- **修复**：在 `getMyWeek` 开头加 `if (weekStart == null) weekStart = LocalDate.now(ForayAttendanceCalculator.ZONE);`
  （或直接 `start = weekStartOf(weekStart == null ? LocalDate.now(...) : weekStart)`），使实现符合 Controller 的接口声明。

### ❌ M5 `week/page` 与 `week/versions` 返回类型与前端 `AttendanceWeekVO` 不符

- **前端**：`foray-ui/src/api/attendance.ts:96-107`（`PageResult<AttendanceWeekVO>`）、`:109-111`（`AttendanceWeekVO[]`）。
- **后端**：`ForayAttendanceWeekController.java:65` / `:78`
  ```java
  public CommonResult<PageResult<ForayAttendanceWeeklySummaryDO>> getWeekPage(...)
  public CommonResult<List<ForayAttendanceWeeklySummaryDO>> getWeekVersions(...)
  ```
  Service 层 `ForayAttendanceWeekServiceImpl.java:346-355` 直接返回 DO：
  ```java
  IPage<ForayAttendanceWeeklySummaryDO> page = MyBatisUtils.buildPage(reqVO);
  summaryMapper.selectLatestVersionPage(page, reqVO);
  return new PageResult<>(page.getRecords(), page.getTotal());
  ```
  DO（`ForayAttendanceWeeklySummaryDO`）里没有 `settled / settledAt / requiredHours / days / leaveDates / dutyUserIds`，
  实测（探测 F）这几个字段全是 `null`；只有 `week/my` 走 `buildWeekView` 组装（`ForayAttendanceWeekServiceImpl.java:362-400`）才有值。
- **另一个坑**：`ForayAttendanceWeeklySummaryMapper.java:113` 的 SQL 是
  `s.week_start_date BETWEEN #{...reqVO.weekStartDate[0]} AND #{...reqVO.weekStartDate[1]}`，
  **只传一个元素时上界为 null，直接 SQL 报错**。实测（探测 G）：`weekStartDate=2026-11-30` 单值 → `code 500 系统异常`。
  前端 `getWeekPageApi` 声明的是 `weekStartDate?: string[]`，调用方很容易只传一天。
- **实际表现**：目前 `getWeekPageApi` 无调用点（`grep` 仅命中 `api/attendance.ts:96`），`getWeekVersionsApi` 只在
  `AttendanceView.vue:136` 调用且带 `.catch(() => [])`，拿到的 `settledAt` 恒 null（`AttendanceHistory.vue:78` 显示"结算时间未记录"）。
- **修复**：
  1. 后端把这两个端点改成返回 `ForayAttendanceWeekRespVO`（复用 `buildWeekView` 的组装逻辑），或新增管理端专用 VO 并让前端改用；
  2. Mapper 里加 `weekStartDate` 长度判断（1 个元素时补 `+6 天`），避免 `BETWEEN null`；
  3. 前端 `AttendanceView.vue:136` 的 `getWeekVersionsApi(1, ...)` **硬编码 userId=1**，应改为当前登录用户 id。

### ❌ M6 采购 `createTime` 序列化为毫秒数字

- **后端**：`ProcurementApplicationRespVO.java:56` `private LocalDateTime createTime;`（无 `@JsonFormat`）；
  `ProcurementInvoiceRespVO` 的 `invoiceDate` / `createTime` 同样。
  全局：`foray-server/src/main/resources/application.yaml:21` `write-dates-as-timestamps: true`；
  `yudao-framework/.../TimestampLocalDateTimeSerializer.java:60` 缺注解时 `gen.writeNumber(...toEpochMilli())`。
- **前端受害点**：
  - `ProcurementBoard.vue:44` `list.sort((a, b) => (b.createTime ?? '').localeCompare(a.createTime ?? ''))` → **`TypeError: b.createTime.localeCompare is not a function`**
  - `ProcurementList.vue:71` `formatDays(record.createTime ?? '')` → `NaN`
  - `ProcurementBoard.vue:118` `formatWaited(record.createTime ?? '')` → `NaN`
  - `ProcurementList.vue:52` 表格列 `format: 'datetime'`、`:140` `formatDateTime()`、`ProcurementDetail.vue:86` → **正常**（`utils/format.ts:16` 已处理 number）
- **实际表现**（探测 H）：`"createTime":1796184136000`
- **修复**（推荐后端）：给 `ProcurementApplicationRespVO.createTime`、`ProcurementInvoiceRespVO.{invoiceDate,createTime}`、
  `ProcurementItemRespVO` 等所有 `LocalDateTime`/`LocalDate` 字段补
  `@JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, timezone = TIME_ZONE_DEFAULT)`
  ——日程模块的 `ForayScheduleRespVO` 就是这么写的，应该全项目统一。
  前端侧至少把 `ProcurementBoard.vue:44` 的排序改成 `toDate(a.createTime).getTime()`。

### ⚠️ W1 `currentUserRole` 类型不符

- `foray-ui/src/api/schedule.ts:78` `currentUserRole?: string` vs `ForayScheduleRespVO.java:95` `Integer`。
- 实测返回 `"currentUserRole":1`。前端注释说"权限判断优先用 canEdit"，目前无功能影响，但类型是错的。

### ⚠️ W2 `reminders` 恒为 null

- `ForayScheduleRespVO.java:101` `private List<Reminder> reminders;` 在 `ForayScheduleController.buildRespVO`（`:209`）里**从未被赋值**。
- 实测 `"reminders":null`。前端 `schedule.ts:79` 声明了该字段并期望有数据（提醒功能在 UI 上会永远空）。

### ⚠️ W3 `ProcurementItemSaveVO.id` 是幽灵字段

- 前端 `procurement.ts:105` `id?: number`；后端 `ProcurementItemSaveVO` 只有 `materialName/spec/unit/quantity/unitPrice/remark/sort`。
- 提交时该字段被 Jackson 静默丢弃，**编辑已有单据的明细行无法按 id 回写**，后端大概率按"先删后插"处理。需要确认服务层行为。

### ⚠️ W4 `submit` 返回类型不符

- `procurement.ts:160-162` `post<boolean>` vs `ProcurementApplicationController.java:128` `CommonResult<String>`（流程实例 id）。
- 目前调用方（`ProcurementView.vue:221` `await api(record.id)`）忽略返回值，暂无影响。

### ⚠️ W5 前端 mock 兜底掩盖真实故障

- `ProcurementView.vue:140` 空列表 → 显示 mock；`AttendanceView.vue:167` catch → 显示 mock。
- 这不是契约 bug，但它让 M3、M6 这类问题在测试中完全看不出来。建议真实模式下只在 `mockMode` 为真时才用 mock。

---

## 前端缺失的后端能力

后端已实现、前端完全没有对应函数的端点：

| 后端端点 | 位置 | 缺失含义 |
|---|---|---|
| POST `/foray/schedule/create` | `ForayScheduleController.java:75` | **无法创建日程**。`ScheduleView.vue:184` 的新建按钮只弹提示。这是最严重的能力缺口——日程模块只能看不能建 |
| PUT `/foray/schedule/update` | `:82` | 无法改日程 |
| PUT `/foray/schedule/update-time` | `:90` | 无法拖拽改时间 |
| PUT `/foray/schedule/update-participants` | `:98` | 无法邀请/移除参与人 |
| DELETE `/foray/schedule/delete` | `:115` | 无法删除日程 |
| GET `/foray/schedule/list-by-user-and-period` | `:161` | 无法看"某人这段时间的日程" |
| POST/DELETE/GET `/foray/schedule/reminder/*` | `ForayScheduleReminderController` | **提醒功能整体缺失**（且 `reminders` 字段后端也不填，见 W2） |
| POST `/foray/attendance/duty`、DELETE `/foray/attendance/duty/{id}`、GET `/foray/attendance/duty/page` | `ForayAttendanceDutyController.java:47,54,72` | 前端只能查当天值日（`getDutyOfDayApi`），**无法排值日表** |
| POST/DELETE `/foray/attendance/leave`、GET `/foray/attendance/leave/page` | `ForayAttendanceLeaveController.java:43,50,68` | **无法提交请假**，只能查自己的请假记录 |
| GET `/foray/attendance/punch/page`、POST `/foray/attendance/punch/{id}/correction` | `ForayAttendancePunchController.java:57,68` | 无管理端打卡列表、无补卡申请 |
| GET/PUT `/foray/attendance/rule` | `ForayAttendanceRuleController.java:38,46` | 无法查看/修改每周达标工时规则（实测规则值 1800 分钟，页面上改不了） |
| POST `/foray/attendance/week/settle`、GET `/foray/attendance/week/settlement-log/page` | `ForayAttendanceWeekController.java:92,105` | 无法手动结算、无法看结算流水 |
| GET `/foray/attendance/week/page` | `ForayAttendanceWeekController.java:65` | 前端有函数（`attendance.ts:96`）但**无页面调用** |
| DELETE `/foray/procurement/application/delete-list` | `ProcurementApplicationController.java:97` | 无法批量删除（探测 N 确认路由存在，GET 返回 405） |
| POST `/foray/procurement/invoice/upload` | `ProcurementInvoiceController.java:59` | **无法上传发票**（multipart，前端 `getProcurementInvoicePageApi` 只能读） |
| PUT `/foray/procurement/invoice/update`、DELETE `/foray/procurement/invoice/delete`、GET `/foray/procurement/invoice/download` | `:67,:75,:83` | 发票改/删/下载全缺失 |

> 一句话：**日程有查询无写入**、**考勤有查询无登记**、**采购有流转无发票**。

---

## 真实探测记录

所有探测均使用 `admin/admin123` 登录拿到的 token，请求头 `Authorization: Bearer <token>`。
`code` 是 yudao `CommonResult` 的业务码（HTTP 状态恒为 200，方法错误时也是 200 + `code:405`）。

| # | 命令 | 返回摘要 | 结论 |
|---|---|---|---|
| A | `GET /admin-api/foray/attendance/week/my` | `{"code":500,"msg":"系统异常","data":null}` | ❌ M4 证实 |
| A' | `GET .../week/my?weekStart=2026-12-03` | `code 0`，`weekStartDate:"2026-11-30"`、`settled:true`、`requiredHours:30.0000` | 对照：传值正常 |
| B | `GET .../punch/my-page?pageNo=1&pageSize=5&punchTime=2026-11-30%2000:00:00&punchTime=2026-12-06%2023:59:59` | `code 400 请求参数不正确:Failed to convert property value of type 'java.lang.String[]' to required type 'java.time.LocalDateTime[]' for property 'punchTime'` | ❌ M3 证实 |
| D | `GET .../schedule/list-by-time-range?rangeStart=2026-12-01%2000:00:00&rangeEnd=2026-12-31%2023:59:59` | `code 400 请求参数类型错误:Method parameter 'rangeStart': Failed to convert ... [@RequestParam java.time.LocalDateTime] for value [2026-12-01 00:00:00]` | ❌ M2 证实 |
| D' | 同上，改 `rangeStart=2026-12-01T00:00:00` | `code 0`，返回 1 条日程 | 对照：ISO 可过 |
| E | `GET .../schedule/summary?rangeStart=...T00:00:00` | `code 0`，`overlapCount:1,pointCount:1,periodCount:0,openCount:1` | summary 同 M2 |
| F | `GET .../week/page?pageNo=1&pageSize=2` | `code 0`，元素 `settled:null, summaryId:null, requiredHours:null, settledAt:null, days:null, leaveDates:null, dutyUserIds:null` | ❌ M5 证实 |
| G | `GET .../week/page?...&weekStartDate=2026-11-30`（单值） | `{"code":500,"msg":"系统异常"}` | ❌ M5 附带的 SQL `BETWEEN null` |
| H | `GET .../procurement/application/page?pageNo=1&pageSize=1` | `code 0`，`"createTime":1796184136000`、`"totalAmount":1.00`、`items:null` | ❌ M6 证实 |
| I | `GET .../procurement/application/page?...&createTime=2026-12-01%2000:00:00&createTime=2026-12-31%2023:59:59` | `code 0`，total 8 | 采购 `createTime` **查询**参数格式正确（VO 有 `@DateTimeFormat`） |
| J | `GET .../punch/my-page?...&punchTime=2026-11-30T00:00:00&punchTime=2026-12-06T23:59:59` | `code 0`，2 条打卡，`punchTime:"2026-12-02 11:33:08"` | 对照：ISO 可过；响应日期是字符串 |
| K | `GET .../procurement/application/get?id=12` | `code 0`，`createTime:1796184136000`，`items[{id:15,quantity:1.0000,amount:1.00}]` | M6 在详情接口同样存在 |
| L | `POST .../foray/schedule/page?pageNo=1&pageSize=1` | `{"code":405,"msg":"请求方法不正确:Request method 'POST' is not supported"}` | 方法不匹配时 HTTP=200 + code=405；前端只看到 `ApiError` 无 405 语义 |
| L' | `GET .../foray/schedule/cancel` | `{"code":405,"msg":"请求方法不正确:Request method 'GET' is not supported"}` | cancel 是 PUT（前端正确） |
| M | `GET .../foray/schedule/page?rangeStart=2026-12-01%2000:00:00&rangeEnd=2026-12-31%2023:59:59` | `code 0`，total 1 | **page 接口空格分隔可用**（与 list-by-time-range 不一致，极易踩坑） |
| N | `GET .../foray/procurement/application/delete-list` | `{"code":405,...}` | 批量删除路由存在，前端未接 |
| O | `GET .../foray/schedule/reminder/list?scheduleId=3` | `code 0`，`data:[]` | 提醒端点可用但无数据、前端未接 |
| P | `GET .../foray/schedule/get?id=3` | `code 0`，`"priority":"NORMAL"`、`"currentUserRole":1`、`"canEdit":true`、`"reminders":null` | W1/W2 证实；`priority` 取值 `NORMAL` 与前端枚举一致 |
| Q | `GET .../foray/schedule/update-time`（应 405） | `{"code":405,...}` | 路由存在 |
| R | `GET .../foray/schedule/create`（应 405） | `{"code":405,...}` | 创建端点存在，前端无函数 |
| S | `GET .../foray/attendance/leave/my-page?leaveDate=2026-12-01&leaveDate=2026-12-31` | `code 0`，total 1，`leaveDate:"2026-12-08"` | ✅ 唯一格式正确的日期数组 |
| T | `GET .../foray/attendance/duty/list` | `code 0`，`{"dutyDate":"2026-12-03","mode":null,"userIds":[]}` | ✅ |
| U | `GET .../foray/procurement/invoice/page` | `code 0`，total 0 | ✅ 路径正确 |
| V | `GET .../system/auth/get-permission-info` | `code 0`，`roles:["common","super_admin"]`，`permissions` 数组含 `""` 空串元素 | ⚠️ W1' 前端需过滤空权限 |
| W | `POST .../system/auth/login` `{"username":"admin","password":"admin123"}` | `code 0`，`data.accessToken` 存在 | ✅ 登录契约正确 |

**未做的事（按要求）**：没有创建任何业务数据，没有执行任何 POST/PUT/DELETE 的有效请求（所有方法探测都故意用错误方法拿 405），
没有改动仓库中任何代码文件。

---

## 修复优先级建议

1. **P0（阻断功能）**：M2（日程时间格式）→ M3（打卡时间格式）—— 两条都在后端各加一个 `@DateTimeFormat` 即可，改动 4 行。
2. **P0（功能未接）**：M1 —— 日程视图接入 `getSchedulesInRangeApi`，并补上 create/update/delete 的前端函数。
3. **P1（数据错误）**：M6 采购 `createTime` 毫秒数字 —— 后端补 `@JsonFormat`，一处注解修三个页面。
4. **P1（类型契约）**：M5 `week/page`、`week/versions` 返回 DO —— 改为返回 `ForayAttendanceWeekRespVO`。
5. **P2（健壮性）**：M4 `week/my` null 防护、Mapper `BETWEEN` 单值、W5 移除静默 mock 兜底。