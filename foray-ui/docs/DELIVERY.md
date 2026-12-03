# Foray OA 前端交付报告

交付对象：`foray-ui/`（Vue 3 + TypeScript + Vite + Element Plus）
需求来源：[docs/dev/demand/frontend.md](../../docs/dev/demand/frontend.md)
最终判定：**通过**（经五轮独立验收，最后一轮 `pass`，遗留 2 条不影响使用的观察项）
报告生成时间：2026-12-03

---

## 一、团队组成与产出

| 角色       | 成员            | 职责                                                                            | 完成的任务                                                                                                      |
| ---------- | --------------- | ------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------- |
| 设计 lead  | design-lead     | token 体系、自托管字体、Bento 布局规范、Element Plus 主题覆写层，两遍法自评     | t1 设计基线、t2 主题覆写层                                                                                      |
| 前端工程师 | ui-engineer     | 工程骨架、设计系统组件、四页实现、响应式与无障碍收口、两轮返工                  | t3 骨架、t4 首页、t5 日程、t6 考勤、t7 采购、t8 收口、t10/t12 返工                                              |
| 独立验收   | reviewer        | 对照需求与 SKILL 逐条核查，自跑构建与 CDP 实测，不采信实现方自述                | t9（→needs_revision）、t11（→needs_revision）、t13（→needs_revision）、t15（→needs_revision）、t16（→**pass**） |
| 技术负责人 | captain（本鲸） | 分工与 DAG、设计裁决、亲自复测与截图验收、返工派发、直改 3 处瑕疵、最终质量检查 | 终验、注册表、本报告                                                                                            |

协作方式：AgentTeams，DAG 为 `t1 → t2 → t3 → {t4,t5,t6,t7} → t8 → t9 → t10 → t11 → t12 → t13 → t15 → t16`。
成员自述一律不采信：设计 token 的 16 组对比度由 captain 用 WCAG 公式独立复算；每个页面的排版用无头 Chrome（CDP）逐项量 `getBoundingClientRect`，命中问题才收口。

**验收过程中真实的返工记录**（不是一次做对的）：

- 第 1 轮（t9）：3 个阻断（页头窄屏右对齐、键盘焦点没有回落到手柄、月历日期两位竖排）+ 5 高，其中两条是实现方"声称已修、实测仍坏"。
- 第 2 轮（t11）：3 个阻断全部闭环，另发现禁用按钮文字被 EP 暗色变量以更高特异性压掉。
- 第 3 轮（t13）：reviewer 静态推断出一个"禁用底色被顶掉"的阻断项，**captain 用真实浏览器证伪**（EP 的 dark/css-vars.css 只声明了文字色一个变量），结论推翻。
- 第 4 轮（t15）：captain 重构首页柱区后引入窄屏 8px 遮挡，被 reviewer 抓出。
- 第 5 轮（t16）：`pass`。

---

## 二、交付物路径

### 代码

| 路径                                                                                      | 内容                                                                                                                                                       |
| ----------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------- |
| [foray-ui/src/styles/design-tokens.css](../src/styles/design-tokens.css)                  | **唯一真源** token（三层灰、系统色、线、玻璃、字级 11–17、4px 栅格、44px 行高、200ms ease-out）+ 全局基础层 + 焦点环 + reduced-motion                      |
| [foray-ui/src/styles/element-theme.css](../src/styles/element-theme.css)                  | Element Plus 2.x 主题覆写层（1659 行纯 CSS，70 项 `--el-*` 变量、暗色阶改为向底混合、11 类浮层毛玻璃、动效只留颜色）                                       |
| [foray-ui/src/styles/fonts.css](../src/styles/fonts.css) + [fonts/](../src/styles/fonts/) | 自托管 Noto Serif SC（12 个 woff2 子集，448KB），离线构建可用                                                                                              |
| [foray-ui/src/components/ds/](../src/components/ds/)                                      | 设计系统 10 个组件：DsBentoCard、DsDataGrid、DsDragHandle、DsEmptyState、DsMetric、DsPageHeader、DsSegmentedControl、DsStatBlock、DsStatusDot、DsStatusTag |
| [foray-ui/src/views/overview/](../src/views/overview/)                                    | 首页 Bento：6 卡、4/2/1 列断点、HTML5 拖拽 + 键盘重排、隐藏/显示、`foray:overview.layout` 持久化                                                           |
| [foray-ui/src/views/schedule/](../src/views/schedule/)                                    | 日程：月 / 周 / 看板三视图 + 详情抽屉                                                                                                                      |
| [foray-ui/src/views/attendance/](../src/views/attendance/)                                | 考勤：本周打卡、7×44px 周工时表、周结算历史、请假 / 值日、算法说明                                                                                         |
| [foray-ui/src/views/procurement/](../src/views/procurement/)                              | 采购：列表 / 看板 / 详情 / 新建四态 + 0–7 状态动作                                                                                                         |
| [foray-ui/src/api/](../src/api/)                                                          | 全部接口层；`/admin-api` 前缀，字段与后端 VO 逐字段对齐                                                                                                    |
| [foray-ui/src/mock/](../src/mock/)                                                        | 后端未启动时回落的本地数据，与后端字段同名                                                                                                                 |

### 文档

| 路径                                                 | 内容                                               |
| ---------------------------------------------------- | -------------------------------------------------- |
| [设计说明 design-brief.md](design/design-brief.md)   | 395 行：设计依据、§11 主题映射、§12 Bento 栅格规范 |
| [无障碍检查 a11y-check.md](design/a11y-check.md)     | 166 行：对比度全表、焦点、动效降级、禁用项合规     |
| [验收报告 review-report.md](design/review-report.md) | 690 行：五轮验收全部记录，含被推翻的误判           |
| [screenshots-final/](screenshots-final/)             | 四页 1440 + 首页 1280/1024/768/390                 |
| 各任务交付说明                                       | `frontend-delivery-t3/t4/t5/t6/t7/t10.md`          |

### 复现

```bash
cd foray-ui
npm install            # 本机需指定缓存目录：npm i --cache ../.dsh-tmp/npmcache
npm run dev            # 开发服务器，/admin-api 代理到 localhost:48080
npm run build          # 生产构建
npx vite preview --port 4199   # 预览 dist
```

---

## 三、实际跑过的构建命令及结果

最后一次全量运行（captain 本人执行，18:33）：

| 命令                                           | 退出码 | 结果                                                               |
| ---------------------------------------------- | ------ | ------------------------------------------------------------------ |
| `npx vue-tsc --noEmit`                         | 0      | 类型检查通过                                                       |
| `npx eslint . --max-warnings 0`                | 0      | 零告警                                                             |
| `npx prettier --check "src/**/*.{ts,vue,css}"` | 0      | `All matched files use Prettier code style!`                       |
| `npm run build`                                | 0      | `✓ built in 8.8s`，最大 chunk `index-*.js` 1,115 kB（gzip 372 kB） |

四个页面在 1440 / 1280 / 1024 / 768 / 390 共 16 组无横向滚动；首页六卡在五档下 `scrollHeight === clientHeight`（无裁切）；键盘重排写入 `foray:overview.layout` 并回放还原；`prefers-reduced-motion` 下过渡时长 1ms。

**未能验证的项（如实列出）**

1. **真实后端联调未做**。`localhost:48080` 上有一个 yudao 后端进程在跑，但其登录接口返回 200 且空响应体，拿不到 token。所有页面的数据来自本地 mock（`USE_MOCK = true`）。接口字段是对着后端 `Foray*RespVO` / 表结构逐字段核的，但没有一次真实请求穿过链路。
2. **打包体积未优化**：单 chunk 1.1MB（未做 Element Plus 按需引入与路由级拆包以外的手动分包），未测弱网加载。
3. **浏览器兼容只测了 Chrome**（headless/new）；Safari 与 Firefox 未跑，`backdrop-filter`、`subgrid`、`:has()` 在这些引擎上的表现未验。
4. **字体子集只覆盖了界面现有汉字**；新文案若含子集外字，会回落到系统宋体（字形会变，版式不破）。
5. 日程 / 采购的写操作（新建、流转）只在 mock 内存里生效，没有落库。

---

## 四、与 frontend.md 逐条对照

### §1 基底

| 需求             | 状态 | 证据                                                                                                                                                                                                                                         |
| ---------------- | ---- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 暗黑主题为底层   | ✅   | `--color-bg: #1c1c1e`；`index.html` 首帧即暗（`<html class="dark" style="background:#1c1c1e">` + head 内联脚本），`:root` 与 `html.dark` 同值写法，不依赖 JS 时序                                                                            |
| Bento 栅格为骨架 | ✅   | 首页 4/2/1 列栅格，六卡按精确格位排布，1440 下 4×9 格面积合计 36 格无空洞；卡片固定行高 268/212px                                                                                                                                            |
| 可自定义浏览体验 | ✅   | 六卡均可拖拽换位（HTML5 DnD，按序号判定插入顺延）、可隐藏、可重置；布局存 `foray:overview.layout`（带 version 校验，损坏自动回默认）；键盘 Space 抓 / 方向键移 / Enter 放 / Esc 取消，焦点留在手柄，`aria-live` 播报「移到第 N 个，共 M 个」 |

### §2 设计规范

| Token          | 合同值                                        | 实现                                                                                                                      | 状态 |
| -------------- | --------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------- | ---- |
| 三层深灰       | `#1c1c1e` / `#2c2c2e` / `#3a3a3c`             | 逐字一致（另有 `--color-surface-sunken: #171719` 供斑马行，比底低一档）                                                   | ✅   |
| 系统色         | `#0a84ff` / `#30d158` / `#ff9f0a` / `#ff453a` | 逐字一致；另派生「牌面安全替身」`#4da3ff` / `#ff6b62` 供小字使用（下有说明）                                              | ✅   |
| 侧边栏         | 240px，`rgba(28,28,30,.8)` + `blur(40px)`     | 实测 `width: 240px`、`background: rgba(28, 28, 30, 0.8)`、`backdrop-filter: saturate(1.8) blur(40px)`                     | ✅   |
| 卡片           | 不透明 `#2c2c2e`，毛玻璃仅侧栏/浮层           | 实测卡片 `rgb(44, 44, 46)`、`backdrop-filter: none`；主题层对 11 类浮层开玻璃、对卡片类组件强制 `none`                    | ✅   |
| 分隔线         | 1px 白色 8%–12%                               | `--color-line: rgba(255,255,255,.08)`、`--color-line-strong: rgba(255,255,255,.12)`                                       | ✅   |
| 标题字体       | 衬线（Noto Serif SC / Georgia + SF Pro Text） | `--font-serif: Georgia, "Noto Serif SC", "Songti SC", STSong, serif`，自托管 12 子集                                      | ✅   |
| 正文字体       | SF Pro Text                                   | `-apple-system, BlinkMacSystemFont, "SF Pro Text", "Helvetica Neue", …`                                                   | ✅   |
| 数值字体       | SF Mono                                       | `"SF Mono", ui-monospace, SFMono-Regular, Menlo, Consolas, …` + `tabular-nums`                                            | ✅   |
| 动效时长/曲线  | 200ms `ease-out`                              | `--duration-base: 200ms`、`--ease-out`；含 `transform` 的组件过渡（message/drawer/dialog/select 等）时长单独置 0s         | ✅   |
| 仅改颜色       | 禁位移/缩放                                   | 悬停只改 `background-color`/`border-color`/`color`；EP 的 transform 过渡全部归零；无 `scale`/`translate` 入场             | ✅   |
| reduced-motion | 尊重 `prefers-reduced-motion`                 | 全局把时长压到 1ms，关键帧换纯透明度；实测 `transitionDuration: 0.001s`                                                   | ✅   |
| 密度 compact   | 行高 44px、字级 11–17px、4px 栅格             | `--density-row-height: 44px`（表格行实测 44）、字级仅 11/12/13/15/17 五档（曾出现的 22/30px 已被打回）、间距全为 4 的倍数 | ✅   |

**两处主动偏离与理由（均已写入 design-brief）**

1. **系统色不能直接做小字**：`#0a84ff` 在 `#2c2c2e` 上只有 3.82:1、`#ff453a` 4.09:1，都不够 11–13px 正文所需的 4.5:1。因此新增 `--color-on-surface-progress: #4da3ff`（6.70:1）与 `--color-on-surface-fault: #ff6b62`（5.49:1）作为"牌面替身"，合同系统色仍保留给实心块、指示点、焦点环。系统色作底时文字用 `#1c1c1e`（深墨）而不是白。
2. **禁用件不用"不适用"豁免**：早期把禁用按钮字放在 0.52 白（raised 上 4.34:1），靠 WCAG 对禁用控件的豁免过关。终审前升级为 `--color-fg-disabled-strong: rgba(255,255,255,.60)`，实测各档 4.92–6.00:1，禁用件也过 AA。

### §3 页面

| 页面 | 要求                                 | 实现                                                                                                                                                                  | 状态 |
| ---- | ------------------------------------ | --------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ---- |
| 首页 | Bento 自定义总览（可拖拽、可持久化） | ✅ 见 §1 第三行；亮点卡（周工时基准 + 七天柱 + 进度条）、本周待办、采购在途、今日值日、最近提醒、战队动态                                                             | ✅   |
| 日程 | 日历 / 看板                          | 月视图（时间点=标记、时间段=贯穿条逐日断行、跨周不串行）、周视图（6:00–24:00，44px/小时）、看板（Alt+↑↓ 换列、Alt+←→ 调序，只改内存）；详情抽屉 480px                 | ✅   |
| 考勤 | 工时表                               | 本周打卡（签到/签退互斥、44px 时间轴）、7×44px 周表（打卡 mono、时长 Xh Ym、每天小条、合计 26h 30m / 30h + 88%）、周结算历史、请假、值日、「工时怎么算」              | ✅   |
| 采购 | 单据流                               | 列表（44px 行、金额右对齐 tabular）/ 看板（草稿→审批中→已通过→已采购或已关闭）/ 详情 560px / 新建 640px（实时合计、单号按「季节-分类缩写-流水」联动）；**无报销入口** | ✅   |
| 全局 | 全部套用暗色 token                   | 四页共用同一套 token 与主题层                                                                                                                                         | ✅   |

### §4 品控

| 项                        | 状态 | 证据                                                                                                                                                         |
| ------------------------- | ---- | ------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| 采用 frontend-design 规范 | ✅   | 加载 `.agents/skills/frontend-design`；生成味禁令逐条自检：无 ALL-CAPS eyebrow、无 `A · B · C`、无箭头链、无同圆角同阴影卡海、无单一荧光色、无常驻 transform |
| 动效仅改颜色              | ✅   | 同上 §2                                                                                                                                                      |
| 衬线标题 + 无衬线正文     | ✅   | 实测标题 `Georgia` 17px、正文 `-apple-system/…`、数值 SF Mono 且 `tabular-nums`                                                                              |
| 层级靠明度差不靠描边      | ✅   | 页面层级由 `#1c1c1e → #2c2c2e → #3a3a3c` 三级底色承担；描边只用于输入框与焦点容器                                                                            |

**额外自查发现并修复的两处**

1. 卡片标题用 17px 衬线、行高 1.2 时行盒只有 20.4px，而宋体实际墨迹 25px，字会向上溢出 2.6px 顶进卡片内边距。已把 `.bento__title` 行高提到 1.5，五档宽度复测标题墨迹均在卡片内边距之内。
2. 窄屏（<1024）柱区下方漏出一道 40px 的缝：`.hours__week` 为支撑长句设了 `min-height: 72px` 且是 flex 容器，多出的 23px 被摊到柱槽与提示行之间，日期行被推到柱子下方。已加 `justify-content: flex-start` 让保底高度不参与分配，六档复测日期行 top 恰为柱槽 bottom（288/288、322/322、433/433）。

### 无障碍与响应式（frontend.md 未明写，按 SKILL 与 WCAG 补做）

- 焦点环：2px `#0a84ff` + 2px offset，全站 `focus-visible` 可见。
- 键盘：Tab 序列完整；Bento 重排、看板换列均可纯键盘完成；焦点在重排后回到同一手柄。
- 对比度：四页全面扫描 0 失败，最低档 ≥4.9:1（raised 上）；禁用件 4.92–6.00:1。
- 响应式：1440 / 1280 / 1024 / 768 / 390 五档无横向滚动、无裁切；<768 侧栏转抽屉（带焦点陷阱与焦点归还）。

---

## 五、遗留观察项（不阻断交付）

1. 亮点卡在 1440/1280/1024 底部余约 56px、768/375 余约 142px —— 属留白而非裁切；想更紧凑可给 `.hours__stats` 加 `margin-top: auto`。
2. `is-text` / `is-link` 两种按钮变体没有禁用底色，当前产品未使用；将来引入时需单独核一次对比度。

## 六、需要你决定的事

1. **真实后端联调**：48080 上的进程登录接口返回空体，需要确认它是不是你以为的那个实例，再决定前端是直接连它还是换端口。
2. **是否需要提交**：`foray-ui/` 目前是工作区里的新目录，全部未 `git add`。要我按现有分支规范提一个 commit 吗？
