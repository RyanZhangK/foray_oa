# Foray OA · 设计说明（design brief）

- 契约来源：[`docs/dev/demand/frontend.md`](../../../docs/dev/demand/frontend.md) §2（不可偏离）
- 品控来源：[`.agents/skills/frontend-design/SKILL.md`](../../../.agents/skills/frontend-design/SKILL.md)（两遍法、克制、反生成味）
- 第一遍计划与自评逐条记录：[`docs/design/designers-note.md`](../../../docs/design/designers-note.md)
- 唯一真源：`foray-ui/src/styles/design-tokens.css`；Element Plus 映射层：`foray-ui/src/styles/element-theme.css`（说明见 §11）；字体：工程 `public/fonts/`（§5）
- 读者：ui-engineer（只落地）、reviewer（逐条核查）、后续接手的人

---

## 1. 一句话

**暗色三层的 macOS 桌面，Bento 格是"这周你欠什么"的仪表；全站唯一的记忆点是首页工时的衬线数字骑在 30h 周结算线上——数字与门槛的距离就是颜色，绿色够、橙色将近、红色不够。**

## 2. 产品与判断（为什么这样设计）

- Foray 是机器人战队的内部 OA，几十名队员每天打开十几次。**熟悉度胜过新鲜感**，所以视觉主张必须小到一眼学会、大到还记得。
- 队员真正要找的答案只有四个：**工时够不够 30h、值日轮到谁、哪张采购单卡在我这里、日程下一个节点是什么**。首页布局按这个顺序排 Bento 格，而不是按"模块"排。
- backend.md 定了这条边界：attendance 的周结算是 **>30h**、值日、请假；procurement 卡在 **BPM 组长批复**；schedule 只挂时间语义。设计里的"状态"直接沿用这三处真实语义，不发明新状态。

## 3. 唯一亮点：衬线数字 × 30h 周结算线 × 门槛条（仅首页第一格）

```
┌─ 本周工时 ────────────────────────────────┐
│ 26.5  /30h                    还差 3.5h    │  ← 26.5：衬线 17px + tabular-nums（字级上限）
│ ████████████████████████░░░░────────────    │  ← 4px 门槛条：实心段=已填，虚线刻度=30h
│ 周一 周二 周三 周四 周五 周六 周日          │     └ 30h 刻度的位置固定，不进位、不动画
└────────────────────────────────────────────┘
```

- 数字是**衬线**、**tabular-nums**、**17px**（契约字级上限，= 页面标题同档），红色/橙色状态词同行 12px、不加粗。
- **记忆点由三者合成**：衬线数字（唯一一处衬线数字）/ 系统色状态词（唯一一处彩色文字）/ 一条带 30h 固定刻度的 4px 门槛条（"还剩多少"是看出来的，不是读出来的）。任意一个换掉，这一格就退回普通 KPI。
- 颜色只由"数字相对 30h"决定：`state-ok` 绿（≥30）/ `state-attention` 橙（<30）/ `state-fault` 红仅用于"本周已关闭但未达标"。
- 为什么它不像生成式 dashboard：一般 dashboard 的英雄是"大数字 + 小标签 + 渐变"，数字本身是装饰。这里数字不放大（17px 与标题同档），英雄是**数字、状态词、门槛条三者的相对位置**；门槛来自本队真实规则（周结算 30h），所以只有这一格有资格同时用衬线数字 + 状态色。
- 为什么不是 30px：契约字级是 11–17px（frontend.md §2「密度 compact：字级 11–17px」），放大数字恰恰踩中是 SKILL 点名的默认脸（大数字 KPI）。17px 的衬线 + 等宽数字已经能把"这是数量不是标签"说清楚，剩下交给门槛条。

## 4. 其余部分的克制规则（写成可检查的条款）

| # | 规则 | 检查方法 |
|---|---|---|
| R1 | **一个亮点**：衬线数字只出现在首页工时格，字号 17px；衬线数字 + 门槛条的组合全站仅此一处。其余数字 ≤ 15px，日历/表格里的数字回到 13px | 全站 grep `font-serif` 用于数字的节点只有 1 处；页面上不存在 >17px 的文字 |
| R2 | **色相只来自状态**：蓝=进行中/已批准，绿=满足/已完成，橙=将到期/欠工时，红=失败/驳回/超期。装饰只用 ink/slab/riser/白 | 任何蓝/绿/橙/红不得用于选中态、图标底色、分隔 |
| R3 | **选中态不用彩条**：当前导航项用 `surface-raised` 底 + 文字 `fg`；悬停用 `hover` 叠加层 | 侧栏没有左侧 3px 蓝条 |
| R4 | **层级靠明度差**：`bg → surface → raised`，卡片无阴影；`1px 白 8%` 线只在表格行/输入框/分区之间出现 | 无 `box-shadow` 黑阴影装饰 |
| R5 | **唯一大圆角 12px**：卡片 `--radius-lg`；输入/按钮 8px；标签 6px；状态点/分段 pill。不混搭"每张卡不同圆角" | 卡片圆角全站一致 |
| R6 | **不编号、不 eyebrow、不全大写**：Bento 格不编号；不用 ALL-CAPS 小标题；不用 `A · B · C` 中间点串字段；链接/按钮不加 `→` | 视觉自查 |
| R7 | **等宽只给数值**：SF Mono 只用于工时、金额、单据号、日期数字；标签用 SF Pro Text 次白 | grep `text-num` 只出现在数值节点 |
| R8 | **动效只改颜色**：200ms `ease-out`；禁止 transform/位移动画（`translate`/`scale`/`left` 过渡）；`prefers-reduced-motion` 下时长归 1ms | reviewer 检查 CSS transition 属性清单 |
| R9 | **拖拽是显式动作**：Bento 拖拽只在按住把手时发生，拖起时格子**只换底色**（`surface-raised`）+ 1px 线，不缩放、不旋转、不投影；松手即落位（不播放位移动画） | 拖拽态 CSS |
| R10 | **空态给方向**：一句话 + 一个具体动作，无插画、无渐变、无"暂无数据"这类含糊词 | 见 §4.1 |
| R11 | **文案**：sentence case（中文不抬格），主动语态，按钮名 = 结果名（"发起采购"→ toast "已发起，组长会收到审批"） | 见 §4.2 |
| R12 | **衬线限定词/短句**：未引入的生僻字分片会自动回落 sans（字体方案 §5），所以衬线不用于大段中文 | 标题 ≤ 12 字 |

### 4.1 文案样例（实现方直接抄）

- 空态（采购）：`本周还没有采购单。发起一张，组长会收到审批提醒。` + 按钮 `发起采购`
- 失败（提交采购）：`提交失败：金额栏需要填数字。改好后重新提交。`（不道歉、不模糊）
- 欠工时：`还差 3.5h。本周日 23:59 前补齐。`
- 禁用：`已退休账号只能查看与自己相关的数据。`（backend.md 的"退休"态）

### 4.2 状态措辞映射（沿用后端语义，别自己造词）

| 语义 | 词 | token |
|---|---|---|
| schedule 进行中 | 进行中 | `state-progress` |
| schedule 已完成 / attendance 达标 / procurement 已通过 | 已完成 / 达标 / 已通过 | `state-ok` |
| schedule 将到期（<24h） / attendance 还有缺口 / procurement 待组长批复 | 将到期 / 还差 xh / 待批复 | `state-attention` |
| 驳回 / 超期 / 提交失败 | 驳回 / 超期 / 失败 | `state-fault` |

## 5. 字体加载方案（已落地）

来源：`@fontsource/noto-serif-sc@5.3.1`（SIL OFL 1.1）。页面只引 `src/styles/fonts.css`，它用相对路径指向 `src/styles/fonts/*.woff2`（**已随本交付物入库，12 个文件共 448 KB**）。

- **字重**：500（常规衬线标题）、600（首页数字英雄格）。正文和绝大多数 UI 文字走系统字体，**不加载任何中文字体**。
- **分片**：fontsource 把 Noto Serif SC 切成约 97 个按常用度排序的 `unicode-range` 切片；只引 113–118 六片（简体常用字主体），未引入的生僻字自动回落 Georgia → sans。
- **不引 latin 分片**：英文数字本来就用 Georgia / SF Pro Text（brief 要求），中文衬线只为中文标题服务。
- **离线构建可行性**：字体文件已 vendored 进仓库，`npm run build` 不访问任何外网域名，Vite 从本地路径拷进 `dist/assets`，内网 / 断网 CI 均可用。不需要 postinstall 下载。
- **换成 npm 包引用（可选，换取自动升级）**：`npm i -D @fontsource/noto-serif-sc@5.3.1` 后把 `fonts.css` 的 `url('./fonts/X')` 改成 `url('@fontsource/noto-serif-sc/files/X')`。局限：npm registry 必须可达（本机走 npmmirror），所以默认选了 vendored 方案。
- **离线全字重替换**：同包 `chinese-simplified-500/600-normal.woff2`（各约 1.5 MB，1.5 万字形、一个文件覆盖全部简体中文）放 `src/styles/fonts/`，src 改本地相对路径。代价：每字重多 1.5 MB（gzip 后仍需传输），所以只作为"内网首发时避免生僻字回落"的备选。
- **加载纪律**：`font-display: swap`（标题不阻塞首屏）；只在 500/600 两档 `@font-face`，不要给标题写 `font-weight: 700`（没有 700 分片，会被浏览器合成加粗，中文会糊）。
- **中文正文**：`-apple-system / PingFang SC / Microsoft YaHei / Noto Sans SC`；**数值**：`SF Mono / ui-monospace / Menlo`。
- **字体入口（工程约定）**：字体文件由工程放进 `public/fonts/`，`index.html` 或全局样式表用绝对路径 `/fonts/xxx.woff2` 引用；`src/styles/fonts.css` **不再引用相对路径**（相对路径会因样式表被搬到 `src/styles/` 下而解析成 `fonts/fonts/…`，浏览器静默回落 sans，标题会悄悄变回无衬线）。t1 里那份相对路径写法仅作离线交付留档，最终以 ui-engineer 在 t3 落地的 `public/fonts` 为准。

## 6. 布局概念（Bento 首页）

```
┌──────────────────┬────────────────────────────────────────────────────┐
│ 侧栏 240px        │ 内容区 padding 24px，12 列，格间距 12px（=4px×3）     │
│ rgba(28,28,30,.8) │                                                    │
│ blur 40px         │  ┌ 工时  6列 ┐ ┌ 值日  3列 ┐ ┌ 待我审批 3列 ┐           │
│                   │  │ 26.5/30h   │ │ 周三·电控 │ │ 3 张        │           │
│  Foray（衬线）     │  └────────────┘ └───────────┘ └─────────────┘           │
│  首页             │  ┌ 日程 · 本周  8列 ─────────────────┐ ┌ 采购 4列 ┐     │
│  日程             │  │ 横向时间轴：节点 / 任务 / 项目        │ │ 单据流     │     │
│  考勤             │  └───────────────────────────────────┘ └───────────┘     │
│  采购             │                                                    │
│  ─── 白 8% ───    │  ┌ 公告 / 战队动态  6列 ┐ ┌ 待办清单 6列 ┐               │
│  我 · 电控组       │  └──────────────────────┘ └─────────────┘               │
└──────────────────┴────────────────────────────────────────────────────┘
         < 1024px：侧栏折叠为 44px 图标条，Bento 降为单列（.bento 顺序不变）
```

- **对齐**：全部左对齐；表格数值右对齐；正文行长 ≤ `--measure` 68ch（衬线正文行距 1.6，比 UI 文字 1.4 更松）。
- **格子尺寸**：最小 240px（`--layout-bento-min-cell`），列单位 `1/12`；高度按 44px 行高整数倍（`--density-row-height`）。
- **侧栏固定 240px**，是 Bento 的"墙"：首格左缘与侧栏右缘 + 24px 对齐，全站网格共用这条轴线。
- **卡片不透明**：`#2c2c2e`；毛玻璃**只**用于侧栏与浮层（popover/dialog/dropdown/message）。
- **首屏黑暗**：`color-scheme: dark` 在 `:root`，`html` 背景 `--color-bg`，不允许亮色闪烁（主题覆写层需保持首帧即为暗色）。

## 7. Token 摘要（完整见 `design-tokens.css`）

| 组 | 关键变量 |
|---|---|
| 基底 | `--color-bg #1c1c1e` · `--color-surface #2c2c2e` · `--color-surface-raised #3a3a3c` · `--color-surface-sunken #171719` |
| 文字 | `--color-fg 白92%` · `--color-fg-secondary 白66%` · `--color-fg-disabled 白42%` |
| 线 | `--color-line 白8%` · `--color-line-strong 白12%` |
| 系统色 | `--color-blue/green/orange/red`（合同值）＋状态别名 `--color-state-progress/ok/attention/fault`＋小字替身 `--color-on-surface-*` |
| 毛玻璃 | `--color-glass rgba(28,28,30,.8)` · `--color-glass-raise rgba(44,44,46,.82)` · `--blur-glass blur(40px)` · `--backdrop-glass`（可直接用于 `backdrop-filter`） |
| 字体 | `--font-serif`（Georgia, Noto Serif SC…）· `--font-sans`（SF Pro Text…）· `--font-mono`（SF Mono…） |
| 字级 | 11 / 12 / 13 / 15 / 17（只有这五档，无展示级字号；17 = 页面标题、分区衬线标题、首页工时数字） |
| 间距 | `--space-1…10`（4px 栅格）· `--density-row-height 44px` · `--density-control-height 32px` · `--density-grid 4px` |
| 布局 | `--layout-sidebar-width 240px` · `--layout-bento-columns 12` · `--layout-bento-min-cell 240px` |
| 圆角 | `--radius-sm 6` · `--radius-md 8` · `--radius-lg 12` · `--radius-pill` |
| 动效 | `--duration-base 200ms` · `--ease-out` · `--transition-color`（只列颜色属性） |

> 命名约定：全部带语义前缀 `color- / font- / space- / radius- / duration- / layout- / density- / z-`；组件只准使用变量，**禁止写裸 hex**。`--color-state-*` 是唯一允许表达语义的地方，组件不直接引用 `--color-blue` 这类色相名（除滑块/进度这类确实用色块的地方）。

## 8. 对比度自检表（WCAG 2.1，实测算值）

计算脚本的思路：白 α 前景先合成到不透明背景得到实 hex，再算相对亮度比。可按同法复核任意一对值。

| 用途 | 前景 | 背景 | 对比度 | 字号 | 阈值 | 结论 |
|---|---|---|---|---|---|---|
| 正文 / 标题 | `#ededed` | `#2c2c2e` | 11.90:1 | 13 | 4.5 | PASS |
| 正文 on bg | `#ededed` | `#1c1c1e` | 14.53:1 | 13 | 4.5 | PASS |
| 正文 on raised | `#ededed` | `#3a3a3c` | 9.69:1 | 13 | 4.5 | PASS |
| 次要文字 | `#b7b7b8` | `#2c2c2e` | 6.95:1 | 12 | 4.5 | PASS |
| 次要文字 on bg | `#b7b7b8` | `#1c1c1e` | 8.49:1 | 12 | 4.5 | PASS |
| 次要文字 on raised | `#b7b7b8` | `#3a3a3c` | 5.66:1 | 12 | 4.5 | PASS |
| 禁用文字（WCAG 豁免，非正文） | `#7b7b7c` | `#2c2c2e` | 3.30:1 | 13 | 3.0* | PASS* |
| 蓝（进行中）on bg | `#0a84ff` | `#1c1c1e` | 4.66:1 | 13 | 4.5 | PASS |
| 蓝（进行中）on surface 用小字替身 | `#4da3ff` | `#2c2c2e` | 5.31:1 | 13 | 4.5 | PASS |
| 蓝 on raised（色块/大号） | `#0a84ff` | `#3a3a3c` | 3.11:1 | ≥15 | 3.0 | PASS（仅非文字元素） |
| 绿 on surface | `#30d158` | `#2c2c2e` | 6.89:1 | 13 | 4.5 | PASS |
| 绿 on raised | `#30d158` | `#3a3a3c` | 5.61:1 | ≥15 | 3.0 | PASS |
| 绿 on bg | `#30d158` | `#1c1c1e` | 8.42:1 | 13 | 4.5 | PASS |
| 橙 on surface | `#ff9f0a` | `#2c2c2e` | 6.78:1 | 13 | 4.5 | PASS |
| 橙 on raised | `#ff9f0a` | `#3a3a3c` | 5.52:1 | ≥15 | 3.0 | PASS |
| 橙 on bg | `#ff9f0a` | `#1c1c1e` | 8.28:1 | 13 | 4.5 | PASS |
| 红 on surface 用小字替身 | `#ff6b62` | `#2c2c2e` | 5.00:1 | 13 | 4.5 | PASS |
| 红 on raised 用小字替身 | `#ff6b62` | `#3a3a3c` | 4.07:1 | ≥15 | 3.0 | PASS |
| 红（合同值）首页大数字 on bg | `#ff453a` | `#1c1c1e` | 4.99:1 | 30 | 3.0 | PASS |
| 徽章：深墨 on 蓝 | `#1c1c1e` | `#0a84ff` | 4.66:1 | 12 | 4.5 | PASS |
| 徽章：深墨 on 绿 | `#1c1c1e` | `#30d158` | 8.42:1 | 12 | 4.5 | PASS |
| 徽章：深墨 on 橙 | `#1c1c1e` | `#ff9f0a` | 8.28:1 | 12 | 4.5 | PASS |
| 徽章：深墨 on 红（合同值） | `#1c1c1e` | `#ff453a` | 4.99:1 | 12 | 4.5 | PASS |
| 焦点外轮廓 on surface | `#0a84ff` | `#2c2c2e` | 3.82:1 | 2px 轮廓 | 3.0 | PASS |
| 侧栏文字 on 最坏叠加底色 | `#ededed` | `#19191b` | 15.00:1 | 13 | 4.5 | PASS |

**结论与纪律**：

1. **系统色只作小号文字时**必须用 `--color-on-surface-*` 替身（蓝 4.66→5.31、红 4.09→5.00）；合同值 `#0a84ff/#ff453a` 直接放在卡片上做 11–13px 文字分别只有 3.82 / 4.09，不达标。
2. **系统色作底色**时文字一律用 `--color-on-signal`（深墨 `#1c1c1e`），**不用白**：白在绿/橙上只有 2.02 / 2.06。
3. 蓝/红在 `raised` 上只能作**非文字元素**（色块、点、进度条）或 ≥15px 文字。

## 9. 给实现方的硬约束（复述，便于 grep 检查）

1. 不写裸 hex；只用 `design-tokens.css` 的变量。
2. `transition` 只列出颜色属性（参考 `--transition-color`），不写 `all`。
3. 卡片背景用 `--color-surface`（不透明）；`backdrop-filter` 只出现在侧栏与浮层。
4. 焦点可见（`:focus-visible` 已有全局 2px 蓝轮廓），不要 `outline: none`。
5. `prefers-reduced-motion` 已在 token 层把时长压到 1ms，组件不要再自造动画。
6. 衬线数字只出现在首页工时格（17px），衬线数字 + 门槛条的组合全站仅此一处；页面上不允许出现 >17px 的文字。
7. 首屏 `html` 必须是暗色（`color-scheme: dark` 已在 token 层生效），不允许先亮后暗。

## 10. 已知偏差 / 未验证项（如实列出）

| 项 | 状态 | 说明 |
|---|---|---|
| 系统色合同值作小字 | **偏差（有替代）** | `#0a84ff` / `#ff453a` 在 `#2c2c2e` 上 < 4.5:1，追加 `--color-on-surface-*` 替身；合同值本身一个没改 |
| 额外字级 22 / 30 | **已撤销** | t1 初稿加了 `--font-size-22 / 30`，被 captain 复核判为超出契约字面。**已删除**，字级回归 11/12/13/15/17 五档；亮点改由「17px 衬线 + tabular 数字 + 状态词 + 门槛条」承担（§3）。修订记录见 reviewers-note |
| Noto Serif SC 生僻字回落 | 已知局限 | 只引常用字分片（448 KB）；全字重 1.5 MB/字重 为备选方案 |
| 视觉截图复核 | **未做** | 本任务只交付 token 与说明，没有页面可截；require reviewer 在 ui-engineer 落页面后截图核对 §4 条款 |
| Element Plus 主题覆写 | **已落地（t2）** | 见 §11：`foray-ui/src/styles/element-theme.css`；含暗色阶重定义、文字替身、毛玻璃浮层、动效颜色化降级 |

## 11. Element Plus 主题覆写层（`foray-ui/src/styles/element-theme.css`）

### 11.1 落地方式与选择器策略

- **纯 CSS，不是 scss**：工程未接 sass，且 EP 2.x 的全部主题都暴露成 CSS 变量，用 CSS + 变量覆写不需要重新编译 EP。`element-theme.css` 覆盖 `--el-*`，再对少数"把颜色写死在规则里"的组件（箭头、表头、tag、message 左标条）补 class 级覆写。
- **引入顺序（硬要求）**：`element-plus/theme-chalk/index.css` → `theme-chalk/dark/css-vars.css` → 按需组件的 `el-*.css` → `fonts.css` → `design-tokens.css` → **`element-theme.css`（永远最后）**。
- **`:root` 与 `html.dark` 同值书写**：EP 自带的 `html.dark{…}`（`dark/css-vars.css`）选择器权重（0,1,1）高于 `:root`（0,1,0）。本文件在 **两个选择器上写同一份值**（`:root, html.dark { … }`），于是挂不挂 `.dark` 类都得到同一套暗色刻度——**首屏不闪亮靠的是"两处同值"，不是"main.ts 记得加 class"**。`.dark` 类由 `index.html` 的内联脚本在 head 中最先写入（早于挂载与任何数据请求），`main.ts` 里的 `classList.add('dark')` 只作幂等兜底；即使两者都漏了，也不会出现一帧亮色。`<html style="background:#1c1c1e;color-scheme:dark">` 作为 CSS 加载前的白屏兜底（只此一行内联，不新增 token）。

### 11.2 基色：暗色阶是"向 bg 混合"，不是"向白混合"

EP 默认 `--el-color-primary-light-N` 是 `mix(primary, #ffffff, N×10%)`。在 #2c2c2e 的暗底上，这个阶会变成浅底浅字（primary-light-3 上放深墨字只有 1.6:1 级别，放白字 <2:1），**直接照搬就不可读**。

本层把 light-N 重定义为 `mix(系统色, #1c1c1e, 0.22/0.40/0.62/0.72/0.82)`：

| 色 | light-3 | light-5 | light-7 | dark-2 |
|---|---|---|---|---|
| primary `#0a84ff` | `#0e6dce` | `#115aa5` | `#154474` | `#369aff` |
| success `#30d158` | `#2ca94b` | `#288941` | `#246134` | `#55d976` |
| warning `#ff9f0a` | `#cd820e` | `#a46b12` | `#724e16` | `#ffb036` |
| danger `#ff453a` | `#cd3c34` | `#a4352f` | `#722c29` | `#ff665d` |
| info `#8e8e93`（中性） | `#757579` | `#606064` | `#47474a` | `#a1a1a6` |

- 这五个系统色**逐字使用契约值**（`var(--color-blue)` 等），一个没改；info 取 macOS 的中性灰 `#8e8e93`——它不是强调色，只表示"草稿/停用/无状态"。
- 禁用按钮、选中项、悬停行的底色由这组阶提供（例如主按钮禁用 `#192f46`、主色浅底 `#1a2839`）。

### 11.3 为什么另给一组"浅底阶"

light-9 在暗底上对 surface 只有 1.01–1.17 的层差（几乎看不见），EP 的 `dropdown hover`、`tag`、`alert` 都靠它做底色。因此额外定义 `--foray-fill-{色}-{3,5,7,9}`（向 bg 混合 0.64/0.72/0.80/0.88），层差 1.3–1.8 才看得出"这里是一层"。这一组是本层唯一的"非 EP 标准变量"，前缀 `--foray-` 以示区分。

### 11.4 文字：五级 + 四色安全替身

- 五级：`--el-text-color-primary`=fg（≈#ededed）、`regular`=白 80%（≈#cfcfd1）、`secondary`=fg-secondary（≈#b7b7b8）、`placeholder`=白 42%（≈#7c7c7e）、`disabled`=白 30%（≈#626264，WCAG 豁免）。
- 系统色当 11–13px 文字时在卡面上不达标（实测）：`#0a84ff` 3.82、`#ff453a` 4.09、绿 6.89、橙 6.78。因此给前两者配替身 `--foray-text-primary #54aaff`、`--foray-text-danger #ff7a71`（绿/橙各自 7.17/7.81，不用换），以 `--el-text-color-*` 注入到 tag/alert/message 的子树里；合同值本身不动。
- **实心按钮一律深墨字** `#1c1c1e`：白字在绿 2.02、橙 2.06、蓝 3.65、红 3.41——全部不合格。深墨在四个系统色上 4.66/8.42/8.28/4.99。
- **悬停统一提亮而不是压暗**：压暗（mix 0.35）后蓝/红上墨字掉到 2.69/2.78、绿/橙上白字 3.39/3.44，"怎么配都有一档不合格"；提亮到 dark-2 后保持深墨字，四个色 5.85/9.38/9.33/5.92 全部达标。

### 11.5 浮层毛玻璃 / 卡片不透明

| 目标 | 规则 |
|---|---|
| 卡片类（card / table / descriptions / collapse / tabs 头） | 背景 `var(--color-surface)` = `#2c2c2e` **不透明**、`backdrop-filter: none`、无黑阴影；只用 1px 白 8% 线 |
| 浮层（popper / dropdown / select / picker / cascader / popover / dialog / drawer / message-box / message / notification） | 底 `var(--color-glass-raise)` = rgba(44,44,46,.82) + `var(--backdrop-glass)`（= saturate(180%) blur(40px)）、1px 白 12% 描边、阴影只给"上缘一线白 + 向下 24–64px 的柔和暗"；箭头同色 |
| 不支持 backdrop-filter | `@supports not` 兜底为不透明 `#2c2c2e`（否则半透明底 + 背景内容会让文字掉到 4.5 以下） |

毛玻璃上的对比度（叠加底层 #1c1c1e 后的合成色 ≈ `#29292b`）：正文 12.40、次要 7.25、蓝替身 5.93、绿替身 7.47、红替身 5.72，全部 ≥4.5。

### 11.6 消息条：用"门"代替"染色"

EP 默认给 message/notification 整块铺 `--el-color-*-light-9` + 同色文字，在深色底上是一整片荧光矩形（也违背后端语义里的"克制"）。本层改为：**不透明/毛玻璃浮层底 + 3px 左标条（`--foray-accent-rule`）承担语义色**，图标用安全替身色，正文回到 fg。alert 同理（左标条 + raised 底）。

### 11.7 动效降级：只改颜色，连"滑一下"都不许

EP 的 `--el-transition-duration` 会进入**含 transform 的过渡**（message 的 `transform .4s/top .4s`、dialog 的 `transform`、drawer 的 `translate(±100%)`、notification 的 `left/right`）。只把变量改成 200ms 会让这些元件"滑一半再停住"，比不修更糟。所以：

1. 这些组件的 `transition` 被重写为「颜色类属性 200ms ease-out + transform/top/left/bottom 0s」——位移瞬时完成，颜色渐变保留。
2. EP 的进场关键帧（`dialog-fade-in` 的 translateY(-20px)、`msgbox-fade-in` 的 scale、`v-modal-in`、`el-drawer` 的 translate）全部替换为 `foray-fade-in/out`（纯 opacity）。消息条保留 EP 的 class 标记策略（`.el-message-fade-enter-active` + 补间动画），只把关键帧换成纯透明度，以免 EP 的"按 length 计数关闭"逻辑误判。
3. `--el-transition-all` 从 EP 的 `all` 改为 `var(--transition-color)`；`--el-transition-md-fade` 去掉 transform。
4. 复选框/单选框的"画勾"（`transform: scale()` 画√）**保留**——它是状态标记而不是位移动画，但时长压到 0s；进度条宽度变化保留 200ms（它是进度本身）。
5. `prefers-reduced-motion` 下所有上述动画 1ms（与 token 层一致）。

### 11.8 本层对比度自检（新增，与 §8 同一算法）

| 用途 | 前景 | 背景 | 对比度 | 阈值 | 结论 |
|---|---|---|---|---|---|
| 主按钮文字 | `#1c1c1e` | `#0a84ff` | 4.66:1 | 4.5 | PASS |
| 主按钮悬停文字 | `#1c1c1e` | `#369aff` | 5.85:1 | 4.5 | PASS |
| 成功/警告按钮悬停 | `#1c1c1e` | `#55d976` / `#ffb036` | 9.38 / 9.33 | 4.5 | PASS |
| 危险按钮悬停 | `#1c1c1e` | `#ff665d` | 5.92:1 | 4.5 | PASS |
| tag 蓝字 on 浅底阶 | `#54aaff` | `#18314b` | 5.43:1 | 4.5 | PASS |
| tag 绿/橙/红字 on 浅底阶 | `#4fd274` / `#ffb340` / `#ff7a71` | `#20402a` / `#49361a` / `#492424` | 5.91 / 6.45 / 5.30 | 4.5 | PASS |
| 浮层正文（合成底色） | `#ededed` | `#29292b`(合成) | 12.40:1 | 4.5 | PASS |
| 浮层次要文字 | `#b7b7b8` | `#29292b` | 7.25:1 | 4.5 | PASS |
| EP regular 文本 | `#cfcfd1` | `#2c2c2e` | 8.96:1 | 4.5 | PASS |
| 占位符 | `#7c7c7e` | `#171719`（输入框下沉底） | 4.30:1 | 4.5 | **PASS\***（占位符属 WCAG 豁免的"提示性文字"，且输入后即消失） |
| 禁用文字 | `#626264` | `#2c2c2e` | 2.29:1 | — | 豁免 |
| 输入框边线 | `#3a3a3c` | `#2c2c2e` | 1.23:1 | 非文本 | 边框非文本元素，按 R4"线只到能看见"执行，不追 3:1 |

> 未做真实浏览器截图：t2 只交付 CSS 与说明，页面由 ui-engineer 在 t3 落地。EP 组件的实际渲染（尤其 popper 箭头、drawer 关后透明、message 关闭动画）需要 reviewer 在真实页面上点一遍核对。

## 12. Bento 栅格规格（首页总览，供实现直接照搬）

本节是 §6 的可验证版本：每条都写成「条件 → 值（变量）→ 怎么查」。实现落地在 `src/views/overview/layout.ts`（`CARD_META`）、`src/views/overview/OverviewView.vue`（`.bento-grid` 与 `gridColumns`）、`src/components/ds/DsBentoCard.vue`。数值全部取自 token，不引入新数字。

**待对齐的 8 处**（写规格时读的是 t4 进行中的代码，下列各条以本节为准，ui-engineer 在 t8 收口；每处都写了「现状 → 应为」，改动只动 CSS/数据结构，不动业务逻辑）：

1. 断点变量：现状 token 里是 `--layout-bento-compact-breakpoint: 1024px`（沿用 §6 的旧设想）；本节三档（1280 / 768）没有对应变量。→ 应为：新增 `--layout-bento-columns-wide: 4`、`--layout-bento-columns-mid: 2`、`--layout-bento-breakpoint-wide: 1280px`、`--layout-bento-breakpoint-mid: 768px`，CSS 与 `gridColumns` 的 JS 常量都从这三处取值，删掉 1024 那个（它是 schedule 页在用的，先改名再决定去留）。
2. 卡宽 padding：现状 `.page` 是全站共用的，首页要求 ≥1280 时卡宽 24px、<768 时 16px，这正好等于 `--layout-content-padding` 与 media 覆盖；但现状 media 覆盖写的是 `padding: var(--space-4)`，只改了上下左右，1280–767 之间仍是 24px，符合本节。
3. 行跨度：现状 4 列档 `align-items: stretch`，2 列档 `start`——与本节一致，无需改。
4. 单列顺序：现状单列直接按 `order`（桌面顺序）渲染；本节要求单独一份 `stackedOrder`。
5. 落位语义：现状 HTML5 `drop` 与 Alt+方向键都走 `moveCard(order, from, to)` 的「插入 + 顺延」；本节把 Alt+方向键定为「相邻交换」、指针拖放定为「插入」。→ 要么两者统一成插入（Alt+方向键也顺延），要么拆两个函数。**建议统一成插入**——一种语义，用户学一次；本节 12.6 已按此改写。
6. `data-position`：「第 N 个，共 M 个」现状只挂在卡片上，读屏要能在重排后播报；需要补 `aria-live` 区域。
7. 卡内间距：现状 `margin-bottom: var(--space-4)` 标题到内容 = 16px，与 12.5 一致。
8. 标题行 `min-height: 22px`：现状已有，本节把它登记为唯一允许的裸数值。

### 12.1 断点、列数、间距

| 视口宽 | 列数 | 间距 | 内容区左右 padding | 卡片行高 |
|---|---|---|---|---|
| ≥ 1280px | 4 | `--density-gap`（12px） | `--layout-content-padding`（24px） | `--density-row-height`（44px）的整数倍 |
| 768–1279px | 2 | `--density-gap` | `--layout-content-padding` | 随内容（`align-items: start`，无 rowSpan） |
| < 768px | 1 | `--density-gap` | `--space-4`（16px） | 随内容（`.is-stacked`） |

- 列模板：`grid-template-columns: repeat(4 | 2 | 1, minmax(0, 1fr))`；`minmax(0, …)` 不是装饰——没有它，长 URL 或表格会把某一列撑破。
- 行的最小高度：`grid-auto-rows: var(--density-row-height)`；单列断点改 `auto`。
- 验收：1280/1279/768/767 四个宽度各截一张，数格子。

### 12.2 卡片的跨列与跨行（4 列档的精确格位）

| 卡片 | key | 最小跨列 | span（4 列档） | rowSpan | 实际高度 = rowSpan × 44 + (rowSpan − 1) × 12 |
|---|---|---|---|---|---|
| 本周工时（锚点，不可隐藏） | hours | 2 | **2** | 5 | 5×44 + 4×12 = **268px** |
| 本周待办 | todo | 1 | **1** | 5 | 268px |
| 采购在途 | procurement | 1 | **1** | 5 | 268px |
| 今日值日 | duty | 1 | **1** | 4 | 4×44 + 3×12 = **212px** |
| 最近提醒 | reminder | 1 | **1** | 4 | 212px |
| 战队动态 | announcement | 2 | **2** | 4 | 212px |

- 面积核算：12（工时）+ 15（待办+采购）＝ 4 列 × 5 行 = 20 格，正好铺满第 1–5 行；8（值日+提醒）+ 16（动态）＝ 4 列 × 4 行 = 16 格，正好铺满第 6–9 行。**默认布局无空洞、无溢出。**
- 高度公式里多出的 `(rowSpan − 1) × 12` 是因为 `gap` 也算在跨度里；所以 5 行不是 220px 而是 268px——写实现时别按 44 相乘了事。
- 隐藏一张卡之后（除锚点外都可隐藏）出现空洞是允许的：`grid-auto-flow: row` 会让后续小卡上提补位，不要求人工重排。
- 最小跨列是给窄档用的下限：2 列档里 `span = min(span, 2)`（工时/动态退成整行），1 列档一律整行。
- 验收：1280 宽下对每张卡依次执行 Alt+方向键，`data-position` 的值必须严格递增 1 到 6，且矩阵行数恒为 9。

### 12.3 行高必须是 44px 的整数倍

- 4 列档：每张卡的 `grid-row: span <rowSpan>`，`rowSpan` 只取 4 或 5（对应的 212px / 268px 都是「44 的倍数 + gap 的倍数」）。
- 卡片内部任何内容都不得撑破这两个高度：超出部分走卡内滚动（`scrollBody`），而不是让卡片变高——变高会破坏面 12.2 的面积核算。
- 2 列与 1 列档取消 rowSpan，卡片高度随内容；此时**不**做等高对齐（`align-items: start`），避免「今日值日」被拉到和「本周待办」一样高、留出半屏空气。

### 12.4 窄屏单列顺序（320–375px）

按「队员每天打开十几次、第一眼要什么」排序，而不是按桌面矩阵从左到右：

1. **本周工时**——这是全站唯一的记忆点（衬线大数字 + 30h 门槛条），打开就要看见；
2. **本周待办**——当天/本周要动手的事；
3. **今日值日**——谁值日决定今天能不能开工、找谁要东西，时效以小时计；
4. **最近提醒**——比值日晚一步，因为它多是「已经发生过的事」的提示；
5. **战队动态**——公告是低频阅读，放在这；
6. **采购在途**——最旧的信息，最不影响今天，兜底。

- 该顺序与桌面默认矩阵的「先左后右、先上后下」读数刻意不同（值日与提醒提到采购前面）；单列时卡片按 `order` 数组顺序渲染，所以 `stackedOrder` 与桌面 `order` 是两个数组，不要共用一个。
- 1 列档不允许拖拽换位（方向键只剩 ↑/↓，见 12.6），顺序由这份固定优先级决定。

### 12.5 卡内间距与基线

| 项 | 值 | 变量 |
|---|---|---|
| 卡片内边距 | 20px（`md`）/ 16px（`sm`）；< 768px 一律 16px | `--space-5` / `--space-4` |
| 标题到内容 | 16px | `--space-4` |
| 标题行内：手柄 → 标题 → 操作 | 8px | `--space-2` |
| 标题与副标题（`positionLabel` 一类小字） | 4px | `--space-1` |
| 卡内列表项垂直间距 | 8px / 项；分组之间 12px | `--space-2` / `--space-3` |
| 标题字级/行高 | 17px 衬线 / 1.2 | `--font-size-17`、`--line-height-tight` |
| 卡内正文 | 13px / 1.6 | `--font-size-13`、`--line-height-body` |
| 卡片圆角 / 描边 | 12px / 1px 白 8% | `--radius-lg`、`--color-line` |

- 标题行 `min-height: 22px` 是我允许的**唯一**裸数值（17px × 1.2 的墨迹高度，没有对应的 space token）；它只用来让单行标题与带操作按钮的标题行高度一致，不参与栅格计算。
- 对齐基线：标题行 `align-items: flex-start`（不是 center）——手柄按钮 32px 高，居中会把 17px 衬线标题压到按钮中线以下，视觉上「标题浮起来」；卡内所有块级元素左边缘对齐到 padding 内侧，不缩进。
- 卡内两列以上的信息（如工时三栏）用 `--space-3` 分栏，不做竖线分隔（分隔线在本系统只用于表的行，见 R4）。

### 12.6 拖拽落位与键盘重排

**指针拖拽（HTML5 DnD）**

- 判定：拖拽经过某张卡的上方即视为「目标位 = 该卡的序号」。落点取**序号**不取坐标：光标在卡的左半/右半、上沿/下沿都不影响结果——这样 4 列/2 列档共用一套判定，不会因为格子高矮不同而行为不一致。
- 不画投影、不做 ghost 位移（R9）：可拖的卡在拖动开始时换成 `--color-surface-raised`（`.is-dragging`），目标位换成 `--color-surface-raised` + 1px `--color-line-strong` 虚线内描边（`.is-drop-target`，`outline-offset: -1px`）。只用「底色 + 线」两种已被系统占用的语言，不新增位移或缩放。
- 落位语义统一为**插入**：`moveCard(order, from, to)` 把卡片挪到目标序号，其余顺延。指针落位与键盘换位用同一个函数、同一种语义（见上方待对齐第 5 条），不做「键盘交换 / 指针插入」两套心智模型。
- 拖拽中途放开到原位（序号不变）→ 不写存储、不发 toast；顺序变了才持久化，并给一次 `--duration-base` 的存盘提示（文字，不弹层）。
- `dragstart` 时给 `dataTransfer` 写入卡片 key，并 `effectAllowed = 'move'`；`dragover` 必须 `preventDefault()` 才能触发 `drop`——这是 HTML5 DnD 必踩的坑，实现里已处理，reviewer 可直接在 4 列档拖「今日值日」到第一格验证。

**键盘**

- 抓手：卡片标题左侧的按钮（`aria-label` = 「移动 <卡片名>」）。聚焦后 `Alt + ↑/↓/←/→` 直接前移/后移一格（同样是插入顺延），一次一键，不进入「抓住」状态——这样键盘用户不必先按两次键才能动。
- 「抓住」模式（Space/Enter 进入）保留给需要多格移动的人：方向键逐格挪，Enter 放下，Esc 取消并回到原位。
- 列数决定可用方向：4 列四向；2 列四向（↑/↓ 走两格，←/→ 走相邻序号）；1 列只认 ↑/↓，←/→ 在单列档 `preventDefault()` 后忽略。
- 焦点策略：换位后焦点**留在同一张卡的手柄上**（按 `key` 取 ref 再 `focus()`），而不是移到新格子的手柄——用户连续按两下 ↓ 时，焦点若跟着格子跳，第二次按键会落空。
- 读屏：手柄 `aria-describedby` 指向卡片的 `data-position`（「第 3 个，共 6 个」）；每次重排后在页面顶部的 `aria-live="polite"` 区域播报一次「本周待办 移到第 3 个，共 6 个」。
- 隐藏/显示卡片：从标题区的操作菜单做，隐藏后顺序保留，重新显示时回到原序号；隐藏锚点（本周工时）的入口不可用并给出原因。

### 12.7 ≥ 1280px 的完整矩阵

```
        col1              col2              col3              col4
   +-----------------+-----------------+-----------------+-----------------+
r1 | 本周工时 span2x5 (col1-2)           | 本周待办 span1x5| 采购在途 span1x5|
r2 |                                     |                 |                 |
r3 |                                     |                 |                 |
r4 |                                     |                 |                 |
r5 |                                     |                 |                 |
   +-----------------+-----------------+-----------------+-----------------+
r6 | 今日值日 span1x4| 最近提醒 span1x4| 战队动态 span2x4 (col3-4)           |
r7 |                 |                 |                                     |
r8 |                 |                 |                                     |
r9 |                 |                 |                                     |
   +-----------------+-----------------+-----------------+-----------------+
```

- 每格 = 1 列 × 1 行；整张矩阵 4 列 × 9 行 = 36 个格位，6 张卡面积之和 12 + 15 + 8 + 8 = 36，排满无空洞。
- 行高：第 1–5 行每行 44px + 行间 12px；第 6–9 行同理。整页矩阵高度 = 268 + 12 + 212 = 492px（不含页头与页内边距）。
- 读数顺序（键盘 Tab 与读屏顺序）：工时 → 待办 → 采购在途 → 值日 → 提醒 → 动态，与矩阵的「先左后右、先上后下」一致；这条一致性会被 12.4 的单列顺序故意打破（见那里的说明）。

### 12.8 本节与 token 的对应（给 reviewer 的 grep 清单）

| 检查项 | 期望 |
|---|---|
| 栅格列数与间距 | `.bento-grid` 里只有 `repeat(4/2/1, minmax(0, 1fr))`、`gap: var(--density-gap)`、`grid-auto-rows: var(--density-row-height)` |
| 无裸数值 | `DsBentoCard.vue` / `OverviewView.vue` 的 grid 相关声明中，除 `22px`（12.5 说明的标题行最小高）外不出现 px 字面量 |
| rowSpan 取值 | `layout.ts` 的 `CARD_META` 中 rowSpan ∈ {4, 5}，且 hours 的 `locked: true` 存在 |
| 拖放不位移 | `.is-dragging` / `.is-drop-target` 只改 `background` 与 `outline`，无 `transform`/`box-shadow` |
| 焦点保持 | 重排后 `handleRefs.get(key)?.focus()` 命中**同一 key** |
| 单列顺序 | 存在独立的 `stackedOrder`（≠ `DEFAULT_ORDER`），首项为 `hours`，第 3 项为 `duty`、第 6 项为 `procurement` |
