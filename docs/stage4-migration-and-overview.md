# 阶段 4 · 汇总与迁移

这一份记录阶段 4 交付了什么、为什么这么做、怎么验证的，以及哪些**还没**做完。
对应 `plan.md` 第 5 节阶段 4「总览、工作台、数据质量页；一次性迁移脚本 + 迁移校验报告」，
出口条件是「迁移后差异清单为空或已逐条签认」。

---

## 1. 这一轮交付了什么

| 交付物 | 形态 | 说明 |
| --- | --- | --- |
| 三张迁移表 | `sql/foray-migration-schema.sql` | `foray_legacy_id_map` / `foray_migration_issue` / `foray_migration_batch` |
| 旧数据迁移命令 | `--foray.migration.run=true` 启动参数 | 独立 Java 入口，幂等批次，可断点重跑 |
| 七个表处理器 | `service/migration/handler/` | projects / roster / milestones / schedule / tasks / duty / procurement |
| 样本数据源 | `LegacySampleBuilder` | 七张旧表的构造样本，含脏数据；落文件后可复现 |
| 总览接口 | `GET /admin-api/foray/overview/summary` | 项目 / 事项 / 采购 / 考勤四块计数 |
| 工作台接口 | `GET /admin-api/foray/workbench/summary` | 我的待办、待批复采购、本周考勤、群体风险 |
| 数据质量接口 | `GET /admin-api/foray/migration/quality` | 七条口径 + 未解决条目按 kind 分组 |
| 迁移报告接口 | `GET /admin-api/foray/migration/report` | 批次级表计数、前后行数、收口判定 |

**不在这一轮**：这四个接口的前端页面、旧门户的历史数据真实导出回放、迁移后的回滚演练。

---

## 2. 三张迁移表

### 2.1 `foray_legacy_id_map`（旧 id → 新 id）

| 列 | 类型 | 说明 |
| --- | --- | --- |
| `legacy_table` | varchar(32) | 旧表名（`projects` / `roster` / …） |
| `legacy_id` | varchar(64) | 旧记录 id（飞书 `record_id`，按字符串存，不假设是数字） |
| `target_table` | varchar(64) | 落地的新表 |
| `target_id` | bigint | 新表主键 |
| `checksum` | char(64) | 旧记录规范化 JSON 的 sha256 |
| `batch_no` | varchar(32) | **首次**登记该行的批次号 |

唯一键 `uk_table_legacy (legacy_table, legacy_id)`；辅助索引 `idx_target (target_table, target_id)`、`idx_batch (batch_no)`。

**幂等靠什么**：先按 `(legacy_table, legacy_id)` 查，命中了就走 update 分支。
第二次跑同一份样本时，业务行一条都不该新增——这是判断「重跑安全」的唯一标准。

**checksum 漂移**：旧记录内容变了（有人在旧门户改了数据）时，不静默覆盖，
而是写一条 `kind = checksum_drift` 的问题并保留**原 `target_id`**。
换句话说：漂移只让数据进人工确认清单，绝不改变已经建立的映射关系。

### 2.2 `foray_migration_issue`（人工确认清单）

| 列 | 说明 |
| --- | --- |
| `legacy_table` / `legacy_id` | 出问题的旧记录 |
| `target_table` / `target_id` | 已落地的新行（没落地时为 NULL） |
| `kind` | 九种之一，见下 |
| `detail` | 人话说明，直接给运维看 |
| `resolved` | `BIT(1)`，默认 `b'0'` |
| `resolve_note` | 人工处理说明 |

**这张表刻意没有唯一键**：一条旧记录可以同时踩多个坑（比如既找不到主责组、又缺截止时间），
如果用唯一键约束「一条记录一行」，第二个问题就会写失败。去重放在 Service 层按
`(legacy_table, legacy_id, kind)` 判断。

**`resolved` 只由人工动作置位**：绑定已有账号 / 新建停用账号 / 标记 dropped 三个动作之一。
迁移脚本永远不自己把问题标成「已解决」——否则「出口条件是 unresolved = 0」这句话就失去意义。

九种 `kind`：

| kind | 含义 |
| --- | --- |
| `user_unmatched` | 花名册里的人在系统里对不上 |
| `invalid_link` | 关联指向的项目/事项不存在 |
| `unknown_enum` | 旧值不在字典里，已兜底 |
| `checksum_drift` | 旧记录内容变了 |
| `row_count_mismatch` | 行数不守恒 |
| `amount_mismatch` | 旧总价与新算总价不等 |
| `data_issue` | 旧数据本身标了非法 |
| `dropped` | 人工确认不迁移 |
| `other` | 其它 |

### 2.3 `foray_migration_batch`（批次台账）

一行 = 一个批次里一张表。记录源条数 `source_count`、成功数 `success_count`、失败数 `failed_count`、
人工确认不迁移的 `dropped_count`、本次新插入的 `inserted_count`、复用已有行的 `updated_count`、
问题数 `issue_count`、**前后行数** `before_rows` / `after_rows`、状态 `status` 与起止时刻。

恒等式：`success_count + dropped_count = source_count`；失败数 = `source_count - success_count - dropped_count`。
唯一键 `uk_batch_table (batch_no, legacy_table)`：同一批次同一张表重复跑时更新这一行而不是插新行。

`before_rows` / `after_rows` 单独落列的理由：二次跑时 `inserted_count` 恒为 0，
「没有重复插入」这件事只能靠前后行数相等来证明，而**空跑也要量**，
所以这两个数字不能被 `dryRun` 短路成 0。

---

## 3. 迁移命令怎么跑

```bash
set -a; source docker/foray.env; set +a
$JAVA_HOME/bin/java -Xmx768m -jar foray-server/target/foray-server-0.1.0-SNAPSHOT.jar \
  --spring.profiles.active=local \
  --foray.migration.run=true \
  --foray.migration.sample-enabled=true \
  --foray.migration.batch-no=2026-w1-0001 \
  --server.port=0
```

配置项（`foray.migration.*`）：

| 键 | 默认 | 说明 |
| --- | --- | --- |
| `run` | `false` | **默认关闭**。只有显式打开才执行迁移，避免误启动就跑。 |
| `source-path` | 空 | 旧数据导出目录；填了就优先读文件 |
| `sample-enabled` | `false` | `source-path` 为空时用内置构造样本 |
| `dry-run` | `false` | 只走换算与校验，不写业务行；**行数照量** |
| `batch-no` | 空 | 不传则生成 `auto-yyyyMMdd-HHmmss` |
| `verify-after-run` | `true` | 跑完是否输出校验结论 |

**`--server.port=0` 不是可选项**：不给会与常驻的 48080 实例抢端口。
`--spring.main.web-application-type=none` 也不行——会报
`authenticationManagerBean ... required a bean of type AuthenticationConfiguration`，
因为 Web 上下文关掉后 Spring Security 的装配前提不成立。

退出码语义：迁移未收口时打 `[run][exit-code=1]` 但不 `System.exit`——
这个进程同时可能是一个临时起的 Web 实例，硬退会让上层的健康检查误判。

---

## 4. 七个表处理器

| 旧表 | 目标表 | 关键规则 |
| --- | --- | --- |
| `projects` | `foray_project` | 空名落 `(未命名)` 并进清单；未知状态兜底 `筹备中` 并记 `unknown_enum`；结束早于开始记 `data_issue` |
| `roster` | `system_users` | **不建号**，只做双键匹配（飞书 id → 姓名唯一）；对不上进清单 |
| `milestones` | `foray_milestone` | 关联项目缺失记 `invalid_link`；纯日期落 `target_date`，否则 `target_time` |
| `schedule` | `foray_schedule` | 展示态别名归一（待进行/进行中/已结束 → 正常）；返回归一结果，调用方据此记 issue |
| `tasks` | `foray_task` | 多项目按 `record_id` 字典序取首个为主项目，其余进 `foray_task_extra_project`；`待验收` → `exec_status=1` 且 `accept_result` 留空 |
| `duty` | `foray_attendance_duty` | `duty_date` 与 `weekday` 二选一；两者都空记 `dropped` |
| `procurement` | `foray_procurement` | 一级分类不在七类落「其他」；总价 = 单价 × 数量重算，与旧值不等记 `amount_mismatch`；**旧编号不沿用**，按取号服务重新生成 |

三条跨表的约定：

1. **处理器不登记映射、不写 issue**。映射登记与问题写入都在 `ForayLegacyMigrator` 里做，
   这样每个处理器只负责「把一条旧记录变成一行新数据」这一件事。
2. **一条旧记录一个事务**。业务行与映射行同事务提交；问题记录刻意放在事务外——
   业务行回滚了，「这条记录为什么没迁成功」的证据还得留下。
3. **处理器各自把新主键塞回上下文**（`ctx.putResolved`），下游表靠它解析关联。
   按名称复用已有行时也要塞，否则下游挂不上。

---

## 5. 这一轮踩的坑（都是实测踩出来的）

### 5.1 采购单 `code` 没有默认值

`foray_procurement.code` 是 `NOT NULL` 且无默认值，而 MyBatis-Plus 对 `null` 字段**不写列**。
第一次空跑三条采购全失败：`Field 'code' doesn't have a default value`。
修法是处理器显式调 `ForayProcurementCodeGenerator.nextCode(season, category1)` 取号（与线上建单共用同一套行锁取号）。
顺带确认了一条业务事实：**旧门户的采购编号不沿用**，新系统按 `<赛季>-<分类缩写>-<4位流水>` 重新生成。

### 5.2 空跑不量行数

`long before = dryRun ? 0 : countRows(...)` —— 空跑永远显示 0 行。改成无条件量。

### 5.3 `LegacyLookup.countRows` 少两张表

`switch` 里只有五张表，值日与人员显示 `-1`。补齐 `foray_attendance_duty` 与 `system_users`。

### 5.4 【最关键】迁移上下文按表重建，跨表解析全断

`ForayMigrationRunner.runTable` 里每张表都 `new MigrationContext(batchNo, dryRun)`，
于是里程碑/日程/事项看不到上一张表解析出的主键——**所有关联都被误记成 `invalid_link`**，
而且行数看起来是「对的」（都走了按名称复用分支），很有欺骗性。
改成整个批次共用一个 `MigrationContext`。

### 5.5 issue 按表重复落库

上下文共享之后，`writeIssues` 遍历整个 `ctx.getIssues()`，把前面几张表的问题
又写进当前表名下，未解决数从 12 涨到 59。
修法：上下文加一个 `issueCursor`，每张表开跑时 `beginIssues(...)` 记下水位，
写入时只取 `getIssuesSince(...)` 这一段。

### 5.6 换批次号重跑时项目全走复用分支

`putResolved` 只在「新插入」分支调用，换批次重跑时项目全部命中按名称复用，
下游又挂不上。修法两条：复用分支也要 `putResolved`；
另外每张表开跑前 `primeResolved(...)`，把映射表里已有的解析结果预热进上下文。

### 5.7 控制器 package 与目录不一致 → 接口少 `/admin-api` 前缀

`ForayOverviewController.java` 放在 `controller/admin/overview/` 下，
但 `package` 写成了 `service.overview`。编译能过、Spring 也能扫到，
可 yudao 的 `/admin-api` 前缀处理器**按包名**判断，只在 `controller.admin.*` 上加前缀——
结果这个接口对外是 `/foray/overview/summary`，前端一律 404。
这类错编译期抓不到，现在由 `tests/test_overview_api.py::test_controller_packages_match_their_directories` 守住。

### 5.8 根级 `@GetMapping` 不是好写法

`@RequestMapping("/foray/overview")` + 无参 `@GetMapping` 时，
方法映射的路径可能被前缀处理器漏掉。改成显式 `@GetMapping("/summary")`。
所有方法级映射都该带子路径，这条已经写进测试。

### 5.9 空集合查询退化成「查全部」的老问题

`issueMapper.selectListByKinds(null)` 返回 `List.of()`——这是阶段 2 定下的规矩
（空集合绝不退化成查全部）。但质量页恰恰要「不过滤 kind」。
正确做法是**再加一个语义明确的方法** `selectUnresolvedList()`，
而不是把这个安全默认改掉。

### 5.10 列加了但 setter 没调

`before_rows` / `after_rows` 两列加了、DDL 也改了，
但 `recordBatch` 里忘了 `row.setBeforeRows(...)`，接口永远返回 `null`。
现在测试同时断言 DDL 里有列**且**代码里有赋值。

### 5.11 「已映射」按批次数会读成 0

重跑时旧记录命中的是历史批次留下的映射行（`batch_no` 保持首次登记值，这正是幂等的关键），
只数本批次必然为 0。改成跨批次 `countAll()`——
要回答的问题是「库里现在有多少条旧记录能对上目标行」。

---

## 6. 实测回执

### 6.1 迁移命令（样本数据，连跑三遍）

| 批次 | 结果 |
| --- | --- |
| `rel-r11` 第一遍 | milestones 4 → 6 行（新插 2 条）；其余表行数不变（复用既有行）；未解决 12 条 |
| `rel-r11` 第二遍 | **行数全变、inserted 全 0**；映射表恒 21 行；问题 12 条不增 |
| `ui-r1` / `ui-r2` | 与 `rel-r11` 第二遍完全一致：`foray_project 9→9`、`system_users 29→29`、`foray_milestone 6→6`、`foray_schedule 5→5`、`foray_task 18→18`、`foray_attendance_duty 3→3`、`foray_procurement 8→8` |

未解决的 12 条分布（构造样本里的脏数据，符合设计预期）：

| 表 | 条数 | kind |
| --- | --- | --- |
| projects | 2 | `data_issue` × 1、`unknown_enum` × 1 |
| roster | 5 | `user_unmatched` × 5 |
| milestones | 1 | `invalid_link` × 1 |
| schedule | 1 | `data_issue` × 1 |
| duty | 3 | `user_unmatched` × 2、`dropped` × 1 |
| tasks / procurement | 0 | — |

采购编号生成正确：`2026-QT-0001`（其他）、`2026-BZJ-0002`（标准件）、`2026-DJ-0002`（电机），
总价 `200.00` / `350.00` / `514.00`。

### 6.2 四个接口（真库，tenant 1）

`GET /admin-api/foray/overview/summary`（admin，全组可见）：

```json
{"visibleDeptIds":null,"allGroups":true,
 "projects":{"total":9,"inProgress":4,"preparing":4,"finished":0,"archived":1},
 "tasks":{"total":18,"notStarted":8,"inProgress":3,"blocked":1,"done":6,"cancelled":1,
          "overdue":2,"dueSoon":1,"completionRate":33},
 "procurement":{"total":8,"pendingApproval":0,"approved":4,"purchased":0,"totalAmount":1234.0},
 "attendance":{"settledMembers":0,"okMembers":0,"onLeaveMembers":0,"anomalyMembers":0,"okRate":0}}
```

跨组隔离（同一接口、不同账号）：

| 账号 | 组 | `allGroups` | `visibleDeptIds` | 项目 | 事项 | 采购 |
| --- | --- | --- | --- | --- | --- | --- |
| mec001 | 机械 | false | `[155]` | 7 | 10 | 4 |
| alg001 | 算法 | false | `[158]` | 1 | 5 | 1 |

`GET /admin-api/foray/migration/quality`（admin）：

| 口径 | 计数 | 通过 |
| --- | --- | --- |
| `missing_owner` 缺负责组 | 3 | 否 |
| `missing_due` 缺截止时间 | 8 | 否 |
| `status_accept_conflict` 状态与验收不一致 | 1 | 否 |
| `end_before_start` 结束早于开始 | 1 | 否 |
| `invalid_link` 失效关联 | 0 | 是 |
| `attachment_pending` 附件待重传 | 0 | 是 |
| `week_hours_out_of_range` 考勤周时长越界 | 0 | 是 |

未解决条目 12 条，分组 `data_issue 2 / dropped 1 / invalid_link 1 / unknown_enum 1 / user_unmatched 7`。

维护员的迁移接口返回 `{"code":0,...}`；组长与队员调用返回
`{"code":403,"msg":"没有该操作权限"}`——`foray:migration:query` 只授给站长与维护员。

`GET /admin-api/foray/migration/report`（最近批次 `ui-r2`）：

```json
{"batchNo":"ui-r2","settled":false,"unresolvedIssues":12,"mappedRows":21,"failedRows":0,
 "tables":[{"legacyTable":"projects","beforeRows":9,"afterRows":9,"insertedCount":0,"conserved":true},
           {"legacyTable":"roster","beforeRows":29,"afterRows":29,"insertedCount":0,"conserved":true},
           {"legacyTable":"milestones","beforeRows":6,"afterRows":6}, …]}
```

`settled` 为 `false` 是**正确**的：12 条人工确认条目还挂着没签认。
按 `plan.md` 的出口条件，收口要求「差异清单为空或已逐条签认」。

### 6.3 测试

`python3 -m pytest tests -q` → **342 passed**。
新增覆盖：迁移三表的 DDL 与字段镜像、幂等登记的四种结果、checksum 漂移不改目标、样本确定性、
七个处理器的换算规则、批次级上下文共享、问题不跨表重复、四个接口的口径与权限码、
控制器 package 与目录一致。

---

## 7. 数据质量页的七条口径

| key | 判定 | 为什么重要 |
| --- | --- | --- |
| `missing_owner` | `owner_dept_id IS NULL` 的项目/事项，或无组的采购单 | 没有主责组的记录不会出现在任何组的列表里，等于迁移后消失 |
| `missing_due` | 未完成事项既无 `due_time` 也无 `due_date` | 没有截止边界就进不了临期与逾期统计 |
| `status_accept_conflict` | `exec_status = 3`（已完成）却 `accept_result <> 1` | 完成只看验收通过；两者矛盾说明旧数据状态被手改过 |
| `end_before_start` | 项目计划或日程的结束早于开始 | 时间轴会画成负长度 |
| `invalid_link` | 关联关系解析不上 | 迁移期最需要盯的一类，通常是目标行没迁过来 |
| `attachment_pending` | `legacy_name` 有值但 `file_id` 为空 | 旧附件只迁了元数据，二进制要接入飞书后重新拉取 |
| `week_hours_out_of_range` | 周时长 > 168 或 < 0 | 一周物理上限，越界说明时长算错 |

单条口径查询失败时返回 `-1` 并 `log.warn`，**不让整个接口 500**：
观测接口自己挂掉比数据有问题更糟，`-1` 让前端显示「未知」，
比假装 0（看起来一切正常）安全。

---

## 8. 已知缺口

| 缺口 | 影响 | 后续 |
| --- | --- | --- |
| 真实飞书导出未回放 | 现在的结论全部基于构造样本；真实数据的字段缺失形态可能更多 | 拿到真实导出后用 `--foray.migration.source-path` 指过去重跑，先 `--dry-run` |
| 回滚演练未做 | `docs/stage0-id-mapping.md` 的三级回滚方案（L1 单批 / L2 整阶段 / L3 上线后）没有实测 | 上线前在预发库跑一遍 L1 |
| 前端四页未做 | 只有接口，看不到界面 | `plan.md` 阶段 4 的「总览/工作台/数据质量页」前端部分 |
| 附件二进制未迁 | 只迁了 `legacy_name` | 接入飞书后按 name 重新拉取并补 `file_id` |
| 人员自动建号未实现 | 对不上的人只在清单里，需要人工处理 | 按 `docs/stage0-id-mapping.md` §3 的三选一动作，本轮只落清单 |
| 多租户下迁移不隔离 | `foray_migration_*` 三表进了 `ignore-tables`，全局共享 | 单体 + 单租户无影响；多租户部署需加租户维度 |

---

## 9. 与 `plan.md` 的对应

- 阶段 4「总览、工作台、数据质量页；一次性迁移脚本 + 迁移校验报告」——本轮完成**后端部分**：
  四个接口 + 迁移命令 + 三个校验输出（批次台账、问题清单、报告）。
- 出口条件「迁移后差异清单为空或已逐条签认」——当前 `unresolvedIssues = 12`，
  这 12 条要人工签认才算收口；`settled` 字段就是这句话的可执行版本。
- §6.1「迁移前算记录数与关键字段校验和，迁移后比对出差异清单」——
  校验和落在 `foray_legacy_id_map.checksum`，差异清单就是 `foray_migration_issue`。
- §7 第 1 条「一次性迁移至新 SQL 库，不双写」——本轮没有做任何双写或同步回写，
  旧门户在只读窗口内继续可查。
- §9「不做飞书多维表格同步/回写」——迁移是单向的一次性导入，不建立任何持续同步。

字段怎么从旧值换到新列，一律以阶段 0 的两份对照表为准，本文不重复抄写：

- `docs/stage0-field-mapping.md`——每张旧表的字段形状、默认值、枚举与别名、附件与人员的形态；
- `docs/stage0-id-mapping.md`——id 映射表结构、人员双键四级匹配、组别与角色归一、校验八项、回滚三级。

本文只在实操层面补充「按这两份表做出来之后实际踩到了什么」。