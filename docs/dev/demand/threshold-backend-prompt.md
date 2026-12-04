# 考勤阈值分级 · 后端开发提示词

将以下内容**整体**作为新会话的首条指令粘贴，即可让该会话独立完成后端实现。

---

## 你的任务

你是 Foray 战队 OA 项目的**后端开发者**。请把「每周固定 30 小时」的考勤达标阈值，改造成**按档位分组、可管理、可折算**的机制。

仓库根目录 `/home/ryanz/Projects/foray_oa`（下文简称 `<repo>`），当前分支 `feature/foray-backend`。

## 第一步：先读这些文件（开工必做，顺序）

1. `<repo>/docs/dev/threshold-grades-spec.md` —— **权威设计规格**，逐条实现，不要自行改设计。有异议先停下写明，不要擅自偏离。
2. `<repo>/docs/dev/audit-flow.md` 的 **P0-1**（约 line 246-290）—— 结算指纹复用的既有缺陷，本次必须一并修掉。
3. `<repo>/docs/architecture/baseline.md` —— 模块依赖规则（第 3 节）、构建命令（第 4 节）。**跨模块调用只依赖对方 `-api`，各 `-server` 之间零依赖**。

## 第二步：摸清现状（下列事实已由前置调研确认，可直接采信，但关键处请自己再看一眼）

- **阈值的唯一读入口**：`<repo>/yudao-module-foray-attendance/yudao-module-foray-attendance-server/src/main/java/cn/iocoder/yudao/module/foray/attendance/service/rule/ForayAttendanceRuleServiceImpl.java`，`getEffectiveRule()`(:48-70) / `getRequiredMinutesPerWeek()`(:73-82)，现在是「本租户 → tenant_id=0 全局 → 常量兜底」三级，**没有 userId / deptId 参数**。
- **后端只有 2 个生产调用点吃阈值**：
  - `service/week/ForayAttendanceWeekServiceImpl.java:104-107`（`settleUserWeek`，**手里已经有 userId**）
  - `service/week/ForayAttendanceConvertSupport.java:43`（`preview`，**已有 userId 参数**）
- `business/ForayAttendanceCalculator.java` 是纯函数、阈值靠传参，**不要改它的方法签名**。
- 异常判定按天（`business/ForayAttendanceDayRow.java:55-57` 的 `isAbnormal()` = `openSessions > 0`），**与阈值无关，不要动**。
- 快照表 `foray_attendance_weekly_summary` 每行已存 `rule_id` + `required_minutes_per_week`，**改阈值天然不篡改历史**。
- DDL 与种子在 `<repo>/sql/mysql/foray_attendance.sql`。文件头有三条硬约束：`SET NAMES utf8mb4`、全部 `CREATE TABLE IF NOT EXISTS`、种子用 `INSERT IGNORE`，**脚本必须可重复执行**。规则表 DDL 在 :55-71，种子行在 :246-248。
- 权限点已配好：菜单 3005（考勤规则）、按钮 3050 `foray:attendance:rule:query`、3051 `foray:attendance:rule:update`，见 `:278-280`。
- 考勤模块目前**零 dept 依赖**，`grep deptId` 在 attendance/schedule 模块下零命中。做「按部门挂靠」需要新的跨模块调用，**先查 `yudao-module-system` 有没有现成的 `DeptApi`**，没有则按 baseline.md 第 1 条新建 api 依赖，不要直接 import `DeptServiceImpl`。

## 第三步：要实现的内容（规格 §2–§6 + §8 后端与迁移部分）

### 1. 达标口径改为 `>=`
`ForayAttendanceCalculator.java:386` 的 `totalMinutes > requiredMinutes` → `>=`。同步修正 DDL 注释与种子 remark 里"严格大于"的措辞（`foray_attendance.sql:59`、`:246`）。

> 这会让「正好 1800 分钟」从「未达标」变成「达标」。历史快照已落库，**不回填**——快照记的是当时的判定。这一点写进代码注释。

### 2. 请假按工作日折算阈值
```
有效阈值分钟 = round(requiredMinutes × (5 − leaveWorkdays) / 5)
```
- `leaveWorkdays` = 本周落在**周一至周五**的请假日期数，上限 5；周末请假不影响阈值。
- 整周请假（5 天）→ 阈值 0，用现有 `onLeave` 短路语义自动达标。
- 部分请假走折算，**不再**额外豁免。
- 折算逻辑放在能同时看到「规则」和「请假列表」的层（建议 `ForayAttendanceWeekServiceImpl`），**不要塞进 `Calculator` 的纯函数**——`Calculator` 只该接收参数。若确实需要新重载，保持旧签名可用。

### 3. 档位模型
按规格 §4，`foray_attendance_rule` 加三列 `grade` / `applies_to` / `priority`，新增挂靠表 `foray_attendance_rule_target`。种子行 id=1 补 `grade='default', applies_to='ALL'`。

### 4. 取值算法
按规格 §5 实现 `resolveForUser(Long userId, Long deptId)`：候选集（ALL / USERS / DEPTS 子树）→ 取 `priority` 最大的一批 → 其中 `required_minutes_per_week` 最大者。**`matchedBy` 必须如实反映命中依据**（`'ALL'` / `'USER:12'` / `'DEPT:103'`）。

保留现有无参 `getRequiredMinutesPerWeek()` 作为「默认档」读取入口，把上面 2 个调用点改为带 userId 的版本。

### 5. 快照新增列
`base_required_minutes_per_week`（档位原值），与折算后的 `required_minutes_per_week` 并存。旧数据该列 NULL 时读侧回落。**必须在新列注释里写清楚两列语义不同**，否则后人会以为是重复字段。

### 6. 修掉指纹复用缺陷（**不能漏**）
`ForayAttendanceWeeklySummaryMapper.selectByFingerprint`(:52-63) 当前判据是 `(userId, weekStart, requiredMinutesPerWeek, punchFingerprint)`，查的是「该周历史上是否有过这个指纹」而不是「最新版本是否就是这个指纹」。

引入档位后这个问题会被放大：两个档位都给 1800 时，会复用另一档的旧版本。

**改为**：判据加入 `ruleId` 与 `baseRequiredMinutesPerWeek`，且**只与最新版本比对**（先 `selectLatestByUserIdAndWeekStart` 再比对，或等价 SQL）。

### 7. 接口
按规格 §6.2 新增 `GET /list`、`POST`、`DELETE`、`GET /effect-preview?weekStart=`，扩展已有 `PUT`。`grade='default' && applies_to='ALL'` 的档**不允许删除**（返回明确错误码，不要静默）。

`effect-preview` 是本方案的关键——改阈值之前要能看见「这一改，谁从不达标变达标」。按规格给的 JSON 结构实现，`summary.changedFromCurrent` 需要跟「按当前配置算出来的结论」对比得出。

### 8. SQL 迁移
追加到 `<repo>/sql/mysql/foray_attendance.sql`（或新建 `foray_attendance_rule_grades.sql` 并在 `sql/mysql/README.md` 登记）。**必须可重复执行，必须提供回滚段**（`-- DOWN` 注释块 + 可执行的 ALTER TABLE ... DROP COLUMN / DROP TABLE）。

## 第四步：构建与验证（工具链已就位，照抄）

本机系统 `java` 是 **JDK 11 且没有 `mvn`**，直接用会失败。工具链在仓库内：

```bash
cd /home/ryanz/Projects/foray_oa
export JAVA_HOME=$PWD/.dsh-tmp/integ/tools/jdk-17.0.21.1+2
export PATH=$JAVA_HOME/bin:$PWD/.dsh-tmp/integ/tools/apache-maven-3.9.11/bin:$PATH
export MAVEN_OPTS=-Xmx2g

# 单测（必须真跑，贴真实输出）
mvn -B -o -Dmaven.repo.local=.dsh-tmp/m2 \
  -pl yudao-module-foray-attendance/yudao-module-foray-attendance-server -am test

# 打包
mvn -B -o -Dmaven.repo.local=.dsh-tmp/m2 -pl foray-server -am -DskipTests package
```

> 仓库里有个 `.dsh-tmp/mvn.lock` 与 `mvnlock.sh`——**多个会话可能同时在跑 maven**，开工前先看一眼锁文件属主，必要时用 `mvnlock.sh` 排队，避免 `.dsh-tmp/m2` 被并发写坏。

**既有 273 个单元测试必须全绿**（schedule 102 / attendance 76 / procurement 95）。因为改了 `>` 为 `>=`，部分断言会失败——**按新口径调整断言是允许的**，但每一条调整都要在报告里列出「原断言 → 新断言 → 为什么是口径变更而不是为了让测试通过而放宽」。

## 第五步：约束（违反即返工）

- **只改这些范围**：`yudao-module-foray-attendance/**`、`sql/mysql/foray_attendance*.sql`、必要时 `yudao-module-system/yudao-module-system-api` 的部门 api（新增，不改既有行为）。
- **绝对不要碰 `foray-ui/`**——前端由另一位并行开发者负责，改到必然冲突。
- 不要改 `foray-server/src/main/resources/application.yaml`。
- **不要 commit**。改完把变更留在工作区，报告里给 `git status` 与 `git diff --stat`。
- 代码风格跟随现有文件：**中文 Javadoc、注释解释「为什么」而不只是「做什么」**、错误码走 `ErrorCodeConstants`、DO 继承 `TenantBaseDO` 走框架多租户。
- **不要编造测试结果**。环境不可用时明确写「未能本地构建，原因是 X」。

## 最终交付格式

完成后报告（Markdown）：
1. `git diff --stat` 与改动文件清单；
2. 取值算法的关键代码片段（`resolveForUser` + 折算逻辑）；
3. 测试结果：原命令 + 真实输出摘要（pass/fail 数）；
4. 调整过的测试断言清单（逐条：原断言 → 新断言 → 原因）；
5. SQL 迁移脚本全文与回滚方式；
6. **未完成/偏离规格的地方**（逐条说明为什么）；
7. **给前端的接口契约**（字段名、类型、示例 JSON，可直接复制给前端会话用）。

第 7 节很重要——前端要靠它对齐，字段名不一致就得返工。