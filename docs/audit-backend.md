# Foray 战队 OA 后端审计报告

> 审计对象：`foray-server` + `foray-module-core/procurement/attendance`（模块化单体，复用 yudao module-system/infra/bpm）。
> 审计标准（用户原话转述）：**不看是否复刻旧 OA 逻辑，只看是否正确实现 plan.md 要求的功能**；重点找「为了复刻旧逻辑而变复杂」的过度设计。
> 行号均为主分支当前（审计结束、删除死代码之后）状态。

---

## A. 正确性缺陷（真 bug）

> 处理状态：A1~A5 已全部修复并入库。
> - A1、A3、A4、A5 → commit `7e702ad`；A2 → commit `5682812`。
> - A2 的 E 建议（「要么移到 doFilter 前、要么删掉 finally 校正」）取前者：租户校正移到 `chain.doFilter` 之前，并新增回归测试 `tests/test_group_filter.py::test_tenant_correction_happens_before_dispatch`。
> - E5 建议的「补一条 Java 单测覆盖精确→纯日期切换」暂未做（Python 契约测试已覆盖 clearNullableFields 文本口径，见 `tests/test_overview_api.py` 之外无专门覆盖；列为后续项）。

### A1. ✅ 已修复 工作台纯日期截止判定把「今天到期」当天 00:00 就标逾期，且与同文件 summary 口径自相矛盾
- 位置：`foray-server/src/main/java/cn/foray/oa/server/service/overview/ForayWorkbenchServiceImpl.java:172-186`（边界计算）、`:153`（逾期判定）、`:301-304`（summary 的 overdueClause）。
- 问题：`resolveDue` 对纯日期事项取 `due_date.atStartOfDay(ZONE)`（**当天 00:00**，180/183 行），而 plan.md §2 与 `ForayDueRule.dueBoundary` 的规范都是「纯日期**次日 00:00 排他**」。于是 `items()` 里 `due.boundary() < now` 会让「今天到期」的事项从当天 00:00 起就被标 `overdue=true`。
  更糟的是**同一文件内部** `summary` 的 `overdueClause`（301-304）用 `due_date < today`（即次日排他等价），两者口径冲突：工作台列表说「今天到期 = 已逾期」，计数角标却说「还没逾期」。
- 触发/复现：一个纯日期 `due_date = 今天`、`exec_status ∈ {0,1,2}` 的事项。工作台「我的待办」列表该项显示逾期，而顶部逾期计数不包含它。
- 定性：真实 UI 一致性 bug。计划里 72h 临期/逾期全部基于「次日 00:00 边界」，这条边界是整个临期体系的地基。

### A2. ✅ 已修复 ForayTokenAuthenticationFilter 的租户校正发生在请求处理之后，对本次请求无效
- 位置：`foray-server/src/main/java/cn/foray/oa/server/service/group/ForayTokenAuthenticationFilter.java:47-59`。
- 问题：`try { chain.doFilter(...) } finally { LoginUser u = getLoginUser(); setTenantId(u.getTenantId()); ... }`。`doFilter` 已把整个请求链路执行完（业务 SQL 早就用 `DEFAULT_TENANT_ID` 跑完），finally 里的 `setTenantId(loginUser.getTenantId())` 只影响「下一段无人读的代码」，紧接着 `clear()` + `setTenantId(previous)` 就把线程局部变量清掉了。
  类 javadoc（23-24 行）声称它是「将来多租户的唯一切换点、业务 SQL 才能命中该用户系统表数据」，但实现上这个切换点对**自己的请求**完全无效。
- 触发/复现：单租户（全 1）下不可见；一旦接入第二个租户，foray 端点的业务 SQL 仍走租户 1，读不到跨租户用户的系统表数据。
- 定性：潜在正确性缺陷（当前被单租户掩盖）。不是本任务范围可随手改的，建议列入 E。

### A3. ✅ 已修复 采购审批授权口径与「维护员不可批」的规则矛盾
- 位置：`.../service/procurement/ForayProcurementOrgResolver.java:36-37,88-89` vs `.../enums/ForayRoleEnum.java:22`、`canApproveProcurement()`。
- 问题：`ForayProcurementOrgResolver.APPROVER_ROLES` 显式含 `MAINTAINER`（`Set.of(ADMIN, LEADER, MAINTAINER)`），`approveProcurement`（`ForayProcurementServiceImpl.java:177`）用这个集合判定。而 `ForayRoleEnum` 明确注释**维护员「采购可录不可批」**，`canApproveProcurement()` 实现为 `atLeast(LEADER)` = `{ADMIN, LEADER}`。
  结果：一个**维护员**能调用 `foray:procurement:approve` 发起批复流程（`approveProcurement:177` 放行、列表 `canApprove` 字段 405/440 行返回 true），但与角色模型规则冲突。同时事项验收路径 `ForayDataScopeHelper.requireDeptApproval` 用的是 `canApproveProcurement()`（{ADMIN,LEADER}），说明「能否审批采购」在系统里存在**两套不一致的脸**。
- 触发/复现：维护员账号 → `POST /foray/procurement/approve?id=...`，服务端不拦。
- 定性：授权面不一致（安全相关）。改动会牵动 BPM 候选人与授权矩阵，按约束不直接改，列入 B/D 建议。

### A4. ✅ 已修复 事项精度从「精确时刻」改回「纯日期」时不清理残留 due_time
- 位置：`.../service/task/ForayTaskServiceImpl.java:391-407`（applyBasicFields）、`:449-475`（clearNullableFields）。
- 问题：`applyBasicFields` 的 `DATE_ONLY` 分支（401-403）调用 `task.setDueTime(null)`，但 `updateById` 跳过 null 字段，这条赋值不落库；`clearNullableFields`（462-464）只在 `EXACT_TIME && dueTime==null` 时用 update wrapper 清 `due_time`。组合起来：**用户把一件事项的 deadline 从「精确时刻」切回「纯日期」时，旧的 due_time 会残留在库里**，违背类 javadoc（~74 行）「纯日期只落 due_date」的不变式。
- 触发/复现：创建事项（精确时刻，填 due_time）→ 编辑切为纯日期 → DB 里 `due_time` 仍有旧值。
- 定性：中低危脏数据 + 契约违背。due 判定本身因 DATE_ONLY 忽略 due_time 而不受影响；真正危害是不变式被破坏、后续按 due_time 直查的路径会命中幽灵值。改动涉及 MyBatis-Plus null 语义回归，建议列入 E 并由单测覆盖。

### A5. ✅ 已修复 日程删除缺少「本组可写」校验，队员/组长可删任意日程
- 位置：`.../service/schedule/ForayScheduleServiceImpl.java:108-116`（deleteSchedule）。
- 问题：`deleteSchedule` 只 `dataScopeHelper.requireWritable(userId)`（112 行，仅挡 GUEST），**没有** `requireScheduleWritable(id, userId)`；对比 `updateSchedule:88-92` 显式调用了 `requireScheduleWritable`（92 行）。于是 MEMBER（甚至任何非 GUEST）可以对**不属于自己组**的日程发起删除。
- 触发/复现：队员账号 → `DELETE /foray/schedule/delete?id=<别的组的日程>`。
- 定性：数据越权删除（真 bug）。修复方式极明确：在 112 行后补一句 `requireScheduleWritable(id, userId)`。因属权限缺陷牵动契约，列入 E 交由实现者走退回流程。

---

## B. 过度设计 / 为复刻旧逻辑而多余实现的复杂度（重点）

### B1. 金额「先 2 位归一再乘」的旧口径在三条路径里不一致复刻 — ✅ 已修
- 位置：`foray-module-procurement/.../ForayProcurementAmount.java:53-77`（BigDecimal 路径，不先归一）、`:83-85`（String 路径，先 `decimal()` 归一再乘）、`foray-server/.../service/migration/handler/ProcurementMigrationHandler.java:166-171`（第三处复制，也不先归一）。
- 问题：`ForayProcurementAmount.total(String,String)` 走「先 2 位归一再乘」，`total(BigDecimal,BigDecimal)` 却直接 `unitPrice.multiply(qty).setScale(2,HALF_UP)`。于是 `total(BigDecimal("1.115"), 3) == 3.35`，而 `total("1.115","3") == 3.36`。Service 层的 `applyEditableFields`（`ForayProcurementServiceImpl.java:285`）走的是 BigDecimal 路径，迁移处理器 `computeTotal` 又抄了一份。
- 为什么这是「复刻旧逻辑而变复杂」：列定义是 `decimal(12,2)`，单价本身只可能有两位小数，**「先归一再乘」是防御一个不可能出现的第三位小数**，却催生了三种实现 + 一个真实的分歧（3.35 vs 3.36）。
- 简化建议：删除 `ForayProcurementAmount` 的 String 路径（或让 BigDecimal 路径也先归一），让 `ProcurementMigrationHandler.computeTotal` 复用 `ForayProcurementAmount.total(BigDecimal,BigDecimal)`；保留一套、一个口径。
- **收敛结果**：删除 `total(String,String)`/`decimal`/`display`/`plus`/`sameAmount`/`isZeroOrNull` 等死方法，`computeTotal` 改为直接 `return ForayProcurementAmount.total(unitPrice, quantity)`；脏金额的 `IllegalArgumentException` 由 migrate 捕获记 `amount_mismatch`、总价按空，不整单中断。

### B2. 进度百分比 `(done*200+total)/(2*total)` 在三处重复 — ✅ 已修
- 位置：`foray-module-core/.../business/ForayProjectProgressCalculator.java`（权威纯函数）、`foray-server/.../service/task/ForayTaskServiceImpl.java:309`（getProjectProgress 里用 SQL `selectAcceptStats` 的结果**再算一次**）、`foray-server/.../service/overview/ForayOverviewServiceImpl.java:202-207`（rate 方法同公式）。
- 问题：同一取整公式（`(done*200+total)/(2*total)`，n=0 返回 null）散布三处。`ForayTaskServiceImpl.getProjectProgress` 已经拿到了 `total/done`，却不用现成的 `ForayProjectProgressCalculator.calculate`（其实就在 classpath 上、同一个 Core DTO）。
- 简化建议：`getProjectProgress` 直接调 `ForayProjectProgressCalculator`（它接受 TaskRow 或装成等价输入），`ForayOverviewServiceImpl.rate` 里若语义完全一致也可收敛到同一 helper。至少把 309 行替换为复用，就消除一个漂移风险点。
- **收敛结果**：`ForayProjectProgressCalculator` 新增 `fromCounts(int,int)`/`intOf(Map,String)`；`ForayTaskServiceImpl.getProjectProgress` 与 `ForayProjectServiceImpl.fillProgress` 都改为调它，删各自重复的 toInt。`ForayOverviewServiceImpl.rate` 语义不同（分母含「已取消」），保持独立并加了注释。

### B3. 「逾期/临期边界」一套规则在 Java/SQL/Java 里三次实现 — ✅ 已修
- 位置：`foray-module-core/.../business/ForayDueRule.java`（权威）、`ForayOverviewServiceImpl`（SQL 里 dueBefore/dueBetween）、`ForayWorkbenchServiceImpl.resolveDue + overdueClause/dueSoonClause`（Java 重算）。
- 问题：同一个「纯日期次日 00:00 排他、精确时刻直接比」的规则，纯函数层、总览 SQL、工作台 Java 各写一遍，且工作台已经写错（见 A1）。三版一旦有一处改了（比如改成 48h），其余两处不会跟着变。
- 简化建议：让总览/工作台的对事项判定要么统一走 `ForayDueRule`，要么统一走一段 SQL 视图；至少工作台应复用模块已有的边界函数而非自己重算。
- **收敛结果**：新建 `ForayDueSqlClause`（`overdue`/`dueSoon` 两个 SQL 子句），总览与工作台共用它；72h 常量统一为 `ForayDueRule.DUE_SOON_HOURS`；总览 `dueBefore/dueBetween` 与工作台 `overdueClause/dueSoonClause` 的重复实现删除。

### B4. 采购流水号「FOR UPDATE 行锁取号」逻辑重复两份 — ✅ 已修
- 位置：`foray-server/.../service/procurement/ForayProcurementServiceImpl.java` 的 `nextCode()`，与 `foray-server/.../service/migration/ForayMigrationCodeService.java:61`。
- 问题：`selectForUpdate` → 空则 insert 初值再 `selectForUpdate` → `increaseNextVal` 这一套行锁取号在采购 Service 与迁移取号 Service 各写一遍（后者 `@Transactional(REQUIRED)`，且其 javadoc 上面还把事务传播从 REQUIRES_NEW 改成 MANDATORY 又落到 REQUIRED，叙事前后矛盾，见 D）。
- 简化建议：抽一个 `ForayProcCodeGenerator`（或让迁移 Service 复用既有取号方法），保留单一实现。若担心耦合，至少把两者的事务传播语义统一并写清。
- **收敛结果**：新建 `foray-server/.../service/procurement/ForayProcurementCodeGenerator.java` 作为唯一取号落点（`@Transactional(REQUIRED)`），采购 Service 与迁移处理器都注入它；`ForayMigrationCodeService.java` 已删除。

### B5. 值日「工作日/星期别名表」重复维护两份 — ✅ 已修
- 位置：`foray-module-attendance/.../ForayAttendanceDutyModeEnum.parseWeekday`（认 周一/一/mon/monday/1 … 周日/天/7），与 `foray-server/.../service/migration/handler/DutyMigrationHandler.java` 的 `WEEKDAY_ALIASES`（再写一遍同样的别名映射）。
- 问题：两份「中文/英文/数字 → 1-7」的映射，改一处可能漏另一处。
- 简化建议：迁移处理器调用 `ForayAttendanceDutyModeEnum` 现有的 `parseWeekday`，删掉 `DutyMigrationHandler.WEEKDAY_ALIASES`。
- **收敛结果**：`parseWeekday` 补齐并集（星期一~六/星期日/星期天/七/周七），`DutyMigrationHandler.resolveWeekday` 直接 `return ForayAttendanceDutyModeEnum.parseWeekday(raw);`，`WEEKDAY_ALIASES` 与 `buildWeekdayAliases()` 已删。

---

## C. 死代码 / 无用代码

下列均经 `grep` 全 src + Java test + pytest 校验零调用、零断言，已在本轮审计中**删除**（git 记录 `M`）：

| 文件（`foray-server/.../`） | 删除内容 |
|---|---|
| `service/task/ForayTaskServiceImpl.java` | `static long nowMillis()`（原 661 行）+ `import TASK_DONE_TIME_BEFORE_SUBMIT` + `import java.time.ZoneId` |
| `service/attendance/ForayAttendanceServiceImpl.java` | `private ... findSettled(userId, start)`（原 544 行） |
| `service/overview/ForayMigrationReportServiceImpl.java` | `private static List<String> legacyTables()`（原 150 行） |
| `service/migration/handler/RosterMigrationHandler.java` | `groupsOf(LegacyRecord)` + 两个 import（保留被 pytest 锁定的 `resolveRoleCode`） |
| `service/migration/handler/TaskMigrationHandler.java` | `static LocalDate dateOnly(...)` + import LocalDate |
| `service/migration/ForayMigrationCommand.java` | `summary(Report)` + import List |
| `service/migration/ForayMigrationIssueService.java` | `PendingIssue.of(...)` + `newPendingList()` + import ArrayList（保留 `record PendingIssue`，`recordAll` 仍引用它） |
| `enums/ForayErrorCodeConstants.java` | 死错误码 `TASK_DONE_TIME_BEFORE_SUBMIT(1_100_002_004)` |

上述符号在「doc 注释里声称供测试引用」但实际无任何 pytest/Java 测试断言，删除安全（详见 251 条后端 pytest 全绿 + 编译成功，见 §验证）。

**未删除但仍是死代码/死配置（因被 pytest 契约锁定或影响面不明，仅记录不动作）**：
- `RosterMigrationHandler.resolveRoleCode`（被 `tests/test_migration_rule.py:109` 以源码字符串断言锁定为「契约」——这是 pytest 用源码匹配把实现细节钉死成的伪契约，见 D1）。
- `ForayMigrationProperties.batchSize`（`application.yaml:304` 声明，Java 无任何读取；无 pytest 断言 → 可安全合并进 D/E，但属配置项，保守不改）。

---

## D. 不一致（命名、错误码、权限码、文档规范）

### D1. pytest 用源码正则把「存在某方法」钉成契约，导致 dead code 无法删、且误报对象
- `tests/test_migration_rule.py:109` 断言 `assert "public static String resolveRoleCode(" in source`；`tests/test_overview_api.py:103` 断言 `dateOnly()` 与 `atStartOfDay(ZONE)` 存在（后者把 A1 的错误边界口径也钉死了）。
- 影响：这些断言退化成「源码指纹」，既锁住了 `resolveRoleCode` 让死代码删不掉，又把工作台「当天 00:00」的错误口径固化成 green。建议（E）将这些测试改为**行为断言**（输入输出），而非源码字符串匹配。

### D2. 错误码段头注释漏列 1_100_006（考勤段），且出现连字符风格的冗余分节头
- `.../enums/ForayErrorCodeConstants.java:12-19` 的段头列表从 `1_100_005` 直接跳到 `1_100_007/1_100_009`，**漏掉 `1_100_006` 考勤段**；`:86` 又有节头写成 `// 1-100-006-009 ~ 011`（连字符风格、与全员下划线风格不一致，且是二次分节头）。
- 建议：补上 006 段；删掉 86 行的冗余注释或统一为 `1_100_006_001 ~ 1_100_006_011`。

### D3. 错误码序号跳跃 `SCHEDULE_GROUP_REQUIRED = 1_100_004_006`（前面没有 003/004/005）
- `.../enums/ForayErrorCodeConstants.java:59`。4xx 段第 6 个号却段内序号从 006 起，中间 003-005 空置，易被误认为「丢了三个码」。建议补注释说明预留，或把段内序号归位。

### D4. 「dropped」与「failed」语义混淆
- `foray-server/.../service/migration/ForayMigrationRunner.java` + `ForayLegacyMigrator.java:175`：`row.setDroppedCount(stats.failedCount())`。`drop` 与 `fail` 在迁移上下文里含义不同（丢弃 vs 异常），`DroppedCount` 列被写入 `failedCount()`，命名/语义错位，报告阅读者易误解（row_count 恒等式 `success+dropped==source` 里这个「dropped」实际是「失败」）。建议统一术语为 `failedCount` 或明确文档。

### D5. 事务传播注释自相矛盾 — ✅ 已修
- `.../service/migration/ForayMigrationCodeService.java`：类/方法 javadoc 先写 REQUIRES_NEW，随后改成 MANDATORY，最终代码落 `REQUIRED`，注释一层压一层。建议清理为「为什么用 REQUIRED（随迁移批次事务一起提交/回滚）」的单句说明。
- **收敛结果**：该文件随 B4 一并删除，事务传播语义在 `ForayProcurementCodeGenerator.nextCode` 的 javadoc 里统一为一句「REQUIRED：建单 / 迁移的单条旧记录已把业务行包在事务里，取号要加入那个事务才能保证行锁持有到提交」。

### D6. 迁移命令的退出码文档与现实不符
- `.../service/migration/ForayMigrationCommand.java:31-32` javadoc 声称「退出码 0=成功 1=失败」，但 `exitWith` 只 `log.warn("[exit-code=1]")` 并不 `System.exit`，实际退出码恒为 0。批号前缀也有一处注释写 `mig-yyyyMMddHHmmss` 而代码生成 `auto-yyyyMMdd-HHmmss`（`resolveBatchNo`）。建议二选一并对齐。

### D7. 工作台残留破碎注释
- `.../service/overview/ForayWorkbenchServiceImpl.java:207` 附近 javadoc 里残留一句「// 不复用采购分页的组过滤口径……」的自言自语式注释，与上下文脱节。建议删除。

---

## E. 建议（具体到位置）

1. **工作台纯日期边界改为「次日 00:00」**（对齐 plan.md §2 与 `ForayDueRule`）：`ForayWorkbenchServiceImpl.java:180,183` 从 `date.atStartOfDay(ZONE)` 改为 `date.plusDays(1).atStartOfDay(ZONE)`；同时更新 `:165-171` 那段解释「取当天 00:00 更符合直觉」的注释（它现在维护的是一个与规范相反的口径）。改完会把 `tests/test_overview_api.py:103` 里 `atStartOfDay(ZONE)` 的源码断言变红——那个断言本身需要同步改（见 D1）。此项牵动绿灯契约，本审计**未动手**，由实现者走正规改动+同步测试。
2. **补 `deleteSchedule` 的组级可写校验**：`ForayScheduleServiceImpl.java:112` 后加 `requireScheduleWritable(id, userId)`（对照 92 行 update 已有）。
3. **修正租户切换点**：把 `ForayTokenAuthenticationFilter.java:53-56` 的租户覆盖移到 `chain.doFilter` **之前**，用认证后、过滤链继续执行前拿到的 loginUser 校正租户，真正让业务 SQL 命中该用户租户；否则就删除这段 finally 校正并更新 javadoc，避免误导后续多租户接入者。
4. **统一采购审批判定**：`ForayProcurementOrgResolver.java:36-37` 与 `ForayRoleEnum.canApproveProcurement()` 二选一。若「维护员可录不可批」是产品规则，则删掉 `APPROVER_ROLES` 里的 `MAINTAINER`；若维护员实需参与批复，则改 `canApproveProcurement()` 与角色 javadoc 并同步 BPM 候选人。改后同步 `tests/test_group_scope*` / `test_procurement*` 相关断言。
5. **修事项精度切换残留 due_time**：`ForayTaskServiceImpl.clearNullableFields` 增加「当 `duePrecision` 变成 DATE_ONLY 时也 `wrapper.set(dueTime, null)`」分支（462 行的条件从 `EXACT_TIME && dueTime==null` 扩展为 `(EXACT_TIME && dueTime==null) || DATE_ONLY`），并补一条 Java 单测覆盖「精确→纯日期」切换。
6. **收敛重复计算（B1-B5）**：优先复用 `ForayProjectProgressCalculator`（B2）、`ForayDueRule`（B3）、`ForayProcurementAmount` Big Decimal 口径（B1）、`ForayAttendanceDutyModeEnum.parseWeekday`（B5）、共享取号（B4）。
7. **错误码清理（D2/D3）**：补 `1_100_006_*` 段头、删冗余连字符分节头、给 `1_100_004_006` 加预留说明。
8. **踢掉源码指纹测试（D1）**：把 `test_migration_rule.py:109`、`test_overview_api.py:103` 这类 `"xxx(" in source` 断言替换为真正调用/结果断言，才能让「简化为 X」不再被测试伪契约挡住。
9. **清理 `ForayMigrationProperties.batchSize`**：若无读方，合并入 issue 或删除（连带 `application.yaml:304`），并在文档注明。
10. **（可选）micro 优化**：`LegacyLookup.hasTaskExtraProject`（~116-118 行）连续两次 `selectListByTaskId` 查库，可合并为一次再内存匹配；`MiniJson` 的 `\uXXXX` 只处理 BMP、不处理代理对，飞书中文本通常 UTF-8 字面量、影响小，可留注释说明即可不修。

---

## 验证结果

- **进行过的代码改动**：仅删除 §C 表列出的 8 处确认死代码（低风险、零调用、零测试断言引用）。
- **后端相关 pytest**：`251 passed`（含 migration_rule/identity/schema/issue_lifecycle、overview_api、core_business、release_gate、stage4_*、attendance_*、feishu_sso、group_*、procurement_* 全套）。
- **全量 pytest**（`./run-tests.sh`）：`471 passed, 8 failed`（失败均为 `tests/test_design_system.py`、`test_element_theme.py` 及连带 `test_repo_harness.py`——属前端主题/重制，由并行前端任务改动 `web/` 引起，与后端审计改动无关）。
- **编译**（`bash /tmp/build-foray.sh`）：`BUILD SUCCESS`（5 模块全绿）。