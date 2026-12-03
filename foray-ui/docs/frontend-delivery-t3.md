# foray-ui 交付说明（t3：工程骨架 + 设计系统通用组件）

> 范围：本文件只覆盖 t3。token / 主题层见 `foray-ui/docs/design/`（t1、t2 交付）。

## 1. 怎么跑

```bash
cd foray-ui
npm run dev          # http://localhost:3000，/admin-api 代理到 http://localhost:48080
npm run build        # vue-tsc --noEmit && vite build（类型不过不产出）
npm run lint         # eslint . --max-warnings 0
npm run format       # prettier 写入
```

依赖全部 vendored 到 `foray-ui/node_modules`（143 个包 + axios），离线可构建。npm 缓存约定：
`npm install --cache /home/ryanz/Projects/foray_oa/.dsh-tmp/npmcache`。

**演示数据**：`src/mock/index.ts` 的 `USE_MOCK = true`。后端没起时，登录按钮走本地会话直接进概览；
三模块页面接口失败也会回落到 mock（页面不空）。接真后端时改 `USE_MOCK = false`。

## 2. 工程结构

```
foray-ui/
├─ index.html              首屏即暗色（<html class="dark" style=background:#1c1c1e> + head 内联脚本），lang=zh-CN
├─ vite.config.ts          @ → src；sass additionalData 注入 @/styles/tokens.scss；server.proxy /admin-api → :48080
├─ tsconfig.json(.node)    strict + Bundler + paths；vue-tsc --noEmit 为构建门禁
├─ eslint.config.js        flat config：js + tseslint + vue，no-explicit-any=error，格式化交给 prettier
├─ .prettierrc.json        semi=false, singleQuote, printWidth=110
├─ public/fonts/*.woff2    12 个 Noto Serif SC 子集（t1 产物，绝对路径 /fonts/… 引用）
└─ src/
   ├─ main.ts              样式顺序：element-plus → dark/css-vars → fonts → design-tokens → element-theme → app
   ├─ router/index.ts      login / overview / schedule / attendance / procurement / 404，守卫看 storage 里的 token
   ├─ stores/              user（登录态、权限、退休态）· app（侧栏折叠、移动端抽屉）
   ├─ api/                 request.ts（axios，baseURL=/admin-api，Bearer + tenant-id，401 统一回登录）+ auth/schedule/attendance/procurement
   ├─ utils/               storage（统一 foray: 前缀）· format（时间/金额/工时）· dom
   ├─ layout/              AppShell（240px 毛玻璃侧栏 + 移动端抽屉）· ShellSidebar · ShellTopbar
   ├─ components/ds/       设计系统 10 个组件 + status.ts 语义映射 + index.ts 桶
   ├─ views/               overview（Bento 首页）· schedule · attendance · procurement · login · error
   └─ mock/                与后端 VO 字段对齐的样例数据
```

## 3. 设计系统组件（`src/components/ds/`）

| 组件 | 作用 | 关键约束落点 |
| --- | --- | --- |
| `DsBentoCard` | Bento 格 | 不透明 `--color-surface`、12px 唯一大圆角、无黑投影；`colSpan`/`rowSpan`（44px 倍数）；`handle` 插槽放拖拽手柄；拖拽中只换底色 |
| `DsStatBlock` | 衬线大数字 + 门槛条 | **全站唯一 17px 衬线数字**（首页工时格）；数字不带色，颜色由状态词 + 门槛线表达 |
| `DsMetric` | 其它一切数值 | SF Mono 13px，不带上色（状态由旁边的 StatusTag 说） |
| `DsPageHeader` | 页头 | sentence case 衬线标题 + 一句话说明 + 操作区（`flex-wrap`，操作区永不被挤出）|
| `DsStatusDot` / `DsStatusTag` | 状态 | 系统色只表达状态；文字用卡片底上的安全替身 `--foray-text-*`；标签 `width:fit-content` 不会被 flex 挤到列外 |
| `DsDataGrid` | 表格封装 | el-table 外壳：36px 表头（11px 弱字）、44px 行、悬停 `--color-hover`、靠明度差不用深描边；`format` 支持 mono/amount/date/datetime/hours/status |
| `DsEmptyState` | 空态 | 一句话 + 一个具体动作（按钮名=结果名），样例抄 brief §4.1 |
| `DsSegmentedControl` | 细分段 | pill 底、选中 `surface-raised`、方向键/Home/End 漫游；不横向滚动 |
| `DsDragHandle` | 拖拽手柄 | 键盘：Enter 抓住 → 方向键 → Enter 放下 / Esc 放回 |

`status.ts` 把后端状态收敛成 `{ tone, label }`：`scheduleToneOf` / `weekToneOf`（含 80% 门槛注意力规则）/
`procurementToneOf` / `attendanceDayToneOf`。页面只消费 tone，不自己挑颜色。

**桶文件为什么用 `defineAsyncComponent`**：`status.ts` 与组件互相引用，`export { default as X } from './X.vue'`
的写法会让 vue-tsc 解析不到桶的导出，进而把模板里的所有绑定判定为"未使用"（我们踩过，见 §8）。

## 4. 外壳与首页

- 侧栏固定 240px（`--layout-sidebar-width`），毛玻璃（`--color-glass` + `--backdrop-glass`）；外壳底下铺了两团
  低透明度径向光晕，backdrop-filter 才有东西可糊。`@supports not` 回落为不透明。
- 菜单分两组（日常：概览/日程/考勤；行政：采购）；当前项 = `--color-surface-raised` 底 + 左侧 2px 系统蓝
  指示条（`--size-nav-indicator`）。<768px 侧栏变抽屉：遮罩、Esc 关闭、路由切换自动关、锁 body 滚动。
- 焦点：全站 `:focus-visible { outline: 2px solid var(--color-focus-ring); outline-offset: 2px }`（token 基础层），
  组件不覆盖、不 `outline:none`。
- 首页 Bento：12 栅格、gap 12；工时 6 / 值日 3 / 待审批 3 // 日程 8 / 采购 4 // 动态 12。
  **拖拽**：只从手柄发起（HTML5 DnD），拖拽中只换背景色；键盘可完成同样的重排；顺序存
  `foray:overviewLayout`，`sanitizeLayout` 处理脏数据（未知 key 丢弃、缺失补齐）。<1024px 单列。
  > t4 起本段被 §12 取代（4/2/1 列、`foray:overview.layout`、插入顺延），见 `frontend-delivery-t4.md`。
- 首页亮点：工时格里 17px 衬线「27h」骑在 30h 门槛线（`trackMax=40`，线落 75%），下面是七天工时条。
  颜色由 `weekToneOf` 决定：本周未达标=橙「还差 3.5h，周日 23:59 前补齐」，已结算未达标=红。

## 5. 三模块骨架

| 页面 | 有什么 | 明确没做的（留给后续） |
| --- | --- | --- |
| 日程 | 周切换（上周/本周/下周）、七天列 + 列表两种视图、概要（节点/时间段/冲突/未完成）、状态标签 | 新建/编辑表单、冲突判定（后端）、拖拽改期 |
| 考勤 | 本周/上周、七天列（工时条 + 首末打卡 + 异常标）、指标（已记录/门槛/还差/异常天/结算）、签到/签退按钮、值日行 | 补卡申请、请假、周结算详情 |
| 采购 | 状态筛选（全部/审批中/已通过/已驳回/已采购）、41 行高数据表（单据号 mono / 金额 / 状态 / 时间）、概要、空态 | 发起采购表单、审批弹窗、发票上传 |

`el-button type="primary" class="ds-btn--signal"` 是唯一允许的"主按钮"皮肤：近白底 + 深墨字（合同色填底的
按钮对比度不够，见 t2 审计），用于登录、发起采购、空态动作。

## 6. 设计缺口与我的推导（请 lead 过目）

1. **`--size-nav-indicator`**：t1 token 里没有"导航指示条"这一项，合同只规定"2px 系统蓝"。我在 token 文件里
   新增 `--size-nav-indicator: 2px`（与 `--color-selected` 同一块），语义与合同一致。
2. **`--elevation-sheet`**：移动端抽屉浮在 8% 白雾上，卡片规则（无黑投影）不适用浮层。我补了一条
   `--elevation-sheet`（1px 内光 + 向下柔和投影），注释写明"8% 白雾 = 合同第 7 条浮层"。
3. **登录页卡片的毛玻璃**：brief 说浮层用 `glass-raise`，登录卡片既是"卡片"又是"浮层"。我选了不透明
   `--color-surface`（登录页没有内容可透），毛玻璃只留给侧栏与 EP 弹层。
4. **"待我审批"格里的数字**：为避免第二处衬线大数字，改用 SF Mono 13px；若设计希望这里也"亮"，需要 lead 拍板。
5. **考勤页的日工时**：日工时在 0–8h 区间，用 13px 数字即可；`DsStatBlock` 限定只属于首页。

## 7. 验证

| 命令 | 结果 |
| --- | --- |
| `npx vue-tsc --noEmit` | 通过（0 error） |
| `npx vite build` | 通过；`dist/index.html` 首屏 `<html class="dark" style="background:#1c1c1e">`，字体 12 个 woff2 已进 `dist/fonts` |
| `npx eslint . --max-warnings 0` | 通过 |
| `npx prettier --check "src/**/*.{ts,vue,css}" "*.{ts,json,js}"` | 通过 |
| 规则审计 | 组件内无裸 hex（仅注释引用 token 值）；无 `transition: all`；无 >17px 文字；无 `outline:none`；`var()` 无悬空 |
| 页面渲染 | 无头 Chrome 截图：登录页、概览（首屏即暗、衬线数字骑门槛线、状态色只在四个状态上）、日程（七天列 + 状态标签）|

## 8. 踩过的坑（给后续同学）

1. **vue-tsc + 桶文件**：SFC 与 `src/components/ds/status.ts` 形成环，`export { default as X } from './X.vue'`
   会让模板绑定被判定未使用。桶改用 `defineAsyncComponent(() => import(...))` 后恢复。写 DS 时别再改回去。
2. **`ref.value = (await api()) ?? ref.value`**：`await` 会把 Ref 解包成值，`.value` 在类型上不存在。改成
   先拿局部变量再赋值。
3. **`page` 宽度**：`.page { width:100%; max-width:1440px; padding:24px }` 在 border-box 未全局生效时，
   子栅格会按 1440 的 12 等分去撑，把最后一列顶出内容区。改成 `width:auto` 让栅格对齐真实内容宽。
4. **分段控件别做横向滚动**：`overflow-x:auto` 会把最后一个选项裁掉半截，改成 `width:fit-content; flex:none`。
5. **模板里写 `as Record<string, unknown>` 并不可靠**：prettier 按 HTML 解析 .vue，尖括号/括号组合会误判；
   跨通用组件（el-table 插槽）的类型断言也稳定不了。页面里改成只传普通过滤后的数据 + 组件 prop 回调。
6. **mock 字段必须按后端 VO 写**：`workedMinutes` 只在周 VO 上有，日 VO 只有 `workedHours`；打卡接口入参是
   `type: 'IN' | 'OUT'` 而不是数字。第一次就按猜的字段写会白改一遍。