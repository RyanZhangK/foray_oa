# t4 交付说明：首页 Bento 可拖拽总览 + 布局持久化

范围：`/overview` 首页。设计依据是 design-brief §12（Bento 栅格规格，§12.1–§12.8）。
构建命令：`npm run build`（= `vue-tsc --noEmit && vite build`），通过。

## 1. 做了什么

| 要求（t4 合同 / §12）                                              | 落地                                                                                                                                         |
| ------------------------------------------------------------------ | -------------------------------------------------------------------------------------------------------------------------------------------- |
| Bento 拼版：本周剩余待办、工时进度、采购在途、今日值日、最近提醒等 | `src/views/overview/OverviewView.vue` 六张卡：工时（锚点）/ 本周待办 / 采购在途 / 今日值日 / 最近提醒 / 战队动态                             |
| 数据 mock 放 `src/mock/`                                           | `src/mock/index.ts`：日程、本周工时、值日、采购、公告全部相对「今天」生成，不会写死日期                                                      |
| 可拖拽重排，HTML5 DnD，不引重型库                                  | 手柄 `draggable` → `.bento-grid` 上事件委托（`@dragover/@drop`），落点按「放在哪张卡上」算序号                                               |
| 键盘：手柄聚焦后 Alt + 方向键移动                                  | `onHandleKeydown`：Alt+方向键挪一格并落位；Space/Enter 抓住 → 方向键逐格 → Enter 放下 / Esc 取消 / Tab 视同放下                              |
| 持久化 `foray.overview.layout`，带版本号与未知 id 容错             | `src/views/overview/layout.ts`：`{ version: 2, order, hidden }`；`sanitizeLayout` 丢未知/重复 id、补缺失卡片、强制工时卡可见；坏 JSON 回默认 |
| 「重置布局」入口且确认后执行                                       | 页头「布局」→ 面板里两段式按钮（点一次变「确认重置？」，10 秒内再点才执行）                                                                  |
| 隐藏/显示卡片也持久化                                              | 面板 6 个勾选项（工时锁定不可隐藏）；每张卡右上「⋯」可单独隐藏                                                                               |
| 栅格 ≥1280 4 列 / 768–1279 2 列 / <768 1 列，可跨列                | 断点常量 `BP_WIDE = 1280`、`BP_MID = 768` → `gridColumns` → `gridStyle` / `cellSpan` / `cellRows`                                            |
| 拖拽视觉只改颜色/可见 outline，禁止缩放位移动画                    | `.is-dragging` 换 `--color-surface-raised`；`.is-drop-target` 再加 1px 虚线 outline；无 transform/阴影/过渡位移                              |
| 唯一亮点：首屏顶部衬线大字概览 + 系统色状态                        | 工时卡 `#head` 插槽放 `DsStatBlock`：「第 49 周，还剩 3 天补齐 3.5h」，数字 mono 17px tabular，状态点 + 「还差 3.5h」用系统色                |

## 2. §12 三处冲突的处置（captain 来函）

**(a) 断点单源。** `design-tokens.css` 新增 `--layout-bento-columns-wide/-mid`、`--layout-bento-breakpoint-wide: 1280px`、`--layout-bento-breakpoint-mid: 768px`；
`--layout-bento-compact-breakpoint: 1024px` 保留但注释改写为「只服务日程页周视图」，不再是 Bento 断点。
`ScheduleView.vue` / `AttendanceView.vue` 里的 `@media (max-width: 1023px)` 已改成 `(max-width: 1279px)`，
全项目只剩一套断点（1280 / 768）。

**(b) 单列顺序。** `layout.ts` 新增 `STACKED_ORDER = ['hours','todo','duty','reminder','announcement','procurement']`，
与桌面 `order` 完全分开；`<768px` 按它渲染，且 `:draggable="!stacked"` 直接禁用拖拽（键盘也返回 false）。

**(c) 键盘统一为「插入顺延」。** 指针掉落与 Alt+方向键都走 `moveCard` / `moveCardToIndex`（同一个插入函数，不再有「相邻交换」）；
抓住模式语义按 §12.6 补齐：Space/Enter 进入、Enter 放下、Esc 取消、Tab 视同放下、焦点按 key 落回同一张卡的手柄、
`aria-live="polite"` 播「移到第 N 个，共 M 个」（`.overview__live`，视觉隐藏）。

**精确格位**：工时 2×5、待办 1×5、采购在途 1×5、值日 1×4、提醒 1×4、动态 2×4 = 36 格铺满 4×9；
实测高度 268 / 212（= rowSpan×44 + (rowSpan−1)×12），与 §12.7 一致。卡内溢出走 `scrollBody`，不撑高卡片。
`min-height: 22px`（标题行墨迹高）按 captain 指示保留为唯一裸数值。

## 3. 过程中发现并修掉的两个深层问题

1. **scoped `@media` 在本项目构建组合里不生效。** 产物里 `@media (max-width: 1279px){ .bento-grid[data-v-…]{...} }` 语句完整存在，
   媒体条件命中，但浏览器计算值仍是 4 列（768px 下卡片全部塌在第一列互相压盖）。用注入式探针读出
   `GRID cols=229px 229px rows=44px align=start` 才定位。**处置**：栅格几何（列数、行高、间距、对齐、列跨度、行跨度）
   全部改由 JS 按断点计算后写内联样式（`gridStyle` / `gridColumnStyle` / `gridRowStyle`），不再依赖任何媒体查询。
   app.css（非 scoped）与 DsPageHeader 的 767px 查询仍可正常工作，问题只出在 scoped SFC。
2. **持久化键被加了两次前缀。** `OVERVIEW_LAYOUT_KEY` 曾写成 `'foray.overview.layout'`，`storage.ts` 又拼一次 `foray:`，
   实际写到 `foray:foray.overview.layout`，读始终是默认布局（"拖了、刷新又回去"）。现在只登记 `'overview.layout'`，
   完整键就是合同要求的 `foray:overview.layout`，已在探针里核对。

顺带：`DsDragHandle` 的键盘行为原先靠 4 个自定义 emit，实测在同一按钮上只有第一个 emit 能兑现（且 `drop` 与 HTML5 拖放同名会被当原生事件），
现改为「手柄只发一个 `grab` 提示音，其余键盘行为由页面在 `.bento-grid` 上捕获 `keydown`、按 `data-handle` 分派」，
行为集中在一个函数里，可被自动化覆盖。

## 4. 验证

| 项                                                  | 结果                                                                                  |
| --------------------------------------------------- | ------------------------------------------------------------------------------------- |
| `npx prettier --check "src/**/*.{ts,vue,css,scss}"` | 全部符合                                                                              |
| `npx eslint . --max-warnings 0`                     | 0 问题                                                                                |
| `npx vue-tsc --noEmit`                              | 通过                                                                                  |
| `npm run build`                                     | ✓ built，OverviewView chunk ≈19 kB                                                    |
| 1440 栅格                                           | 六卡 span5/5/5 + span4/4/4，565×268 / 277×268 / 277×268 / 277×212 / 277×212 / 565×212 |
| 1280 两列                                           | 工时 2 宽 + 待办/采购 单列，行宽 224×2，无横向溢出                                    |
| 768 两列                                            | 卡片依次排开（工时 460×237 → 待办/采购 → 值日/提醒 → 动态），行高 auto                |
| 375 单列                                            | 顺序 hours → todo → duty → reminder → announcement → procurement，无拖拽手柄可拖      |
| 存档读回                                            | 自定义布局（隐藏动态卡、待办排第一）刷新后还原                                        |
| 脏数据                                              | `version:1` + 未知 id + `hidden:['hours']` → 回默认布局，工时卡始终可见               |
| Alt+↓                                               | 写入 `foray:overview.layout`，手柄名变「（第 3 个，共 6 个）」，aria-live 播报正确    |
| 指针拖拽                                            | dragover 已被 preventDefault，drop 后顺序按插入顺延                                   |
| 抓住模式                                            | Space 后 aria-pressed=true，↑ 后顺序变化，Enter 放下并播报，Esc 回滚                  |

截图：`docs/screenshots-t4/01…06`（1440 / 1280 / 768 / 375 / 自定义布局 / 坏存档回落）。

## 5. 已知偏差与遗留

1. **工时卡头条的字体口径**：t1/t2 的设计说明写「17px 衬线数字是唯一亮点」，captain 在 t3 验收时又要求
   「数字本体 17px tabular 无衬线、单位 12px 次白」。本页按后者实现（数字 `--font-mono`、句子其余部分衬线 17px）。
   两处口径需要 captain / 设计在 t8 对齐，代码里改动只需 `DsStatBlock` 的 `.stat__num` 一行。
2. **抓住模式只在自动化里验过**（headless + 合成键盘事件 + 探针读 aria/live/localStorage）；
   真实浏览器里的手感（尤其是 Alt+方向键与系统窗口管理的冲突）建议人工再点一遍。
3. 「今天／本周」筛选是页面内的分段控件，不写进布局存档（它属于临时视图状态，不是布局）。
4. 采购在途取「已提交 / 审批中 / 已通过」三种状态，驳回与草稿不计入（在采购页里看）。
5. t8 遗留从本页提前修掉了两处：页头操作区在手机端换行靠左（「布局」不再贴屏幕右缘）、1440 下右栏裁切消失。
   「衬线 vs tabular」口径仍待对齐。
