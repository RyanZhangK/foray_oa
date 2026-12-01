# 04 · 验证与风险审计

> 角色：验证与风险审计（不改代码，只给可执行判据）。
> 结论先行：**这次改版不是「加页面」，而是「动契约」**。仓库里 40 个 pytest 全是静态契约测试，其中 7 个直接钉住了 `web/src/portal/nav.ts`、`web/src/App.vue` 的 `PAGES` 字面量、以及后端 `ForayMenuCatalog.java` 的三元组镜像。新 IA（成员侧 5 页 + 管理中心）必然触发其中至少 4 个的硬编码期望值。**先改契约测试、再改 IA，顺序反了会寸步难行。**

---

## 0. 本次审计覆盖范围与判定口径

| 项 | 事实（已核对） |
| --- | --- |
| 测试总入口 | `./run-tests.sh` → `python3 -m pytest tests -q`，约 3 秒，纯静态（不连库、不连后端） |
| 测试数量 | `tests/` 40 个 python 文件（含 `__pycache__`），其中 9 个直接扫 `web/` 源码 |
| 前端测试框架 | **无**。没有 vitest / playwright / jest。前端所有可测项只能靠「pytest 正则扫源码」+「vue-tsc」+「vite build」+ 手工清单 |
| CI | `.github/workflows/ci.yml` 两个 job：`contract-tests`（python3.10 + node20 + `npm ci` + pytest）、`frontend`（`npx vue-tsc --noEmit` + `npm run build:only`）。**CI 不跑后端 Maven**（BOM 是本地 SNAPSHOT） |
| 后端错误口径 | yudao 一律 **HTTP 200**，判据看 `body.code`：`401`「账号未登录」、`403`「没有该操作权限」（`.ref/yudao-jdk17/.../GlobalErrorCodeConstants.java:22-23`）、`1100009001`「无权访问该组的数据」（`foray-server/.../ForayErrorCodeConstants.java:28`） |
| 前端错误口径 | `forayFetch` 在 `body.code !== 0` 时抛 `Error("[code] msg")`（`web/src/shared/element/theme.ts:38`），页面自行展示，**没有统一 401 跳登录** |

> 写验收用例时必须按「HTTP 状态 + body.code」两列写。只写「403」会写出测不出来的用例。

---

## 1. 现有测试盘点：哪些会因「页面重构 / 导航变化」变红

### 1.1 必然红（IA 一动就红，必须在同一批提交里改）

| # | 位置 | 断言内容（原文要点） | 为什么会红 | 必须怎么改 |
| --- | --- | --- | --- | --- |
| 1 | `tests/test_web_scaffold.py:71-80` | `App.vue` 必须从 `"./portal/nav"` 导入、必须含 `"NAV"` 与 `"navNo"`；`nav.ts` 必须含**「总览」「考勤」「物资采购」「数据质量」**四个词；`App.vue` **不得**出现这四个词 | 新 IA 若删「总览」入口、或把侧栏抽到 `SideNav.vue`/`AppShell.vue`，两半都可能红 | ①`nav.ts` 仍是唯一文案来源；②侧栏组件必须仍由 `App.vue` 渲染并引用 `NAV`；③四个词若确要下线，同批改本测试 |
| 2 | `tests/test_business_pages.py:75-83` | 用**精确字符串** `app.split("const PAGES: Record<string, unknown> = {")[1].split("};")[0]` 切注册表，再用 `r'"([^"]+)":\s*\w+Page'` 抽路由 | 改成 `const PAGES = {`、`defineAsyncComponent(...)`、`() => import(...)`、`import.meta.glob`、或把注册表搬到 `portal/routes.ts` → `[1]` 直接 IndexError | 保留 `PAGES` 字面量与 `XxxPage` 形式的 value；**或**同批把测试改成解析新文件 |
| 3 | `tests/test_business_pages.py:86-96` | `nav.ts` 的 href 集合与 `PAGES` 键集合**双向相等**（`missing` 与 `extra` 都要为空） | 新 IA 把项目/事项/采购/日程/考勤拆成二级页（`/projects/:id` 之类）注册了但 nav 无对应 href → `extra` 非空；反向则 `missing` 白屏 | 二级页不进 `PAGES`（用组件内 `el-drawer`/弹窗承载），或扩测试为「一级 href 相等 + 二级前缀允许」 |
| 4 | `tests/test_business_pages.py:190-194` | `App.vue` 不得出现 `"PENDING"` | 若沿用旧「占位页」做法 | 不引回占位机制；未授权页面走 `el-empty`（`App.vue:197`） |
| 5 | `tests/test_design_system.py:270-284` + `289-347` | `nav.ts` 必须含三组 `MANAGEMENT`/`PERSONAL`/`DIAGNOSTICS`；Node 求值断言三组顺序**恰为**这三组、编号 `01..N` 连续唯一、`navNo('/attendance')==="02"`、`navNo('/')==="07"`、`navNo('/nope')===""` | 新 IA 的一级项数量、分组、编号全变 | **推荐策略**：仍保持三组结构（`PERSONAL` = 5 个成员页，`MANAGEMENT` = 管理中心，`DIAGNOSTICS` 若保留迁移台则放这里），只改编号与项名；同批更新这三段期望值。若改成两组，测试要新增分支 |
| 6 | `tests/test_stage4_frontend.py:42-53` | `App.vue` 必须**逐字**含 `import OverviewPage from "./portal/pages/OverviewPage.vue"`（模板串 `f'import {component} from "./portal/pages/{name}"'`），且 `app.split("const PAGES")[1]` 之后含三个组件名；`STAGE4_PAGES` 把 `WorkbenchPage.vue` 映射到 `"/workbench"`（与 `nav.ts` 的 `"/"` 不一致，历史遗留） | 「总览」不再是入口 → 文件被删/改名/合并；改用动态 import 或双引号外写法也红 | 保留文件名 `OverviewPage.vue`（可改造为「总览」并入工作台但保留文件与导出），或同批改 `STAGE4_PAGES`；顺手修正 `/workbench` 与 `/` 的口径不一致 |
| 7 | `tests/test_group_scope.py:57-69` | `ForayMenuCatalog.java` 的 `new Menu("href","no","name"` 三元组排序后必须与 `nav.ts` **完全相等** | 前端 nav 改了、Java 目录没同步 | `web/src/portal/nav.ts` 与 `foray-module-core/src/main/java/cn/foray/oa/module/core/group/ForayMenuCatalog.java` **必须同一提交**；且 `nav.ts` 每项保持单行、字段顺序 `href → no → name → en`（`:26-29` 的正则要求） |
| 8 | `tests/test_group_scope.py:72-80` | `GUEST_MENUS` 必须含 `"/"` 与 `"/schedule"`，且块内不得出现 `/attendance /tasks /procurement /quality /overview` | 若把工作台 href 从 `/` 改为 `/workbench`、或新增 `/settings` 却被判进 guest 集 | 改 href 时同批改 `GUEST_MENUS`/`MEMBER_MENUS`/`LEADER_MENUS` 的字面量；`/settings` **不得**进 `GUEST_MENUS` |
| 9 | `tests/test_repo_harness.py:31-43` | 真跑一次 `run-tests.sh`（`--ignore` 自身） | 上面任何一条红都会连带这条红，且报错信息会误导成「自检脚本坏了」 | 排查时先 `python3 -m pytest tests -q --ignore tests/test_repo_harness.py` |

### 1.2 条件红（取决于实现方式，规划时就要避开）

| # | 位置 | 断言 | 触发条件 | 规避 |
| --- | --- | --- | --- | --- |
| 10 | `tests/test_business_pages.py:197-218` | 四个页面必须出现 `"/task/create"` `"/procurement/create"` `"/project/create"` `"/schedule/create"` 且后端 Controller 真声明 | 把接口调用收进 `shared/api/foray.ts` 封装后，页面里不再有裸路径 | 提交路径留在页面文件（现状做法），或同批把断言迁到 api 层文件；**别一半收一半留** |
| 11 | `tests/test_business_pages.py:231-239` | `ProcurementPage.vue`/`ProjectPage.vue` 必须含 `'"/me/depts"'`，且不得出现 155/156/157/158/159 | 页面改名（如 `ProcurementListPage.vue`）、移入子目录、或把「主责组」下拉抽成公共组件 | 页面文件名与路径保持不变；公共组件只承载 UI，`/me/depts` 请求留在页面 |
| 12 | `tests/test_business_pages.py:326-331` | 四页必须含 `DeleteButton` 且匹配 `/\w+/delete\?id=\$\{row\.id\}` | 删除按钮抽成通用 Toolbar、或改用 `:on-delete` 回调 | 保持 `DeleteButton` 直用 + 路径内联 |
| 13 | `tests/test_business_pages.py:242-250` | 四页代码区不得含**「不能为空」** | **与硬约束「表单要有校验」直接冲突** → 见风险 R5 | 校验文案集中到 `web/src/shared/ui/validation.ts` 常量，页面文件不出现该字面量 |
| 14 | `tests/test_template_structure.py:81-96` | 除 `App.vue` 外每个 `.vue` 的 `<template>` 顶层元素 **≤ 2** | 新页面同时有「列表 + 新建弹窗 + 详情抽屉」三个根节点 | 用单个根 `<div>` 包住，或详情改用弹窗；新组件（`SideNav`/`AdminConsole`）同样受此约束 |
| 15 | `tests/test_stage4_frontend.py:100-113` | 三个 STAGE4 页面不得有裸 hex、`border-radius` 必须 `var(--radius…)` 或 `50%` | 新页面直接写 `#2A3448`、`border-radius: 10px` | 只用 token；**注意盲区**：扫描集是写死的三页，新页面不在集合里就不会被扫到 → 见 §4 新增测试 |

### 1.3 不该动（改了就是超范围）

| 位置 | 内容 | 说明 |
| --- | --- | --- |
| `tests/test_frontend_contract.py:49-93` | 四个行类型必须有 `legacyId`、`TaskPage`/`ProjectPage` 必须展示 `row.legacyId` 与「旧飞书记录」、`legacyId: string | null;` 恰 4 处 | 合并页面时必须保留旧数据溯源能力，否则红 |
| `tests/test_plan_doc.py`、`tests/test_plan_decisions.py` | `plan.md` 第 1~9 节结构、5 条拍板结论、阶段表、tokens 字体、`.gitignore` 四项 | 改版文档另开 `docs/frontend-revamp/`，**别动 `plan.md` 结构** |
| `tests/test_java_structure.py` | 全仓 Java 无重复字段名/重复 import；VO/DO 必须 `@Data`/`@Getter` | 若为设置页新增后端写接口，注意 VO 字段别与父类重名 |
| `tests/test_stage6_deploy.py:34-39` | `deploy/nginx.conf.example` 必须含 `try_files $uri $uri/ /index.html`、`web/dist`、`proxy_pass 127.0.0.1:48080` | hash 路由其实不需要 fallback，但**别删**（切 history 时会用到）；顺带发现注释写「前端是 history 路由」与实际不符，属文档漂移 |
| `tests/test_data_scope_guards.py:60-169` | 事项/项目/日程/里程碑的组过滤、`1 = 0` 哨兵、`List.of(-1L)`、显式 `update` 清空字段 | 这些是数据安全的根，改版**不得**为「统一列表组件」而绕开 |

### 1.4 迁移时必须同步改的文件（谁都不能漏）

1. `web/src/portal/nav.ts`（新 IA 的 href/label/编号）
2. `web/src/App.vue:96-105` 的 `PAGES` 字面量 + 侧栏渲染 + `hashToPath`（`App.vue:26`）
3. `foray-module-core/src/main/java/cn/foray/oa/module/core/group/ForayMenuCatalog.java`（`MENUS` / `GUEST_MENUS` / `MEMBER_MENUS` / `LEADER_MENUS`）
4. `tests/test_design_system.py:270-347`（分组名、编号映射）
5. `tests/test_business_pages.py:75-96`（若扩展二级路由）
6. `tests/test_stage4_frontend.py:25-29`（`STAGE4_PAGES` 与新页面集合）
7. `tests/test_web_scaffold.py:71-80`（若侧栏迁出 `App.vue`）

**最小红面策略（强烈建议）**：让新 IA 继续满足三个形状 —— ①`nav.ts` 单一来源；②`App.vue` 里有 `const PAGES: Record<string, unknown> = {` 字面量且值形如 `XxxPage`；③仍然是三组 `MANAGEMENT/PERSONAL/DIAGNOSTICS`。这样第 1/2/3/6/7 条只需改**期望值**，不用改断言逻辑。

---

## 2. 验收清单矩阵

> 每项三段式：**怎么验 / 预期结果 / 失败症状**。桌面 1440×900、平板 834×1112、手机 375×812 为三个基准视口。

### 2.1 权限边界

| ID | 检查项 | 怎么验 | 预期结果 | 失败症状 |
| --- | --- | --- | --- | --- |
| P-01 | 侧栏按 `menus` 过滤 | 5 角色各登一次，抓 `GET /admin-api/foray/me/groups`，对比侧栏实际渲染项 | 侧栏项集合 **恒等于** `data.menus`（顺序、href 一致） | 侧栏项多于 `menus`（前端硬编码）；或少于（过滤逻辑写错 href 前缀） |
| P-02 | 隐藏页面不可达 | 手输 `#/quality`、`#/overview`、`#/admin/members`（按角色） | 未授权 → 页面级空态「无权访问 / 未找到页面」，**不发起业务请求**；授权 → 正常 | 页面渲染出真实数据；或白屏无任何提示 |
| P-03 | 接口层越权 | 见 §3 表格，curl 逐条打 | 见 §3 的 HTTP + `body.code` 列 | 任何一条返回 `code:0` 且带别组数据 |
| P-04 | 前端不做角色裁决 | `grep -rn "\"admin\"\|'admin'\|role ===\|role ==" web/src/portal web/src/App.vue` | 无命中（只允许 `role` 用于展示，不用于分支渲染） | 命中即意味着前端硬编码角色 |
| P-05 | 管理中心入口 | `admin` 登录 | 「管理中心」出现在侧栏；非 `admin` | 不出现（且 Ctrl+点击新标签也进不去） | 队员/访客能看到入口 |

### 2.2 交互状态

| ID | 检查项 | 怎么验 | 预期结果 | 失败症状 |
| --- | --- | --- | --- | --- |
| I-01 | 提交中锁 | 打开新建弹窗，点提交，DevTools 设 Slow 3G | 提交按钮 `loading`、取消按钮 `disabled`、再次点击不产生第二个请求（Network 计数 = 1） | 双请求、可重复提交、按钮无反馈 |
| I-02 | 成功后恢复 | 提交成功后 | `ElMessage` 成功提示 + 弹窗关闭 + 列表刷新 + 分页 total 变化 | 弹窗关了但列表没刷新；或成功无提示 |
| I-03 | 失败恢复 | 停 server 后提交 | `el-alert` 展示后端原文（`[code] msg`）+ 弹窗保持打开 + 表单内容不丢 + 可重试 | 弹窗被关、内容清空、错误被吞（只在 console） |
| I-04 | 校验 | 空必填项提交 | 字段级提示，**不发请求** | 发请求拿后端「不能为空」；或完全无提示直接提交 |
| I-05 | 删除二次确认 | 点删除 | `el-popconfirm` 二次确认；确认中按钮 `loading`；失败不移除行 | 一击即删；失败仍移除行（假成功） |
| I-06 | 翻页 race | 快速连点页码 2→3→4 | 最终列表对应第 4 页；标题页码一致 | 第 2 页结果后到覆盖第 4 页（当前无请求序号/AbortController，属已知缺口） |
| I-07 | 键盘可关闭 | `Tab` 到侧栏项、`Enter` 进入；抽屉打开后按 `Esc` | 抽屉关闭、焦点回 `menu-btn`；`aria-expanded` 正确 | Esc 无效、焦点跑到背景（当前缺口，见 R6） |

### 2.3 布局（桌面 / 平板 / 手机）

| ID | 检查项 | 怎么验 | 预期结果 | 失败症状 |
| --- | --- | --- | --- | --- |
| L-01 | 桌面常驻侧栏 | 1440 宽 | 侧栏 `220px`（`tokens.css:113`）常驻，`grid-template-columns: var(--sidebar-w) minmax(0,1fr)`（`shell.css`） | 侧栏被挤成 0 宽、主区出现横向滚动 |
| L-02 | ≤900 抽屉 | 834 / 375 宽 | 侧栏 `translateX(-100%)`，点 `menu-btn` 打开、点遮罩关闭（`shell.css:310-366`、`App.vue:124/165`） | 侧栏常驻遮挡主区；或打开后无法关闭 |
| L-03 | 抽屉打开不穿透 | 抽屉打开时上下滑背景 | 背景不滚动（**当前未实现，属待修**） | 背景跟着滚、关闭后位置跳变 |
| L-04 | 无横向溢出 | 375 宽逐页 `document.documentElement.scrollWidth === clientWidth` | 相等 | 表格/弹窗撑破 |
| L-05 | 弹窗宽度 | 375 宽打开新建弹窗 | 不超出视口（`FormDialog.vue:26` 是固定 `width="600px"`，**当前会溢出**） | 弹窗右侧被裁、关闭按钮点不到 |
| L-06 | 触控目标 | 375 宽量按钮/侧栏项高度 | ≥ `44px`（`--tap-min`，`tokens.css:119`） | 手指点不中、误触 |
| L-07 | 输入缩放 | iOS Safari 375 宽聚焦输入框 | 不自动放大（字号 ≥ `16px`，`--touch-font`） | 页面被放大后错位 |
| L-08 | 减少动效 | DevTools → Rendering → `prefers-reduced-motion: reduce` | 无过渡/无入场（`shell.css:367-375`、`tokens.css` reduce 块 `--t-*: 0s`） | 仍有位移或淡入 |
| L-09 | 无无限动画 | `grep -rn "infinite" web/src/shared/styles` | 无命中（`test_design_system.py:225-234` 已钉） | 转圈/呼吸灯循环 |

### 2.4 URL 与前进后退

| ID | 检查项 | 怎么验 | 预期结果 | 失败症状 |
| --- | --- | --- | --- | --- |
| U-01 | 刷新保持 | 在 `#/procurement` 按 F5 | 仍在采购页（token 有效时） | 跳回工作台或登录页 |
| U-02 | 前进/后退 | 依次进 3 个页再按后退 3 次 | 页面、`aria-current`（`App.vue:144`）、页头编号同步 | 地址变了页面没变（hashchange 没接） |
| U-03 | 未知路由 | 手输 `#/nope` | `el-empty`「未找到页面」（`App.vue:197`）；URL 不被静默改写（当前 `hashToPath` 会回 `/`，`App.vue:26-29`） | 白屏 / 报错 / 无限 loading |
| U-04 | **BPM 待办直达** | 从 `/bpm/task/todo` 点进业务详情，URL 形如 `…/admin-api/...?processInstanceId=x#/procurement` | 打开详情弹窗 | **`useProcessDetail.ts:46` 读的是 `window.location.search`（`#` 之前）**；若新 IA 把参数塞进 hash（`#/procurement?id=1`），这条必挂 |
| U-05 | 深链 `?id=` | `?id=2#/procurement` | 打开对应采购详情 | 无反应，只打开列表 |
| U-06 | 飞书回调 | 走 mock 回调，带 `?code=` | 登录成功进入工作台；`LoginPage.vue:63` 的 `replaceState(null,"",window.location.pathname)` 会清掉 hash | 回调后 URL 残留 `code`；或 hash 竞态导致白屏 |

### 2.5 构建与测试

| ID | 检查项 | 命令 | 预期 | 失败症状 |
| --- | --- | --- | --- | --- |
| B-01 | 契约测试 | `./run-tests.sh` | 全绿，≈3s，exit 0 | 任一 red（先 `--ignore tests/test_repo_harness.py` 定位） |
| B-02 | 类型检查 | `cd web && npx vue-tsc --noEmit` | 0 error | 新组件 props 类型漏 |
| B-03 | 生产构建 | `cd web && npm run build:only` | 产物落 `web/dist`，无 warning 级 chunk 超限 | 动态 import 路径写错 |
| B-04 | 模板可编译 | 由 `test_template_structure.py:57-78` 覆盖（需 `web/node_modules/@vue/compiler-sfc`，本地没装会**失败而非跳过**） | 通过 | `v-else` 无相邻 `v-if`、`<template>` 多根 |
| B-05 | CI 两 job | 推分支看 Actions | `contract-tests` + `frontend` 全绿 | 只跑了其一 |

### 2.6 空状态与错误恢复

| ID | 检查项 | 怎么验 | 预期 | 失败症状 |
| --- | --- | --- | --- | --- |
| E-01 | 空列表 | 用无数据角色（guest）进采购 | `el-empty` + 「新建」仅在角色有 `create` 码时出现 | 空白区无提示；或 guest 看到「新建」按钮 |
| E-02 | 500 | 后端抛异常（临时改 SQL/断库） | 页面级错误文案 + 可重试，不销毁页面 | 骨架屏永挂 / 白屏 |
| E-03 | 网络断 | DevTools Offline 后切页 | 明确「网络不可用」提示 | `[TypeError] Failed to fetch` 直出给用户 |
| E-04 | 401 | 手工把 localStorage token 改坏再刷新 | 提示登录过期并回登录页（**当前 `forayFetch` 不处理 401，属待修**） | 每页弹 `[401] 账号未登录`，用户卡死 |
| E-05 | 403 | 用队员 token 打开需审批的采购详情 | 弹层提示「没有该操作权限」，列表不刷新 | 弹窗空白、按钮可点但无反应 |

---

## 3. 权限边界专项（必须逐条验证的越权路径）

> 关键认知：**权限码（`@PreAuthorize`）管「能不能调」，组过滤管「能看到谁的数据」，两者独立。**
> `seedMenusAndGrants` 里 `isActionAllowed`（`ForayGroupMappingServiceImpl.java:405-436`）给 **GUEST 也发了全部 `query` 码**，真正挡住访客的是「无组 → `DataScope` 返回哨兵 `List.of(-1L)` / `1 = 0`」（`test_data_scope_guards.py:71-75`、`:145-149`）。
> 所以「访客看采购金额」的预期**不是 403，而是 200 + 空列表**。写成 403 的用例永远测不过。

| # | 越权路径 | 请求（带对应角色 token） | 预期 HTTP | 预期 `body.code` | 前端表现 | 判不通过 |
| --- | --- | --- | --- | --- | --- | --- |
| A | 队员看管理中心 | `GET /admin-api/foray/me/groups` | 200 | 0，`menus` 不含管理中心 href | 侧栏无入口 | `menus` 含管理项 |
| A' | 队员调管理写接口 | `POST /admin-api/foray/group/seed` | 200 | **403**「没有该操作权限」 | 管理中心页空态/无权提示 | `code:0`（能重建组织架构） |
| B | 访客看采购金额 | `GET /admin-api/foray/procurement/page` | 200 | **0，`data.list=[]`，`total=0`** | 采购页空态，**不出现 `¥` 金额列数据** | 返回任何行（组过滤失效） |
| B' | 访客读单条 | `GET /admin-api/foray/procurement/get?id=<别组id>` | 200 | 0 + `data=null` 或 `1100009001` | 详情弹窗提示无权 | 返回金额/供应商 |
| C | 组长跨组验收 | `POST /admin-api/foray/task/accept`（body 带别组 taskId） | 200 | **1100009001**「无权访问该组的数据」 | 弹窗内 `el-alert` 展示该 msg，列表不刷新 | `code:0`（跨组验收成功） |
| C' | 组长调 BPM 待办 | `GET /admin-api/bpm/task/todo-page` | 200 | 0 | 待办列表 | 403（缺 `bpm:task:query`，`ForayGroupMappingServiceImpl.java:117` 已补，回归时要守住） |
| D | 维护员跨组写 | `POST /admin-api/foray/schedule/create`（`groupDeptIds` 含别组） | 200 | **1100009001**（`requireGroupsWritable`） | 弹窗不关闭、表单不清空 | `code:0` |
| D' | 维护员批复采购 | `POST /admin-api/foray/procurement/approve` | 200 | **403**（`approve` 只给 `canApproveProcurement()`，即 LEADER/ADMIN） | 无「批复」按钮；强行调用提示无权限 | 维护员能批复 |
| E | 未登录访问 | `GET /admin-api/foray/workbench/summary`（无 token / 伪造 token） | 200 | **401**「账号未登录」 | `App.vue` 渲染 `LoginPage`；接口 401 时提示过期 | 渲染出业务数据；或无限 loading（`authChecking` 卡住） |
| F | 直改 URL 访问隐藏页 | 浏览器输入 `#/quality`（member/guest） | — | 前端不发请求或收到 403 | `el-empty`/无权页，不渲染真实数据 | 渲染出数据质量清单（含旧数据人员） |
| F' | 迁移台越权 | `GET /admin-api/foray/migration/quality`（leader） | 200 | **403**（迁移运维只给 ADMIN/MAINTAINER，`ForayGroupMappingServiceImpl.java:415-420`） | 无权提示 | `code:0` |
| G | 队员看全组考勤 | `GET /admin-api/foray/attendance/team-week`（member） | 200 | **403**（`foray:attendance:team` 不含 MEMBER，`:422-426`） | 考勤页无「全组」页签 | `code:0` 且含他人周工时 |
| H | 队员代录他人请假 | `POST /admin-api/foray/attendance/leave/save`（`userId` 指向他人，member） | 200 | **403**（`leave` 码不含 MEMBER） | 只能录自己 | 成功代录 |
| I | 值日表写 | `POST /admin-api/foray/duty/save`（leader） | 200 | **403**（`write` 只给 ADMIN/MAINTAINER，`:409-412`） | 只读 | 组长改排班 |

> 三端一致性要求：上表每行都要在**前端表现**那一列有落点。若出现「接口 403 但前端弹窗正常显示成功」，说明前端用了乐观更新 —— 直接判不通过。

---

## 4. 需要新增的测试

### 4.1 前端可测（沿用本仓库「pytest 扫源码」风格，不引 vitest）

新增 `tests/test_frontend_ia.py`：

| 断言 | 做法 | 为什么必须加 |
| --- | --- | --- |
| 侧栏必须由 `menus` 驱动 | 断言存在对 `/me/groups` 的调用，且渲染侧栏处出现 `menus` 相关变量；断言**不存在** `NAV.filter(` 里带 href 黑名单的写法 | 当前缺口：`web/src/shared/api/foray.ts:559` 只把 `/me/groups` 用于表单默认组，**侧栏完全没过滤** |
| 禁止前端角色裁决 | `grep -rn "\"admin\"\|'admin'\|foray_admin" web/src` 仅在注释/展示处允许 | 「前端隐藏入口 ≠ 权限控制」的硬约束 |
| 管理路由前缀统一 | 断言管理中心 href 全部以 `/admin` 开头，且不在 `GUEST_MENUS` | 便于 nginx/日志按前缀审计 |
| 新页面也受样式约束 | 复用 `test_stage4_frontend.py:100-113` 的扫描器，扫描集合从「三页」扩到 `web/src/portal/**/*.vue` + `web/src/shared/ui/*.vue` | 现有扫描有盲区：新页面裸 hex 不会被发现 |
| 根节点数 | 复用 `test_template_structure.py:81-96` 的 ≤2 根节点规则，覆盖新组件目录 | 弹窗/抽屉容易凑成第三根 |
| 无占位假数据 | 断言新页面不含 `mock`/`假数据`/`TODO` 字面量，且未接通的卡片显式渲染「待后端支持」 | 硬约束「不用假数据冒充已接通功能」 |
| 门户壳层不写死样式 | 复用 `test_web_scaffold.py:92-98`：`App.vue` 无 `style=`、无裸 hex | 保持现值 |

再加一条**契约稳定性**测试：断言 `web/src/App.vue` 仍存在 `const PAGES: Record<string, unknown> = {` 这个字面量（或迁移到 `portal/routes.ts` 后同步改三条测试）。目的是防止「路由注册表被悄悄换写法」导致三条测试同时失效。

### 4.2 后端需要补的接口测试（静态契约 or MockMvc）

| 优先级 | 测试 | 断言要点 |
| --- | --- | --- |
| 高 | `tests/test_group_scope.py` 扩写：**5 角色 × 8 菜单的 `menus` 矩阵** | 现在只断言了 `GUEST_MENUS`/`MEMBER_MENUS` 常量，缺「ADMIN 全量、LEADER 全量、MAINTAINER 全量、MEMBER 6 项、GUEST 2 项」的矩阵化断言；改 IA 后这张矩阵是唯一可信来源 |
| 高 | 新增管理中心的每个端点 | 必须有 `@PreAuthorize("@ss.hasPermission('foray:...')")`；只读端点必须走 `DataScope`（禁止直接 `selectList(null)`）；写端点必须有 `creator/updater` 审计字段 |
| 高 | 通知 / 审计（若本次新增） | 表名 `foray_notice` / `foray_audit_log`；审计表**禁止**出现 `delete` 语句（只追加） |
| 中 | 工作台卡片布局持久化（若新增） | 必须 per-user（`user_id` 唯一索引），不得存公共默认值；接口自带 `@PreAuthorize` |
| 中 | 组织/成员/角色写接口（若新增） | 幂等键、租户一致性（`withTenantIgnore` + `TenantContextHolder`，参照 `ForayGroupMappingServiceImpl.java:172-179` 的踩坑注释） |
| 低 | 菜单-动作矩阵与前端按钮的一致性 | `FORAY_MENU_ACTIONS`（`ForayGroupMappingServiceImpl.java:126-143`）的 action 码集合已被 `test_group_scope.py:194-215` 钉住为 `{query,create,update,delete,accept,approve,punch,leave,team,write,resolve}`；新增动作要同批改测试 |

### 4.3 「真库联调」验证清单（docker compose 起 mysql + redis + foray-server）

1. `POST /admin-api/foray/group/seed`（admin）→ 幂等：连续跑两次，`createdDepts/createdPosts/createdRoles` 第二次全 0。
2. 5 角色各 `GET /foray/me/groups`，把 `menus` 与 `items` 存档为 **golden 快照**，供前端过滤逐项比对。
3. 跨组数据：A 组组长建项目/日程/事项 → B 组组长查询：列表不可见、`get?id=` 返回 `1100009001`。
4. 跨组写：A 组维护员改 B 组日程 → `1100009001`；A 组维护员删 B 组事项 → `1100009001`。
5. 考勤全链路：打卡 → `open` → `my-week`（`week.ok`）；跨周（Asia/Shanghai）与月末 `settle` 口径不改（**不得改后端统计口径**）。
6. 采购审批：member 提交 → leader `approve` → `approve-logs` 有结论/意见/操作人/时间 → member 端状态变化。
7. BPM 直达：`/bpm/task/todo-page` 取一条 → `/foray/process/target?processInstanceId=` 返回 `bizType/businessId` → 前端 `?processInstanceId=…#/procurement` 打开详情。
8. 迁移台：`gate` → `report` → `cutover`（写 `foray:migration:write`）→ `legacy/readonly` 生效；`rehearse` 不改真数据。
9. 登出/换人：`clearSession` 后无残留（`foray.accessToken`/`foray.user` 均清），换人看不到上一个人的数据。

> **不建议**本次引入 Playwright/Cypress：CI 没有 MySQL/后端，塞进去只会变成永远 skip 的摆设；E2E 用「手工清单 + 网络面板截图」交付，把自动化留给 pytest 静态断言。

---

## 5. 风险与坑（8 条，按踩中概率排序）

### R1 · hash 路由与查询串的位置（概率高，影响「从待办直达」）

`useProcessDetail.ts:46` 用的是 `new URLSearchParams(window.location.search)`，`App.vue:26-29` 的 `hashToPath` 只取 `#` 之后且**不接受 hash 内的 `?`**。新 IA 若把参数改成 `#/procurement?id=1`，BPM 待办直达会静默失效（不报错，只是打不开详情）。
**规避**：约定「查询串必须写在 `#` 之前」，并让 hooks 同时解析 `location.hash` 里的 `?`；在 `test_stage4_frontend.py:230-250` 的 hook 断言旁补一条「同时支持 hash 查询串」。

### R2 · `PAGES` 字面量与 import 格式被硬绑定（概率高，改一行就崩）

`test_business_pages.py:75-96` 用 `app.split("const PAGES: Record<string, unknown> = {")` 精确切分；`test_stage4_frontend.py:42-53` 要求 import 逐字为 `import XxxPage from "./portal/pages/XxxPage.vue"`。任何人「顺手优化」成 `defineAsyncComponent` 或把注册表移出 `App.vue`，都会得到 `IndexError: list index out of range`，报错信息完全不指向真实原因。
**规避**：**先单独一个 commit** 把注册表抽到 `web/src/portal/routes.ts` 并同批改这两处测试为「解析 routes.ts」，再动 IA。顺序反了会一行都改不动。

### R3 · 三组结构与编号是硬编码契约（概率高，跨端双红）

`test_design_system.py:289-347` Node 求值断言三组顺序恰为 `MANAGEMENT/PERSONAL/DIAGNOSTICS`、`navNo('/attendance')==="02"`、`navNo('/')==="07"`；`test_group_scope.py:57-69` 要求 Java 目录与 `nav.ts` **完全同值**。新 IA 的 5+1 项会同时打破编号与项集合。
**规避**：`nav.ts` 与 `ForayMenuCatalog.java` 同一提交；`nav.ts` 每项保持**单行**且字段顺序 `href → no → name → en`（否则 `:26-29` 的正则解析出空集合，报错信息同样误导）。建议保持三组不动，把「管理中心」放 `MANAGEMENT`、5 个成员页放 `PERSONAL`，只改项与编号。

### R4 · 「前端隐藏 ≠ 权限控制」被误当成已完成（概率高，安全风险）

侧栏按 `menus` 过滤后，用户仍可手输 hash 直达页面；且 `GUEST` 实际拥有全部 `query` 权限码，真正的隔离靠 `DataScope` 的空组哨兵（`List.of(-1L)` / `1 = 0`）。
**规避**：三层同时做 —— ①侧栏过滤；②页面装载前按 `menus` 判定并渲染无权空态、不发请求；③接口层才是真判据。验收必须有 §3 整张表，尤其 B 行的「200 + 空列表」而非「403」。

### R5 · 「表单要有校验」与「页面不得含『不能为空』」正面冲突（概率中高）

硬约束要求表单校验，`test_business_pages.py:242-250` 却禁止四个页面出现「不能为空」（当时是为了避免前端自编后端文案）。
**规避**：校验规则集中到 `web/src/shared/ui/validation.ts`（常量 + `Rule[]`），页面只 import；文案用「请填写标题」「必填」等避开被禁字符串。**不要**为了过测试而放弃校验，也不要手写四份文案。

### R6 · 移动端抽屉是个「半成品」（概率中高，a11y 缺口）

`shell.css:310-366` 只做了 `translateX` 位移：**没有锁 body 滚动、没有 Esc 关闭、没有焦点陷阱**，遮罩是 `div`（`App.vue` 侧栏结构）。抽屉打开时背景可滚、Tab 会跑到主区、键盘用户关不掉。
**规避**：`nav-open` 时给 `document.body` 加 `overflow: hidden`（记录并恢复 scrollY）、`keydown` 监听 Esc、遮罩改 `<button>` 并补 `aria-label`、`menu-btn` 加 `aria-expanded/aria-controls`、主区加 `inert`（或 `aria-hidden` + 焦点管理）。

### R7 · `FormDialog` 固定宽度 + 提交中可被 ESC 关闭（概率中）

`FormDialog.vue:26` 固定 `width="600px"`，375 屏溢出（L-05）；`:28` `destroy-on-close` 且未禁用 Esc/遮罩关闭 —— 提交中点 Esc 会销毁弹窗，用户以为失败后重试，实际后端可能已成功（重复提交）。
**规避**：`width` 改 `min(600px, 92vw)`；`busy` 时 `:close-on-click-modal="false"`、`:close-on-press-escape="false"`、`:show-close="!busy"`；提交成功后先关再刷新。

### R8 · 请求层没有 401 / 超时 / 竞态处理（概率中，改版后暴露面变大）

`theme.ts:26-52` 的 `forayFetch`：token 失效只抛 `[401] 账号未登录`，不清会话、不跳登录；无 `AbortController`（翻页竞态，I-06）；网络错误与业务错误混在同一个 `throw`。页面从 8 个变多后，用户卡在任意一页的概率显著上升。
**规避**：本次顺带加统一拦截（`code===401` → `clearSession()` + 回 `LoginPage`）、请求带 `AbortController` 且切页/翻页时 abort 上一个、区分 `TypeError`（网络）与业务码。同时补 §2.6 E-04 的验收。

### 附：两个文档漂移（低风险，但会被下一个人踩）

- `tests/test_stage6_deploy.py:34-39` 的注释说「前端是 history 路由」，实际是 hash 路由（`App.vue:26`）。
- `test_stage4_frontend.py:25-29` 把 `WorkbenchPage.vue` 映射到 `"/workbench"`，而 `nav.ts` 里工作台是 `"/"` —— 新 IA 若把工作台挪到 `/workbench`，正好把这两处口径统一（但会连带 `GUEST_MENUS`、`navNo('/')` 断言）。

---

## 6. 改版 PR 的自检序列（可直接照做）

```bash
# 0) 定位红点（跳过会自跑全量测试的那条，避免误导）
python3 -m pytest tests -q --ignore tests/test_repo_harness.py

# 1) 前后端菜单镜像必须同改
git diff --stat web/src/portal/nav.ts \
  foray-module-core/src/main/java/cn/foray/oa/module/core/group/ForayMenuCatalog.java
# 期望：两个文件都在 diff 里，否则 test_group_scope.py:57-69 必红

# 2) nav.ts 书写形态（单行 + 顺序），否则正则解析为空
grep -nE 'href: "[^"]+", no: "[0-9]{2}", name: "[^"]+"' web/src/portal/nav.ts | wc -l

# 3) 注册表与 nav 双向一致
python3 - <<'PY'
import re, pathlib
nav = pathlib.Path("web/src/portal/nav.ts").read_text()
app = pathlib.Path("web/src/App.vue").read_text()
hrefs = set(re.findall(r'href:\s*"([^"]+)"', nav))
block = app.split("const PAGES: Record<string, unknown> = {")[1].split("};")[0]
routed = set(re.findall(r'"([^"]+)":\s*\w+Page', block))
print("missing:", sorted(hrefs - routed), "extra:", sorted(routed - hrefs))
PY

# 4) 前端角色硬编码（应为空）
grep -rn '"admin"\|foray_admin' web/src --include=*.vue --include=*.ts || echo "OK"

# 5) 类型与构建
(cd web && npx vue-tsc --noEmit && npm run build:only)

# 6) 全量
./run-tests.sh
```

**交付判定**：B-01~B-05 全绿 + §3 十二行越权用例全部符合预期 + §2 六个维度的每条「失败症状」均未出现，才算验收通过。任何一条以「等后端支持」收尾的，必须在本文件对应的检查项旁标注「待后端支持」，不得标「已通过」。