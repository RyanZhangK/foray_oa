# attendance 模块第二轮复审（t4）

- 审查对象：`yudao-module-foray-attendance/` + `sql/mysql/foray_attendance.sql`（t3 修复后的版本）
- 上一轮：`yudao-module-foray-attendance/review.md`（t2，结论 NEEDS_FIX：B1/H1/H2/H3 + M1~M7 + L1~L8）
- 本文件是唯一写入产物；源码只读，未做任何 git 写操作。
- 复审时间窗：2026-12-02 04:53 ~ 05:03。**开发者在此期间仍在改代码**，我用的是"05:01:33 之后冻结"的快照，并与最终 `mvn -o test` 的结果对齐。
- 复现命令：
  ```
  export JAVA_HOME=/home/ryanz/Projects/foray_oa/.dsh-tmp/toolchain/jdk
  export PATH=$JAVA_HOME/bin:$PATH
  cd yudao-module-foray-attendance
  ../.dsh-tmp/toolchain/mvn/bin/mvn -o -Dmaven.repo.local=/home/ryanz/Projects/foray_oa/.dsh-tmp/fory-repo test
  ```

## 总体结论：**PASS**

- B1 / H2 / H1 / H3 四个硬性问题**代码全部改到位**，且各自都有"负向 + 正向"用例（不是只改注释）。
- 建议项 M1 / M2 / M3 / M4 / M6 / L1 / L4 / L5 / L7 均已处理，**没有引入越权、重复计数或跨租户串味**。
- 回归项（打卡幂等、禁止代打卡、周界/时区/跨日、30h 严格大于、快照可追溯、版本追加、模块边界、权限命名、SQL 幂等）全部**仍 PASS**。
- 独立重跑单测：**`Tests run: 76, Failures: 0, Errors: 0, Skipped: 0`，BUILD SUCCESS**（05:02:56，退出码 0）。
- 复审过程中发现的 R2-1（`settleSingleUser` 误报新增版本，曾导致单测红：`expected: <0> but was: <1>`）已由开发者在 05:00-05:01 的改动消除：Mapper `selectLatestByUserIdAndWeekStart` 现在带 `ORDER BY calculation_version DESC, id DESC`（`ForayAttendanceWeeklySummaryMapper.java:31-32`），"结算前后最新版本 id"这一判定前提成立。**结论性证据**：连续 4 次全量运行中，前 2 次红、第 3 次因开发者正改到一半而编译失败（`settleSingleUser` 接口与实现短暂不匹配）、第 4 次（05:02:56）全绿 76/76。

---

## 一、B1 / H2 / H1 / H3 复核（逐条）

### B1 更正只能本人 —— **已修复**

- 代码：`service/punch/ForayAttendancePunchServiceImpl.java:120-126`
  ```java
  public Long correctPunch(Long id, ForayAttendancePunchCorrectReqVO reqVO) {
      ForayAttendancePunchDO original = validatePunchExists(id);
      Long loginUserId = SecurityFrameworkUtils.getLoginUserId();
      if (!Objects.equals(original.getUserId(), loginUserId)) {
          log.warn("[correctPunch][登录人({}) 试图更正他人({}) 的打卡({})，拒绝]", loginUserId, original.getUserId(), id);
          throw exception(PUNCH_NOT_OWNER);
      }
  ```
  校验位于构造 replacement（`:143-153`）与作废原件（`:159`）**之前**，失败时一条记录都不会改。
- 用例：`service/ForayAttendancePunchServiceTest.java:390-413`
  - 登录 A（`USER_ID`）更正 B（`USER_ID + 1`）的打卡 → 抛 `ServiceException` 且 `ex.getCode()` 等于 `PUNCH_NOT_OWNER`；
  - **关键**：`verify(punchMapper, never()).insert(...)` + `verify(punchMapper, never()).updateById(...)` —— 证明"别人的记录原封不动"，不是只抛错。
  - 补充用例 `:415-431`：未登录时同样被拒（不退化成谁都能改），由于 `Objects.equals(x, null)` 为 false，行为正确。
- 错误码：`yudao-module-foray-attendance-api/.../enums/ErrorCodeConstants.java:27` `PUNCH_NOT_OWNER = 1_030_000_007 "只能更正本人的打卡记录"`。

### H2 请假只能删本人 —— **已修复**

- 代码：`service/leave/ForayAttendanceLeaveServiceImpl.java:96-105`
  ```java
  @Transactional(rollbackFor = Exception.class)
  public void deleteLeave(Long id) {
      ForayAttendanceLeaveDO leave = ...selectById(id);  // 不存在 → LEAVE_NOT_EXISTS
      Long loginUserId = SecurityFrameworkUtils.getLoginUserId();
      if (!Objects.equals(leave.getUserId(), loginUserId)) { log.warn(...); throw exception(LEAVE_NOT_OWNER); }
  ```
  同时补上了 t2 提出的 L3（delete 缺事务）。
- 用例：`ForayAttendancePunchServiceTest.java:435-447` 登录 A 删 B 的请假 → `LEAVE_NOT_OWNER` 且 `verify(leaveMapper, never()).deleteById(anyLong())`；`:449-460` 删本人请假成功（正向对照，避免"校验写成永远拒绝"也能过测试）。
- 错误码：`ErrorCodeConstants.java:34` `LEAVE_NOT_OWNER = 1_030_001_003`。

### H1 Job 支持可选 userId、方法名为 settle —— **已修复**

- 代码：`job/ForayAttendanceSettleJob.java`
  - `:50-52` `@XxlJob(HANDLER_NAME) public void settle(String param)`（方法名与 spec §6 一致；`@TenantJob` 仍在，`TenantJobAspect` 对 void 返回值有专门处理，合法）；
  - `:55-56` 解析出 userId 就只结算该用户，否则整租户；
  - `:93-114` `parseParam`：空白 → 上一周整租户；`yyyy-MM-dd` → 归一化到周一；`yyyy-MM-dd,userId` → 单人；多余片段 warn；解析失败 warn 并降级为上一周整租户（不会 NPE）；
  - `:77-85` 单用户路径自带 try/catch，失败只记 error，不打断 Job。
- 用例：`ForayAttendanceSettleJobParamTest.java`（5 例，全绿）覆盖空参、仅周、周+userId、非法日期、多余片段。
- 版本语义：单用户路径走与整租户**同一段** `settleUserWeek`，幂等判据是 `(userId, weekStart, requiredMinutes, fingerprint)`（`ForayAttendanceWeekServiceImpl.java:118-128`），指纹未变复用；`ForayAttendanceWeekServiceTest.java:396-434` 断言"首次落 1 版、重复执行 `createdVersions==0 / reusedVersions==1`、`insert` 只调用 1 次、且不写 `settlement_log`"。
- 注：复审中途该用例曾失败（详见附录 R2-1），最终已绿。

### H3 `/week/my` 先结算再返回 —— **已修复**

- 代码：`service/week/ForayAttendanceWeekServiceImpl.java:322-341`
  ```java
  public ForayAttendanceWeekRespVO getMyWeek(LocalDate weekStart) {
      Long userId = SecurityFrameworkUtils.getLoginUserId();
      LocalDate start = ForayAttendanceCalculator.weekStartOf(weekStart);
      try {
          settleUserWeek(userId, start, ForayAttendanceSettlementSourceEnum.MANUAL.getSource());
      } catch (Exception ex) {   // 降级为只读预览，settled=false
          log.warn("[getMyWeek][用户({}) 周({}) 实时结算失败，降级为只读预览]", userId, start, ex);
      }
      return buildWeekView(userId, start);
  ```
  契约（spec §4「本人某周实时结算（调用 settle 生成/复用快照后返回 VO）」）已满足。
- 用例：`ForayAttendanceWeekServiceTest.java:440-481`：第一次访问即落 1 行、`settled=true`、`summaryId` 等于快照 id、`workedMinutes=1800`；第二次访问 `versions.size()==1` 且 `verify(summaryMapper, times(1)).insert(...)`。`:483-500` 结算抛异常时降级为预览：`settled=false` 且不落库。
- **版本疯涨风险评估（captain 关注点）**：不会。① 幂等判据是指纹 + 规则，未变即复用（`:118-128`）；② `getMyWeek` 自身**不加** `@Transactional`（本类写方法各自带事务），不存在"外层事务回滚掉内层快照 → 下次刷新又重算"的放大路径；③ 并发刷新撞唯一键时走 `DuplicateKeyException` 回落（`:156-170`），回落到"赢家"的最新版本而不是再插一条。

---

## 二、问题清单（复审过程中发现、且当前已消除或降级）

### R2-1【已消除·当时为 medium】`settleSingleUser` 的 reused 判定依赖无序的"最新版本"查询

- 位置（当时）：`ForayAttendanceWeekServiceImpl.java` `settleSingleUser` 中 `before = selectLatestByUserIdAndWeekStart(...)`；`dal/mysql/ForayAttendanceWeeklySummaryMapper.java` 该查询只有 `LIMIT 1`、无 `ORDER BY`。
- 现象（04:54、04:55 两次全量 + 04:55:56 单例运行）：`Tests run: 76, Failures: 1`，`ForayAttendanceWeekServiceTest.singleUserSettlementCreatesOneVersionAndIsIdempotent` 抛 `重复执行不应新增版本，实际又落了一版 ==> expected: <0> but was: <1>`；而同一用例的 system-out 显示第二次结算**确实复用了版本**：
  `[settleUserWeek][用户(1024) 周(2026-11-30) 指纹(f640b58b) 未变，复用版本(1)]`
  说明结算层正确、统计层误判——生产上会让 `POST /week/settle?userId=` 与 Job 的 `created/reused` 统计不可信，并影响唯一键回落取到的是不是最新版本。
- 当前状态：`ForayAttendanceWeeklySummaryMapper.java:27-34` 已加
  `.orderByDesc(ForayAttendanceWeeklySummaryDO::getCalculationVersion).orderByDesc(ForayAttendanceWeeklySummaryDO::getId)`，
  "结算前后最新版本 id 是否相同"的前提成立；05:02:56 全量运行 76/76 绿。
- 保留建议（low，不阻塞）：`settleUserWeek` 内部本来就知道"这次是新建还是复用"，比"前后 id 比较"更直接，后续可让它回传该标志，彻底摆脱对查询顺序的依赖。

### R2-2【low·非阻塞】H1 用例的空列表桩可读性

- 位置：`service/ForayAttendanceWeekServiceTest.java` `stubLeaves` 辅助方法。
- 说明：`stubLeaves(USER_ID, List.of())` 的语义是"没有请假"，但读起来像"桩了个空列表返回"；且若某条结算用例漏调该桩，`leaveMapper.selectListByUserIdAndDateRange` 会返回 Mockito 默认 `null`，能通过完全依赖生产代码的空值保护。建议 `setUp` 里统一 `thenReturn(List.of())` 作默认值，用例再按需覆盖。

### R2-3【low·遗留，已在 spec 层面待决】M5 值日与所查看周无关、M7 `leaveKind` 命名偏离 spec `kind`

- M5：`ForayAttendanceWeekServiceImpl.java:402` `respVO.setDutyUserIds(dutyService.getDutyUserIdsOfDay(LocalDate.now(ZONE)))` —— 查看任意历史/未来周，`dutyUserIds` 恒为"今天"的值日人。
- M7：请假字段名为 `leaveKind`（表列 `leave_kind`），spec §3.3 写作 `kind`。
- 两项在 t2 即为 medium 建议项、本轮不在硬性范围内。**建议二选一**：改代码，或在 spec 里明确口径（尤其是字段名，前后端按 spec 联调会对不上）。

---

## 三、建议项回归（是否引入新缺陷）

| 项 | 代码证据 | 结论 |
|---|---|---|
| **M1** 管理端权限点 | `ForayAttendancePunchController.java:60` `foray:attendance:punch:manage`；`ForayAttendanceLeaveController.java:71` `foray:attendance:leave:manage`；`sql/mysql/foray_attendance.sql:243-268` 新增 `system_menu` 种子：3000 考勤管理 / 3001 我的打卡 / 3002 请假登记 / 3003 值日 / 3004 周结算 / 3005 规则，按钮含 `3013 punch:manage`、`3023 leave:manage`、`3042 week:settle` 等 | 代码中 16 个去重权限标识与 SQL 种子**一一对应**，无缺失、无拼写差异；`INSERT IGNORE` + 固定 id（3000 号段）保持幂等。**无新缺陷**。唯一需人工确认：父菜单 id 3000 是否与平台既有菜单冲突（SQL 注释已提示改挂 `parent_id`） |
| **M2** `/week/settle` 指定 userId 是否越权 | `ForayAttendanceWeekController.java:92-103`：`@PreAuthorize("@ss.hasPermission('foray:attendance:week:settle')")`，`userId != null → settleSingleUser`，否则整租户 | **无越权**：普通员工没有 `week:settle` 权限，进不了该方法；即便调用，单用户路径不写 `settlement_log`（用例 `verify(settlementLogMapper, never())`），不会污染批次审计。整租户路径 `settleWeek` 明确只结算本租户（`settleWeekForTenant(..., TenantContextHolder.getTenantId())`） |
| **M3** 仅最新版本分页 | `ForayAttendanceWeeklySummaryMapper.java:95-110` 注解 SQL：`s.deleted = 0`，`s.calculation_version = (SELECT MAX(s2.calculation_version) ... WHERE s2.deleted = 0 AND s2.user_id = s.user_id AND s2.week_start_date = s.week_start_date AND s2.tenant_id = s.tenant_id)` | **正确结合**逻辑删除与租户：注解 SQL 不走 MP 自动逻辑删除，故两处 `deleted = 0` 是必需的（后续改动不得删除）；`s2.tenant_id = s.tenant_id` 保证不跨租户串味。`total` 与 `list` 同源，不再出现空页 |
| **M4** 配对窗口左扩 2 天是否重复计数 | `ForayAttendanceCalculator.java:81` `PAIR_LOOKBACK_DAYS = 2`；`:127-134` `pairWindowBegin`；三处调用统一：`PunchServiceImpl.java:187`、`WeekServiceImpl.java:104-105`、`ConvertSupport.java` 预览路径 | **不会重复计数**：`pairPunches`(:186-215) 只对 `[from, to)` 内事件配对，会话按**签到时刻**归属本周（上周日的 in 只是用来把本周跨周边界的 out 配上），且 `from` 仍取 `pairWindowBegin` 而非周起点。用例 `ForayAttendanceWeekServiceTest.java:506-520`「上周日 23:30 签到 / 本周一 03:30 签退：只把本周一那部分计进本周」通过 |
| **M6** 快照分支 `DayRow.onLeave` | `WeekServiceImpl.java:372-397`：快照分支按本周 `leaveDates` 回填 `day.setOnLeave(...)`，与预览分支 `ConvertSupport.java:83` 同口径 | 一致，**无新缺陷**。口径提示（可选，不阻塞）：这是"按当前请假数据回填"，不是快照固化值，结算后若请假被增删，历史周视图的 `onLeave` 会随之变化 |
| **L1** `rule_id` 可追溯 | `WeekServiceImpl.java:143-146` 规则缺失写 `ForayAttendanceRuleServiceImpl.FALLBACK_RULE_ID` 哨兵；用例断言 `== FALLBACK_RULE_ID` 且非 null | **已修复**。遗留（low）：DDL `sql/mysql/foray_attendance.sql:78` 仍是 `rule_id bigint DEFAULT NULL`，建议改 `NOT NULL DEFAULT 0` 收口 |
| **L4** 值日唯一键 | `sql/mysql/foray_attendance.sql:163-172` 新增 `duty_key`(NOT NULL) + `uk_duty_tenant_key_user(tenant_id, duty_key, user_id, deleted)`；`:205-236` 用 `information_schema` 判列/判索引 + 动态 DDL + 回填 `duty_key` | 兼容分支幂等。提醒（low）：老库若已存在同 tenant/user 同日的重复值，`ADD UNIQUE KEY` 会失败并中断脚本 —— 建议加索引前先做一次重复值预检，或至少在使用说明里写明需先清理 |
| **L5** `newPunchType` 上界 | `ForayAttendancePunchCorrectReqVO.java:37` `@Max(value = 2, message = "打卡类型不正确")` | **已修复** |
| **L7** 冗余常量 | `ForayAttendanceCalculator.java:60` `THRESHOLD_HOURS = hoursOf(DEFAULT_REQUIRED_MINUTES)`（改为由默认值派生） | 不参与判定、不会与 1800 漂移，可接受 |

---

## 四、独立验证记录

| # | 时间 | 命令 | 结果 |
|---|---|---|---|
| 1 | 04:54:2x | 全量 `mvn -o test` | `Tests run: 76, Failures: 1, Errors: 0` → FAILURE（R2-1 的 H1 用例） |
| 2 | 04:55:2x | 全量 `mvn -o test` | `Tests run: 76, Failures: 1, Errors: 0` → FAILURE（同一条断言，行号已因开发者改代码而漂移） |
| 3 | 04:55:56 | `-Dtest=ForayAttendanceWeekServiceTest#singleUserSettlementCreatesOneVersionAndIsIdempotent` | `Tests run: 1, Failures: 1`；system-out 显示第二次确为「复用版本(1)」 |
| 4 | 05:01:0x | 全量 | **编译失败**（开发者正在改到一半：接口已加 `settleSingleUser`、实现尚未同步）——正常中间态，不计入结论 |
| 5 | 05:02:56 | 全量 `mvn -o test`（快照：`ForayAttendanceWeekServiceImpl.java` 05:01:33 版本） | **`Tests run: 76, Failures: 0, Errors: 0, Skipped: 0`，BUILD SUCCESS，exit 0** |

分类明细（#5）：Calculator 22 / Punch 21 / Week 18 / DutyAndRule 10 / SettleJobParam 5 = 76。
相较 t2 的 62 例新增 14 例：B1 2 例、H2 2 例、H3 2 例、H1 1 例、Job 参数 5 例、其余 2 例。

---

## 五、回归确认（t2 已 PASS 项仍 PASS）

| 项 | 证据 | 结论 |
|---|---|---|
| 打卡幂等/并发 | `sql/mysql/foray_attendance.sql` `uk_punch_tenant_user_request(tenant_id,user_id,client_request_id)`；`PunchServiceImpl.java:76-88` 快路径与同刻去重、`:100-113` `DuplicateKeyException` 回落 | **仍 PASS** |
| 禁止代打卡（新增侧） | `PunchServiceImpl.java:70` userId 只取 `SecurityFrameworkUtils.getLoginUserId()`；两个 CreateReqVO 无 `userId` 字段；`PunchServiceTest.java:171-180` 反射断言字段集合 | **仍 PASS**（加上 B1 后，"新增/更正"两侧都闭合） |
| 周界/时区/跨日 | `Calculator.java:108` 周一为首、`:127-134` 配对窗口、周区间 `[周一00:00, 下周一00:00)`；`CalculatorTest.java:167,251` | **仍 PASS**（M4 改善后更强） |
| 30h 严格大于、阈值来自规则表 | `Calculator.java:361` `boolean ok = onLeave || totalMinutes > requiredMinutes;`；`WeekServiceImpl.java:99-103` 规则取值（缺失才用 `DEFAULT_REQUIRED_MINUTES` 兜底） | **仍 PASS**（1800 在 Java 侧仅作废弃兜底，不参与正常判定） |
| 快照可追溯 | `WeekServiceImpl.java:139-158` 写全 `calculation_version / rule_id / required_minutes_per_week / worked_minutes / punch_fingerprint / settlement_source` + `week_end_date` + `create_time` | **仍 PASS** |
| 版本追加、无 UPDATE/DELETE | 全模块 summary/day_row 仍无 update/delete（只有 `PunchServiceImpl` 作废状态、rule update、leave/duty delete） | **仍 PASS** |
| SQL 幂等 + tenant/审计 | 全部 `CREATE TABLE IF NOT EXISTS`；种子与菜单 `INSERT IGNORE`；7 张业务表均有 `tenant_id` + `creator/create_time/updater/update_time/deleted` | **仍 PASS**。说明：新增的 `system_menu` 无 `tenant_id` 属平台规范（菜单全局），不是问题 |
| 模块边界/禁写路径 | server `pom.xml` 仅依赖 `foray-attendance-api` + yudao 框架 starter，零其它 foray 模块；`.dsh-tmp/` 与根 `pom.xml` 未被改动 | **仍 PASS** |
| 权限点命名 | 全部 `foray:attendance:<域>:<动作>`；18 处 `@PreAuthorize`、16 个去重标识与 SQL 种子对齐 | **仍 PASS** |

---

## 六、放行意见

- **可以放行**。B1/H1/H2/H3 已按契约修复且有负向用例；建议项没有引入新缺陷；单测 76/76 绿。
- 放行后建议排入（均不阻塞）：
  1. `settleUserWeek` 回传"新建/复用"标志，替代前后 id 比较（R2-1 的残留依赖）；
  2. DDL `rule_id NOT NULL DEFAULT 0`；L4 老库兼容分支加重复值预检；
  3. 明确 M5（值日口径）与 M7（`kind` vs `leaveKind`）的处理决定 —— 改代码或改 spec；
  4. 测试夹具给 `leaveMapper` 加默认桩（R2-2）。