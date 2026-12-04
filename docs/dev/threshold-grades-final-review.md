# 考勤阈值分级：最终审查报告

- 审查对象：`feature/foray-backend` @ `23a5826`
- 审查人：独立审查（未参与实现）
- 审查日期：2026-12-04
- 依据：`docs/dev/threshold-grades-spec.md`（设计规格）、`docs/dev/threshold-grades-api-contract.md`（冻结契约）、`docs/dev/tenant-gap-threshold-grades.md`（多租户隐患）
- 基线：NAS 后端 `http://192.168.15.163:18080` 已部署最新 jar

---

## 1. 结论

**不通过（需修 1 条 P0 + 2 条 P1 后再交付）。**

核心算法（§2 `>=`、§3 折算、§5 取值链路与部门子树、§6.3 指纹）**全部按规格落地，方向和边界都没有写反**，这部分质量是达标的。阻断交付的是**交付口径问题**：契约 §3 明确要求周视图回填 `matchedBy`，最后一个 commit `23a5826` 的标题就叫「周视图回填档位三件套」，但**实际回填的只有 `grade` / `ruleId` / `baseRequiredMinutes`，`matchedBy` 恒为 `null`**，且没有任何测试覆盖。这属于「声称做了、实际没做、测试没拦住」的交付质量问题，必须在交付前修正——否则这条验收结论本身不可信（下次同样的缺口还是会漏过去）。

除 P0 外，另有一条**并发 500**（`replaceTargets` 读-判-写无守卫，实测两次 `code:500`）和一条**规格遗漏**（§2 要求周视图带「口径版本标识」，未实现）需要修。

| 级别 | 数量 | 摘要 |
|---|---|---|
| P0 | 1 | 周视图 `matchedBy` 恒为 null，与契约 §3 和 commit 声明不符 |
| P1 | 3 | `replaceTargets` 并发撞唯一键 500；§2 口径版本标识缺失；历史快照 `ruleId` 无值被误标成 default 档 |
| P2 | 5 | 档位删除是逻辑删除；预览未展示 `matchedBy`；孤儿挂靠回填假名字；预览行时延；`/rule/` 不存在路径回 200 |

---

## 2. 规格符合性逐条表

| 规格条款 | 是否实现 | 证据（文件:行号） | 说明 |
|---|---|---|---|
| §2 判定口径 `>` → `>=` | ✅ | `business/ForayAttendanceCalculator.java:388` `boolean ok = onLeave \|\| totalMinutes >= requiredMinutes;` | 单测 `ForayAttendanceCalculatorTest` 中「恰好 1800 达标」断言已改（见 D 节） |
| §2 库内 remark「严格大于」→「不少于」 | ✅ | `sql/mysql/foray_attendance_rule_grades.sql` §4 `UPDATE ... REPLACE(remark,'严格大于','不少于')`；NAS 实测 id=1 remark = 「默认周出勤要求：不少于 30 小时」 | — |
| §2 周视图带「口径版本标识」 | ❌ **未做** | `controller/admin/week/vo/ForayAttendanceWeekRespVO.java` 无任何口径版本字段；全仓 grep `口径版本\|specVersion` 无实现 | P1-2 |
| §3 折算 `round(required × (5 − leave) / 5)` | ✅ | `service/week/ForayAttendanceWeekServiceImpl.java:610-621` `(int) Math.round((double) baseMinutes * (WORK_DAYS_PER_WEEK - leaveWorkdays) / WORK_DAYS_PER_WEEK)` | 用 `Math.round` 非截断；单测 `ForayAttendanceWeekServiceTest` 覆盖 1800→1440、1810×3/5=1086、1500×4/5=1200 |
| §3 `leaveWorkdays` 只数周一~周五、上限 5 | ✅ | `ForayAttendanceWeekServiceImpl.java:629-648` 跳过 `SATURDAY`/`SUNDAY`、`Set` 去重、到 5 即 break | 单测：周末请假不折算（1800 保持 1800）、7 天全请假（含周末）上限 5 → 0 |
| §3 整周请假 → 阈值 0 → 自动达标 | ✅ | 同上 + `ForayAttendanceCalculator.java:388` `onLeave \|\|` | 单测 `fullWeekLeaveProratesToZero`：required=0、metRequired=true |
| §3.1 `onLeave` 仍作短路 | ✅ | `ForayAttendanceCalculator.java:388` | 语义未变 |
| §3.2 快照区分 base / actual | ✅ | `ForayAttendanceWeeklySummaryDO` / 迁移 §3 新列 `base_required_minutes_per_week`；写入 `ForayAttendanceWeekServiceImpl.java` settle 路径两列同写 | NAS 实测新旧行并存：旧行 base=NULL，新行 base=1800/1500 |
| §3.2 旧数据 NULL 读侧回落 | ✅ | `ForayAttendanceWeekServiceImpl.java:659-666` `baseMinutesOf` | 单测 `baseMinutesFallsBackForLegacyRows`；NAS 实测 2026-11-30 v13 行 settled=true、baseRequiredMinutes=1800 |
| §4.1 三列 grade/applies_to/priority | ✅ | `sql/mysql/foray_attendance_rule_grades.sql` §1.1-1.3（information_schema + PREPARE 幂等） | NAS 实测四档字段齐全 |
| §4.2 挂靠表结构 + uk + idx | ✅ | 迁移 §2 `CREATE TABLE IF NOT EXISTS foray_attendance_rule_target`，uk 4 列不含 deleted | NAS 实测唯一键生效（并发测试触发 Duplicate entry，见 B 节） |
| §5 候选集 A/B/C | ✅ | `dal/mysql/ForayAttendanceRuleMapper.java` `selectEnabledRules(userId, targetRuleIds)`：`applies_to IS NULL OR 'ALL' OR (IN ('USERS','DEPTS') AND id IN targetRuleIds)` | — |
| §5 部门子树：**自身 + 全部祖先** | ✅ | `service/rule/ForayAttendanceRuleServiceImpl.java:335-355` `resolveDeptChain`：先 `chain.add(deptId)` 再追加 `deptApi.getParentDeptList` 结果；`DeptServiceImpl.java:253-272` 返回的祖先链**不含自身**，两者互补正确 | NAS 实测：挂 DEPT 101（深圳总公司）→ 部门 103/104 的用户命中 `matchedBy=DEPT:101`；反例：挂 DEPT 108（长沙分公司下）→ 只命中 108 自身 1 人，103/104 不命中 |
| §5 priority 最大一批 | ✅ | `ForayAttendanceRuleServiceImpl.java:110-114` `GRADE_ORDER` | — |
| §5 同批取 requiredMinutes **最大**（宽松优先，不能写反） | ✅ **方向正确** | `ForayAttendanceRuleServiceImpl.java:110-114` `requiredMinutesPerWeek` **降序** | 专门核查项，未写反 |
| §5 全局 ALL 档 tenant_id=0 | ✅ | `ForayAttendanceRuleMapper.java` `selectDefaultGlobalRule`（SQL 内 `tenant_id = 0`）+ `TenantUtils.executeIgnore` | — |
| §5 兜底 1800 + ruleId=0 + warn | ✅ | `ForayAttendanceRuleServiceImpl.java:196-220` | — |
| §5 `matchedBy` = ALL / USER:x / DEPT:x | ⚠️ **接口层 OK，周视图缺** | 预览：字符串直拼（`ForayAttendanceRuleServiceImpl.java` 预览循环）；周视图：`ForayAttendanceWeekServiceImpl.java:539-549` 未 `setMatchedBy`；`fillSnapshotView:481-514` 亦无 | P0-1。实测 `/week/my` 返回 `matchedBy: null` |
| §6.1 `resolveForUser` / 保留无参入口 | ✅ | `ForayAttendanceRuleServiceImpl.java:164-192` / `:359-387` | — |
| §6.2 CRUD + effect-preview | ✅ | `controller/admin/rule/ForayAttendanceRuleController.java` | 实测错误码 052 / 053 / 054 / 055 / 057 均正确 |
| §6.2 禁止删 default+ALL | ✅ | `ForayAttendanceRuleServiceImpl.java:484-502` | 实测 `code 1030001053` |
| §6.3 指纹加 ruleId + base，只比最新版本 | ✅ | `dal/mysql/ForayAttendanceWeeklySummaryMapper.java:77-94` 先 `selectLatestByUserIdAndWeekStart` 再逐字段 `Objects.equals` | 不是「历史出现过」，是比较最新一条 |
| §7 规则管理页 | ✅ | `foray-ui/src/views/attendance/rule/{RuleListView,RuleDrawer,RuleEffectPreview}.vue` | — |
| §7 周视图小字 | ✅ | `foray-ui/src/views/attendance/helpers.ts:125-157` `weekGradeNote` | 用 grade/leave/base/actual；**未用 matchedBy**（与 P0-1 同源） |
| §7 修 `\| 1800` 兜底 | ✅ | 全仓 grep `|| 1800` / `?? 1800` 无命中 | — |
| §8 129 单测全绿 | ✅ | `target/surefire-reports` 9 个测试类合计 **158** 个用例 0 失败（mtime 2026-12-04 15:22） | 见第 5 节「未能验证」——本审查环境无 maven |
| §8 迁移可重复执行 + down 段 | ✅ | `sql/mysql/foray_attendance_rule_grades.sql`：`CREATE TABLE IF NOT EXISTS` / `INSERT IGNORE` / information_schema 判据 / §2.2 用不存在的表强制失败 / DOWN 段逐步幂等 | lead 已在 NAS 连跑 UP/UP/DOWN/UP 全 exit=0 |
| §9 不做审批流 | ✅ 未做 | 无审批相关代码 | — |
| §9 不做新队员到期回落 | ✅ 未做 | 无时间维度代码 | — |
| §9 不改 Calculator 签名 | ✅ | `ForayAttendanceCalculator.java` 阈值仍为入参 | — |
| §9 不回填历史快照 | ✅ / ⚠️ | 无回填 SQL；但**读侧**给历史行编造了档位（P1-3） | — |

---

## 3. 问题清单

### P0-1　周视图 `matchedBy` 恒为 null，与契约 §3 和 commit 声明不符

- **文件:行号**
  - `yudao-module-foray-attendance/yudao-module-foray-attendance-server/src/main/java/cn/iocoder/yudao/module/foray/attendance/service/week/ForayAttendanceWeekServiceImpl.java:539-549`（`buildWeekView` 已结算分支）
  - 同文件 `:481-514`（`fillSnapshotView`，分页/批量路径）
  - 反例（正确的写法）：`service/week/ForayAttendanceConvertSupport.java:81-83` 在预览分支里设了 `matchedBy`
- **现象**：`GET /admin-api/foray/attendance/week/my` 实际返回
  `{"settled": true, "grade": "default", "matchedBy": null, "ruleId": 1, "baseRequiredMinutes": 1800}`。
  传 `weekStart=2026-03-02 / 2026-05-11 / 2026-11-30` 均为 `matchedBy: null`——因为 `getMyWeek` 先 `settleUserWeek` 再 `buildWeekView`，**永远走已结算分支**，所以该接口的 `matchedBy` 实际 100% 为 null。
- **为什么是问题**
  1. 契约 `docs/dev/threshold-grades-api-contract.md:163` 明确要求周视图返回 `matchedBy`（`ALL` / `USER:12` / `DEPT:103`），规格 §7 也把它列为周视图小字的数据来源；
  2. 快照表没有 `matched_by` 列，已结算分支**必须**靠「快照 `rule_id` → 当前规则 `applies_to` + 挂靠表」反查；作者只反查了 `grade`（`ruleService.getRule(summary.getRuleId())`），漏了 `matchedBy`；
  3. `23a5826` 提交信息声称「周视图回填档位三件套」，实际只回填了 3 个中的 2 个（`grade`/`baseRequiredMinutes`，外加 `ruleId`），**声明与实现对不上**；
  4. 无任何回归用例：`grep setMatchedBy` 在 `service/week/` 只有 ConvertSupport 一处，测试里 `matchedBy` 只出现在 Rule 相关测试里。
- **为什么它是 P0 而不是 P1**：本功能的**核心可解释性**就是「这个人为什么被要求 X 小时」，`matchedBy` 是这个问题的直接答案，也是契约冻结字段。目前前端没消费（`helpers.ts:69` 的 `matchedByLabel` 全仓无 .vue 调用），所以**线上不可见**——但也正因如此，测试和联调都没暴露它。首次有人开始展示这个字段时就会静默拿到 null。
- **建议修法**
  - 在 `buildWeekView` 已结算分支与 `fillSnapshotView` 里补 `respVO.setMatchedBy(...)`：按快照 `rule_id` 取规则，`applies_to='ALL'` → `ALL`；`USERS`/`DEPTS` → 查挂靠表反推命中依据。
  - 更稳的做法：既然结算时本来就有 `ForayAttendanceRuleResolution`（`resolveForUser` 的返回里已经带 `matchedBy`），给 `foray_attendance_weekly_summary` 加一列 `matched_by` 在 settle 时落盘，读侧直接回填。这样也不会被「规则后来被改挂靠」污染历史语义（与 `grade` 目前的取法同病，见 P1-3）。
  - 补回归用例：settle 后 `buildWeekView` 断言 `matchedBy` 等于预期串；批量路径 `buildWeekViews` 同样断言。

---

### P1-1　`replaceTargets` 读-判-写无并发守卫，并发保存必现 500

- **文件:行号**：`service/rule/ForayAttendanceRuleServiceImpl.java:819-872`（`existing = selectListByRuleId(ruleId)` → `existingKeys.contains(key)` → `ruleTargetMapper.insert(...)`），插入处 `:864-871`
- **现象（NAS 实测）**：对 id=2 同时发起 3 个 `PUT /rule`，`targets` 都是 `[{"targetType":"USER","targetId":117}]`：
  ```
  {"code":0,...,"data":true}
  {"code":500,"msg":"系统异常"}
  {"code":500,"msg":"系统异常"}
  ```
  两个失败请求的事务已回滚（最终表里只有 1 行），但用户看到的是系统异常。
- **为什么是问题**：提交信息 `0f6d970` 明确把「并发保存撞唯一键」列为改用差异增删的动机（代码注释 `:805` 也这么写），但差异增删只解决了「内容没变的重复保存」，**没有解决两个请求同时判断「不存在」再同时插入**的经典竞态。`uk_rule_target(tenant_id, rule_id, target_type, target_id)` 会把第二个插入顶掉成 `DuplicateKeyException` → 500。管理员双击保存、或两个管理员同时编辑同一档位，就会命中。这也说明代码注释里「配合 `@Transactional` 失败会回滚」只保证了一致性，没保证可用性。
- **建议修法**（任选其一，推荐 1）
  1. 在 `updateRule` / `createRule` 进入 `replaceTargets` 前对规则行加行锁：`ruleMapper.selectById` 换成 `SELECT ... FOR UPDATE`（或 `updateById` 一个无意义字段做写锁），把同一规则的保存串行化；
  2. 捕获 `DuplicateKeyException` 后重试一次（重新读 + 重新算差集）；
  3. 改回「先按 rule_id 全删再全插」，并配合 1 的行锁——不必在意主键变化，本表没有外部引用。
  无论哪种，都要补一个「并发保存同一条规则」的回归用例（用 `ExecutorService` + 两次调用断言不抛异常、最终行数正确）。

---

### P1-2　规格 §2 要求的「口径版本标识」未实现

- **文件:行号**：`controller/admin/week/vo/ForayAttendanceWeekRespVO.java`（无相关字段）；规格 `docs/dev/threshold-grades-spec.md:23`
- **现象**：规格原文「**所以要在周视图返回里带一个口径版本标识，供前端在必要时提示**」。全仓 grep 无任何实现。
- **为什么是问题**：`>=` 口径上线后，同一份已落库历史快照在新口径下重算可能得出不同结论（例如恰好 1800 分钟的老周）。快照本身不回填（§9 正确），但**读侧没有任何手段告诉用户「这条结论是按旧口径结算的」**。这会让「我上周明明没达标，怎么现在显示达标」这类问题无从解释——而这正是规格写这句话的唯一目的。
- **建议修法**：快照表加 `caliber_version`（或直接用已有的 `calculation_version` + 一张口径版本映射），周视图返回该值；前端小字在「快照 `required` 口径 < 当前口径」时追加一句「该周按旧口径（严格大于）结算」。

---

### P1-3　历史快照 / 兜底场景的 `grade` 靠现查规则编造，会显示错误档位

- **文件:行号**：`ForayAttendanceWeekServiceImpl.java:539-549`
  ```java
  respVO.setRuleId(summary.getRuleId());
  ForayAttendanceRuleDO rule = ruleService.getRule(summary.getRuleId());
  respVO.setGrade(rule == null ? ForayAttendanceRuleDO.GRADE_DEFAULT : rule.getGrade());
  ```
- **现象**：三档混淆——(a) 迁移前的历史快照 `rule_id` 是列默认值 `1` 而非真实命中档，读出来一律显示「默认档」，即使当时其实是别的要求；(b) 兜底路径 `ruleId=0` → `getRule(0)=null` → 显示「默认档」，但真实语义是「常量兜底 1800，没有档位」；(c) 规则被删后再查历史，`getRule(id)=null` → 同样显示「默认档」。
- **为什么是问题**：`23a5826` 的注释（`:539-541`）自己写了「不能用 `resolveForUser` 现算——那会把今天改过的档位套到历史快照上」，方向是对的；但用「快照 `rule_id` 反查**当前**规则的 `grade`」同样会被污染：管理员今天改了规则 id=3 的 `grade` 字符串，历史快照的显示会跟着变。这与「结论不可追溯篡改」（规格 §2）的原则冲突。(a)(b) 两处分不清「默认档」和「不知道」。
- **建议修法**：同 P0-1 的方案——结算时把 `grade`（和 `matched_by`）一并落进快照；读侧直接回填，不再现查。对存量行（`grade` 为 NULL）前端显示「—」而不是猜 `default`。

---

### P2-1　档位删除是逻辑删除，`grade` 被软删行长期占用

- **文件:行号**：`ForayAttendanceRuleServiceImpl.java:484-502`（`ruleMapper.deleteById(id)`，`ForayAttendanceRuleDO` 继承 `BaseDO` → `@TableLogic`）
- **现象（NAS 实测）**：建 grade=`review_tmp` 的档位（id=10）→ DELETE → 再次 DELETE 返回 `1030001052`；DB 里 `id=10, deleted=1` 仍在。本审查期间创建的 id=10/11/12 均为软删残留。
- **为什么是问题**：`foray_attendance_rule.grade` 是档位唯一键，软删行长期占位会让「删了之后想重建同名档位」在手工清库前永远失败（`selectIdByGrade` 走 BaseMapperX 自动带 `deleted=0`，所以不报「重复」，而是**静默地建出一条同 grade 的新行**，若哪天唯一索引补到 grade 上就会冲突）。另外挂靠表已改物理删除，两张表语义不一致。
- **建议修法**：明确档位的删除语义——要么也改物理删除（与挂靠表一致，规则表有 `deleteById` 走软删的框架默认行为，需要显式 `@TableLogic` 摘除或写 DELETE），要么在 `deleteRule` 里把 `grade` 改写为 `grade + '_deleted_' + id` 释放唯一键。二选一，写进文档。

---

### P2-2　预览接口未展示 `matchedBy`，导致「按人挂靠不生效」会被误读

- **文件:行号**：`foray-ui/src/views/attendance/rule/RuleEffectPreview.vue`（表格无命中依据列）；`helpers.ts:69` `matchedByLabel` 全仓无 .vue 消费
- **现象（NAS 实测）**：把用户 1 挂到优先级 0 的 `USERS` 档（id=10），预览仍显示 `matchedBy: ALL, grade: default`——因为 `selectEnabledRules` 的 SQL 把 `applies_to='ALL'` 的行无条件纳入候选，而 `GRADE_ORDER` 先比 `priority`，`ALL` 档 priority=0 与挂靠档相同，再比分钟（都是 1800）打平，最后按 id 升序 → id=1 的默认档胜出。把同一挂靠档的 `priority` 提到 10 之后，预览立刻变成 `matchedBy=USER:1 / grade=manager`。
- **为什么是问题**：行为**符合规格 §5 的排序定义**（priority 优先，本项不算 bug），但管理员的自然预期是「挂上了就该生效」。页面不显示 `matchedBy`，用户看不出「你的挂靠被高优先级/同优先级的 ALL 档压住了」，只会觉得功能坏了。
- **建议修法**：预览表加一列「命中依据」（`matchedByLabel(matchedBy, nickname)` 已就绪）；或者在 `RuleDrawer` 保存时，若新挂靠档 `priority` ≤ 默认档 `priority` 就给一条提示「当前优先级不高于默认档，挂靠不会生效，建议提高优先级」。

---

### P2-3　孤儿挂靠给「已删除的用户(id)」占位名，看起来像真的用户

- **文件:行号**：`controller/admin/rule/ForayAttendanceRuleController.java` `markDanglingTargets`（0f6d970 引入）
- **现象**：挂靠目标被删后，列表返回 `targetName = "已删除的用户(100)"`。
- **为什么是问题**：设计意图是「让失效挂靠在界面可见」（这个意图是对的），但塞进 `targetName` 字段等于**在数据字段里放假数据**——任何把 `targetName` 当可信名字用的地方（导出、搜索、后续的命中依据展示）都会把一个不存在的用户当成存在。前端编辑抽屉回填时也会把它当成真实选择。
- **建议修法**：保留原字段为 `null`，新增 `dangling: true` / `danglingName` 之类的独立字段，由前端渲染成红色标记。

---

### P2-4　预览 UI 只支持「本周 / 上周」

- **文件:行号**：`foray-ui/src/views/attendance/rule/RuleEffectPreview.vue:47-50` `weekOptions` 硬编码两项
- **现象**：管理员无法预览上上周及更早。
- **为什么是问题**：不阻断，但规格 §6.2 的 `effect-preview?weekStart=` 是任意周，页面把能力砍到 2 周；配合 P1-3 的「历史档位显示错」，管理员想回溯核对时会受限。
- **建议修法**：换成周选择器（可复用页面里已有的 `previousWeekStart` 计算 + 原生 `type="week"` 或一个简单下拉到 8 周）。

---

### P2-5　`/foray/attendance/rule/<任意路径>` 返回 HTTP 200

- **现象（NAS 实测）**：`curl /admin-api/foray/attendance/rule/nonexistent` → HTTP `200`。
- **为什么是问题**：前端 `friendlyError`（`RuleEffectPreview.vue` / `RuleListView.vue`）依赖 404 / 501 区分「后端没上线」，框架把未知路径映射成了 `RestController` 的 `@GetMapping` 直接匹配（`/rule` 无 `@RequestMapping` 后缀匹配）而返回了列表，导致打错路径时**静默拿到数据**而不是报错。
- **建议修法**：这类问题通常是网关/静态资源回退造成，可在 Controller 上加 `@GetMapping("/{id}")` 显式占位并抛 404；或在 `yudao.web` 配置里关掉「无后缀匹配」。

---

## 3.1 修复记录（2026-12-04 收尾）

**结论：P0-1 / P1-1 / P1-2 / P1-3 全部已修，修复 commit `fbc7673`（`fix(attendance): 终审 P0-1/P1-1/P1-2/P1-3 收尾`）。**
P2-1 ~ P2-5 未处理，理由见各条，见「遗留」一节。

| 编号 | 状态 | commit | 修法一句话 | 证据 |
| --- | --- | --- | --- | --- |
| P0-1 | ✅ 已修 | `fbc7673` | 结算时把 `matchedBy` 落进快照新列 `matched_by`，读侧原样回填，不再反查规则推断 | 测试 `myWeekReturnsMatchedByAfterSettle`；NAS `/week/my` 返回 `"matchedBy":"ALL"`（原为 `null`），命中 USERS 档时返回 `"USER:1"` |
| P1-1 | ✅ 已修 | `fbc7673` | `updateRule`/`deleteRule` 开头 `SELECT ... FOR UPDATE` 锁规则行（本文件建议修法 1），同规则保存串行化 | 测试 `concurrentUpdatesOfSameRuleDoNotCollide` / `concurrentUpdateTakesRowLockFirst`；NAS 5 个并发相同 PUT 全 `code:0`，`rule_target` 无重复行 |
| P1-2 | ✅ 已修 | `fbc7673` | 新增枚举 `ForayAttendanceCaliber`（`gte`/`gt`）+ 快照列 `caliber`，周视图返回 `caliber`/`caliberDesc`；迁移把加列前已存在的行一律标 `gt` | NAS `week/versions`：v18 `caliber=gte/大于等于`，v17 `caliber=gt/严格大于（已废弃）` |
| P1-3 | ✅ 已修 | `fbc7673` | 结算时把 `grade` 落进快照新列 `grade`；读侧非 null 直接用，null 如实返回 null，**不再回落 `default`** | 测试 `myWeekKeepsNullsForLegacySnapshot`；NAS 迁移前历史行 `grade=NULL`（不再显示「默认档」） |
| P2-1 ~ P2-5 | ⬜ 未处理 | — | 见「遗留」；均不阻断本次交付 | — |

### 与本文建议修法的偏离（说明见 commit message）

- **P0-1**：本文给了两个选项（反查规则 / 加列落盘），选了后者。理由是「为什么这人命中这条档位」是结算当时的结论，挂靠一调整反查就答不出，还会篡改历史。
- **P1-1**：采用本文建议修法 1（行锁），未采用 2（捕获 `DuplicateKeyException` 重试）——那会掩盖真冲突；也未采用 3（先全删再全插），`@Transactional` 虽能挡住外部读取，但语义上没必要制造空窗。
- **P1-2**：列名用 `caliber`（本文建议 `caliber_version`），因为该列存的是口径**标识**（`gte`/`gt`）而不是版本号——用 `_version` 会让人以为它是 `calculation_version` 的兄弟。
- **P1-3**：与本文建议一致（结算落 `grade`，读侧不猜）。

### 顺带修掉的同源缺口

`fillSnapshotView`（`week/page`、`week/versions` 走这里）只 `BeanUtils.toBean` 复制字段，没有推导 `caliberDesc`，导致单周视图有文案、版本列表没有。已补 `respVO.setCaliberDesc(ForayAttendanceCaliber.descOf(...))` 并加回归用例 `weekVersionsCarryCaliberDesc`。这与 P0-1 的成因同类（同一份数据两条读取路径，只改了一条）。

---

## 4. 已验证通过的关键路径

以下均在本审查中**实际执行**，命令与结果摘录。

### 4.1 接口层（curl，`Authorization: Bearer <admin>`、`tenant-id: 1`）

| 验证项 | 命令 | 结果 |
|---|---|---|
| 档位列表含挂靠与 targetName | `GET /foray/attendance/rule/list` | `code 0`，4 档：id4 long_leave(1 分钟, USERS, 20, `[]`)、id3 manager(1500, USERS, 10, `[]`)、id1 default(1800, ALL, 0)、id2 rookie(1800, ALL, 0)；`requiredHours` = 0.0167 / 25.0 / 30.0 / 30.0 |
| 新建 + 挂 user 1 → 列表回填名字 | `POST /rule` `{"grade":"review_tmp",...targets:[USER 1]}` | `code 0, data 10`；list 中 `"targets":[{"targetType":"USER","targetId":1,"targetName":"芋道源码"}]` |
| 挂靠生效于预览 | `PUT /rule` id=3 挂 `USER 1` → `GET /rule/effect-preview?weekStart=2026-11-30` | userId=1 行变为 `grade=manager, matchedBy=USER:1, requiredMinutes=1500, baseRequiredMinutes=1500` |
| 档位挂靠丢失回归（加→删→加） | `POST` / `DELETE` / `POST` 同 grade | 均 `code 0` |
| 错误码 052 | `DELETE /rule?id=999999`、`PUT /rule` id=999999 | `{"code":1030001052,"msg":"考勤规则不存在"}` |
| 错误码 053 | `DELETE /rule?id=1`（default+ALL） | `{"code":1030001053,"msg":"默认档位不允许删除"}` |
| 错误码 054 | `POST` `appliesTo=ALL` + targets | `{"code":1030001054,"msg":"适用范围为「全部」时不允许挂靠具体人员或部门"}` |
| 错误码 055 | `POST` 重复 grade | `{"code":1030001055,"msg":"档位键已存在"}` |
| 错误码 056 / 表单校验 | `POST` `targetType:"user"`（小写） | `{"code":400,"msg":"请求参数不正确:挂靠类型只能为 USER / DEPT"}`（`@InEnum` 先拦，Service 的 056 走 REST 不可达） |
| 错误码 057 | `POST` `targets:[USER 999999]` | `{"code":1030001057,"msg":"挂靠目标不存在：USER 类型，编号 999999"}` |
| §5 部门子树（祖先命中） | `PUT /rule id=2` `DEPTS` + `DEPT 101`，`priority=10` → preview | 部门 103(研发)/104(市场) 的用户全部 `grade=rookie, matchedBy=DEPT:101` ✅ |
| §5 部门子树（不误伤兄弟/子部门） | 同上改为 `DEPT 108`（长沙分公司下） | 命中人数 1，只在 `deptId=108` 自身；103/104 不命中 ✅ |
| 长请假档 1 分钟不归零 | `PUT /rule id=4` 挂 `USER 1` → preview | `requiredMinutes: 1, baseRequiredMinutes: 1, metRequired: true`（`Math.round(1×5/5)=1`，无请假时不折算） |
| 预览对照基准两种状态 | `effect-preview?weekStart=2026-11-30` | `summary.baselineAvailable=true, baselineUsers=1, errorUsers=0, failedUsers=[]`；userId=1 `metRequiredBefore=false`（有快照），userId=100/103/104/112/115/117/118/139 `metRequiredBefore=null`（无快照） |
| 无部门用户安全 | 同上 rows 中 `userId=114/141/142` | `deptId=null, deptName=""`，`grade=default, matchedBy=ALL`，不报错 ✅ |
| P0-1 复现：周视图 matchedBy | `GET /foray/attendance/week/my` | `{"settled":true,"grade":"default","matchedBy":null,"ruleId":1,"baseRequiredMinutes":1800,"requiredMinutesPerWeek":1800}` |
| P1-1 复现：并发保存 | 3 个并发 `PUT /rule id=2` 同 targets | `code 0` / `code 500 系统异常` / `code 500 系统异常` |

### 4.2 数据库（`docker exec foray-mysql mysql --default-character-set=utf8mb4 foray_oa`）

| 验证项 | 结果 |
|---|---|
| `foray_attendance_rule` 四档 | id1 `default/ALL/0/1800 tenant_id=0`、id2 `rookie/ALL/0/1800 tenant_id=1`、id3 `manager/USERS/10/1500 tenant_id=1`、id4 `long_leave/USERS/20/1 tenant_id=1` |
| remark 文案已改 | id1 = 「默认周出勤要求：不少于 30 小时」 |
| 挂靠行审计字段 | `id=5 rule_id=3 USER 1 tenant_id=1 creator=1 create_time=... updater=1 update_time=...` —— 四列显式赋值生效（D 节） |
| 快照 base 列新旧并存 | user 1 `2026-11-30` 有 17 个版本：旧版 `base=NULL`，新版 `base=1800/1500`；`2026-11-23` v1 `base=NULL`、v2 `base=1800` |
| 物理删除表 `deleted` 列仅为兼容 | 表注释确认；全仓 grep 无代码依赖 |

### 4.3 代码审查（未执行、仅阅读）

- `business/ForayAttendanceCalculator.java:388` 口径 `>=`。
- `service/week/ForayAttendanceWeekServiceImpl.java:610-621` 折算 `Math.round`；`:629-648` 工作日过滤 + 上限 5。
- `service/rule/ForayAttendanceRuleServiceImpl.java:110-114` 排序方向（priority desc → minutes **desc** → id asc）。
- `:819-872` 差异增删 + 事务；`:864-871` 审计字段显式赋值。

---

## 5. 未能验证的部分

1. **`mvn test` / `mvn package` 未能在本机复现**：审查环境没有 `mvn`（`which mvn` 空，无 wrapper）。
   - 替代证据：`target/surefire-reports/` 9 个测试类，mtime `2026-12-04 15:22`，合计 `Tests run: 158, Failures: 0, Errors: 0`（Calculator 22 / Week 32 / RuleServiceImpl 31 / RuleController 25 / Punch 21 / DutyAndRule 10 / PunchPageReqVO 6 / Convert 6 / SettleJobParam 5）。
   - 交付前建议由实现方在干净环境下再跑一次并把输出贴进交付说明。
2. **前端 `vue-tsc` / `eslint` / `vite build` 未执行**：同样无 `node_modules` 状态确认。`foray-ui/src/api/attendance.ts` 的类型与实际后端返回**已用 curl 逐字段对照**，未发现不一致（后端多返回的 `error` / `errorMessage` / `baselineUsers` / `errorUsers` / `failedUsers` 前端未声明，属可接受，见 P2-2/RuleEffectPreview error 行处理）。
3. **`helpers.ts:41-43` 分钟显示**：按代码路径推导（`splitMinutes` → `if (!hours) return \`${minutes} 分钟\``）——
   `1 → "1 分钟"`、`45 → "45 分钟"`、`59 → "59 分钟"`、`60 → "1 小时"`、`61 → "1 小时 1 分钟"`。旧 bug（`if (!hours) return \`${minutes} 小时\``）已修，**但未在浏览器实跑**。
4. **`metRequiredBefore` 为 null 的页面表现**：代码上 `conclusionChanged` / `hasBaseline` 均用 `typeof === 'boolean'` 收窄（`RuleEffectPreview.vue:128-137`），null 行显示「无快照」；`baselineAvailable` 优先信后端布尔。**未在浏览器实跑**（无画面对照）。
5. **多租户**：`yudao.tenant.enable=false`（见 `docs/dev/tenant-gap-threshold-grades.md`），本审查未改变该结论；该隐患文档中的方案 A 仍未执行，**本功能上线后在打开多租户时会失联**（tenant_id=0 的档位），这属于已知未决项，未计入本次问题清单。
6. **并发测试只覆盖了 `PUT` 同 targets 场景**：`POST` 新建同 grade 的并发、`DELETE` 与 `PUT` 交叉并发未测。
7. **迁移脚本 DOWN 段未由本审查重跑**（避免影响在跑的 NAS 库），依赖 lead 之前的 UP/UP/DOWN/UP 记录。

---

## 6. 审查期间对 NAS 数据的改动与恢复

审查做了可回滚的写操作，**结束前已恢复**：

| 操作 | 结果 |
|---|---|
| 创建 id=10 `review_tmp` → 删除 | 已软删（`deleted=1`），`GET /list` 不返回 |
| 创建 id=11 `empty_tmp`、id=12 `null_tmp`（空 targets 路径验证）→ 删除 | 已软删 |
| `PUT id=3` 多次挂/摘 `USER 1` | 最终 targets 为空 |
| `PUT id=2` 反复在 `ALL/0` 与 `DEPTS/101、108/10` 之间切换 | **已恢复为 `name=新队员, applies_to=ALL, priority=0, 1800, targets=[]`**，remark 原文恢复 |
| `PUT id=4` 挂 `USER 1` 再摘 | 已恢复 targets 为空 |
| 最终状态核对 | `foray_attendance_rule_target` **0 行**；`foray_attendance_rule` 生效行仅 id 1/2/3/4；id=3 remark = 「管理岗档位：周出勤不少于 25 小时；applies_to=USERS，挂靠名单见 foray_attendance_rule_target」；随后调用一次 `/week/my` 让 user 1 当前周快照回到 `rule_id=1` |

剩余痕迹（供知情，不影响功能）：`foray_attendance_rule` 中有 3 行软删残留（id=10/11/12，`deleted=1`）；`user 1` 的 `2026-11-30` 周快照 `calculation_version` 因审查期间的挂靠切换涨到 17，全部为已结算历史版本（时间线自洽）。
---

## 7. 收尾验收记录（2026-12-04，commit `fbc7673`）

### 7.1 测试

- 命令：`mvn -B -o -Dmaven.repo.local=$PWD/.dsh-tmp/m2 -pl yudao-module-foray-attendance/yudao-module-foray-attendance-server -am test`
- 结果（attendance 模块）：`Tests run: 163, Failures: 0, Errors: 0, Skipped: 0` —— `BUILD SUCCESS`
- 基线 158 → 163（+5，其中 2 个由旧用例改写而来，见 3.1）

### 7.2 迁移（NAS，切段执行，未跑整份文件）

| 轮次 | 命令 | 结果 |
|---|---|---|
| UP #1 | `docker exec -i ... mysql ... < up.sql`（`head -356`） | exit 0 |
| UP #2 | 同上（幂等验证） | exit 0 |
| DOWN #1 | `docker exec -i ... mysql ... < down.sql`（第 358 行起） | exit 0 |
| UP #3 | 同 UP #1（恢复） | exit 0 |
| UP #4 | 同上（再次幂等） | exit 0 |

结构核对：`foray_attendance_weekly_summary` 在 `rule_id` 之后依次为 `matched_by varchar(32)` / `grade varchar(32)` / `caliber varchar(16)`，均 `DEFAULT NULL`。打标核对：迁移前 23 行历史快照全部 `caliber='gt'`、`matched_by/grade` 为 NULL。

### 7.3 线上实测

| 项 | 结果 |
|---|---|
| P0-1 `/week/my?weekStart=2026-12-01` | `{"settled":true,"ruleId":1,"grade":"default","matchedBy":"ALL","caliber":"gte","caliberDesc":"大于等于",...}`（修复前 `matchedBy:null`） |
| P0-1 命中 USERS 档时 | `{"ruleId":3,"grade":"manager","matchedBy":"USER:1",...}` |
| P1-1 并发 | 对 `PUT /rule`（id=2）同时发 3 个相同请求 → 3× `{"code":0,"data":true}`；对 id=3 同时发 5 个含 2 个目标的请求 → 5× `code:0`，`foray_attendance_rule_target` 无重复行 |
| P1-2 | `week/versions` 新行 `caliber=gte/大于等于`，迁移前历史行 `caliber=gt/严格大于（已废弃）` |
| P1-3 | 迁移前历史行 `grade=null`、`matchedBy=null`（不再显示「默认档」）；新结算行 `grade="default"` |
| 前端 | 后端新增 2 个字段，`foray-ui/src/api/attendance.ts` 的 `AttendanceWeekVO` 补 `caliber`/`caliberDesc` 可选类型；`npx vue-tsc --noEmit` exit 0，`npx eslint . --max-warnings 0` exit 0 |

### 7.4 NAS 数据清场

- `foray_attendance_rule_target` = 0 行
- `foray_attendance_rule` 仅 id 1/2/3/4（`deleted=0`）；**审查遗留的 id=10/11/12 软删行已物理清除**
- id=2 已恢复 `name=新队员, grade=rookie, applies_to=ALL, priority=0, 1800, tenant_id=1`
- id=3 已恢复 `name=管理层, grade=manager, applies_to=USERS, priority=10, 1500, tenant_id=1`
- 备份：`/vol1/1000/foray-oa/backup-jars/attendance_pre_final_20261204.sql`（4 张表）、`foray-server-pre-final-acceptance-20261204.jar`

### 7.5 遗留（未修，及原因）

1. **P2-1 档位删除是逻辑删除**：`deleteRule` 用 MP 逻辑删除，`deleted=1` 的残行仍占唯一键（`uk_rule_target` 已排除 deleted，但 `foray_attendance_rule` 自身的 grade 唯一性未处理）。非本次范围：需要连带确认「删档位再建同 grade」的语义，属于产品决策。
2. **P2-2 预览未展示 `matchedBy`**：`RuleEffectPreview.vue` 已经读到 `row.matchedBy`（`matchedLabel`），但不影响接口正确性；属于前端展示增强，前端已验收，不再改 UI。
3. **P2-3 孤儿挂靠回填假名字**：挂靠指向已删用户/部门时用占位名显示。需要先定义「孤儿挂靠」的处置策略（自动清理还是保留），是运营决策。
4. **P2-4 预览只覆盖 2 周**：`weekOptions` 硬编码，规格 §6.2 允许任意周。属前端交互增强。
5. **P2-5 `/rule/<任意路径>` 返回 200**：由框架的路径匹配/静态回退引起，改动点在 `yudao.web` 全局配置，影响面超出本功能，需要单独评估。
6. **多租户隐患**（`docs/dev/tenant-gap-threshold-grades.md`）：按指示**本次不修**，等用户拍板。现状是查询不过滤租户、写入走列默认值（rule 表 0 / target 表 1），在 `yudao.tenant.enable=false` 的单组织部署下自洽。
7. **并发测试覆盖仍有限**：本次补了「同规则相同 PUT」与「混合目标集并发」，`POST` 新建同 grade、`DELETE` 与 `PUT` 交叉并发仍未测；后者依赖不同的锁路径（DDL/索引层），不属于本竞态。
