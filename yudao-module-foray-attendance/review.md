# foray-attendance 二级审查报告（t2，只读）

- 审查人：att-reviewer（只读；本轮唯一写入文件即本文件）
- 审查对象：`yudao-module-foray-attendance/`（api + server，共 62 个 `@Test`）、`sql/mysql/foray_attendance.sql`
- 依据契约：`.dsh-tmp/attendance-spec.md`（§3.3 表结构 / §4 接口与权限 / §5 配对规则 / §6 Job / §7 测试 / §8 审查清单）
- 复核命令（独立执行，非沿用开发者的 surefire 产物）：
  ```
  export JAVA_HOME=<repo>/.dsh-tmp/toolchain/jdk
  <repo>/.dsh-tmp/toolchain/mvn-x/bin/mvn -o -Dmaven.repo.local=<repo>/.dsh-tmp/fory-repo test
  ```
  → `Tests run: 62, Failures: 0, Errors: 0, Skipped: 0`，`BUILD SUCCESS`（22 + 10 + 17 + 13）。日志中只有一条**故意制造**的 `ERROR ... settleWeekForTenant 用户(2) 周(2026-11-30) 结算失败`（`batchSettlementIsolatesFailures` 用例）。**Tests run 数字属实。** 我未修改任何源码，临时构建日志已删除。

**总体结论：NEEDS_FIX**（1 个 blocker：B1；3 个 high：H1 / H2 / H3。其中 B1、H2 是越权安全缺陷，必须修复后才能放行）

---

## 一、逐条结论（§8 清单）

| # | 检查项 | 结论 | 关键证据 |
|---|---|---|---|
| 1 | 打卡幂等与并发 | **PASS** | `sql/mysql/foray_attendance.sql:39` 唯一键 `uk_punch_tenant_user_request(tenant_id,user_id,client_request_id)`；快路径 `ForayAttendancePunchServiceImpl.java:76-81`；同秒去重 `:83-88`；`DuplicateKeyException` 回落 `:100-113`；重复调用返回首条 id |
| 2 | 代他人打卡 / owner 校验 | **FAIL（blocker）** | 打卡侧 PASS：`ForayAttendancePunchServiceImpl.java:69` userId 仅取登录态，`:143-153` 更正行 `userId(original.getUserId())`，两个 ReqVO 均无 `userId` 字段（`ForayAttendancePunchServiceTest.java:172-180` 反射断言）。**但**：更正接口 `correctPunch`（`ForayAttendancePunchServiceImpl.java:119-161`）**无 owner 校验**；请假删除 `ForayAttendanceLeaveServiceImpl.java:87-93` **无 owner 校验** |
| 3 | 周界 / 时区 / 跨日 | **PASS**（含 1 个 medium：跨周会话起点丢失） | `ForayAttendanceCalculator.java:89-94`（周一为周首）、`:60-63`（`Asia/Shanghai`）、`:107-114`（`[周一 00:00, 下周一 00:00)` 半开区间）、`:211-234`（按本地零点切分）、`:163-165`（左扩一天承接跨周会话）、`:301-314`（固定 7 行）。边界用例：`ForayAttendanceCalculatorTest.java` 的 `weekBoundsAreHalfOpen` / `sessionAcrossWeekBoundaryOnlyCountsInsideWeek` / `overnightSessionIsSplitByCalendarDay` |
| 4 | 30h 边界 | **PASS** | 严格大于：`ForayAttendanceCalculator.java:361` `totalMinutes > requiredMinutes`（整周请假豁免 `:339`）；阈值来自规则表：`ForayAttendanceWeekServiceImpl.java:96-99`；兜底常量仅在规则整行缺失时使用并 warn：`ForayAttendanceRuleServiceImpl.java:40-62`、`ForayAttendanceCalculator.java:51`；`1800/30` 的其余命中全部是注释或 `@Schema(example)`，无硬编码参与判定（`grep -rn "1800\|\"30\"" --include=*.java src/main` 已核） |
| 5 | 重算版本与 Job 幂等 | **PASS**（含 1 个 high：Job 入口方法名） | 追加式：`ForayAttendanceWeekServiceImpl.java:129-167`（max+1 插入，撞唯一键回落赢家）；全仓无 summary/day_row 的 update/delete（`ForayAttendanceWeeklySummaryMapper.java` 仅 select/insert）；指纹未变不新增：`:118-128`；单用户失败隔离：`:223-238`；重复执行不涨版本：`:122-128` + `ForayAttendanceWeekServiceTest.java:318-340`；版本并发：`:156-167` + `:168-190` |
| 6 | 快照可追溯 | **PASS**（1 个 low/medium：fallback 时 rule_id 为 NULL） | `ForayAttendanceWeekServiceImpl.java:138-154` 一次性写入 `calculationVersion / ruleId / requiredMinutesPerWeek / punchFingerprint / settlementSource`；`:141` `weekEndDate`；`:155` 显式 `createTime`；指纹 sha256 覆盖配对后会话 + 请假日：`ForayAttendanceCalculator.java:389-415` |
| 7 | 模块边界与禁写路径 | **PASS**（1 个 low：SQL 缺唯一键 → 见 L4 值日表） | server pom 依赖仅 `yudao-module-system-api` + 框架 starter，**零依赖其它 foray 模块**；`git status --short` 只显示 `?? .agent-teams/`、`?? pom.xml`、`?? yudao-module-foray-schedule/`（均为会话开始前既存的未跟踪骨架）与新增的 attendance 目录——**`.dsh-tmp/`、根 `pom.xml`、`yudao-module-foray-schedule/` 均无改动** |
| 附 | SQL 幂等 / tenant_id / 审计字段 | **PASS** | 全部 `CREATE TABLE IF NOT EXISTS`（`:5`, `:20/50/71/105/131/156/180`）+ `INSERT IGNORE`（`:206-208`）；7 张表均有 `tenant_id` + `creator/create_time/updater/update_time/deleted` |
| 附 | 权限点命名 | **PASS（命名）** | 全部 18 个 `@PreAuthorize` 均为 `foray:attendance:<域>:<动作>`（punch 4 / week 5 / leave 4 / duty 4 / rule 2）。**但有两个接口把「管理端」语义挂在「自助」权限上，见 M1/M2** |

---

## 二、问题清单

### BLOCKER

#### B1. 更正打卡缺 owner 校验 —— 任何持 `punch:correct` 的人可篡改他人打卡
- 位置：`yudao-module-foray-attendance/yudao-module-foray-attendance-server/src/main/java/cn/iocoder/yudao/module/foray/attendance/service/punch/ForayAttendancePunchServiceImpl.java:119-161`
- 证据：`:120` 取 `original` 后直接进入 VOIDED/已更正/未来时间/跨周校验；`:143-153` 用 `original.getUserId()` 建 replacement；`:159` 把原行置 VOIDED。全程**没有** `SecurityFrameworkUtils.getLoginUserId()`，也没与 `original.getUserId()` 比较。
- 契约：spec `:130` 「POST `/punch/{id}/correction` … **只能本人**（userId 不等于登录人 → 403/错误码）」。
- 影响：`foray:attendance:punch:correct` 通常是员工自助权限，任意员工可用 id 遍历作废/改写他人的打卡时间，直接篡改周工时结论（且旧快照仍"可追溯"——只能看出被改过，看不出是被谁越权改的）。
- 测试缺口：`ForayAttendancePunchServiceTest.java:199-234` 只用 `USER_ID` 登录更正 `USER_ID` 的记录；`getMyPunchPage` 有"忽略入参 userId"的防护，但更正路径没有对应用例。
- 最小修复：
  1. `correctPunch` 在 `validatePunchExists(id)` 之后加：
     ```java
     if (!Objects.equals(original.getUserId(), SecurityFrameworkUtils.getLoginUserId())) {
         throw exception(PUNCH_NOT_OWNER);   // 新增错误码，建议 1_XXX_XXX_XXX
     }
     ```
  2. `ForayAttendancePunchServiceTest` 增加 `correctPunchRejectsOtherUsersPunch()`（登录 A、更正 B 的记录 → 断言抛错且 `verify(punchMapper, never()).updateById(any())`）。

### HIGH

#### H1. XXL-Job 入口偏离契约：handler 方法名为 `execute(String)` 而非 spec 的 `settle(...)`，且无 `userId` 参数
- 位置：`yudao-module-foray-attendance/yudao-module-foray-attendance-server/src/main/java/cn/iocoder/yudao/module/foray/attendance/job/ForayAttendanceSettleJob.java:43-58`（`:43-45` 注解 + 签名，`:63-70` 只解析周、无 userId）
- 证据：`@XxlJob(HANDLER_NAME)` `@TenantJob` 标注在 `public void execute(String param)` 上；`grep -n "userId" job/ForayAttendanceSettleJob.java` 无结果。
- 契约：spec §6 要求 handler 方法为 `settle(...)` 且**支持可选 `userId` 参数**（单用户重算）。
- 影响一（接口契约不一致）：`HANDLER_NAME="forayAttendanceSettleJob"` 与签名 `void execute(String)` 本身符合 xxl-job 约定（`void execute(String param)`、`XxlJobSpringExecutor` 反射调用，`TenantJobAspect.java:38-73` 的 `void` 环绕通知也合法），**运行时不崩**；问题在于 spec §6 明确写的是 `settle(...)`，若按 spec 配置调度中心或后续重构改名，会与代码对不上。按"偏离契约"记 high，请开发确认调度中心实际 JobHandler 配置，并把 spec 或代码统一。
- 影响二（功能缺失）：`settleWeek` 只能整租户结算（`ForayAttendanceWeekServiceImpl.java:196-201`），无法"单用户重算某周"，回归调查（某员工某周算错）只能重跑整周。
- 附带观察（非缺陷）：`TenantJobAspect.java:58-63` 会 `catch (Throwable)` 并调 `XxlJobHelper.handleFail`，本 Job 的 `settleWeek` 内部已按用户隔离异常（`ForayAttendanceWeekServiceImpl.java:223-238`），因此不会因单人失败导致整租户任务失败——这一点实现正确。
- 最小修复：
  ```java
  @XxlJob("forayAttendanceSettleJob")
  @TenantJob
  public void settle(String param) {
      LocalDate weekStart = resolveWeekStart(param);          // 保持现状
      Long userId = resolveUserId(param);                     // 新增：空 → null
      if (userId != null) { weekService.settleUserWeek(userId, weekStart, JOB); return; }
      weekService.settleWeek(weekStart, JOB);
  }
  ```
  参数格式建议 `yyyy-MM-dd` 或 `yyyy-MM-dd,userId`；同时更新调度中心 JobHandler 名与 spec §6 保持一致，并补一条"单用户重算只落一个版本"的用例。

#### H2. 请假删除无 owner 校验 —— 任何持 `leave:delete` 的人可删他人请假
- 位置：`yudao-module-foray-attendance/yudao-module-foray-attendance-server/src/main/java/cn/iocoder/yudao/module/foray/attendance/service/leave/ForayAttendanceLeaveServiceImpl.java:86-93`
- 证据：`:88` `selectById(id)` → `:89-91` 仅判空 → `:92` `deleteById(id)`；没有 `leave.getUserId()` 与登录人比较。对照 create 路径 `:46-47` 是严格取登录态的。
- 契约：spec `:135` 「DELETE `/leave/{id}` … **只能删本人**」。
- 影响：删掉他人请假日后，该人重新结算会把请假日记为"0 小时 + 异常"，直接影响达标判定。
- 测试缺口：`grep -rn "deleteLeave" src/test` 无任何用例。
- 最小修复：
  ```java
  if (!Objects.equals(leave.getUserId(), SecurityFrameworkUtils.getLoginUserId())) {
      throw exception(LEAVE_NOT_OWNER);
  }
  ```
  并把方法加上 `@Transactional(rollbackFor = Exception.class)`；补 `deleteLeaveRejectsOtherUsersLeave()` 用例。

#### H3. `GET /week/my` 契约不符：spec 要求"实时结算（settle 生成/复用快照后返回）"，实现是"只读预览、不落库"
- 位置：`yudao-module-foray-attendance/yudao-module-foray-attendance-server/src/main/java/cn/iocoder/yudao/module/foray/attendance/service/week/ForayAttendanceWeekServiceImpl.java:290-294`、`:327-356`（`summary == null` → `ForayAttendanceConvertSupport.preview(...)`）
- 证据：`:329` 查最新快照；`:331-332` 无快照走预览且**不插入任何行**；`ForayAttendanceConvertSupport.java:21-28` 注释明确"不落库"。
- 契约：spec `:131` 「GET `/week/my` … **本人某周实时结算（调用 settle 生成/复用快照后返回 VO）**」。
- 影响：前端"打开本周"与"打开历史未结算周"拿到的 `settled=false` 数据永远不落库，`week/page`（管理员）与 `week/versions` 看不到这些周；与 spec 的"实时结算"语义不一致。实现方在 `ForayAttendanceConvertSupport.java:21-28` 写了理由（避免预览污染结论），这个权衡本身合理，**但偏离契约未记录**。
- 另：预览与结算取阈值走了两条路径——`preview` 用 `ruleService.getRequiredMinutesPerWeek()`（`ForayAttendanceConvertSupport.java:43`，内部仍调 `getEffectiveRule()`，见 `ForayAttendanceRuleServiceImpl.java:65-74`，口径**一致**，此点无问题）；真正的差异只在"是否落库"这一层。
- 最小修复（二选一，需明确）：
  - (a) 按契约改为 `return buildWeekView(...)` 前先 `settleUserWeek(userId, start, MANUAL)`（幂等，指纹未变不涨版本）；
  - (b) 若坚持"预览不落库"，在 spec §4 增加注记并让 `preview` 复用 `getEffectiveRule()` 的取值路径，保证预览与结算同口径。

### MEDIUM

#### M1. 管理端分页接口挂自助权限（punch / leave）
- `ForayAttendancePunchController.java:57-62`：`GET /punch/page`（"获得打卡分页（管理端）"，服务层 `getPunchPage` 不按登录人过滤，`ForayAttendancePunchServiceImpl.java:170-172`）却只要求 `foray:attendance:punch:query`。
- `ForayAttendanceLeaveController.java:68-70`：`GET /leave/page`（管理端）同样只要求 `foray:attendance:leave:query`。
- 影响：员工自助权限即可翻看全员打卡/请假明细（含他人时间点），超出自助最小必要范围。
- 修复：两个 `/page` 改为 `foray:attendance:punch:manage` / `foray:attendance:leave:manage`（与 `week:manage` 同构），并在菜单/权限 SQL 中登记新权限点；`/my-page` 保持 `*:query`。

#### M2. `POST /week/settle` 不能指定 userId，且对全租户结算
- 位置：`controller/admin/week/ForayAttendanceWeekController.java:92-99`；`vo/ForayAttendanceWeekSettleReqVO.java:18-25` 只有 `weekStartDate`；`ForayAttendanceWeekServiceImpl.java:196-201`。
- 契约：spec `:139`「管理员手动指定 **userId+weekStart** 重算」。
- 影响：误操作一次就重算全租户（虽然幂等不涨版本，但会写一条 settlement_log、扫描全部用户）；无法针对单人重算。
- 修复：`SettleReqVO` 增 `private Long userId;`（可空=整租户），Controller 分支：`userId != null ? weekService.settleUserWeek(userId, weekStart, MANUAL) : weekService.settleWeek(...)`，返回结构保持兼容。

#### M3. `week/page` 在内存里过滤"最新版本"导致分页错乱
- 位置：`ForayAttendanceWeekServiceImpl.java:297-309`
- 证据：`:298` 先 SQL 分页 **全部版本**；`:300-307` 再逐行 `selectLatestByUserIdAndWeekStart` 过滤；`:308` 原样回传 `page.getTotal()`。
- 影响：某一页若全是旧版本，`list` 为空但 `total` 仍是全量行数 → 前端出现空页/页数虚高；且每条一次 N+1 查询。
- 修复：把"仅最新版本"下推到 SQL，例如 `ForayAttendanceWeeklySummaryMapper.selectPage(reqVO)` 增加 `AND NOT EXISTS (SELECT 1 FROM foray_attendance_weekly_summary s2 WHERE s2.tenant_id=t.tenant_id AND s2.user_id=t.user_id AND s2.week_start_date=t.week_start_date AND s2.calculation_version > t.calculation_version AND s2.deleted=b'0')`（或子查询 `max(calculation_version)`），保持 `selectPage` 语义不变。

#### M4. 跨周会话：`pairPunches` 左扩只到 `星期一-1天`，周日签到的跨周签退被丢弃
- 位置：`ForayAttendancePunchServiceImpl.java:178-180`、`ForayAttendanceWeekServiceImpl.java:101-103`、`ForayAttendanceConvertSupport.java:44-46` 均用 `weekBegin(start).minusDays(1)`；根因在 `ForayAttendanceCalculator.java:163-165`（`pairPunches` 下限即 `from`）。
- 证据：上周日 23:30 签到、本周一 03:30 签退 → 本周结算的窗口从本周日 00:00 开始，上周日 23:30 这条 IN **不在入参事件里**，签退成为"孤儿 CHECK_OUT"，本周工时少 3.5 小时（与原门户"周结算"口径不一致，spec §5 要求跨周会话按周切割）。
- 影响：周一凌晨跨周签退的场景被系统性少算；测试恰好在"周日 22:00 → 周一 01:00"这种**只跨一天**的用例上通过（`ForayAttendanceCalculatorTest.java` 的 `sessionAcrossWeekBoundaryOnlyCountsInsideWeek`），未覆盖"上周日签到"这一侧。
- 修复（最小）：把左扩从 1 天改为 2 天（`minusDays(2)`）或改为"取该用户本周首个 IN 之前最近一条未配对 IN"，四处调用点同步；并补"上周日 23:30 IN / 本周一 03:30 OUT"用例。

#### M5. `getWeekPage` 之外，`buildWeekView` 的值日取自"今天"而非所查看周
- 位置：`ForayAttendanceWeekServiceImpl.java:354` `dutyService.getDutyUserIdsOfDay(LocalDate.now(ZONE))`
- 影响：查看任意历史周/未来周时，`dutyUserIds` 恒为今天的值日人 → 快照视图里混入与快照无关的事实，与"快照可追溯"的精神相悖（本条只影响展示）。
- 修复：该字段移出周快照视图，或改为按 `weekStart` + 行内日期查询（`getDutyOfDay` 已支持 `dutyDate`）。

#### M6. 快照视图 `buildWeekView` 的 DayRow 未回填 `onLeave`，与预览视图不一致
- 位置：`ForayAttendanceWeekServiceImpl.java:343-353`（快照分支逐日装配 DayRow，只拷了 BeanUtils 同名字段 + `weekday`），对照预览分支 `ForayAttendanceConvertSupport.java:83` 显式 `day.setOnLeave(leaveDates.contains(row.day()))`。
- 证据：`day_row` 表无 `leave` 列（`sql/mysql/foray_attendance.sql:105-124`），快照分支也无 `leaveDates` 可查，因此快照 DayRow 的 `onLeave` 恒为 `null`（`ForayAttendanceWeekRespVO.java:116` 的布尔字段）。
- 影响：已结算周与未结算周的同一字段语义不同（一个有值一个为 null），前端只能靠 `leaveDays` 猜；不影响达标判定。
- 修复：在 `buildWeekView` 快照分支用已有 Mapper 直接回填（无需新依赖）：
  ```java
  List<LocalDate> leaveDates = leaveMapper.selectListByUserIdAndDateRange(userId, start,
          start.plusDays(ForayAttendanceCalculator.WEEK_DAYS - 1L))
          .stream().map(ForayAttendanceLeaveDO::getLeaveDate).toList();   // 与 :105-109 同口径
  ...
  day.setOnLeave(leaveDates.contains(dayRow.getWorkDate()));            // :348 之后
  ```
  或在 `day_row` 增 `leave` 列随快照固化（更符合"快照自包含"）。

#### M7. `LeaveCreateReqVO.leaveKind` 与 spec §3.3 字段名 `kind` 不一致（表列 `leave_kind`）
- 位置：`sql/mysql/foray_attendance.sql` 请假表 `leave_kind`；`vo/ForayAttendanceLeaveCreateReqVO.java:34`。
- 影响：仅命名偏差，前后端联调需按 `leaveKind`；spec 字段表要求 `kind`。
- 修复：以 spec 为准统一 `kind`（或反向更新 spec），二选一并让 SQL/VO 一致。

### LOW

#### L1. `weekly_summary.rule_id` 可空（spec 要求 NOT NULL）
- `sql/mysql/foray_attendance.sql:78` `rule_id bigint DEFAULT NULL`；`ForayAttendanceWeekServiceImpl.java:143` `rule == null ? null : rule.getId()`——规则表整行缺失的兜底路径会写入 NULL，导致快照"用了哪条规则"不可追溯（本次 settlement_source 仍可追溯，属可接受的兜底）。
- 修复：兜底时改为写入 `0`（"无规则"哨兵）或保证 `getEffectiveRule()` 永不返回 null，`rule_id` 改 NOT NULL。

#### L2. `day_row` 插入循环未捕获 `DuplicateKeyException`（唯一键已存在，属防御性建议）
- `sql/mysql/foray_attendance.sql:123` 已有 `uk_day_row_tenant_summary_date`（`tenant_id, summary_id, work_date`），**唯一性覆盖完整**。仅提示：`ForayAttendanceWeekServiceImpl.java:168-186` 的插入循环未捕获 `DuplicateKeyException`；因 summary 插入已用唯一键兜底（`:156-167`），正常路径不可达，无需修改。

#### L3. 请假/值日删除未标 `@Transactional`
- `ForayAttendanceLeaveServiceImpl.java:86-93`、`ForayAttendanceDutyServiceImpl.java:76-81`：单语句删除，当前无实际影响；建议与其它写方法保持一致的 `@Transactional(rollbackFor = Exception.class)`。

#### L4. 值日表无唯一键，并发重复登记可落两行
- `sql/mysql/foray_attendance.sql` duty 表仅普通索引，注释已说明"NULL 会破坏唯一键"；`ForayAttendanceDutyServiceImpl.java:54-70` 采用"先查后插 + 跳过"而无 `DuplicateKeyException` 兜底。并发双提交会重复登记（影响展示，不影响达标判定）。
- 修复：改为"生成归一化列 `duty_key`（date→`D:yyyy-MM-dd`，weekday→`W:n`）NOT NULL + 唯一键 `uk_duty_tenant_key_user(tenant_id,duty_key,user_id)`"，或至少补 `catch (DuplicateKeyException)`。

#### L5. `PunchCorrectReqVO.newPunchType` 缺 `@Max(2)`
- `controller/admin/punch/vo/ForayAttendancePunchCorrectReqVO.java`：`@Min(1)` 有、`@Max` 无；越界值由 `ForayAttendancePunchTypeEnum.valueOf` 抛 `IllegalArgumentException`（500 而非参数错误）。
- 修复：加 `@Max(value = 2, message = "打卡类型不正确")`。

#### L6. `anomalyMinutes` 恒写 0
- `ForayAttendanceWeekServiceImpl.java:147` `.anomalyMinutes(0)`；该列在 SQL 中存在（`foray_attendance.sql` weekly_summary），但目前无"迟到/早退分钟数"口径，恒 0。符合 spec 未定义该口径的现状；若后续要补，应随规则版本一起引入。（DayRow 缺 `onLeave` 的问题见 M6，不在本条重复。）

#### L7. `ForayAttendanceCalculator.THRESHOLD_HOURS` 与 `DEFAULT_REQUIRED_MINUTES` 双份兜底常量
- `ForayAttendanceCalculator.java:51`、`:54` 是两份等价的兜底定义，`THRESHOLD_HOURS` 目前无任何生产调用（`grep` 仅 `:54` 定义处）。建议删除或加 `@Deprecated`，避免日后有人误把它当判定常量使用。

#### L8. `.flattened-pom.xml` 与 `target/` 产物落在源码目录
- `yudao-module-foray-attendance/.flattened-pom.xml`、`*/target/` 均为构建产物；`git status` 中未跟踪。建议确认 `.gitignore` 覆盖 `**/target/` 与 `.flattened-pom.xml`，避免误提交。

---

## 三、按清单逐项的"可复现"证据摘要

### 1) 打卡幂等与并发 —— PASS
```java
// ForayAttendancePunchServiceImpl.java:69-113（节选）
Long userId = SecurityFrameworkUtils.getLoginUserId();        // :69
ForayAttendancePunchDO existing = punchMapper.selectByUserIdAndClientRequestId(userId, clientRequestId); // :76
if (existing != null) return existing.getId();                // :77-81
...
} catch (DuplicateKeyException ex) {                          // :100
    ForayAttendancePunchDO winner = punchMapper.selectByUserIdAndClientRequestId(userId, clientRequestId);
    if (winner == null) winner = punchMapper.selectByUserIdAndPunchTimeAndPunchType(userId, punchTime, reqVO.getPunchType());
    if (winner == null) throw ex;                             // :107-109
    return winner.getId();                                    // :112
}
```
- DB 层唯一键：`sql/mysql/foray_attendance.sql:39`。
- 用例：`ForayAttendancePunchServiceTest.java:86`（幂等）、`:127`（并发撞键回落）、`:144`（无赢家则重抛）、`:158`（缺 clientRequestId 报错）、`:183`（未登录失败）。

### 2) 代他人打卡 —— 打卡侧 PASS / 更正与请假删除 FAIL
- 打卡 VO 无 userId：`ForayAttendancePunchCreateReqVO`（`ForayAttendancePunchServiceTest.java:172-180` 用反射断言字段不存在）。
- 更正 replacement 继承原 owner：`ForayAttendancePunchServiceImpl.java:144`（这一条只保证"不换人"，**不保证"不能改别人"**）。
- 缺口：`:119-161` 无 owner 比对（B1）；`ForayAttendanceLeaveServiceImpl.java:88-92` 无 owner 比对（H2）。

### 3) 周界 / 时区 / 跨日 —— PASS（M4 为口径缺陷）
```java
// ForayAttendanceCalculator.java
public static LocalDate weekStartOf(LocalDate day) { return day.minusDays(day.getDayOfWeek().getValue() - 1L); } // :89-94
public static LocalDateTime weekBegin(LocalDate w){ return w.atStartOfDay(); }                                     // :107-109
public static LocalDateTime weekEndExclusive(LocalDate w){ return w.plusDays(7).atStartOfDay(); }                  // :112-114
ZONE = ZoneId.of("Asia/Shanghai")                                                                                   // :60-63
```
- 服务端时间源统一走 `Clock` Bean（`ForayAttendanceClockConfiguration.java:24-27`，`Clock.system(Asia/Shanghai)`），打卡 `:74` 使用它；测试 `clockUsesShanghaiZone`（`ForayAttendancePunchServiceTest.java:387`）。
- 跨日切分：`ForayAttendanceCalculator.java:211-234`；周界半开：`CalcTest.weekBoundsAreHalfOpen`。
- 跨周：左扩仅 1 天 → M4。

### 4) 30h 边界 —— PASS
```java
// ForayAttendanceCalculator.java:361
boolean ok = onLeave || totalMinutes > requiredMinutes;   // 严格大于；整周请假(:339)豁免
```
- 阈值来源：`ForayAttendanceWeekServiceImpl.java:96-99` → `ruleService.getEffectiveRule()`（租户规则 → 全局规则 tenant=0 → 兜底+warn，`ForayAttendanceRuleServiceImpl.java:40-62`）。
- 无硬编码参与判定：`grep -rn "1800" src/main` 的命中仅 2 处 `@Schema(example)`（`ForayAttendanceRuleRespVO.java:23`、`ForayAttendanceWeekRespVO.java:49`）与 3 处 `@Schema`/注释；`DEFAULT_REQUIRED_MINUTES`（`:51`）仅兜底。
- 用例：`CalcTest.thresholdIsStrictlyGreaterThanThirtyHours`（`:55`）、`requiredMinutesIsParameterized`（`:231`）、`WeekServiceTest.thresholdComesFromRule`（`:265`）、`missingRuleFallsBackToDefaultThreshold`（`:375`）。
- 注意：规则表 `required_minutes_per_week` 为 INT，最大 2.1e9 分钟，足够；VO 校验见 `ForayAttendanceRuleUpdateReqVO`。

### 5) 重算版本与 Job 幂等 —— PASS（H1 为入口契约问题）
```java
// ForayAttendanceWeekServiceImpl.java:118-167（节选）
String fingerprint = ForayAttendanceCalculator.fingerprint(sessions, leaveDates);            // :120
ForayAttendanceWeeklySummaryDO existing = summaryMapper.selectByFingerprint(userId, start, requiredMinutes, fingerprint);
if (existing != null) return existing;                                                      // :122-128（不涨版本）
Integer maxVersion = 0; ... maxVersion + 1                                                  // :130-142
try { summaryMapper.insert(record); }
catch (DuplicateKeyException ex) {                                                          // :158
    winner = selectLatestByUserIdAndWeekStart(...); if (winner == null) throw ex; return winner;
}
```
- "无 UPDATE/DELETE 旧快照"：`ForayAttendanceWeeklySummaryMapper` 无 update/delete 方法；全仓 `updateById` 仅 `ForayAttendancePunchServiceImpl.java:159`（仅改 status）、`ForayAttendanceRuleServiceImpl.java:90`（规则表，允许）；`deleteById` 仅 leave/duty。
- 单用户失败隔离：`:223-238`（try/catch → `failed` 列表，`:247-259` 仍写批次日志）。用例 `WeekServiceTest.batchSettlementIsolatesFailures`（`:285`）。
- 重复执行不涨版本：`:122-128`；用例 `repeatedBatchSettlementCreatesNoNewVersions`（`:318`）、`unchangedFingerprintReusesExistingVersion`（`:129`）。
- 版本并发：max+1 在事务内计算 + 唯一键 `uk_summary_tenant_user_week_version`（SQL `:96`）兜底 → 校验 `concurrentSettlementFallsBackToWinnerVersion`（`:168`）。
- 遗留：Job 方法名/`userId` 参数（H1）；`@TenantJob` 逐租户执行时 `TenantJobAspect.java:50-66` 的并行流对本 Job 安全（每次 `settleWeek` 独立事务）。

### 6) 快照可追溯 —— PASS
`ForayAttendanceWeekServiceImpl.java:138-154` 一次性写全：`calculationVersion`(:142)、`ruleId`(:143)、`requiredMinutesPerWeek`(:144)、`workedMinutes/Hours`(:145-146)、`anomalyDays/leaveDays/onLeave/metRequired`(:148-151)、`punchFingerprint`(:152)、`settlementSource`(:153)；`weekEndDate`(:141)；`createTime`(:155)。SQL 列齐全（`foray_attendance.sql:71-104`，含 `settlement_source` 默认 1）。指纹算法稳定（`ForayAttendanceCalculator.java:389-415`，排序后 sha256）。

### 7) 模块边界与禁写路径 —— PASS
- `yudao-module-foray-attendance-server/pom.xml`：依赖 `yudao-module-foray-attendance-api`、`yudao-module-system-api` 与 5 个框架 starter；**无** schedule/procurement 依赖。
- `grep -rn "import cn.iocoder.yudao.module.foray" src/main` 仅命中本模块自身。
- `git status --short` → `?? .agent-teams/`、`?? pom.xml`、`?? yudao-module-foray-schedule/`（均为会话开始前既存的未跟踪骨架）；`.dsh-tmp/` 只被读取，未被写。

---

## 四、结论与放行条件

**NEEDS_FIX。**

放行前必须修复：
1. **B1** 更正打卡 owner 校验（+ 对应用例）。
2. **H2** 请假删除 owner 校验（+ 对应用例）。
3. **H1** Job handler 方法名 `settle(...)` 与可选 `userId` 参数（与 spec §6 对齐）。
4. **H3** `GET /week/my` 的"实时结算"语义（按契约修复，或经确认后修订 spec）。

建议同批修复（不改判定但应一并处理）：**M1/M2/M3**（权限面上移、settle 支持 userId、week/page 最新版本下推 SQL）、**M4**（跨周会话左扩 2 天）。

其余 medium/low 可记入后续 backlog。测试基线 **62/62 通过**，复跑命令同上；修复 B1/H2/H1 后请追加 3 个负向用例并重新执行 `mvn -o test`。