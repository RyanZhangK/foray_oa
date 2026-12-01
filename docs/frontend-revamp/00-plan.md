# Foray OA 前端改版 · 整合方案与协作契约

> 本文是主 agent 的整合决策，四份调研报告的结论在此收口。
> 分期文件：`01-product.md`（产品与交互）、`02-visual.md`（视觉动效无障碍）、`03-api-contract.md`（接口契约）、`04-verification-plan.md`（验证计划）。

## 1. 信息架构定稿

成员侧五个一级页 + 仅授权可见的管理中心，**编号重排为 01~06**（旧的 01~08 全部作废）。

| 编号 | 名称 | 路由 | 英文 | 可见角色 |
|---|---|---|---|---|
| 01 | 工作台 | `/` | WORKBENCH | 全部 |
| 02 | 采购 | `/procurement` | PROCUREMENT | 非访客 |
| 03 | 日程 | `/schedule` | SCHEDULE | 全部（含访客） |
| 04 | 考勤 | `/attendance` | ATTENDANCE | 非访客 |
| 05 | 设置 | `/settings` | SETTINGS | 全部 |
| 06 | 管理中心 | `/admin` | ADMIN | 站长全量；维护员仅「数据质量」页签 |

**隐藏路由**（不进侧栏，供卡片钻取与旧书签兼容）：`/tasks`、`/projects`、`/overview` → `/`、`/quality` → `/admin?tab=audit`。

**为什么重排而不是只追加**：页头的页码是本轮 IA 的可见承诺（01=工作台），留着 `07 工作台` 会让页头与侧栏自相矛盾。代价是旧书签，用重定向兜住。

### 管理中心页签

`组织与成员`（org）· `角色与权限`（roles）· `审批配置`（approval）· `通知发布`（notice）· `操作审计`（audit，含迁入的「数据质量」）。

## 2. 权限与可见性契约

服务端 `GET /admin-api/foray/me/groups` 的 `menus` 是**唯一**的页面可见性判据；前端只做三件事：过滤侧栏、对无权页面渲染「无权」空态且**不发业务请求**、按 `role` 收敛管理中心页签。真正的数据与操作校验在接口层，前端隐藏入口不算控制。

角色→菜单（`ForayMenuCatalog`）：

| 角色 | menus |
|---|---|
| admin | 全部 |
| leader | `/`、`/procurement`、`/schedule`、`/attendance`、`/settings` |
| maintainer | 同上 + `/admin`（仅数据质量页签可用） |
| member | `/`、`/procurement`、`/schedule`、`/attendance`、`/settings` |
| guest | `/`、`/schedule` |

> **必须修正的既有缺陷**：`MEMBER_MENUS` 当前不含 `/attendance` 与 `/settings`，队员点打卡会 403。本轮同批改 `ForayMenuCatalog` + seed 授权 + `nav.ts` + `tests/test_group_scope.py`。

## 3. 卡片目录（工作台）

`W01` 统一待办 · `W02` 我的事项 · `W03` 本组项目进展 · `W04` 采购待批复 · `W05` 采购进度 · `W06` 日程倒计时 · `W07` 本周考勤 · `W08` 考勤异常 · `W09` 通知公告 · `W10` 数据质量 · `W11` 战队概览 · `W12` 迁移批次 · `W13` 今日值日。
字段、可见角色、空态文案、点击去向见 `01-product.md` 卡片表。

**布局持久化**：新增 `foray_workbench_layout` 表 + `GET/PUT /foray/workbench/layout`，按账号存卡片顺序与显隐。前端首次加载若服务端无记录，用「按角色默认布局」并在保存时落库。权限变化后服务端回写时校验：移除已失权卡片、保留其余顺序、新授权卡片只进可选目录不入布局。

## 4. 接口契约定稿（本轮新增/改造）

### 4.1 改造（不动统计口径，只补字段与过滤）

| 编号 | 接口 | 变更 | 负责 |
|---|---|---|---|
| P0-1 | `GET /foray/procurement/approve-logs` | 补 `operatorName`、`operateTime`、`pending` | 后端 A |
| P0-2 | `GET /foray/procurement/page` | 补 `purchaserUserId`、`leaderApproval`、`approvePending` 三个过滤参数 | 后端 A |
| P0-5 | `GET /foray/attendance/team-week` | `members[]` 补 `nickname`、`deptName` | 后端 A |
| P0-6 | `GET /foray/workbench/summary` | `items[]` 补 `projectName`、`ownerNames` | 后端 A |

### 4.2 新增

| 编号 | 接口 | 用途 | 负责 |
|---|---|---|---|
| P0-4 | `GET /foray/group/members?deptId=` | 按可见组取成员（日程接收范围预览、采购申请人、考勤人名、管理中心共用） | 后端 B |
| N-1 | `GET /foray/workbench/layout` / `PUT /foray/workbench/layout` | 工作台布局持久化 | 后端 B |
| N-2 | `POST /foray/notice/publish` / `GET /foray/notice/my-page` / `GET /foray/notice/sent-page` / `PUT /foray/notice/read` | 通知发布与通知中心 | 后端 B |

### 4.3 明确「待后端支持」（本轮不实现，界面诚实标注）

发票上传与关联（3 接口）、日程终端推送与送达回执、考勤多周热力图聚合、操作审计（foray 侧 0 个 `@OperateLog`）、角色权限配置写接口。

## 5. 文件归属（禁止越界，违反即冲突）

| 归属 | 文件范围 |
|---|---|
| **主 agent** | `web/src/portal/nav.ts`、`web/src/portal/routes.ts`、`web/src/App.vue`、`web/src/shared/ui/**`、`web/src/shared/api/foray.ts`、`web/src/shared/element/**`、`web/src/shared/styles/**`、后端 `ForayMenuCatalog.java`、`ForayGroupMappingServiceImpl` 授权部分、`docs/frontend-revamp/**`、`plan.md` |
| 后端 A | `controller/admin/{procurement,overview,attendance}/**`、`service/{procurement,overview,attendance}/**`、对应 VO/DO/Mapper |
| 后端 B | `controller/admin/{group,notice}/**`、`service/{group,notice}/**`、`dal/**/notice/**`、`sql/foray-{notice,workbench-layout}-schema.sql` |
| 前端 C | `web/src/portal/pages/workbench/**` |
| 前端 D | `web/src/portal/pages/SettingsPage.vue`、`web/src/portal/pages/admin/**` |
| 前端 E | `web/src/portal/pages/{ProcurementPage,SchedulePage,AttendancePage}.vue` |
| 验证 F | `tests/**` |

**共享契约先落**：`web/src/shared/api/foray.ts` 的类型与函数由主 agent 先补齐（含新接口），其他 agent 只 import，不得改该文件。

## 6. 合并顺序

1. 主 agent：骨架（nav/routes/App/原语/Toast）+ 权限目录 + 测试同步 → 绿。
2. 后端 A/B 并行 → 各自 `mvn compile` 通过。
3. 主 agent 在前端契约里确认后端字段落地 → 前端 C/D/E 并行。
4. 验证 F 全量 → 主 agent 截图（1440 / 1024 / 390）→ 收口文档。

## 7. 提示分级（落地口径）

| 级 | 用途 | 载体 | 停留 |
|---|---|---|---|
| L1 | 字段含义、统计口径、图例、缩写 | SuspendedTooltip / 可点开的说明 | 悬浮/聚焦/点击 |
| L2 | 加载、保存成功、筛选变化、无数据 | 组件内联状态 + Toast（成功 2.4s） | 短暂 |
| L3 | 临期、待审批、同步部分失败、考勤异常 | 卡片状态点 + 徽标 + 页面内 NoticeBar | 持续到状态改变 |
| L4 | 权限失效、提交失败、发布范围异常、不可恢复操作 | 页面内持久警示 / 确认弹窗 | 需用户处置 |

规则：同一屏 L3 及以上不超过 2 条；弹窗只承载需要阅读/选择/确认的内容；Toast 不承载唯一关键信息；通知中心保存需稍后处理的结果。

## 8. 验证基线

- `python3 -m pytest tests -q`（当前 395 条）、`cd web && npx vue-tsc --noEmit`、`npx vite build`、`bash /tmp/build-foray.sh`。
- 必改测试：`test_group_scope.py`（Java/TS 目录镜像）、`test_design_system.py`（三组顺序与编号）、`test_business_pages.py`（PAGES 注册表）、`test_stage4_frontend.py`（import 形态）、`test_web_scaffold.py`（页面文案）。
- 排查用 `pytest tests -q --ignore tests/test_repo_harness.py`，避免 harness 递归失败掩盖真因。

## 9. 交付物（收口时补全）

1. 页面结构与旧功能迁移对照表 → `01-product.md` §旧页面迁移
2. 角色 / 卡片 / 操作权限矩阵 → 本文 §2 + `01-product.md` 卡片表
3. 提示分级与交互示例 → 本文 §7 + `01-product.md` 四级提示表
4. 接通状态三分清单 → 本文 §4 + `03-api-contract.md`
5. 改动文件、构建与测试结果 → 收口时填
6. 桌面/手机预览与遗留问题 → 收口时填