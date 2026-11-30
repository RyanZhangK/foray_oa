# 对抗性审计报告（阶段 5「代码审计与优化」）

- 审计范围：git `28fdc47..HEAD`（HEAD = `46c9622`）
- 审计人：对抗性审计智能体（只读，未改任何源码/测试文件）
- 验收复核结果（自己跑，均通过）：
  - `python3 -m pytest tests -q` → **484 passed**
  - `cd web && npx vue-tsc --noEmit` → **exit 0**
  - `cd web && npx vite build` → **exit 0**（仅 chunk>500kB 警告，js 约 1.1MB）
  - `bash /tmp/build-foray.sh` → **5 模块 BUILD SUCCESS**

---

## 1. 结论速览

**有问题，但不阻塞编译/测试/构建。** 没有 blocker；发现 **1 条 high、3 条 medium、6 条 low**（共 10 条）。

唯一的 high 是一条**数据权限越权面**：`ForayRoleEnum.canWriteAllGroups()` 的代码实现（站长+维护员）与需求真源 `plan.md`（维护者=跨部门**只读**）矛盾，且代码内三处注释互相打架，导致「维护员」可获得跨组写/删能力。这条是**前三份报告都漏掉的老问题**，不是本轮改动引入的。

其余多为收尾不净（A1/A3 的残留注释与非同步口径）、前端重置引入的死页面与「按组菜单未接后端」、以及少量低敏安全面。

## 2. 逐条发现

### 发现 1 ｜ 数据权限越权面：维护员可跨组写/删 [high]
- 位置：
  - `foray-module-core/src/main/java/cn/foray/oa/module/core/group/ForayRoleEnum.java:112-120`（`canWriteAllGroups()`）
  - `foray-server/src/main/java/cn/foray/oa/server/service/support/ForayDataScopeHelper.java:45`、`:85`、`:113`、`:186`
- 问题：三处真源互相矛盾，且代码实现违反 `plan.md`：
  - `plan.md:177`：「维护者 = 跨部门只读 + 数据质量页访问」
  - `ForayRoleEnum.java:113`（javadoc）：`canWriteAllGroups()` 自称「站长与组长」
  - `ForayRoleEnum.java:119`（代码）：`return this == ADMIN || this == MAINTAINER;`（实际是站长+**维护员**）
  - `ForayDataScopeHelper.java:78`、`:186` 注释：也写「站长/维护员可写全部组」
- 越权链（复现路径）：`DataScopeHelper.resolve()` 里 `allGroups = role.canWriteAllGroups()`；随后 `requireDeptWritable`（`ForayDataScopeHelper.java:85`）在 `allGroups==true` 时直接 `return` 跳过部门归属校验；`requireDeptApproval`（`:113`）在 `scope.isAllGroups()` 时跳过 dept 范围。因此维护员的 `allGroups=true` 一路放行，可跨组调用：
  - `ForayProjectServiceImpl.java:77/100/101/124`（项目增删改）
  - `ForayTaskServiceImpl.java:115/137/138/181`（事项增删改）
  - `ForayMilestoneServiceImpl.java:159`（里程碑）
  - `ForayProcurementServiceImpl.java:348-349`（`requireProcurementWritable` 内 `if(scope.isAllGroups()) return`，配合 `:139/164/180` 的 update/delete/approve 链）
  - `ForayScheduleServiceImpl.java:160-162`（`requireScheduleWritable`）
- 证据：`canWriteAllGroups()` 内注释（`ForayRoleEnum.java:116-118`）自认「要表达维护员与站长非连续集合」，说明实现者有意把维护员纳入 allGroups，与 plan 的「只读」语义冲突。
- 定性：**前三份报告（含 backend-audit）漏报的数据权限根因问题**，不是 A1~A5 引入。
- 建议：拆分「可看全部组」与「可写全部组」两个能力。维护员保留 view-all（看全部组部门/数据），`canWriteAllGroups()` 收敛为 `ADMIN` only；同步 `DataScopeHelper` 与各 `require*` 的注释和判断。

### 发现 2 ｜ A1 修复收尾不净：`nextDueBoundary` 仍按当天 00:00，与改后的「次日 00:00」口径不一致 [medium]
- 位置：`foray-server/src/main/java/cn/foray/oa/server/service/overview/ForayWorkbenchServiceImpl.java:102-121`（SQL 在 `:103`）、class javadoc `:36`
- 问题：A1 把 `resolveDue()`（`:166-183`，现已 `date.plusDays(1).atStartOfDay(ZONE)`）、`overdueClause`（`:301-304`）、`dueSoonClause`（`:306-310`）都改成「纯日期按次日 00:00 排他」，但 `nextDueBoundary`（`:103`）仍是 `MIN(COALESCE(t.due_time, CAST(t.due_date AS DATETIME)))`，纯日期被 `CAST` 成当天 00:00；class javadoc `:36` 也仍写「纯日期按当天 00:00」。
- 复现：纯日期的 `due_date = 今天` 时，`resolveDue()` 认为次日 00:00（未逾期），而 `nextDueBoundary` 返回昨天/今天 00:00（过去时刻）→ 工作台「下次到期」早 24 小时，与逾期/临期判定口径不一致。
- 定性：**A1 修复引入的新不一致（未收尾）**。
- 建议：三选一统一口径——为 nextDueBoundary 单独处理纯日期 `DATE_ADD(CAST(t.due_date AS DATETIME), INTERVAL 1 DAY)`（若判定最近到期应按「哪天算逾期」口径），并同步 `:36` javadoc。

### 发现 3 ｜ 侧栏静态 `nav.ts` 架空后端「按组菜单」，`plan.md:141` 验收项未实现 [medium]
- 位置：`web/src/App.vue:60-69`（PAGES map）+ `web/src/nav.ts`（本轮未改）+ `foray-server/.../ForayGroupController.java:26-27`、`:38-43`
- 问题：后端 `ForayGroupController` 的注释（`:26-27`）写「前端只消费这里返回的 href/no，与 nav.ts 同源」，且 `/me/groups` 返回 `ForayGroupMenuRespDTO`（含 per-role `menus`）；但前端 App.vue 侧栏直接遍历静态 `nav.ts` 的 8 项，从不调用 `/me/groups`。`MeGroups` 接口的消费方只有（见发现 4）死掉的成员页。
- 后果：ADMIN/LEADER/MEMBER/GUEST 看到完全相同的 8 项侧栏，后端按组下发的菜单授权在 UI 层被静态 nav 架空。`plan.md:141`「能按组看到不同菜单」这一阶段 1 验收项前端未落地。（无实际越权——后端 `@PreAuthorize` 仍兜底每个端点。）
- 定性：**frontend-reset / frontend-research 都漏掉的集成点**。
- 建议：App.vue 侧栏改为优先消费 `/me/groups` 返回的 `menus`（失败回落静态 nav），或明确「菜单静态、权限靠后端」为有意决策并改后端注释与验收口径。

### 发现 4 ｜ 死页面 + 假绿灯测试：`MemberPage`/`MigrationReportPage` 被 import 却未挂载 [medium]
- 位置：`web/src/App.vue:10-11`（import）、`web/src/App.vue:60-69`（PAGES map 缺 `/members`、`/migration`）；`tests/test_element_theme.py:116-130`
- 问题：`MemberPage`（消费 `/me/groups` + `SessionApi`）与 `MigrationReportPage`（迁移 `issue/list`+`issue/resolve` 的 UI）都被 import 但没进 PAGES map，SPA 里完全不可达。`test_element_theme.py` 的 `test_demo_page_is_wired_into_the_app` 只断言 App.vue 源文本里含 `"MemberPage"` 字符串和 import 语句，据此判「示范页已挂载」——是**表面 token 检查**，绿灯是假的。
- 定性：**frontend-reset 引入的回归（或至少未收尾）；同时是攻击线 3 的测试弱化证据**。迁移模块的 UI 直接不可达，也使任务指定的「迁移 `issue/list`+`issue/resolve` 契约」在 UI 侧失去意义。
- 建议：要么把 member/migration 挂进 PAGES（并补路由入口），要么删除死 import；并把该测试改成真实断言「路由可达 / PAGES 键存在」，而非源码含字符串。

### 发现 5 ｜ A3 删除 MAINTAINER 后的残留注释与未声明副作用 [low]
- 位置：`foray-server/.../ForayProcurementServiceImpl.java:159`
- 问题：`deleteProcurement` 注释仍写「删除只给站长 / 维护员 / 组长」，但实现现在用的是 `orgResolver.canApprove(role)`，其 `APPROVER_ROLES = Set.of(ADMIN, LEADER)`（A3 已删 MAINTAINER）。后果：维护员**失去删除采购记录的能力**（这本身符合 plan §6.2「维护者=只读」），但这是 A3 未在报告里声明的副作用，且注释失实。
- 定性：A3 修复残留。
- 建议：更新注释为「删除只给站长 / 组长」，并在报告补一句副作用说明。

### 发现 6 ｜ 采购页 `approvedTotal` 前端自算「已批复金额」 [low]
- 位置：`web/src/portal/pages/ProcurementPage.vue:39-47`
- 问题：`approvedTotal = 本页 leaderApproval===true 的行 totalPrice 之和`，是前端对展示值的页级重新累加。任务点名的「totalPrice」本身仍读后端（未破坏契约），但「已批复金额」这一聚合语义是前端自算，跨页/全量口径可能失真。
- 定性：frontend-reset 引入的展示层冗余计算。
- 建议：标注为「仅本页展示、非权威」，或改为后端 `procurement/page` 附带 summary 字段。

### 发现 7 ｜ 考勤页进度条 `progressRatio` 前端自算，存在视觉矛盾 [low]
- 位置：`web/src/portal/pages/AttendancePage.vue:30-37`
- 问题：`progressRatio = Number(hours)/Number(threshold)` 前端算进度条比例，但达标是后端 `week.ok`（严格 `> 30h`）。恰好 30h 时进度条满格而 `ok=false`，视觉上「已满却不达标」。
- 定性：frontend-reset 引入的展示层问题。
- 建议：用后端归一化后的比例，或前端把 30h 当未满（进度条 cap 到 <100%），避免语义矛盾。

### 发现 8 ｜ `/foray/legacy/readonly` 探针无鉴权 [low]
- 位置：`foray-server/.../ForayLegacyCutoverController.java:47-55`
- 问题：`GET /foray/legacy/readonly` 无 `@PreAuthorize`（代码注释 `:50-52` 自认「已知缺口，见手册第6节」），接受任意 `userId` 查询某人是否已切流。低敏（切流名单），但属未鉴权信息暴露，且 userId 未与调用者绑定（可枚举他人切流态）。
- 定性：老问题（报告未列）。
- 建议：至少保证匿名返回只含自身（或直接改为取 `getLoginUserId()`），或显式 `@PermitAll` + 收窄返回字段并在手册记风险接受。

### 发现 9 ｜ 切流写操作用「查询」权限码 gate [low]
- 位置：`foray-server/.../ForayLegacyCutoverController.java:65-67`（PUT `/cutover`）、`:73-76`（POST `/cutover/rehearse`）
- 问题：`PUT /cutover`（变更切流态）与 `POST /cutover/rehearse`（会改写 ledger 状态）都用 `@ss.hasPermission('foray:migration:query')`——一个**查询**权限码来 gate 写操作。权限码粒度偏粗，任何持有 `migration:query` 的人都能改切流状态。
- 定性：老问题（报告未列）。
- 建议：新增 `foray:migration:write`（或复用现有写权限码）单独 gate 这两个写端点。

### 发现 10 ｜ `ForayDataScopeHelper:78` 注释与 plan 矛盾（同发现 1 根因） [low]
- 位置：`foray-server/.../ForayDataScopeHelper.java:78`
- 问题：注释写「站长 / 维护员可写全部组」，与 `plan.md:177`「维护者=跨部门只读」直接冲突，属发现 1 的同一根因在文字层的残留。
- 建议：随发现 1 一并修正。

---

## 3. 对三份报告的逐份裁判

### backend-audit.md —— 深度不足，漏了数据权限根因
- **漏了什么（关键）**：完全没碰 `ForayRoleEnum.canWriteAllGroups()` 与 `DataScopeHelper` 的 `allGroups` 链，而这条正是「维护员越权跨组写」的根因（发现 1）。它把 B/D/E 收尾列得再细，也没审到权限模型的真源是否与 plan 一致。
- **错断了什么**：B 类「重复计算」（B1~B5）多处其实是防御性重算或纯函数局部计算，把设计取舍当缺陷列成待收尾，主张过强；E6「收敛重复计算」的收益被高估。
- **做对了什么**：A 类五项正确性缺陷定位准确、修复方向对（日期次日 00:00、审批角色收敛、切纯日期清 due_time、删除补组内可写、租户切换点），C 类死代码删除表实在，租户切换点（A2）是真实潜在收益。
- 一句话：**主要正确性问题抓住了，但没有覆盖权限/数据权限层，判为一仔细但未到底的审计。**

### frontend-framework-research.md —— 选型合理，集成点有盲区
- **漏了什么**：迁移到 Element Plus 后，既有「后端按组下发菜单 `/me/groups`」这条集成契约没有被识别出来，把 `nav.ts` 当静态「同源」数据直接沿用，从而埋下发现 3（侧栏不接后端菜单）。
- **错断了什么**：无明显硬错；「按需引入是应修项」判断正确。
- **做对了什么**：主选 Element Plus 合理，明确 `foray.ts`/`session.ts` 数据层不动、只换视图层，这个边界划得对，也是本轮类型契约（LocalDate 数组 / BigDecimal 字符串 / 后端算字段）没有大面积出错的原因。

### frontend-reset（design-system.md + 本轮前端提交）—— 主题干净，但引入死页面与菜单架空
- **漏了什么**：没发现 `MemberPage`/`MigrationReportPage` import 但未挂 PAGES 的死页面（发现 4）；没发现侧栏静态 nav 与后端菜单授权脱节（发现 3）。
- **错断了什么**：配套的 `test_element_theme.py` 用「源码含字符串」当「页面已挂载」的证据，是假绿灯（发现 4）。
- **做对了什么**：主题重置干净（酸性黄→靛蓝 `#4F6EF7`、8px 圆角、字体统一、圆角走变量、裸色值归零），且 `test_design_system.py` 里 `test_nav_runtime_contract` 用 node 真实求值 nav.ts 是真检查；v-model 类型与 BigDecimal/日期字段读后端的边界守得不错。

---

## 4. A1~A5 五处修复复核结论

| 项 | 内容 | 结论 |
|---|---|---|
| **A1** | 工作台纯日期边界改次日 00:00 | **对但不完整**：`resolveDue/overdueClause/dueSoonClause` 已统一到次日 00:00，但漏了 `nextDueBoundary` 的 `CAST(t.due_date AS DATETIME)` 与 class javadoc `:36`，引入 1 处新不一致（发现 2）。 |
| **A2** | 租户校正移到 doFilter 前 | **对，未见新问题**：登录用户 tenantId 为空时补默认租户的 else 分支自洽；回归测试用 `src.index` 断言「setTenantId 位置 < doFilter 位置」是真位置检查。残留风险（低置信）：需确认 `ForayTokenAuthenticationFilter` 排在安全认证 filter 之后、`getLoginUser()` 在链前已就绪，否则会退化成 no-op——建议评估补一条功能性租户切换断言。 |
| **A3** | 采购审批 `APPROVER_ROLES` 去掉 MAINTAINER | **意图对，有副作用+残留**：批准者收敛到 `{ADMIN,LEADER}`，与 `canApproveProcurement()` 一致；但连带使维护员失去删除采购能力（未声明），且 `deleteProcurement` 注释失实（发现 5）。 |
| **A4** | 事项切纯日期清 `due_time` | **对**：条件扩展为 `precision==EXACT_TIME&&dueTime==null \|\| precision==DATE_ONLY`，用 `wrapper.set(dueTime,null)` 消除 updateById 跳过 null 的残留，逻辑自洽；前端无 exact→date-only 编辑路径，无对立契约。 |
| **A5** | 日程删除补 `requireScheduleWritable` | **对**：在 `requireWritable` 后叠加组内可写校验，与 E2 一致，未发现新问题。 |

---

## 5. 行动清单（按优先级）

- **P1（high）**：收敛 `canWriteAllGroups()` 为 `ADMIN`（或拆分 view-all / write-all，维护员保留 view-all），同步 `ForayDataScopeHelper` 与各 `require*` 注释 —— 见发现 1/10。
- **P2（medium）**：修 `nextDueBoundary` 与 class javadoc `:36`，统一纯日期边界口径 —— 见发现 2。
- **P3（medium）**：决定 member/migration 页面 UI 去向（挂载 or 删死 import），并把「是否挂载」的测试改成真路由断言 —— 见发现 4。
- **P4（medium）**：侧栏接后端 `/me/groups` 菜单，或显式声明静态 nav 为有意并改验收口径 —— 见发现 3。
- **P5（low）**：清 A3 残留注释 + 补声明维护员删除能力变化 —— 见发现 5。
- **P6（low）**：`approvedTotal`/`progressRatio` 标注「仅展示」或移后端 —— 见发现 6/7。
- **P7（low）**：`/legacy/readonly` 收窄到本人 + `migration` 写操作改专用写权限码 —— 见发现 8/9。

---

## 一句话答复

**没有 blocker（0 条 blocker），有 1 条 high（维护员跨组写/删的越权面，`ForayRoleEnum.canWriteAllGroups` 与 plan.md「维护者=跨部门只读」矛盾），另有 3 条 medium、6 条 low；报告已落盘 `docs/adversarial-audit.md`，可照 P1~P7 逐条修。**