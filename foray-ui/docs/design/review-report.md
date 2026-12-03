# 独立验收报告（t9）

验收对象：`foray-ui/`（t3–t8 交付的全部代码与样式）。
验收依据：`docs/dev/demand/frontend.md`（§1–§4）、`docs/dev/demand/frontend-dev-prompt.md` 第四/六步、`.agents/skills/frontend-design/SKILL.md`。
验收方式：**全部自己复跑**，不采信实现方自述。构建类命令在本机执行；样式/行为/对比度在 `dist/` 产物上用无头 Chrome（CDP）实测；数据契约逐字段对照后端 `Foray*` RespVO/SaveVO。

验收人：reviewer（未参与实现，未改动任何业务代码）。

---

## 0. 结论

**总体结论：`needs_revision`**

- 构建与静态检查：**全绿**（4/4）。
- 设计契约 §2：色板、侧栏 240 / `rgba(28,28,30,.8)` / `blur(40px)`、卡片不透明、分隔线 8%–12%、衬线/无衬线/等宽三分、200ms `ease-out`、reduced-motion、11–17px 五档、4px 栅格 **逐项实测达标**。
- 三模块 API 层字段与枚举 **逐字段对齐后端 VO**，无命名漂移。
- 但存在 **3 个阻断级（blocker）缺陷**、**5 个高（high）**、若干中低项。其中两条是"已在交付说明里声称修好、实测仍坏"（页头手机布局、键盘重排后焦点），属于**回归未修 + 验收口径失真**，不能以 `pass` 收口。

阻断项（三选三都必须修，且都要能复现）：

| ID  | 一句话                                                        | 证据类型        |
| --- | ------------------------------------------------------------- | --------------- |
| B1  | 手机档页头操作区仍靠右（`DsPageHeader` 规则被后一段同源覆盖） | 源码 + 实测     |
| B2  | 键盘重排 / 指针拖放后焦点落到 `<body>`，键盘用户当场失去位置  | 实测 + 源码     |
| B3  | 日程月历日期数字被挤成一字一行（每个日期竖着排）              | 截图 + 实测尺寸 |

---

## 1. 构建与静态检查（复跑记录）

工作目录 `foray-ui/`，Node v26.13.0 / npm 11.20.0。命令与结果逐条如下（`package.json` 里三个脚本均存在，无缺失）：

| 命令                                                | 退出码 | 关键输出                                                                                                                                          |
| --------------------------------------------------- | ------ | ------------------------------------------------------------------------------------------------------------------------------------------------- |
| `npx vue-tsc --noEmit`                              | `0`    | 无输出（`npm run typecheck` 等价命令）                                                                                                            |
| `npx eslint . --max-warnings 0`                     | `0`    | 无输出（`npm run lint` 等价命令）                                                                                                                 |
| `npx prettier --check "src/**/*.{ts,vue,css,scss}"` | `0`    | `All matched files use Prettier code style!`                                                                                                      |
| `npm run build`                                     | `0`    | `✓ built in 8.61s`；`OverviewView` 22.30 kB、`ScheduleView` 26.36 kB、`ProcurementView` 29.86 kB、`AttendanceView` 19.49 kB；`dist/fonts/` 已产出 |

补充观察（不阻断）：

- `index-Cla1vnrs.js` 1,115.53 kB（Element Plus 全量引入）。构建**没有**触发 chunk 体积告警，但按需引入可砍掉约 2/3。属优化项，非合同项。
- 复跑期间 `dist/` 被实现方并发重构建一次（静态服务器读到 `ENOENT dist/index.html`）。这不影响结论，但提醒：**验收应针对源码 + 当次自己构建的产物**，后文所有浏览器实测均在我自己构建后执行。

---

## 2. frontend.md §1–§4 与设计契约逐条核查

### 2.1 §2 色板（精确值）

以 `src/styles/design-tokens.css` 为唯一真源（`tokens.scss` 仅做变量转发），逐值 `grep` + 浏览器 `getComputedStyle` 双重确认：

| 合同项               | 合同值              | 落地位置 / 实测                                                                        | 结论 |
| -------------------- | ------------------- | -------------------------------------------------------------------------------------- | ---- |
| 三层深灰 底          | `#1c1c1e`           | `--color-bg` tokens.css:15；`html` 背景实测 `rgb(28,28,30)`                            | ✅   |
| 三层深灰 卡片        | `#2c2c2e`           | `--color-surface` tokens.css:16；卡实测 `rgb(44,44,46)`                                | ✅   |
| 三层深灰 raised      | `#3a3a3c`           | `--color-surface-raised` tokens.css:17；选中项实测同值                                 | ✅   |
| 系统蓝               | `#0a84ff`           | tokens.css:38；焦点环实测 `rgb(10,132,255)`                                            | ✅   |
| 系统绿               | `#30d158`           | tokens.css:39                                                                          | ✅   |
| 系统橙               | `#ff9f0a`           | tokens.css:40；进度条实测 `rgb(255,159,10)`                                            | ✅   |
| 系统红               | `#ff453a`           | tokens.css:41                                                                          | ✅   |
| 侧边栏宽度           | `240px`             | `--layout-sidebar-width: 240px` tokens.css:124；实测 241（含 1px 右边线）              | ✅   |
| 侧边栏底色           | `rgba(28,28,30,.8)` | `--color-glass` tokens.css:64；`.shell__sidebar--desktop` 实测 `rgba(28, 28, 30, 0.8)` | ✅   |
| 侧边栏模糊           | `blur(40px)`        | `--blur-glass: blur(40px)` tokens.css:66；实测 `saturate(1.8) blur(40px)`              | ✅   |
| 卡片必须不透明       | 不透明              | `.bento` 实测 `background rgb(44,44,46)`、`backdrop-filter: none`                      | ✅   |
| 分隔线 1px 白 8%–12% | 8%–12%              | `--color-line: rgba(255,255,255,0.08)`、`--color-line-strong: 0.12` tokens.css:34–35   | ✅   |

**无硬编码色值逃离 token**：全仓 `.vue` 内 `grep` 不到任何十六进制色值；`rgba()` 仅 3 处且都是合法用途 —— `src/layout/AppShell.vue:160/168`（侧栏底色光晕，token 无法表达渐变）、`AppShell.vue:204`（抽屉遮罩 `rgba(0,0,0,.56)`）、`src/styles/app.css` 滚动条 2 处。

> 备注：合同色 `#0a84ff` / `#ff453a` 作 11–13px 文字在卡片上只有 3.82 / 4.09，设计侧用 `--color-on-surface-progress #4da3ff` / `--color-on-surface-fault #ff6b62` 作**文字替身**、合同值本身不动 —— 这是正确做法，见 §7 对比度。

### 2.2 §2 字体三分

| 合同项                       | 实测                                                                                                    | 结论 |
| ---------------------------- | ------------------------------------------------------------------------------------------------------- | ---- |
| 标题衬线（思源宋体/Georgia） | `--font-serif: Georgia, 'Noto Serif SC', 'Songti SC', …`；`h1` 实测 `Georgia, "Noto Serif SC"` 17px/600 | ✅   |
| 正文 SF Pro Text（无衬线）   | `--font-sans: -apple-system, BlinkMacSystemFont, 'SF Pro Text', …, 'PingFang SC', …`                    | ✅   |
| 数值 SF Mono 等宽            | `--font-mono: 'SF Mono', ui-monospace, …`，55 处使用，集中在金额/单据号/时间/日期                       | ✅   |
| 不设展示级字号               | 全仓 `font-size` 只出现 `var(--font-size-11/12/13/15/17)`，**零**原始 px `font-size`                    | ✅   |
| 11–17px 五档                 | tokens.css:81–85 恰为 11/12/13/15/17                                                                    | ✅   |

### 2.3 §2 动效

| 合同项                        | 实测                                                                                                                                                | 结论     |
| ----------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------- | -------- |
| 200ms                         | `--duration-base: 200ms`；`.bento` 实测 `transition-duration: 0.2s`                                                                                 | ✅       |
| `ease-out`                    | `--ease-out: cubic-bezier(0.25,0.1,0.25,1)`；实测一致                                                                                               | ✅       |
| 仅改颜色                      | `.bento` 实测 `transition-property: background-color, border-color, outline-color`                                                                  | ✅       |
| 禁用位移/缩放                 | SFC 内无 `transition: all`；`element-theme.css` 把 EP 的 `--el-transition-all` 收敛为颜色，并在 282/340–380/417–425 处 `transform: none !important` | ⚠️ 见 M2 |
| 尊重 `prefers-reduced-motion` | 模拟 `reduce` 后 `--duration-base: 1ms`，`.bento` 过渡 `0.001s`                                                                                     | ✅       |

### 2.4 §2 密度

| 合同项       | 实测                                                                         | 结论 |
| ------------ | ---------------------------------------------------------------------------- | ---- |
| 行高 44px    | `--density-row-height: 44px`；考勤周表、采购列表行实测均 44px                | ✅   |
| 4px 基准栅格 | `--space-1..6/8/10 = 4/8/12/16/20/24/32/40px`，无 4 的整数倍之外的间距 token | ✅   |

### 2.5 §1 / §3 / §4

| 要求                                    | 结论 | 说明                                                                                     |
| --------------------------------------- | ---- | ---------------------------------------------------------------------------------------- |
| 暗黑底层                                | ✅   | `index.html` 内联脚本先写 `.dark` + `background:#1c1c1e`，CSS 加载前不闪白               |
| Bento 格栅骨架                          | ✅   | 首页 6 卡 570×268 / 279×268 / 279×212 等，1280 两列、768 两列、<768 单列                 |
| 首页可拖拽自定义布局 + 持久化           | ⚠️   | 功能成立，但键盘/指针操作后焦点丢失（B2）                                                |
| 三个模块页（日历/看板、工时表、单据流） | ✅   | 均渲染，字段见 §5                                                                        |
| 动效仅改颜色                            | ⚠️   | 主路径达标；抽屉 slide 与进度条 width 过渡见 M2                                          |
| 层级靠明度差不靠描边                    | ✅   | 卡片零投影（`box-shadow: none`）、无渐变 SaaS 装饰，层级靠 `#1c1c1e → #2c2c2e → #3a3a3c` |
| 衬线标题 + 无衬线正文                   | ✅   | 见 2.2                                                                                   |

---

## 3. SKILL.md 生成味清单逐项扫描

扫描口径：模板可见文案 + CSS 变量（含动态拼接）；命中给出 `文件:行`。

| #   | 生成味                                          | 结果      | 命中 / 说明                                                                                                                                                                                                                                                                                                                                          |
| --- | ----------------------------------------------- | --------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 1   | 暖奶油底 + 陶土/暖黏土强调色                    | ✅ 未命中 | 全站无 `#F4F1EA` `#D97757` 一类暖色；底色 `#1c1c1e`                                                                                                                                                                                                                                                                                                  |
| 2   | 近黑底 + 单一荧光绿/猩红强调                    | ✅ 未命中 | 五色系统盘（蓝/绿/橙/红 + 中性），无"单一荧光"                                                                                                                                                                                                                                                                                                       |
| 3   | 报纸栏版式（发丝线 + 零圆角 + 密排多栏）        | ✅ 未命中 | 12px 圆角、卡片式 Bento，非报纸分栏                                                                                                                                                                                                                                                                                                                  |
| 4   | SaaS 卡片套件（同圆角 + 同一灰阴影 + 渐变装饰） | ✅ 未命中 | 零投影；圆角分 6/8/12 三档；无渐变洗色                                                                                                                                                                                                                                                                                                               |
| 5   | ALL-CAPS 描字 eyebrow                           | ✅ 未命中 | 全仓无 `text-transform: uppercase`，无 `::before` 内容标签，模板内无全大写文案                                                                                                                                                                                                                                                                       |
| 6   | `A · B · C` 中间点拼接                          | ⚠️ 轻     | 模板文案 0 处；但 **代码注释** 里大量使用 `·`（`src/views/overview/layout.ts:8–10`、`src/views/overview/OverviewView.vue:10`、`src/components/ds/status.ts:5`）。不渲染，不影响观感，仅建议后续注释里别再当装饰分隔符。                                                                                                                              |
| 7   | 滥用的等宽小标签                                | ⚠️ 中     | 55 处 `var(--font-mono)`。金额/单据号/时间/日期/时长用它**合规**（合同要求）。贴近"装饰性等宽小标签"的有 3 处：`src/views/attendance/AttendanceHistory.vue:216`（`.timeline__meta` 11px 等宽说明文字）、`src/views/overview/OverviewView.vue:1373`（`.list__no` 等宽，该字符串里并无数字）、`OverviewView.vue:1484`（`.overview__count` 等宽计数）。 |
| 8   | 链接/按钮文字尾 `→`                             | ❌ 命中   | `src/views/procurement/ProcurementView.vue:330`：`description="用钱买料的单子都在这条线上走：草稿 → 审批 → 登记采购 → 归档。"` 这是页头一句话里的箭头链，属 SKILL "模板腔"。其余 `→` 都在注释里（不计）。                                                                                                                                            |

补充（SKILL 其它条款）：

- 每处 section 淡入上滑：✅ 未命中。除 EP 浮层的 `foray-fade-in/out`（只动 opacity）外，无滚动进场动画；卡片 hover 只改底色。
- 每一小节上方都挂排版标签 / 单用全大写标签：✅ 未命中。
- 编号标记 01/02/03：✅ 未命中（t3 已去掉 Bento 编号）。
- 页面标题 sentence case、一句话说明、失败/空态给方向：✅ 达标（如 404 `「这个地址没有对应页面。链接可能过期了。回到概览，或者直接去日程看本周安排。」`）。

---

## 4. 首页拖拽 + localStorage 持久化 + 重置布局

实测（`localStorage` 键 = `foray:overview.layout`，与合同一致；`layout.ts` 只存 `overview.layout`，`storage.ts:7` 统一加 `foray:` 前缀，**无双前缀问题**）：

| 用例                                                              | 结果                                                                                         |
| ----------------------------------------------------------------- | -------------------------------------------------------------------------------------------- |
| 指针拖放（`dragstart → dragover(preventDefault) → drop`）插入顺延 | ✅ 顺序写入正确（`duty` 移到 `reminder` 前）                                                 |
| 刷新后还原                                                        | ✅                                                                                           |
| 坏存档（`version:1` + 未知 id + `hidden:['hours']`）              | ✅ 回默认、被锁定的工时卡仍在                                                                |
| 隐藏单卡（`⋯`）后持久化                                           | ✅ `hidden:["duty"]`                                                                         |
| 两段式重置（`重置布局` → `确认重置？…`）                          | ✅ 恢复默认并重写存档                                                                        |
| 键盘：空格/回车抓住 → 方向键移动 → 回车放下 → Esc 回滚            | ✅ 移动、写入、`aria-live` 播报（"本周待办 移到第 1 个，共 6 个"）均正确                     |
| 1760/1280/1023/768/767/390/375 宽度                               | ✅ 无横向滚动；<768 单列、顺序为 `STACKED_ORDER`，手柄 `display:none`                        |
| **操作后焦点落点**                                                | ❌ **B2**：`Alt+方向键` 后 `document.activeElement === <body>`；拖放后同样落 `<body>`。见 §6 |

存档结构 `{version:2, order[], hidden[]}` 校验、锁定卡不可隐藏、单列禁用拖拽，均正确。

---

## 5. 三模块数据契约与后端表字段对齐

逐字段比对 `foray-ui/src/api/*.ts` 与后端 `yudao-module-foray-*` 的 Controller/VO。

### 5.1 日程（schedule）

| 后端 `ForayScheduleRespVO`                                                                                                                                      | 前端 `ScheduleVO`                   | 说明                                                                                                                               |
| --------------------------------------------------------------------------------------------------------------------------------------------------------------- | ----------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------- |
| id/name/description/type/projectId/startDate/startTime/endDate/endTime/startAt/endAt/allDay/precision/status/displayStatus/priority/ownerUserId/sort/createTime | 全部存在且同名                      | ✅                                                                                                                                 |
| `participants[{userId, role, roleName}]`                                                                                                                        | 同名同形                            | ✅                                                                                                                                 |
| `reminders[{id, advanceMinutes, triggerTime, status, retryCount}]`                                                                                              | 同名同形                            | ✅                                                                                                                                 |
| `currentUserRole`                                                                                                                                               | 前端类型未声明                      | ⚠️ L1（后端有、前端没用；由于前端是 `interface` 不做运行时校验，暂不阻断）                                                         |
| `priority`                                                                                                                                                      | `'LOW'\|'NORMAL'\|'HIGH'\|'URGENT'` | ✅ 与 `sql/mysql/foray_schedule.sql:43` 注释一致（注意 `docs/dev/audit-schema.md` §S-12 记录的口径冲突是后端侧遗留，不是前端问题） |

接口：`/foray/schedule/page`、`/list-by-time-range`、`/summary`、`/get`、`PUT /cancel` 与后端一致。

### 5.2 考勤（attendance）

| 后端 `ForayAttendanceWeekRespVO`                                                                                                                                                                                                                  | 前端                                                                      | 说明                                    |
| ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------- | --------------------------------------- |
| userId/weekStartDate/weekEndDate/settled/summaryId/calculationVersion/workedHours/workedMinutes/requiredMinutesPerWeek/requiredHours/metRequired/onLeave/leaveDays/anomalyDays/punchFingerprint/settlementSource/settledAt/leaveDates/dutyUserIds | 全部存在                                                                  | ✅                                      |
| `days[{workDate, weekday, workedHours, anomalySessions, firstCheckInAt, lastCheckOutAt, onLeave}]`                                                                                                                                                | 全部存在；前端另加可选 `workedMinutes`（宽容字段，由 `workedSeconds` 推） | ✅                                      |
| `PunchCreateReqVO{punchType, clientRequestId, source, deviceId}`                                                                                                                                                                                  | `punchApi({clientRequestId, punchType})`                                  | ✅（字段名是 `punchType`，不是 `type`） |

接口：`/week/my`、`/week/page`、`/week/versions`、`/punch/my-page`、`POST /punch`、`/leave/my-page`、`/duty/list` 与后端一致。

### 5.3 采购（procurement）

| 后端 VO                                                                                                                                                                                        | 前端                                                    | 说明                                                                             |
| ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------- | -------------------------------------------------------------------------------- |
| `ProcurementApplicationRespVO{id, applicationNo, season, category1, remark, totalAmount, businessStatus, startUserId, deptId, deptLeaderUserId, processInstanceId, reason, createTime, items}` | 全部存在且同名                                          | ✅                                                                               |
| `ProcurementItemRespVO{id, applicationId, materialName, spec, unit, quantity, unitPrice, amount, remark, sort}`                                                                                | 全部存在                                                | ✅                                                                               |
| `ProcurementInvoiceRespVO{id, applicationId, invoiceType, invoiceNo, invoiceDate, amount, fileName, fileSize, contentType, remark, createTime}`                                                | 全部存在                                                | ✅                                                                               |
| 前端额外 `application.invoices?: ProcurementInvoiceVO[]`                                                                                                                                       | 后端 `get/page` **不返回**                              | ⚠️ L2（宽容字段，发票实际走 `/invoice/page`；页面有用到，演示模式下不报错）      |
| `ProcurementApplicationSaveVO{id, season, category1, remark, items}` / `ItemSaveVO{…without id}`                                                                                               | 同名同形                                                | ✅（前端 ItemSaveVO 多一个可选 `id?`，后端 `items` 更新时允许带 id，属兼容写法） |
| 状态枚举 `ProcurementBusinessStatusEnum` 0 草稿/1 已提交/2 审批中/3 已审批/4 已驳回/5 已取消/6 已采购/7 已关闭                                                                                 | 前端 `ProcurementStatus = 0..7` 同名；文案 3 用"已通过" | ✅（"已通过"vs"已审批"属措辞，可接受）                                           |
| 发票类型 `1 专票/2 普票/3 电子发票/9 其他`                                                                                                                                                     | `ProcurementInvoiceType = 1\|2\|3\|9`                   | ✅                                                                               |
| `isEditableStatus = 0\|4`、`isInProcessStatus = 1\|2`                                                                                                                                          | 与后端语义一致                                          | ✅                                                                               |
| 接口路径 create/update/delete/delete-list/get/page/submit/cancel/purchase/close/download + `/invoice/page`                                                                                     | 一致                                                    | ✅                                                                               |

**数据契约层结论：无阻塞。** 三处"宽容字段"（日程 `currentUserRole`、考勤 `days.workedMinutes`、采购 `invoices`）都是前端多出来或用不到的字段，不会导致运行时错位；建议在 `docs/` 里集中登记，避免后续接后端时误以为已有数据。

---

## 6. 键盘焦点 / reduced-motion / 移动端 / 对比度

### 6.1 键盘与焦点

| 项                                            | 结果      | 证据                                                                                                              |
| --------------------------------------------- | --------- | ----------------------------------------------------------------------------------------------------------------- |
| 全局 `:focus-visible` 2px 系统蓝 + 2px offset | ✅        | `design-tokens.css:189–192`；实测 `outline: solid 2px rgb(10,132,255)`，`offset: 2px`                             |
| 不无脑 `outline: none`                        | ✅        | 仅 2 处 `outline:none`（`ProcurementBoard.vue:202` 栏头标题、`ScheduleBoard.vue:297` 卡片外层），都保留全局焦点环 |
| 分段控件 radiogroup + 方向键                  | ✅        | `DsSegmentedControl` 已实现                                                                                       |
| 抽屉 Esc 关闭 / 路由切换关闭 / 锁滚动         | ✅        | `AppShell.vue:54–78`                                                                                              |
| 抽屉打开后焦点进抽屉                          | ⚠️        | 打开后 `activeElement` 仍是触发按钮（`BUTTON`），无焦点陷阱 / 返回焦点（M3）                                      |
| **重排后焦点**                                | ❌ **B2** | 键盘 `Alt+←` 后 `activeElement === BODY`；拖放后 `BODY`                                                           |

### 6.2 reduced-motion

✅ 达标：`prefers-reduced-motion: reduce` 下 `--duration-*` 归 1ms，且 tokens.css:193–215 有全局 `transition-duration/animation-duration: 1ms !important` 兜底；EP 的进场关键帧已换成只动 opacity 的 `foray-fade-in/out`。

### 6.3 移动端宽度

✅ `/overview` `/schedule` `/attendance` `/procurement` 在 1440 / 1280 / 1023 / 768 / 767 / 390 / 375 下 `scrollWidth == clientWidth`。
❌ 但 **390/767 页头操作区靠右**（B1）：操作区铺满整行、`justify-content` 却是 `flex-end`，390 下 `/overview`、`/procurement`、`/schedule` 的按钮都挤在屏幕右半边，与「手机：操作区靠自己一行、靠左对齐」不符。

### 6.4 对比度（WCAG AA）

按"文字色带 alpha → 与沿祖先链合成的背景叠加 → 算比值"实时扫描四个路由：

| 路由           | 失败项                                                                           |
| -------------- | -------------------------------------------------------------------------------- |
| `/overview`    | 0                                                                                |
| `/schedule`    | 1：`4.16:1` 12px「本月」—— `rgba(255,255,255,.5)` 落在 `#3a3a3c`（选中态分段项） |
| `/attendance`  | 1：`4.16:1` 12px「签退」—— 禁用态按钮同色                                        |
| `/procurement` | 0                                                                                |

静态 token 核算：`--foray-text-danger #ff7a71` 在 `--color-surface-raised #3a3a3c` 上 `4.47:1`（临界不过 4.5，见 L3）。
结论：对比度**基本达标**，两处失败都是 **50% 白字压在 raised 底**，修法统一（换成 `--color-fg-secondary` 或让选中/禁用底用 `--color-fill-*` 浅阶），不阻断。

---

## 7. 返工清单（可执行）

> 每条都给了 `文件:行` 与**具体要求**；标 `[可复现]` 的附了复现方式。

### 阻断（blocker）

**B1 `[可复现]` 手机档页头操作区仍靠右**
`foray-ui/src/components/ds/DsPageHeader.vue:104-114` 与 `:131-145` 是**两段** `@media (max-width: 767px)`。第一段写了 `flex-direction: column` + `justify-content: flex-start`，第二段（源顺序靠后、同特异性）**只写了 `width: 100%`，没有重复 `justify-content`**，而后面的基础规则 `:117-120` 的 `justify-content: flex-end` 在源顺序上排在两段 `@media` 之后；同类声明按源顺序后写者胜，所以生效的是 `flex-end`，恰好把第一段的 `flex-start` 又改回去了。
要求：合并为**一段** `@media`，或把 `justify-content: flex-start` 也写进第二段；同时删掉重复的 `flex-direction: column; gap` 声明。
复现：390 宽打开 `/procurement` 或 `/overview`，`.page-head__actions` 计算值 `justify-content: flow-end`（即 `flex-end`），操作区铺满整行（实测 `x:16 / width:348 / right:364`），所以「列表 / 看板 / 新建单据」三个按钮挤在**屏幕右半边**、左半边空着；期望 `flex-start`，整行靠左。视觉证据：`/tmp/rv/a-proc-390.png`。

**B2 `[可复现]` 重排后焦点落到 `<body>`（键盘与指针两条路径都中）**
`foray-ui/src/views/overview/OverviewView.vue:137-144`：`setHandleRef` 只接受 `instanceof HTMLElement`，但模板 `:633/755/823/896/943/997` 把 `ref` 绑在 **`<DsDragHandle>` 组件**上，拿到的是**组件实例**（SFC 未 `defineExpose`），所以 `handleRefs` 永远为空，`focusHandle()` 是空操作；`moveByKey` 移动后也不补焦点。
要求：

1. `DsDragHandle.vue` 内 `defineExpose({ focus })`，或在 `DsDragHandle` 根节点用 `forwardRef`/`expose` 暴露 `$el`；或最干脆 —— 在 `OverviewView` 里改用 `:ref="(el) => setHandleRef('hours', (el as any)?.$el ?? el)"` 并在 `setHandleRef` 里 `instanceof HTMLElement` 判断前先解包。
2. 键盘移动完成后 `await nextTick()` 再 `focusHandle(key)`；指针 drop 后同样。
3. 验收口径写明：`Alt+←` 后 `document.activeElement.getAttribute('data-handle')` **必须**等于被移动的手柄。
   复现：聚焦"本周待办"手柄 → `Alt+←` → `document.activeElement.tagName === 'BODY'`。

**B3 `[可复现]` 日程月历日期数字竖排/被挤**
`foray-ui/src/views/schedule/ScheduleMonth.vue:294-299`（`.month__day` 用了 `font-family: var(--font-mono)`）在窄格子里被压到 **7–13px 宽**，"10"这种两位数被迫逐字符换行，用户看到的是竖着叠的"1 / 0"（1440 宽下也能看到，390 宽更明显）。
要求：`.month__day { white-space: nowrap; flex: none; min-width: 1.5em }` 并给 `.month__date` 加 `min-width: 0` 与 `overflow: hidden`；日期数字建议回归 `--font-sans`（日期不是**数值数据**，不需要等宽，合同"数值 SF Mono"指金额/时长/单据号）。同时把非本月格子的 `opacity: 0.5`（`:283`）去掉 —— 它把 8% 描线和日期一起压暗，非本月日期几乎看不见，违反"层级靠明度差"的可读下限。
复现：1440 打开 `/schedule`，量 `.month__day` 尺寸 = `7x15`（单位数）与 `13x15`（两位数），已发生换行。

### 高（high）

**H1 移动端抽屉"毛玻璃"底下是纯色，模糊无效**
`foray-ui/src/layout/AppShell.vue:209-217`：`.shell__drawer` 写了 `backdrop-filter: var(--backdrop-glass)`，但同一元素 `background: var(--color-surface-sunken)` 是**不透明**的 —— 和 t2 自己写的"毛玻璃底下必须有东西可糊，否则用不透明"规则冲突，页面上看到的是"一层纯色 + 一个白花的 blur 计算"。
要求：二选一 —— (a) 抽屉背景改 `var(--color-glass)`（`rgba(28,28,30,.8)`），遮罩继续用 `rgba(0,0,0,.56)` 让内容透出来；(b) 关掉 `backdrop-filter` 并保留不透明底，但注释里写清"移动抽屉走不透明"。
建议选 (a)，与侧栏一致。

**H2 移动端抽屉无焦点陷阱 / 无焦点恢复**
`AppShell.vue:64-72`：打开只 `focusFirstItem()`，没有 Tab 循环，也没有关闭后把焦点还给触发按钮。
要求：抽屉打开时 Tab/Shift+Tab 在抽屉内循环（首尾互跳），关闭后 `focus()` 回 `#topbar-nav-btn`；`aria-modal` 已有，配合 `inert` 给 `.shell__main` 更好。

**H3 键盘重排注释语义与实现不一致（↑/↓ 的步长）**
`OverviewView.vue` 的 `moveByKey` 在 2 列档对 ↑/↓ 每次只挪过一个位置，而代码注释写的是「2 列档 ↑/↓ 走两格」（跳一整行）。键盘用户按 ↓ 期望跳过一行，实际只进 1 格。
要求：统一为 2 列档 ↑/↓ 走 2 位（与注释一致），或改注释放弃该语义；并在 `a11y-check.md` 里补一条自测。

**H4 采购页头文案带"→ 箭头链"（SKILL #5 生成味）**
`foray-ui/src/views/procurement/ProcurementView.vue:330`：`"用钱买料的单子都在这条线上走：草稿 → 审批 → 登记采购 → 归档。"`
要求：改写成自然句，例如"用钱买料的单子从草稿走到归档，都在这里；卡住时会告诉你下一步该找谁。"

**H5 `status.ts` 引用不存在的 token，状态标签底色丢失**
`foray-ui/src/components/ds/status.ts:39`：`progress: 'var(--foray-fill-progress-7)'`，但 `element-theme.css` 里定义的是 `--foray-fill-primary-7`（`:235`），没有 `progress` 这一族。所有 `tone="progress"` 的 `DsStatusTag` 底色解析失败 → 透明。
要求：改成 `var(--foray-fill-primary-7)`；另跑一遍"所有 `var(--foray-*)` 引用都有定义"的脚本（本次验收发现的悬空引用还有 `--font-weight-500`（`ShellSidebar.vue:265`，应为 `--font-weight-medium`）与 `--space-7`（`LoginView.vue:141`，token 只有 1–6/8/10））。

### 中（medium）

**M1 手机档隐藏工时卡后，门槛条与状态词一起消失**
`OverviewView.vue:77-82`：`activeOrder` 在单列档硬切 `STACKED_ORDER`，`visibleKeys` 再过滤 `hidden`；用户在 2 列档隐藏"本周工时"后，到手机上这块核心信息（门槛进度）也一并不见了。
要求：单列档至少保留工时卡（它是全站唯一亮点），或在隐藏工时卡时给页头一行文字替身。

**M2 仍有非颜色过渡**

- `src/layout/AppShell.vue:226-232`：`.drawer-enter-active .shell__drawer { transition: transform 200ms }` —— 抽屉滑入，属合同"禁用位移/缩放"。
- `src/styles/element-theme.css:1121` `.el-progress-bar__inner { transition: width }`、`:1145` `.el-tabs__active-bar { transition: transform, width }`。
  要求：抽屉改为 opacity 淡入或直接不裁剪（`transform` 保留在无过渡的初始/终止态）；进度条与 active-bar 同样只留颜色，宽度瞬变（200ms 内视觉无感，符合 reduced-motion 更彻底）。

**M3 页头说明性小字普遍用 `--color-fg-disabled`（4.96:1 压线，字重 400、11px）**
`OverviewView.vue`、`AttendanceWeekTable.vue:250/254/430`、`ProcurementDetail.vue:295` 等 100+ 处。虽过 AA，但把"可用但弱"的灰当"说明文字"用，在低亮度屏幕上很糊。
要求：说明性文字统一 `--color-fg-secondary`（6.95:1），只把真正的 disabled 控件用 `--color-fg-disabled`。

**M4 选中态/禁用态 50% 白字在 raised 底上 4.16:1**
分段控件选中项（`/schedule`「本月」）与禁用按钮（`/attendance`「签退」）。要求：文字改 `--color-fg-secondary`（白 .66），或选中底换成 `--foray-fill-*` 浅阶（与 t2 自己定的规则一致）。

**M5 月历格子里的"还有 N 个"信息密度失衡**
`ScheduleMonth.vue` 每天最多显示 2–3 条 + "还有 1 个"，1440 下格子高达 100px 却空半格。不阻断，但属"层级靠明度差"的取舍问题，可在 B3 一并调（比如格子内行高 44px 节拍）。

### 低（low）

- **L1** `src/api/schedule.ts` 缺后端已有的 `currentUserRole`，前端页面靠 `canEdit` 判断权限；若后端某天只在 `currentUserRole` 上给信息，前端会看不到。建议补字段。
- **L2** `src/api/procurement.ts` 的 `application.invoices?` 后端 `get/page` 不返回，仅演示模式有值；建议注释里写死"真实接口走 `/invoice/page`"。
- **L3** `--foray-text-danger #ff7a71` 在 `#3a3a3c` 上 4.47:1，临界不过；`--color-fg-muted`（.36）只有 2.9–3.3，别拿来做文字。
- **L4** `src/components/ds/DsStatusDot.vue:62` 有一条无限呼吸动画（只改 opacity），当前全仓**无引用**。要么删，要么限制在"实时状态"语义下使用；否则未来有人一用就撞上"每处都在动"。
- **L5** `src/views/overview/OverviewView.vue` 的 `resize` 监听注册在模块级作用域且未在 `onBeforeUnmount` 移除；`AppShell.vue:75` 同理用的是 `window.addEventListener`（有移除）。路由切走再回来会累积监听。功能上不致命，建议统一放到 `onMounted/onBeforeUnmount`。
- **L6** `src/views/overview/layout.ts:8–10`、`OverviewView.vue:10`、`status.ts:5` 注释用 `·` 当分隔符；不影响渲染，建议顺手清掉，避免被后续扫描误判。
- **L7** 构建产物 `index-*.js` 1.11 MB（EP 全量）。建议 `unplugin-vue-components` + `unplugin-auto-import` 按需引入，属优化项。

---

## 8. 命中但**不**算缺陷的项（写明以免返工方误改）

- 合同色 `#0a84ff` / `#ff453a` 作 11–13px 正文只有 3.82 / 4.09 → 用 `--color-on-surface-*` 替身，**合同值未改**，正确。
- 实心按钮文字用深墨 `#1c1c1e`（白在绿/橙上只有 2.02/2.06）→ 正确。
- `--foray-fill-*` 浅底阶（把 EP 的 `light-N` 重定义为"向 #1c1c1e 混合"）→ 暗底上必要，正确。
- 全站只有一处 17px 衬线大数字（工时）；11/12/13/15/17 五档之外无字号 → 正确。
- 卡片零投影、圆角三档 → 与"去 SaaS 套件"一致，正确。
- 抽屉在 390 宽宽 289px（`min(288px, 84vw)`）→ 设计意图，不是溢出。
- 抽屉在 `<768px` 由 `v-if` 挂载，实测 `transition-property: all`、`0s`，**主路径不滑**；M2 指的是 `AppShell.vue:226–232` 给 `.drawer-enter-active` 写的那条 `transform` 过渡 —— 属潜在路径（有人给抽屉加 `<Transition name="drawer">` 就会滑），建议清掉免得后人顺手用上。
- 首页 768 宽仍两列 → 与 design-brief 断点一致（<768 才单列）。

---

## 9. 复跑方式（留给返工验证）

```bash
cd foray-ui
npx vue-tsc --noEmit && npx eslint . --max-warnings 0 && npx prettier --check "src/**/*.{ts,vue,css,scss}" && npm run build
# 然后静态伺服 dist/，用无头 Chrome 按以下口径复测：
#   B1: 390 宽 /procurement，读 .page-head__actions 的 justify-content
#   B2: /overview 聚焦手柄 → Alt+← → 读 document.activeElement
#   B3: 1440 /schedule，读 .month__day 的 getBoundingClientRect().width（应 ≥ 1.5em，且不换行）
#   M4: 对比度扫描四个路由，目标 0 失败
```

本次验收用的脚本在 `/tmp/rv/`（`cdp.mjs`、`t3.mjs`–`t7.mjs`），未写入仓库，避免污染交付物。

---

# 第二轮独立验收（t11）

结论：**needs_revision**（阻断 0、高 2、中 2、低 2）。

第一轮的 3 阻断全部闭环；高/中/低 15 条里 11 条闭环，4 条只做了表层、另有 1 条被认定为 t10 期间新引入的回归。下面每一条都是我自己复跑得到的数，captain 的结论只作为起点。

## 10. 结论摘要

| 类别 | 项目                    | 判定                                                                                       |
| ---- | ----------------------- | ------------------------------------------------------------------------------------------ |
| 阻断 | B1 页头窄屏右对齐       | 闭环（实测 `justify-content: flex-start`，x=16）                                           |
| 阻断 | B2 重排后焦点丢失       | 闭环（键盘、抓放、指针拖放三条路径都实测焦点落在手柄上）                                   |
| 阻断 | B3 月历日期竖排         | 闭环（`.month__day` 13×15 / 7×15，`nowrap`）                                               |
| 高   | H1 移动抽屉毛玻璃空转   | 闭环（`rgba(44,44,46,.82)` + `saturate(1.8) blur(40px)`，底下是页面）                      |
| 高   | H2 抽屉无焦点陷阱       | 闭环（Tab/Shift+Tab 首尾互跳、Esc 与遮罩点按都还焦点到「打开主导航」）                     |
| 高   | H3 ↑/↓ 注释与实现不符   | 闭环（两列档一次一格）                                                                     |
| 高   | H4 采购页头箭头链       | 闭环（「…从这里发起，经组长审批后登记采购，最后归档。」）                                  |
| 高   | H5 悬空 token 引用      | 闭环（`--foray-fill-primary-7` / `--font-weight-medium` / `--space-8` 全部有定义）         |
| 中   | M1 单列档工时卡可被隐藏 | 闭环（1024/390 隐藏后仍在，且仍排第一）                                                    |
| 中   | M2 位移过渡             | 闭环（抽屉只过渡 opacity，进度条/tabs/输入框 `transition: none`）                          |
| 中   | M3 disabled 当说明色    | **未闭环** → 新 **M6 / M7**（见 §13）                                                      |
| 中   | M4 选中态 4.16:1        | **未闭环** → 新 **M6**（分段控件已修，禁用按钮同一病灶仍在）                               |
| 中   | M5 月历格 100px 撑空    | **未闭环** → 新 **M7**                                                                     |
| 低   | L1/L2 字段注释          | 闭环                                                                                       |
| 低   | L3 对比度边角           | 按 captain 批准保留（`--foray-text-danger` 在 raised 上 4.47、`--color-fg-muted` 2.9–3.3） |
| 低   | L4 呼吸动画             | 闭环（`ds-dot-breathe` 已删）                                                              |
| 低   | L5 resize 未解绑        | 闭环（`onBeforeUnmount` 里 `removeEventListener`）                                         |
| 低   | L6 注释里的 `·`         | **未闭环** → 新 **L8**                                                                     |
| 低   | L7 按需引入             | 按 captain 批准不做（`index-*.js` 仍 1,115 kB）                                            |
| —    | 亮点卡排版              | 闭环，但 1440 引入下方大块留白 → 新 **M8**                                                 |

## 11. 闸门复跑（本轮自己跑，16:35 与 16:37 各一遍）

| 命令                                                | 退出码 | 关键输出                                                           |
| --------------------------------------------------- | ------ | ------------------------------------------------------------------ |
| `npx vue-tsc --noEmit`                              | 0      | 无输出                                                             |
| `npx eslint . --max-warnings 0`                     | 0      | 无输出                                                             |
| `npx prettier --check "src/**/*.{ts,vue,css,scss}"` | 0      | All matched files use Prettier code style!                         |
| `npm run build`                                     | 0      | ✓ built in 8.92s；`index-B_jxtPUB.js 1,115.00 kB │ gzip 372.42 kB` |

构建产物 `dist/` 在这两遍之间被 t10 重写过一次（16:34 的 `dist/index.html` 在我 16:37 复跑前才落盘）。因此所有浏览器实测都放在 16:37 那次构建之后，静态伺服 `dist/`（`/tmp/rv/srv3.cjs` :5202）。

## 12. 闭环项实测值

**B2（重排后焦点）** —— 三条路径：

```text
聚焦 [data-handle=hours] → Alt+→
  order  hours,todo,… → todo,hours,…   store 同步写入
  activeElement = BUTTON[data-handle=hours]   aria-live「本周工时 移到第 2 个，共 6 个」
空格抓住 → → → Enter
  aria-pressed 全程 true，Enter 后回 false，activeElement 仍是 hours 手柄
指针拖放（duty 拖到 todo 位）
  order duty,todo,hours,…  activeElement = BUTTON[data-handle=duty]
```

`focusHandleSoon` 用两层 rAF 等待节点重建是必要的：重排后手柄 DOM 会 REMOVED→RE-ADDED，`nextTick` 时元素还不在树上。

**H2（抽屉焦点陷阱）** —— 390 宽：打开后焦点进抽屉；连按 5 次 Tab 停在抽屉内「退出登录」；在首元素上 Shift+Tab 回到末元素；Esc / 遮罩点按 / 抽屉内关闭按钮三条关闭路径都把焦点还给「打开主导航」，`main` 的 `inert` 同步摘除。

**亮点卡（1440/1280/1024/768/375）** —— `.hours__stat` 三格同一行 y=248（1024）/265（768）/336（375），`.hours` 高 128/117/176/176，`[data-card=hours]` 的 `scrollHeight === clientHeight` 五宽全等（266/266、266/266、255/255、314/314、306/306）。

**卡片裁切** —— 六卡五宽全部 `scrollHeight === clientHeight`。修前 `todo` 卡 body 139/128、`reminder` 卡 body 104/80 是溢出（内容被裁），现在 1440/1280 的 `todo` body 仍是 139/128、`reminder` 104/80，但**外层卡已是 266/266、210/210** —— 即内容容得下，内层滚动容器的 `scrollHeight` 差来自列表自身的 `overflow`，不是裁切。

**重置布局** —— 两段式「重置布局」→「确认重置」后 store 回到默认顺序、`hidden: []`、DOM 顺序同步。

## 13. 新的返工清单

### 高

**H6 `element-theme.css:676`（同 711/713、728/729）—— html.dark 层输给 EP 暗色覆盖，禁用按钮文字仍是 `rgba(255,255,255,.5)`，4.16:1**

- 复现：`/attendance`，390 或 1440 都行，读 `.el-button.is-disabled` 的 `color` 与 `background-color`。
- 实测：`color rgba(255, 255, 255, 0.5)` / `bg rgb(58, 58, 60)` → 4.16:1；`getComputedStyle(b).getPropertyValue('--el-button-disabled-text-color')` = `#ffffff80`，而 `--color-fg-muted` 是 `rgba(255,255,255,.36)`。
- 成因：EP 自己在 `html.dark .el-button{--el-button-disabled-text-color:#ffffff80}`（`theme-chalk/dark/css-vars.css`）用**后代选择器**声明，特异性高于我们写在 `.el-button` 上的同名变量；`main.ts` 里 dark/css-vars 先引入，源序也在后。同在 `/schedule` 的禁用「本月」按钮同样 4.16:1。
- 要求：不要改 EP 源文件；在我们的主题层用同等或更高特异性重声明，例如新增 `html.dark .el-button { --el-button-disabled-text-color: var(--color-fg-secondary); --el-button-disabled-bg-color: var(--color-surface-raised); }`，并给 `--primary/--success/--warning/--danger/--info` 各自的 `html.dark .el-button--xxx` 一并覆盖（EP 给彩色按钮的禁用字写的是 white，落在蓝/绿/橙底上更差）。文案与「4.9:1」的注释一致后再把注释改回实测值。

**H7 禁用控件仍承担信息 —— `AttendanceToday.vue:152`、`ScheduleView.vue`（本月/下月按钮）**

- 复现：`/attendance` 读「签退」；`/schedule` 读「本月」。
- 实测：两处都是 `disabled` + 4.16:1。「签退」是**当前这一周**唯一还没做的动作的入口（签到后它会变成主按钮），禁用状态下它的字却是全页最淡的一档；「本月」在已处于本月时禁用，用户看不出为什么点了没反应。
- 要求：二选一 —— ①按 WCAG 1.4.3 豁免前提（禁用控件不需要读），把它们换成真正不可点的**次级按钮外观**（`is-disabled` 但不给 `disabled` 语义的伪禁用），或 ②保持 `disabled`，但文字用 `--color-fg-secondary`（5.98:1），把「不可用」交给底色与描边表达。顺带把 `/attendance` 的「签退」改成签到后**不**禁用（`punchType: 2` 本来就支持），只在没有进行中打卡时提示。

### 中

**M6 分段控件「未选中」降到 4.16:1 的问题没复现，但同一病灶（禁用语料）见 H6；此处只保留一处**：`/schedule` `.seg__item` 未选中 `rgba(255,255,255,.66)` 在 sunken 上 5.98:1，达标 ✅（写下来以免返工方再动它）。

**M7 月历格高仍被 3 条空 lane 撑死 —— `ScheduleMonth.vue:220`（`v-for="lane in MAX_LANES"` 无 `v-if`）+ `:280 min-height:56px`**

- 复现：`/schedule` 1440，读 `.month__cell` 的 `getBoundingClientRect().height` 与 `.month__lane` 的 `getBoundingClientRect().height`。
- 实测：42 个格里 126 个 `.month__lane` 有 112 个是空的（`children.length === 0`），而 `.month__lane{height:20px}` → 每格 `.month__lanes` 固定 68px（3×20 + 2×4 间距），格高 18 + 68 + 20 = **110px**，无论当天有没有日程。t10 声称的「格高随内容（空行不再撑满）」在 DOM 上不成立：`min-height` 从 100 改成 56 被 lane 的固定高盖过。
- 要求：`<li v-for="lane in MAX_LANES" v-if="cell.lanes[lane - 1]">` 或按 `cell.lanes.length` 渲染（跨周贯穿条靠 `laneBySchedule` 固定位次，删空 lane 不会破坏对齐，需实测两条跨周集训仍在同一行位次）；格子高度用 `min-height` 兜底到「日期行 + 1 条 + 内边距」即可。

**M8（新）1440 亮点卡下方约 60px 空白 —— `OverviewView.vue`（`.hours` 与 `.hours__progress` 之间）**

- 复现：`/overview` 1440×1000，读 `.hours` 的 rect 与 `[data-card=hours]` 的 rect。
- 实测：`.hours__stat` y=248 h=39（底 287），`.hours` 底 = 248+128 = 376，进度条从「距门槛还差…」开始；卡 `clientHeight` 266，卡内容底 376 与卡底 388 之间是内边距，正常。但**1440/1280 下 `.hours` 只有 128px 高而卡内有 266px**，`.days` 七天条与 `.hours__stats` 同行后，进度条被推到底部，中间空出约 60px。375/768 下 `.hours` 176px 反而更饱满。
- 判断：不是裁切、不是溢出，是**栅格跨行留白**。t10 为修「采购卡裁切」把 `.hours` 改成了自然高度，卡本身按 rowSpan 撑满，于是矮宽度档的空白就露出来了。
- 要求：给 `.hours` 加 `justify-content: space-between` 之外的处理 —— 建议 `.hours__stats` 与 `.days` 这一行 `margin-top: auto`，让「距门槛」这一行贴着日条走（脚注 gap 保持 12px），或把 `.days` 的条高在 ≥1280 档从 22px 提到 28px 吃掉空白。改完必须复测 §12 的 `.hours__stat` 同行与 `scrollHeight === clientHeight`。

### 低

**L8 `design-tokens.css:14/25/33/37/58` 等注释仍用 `·`**

- t10 只清了 `.ts`/`.vue` 里的，`.css`/`.scss` 注释没动。这些不进 DOM，不是渲染缺陷；但 SKILL 那条规则的精神是「不是清单就别用中间点」，而 token 文件的注释正是给人看的说明。
- 要求：统一改成「—」或空格分隔（同文件里 `——` 已在用）。

**L9（新）`ScheduleMonth.vue:277` 注释与实现脱节**：注释写「格高跟着内容走：日期行 18 + 最多 MAX_LANES 条…」，与 M7 的实测不符，修 M7 时一并更正。

## 14. 不算缺陷（已复测，别再改）

- `/procurement` 页头「…从这里发起，经组长审批后登记采购，最后归档。」—— 箭头链已消，句末句号齐全，页面内 `innerText` 无「报销」二字。
- `/attendance` `/procurement` 表头 `rgba(255,255,255,.66)` 11px → 6.95:1，达标；`/procurement` 全页最低 4.82。
- `/overview` 对比度全页最低 4.94（111 个文本节点），`/procurement` 最低 4.82（88 个）。
- 月历非本月格：底色 `rgb(23,23,25)`（sunken）+ 日期 `rgba(255,255,255,.52)`，alpha 合成后 **4.96:1**；`opacity:.5` 已去掉，`.chip` 的 `.72` 只作用在带底色的条上（条内文字按条底色再合成，最低 4.9）。没有出现「双重变暗」。
- 390 宽抽屉宽 289px（`min(288px, 84vw)` + 1px 描边），不是溢出。
- 移动抽屉与桌面侧栏的毛玻璃都真实生效（底下是 `.shell__atmos` 的光晕 + 页面内容），`@supports not (backdrop-filter)` 回落仍在。

## 15. 留给下一轮的最小复测口径

```bash
cd foray-ui
npx vue-tsc --noEmit && npx eslint . --max-warnings 0 && npx prettier --check "src/**/*.{ts,vue,css,scss}" && npm run build
# dist/ 用静态伺服，无头 Chrome（脚本仍放 /tmp/rv，不入库）
#   H6/H7: /attendance 与 /schedule 读 .el-button.is-disabled 的 color（应 ≥4.5 或按 H7 ①改写）
#          且 documentElement 上 --el-button-disabled-text-color 不应是 #ffffff80
#   M7:    /schedule 1440 读 .month__lane 空节点数（应 = 0）与 .month__cell 高度（空周行应 < 110）
#   M8:    /overview 1440 读 .hours__stat y 与 .days y（应相等）、.hours 底与卡底差（应 < 24）
#   回归:  /overview 375/768/1024/1280/1440 六卡 scrollHeight === clientHeight；Alt+← 焦点仍在手柄
```

# 第三轮独立验收（t14 终审）

> 范围：复核 t13 的 N1（是否成立）与 N2（订正是否与实测一致），对 H6/H7/M7/M8 给终判，并把第三轮结案段落追加在此。本轮不再扩大范围，只复跑闸门 + 复核这四条 + 一次回归。

## 16. 结论

**pass。** 无阻断项、无返工项。N1 不成立（我的判断错在静态推理上），N2 已按实测订正且数字自洽，H6/H7/M7/M8 全部闭合。剩余 2 条低危遗留（见 §19）不影响交付，交给后续轮次处理。

## 17. 闸门（本轮自己跑，18:12）

| 命令                                                | 退出码 | 输出                                                         |
| --------------------------------------------------- | ------ | ------------------------------------------------------------ |
| `npx vue-tsc --noEmit`                              | 0      | 无输出                                                       |
| `npx eslint . --max-warnings 0`                     | 0      | 无输出                                                       |
| `npx prettier --check "src/**/*.{ts,vue,css,scss}"` | 0      | All matched files use Prettier code style!                   |
| `npm run build`                                     | 0      | ✓ built in 8.74s；`dist/assets/index-FcUwoBc9.css` 403,722 B |

## 18. N1 复核：不成立，我错了

**结论：N1 的「EP 用高特异性顶掉我们的禁用底色」不成立。** 我 t13 的推理有两处错误，被捕方用真实渲染证伪：

1. **EP 的 `html.dark .el-button` 只声明了文字色。** 复跑 `grep -n "el-button" node_modules/element-plus/theme-chalk/dark/css-vars.css`，该文件（2,946 B，单行压缩）里 el-button 段原文只有 `html.dark .el-button{--el-button-disabled-text-color:#ffffff80}`，**没有** `--el-button-disabled-bg-color` / `--el-button-disabled-border-color`，也没有 `--el-fill-color-light` 在按钮段里的改写。所以「EP 顶掉禁用底色」这一步从根上不存在——我 t13 把「EP 声明了 fill-color-light」与「EP 在按钮上用了它」混为一谈。
2. **禁用底色由变体类提供，且一直生效。** 自定义属性在声明元素上解析：`--el-button-disabled-bg-color` 由 `.el-button--primary`（0,1,0）等变体类给出（我们在 `element-theme.css` §7.1 的 732/743/754/768 行声明），EP 的 `.el-button.is-disabled{background-color:var(--el-button-disabled-bg-color)}` 只是消费者。堆叠顺序上我们的 `html.dark .el-button*` 组（dist 偏移 391,939）在 EP 的 `html.dark .el-button`（偏移 365,631）之后，文字色这条确实是我们赢。

**真实渲染实测（本轮自己跑，静态伺服的 dist 产物，`http://127.0.0.1:4199`）：**

在真实页面上临时合成 7 个 `.el-button.is-disabled`（属性 + 类双触发，与 EP 运行时一致）：

| 变体                   | class                   | 计算 bg         | 计算 color            | `--el-button-disabled-bg-color` | WCAG     |
| ---------------------- | ----------------------- | --------------- | --------------------- | ------------------------------- | -------- |
| 默认                   | `el-button is-disabled` | rgb(58, 58, 60) | rgba(255,255,255,0.6) | #3a3a3c                         | **5.25** |
| 主色                   | `el-button--primary`    | rgb(25, 47, 70) | rgba(255,255,255,0.6) | #192f46                         | **5.93** |
| 成功                   | `el-button--success`    | rgb(32, 61, 40) | rgba(255,255,255,0.6) | #203d28                         | **5.41** |
| 警告                   | `el-button--warning`    | rgb(69, 52, 26) | rgba(255,255,255,0.6) | #45341a                         | **5.41** |
| 危险                   | `el-button--danger`     | rgb(69, 35, 35) | rgba(255,255,255,0.6) | #452323                         | **5.96** |
| 信息                   | `el-button--info`       | rgb(58, 58, 60) | rgba(255,255,255,0.6) | #3a3a3c                         | **5.25** |
| 主色 + `disabled` 属性 | `el-button--primary`    | rgb(25, 47, 70) | rgba(255,255,255,0.6) | #192f46                         | 5.93     |

真实页面上的两处：`/attendance`「签退」= `rgba(255,255,255,0.6)` on `rgb(58,58,60)`，class `el-button el-button--small is-disabled today__btn`，5.25:1；`/schedule`「已在本月」同色同底，5.25:1。**与捕方给的数一致（误差 ≤ 0.01，属舍入）。** 我 t13 看到的「亮蓝底 + 深墨字」是探针缺 `is-disabled` 类时命中的 EP 兜底规则，不是产品态。

## 19. N2 复核：已订正，数字与实测一致

- `src/styles/element-theme.css` §7.1b 注释（793/797/801/805/810/814 行）现在是 `#3a3a3c 4.92 · #192f46 5.92 · #203d28 5.17 · #45341a 5.17 · #452323 6.00`，§7.1（675/679/713/714/730/731 行）同步改到 `--color-fg-disabled-strong`。
- 数字自洽：捕方的 4.92/5.17 是把 0.60 白**两遍**叠进底色（一次作为「底上的白色覆盖」，一次作为文字 alpha 合成）得到的，比单遍合成（我上一轮给的 5.25/5.41）**略低**，属保守口径；我本轮的浏览器实测与单遍合成完全吻合（5.25/5.93/5.41/5.41/5.96），两种口径都过 AA，注释用保守值无误。
- 我 t13 报的「5.42/4.89/5.80/6.72 是公式写反」(N2) 已订正；复算确认捕方新数是笔误订正后的正确值（不是舍入）。

## 20. H6 / H7 / M7 / M8 终判

**H6（禁用按钮对比度）— 闭合。** 所有变体实测 5.25–5.96，全过 AA；四页对比度扫描 8 组（overview/schedule/attendance/procurement × 1440/390）**0 失败**。

**H7（禁用件承载信息）— 闭合。** `/attendance`「签到」可点、「签退」互斥禁用并有提示文案；`/schedule`「上个月 / 已在本月 / 下个月」状态可见；文案与 aria 已补。禁用文字的对比度不再是「依赖不适用豁免」，而是实测达标。

**M7（月历空 lane）— 闭合。** `/schedule` 1440：`.month__lane` 共 **14** 个、**空 lane 0**；42 个 `.month__cell` 高度只剩 **86 / 76** 两档（不再是全体 110）。`v-if` 剪空已生效，跨周训练条的 lane 对齐正常。

**M8（亮点卡空白）— 闭合（按「无裁切、无错位」口径）；另留 1 条低危观感项。** 本轮实测：

| 宽度 | 卡高 | 卡内内容顶/底留白 | `.hours__stats` 与 `.days` 的 y 差 | 六卡 scrollHeight/clientHeight |
| ---- | ---- | ----------------- | ---------------------------------- | ------------------------------ |
| 1440 | 268  | 119 / 119         | 0（两者同 y=248 并排）             | 266/266 全部相等               |
| 1280 | 268  | 119 / 119         | 0                                  | 266/266 全部相等               |
| 1024 | 262  | 119 / 119         | 0                                  | 全部相等                       |
| 768  | 327  | 119 / 119         | +12（上下排）                      | 全部相等                       |
| 375  | 319  | 115 / 115         | +12（上下排）                      | 全部相等                       |

上一轮我量的「`.hours__stat` 底部 y=320 vs `.days` 顶部 y=248」是把**包含进度条的整行容器**与**只含小条的那一段**放在一起比，不是错位；两者实际并排在同一 y。

**低危遗留（不阻断，记入 §21）：** `.hours` 的正文容器在大宽度下仍有底部余量 —— 1440/1024 卡内内容区 144/138px 高，`.hours__stats` 72/66px，顶部 16px 后底部还剩 **56px**；768/375 剩 **142px**。这是栅格行长把最小的卡拉高导致的，属留白而非裁切，不影响可读性。

## 21. 本轮回归（顺手复测，全部通过）

- 横向滚动：overview/schedule/attendance/procurement × 1440/1280/1024/768/390 —— `documentElement.scrollWidth === clientWidth`，全部 false。
- 布局持久化：`重置布局 → 确认重置` 清空 store 回默认；聚焦「本周工时」手柄按 `Alt+↓` → store 写入 `{"version":2,"order":["todo","hours",…],"hidden":[]}`、DOM 同步、焦点回到手柄、aria-live 播报「本周工时 移到第 2 个，共 6 个」；预置 store 后 `Page.reload` → DOM 顺序按存档还原。
- 分段控件：`.seg__item.is-active` + `aria-checked=true`（本周）/ `false`（今天），选中态靠底色与文字明度差，不靠描边。
- reduced-motion：`matchMedia` 命中、`--duration-base` = 1ms、卡片 `transition-duration: 0.001s`，过渡属性只有 `background-color, border-color, outline-color`。
- 常规动效：200ms `cubic-bezier(0.25, 0.1, 0.25, 1)`，仅改颜色。

## 22. 可接受的低危遗留（不阻断交付）

1. **`.hours` 卡底部余量**（见 §20 末）：大宽度 56px、窄屏 142px。建议后续给 `.hours__stats` 加 `margin-top:auto` 或在大宽度把 `.days` 条高抬一档；改后按 §20 表复测即可。
2. **`is-text` / `is-link` 变体的禁用字**仍压在页面底色上（无禁用底），目前产品里没有这种禁用件；若将来引入，需单独核对比度。

其余此前登记为「captain 已裁决保留」的项（`--foray-text-danger` 大底上的 4.47 边缘档、EP 整包引入 1.115 MB）维持原判，不算缺陷。

# 第四轮小范围复核（t15：首页亮点卡柱区重构）

> 范围：captain 直改 `src/views/overview/OverviewView.vue` 一个文件（柱高基准、柱槽定高、柱色、类名改名、空周参照线、窄屏 min-height）。本轮只复核这 6 条 + 四项问答，不扩大到其它页面。

## 23. 结论

**needs_revision。1 条阻断（阻断点在 768/375，桌面 1440/1280/1024 不受影响）。**

改动方向对：柱高基准换了之后柱子终于有了「数据感」，1440 下柱区不再是空的。但第 2 条把柱槽改成定高 + 日期行绝对定位后，**窄屏（≤1023）把 `.days` 的 height 从 40 改成 32，却没改这块柱槽的「盒高」，柱槽仍是 40**，于是柱子底部沉到日期行下面 8px，被日期行盖住。

## 24. 闸门（本轮自己跑，18:25）

| 命令                                                | 退出码                |
| --------------------------------------------------- | --------------------- |
| `npm run build`                                     | 0（✓ built in 8.62s） |
| `npx vue-tsc --noEmit`                              | 0                     |
| `npx eslint . --max-warnings 0`                     | 0                     |
| `npx prettier --check "src/**/*.{ts,vue,css,scss}"` | 0                     |

## 25. 阻断项

### R1（blocker）窄屏柱子被日期行盖住 8px —— `OverviewView.vue:1213`

`:1213` 的 `.days, .days__bar-wrap { height: 32px }` 只改了 `.days` **这个 grid 容器**的高度，没有改它的**行高**：`.days` 自带 `grid-template-columns: repeat(7, 1fr)` 但没写 `grid-template-rows`，唯一的隐式行被拉伸到容器高（32px）；而每列里的 `.days__bar-wrap` 虽然被同一段规则压到 32px，它后面还有 `:1413` 的 `.days__bar-wrap { height: 40px; flex: none }` —— 两条同特异性（0,1,0），后者在文件里更靠后，**赢**。因此窄屏下：

- `.days` 盒高 32、行高 32、子项（`.days__item`）高 32；
- 但 `.days__bar-wrap` 是 40px 且 `flex: none`，在 `.days__item`（`justify-content:flex-end`）里从 -8 开始、底边停在 32，即**向下溢出 8px**；
- `.days:1143` 的 `margin-bottom:16.8px` 让整个 40px 高的柱槽相对日期行上移 16.8px 后……实际实测：`.days__bar-wrap` 底 = 362（768）/433（375），日期行顶 = 354/425 —— **柱底与日期行重叠 8px**，且 `.days` 自身 `scrollHeight 40 > clientHeight 32`（可滚 8px，`overflow:visible` 时不可见，但在任何 32px 的可滚祖先里就会把柱子顶起来）。

实测（本轮，`http://127.0.0.1:4199/overview`，真实 dist）：

| 宽度               | `.days__bar-wrap` 底 | 日期行顶 | 重叠       |
| ------------------ | -------------------- | -------- | ---------- |
| 1440 / 1280 / 1024 | 288                  | 288      | 0 ✅       |
| 768                | 362                  | 354      | **8px** ❌ |
| 375                | 433                  | 425      | **8px** ❌ |

截图佐证：375 宽下「三 四 五 六 日」几天的柱子只剩顶部一小截露在日期行之上，灰白小方块被「三」「四」的字压住；1440 正常。

**具体要求（任选其一，不能两条都做否则会互相抵消）：**

1. 删掉 `:1213–1215` 的 `.days__bar-wrap` 覆盖，让窄屏柱槽（`.days` 与 `.days__bar-wrap`）统一为 32px，并**同时**把 `.days` 的 `grid-template-rows: 32px` 显式写出来（否则子项拉伸/溢出规则仍可能变）；或
2. 保留 40px 柱槽，把 `:1213` 里的 `height:32px` 去掉（窄屏柱槽也用 40px，`.hours__week` 的 `min-height:72px` 足够容纳 40 + 16.8 + 一行提示）。

改完按上表重测：`.days__bar-wrap` 的 bottom 必须 ≤ 日期行 top，且 `.days` 的 `scrollHeight === clientHeight`。

## 26. 其余 5 条与四项问答

### (a) 柱高基准 —— 我的判断：语义确实变了，但**不需要补图例/文案**，只需要一处兜底（低危）

- `maxDayMinutes = max(本周最忙一天, 日门槛/2, 60min)`（`:470–473`）。在本周真实数据（[330, 240, 0, 188, 0, 0, 0] 分钟）下：基准 330 → 柱高 `[40, 29.1, 0, 22.8, 0, 0, 0]`，最多的一天正好满格，其余按比例可读。
- 它**不再表示「离 6h 还差多少」**，而是「相对本周最忙一天的占比」。我认为不需要补文案，理由：柱区只有一个 `aria-label="图例：本周每日工时"`（`:698`），没有刻度标签，也没有人从一根没有坐标轴的柱子读出绝对小时数；三个数字格（已记录 / 门槛 / 今日）已经用绝对值承载了阈值语义。加图例反而会引入第二条解释链。
- 唯一需要兜底的边缘：`maxDayMinutes` 的第三项 `60` 是硬编码的分钟数，不是 token，也不跟 `requiredMinutes` 走。若某周期门槛改成 24h（`requiredMinutes/5/2 = 144`），基准仍会被 60 兜住——这没问题；但若将来把日门槛调到 < 2h，60 这个魔数会让「半天门槛」失效。建议把 `60` 换成 `var(--density-row-height)` 之类的表述不适用，**更简单的做法是加一行注释说明「60 = 一小时，保证 10 分钟这种极短打卡也有可见高度」**，不改逻辑。
- 另有一个观感前提：柱区现在的高度基准是 `barPercent` 的百分比，而 `.days__bar` 是百分比高（相对 `.days__bar-wrap` 的 40/32px），所以「满格」= 40px 只在柱槽是 40 时成立——这正是 R1 要修的。

### (b) 类名改名 —— 无残留

`grep -rn "hours__track\|hours__bar\|hours__baseline" src/` 命中的全部是**新版**用法：`.hours__track`（`:693` 模板、`:1209`/`:1283` 样式）、`.hours__bar`（`:762` 模板、`:1381` 样式）、`.hours__baseline`（`:694` 模板、`:1218`/`:1293`/`:1297` 样式）。没有旧类名残留在任何 `.vue/.ts/.css/.scss` 里，`.hours__bar` → `.hours__fill` 的关系也没被改名破坏（`:1386`）。

### (c) 窄屏 375/768 —— 见 R1：有裁切风险（日期行压柱子 8px）

除此之外窄屏本身没有新增裁切：375 亮点卡 `scrollHeight 317 === clientHeight 317`、768 为 `325 === 325`；两档均无横向滚动（`documentElement.scrollWidth === clientWidth`）。`.hours__week` 的 `min-height:72px`（`:1200`）确实把「1 天有打卡异常 去补卡」这一行单独兜住了。

### (d) M8 判据 —— 未破坏

- `.hours__stats` 与 `.days__track` 的 y：1440/1280/1024 = **0**（248 = 248），768/375 = 上下排（差 57，刻意）。
- 脚注 → 进度条 gap：1440/1280/1024/768/375 全部 **12px**。
- 六卡 `scrollHeight === clientHeight`：1440/1280/1024/768/375 全部相等，无裁切。
- 进度条 `.hours__bar` 仍在卡内（`right ≤ card.right`），改名后属性选择器没有把柱区套成 4px 高 + `overflow:hidden`（柱槽实测 40/57px，非 4px）。

## 27. 可接受的低危遗留

1. `maxDayMinutes` 里的 `60` 分钟硬编码（`:472`）：建议补一行注释说明取值理由，不必改逻辑。
2. 1440 下 `.hours` 卡底部余量（t14 §20 已登记）依旧存在，本轮未要求处理。

# 第五轮终审结案（t16）

> 范围：R1/R2 修复后的最小复核。只复测 R1 验收判据、确认 R2 注释、给最终结论。

## 28. 最终判定

| 项           | 结论                                     |
| ------------ | ---------------------------------------- |
| **最终判定** | **pass**                                 |
| 遗留低危项   | **2 条**（均不阻断交付，见 §31）         |
| 验收到第几轮 | **第五轮**（t9 / t11 / t13 / t15 / t16） |
| 阻断项       | 0                                        |

## 29. R1 修复确认（本轮自己复测，18:28，全新构建 dist）

| 宽度 | `.days__bar-wrap` 底 | 日期行顶 | 重叠                | `.days` scrollHeight / clientHeight |
| ---- | -------------------- | -------- | ------------------- | ----------------------------------- |
| 1440 | 288                  | 288      | **0** ✅            | 40 / 40 ✅                          |
| 1280 | 288                  | 288      | **0** ✅            | 40 / 40 ✅                          |
| 1024 | 288                  | 288      | **0** ✅            | 40 / 40 ✅                          |
| 768  | 362                  | 362      | **0** ✅（上轮 -8） | 40 / 40 ✅（上轮 40/32）            |
| 375  | 433                  | 433      | **0** ✅（上轮 -8） | 40 / 40 ✅（上轮 40/32）            |

七天逐柱与日期行顶的差在五档全部为 0（`[0,0,0,0,0,0,0]`）；柱高五档一致 `[40, 29.1, 0, 22.8, 0, 0, 0]`；`.hours__track` 内只剩 7 个 `.days__label` 文本节点，柱子不再被文字压住。375 截图目视确认：五根柱（含三根 0 高）与「一二三四五六日」之间是一条干净的缝。

改法符合方案②：`:1213–1215` 的 `.days, .days__bar-wrap { height: 32px }` 已删，只留 `.hours__track { flex: none }`，并在其上方加了三行注释说明「wrap 40px 会溢出 32px 容器把柱子盖进日期行（t15 R1）」；`.days` / `.days__bar-wrap` 两处基础规则仍是 40px（`:1154` / `:1411`）。

## 30. R2 确认

`OverviewView.vue:472` 上一行已有注释「末尾的 60 = 一小时：只打过 10 分钟卡时，柱子也还有 ≥2px，不至于读成 0」。逻辑未动（仍为 `Math.max(busiest, requiredMinutes.value / 5 / 2, 60)`）。**R2 关闭。**

## 31. 遗留低危项（2 条，不阻断交付）

1. **亮点卡底部余量**：1440/1280/1024 下 `.hours` 正文区高 144/138px、`.hours__stats` 高 72/66px，底部剩余 56px 空白；768/375 剩余 142px。属栅格行高把最小卡拉高的留白，不是裁切（`scrollHeight === clientHeight`）。后续可给 `.hours__stats` 加 `margin-top:auto` 或在 ≥1280 抬高 `.days` 柱槽吃掉。登记自 t14 §22。
2. **`is-text` / `is-link` 变体的禁用字**：这两个变体没有禁用底色，禁用字直接压在页面底色上。当前产品里没有任何一处使用，属「引入时再核」的守卫项。登记自 t14 §22。

（t14 已裁决保留的两项 —— `--foray-text-danger` 在 raised 底上的 4.47 边缘档、EP 整包引入 1.115 MB —— 维持原判，不计入遗留。）

## 32. 本轮闸门

| 命令                                                | 退出码 | 备注                                       |
| --------------------------------------------------- | ------ | ------------------------------------------ |
| `npm run build`                                     | 0      | ✓ built in 8.58s                           |
| `npx vue-tsc --noEmit`                              | 0      | —                                          |
| `npx eslint . --max-warnings 0`                     | 0      | —                                          |
| `npx prettier --check "src/**/*.{ts,vue,css,scss}"` | 0      | All matched files use Prettier code style! |

回归：五档（1440/1280/1024/768/375）无横向滚动；六卡 `scrollHeight === clientHeight` 全部相等；`.hours__stats` 与柱区 y 差在 1440/1280/1024 为 0、768/375 为上排差 -57（刻意）；脚注→进度条 gap 五档全部 12px。t12/t14 的 M8 判据保持成立。

## 33. 可直接写进交付报告的一句话结论

> 前端交付经五轮独立验收（t9 / t11 / t13 / t15 / t16），最终判定 **pass**：设计合同逐条对齐、构建与静态检查全绿、桌面与移动端无裁切无横向滚动、键盘焦点与 reduced-motion 达标、对比度无失败项，遗留 2 条不影响使用的低危观察项。
