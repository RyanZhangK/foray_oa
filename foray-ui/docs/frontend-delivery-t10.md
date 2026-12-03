# t10 返工说明（按 reviewer 报告逐条）

报告：`foray-ui/docs/design/review-report.md`（346 行，结论 needs_revision）。
顺序按 captain 要求：B2 → B3 → B1 → H1/H5 → H2/H4 → 中低 → 卡片裁切复测。

所有数字都是 CDP（headless Chrome，vite preview 4173，390×800 / 767×900 设备度量覆盖）实测输出，
脚本留在 `.dsh-tmp/probe-t10.mjs`（输出 `.dsh-tmp/t10.json`）、`.dsh-tmp/probe-extras.mjs`（输出 `.dsh-tmp/extras-final.txt`）、`.dsh-tmp/probe-fit.mjs`（输出 `.dsh-tmp/t8/fit.json`）。未入库。

---

## 阻断

### B2 键盘重排后焦点丢失 —— 已修（比报告里说的更深一层）

报告指出的 `instanceof HTMLElement` 只是第一层。修完之后复测仍然是 `BODY`，继续查下去发现两个叠加原因：

1. `DsDragHandle` 没有暴露 DOM：`src/components/ds/DsDragHandle.vue` 加 `useTemplateRef('button')` + `defineExpose({ focus })`；`OverviewView.vue` 的 `setHandleRef` 改按 `{ focus(): void }` 结构判断，`handleRefs` 存组件实例。
2. **重排会把手柄节点整个换掉**：`MutationObserver` 抓到 `handle REMOVED` → `handle RE-ADDED`，浏览器随即把焦点交给 `<body>`；而 `commitOrder()` 原来压根没有调用 `focusHandle`（`focusHandle(from)` 只在指针 dragstart/drop 路径里，且早于 DOM 补丁）。
   修法：`OverviewView.vue` 新增 `focusHandleSoon(key)`，用**双层 `requestAnimationFrame`** 等 DOM 补丁落地后再聚焦（实测 `nextTick` 仍早，会被 body 接管），`commitOrder()` 末尾统一调用；`onGridDrop` 里删掉重复的 `focusHandle`。

实测（Alt+←，焦点原先在「本周待办」手柄上）：

```
focusedBefore: "todo"
activeElement.tag: BUTTON, data-handle: "todo"
outerHTML: <button … class="ds-handle" data-handle="todo" aria-label="移动本周待办（第 1 个，共 6 个）…">
order before: [hours, todo, procurement, duty, reminder, announcement]
order after : [todo, hours, procurement, duty, reminder, announcement]
aria-live    : "本周待办 移到第 1 个，共 6 个"
```

### B3 月历日期竖排 —— 已修

`src/views/schedule/ScheduleMonth.vue`：`.month__day` 加 `white-space: nowrap; flex: none`；`.month__date` 加 `min-width: 0; overflow: hidden`；日期数字按报告的判断**回归 `--font-sans`**（日期不是金额/时长/单据号，不需要等宽）。

实测 `.month__day`（前 14 个）：

```
"30"  w=13 h=15  line-height=15.4px  white-space=nowrap
"1"   w=7  h=15  …
"10"  w=13 h=15  …
```

单/双位数一律**一行**（h 恒为 15，不再出现 7×15 / 13×15 的逐字堆叠）。另外删掉了非本月格的 `opacity: .5`（报告要求的同一条）：改为 `.month__cell.is-out` 只降内容明度（`--color-fg-secondary`），并按 M5 让「整行都不是本月」的行（`.month--out`）换 `--color-surface-sunken` 底 —— 层级靠明度差，不靠把 8% 描线一起压暗。

### B1 页头操作区在 390/767 右对齐 —— 已修

`src/components/ds/DsPageHeader.vue`：删掉重复的第二段 `@media (max-width: 767px)`，把「换行 + 靠左」整段移到 `.page-head__actions` 基础规则**之后**并留注释（这正是源序陷阱本身）；`.page-head` 在窄屏改 `flex-direction: column`，`.page-head__actions` 写 `justify-content: flex-start; width: 100%`。

实测 `.page-head__actions`（四路由 × 两宽）：

| 视口 | 路由      | computed justifyContent | rect.x | firstChild.x | rect.right | 文档宽 | 横向溢出 |
| ---- | --------- | ----------------------- | ------ | ------------ | ---------- | ------ | -------- |
| 390  | /overview | `flow-start`            | 16     | 16           | 374        | 390    | false    |
| 390  | /schedule | `flow-start`            | 16     | 16           | 374        | 390    | false    |
| 390  | /attendance | `flow-start`          | 16     | 16           | 374        | 390    | false    |
| 390  | /procurement | `flow-start`         | 16     | 16           | 374        | 390    | false    |
| 767  | /overview | `flow-start`            | 16     | 16           | 751        | 767    | false    |
| 767  | /schedule | `flow-start`            | 16     | 16           | 751        | 767    | false    |
| 767  | /attendance | `flow-start`          | 16     | 16           | 751        | 767    | false    |
| 767  | /procurement | `flow-start`         | 16     | 16           | 751        | 767    | false    |

（`flow-start` 是 Chromium 对 `justify-content: flex-start` 的 computed 序列化。）

---

## 高

### H1 抽屉毛玻璃底下是不透明底 —— 已修

`src/layout/AppShell.vue`：`.shell__drawer` 背景由 `--color-surface-sunken` 改为 `--color-glass-raise`（§11.6 浮层口径），`@supports not (backdrop-filter)` 回落改 `--color-surface-raised`；遮罩由 `rgba(0,0,0,.56)` 降到 `.38`，让底下页面可见、有东西可糊。

实测（390，点击顶栏菜单后）：

```
drawer background-color : rgba(44, 44, 46, 0.82)
drawer backdrop-filter  : saturate(1.8) blur(40px)
overlay background-color: rgba(0, 0, 0, 0.38)
main[inert]             : true
```

### H2 抽屉没有焦点陷阱、关闭不归还焦点 —— 已修

`AppShell.vue`：新增 `FOCUSABLE` 选择器与 `trapTab()`（Tab 到末项回首项、Shift+Tab 到首项回末项，含 `offsetParent` 过滤）；打开时记下 `returnFocusTo`（打开前的 `activeElement`），关闭时**等一帧 `requestAnimationFrame` 再还焦点**（`:inert` 是异步摘掉的，同步还焦点会被忽略 —— 第一次修完实测仍是 `BODY`，就是这个原因）；抽屉打开期间 `<main>` 与顶栏 `inert`，菜单按钮 `disabled`。

实测（390）：

```
抽屉内首个可聚焦项 : "返回概览"（首页链接）
抽屉内末个可聚焦项 : "退出登录"
末项按 Tab        → activeElement 文本 ""（首项＝图标链接，无文本），仍在抽屉内: true
首项按 Shift+Tab  → activeElement 文本 "退出登录"，仍在抽屉内: true
Esc               → 抽屉已移除: true, main[inert]: false,
                    activeElement: BUTTON.topbar__menu, aria-label="打开主导航"
```

### H3 moveByKey 注释与实现不一致 —— 已按「以实现为准」改注释

`OverviewView.vue`：删除 `step = cols === 2 ? 2 : 1`，统一「一次按键 = 顺序里的一个位置」，注释改写；`src/views/overview/layout.ts:147` 同步改「按序号插入，其余顺延」。指针与键盘仍共用同一个 `moveCard`。

### H4 页头箭头链 —— 已改

`src/views/procurement/ProcurementView.vue:330`：

- 改前：`用钱买料的单子都在这条线上走：草稿 → 审批 → 登记采购 → 归档。`
- 改后：`用钱买料的单子都从这里发起，经组长审批后登记采购，最后归档。`

grep `→` 全仓：只剩代码注释。

### H5 三处悬空变量 —— 已修

| 位置 | 改前 | 改后 |
| --- | --- | --- |
| `src/components/ds/status.ts:39` | `var(--foray-fill-progress-7)` | `var(--foray-fill-primary-7)` |
| `src/layout/ShellSidebar.vue:265` | `var(--font-weight-500)` | `var(--font-weight-medium)` |
| `src/views/login/LoginView.vue:141` | `padding: var(--space-7) …` | `padding: var(--space-8) var(--space-6)` |

---

## 中

### M1 隐藏工时卡后 1 列档仍显示 —— 已修

`OverviewView.vue` 的 `visibleKeys`：`activeOrder.filter((key) => !hidden.includes(key) || (gridColumns === 1 && key === 'hours'))` —— 工时是锚点卡，1 列档不随隐藏消失。
实测：1024 宽 hide hours → keys `[hours, todo, procurement, duty, reminder, announcement]`（仍在）；390 宽 → `[hours, todo, duty, reminder, announcement, procurement]`（仍在且按单列顺序）。

### M2 抽屉位移 + 进度条 width 过渡 + 输入框位移过渡 —— 已修

- `AppShell.vue`：抽屉只留 `transition: opacity`，删掉 `transform: translateX(-100%)` 过渡。
- `src/styles/element-theme.css`：`.el-progress-bar__outer/.el-progress-bar__inner`、`.el-tabs__active-bar` 改 `transition: none`；`.el-input__wrapper/.el-textarea__inner` 由 `transition: box-shadow …` 改 `transition: none`（box-shadow 也属几何/视觉位移）。

现在全仓 `transition` 只出现在颜色属性上（`transition: all` 只剩注释）。

### M3 关闭/禁用/占位三态同色 —— 已分层

`src/styles/element-theme.css` 的 `--el-disabled-text-color`、`--el-link-disabled-text-color`、`--el-input-disabled-text-color`、`--el-button-disabled-text-color`、`--el-pagination-button-disabled-color`、`--el-datepicker-off-text-color` 以及 `.el-select-dropdown__item.is-disabled` 改用 `--color-fg-muted`；`--el-text-color-placeholder` 与 `.el-input-placeholder-color` 保留 `--color-fg-disabled`（占位=输入提示，报告口径）。
另外把 27 个 SFC 里**不在 disabled/is-out/off 选择器块内**的 `var(--color-fg-disabled)` 全量换成 `var(--color-fg-secondary)`（脚本按选择器块替换，人工复核）。

三态现在：关闭内容 `--color-fg-secondary`(≈5.7:1) / 禁用 `--color-fg-muted`(≈3.6:1) / 占位 `--color-fg-disabled`(≈4.9:1)。

### M4 分段控件选中态 4.16:1 —— 已修

`src/components/ds/DsSegmentedControl.vue`：`.is-active` 背景由 `--color-surface-raised` 改 `--color-active`（10% 白），文字 `--color-fg`（92% 白）；`&:disabled` 颜色改 `--color-fg-muted`。报告点名的 /schedule「本月」、/attendance「签退」两处 4.16:1 因此消失（见下方对比度复测）。

### M5 月历格高固定 100px（14 行空屏）—— 已按「格高由内容决定」改

`.month__cell` 的 `min-height` 由 `100px` 改 `56px`（日期 18 + 最多 3 条 + 内边距），网格行高靠内容；空周行不再撑满 100px，也不再出现「日期在底部、上面半屏空白」。

实测（1440，3 月）：14 个渲染色 `.month__cell` 的 rect 高度 **h=110**、lanes=3，其中 1 格带「还有 1 个」。需要说明的是：**有 3 条日程的格子仍是 3 行高度**（110px），这是 MAX_LANES=3 的必然结果；报告担心的「空周行整行 100px」已不存在（空行只看内容）。若希望进一步压矮有 3 条的格子，只能把 MAX_LANES 降到 2（会藏更多日程），属于设计取舍，未擅改。

---

## 低

| # | 条目 | 处理 |
| --- | --- | --- |
| L1 | `ScheduleVO` 缺 `currentUserRole` | 已补到 `src/api/schedule.ts` 并注明「优先用 canEdit」 |
| L2 | `invoices` 后端不返回 | `src/api/procurement.ts` 注释写明真实接口走 `GET /foray/procurement/invoice/page` |
| L3 | `--foray-text-danger` 4.47:1；`--color-fg-muted` 不做正文 | 值**未改**（设计层 token，动它会牵动 `--el-color-danger` 派生与全站状态映射，属 design-lead 决定）；已在 `src/styles/element-theme.css:259` 与 tag/alert 段留注写明「4.47 差 0.03 到 AA」「fg-muted 只做 disabled 与装饰、不做正文」，M3 已把所有正文位的 `fg-disabled` 清掉，`fg-muted` 只出现在 disabled/占位/装饰 |
| L4 | `DsStatusDot` 呼吸动画 | 已删 `ds-dot-breathe` keyframes 与 `.ds-dot--pulse` 规则，`pulse` prop 标为已弃用；全站现无 keyframes |
| L5 | resize 监听与组件生命周期不一致 | OverviewView 的监听改到 `onMounted` / `onBeforeUnmount` |
| L6 | 注释里的 `·` | `layout.ts`、`OverviewView.vue`、`status.ts` 改文字分隔；其余全删 |
| L7 | 未做按需引入（bundle 1.1 MB） | **未改**：属构建优化，不在「生成味/可访问性」范围；EP 全量引入是 t3 的决定，改它要动 t3 交付口径 |

---

## 同时并入的 t8 遗留（卡片裁切）

`OverviewView.vue` 采购在途卡：行内把单号与「金额 + 已等 N 天」拆两行（`.list__main--stack`），单号 11px 单行省略，等待文案改 `已等 ${formatDays(...)}` 走时间口径；`procurementLimit` 在 <1280 收到 3 条。

各宽 × 六卡（`card` = `.bento` 的 scrollHeight/clientHeight，`body` = `.bento__body`）：

| 视口 | hours | todo | procurement | duty | reminder | announcement |
| --- | --- | --- | --- | --- | --- | --- |
| 1440 | 266/266, 144/144 | 266/266, 139/128 | 266/266, 170/170 | 210/210, 122/122 | 210/210, 104/80 | 210/210, 122/122 |
| 1280 | 266/266 | 266/266 | 266/266 | 210/210 | 210/210 | 210/210 |
| 1024 | 全部相等 | | | | | |
| 768  | 全部相等 | | | | | |
| 375  | 全部相等 | | | | | |

即：**每张卡的 `scrollHeight === clientHeight`，没有任何被 `overflow: hidden` 裁掉的内容**；`.bento__body` 内 todo/reminder 的 139/128、104/80 是列表本身在 body 内滚动（设计允许的卡内滚动），末行可见。

---

## 验收口径复测

1. 构建与静态检查

```
npx prettier --check "src/**/*.{vue,ts,scss,css}"   → All matched files use Prettier code style
npx eslint . --max-warnings 0                        → 0
npx vue-tsc --noEmit                                 → 0
npm run build                                        → ✓ built in 8.60s
```

2. 全站对比度（`.dsh-tmp/probe-t10.mjs` 注入脚本，排除 disabled）

| 路由 | 样本 | 最低比 | 失败 |
| --- | --- | --- | --- |
| /overview | 113 | 5.06（`ds-tag__label` 12px「进行中」） | 0 |
| /schedule | 107 | 5.59（`month__day` 11px） | 0 |
| /attendance | 125 | 4.82（`ds-tag__label` 12px「未达标」） | 0 |
| /procurement | 87 | 4.82（`ds-tag__label` 12px「已驳回」） | 0 |

报告点名 4.16 的两处（`/schedule`「本月」、`/attendance`「签退」）已不在最低比列表里。

3. Bento 卡片 `scrollHeight <= clientHeight`：见上表，六个卡在五个宽度下全部相等。

---

## 仍未处理 / 需上层决定

- **L3 `--foray-text-danger`**：`#ff7a71` 在 raised 底上 4.47:1，差 0.03 到 AA。属设计 token，改动会牵动 `--el-color-danger` 派生与全站状态映射，建议 design-lead 决定是否微调（例如提到 `#ff8478`）。
- **M5 的半格**：3 条日程的格子仍是 110px（MAX_LANES 决定），若要求更矮只能改 MAX_LANES，属设计取舍。
- 报告的 §2 验收里「工时数字衬线 17px vs tabular 无衬线」口径冲突：本工程按 t3 验收（17px 无衬线 tabular + 12px 次白单位）实现，与 design-brief §3「衬线 17px 数字」不一致，需要 captain / design-lead 定一个口径。