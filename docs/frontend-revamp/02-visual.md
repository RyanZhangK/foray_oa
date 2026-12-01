# 02 · 视觉、动效与无障碍规范

> 范围：`web/src/shared/styles/`、`web/src/shared/ui/`、`web/src/App.vue` 的视觉与交互层。
> 定位：改版（成员侧 5 页 + 管理中心）的视觉契约。**本文件不重复业务口径**，只回答「长什么样、怎么动、怎么被所有人（含键盘/读屏/触屏）用起来」。
> 本文所有结论基于对 `tokens.css`(178 行) / `base.css`(149) / `shell.css`(374) / `components.css`(254) / `element/index.css`(334) / `App.vue`(200) 与 6 个页面（合计 1994 行）的实测，对比度均为 WCAG 相对亮度公式现算值，不是估计。

---

## 0. 结论摘要（先看这 10 条）

1. **令牌层不需要重写，只需要补三组**：`--z-*`（消灭 900/40/35/30 魔法数）、`--c-border-strong` + `--c-focus`（现有描边 1.73:1、焦点环在主色按钮上 1.00:1，都达不到 3:1）、`--c-heat-0..4`（热力图色阶）。主色/中性色/字号/间距/圆角/阴影**一律沿用**，不引入新字体、不引入 Tailwind、不改阴影体系。
2. **补齐「容器层」是本次最大缺口**：现在有四套卡面（`.card` / `.module` / `el-card shadow="never"` / `.stat-tile`）和三套指标块写法，同一个「指标格」在三个页面被发明三次。新增 `PanelCard` / `StatTile` / `EmptyState` / `NoticeBar` 四个原语后，热力图、排行榜、时间线、设置分组全部变成内容而不需要新的卡面。
3. **四级提示必须现在就做**：`components.css:104-122` 只有 `.note-ok` / `.note-err` 两级，导致"成功"和"提醒"在视觉上无法区分，表单反馈只能二选一。定为 `ok / warn / error / info` 四级 + `inline / sticky` 两种形态。
4. **删掉整页入场动画**：`shell.css:287-303` 的 `@keyframes app-enter`（`opacity 0→1` + `translateY(6px)`）挂在 `.app-shell` 上，配合 `App.vue:41-44` 的 `ENTER_MIN_MS = 450` 人为延迟，是「整页入场动画」+「假加载」，同时违反两条硬约束。改为内容区 `opacity` 直接呈现，加载用骨架屏而不是转圈。
5. **断点只有两个数值、三个档位**：`≥1280` 桌面 / `900–1279` 平板 / `<900` 手机。理由：`900` 这个值已经被 `shell.css:310`、`components.css:236`、`element/index.css:329` 和两份测试硬编码，不能动；只新增 `1279` 一档。媒体查询条件必须写裸 px（CSS 变量不能出现在媒体条件里），但**条件内部的属性值可以用 `var()`**，所以 `--sidebar-w-md` 这种「档位令牌」是合法且推荐的。
6. **动效只允许解释因果**：导航/展开收起/筛选变化/拖拽落位/状态变化五类，统一 `120/200/300ms` + 三条既有曲线，不加新曲线。禁止项写成清单（含"骨架屏 shimmer 也是无限循环"这种容易漏掉的）。
7. **减弱动效走「双闸」而不是只靠 CSS**：令牌归零只管到我们自己写的 `transition`；Element 的弹窗动画、`el-loading` 旋转、`html{scroll-behavior:smooth}` 都需要单独的全局兜底规则。用户偏好与系统偏好**只有两态**（跟随系统 / 减弱），不提供"强制动画"开关。
8. **触控与对比度有 4 处现存硬伤**：`.logout` 36px（`shell.css:205`）、表格小按钮 30px、`--c-border` 1.73:1、焦点环在主色按钮上 1.00:1。前两条用「视觉 30 + 命中区 44」的伪元素扩边解决，后两条用新令牌解决。
9. **状态不能只靠颜色**：热力图给「图例 + 周合计数字 + 缺签退标记 + 表格视图」四重冗余；排行榜给「名次数字 + 数值 + 文字判定」；列表行左条（`.is-late/.is-soon`）降级为附加冗余，不得作为唯一编码。
10. **两处"看起来能用其实没接通"必须显式化**：迁入标签的 `:title`（`TaskPage.vue:179`、`ProjectPage.vue:145`、`SchedulePage.vue:152`）是 hover-only；通知铃、排行榜、多周热力图**后端尚无接口**。前者改成可点可聚焦的 `LegacyBadge`，后者默认不渲染并列出缺失端点，绝不放假数据。

---

## 1. 现有设计资产盘点

### 1.1 层叠顺序与文件职责（不可调整）

| 层 | 文件 | 行数 | 职责 | 约束 |
|---|---|---|---|---|
| L0 令牌 | `web/src/shared/styles/tokens.css` | 178 | 唯一数值来源：色/字/距/角/影/时长 | 裸色值只允许在这里存在 |
| L1 基线 | `base.css` | 149 | reset、`body` 排版、`.sr-only`、`:focus-visible`、排版工具类 | 无组件选择器 |
| L2 框架 | `shell.css` | 374 | `.app-shell / .app-sidebar / .topbar / .page-head / .page-body`、抽屉断点 | 只放布局骨架 |
| L3 组件 | `components.css` | 254 | `.card/.module/.stat-tile/.note-*/.row/.stack/.is-late...` | 通用组件类 |
| L4 桥接 | `element/index.css` | 334 | 把 `--el-*` 映射到令牌、Element 组件外观覆盖 | **必须最后**，否则被官方 `:root` 盖掉 |

导入顺序写在 `web/src/shared/styles/index.css`，被 `tests/test_element_theme.py` 精确断言：`imports[:4] == ["tokens.css","base.css","shell.css","components.css"]`、`imports[-1] == "element/index.css"`。

> **新增层的唯一合法插入点**：`components.css` 之后、`element/index.css` 之前。建议新增 `widgets.css`（热力图/排行榜/时间线/设置分组/管理中心）——放这里既满足测试的两个断言，又避免把 254 行的通用层撑成 800 行。
> 但注意 `tests/test_design_system.py` 的 `LAYERS` 只含 `base/shell/components`，**新文件不在裸色值/圆角检查范围内**，实现时必须把 `widgets.css` 加进 `LAYERS`，否则新文件可以肆无忌惮地写 `#fff`，令牌体系当场破功。

### 1.2 令牌清单（实测 + 对比度）

#### 颜色 · 中性面

| 令牌 | 值 | 用途 | 对 `--c-white`(卡) | 对 `--c-paper`(画布) |
|---|---|---|---|---|
| `--c-white` | `#171F2C` | 卡片/侧栏/弹窗底 | — | 1.15 |
| `--c-paper` | `#0D1219` | 画布 | 1.15 | — |
| `--c-surface` | `#212A3A` | 表头、次级面 | 1.15 | 1.32 |
| `--c-hover` | `#1F2836` | hover 底 | 1.12 | 1.29 |
| `--c-active` | `#283345` | 选中底 | 1.30 | 1.49 |
| `--c-hidden` | `#232D3E` | 卡片描边 | 1.20 | 1.37 |
| `--c-divider` | `#2A3448` | 分割线 | 1.33 | 1.52 |
| `--c-border` | `#3A4560` | 控件描边 | **1.73 ✗** | 1.97 |

> **`--c-border` 不合格**：WCAG 1.4.11 要求「必要 UI 组件的视觉边界」≥ 3:1。输入框/下拉/复选/次级按钮的 1px 描边在深色卡上只有 1.73:1，低视力用户在强光下会"看不见边界"。
> **整改**：新增 `--c-border-strong`，只给**可交互控件边界**用；`--c-border` 降级为**装饰性规则线**（不承载信息的分组线），并规定「承载分组信息时必须同时有文字标签」。

| 候选 | 对卡 | 对画布 | 对 surface | 结论 |
|---|---|---|---|---|
| `#63719B` | 3.44 | 3.91 | 3.00 | **采纳**，三面皆 ≥3:1 |
| `#5E6C93` | 3.19 | 3.62 | 2.77 | 否（surface 上不合格） |

#### 颜色 · 文字梯度

| 令牌 | 值 | 用途 | 对卡 | 对 surface |
|---|---|---|---|---|
| `--c-ink` | `#E9EEF7` | 正文 | 14.22 | 12.57 |
| `--c-ink-2` | `#D6DEEA` | 强调正文 | 12.21 | 10.79 |
| `--c-text-2` | `#C4CDDB` | 次级正文 | 10.33 | 9.13 |
| `--c-text-3` | `#A6B1C3` | 说明文字 | 7.64 | 6.75 |
| `--c-text-4` | `#7C8798` | 元信息 12px | 4.55 | **3.96 ✗** |
| `--c-muted` | `#6B7688` | 禁用态 | 3.60 | 3.18 |

> **两条使用纪律**：① `--c-text-4` 只允许出现在 `--c-white` 或 `--c-paper` 上，**禁止出现在 `--c-surface` 表头/次级面板内**（3.96:1 不合格）；② `--c-muted` 只用于禁用控件，不得用于"我们不想让它太显眼"的说明文字。

#### 颜色 · 主色双角色（这是本设计系统最容易被新同学写错的地方）

| 令牌 | 值 | 角色 | 实测 |
|---|---|---|---|
| `--c-primary` | `#5468E8` | **填充**（按钮底、进度条、选中块） | 白字/它 = 4.64 ✓；它/卡 = 3.56 |
| `--c-primary-text` | `#93A7FF` | **文字**（链接、19px 以下强调、图标） | 对卡 7.26 ✓、对画布 8.24 ✓ |
| `--c-primary-soft` | `#232C4A` | 主语块浅底 | — |
| `--c-primary-faint` | `#1B2237` | 模块头渐变起点 | — |
| `--c-primary-line` | `#33406E` | 主色系描边 | 1.65 |
| `--c-primary-ink` | `#FFFFFF` | 填充上的字 | 4.64 ✓ |

> **纪律**：`--c-primary` **禁止当文字色**（3.56:1，正文不合格）；`--c-primary-text` **禁止当填充底配白字**。两者不可互换，`tokens.css:36-46` 的注释已写明，但页面里仍有 `style="color: var(--c-primary)"` 的风险，评审时按此条扫。

#### 颜色 · 语义

| 语义 | 字色 | 浅底 | 描边 | 字/底 | 字/卡 |
|---|---|---|---|---|---|
| ok | `#5FCE8F` | `#14291C` | `#2A5338` | 7.85 | 8.44 |
| warn | `#E8B263` | `#33240F` | `#5E451B` | 7.84 | 8.65 |
| danger | `#FF8078` | `#351614` | `#5E2723` | 6.75 | 6.79 |
| info | `#74B8EC` | `#102333` | `#1F425E` | 7.49 | 7.73 |

四级色全部 ≥6.7:1，**可以直接承载文字**，不需要额外加深。

#### 结构 / 间距 / 圆角 / 阴影 / 动效

| 类别 | 令牌 | 值 |
|---|---|---|
| 布局 | `--sidebar-w` `--topbar-h` `--page-max` `--page-pad-x` `--drawer-max` | `220px` `56px` `1320px` `32px` `320px` |
| 无障碍 | `--tap-min` `--touch-font` `--focus-ring` `--focus-offset` | `44px` `16px` `2px` `2px` |
| 间距 | `--sp-1..9` | `4/8/12/16/20/24/32/40/56` |
| 圆角 | `--radius` `-sm` `-xs` `-lg` `-pill` | `8 / 6 / 3 / 12 / 999px` |
| 阴影 | `--shadow-sm` `-md` `-lg` | 纯黑多层，深底只做"压实"不做"发光" |
| 动效时长 | `--t-fast` `-base` `-slow` `-entrance` `-nav` | `120 / 200 / 300 / 240 / 220ms` |
| 曲线 | `--ease-out` `-soft` `-accelerate` | `(.22,.61,.36,1)` / `(.4,0,.2,1)` / `(.3,0,1,1)` |

> `-entrance` 240ms 与 `-nav` 220ms 语义重复，本次**保留名称**（测试断言 reduce 块里必须出现这 5 个变量）但**限制使用场景**：`-entrance` 只给"内容块首次出现"，`-nav` 只给侧栏当前项与页头切换。

### 1.3 原子类清单（可直接复用，不要另起名）

| 类 | 定义位置 | 作用 | 备注 |
|---|---|---|---|
| `.card` | `components.css:10` | 主卡面：white 底 + 1px hidden 边 + radius-lg + shadow-md + pad 24 | 页面唯一"大容器" |
| `.card.liftable` | `components.css:18-28` | hover 抬升 `translateY(-2px)` | **不违反"hover 位移 ≤2px"**，但仅限指针设备 |
| `.module` / `.module-head` / `.module-body` | `components.css:30-36,38-56` | 卡内分区（带渐变头） | shadow-sm，用于卡内二级块 |
| `.module-title` | `components.css:65` | 18px/700 区块标题 | 三级标题统一 |
| `.module-eyebrow` | `components.css:58` | 10px 大写主色小标 | 仅"OPERATIONS"类装饰，不进语义 |
| `.t-sm` | `components.css:72` | 12px `--c-text-3` | 说明文字 |
| `.t-sub` | `components.css:77` | 12px `--c-text-4` | 元信息（勿放 surface 上） |
| `.t-micro` | `base.css:111` | 11px `--c-text-4` | 表单提示 |
| `.t-wide` | `base.css:116` | 大写 + 字距 | 列头/眉标 |
| `.t-num` | `base.css:121` | tabular-nums | **所有数字列必须用** |
| `.t-mono` | `base.css:126` | 等宽 | 编号/哈希 |
| `.t-name` | `base.css:131` | 主名称（15px/600 ink） | 列表主标题 |
| `.muted` | `base.css:136` | `--c-muted` | 仅禁用态 |
| `.t-primary` | `components.css:83` | 主色文字 + hover 下划线 | 链接唯一写法 |
| `.page-no` | `components.css:96` | 14px `--c-text-4` 编号 | 页头编号 |
| `.note-ok` / `.note-err` | `components.css:104-122` | 两级提示 | **待升级为四级**，见 2.2 |
| `.row` / `.stack` / `.grow` / `.spacer` / `.row-between` / `.page-stack` | `components.css:125-161` | 布局 | 页面里 8 处 `style="gap: 6px"` 应改 `.stack.tight` |
| `.is-late` / `.is-soon` | `components.css:166,170` | 行左 2px 内阴影 | 仅 `row-class-name` 用，见 5.5 |
| `.ov-label` / `.stat-tile` / `.stat-value` / `.stat-foot` | `components.css:176-198` | 指标块 | **与 `.wb-focus-tile`、`.ov-tile` 重复**，见 2.3 |
| `.tbl-foot` / `.tbl-count` | `components.css:220-226` | 表格脚注 | 分页/计数统一 |
| `.sr-only` | `base.css:92-102` | 视觉隐藏、读屏可读 | 全局唯一 |
| `.signal-bar` | `base.css:45` | 顶部 3px 信号条 | `aria-hidden`，纯装饰 |

### 1.4 组件层现状（只有 3 个，接口偏弱）

| 组件 | 现有接口 | 问题 |
|---|---|---|
| `FormDialog.vue` (48 行) | `props{open,title,busy?,error?,submitText?}`；`emit submit/cancel` | 宽度硬编码 `600px`（375px 屏溢出）；无成功态；无"首错聚焦"；`destroy-on-close` 与"失败后保留输入"**不冲突但需要确认草稿在父层** |
| `DeleteButton.vue` (44 行) | `props{path,label}`；`emit deleted / failed(message)` | 无 `aria-label`；小号按钮 30px 低于触控下限；确认文案无"删除 X 影响 Y 条"这类后果说明 |
| `tag.ts` (40 行) | `TagKind`、`statusTagType(row)`、`priorityOf`、`priorityTagType` | 纯映射函数，无 `aria`；P0..P2 只用颜色区分（见 5.5，需加"优先级 P0"文字或图标） |

---

## 2. 缺失与冲突

### 2.1 新 IA 需要的组件（按优先级）

| 优先级 | 组件 | 服务于 | 现状 |
|---|---|---|---|
| P0 | `PanelCard` | 工作台卡片、设置分组、管理中心面板 | `.card` 可代，但缺 header/footer 槽与"拖拽态" |
| P0 | `NoticeBar`（四级） | 全部表单反馈、接口失败 | 只有两级 `.note-*` |
| P0 | `EmptyState` | 7 处 `el-empty` 各写参数 | 无统一文案规范（"暂无数据" vs "还没有…" 混用） |
| P0 | `LegacyBadge` | 替换 3 处 hover-only `:title` | 不存在，且受测试字符串约束 |
| P1 | `DragHandle` + 卡片排序 | 工作台卡片布局 | 无拖拽库；**布局持久化后端也没有** |
| P1 | `StatTile` | 三套指标块合并 | 存在 3 份实现 |
| P1 | `Heatmap` | 考勤多周 | **后端无聚合接口** |
| P1 | `RankList` | 考勤排行 | **后端无接口** |
| P1 | `NotifyDrawer` + 铃 | 通知中心 | **后端无接口**，默认关闭 |
| P2 | `Timeline` | 采购审批流水（已有数据）、操作审计 | 无 |
| P2 | `AdminTabs` | 管理中心 5 个标签 | 无 |
| P2 | `SegmentedControl` | 周切换（现为 `el-button-group`）、筛选 | 无 |
| P2 | `SkeletonCard` | 替代 `v-loading`（10 处） | 无 |

### 2.2 组件接口签名（实现时按此写，不得自行增删必填项）

```ts
// ── PanelCard.vue ────────────────────────────────────────────────
interface PanelCardProps {
  title?: string;
  eyebrow?: string;            // 10px 大写装饰，不进无障碍树
  tone?: "plain" | "ok" | "warn" | "danger" | "primary"; // 左侧 3px 语义条
  dense?: boolean;             // pad 24 → 16，只给工作台格子
  draggable?: boolean;         // 打开拖拽把手
  loading?: boolean;           // 骨架屏，不用 v-loading 转圈
}
// slots: default / actions（右上）/ footer（脚注，含 tbl-foot）
// a11y: <section aria-labelledby>，title 生成 id；dense 不影响语义

// ── StatTile.vue ────────────────────────────────────────────────
interface StatTileProps {
  label: string;               // 12px，必填
  value: number | string;      // 28px tabular
  unit?: string;
  hint?: string;               // 12px，可为空
  tone?: "neutral" | "ok" | "warn" | "danger";
  to?: string;                 // 有 href 时渲染为 <a class="stat-link">
}
// a11y: 输出 <div role="group" aria-label="{label} {value}{unit}">{...}</div>
//       值变化时不自动播报（避免列表页吵），仅工作台首屏用 aria-live polite

// ── NoticeBar.vue（四级提示） ──────────────────────────────────
type NoticeTone = "ok" | "warn" | "error" | "info";
interface NoticeBarProps {
  tone: NoticeTone;            // 必填
  text: string;                // 必填
  detail?: string;             // 第二行，弱化色
  variant?: "inline" | "sticky"; // inline=文档流；sticky=卡顶吸附，仅错误用
  dismissible?: boolean;
  role?: "status" | "alert";   // 缺省: error→alert，其余→status
}
// a11y: 图标 + 文案 + 颜色三重编码；不允许只换颜色

// ── EmptyState.vue ─────────────────────────────────────────────
interface EmptyStateProps {
  title: string;               // 必填，"还没有日程" 而非 "暂无数据"
  desc?: string;
  actionText?: string;         // 有则渲染按钮
  reason?: "empty" | "filtered" | "no-permission" | "unsupported";
  missingApi?: string;         // reason==="unsupported" 时必填，如 "GET /foray/attendance/heatmap"
}
// a11y: reason==="no-permission" 时必须给"申请权限"的出口文案，不能只有一句"无权访问"
//       真没后台数据时用 reason="unsupported" + missingApi，禁止编造示例数字

// ── LegacyBadge.vue（替换 :title） ─────────────────────────────
interface LegacyBadgeProps { legacyId: string }
// 渲染 <el-popover trigger="click" placement="bottom"> 内含文本
//   「旧飞书记录 {legacyId}」 + 复制按钮
// 触发元素必须是 <button type="button" class="legacy-badge" aria-label="旧飞书记录 {legacyId}，点击查看">
// 注意：源码必须保留「旧飞书记录」这 5 个字（tests/test_frontend_contract.py 断言）

// ── DragHandle.vue ─────────────────────────────────────────────
interface DragHandleProps {
  label: string;               // 卡片标题，用于 aria-label="拖动「本周工时」"
  index: number; total: number;
  disabled?: boolean;          // 手机档默认 disabled（改为菜单项排序）
}
// emit: pick / move(delta) / drop / cancel
// a11y: <button aria-label>，Space 拿起/放下、↑↓ 移动、Esc 取消；
//       每步 aria-live 播报「「本周工时」已移到第 2 位，共 6 张」

// ── Heatmap.vue ────────────────────────────────────────────────
interface HeatmapProps {
  weeks: Array<{ weekStart: string; days: Array<{ date: string; hours: number; state: "normal" | "leave" | "missing-out" | "absent" | "future" }> }>;
  legend?: boolean;            // 默认 true
  view?: "grid" | "table";     // 用户可切「表格视图」，默认 grid
}
// emit: cell-click(date)
// a11y: 容器 role="grid"；每格 role="gridcell" tabindex（roving），
//       aria-label="7月14日 周一 8.5 小时 正常"
//       真值来源缺失时（后端无聚合）父层传空数组 → 渲染 EmptyState(reason="unsupported")

// ── RankList.vue ───────────────────────────────────────────────
interface RankListProps {
  items: Array<{ id: string; name: string; value: number; unit: string; verdict: "pass" | "fail" | "none" }>;
  max?: number;                // 条长分母，默认取 max(value)
  showRank?: boolean;          // 默认 true（名次数字是"非颜色编码"的一部分，别关）
}
// a11y: <ol> + <li>；名次用真实文字 "1."；条为 aria-hidden 装饰

// ── Timeline.vue ───────────────────────────────────────────────
interface TimelineItem {
  id: string; at: number; actor: string;
  verb: string;              // "通过" / "驳回"
  conclusion?: string;       // 审批结论
  note?: string;
}
interface TimelineProps { items: TimelineItem[]; dense?: boolean }
// 采购 approve-logs 已有结论/意见/操作人/时间，可直接接

// ── SettingsGroup.vue ──────────────────────────────────────────
interface SettingsGroupProps { title: string; desc?: string; anchor: string }
// 渲染 <section id="{anchor}"><h2>…</h2>… 的 <dl> 行式设置项
// a11y: 每组一个 h2（供目录跳转），行标签用 <dt>，控件用 <dd>

// ── AdminTabs.vue ──────────────────────────────────────────────
interface AdminTabItem { key: string; label: string; enabled: boolean; missingApi?: string }
// 5 个标签：组织与成员 / 角色与权限 / 审批配置 / 通知发布 / 操作审计
// 仅 enabled 的标签可进入；未开通的标签用 aria-disabled + 角标「待后端支持」，
// 点进去是 EmptyState(reason="unsupported")，不是禁用按钮（禁用按钮不解释原因）
```

### 2.3 必须补的令牌（可直接追加到 `tokens.css`，值已验算）

```css
:root {
  /* ── 层级（替换 base.css:45 的 900、shell.css:33 的 40、:341 的 35、:150 的 30） ── */
  --z-base: 0;
  --z-sticky: 30;          /* .topbar */
  --z-drawer-backdrop: 35; /* .side-backdrop */
  --z-sidebar: 40;         /* .app-sidebar */
  --z-drawer: 45;          /* el-drawer / 通知中心 */
  --z-modal: 50;           /* el-dialog */
  --z-popover: 60;         /* el-popover / el-select 下拉 */
  --z-toast: 70;           /* el-message */
  --z-signal: 900;         /* .signal-bar 装饰条，永远最上 */

  /* ── 断点镜像（CSS 媒体条件不能写变量，这里只给 JS/matchMedia 与文档用） ── */
  --bp-lg: 1280px;
  --bp-md: 900px;

  /* ── 平板档尺寸（供 1279 媒体查询内部使用） ── */
  --sidebar-w-md: 192px;
  --page-pad-x-md: 24px;
  --card-pad-md: 20px;

  /* ── 手机档尺寸 ── */
  --card-pad-sm: 16px;
  --drawer-w-mobile: min(320px, 84vw);

  /* ── 边界与焦点（WCAG 1.4.11 / 2.4.11） ── */
  --c-border-strong: #63719B; /* 卡 3.44 / 画布 3.91 / surface 3.00，可交互控件专用 */
  --c-focus: #C7D2FF;         /* 卡 11.11 / 画布 12.61 / 主色填充 3.12，单环全场景达标 */

  /* ── 热力图色阶（对卡 1.05 / 1.37 / 1.97 / 3.56 / 7.26） ── */
  --c-heat-0: #1B2237;
  --c-heat-1: #28345C;
  --c-heat-2: #3A4A86;
  --c-heat-3: #5468E8;
  --c-heat-4: #93A7FF;

  /* ── 拖拽与抽屉（新增时长，必须同时在 reduce 块归零） ── */
  --t-drag: 160ms;
  --t-drawer: 260ms;
  --t-toast: 180ms;
  --t-exit: 140ms;
}
```

新增令牌**不破坏任何现有断言**：`--radius` 系列未动、`--c-primary`/`--c-paper`/`--c-ink`/`--accent` 未动、裸色值仍只在 `tokens.css` 出现。但 `--t-drag/--t-drawer/--t-toast/--t-exit` 必须补进 reduce 块（见 4.4），否则减弱动效时这四条会残留。

### 2.4 重复与失效样式（实现时按此合并，别再加第五套）

| 现象 | 位置 | 处置 |
|---|---|---|
| **四套卡面** | `.card`(components.css:10)、`.module`(30)、`el-card shadow="never"`(Overview/Workbench)、`.stat-tile`(189) | 统一到 `PanelCard`（= `.card` + 槽）+ `el-card` 仅允许出现在**不参与设计的临时页面** |
| **三套指标块** | `.stat-tile`(189-198)、`.wb-focus-tile`(WorkbenchPage.vue:167-190)、`.ov-tile`+`.ov-no`(OverviewPage.vue:93-103) | 合并为 `StatTile.vue`，字号只保留两档：`28px`（主）/`20px`（次） |
| **五套弱化文字** | `.t-sm`/`.t-sub`/`.muted`/`.ov-label`/`.t-micro` + 6 处内联 `style="color: var(--c-text-3)"` | 保留 `.t-sm/.t-sub/.t-micro`，删 `.ov-label`（并入 `.t-sm`），内联 color 全部删除 |
| **`.kv` 无定义** | `AttendancePage.vue:98,102,106,112,116` 用了 5 次，全站 CSS 无此规则 | 改 `<dl class="kv">` 并在 `widgets.css` 定义（dt 12px text-3 / dd 15px ink） |
| **`.hint` 局部定义** | 仅 `ProcurementPage.vue:313` scoped | 提升为全局 `.hint`（12px text-3 + 行高 1.55） |
| **`style="gap: 6px"`** | Workbench/Task/Project/Schedule/Procurement 各 1–2 处 | 新增 `.stack.tight{gap:6px}` / `.row.tight{gap:6px}` |
| **z-index 魔法数** | `base.css:45`(900)、`shell.css:33`(40)、`shell.css:150`(30)、`shell.css:341`(35) | 全部换 `--z-*` |
| **弹窗固定宽** | `WorkbenchPage.vue:138`(520)、`TaskPage.vue:226`(520)、`ProcurementPage.vue:238`(560)、`FormDialog.vue:26`(600) | 改 `useBreakpoint()` + `:fullscreen`（见 3.5），删除硬编码 width |
| **表格固定列宽合计超屏** | `ProcurementPage.vue:171-210` 合计 **1028px**；`ProjectPage.vue:140-175` 858px；`TaskPage.vue` 806px | 见 3.4 的字段优先级规则 |

### 2.5 与硬约束冲突的现存项（必须改，且是评审的可判定项）

| # | 现状 | 位置 | 冲突 | 处置 |
|---|---|---|---|---|
| 1 | `@keyframes app-enter` + `.app-shell` 240ms 整页淡入位移 | `shell.css:287-303` | 「不做整页入场动画」 | 删除应用级 keyframes；内容区首帧即最终态 |
| 2 | `ENTER_MIN_MS = 450` 人为延时等 loading | `App.vue:41-44` | 「不用假数据/假状态冒充」 | 删除；加载态改骨架屏 |
| 3 | 10 处 `v-loading`（Element 转圈，无限旋转） | 各页面 | 「不新增无限循环动画」 | 列表/卡片改 `SkeletonCard`；仅"提交中"按钮允许短时旋转（非无限，随请求结束停止） |
| 4 | `html{scroll-behavior:smooth}` 无 reduce 守卫 | `base.css:22` | 尊重 prefers-reduced-motion | 加全局 reduce 覆盖（见 4.4） |
| 5 | `.logout` 高 36px | `shell.css:205` | 触控 ≥44px | 手机档 44px；桌面保留 36 视觉 + 伪元素扩命中区 |
| 6 | 迁入标签 `:title` 仅 hover | `TaskPage.vue:179`、`ProjectPage.vue:145`、`SchedulePage.vue:152` | 移动端不可达 / hover-only | `LegacyBadge`（click + 可聚焦） |
| 7 | 焦点环 `--c-primary`，与主色按钮同色 | `base.css:107` | 焦点不可见（1.00:1） | 改 `--c-focus` |
| 8 | 控件描边 `--c-border` 1.73:1 | `element/index.css` 各输入 | 1.4.11 需 3:1 | 改 `--c-border-strong` |
| 9 | 页面零 `aria-*`（仅 App.vue 有 6 处） | 9 个页面 | 语义缺失 | 见第 5 节清单 |
| 10 | 无 skip-link；无路由切换播报 | `App.vue` | 2.4.1 / 4.1.3 | 追加 |

---

## 3. 响应式断点策略

### 3.1 三档定义

| 档位 | 宽度 | 媒体查询（桌面优先，向下覆盖） | 典型设备 |
|---|---|---|---|
| 桌面 Desktop | `≥1280px` | 无（基础态） | 1920/1440 笔电外接 |
| 平板 Tablet | `900–1279px` | `@media (max-width: 1279px)` | 1024 iPad 横、1280 小笔电 |
| 手机 Mobile | `<900px` | `@media (max-width: 900px)` | 390/412/768 竖屏 |

**为什么是这两个值**：`900` 已被四处硬编码（`shell.css:310`、`components.css:236`、`element/index.css:329`，以及两份测试的字符串断言），是事实标准；`1280` 是 `--page-max:1320` 减去最小呼吸空间的下界，也是"220px 侧栏 + 两列 320px 卡"能共存的最低宽度。
**为什么不能只写一个断点**：`1279` 与 `900` 之间如果沿用桌面布局，1024px 屏上会出现「220 侧栏 + 1028px 采购表」横滚；如果直接用 900 的抽屉布局，1024 屏又浪费左侧 200px。两档是必要的最小集。

> **实现注意**：媒体条件里不能写 `var(--bp-md)`（CSS 不支持变量进媒体条件）。所以条件写裸 `900px`/`1279px`，**条件内部的属性值可以用变量**（`.app-shell{grid-template-columns:var(--sidebar-w-md) 1fr}` 合法）。`--bp-*` 只给 JS（`matchMedia`）与文档用，避免两套数值漂移。

### 3.2 各表面在三档下的行为

| 表面 | 桌面 ≥1280 | 平板 900–1279 | 手机 <900 |
|---|---|---|---|
| **侧栏** | 常驻 `220px`；分组标签 + 编号 + 名称 | 常驻 **`192px`**：保留编号+名称，隐藏 `.side-nav-label`（分组靠间距区分） | 抽屉 `min(320px,84vw)`，`translateX(-100%)`，220ms `--ease-out`；遮罩 `--c-scrim-soft`；打开时焦点移入首个链接、Esc 关闭、关闭后焦点回到菜单键 |
| **页头** | `.page-head` pad `32/32/20`；byline + 24px 标题 + desc 三级 | pad `24/24/16`；标题 `22px` | pad `20/16/12`；标题 `20px`；desc 最多 2 行省略；`.topbar-chip` 隐藏（现状已如此） |
| **内容宽** | max `1320px`，左右 pad `32` | max `100%`，pad `24` | pad `16` |
| **卡片网格** | `repeat(auto-fit,minmax(320px,1fr))`，通常 2–3 列 | `minmax(280px,1fr)`，2 列 | 单列，`.card` pad 16 |
| **表格** | 全列 | **隐藏次级列**（编号/创建人/地点/主责组），保留 4–5 列 | **转卡片列表**（规则见 3.4），每行 72–96px 高 |
| **热力图** | 12 周 × 7 行网格，格 14px + 3px 缝 | 8 周，外层横向滚动，日标签 sticky 左 | 6 周，横向滚动 + 首列「周一…周日」sticky；顶部图例折成两行 |
| **弹窗** | `min(640px, 100vw - 64px)`，`align-center` | `min(560px, 100vw - 48px)` | **全屏 sheet**：`fullscreen`，`100dvh`，头部/底部 actions sticky，圆角 0 |
| **抽屉** | 右侧 `380px` | 右侧 `360px` | 全屏（`100%`），从下往上更自然时可用 `direction="btt"` |
| **顶栏** | 56px；面包屑 + chip + 用户 + 退出 | 56px；隐藏 chip | 56px（保持触控高度）；面包屑只留「当前页」；菜单键 44×44 |
| **设置页** | 左目录 `200px` + 右内容（`SettingsGroup` 多组） | 目录折叠为顶部横向 `SegmentedControl` | 单列，每组标题吸顶 |
| **管理中心** | 顶部 5 标签 + 面板 | 标签横向滚动 | 标签横向滚动（不换行折叠，避免"5 个挤成 2 行"） |

### 3.3 断点归属文件（谁写哪一段）

| 文件 | 负责的断点 | 内容 |
|---|---|---|
| `tokens.css` | 仅 `prefers-reduced-motion` 一个 `@media` | 档位令牌值；**不放宽度断点** |
| `shell.css` | `1279`（新增）+ `900`（已有 310-365 保留改造） | `.app-shell` 列宽、侧栏常驻/抽屉、页头与内容内距 |
| `components.css` | `900`（已有 236-247，**测试要求此字符串必须存在**） | 卡面内距、`--touch-font`、行→卡基础样式 |
| `widgets.css`（新增） | `1279` + `900` | 热力图列数/滚动、排行榜密度、时间线、设置分组、管理中心标签 |
| `element/index.css` | `1279`（新增）+ `900`（已有 329-335） | 弹窗/抽屉尺寸、表格列隐藏、`--el-component-size` |

代码骨架（不要自创写法）：

```css
/* shell.css 结尾，紧接现有 900 块之前 */
@media (max-width: 1279px) {
  .app-shell { grid-template-columns: var(--sidebar-w-md) 1fr; }
  .side-nav-label { display: none; }
  .page-head { padding: var(--page-pad-x-md) var(--page-pad-x-md) var(--sp-4); }
  .page-body { padding: var(--sp-5) var(--page-pad-x-md) var(--sp-7); }
  .card { padding: var(--card-pad-md); }
}

/* widgets.css */
@media (max-width: 900px) {
  .heatmap-scroll { overflow-x: auto; -webkit-overflow-scrolling: touch; }
  .heatmap-scroll .heatmap-day { position: sticky; left: 0; background: var(--c-white); z-index: 1; }
}
```

### 3.4 表格 → 卡片列表的降级规则（不靠"列隐藏"硬扛）

表格在 `<900px` 一律换成卡片列表，字段按优先级取舍，避免"横向滚动到第 7 列才能点删除"：

| 优先级 | 内容 | 说明 |
|---|---|---|
| P0（必显示） | 主标题（`.t-name`）、状态标签、主操作 | 主操作：详情/审批，删除收进「更多」菜单 |
| P1（次行） | 时间/金额/截止（`.t-num` 右对齐） | 最多 2 个，超出进详情 |
| P2（折叠） | 编号、创建人、主责组、地点、项目 | 点卡片展开或进详情弹窗 |

结构约束：整卡可点 = 进详情；卡内按钮全部 `@click.stop`；触控高度 ≥44px；`role="listitem"` 包在 `role="list"` 里，**不要**用 `div` 数组直出（读屏会失去条数）。

### 3.5 弹窗/抽屉的实现方式（不用 CSS 硬改 Element 内联 width）

`el-dialog` 的 `width` 会渲染成行内样式，CSS 覆盖必须 `!important`，属于脏手法。改用单一来源的响应式判定：

```ts
// web/src/shared/ui/useBreakpoint.ts（新增，唯一断点真值源）
export type Tier = "desktop" | "tablet" | "mobile";
// 用 matchMedia("(max-width: 1279px)") 与 "(max-width: 900px)" 两个 MQL，
// 返回 ref<Tier>，并注册 change 监听 + onScopeDispose 清理。
```

- `FormDialog`：`<el-dialog :fullscreen="tier === 'mobile'" :width="tier === 'desktop' ? '640px' : '560px'" align-center>`；手机档 `fullscreen` 时 Element 自动 100% 宽高。
- `el-drawer`：`:size="tier === 'mobile' ? '100%' : '380px'"`。
- 详情类弹窗同理。**禁止**任何 `width="520px"` 字面量。

---

## 4. 动效规范

### 4.1 原则

1. **只做解释性动效**：动画只回答"发生了什么、从哪来、到哪去"。不加"让页面显得高级"的动效。
2. **短于 300ms**：超过 300ms 的动效必须能被打断（`transition` 而非 `animation`），否则视为阻塞。
3. **一屏一次**：同屏最多 1 组动效同时发生；列表不做逐项 stagger。
4. **进入快、退出更快**：进入用 `--ease-out`，退出用 `--ease-accelerate`，退出时长约为进入的 60%。

### 4.2 允许清单（穷举，不在表内的一律不通过评审）

| # | 场景 | 属性 | 时长 | 曲线 | 触发点 | 可中断 | 备注 |
|---|---|---|---|---|---|---|---|
| M1 | 侧栏导航项状态 | `background-color, color, border-color` | `--t-base` 200ms | `--ease-soft` | hover / `aria-current` 变化 | 是 | 现 `shell.css:126` 已实现，保留 |
| M2 | 页头标题与编号切换 | `opacity` 0→1（仅内容，不含整页） | `--t-nav` 220ms | `--ease-out` | hash 路由切换后 | 是 | **替换** `app-enter` 整页动画 |
| M3 | 展开/收起（设置分组、审批详情、筛选项） | `grid-template-rows 0fr→1fr` + `opacity` | `--t-base` 200ms | `--ease-out` | 点击 | 是 | 用 grid 技巧而非 `max-height`，避免跳变 |
| M4 | 抽屉进出 | `transform: translateX` | `--t-drawer` 260ms 进 / `--t-exit` 140ms 出 | `--ease-out` / `--ease-accelerate` | 菜单键、Esc、遮罩点击 | 是 | 遮罩 `opacity` 同步 |
| M5 | 弹窗进出 | `opacity` + `translateY(8px→0)` | 240 / 140ms | `--ease-out` / `--ease-accelerate` | 打开/关闭 | 是 | 现 `element/index.css:206-243` 已实现，保留但把 240 换成 `--t-entrance` |
| M6 | 筛选变化（周切换、只看逾期） | 旧内容 `opacity` 1→0.4 + 新内容 0→1 | `--t-fast` 120ms ×2 | `--ease-soft` | 参数变更 | 是 | 表格用 `opacity` 不用骨架闪 |
| M7 | 拖拽落位 | `transform: translate` 占位移动 | `--t-drag` 160ms | `--ease-out` | `dragover` 计算出新位置 | 是 | 仅指针设备；键盘移动用 0ms（瞬时）或无动画 |
| M8 | 状态变化（打卡成功、审批通过） | `background-color` 闪一下（`--c-primary-soft`→透明） | `--t-slow` 300ms | `--ease-soft` | 接口成功 | 是（一次性，非循环） | **只在被改动的行/块上**，不做全页高亮 |
| M9 | 骨架屏呼吸 | `opacity` 0.45→0.75 | 1.2s，`animation-iteration-count: 1` | `--ease-soft` | 数据未到 | 是 | **不做 shimmer 扫光**（无限循环）；减弱动效下直接静态 |
| M10 | 提交中按钮 | 旋转 | 随请求时长 | linear | 提交中 | 是（请求结束即停） | 唯一允许的 `animation-iteration-count: infinite` 例外，但需在 reduce 下停转 |

### 4.3 禁止清单

1. **整页 / 整屏入场动画**（淡入、上移、缩放、分屏擦除）——含现状 `app-enter`。
2. **逐项 stagger 列表入场**（`animation-delay: calc(var(--i) * 40ms)`）。
3. **无限循环动画**：shimmer 扫光、呼吸光晕、跑马灯、飘动背景、跳动的徽标数字。
4. **视差、鼠标跟随、磁吸、自动轮播**。
5. **数字 count-up / 打字机 / 字符逐个浮现**。
6. **带回弹的曲线**（`cubic-bezier` 出现负值或 >1 的控制点）。
7. **hover 位移 >2px 或缩放 >1.02**（`.card.liftable` 的 2px 是上限，且只在指针设备）。
8. **用动画替代状态**：转圈盖住整卡却不说在等什么；骨架屏与真数据高度差 >8px 造成跳动。
9. **布局属性动画**（`width/height/top/left`），一律用 `transform/opacity`。
10. **对 `prefers-reduced-motion` 只做"减半"**（必须归零或 ≤1ms）。

### 4.4 减弱动效：系统偏好 + 用户偏好如何统一

**问题**：动效来源有三处，只改令牌管不到全部——
- 我们自己写的 `transition`：靠 `--t-*` 归零即可（`tokens.css:170-177` 已做）；
- Element 自带的弹窗/折叠/`el-loading` 动画：不读我们的令牌，必须全局时长覆盖；
- `html{scroll-behavior:smooth}`（`base.css:22`）：属于浏览器行为，必须单独关。

**决定：用户偏好只有两态**——`跟随系统`（默认，不写任何属性）/ `减弱`（写 `data-motion="reduced"`）。**不提供"强制完整动画"**，因为那等于允许应用覆盖操作系统的无障碍设置，收益极小、道德风险很大。若产品将来坚持要三态，必须走单独评审并说明"用户显式覆盖系统设置"。

```ts
// main.ts：首帧前应用，避免"先动一下再关"
const pref = localStorage.getItem("foray.motion"); // "reduced" | null
if (pref === "reduced") document.documentElement.dataset.motion = "reduced";
```

```css
/* base.css：系统偏好兜底（注意 tokens.css 的 :root 归零只管我们的 transition） */
@media (prefers-reduced-motion: reduce) {
  *, *::before, *::after {
    animation-duration: 1ms !important;
    animation-iteration-count: 1 !important;
    transition-duration: 1ms !important;
    scroll-behavior: auto !important;
  }
  .skeleton { animation: none !important; }
  .is-submitting .el-icon.is-loading { animation: none !important; } /* 转圈停止，靠"提交中…"文案表达 */
}

/* 用户显式选择"减弱"：与系统偏好同效（不覆盖用户，只叠加） */
html[data-motion="reduced"] *, html[data-motion="reduced"] *::before, html[data-motion="reduced"] *::after {
  animation-duration: 1ms !important;
  animation-iteration-count: 1 !important;
  transition-duration: 1ms !important;
  scroll-behavior: auto !important;
}
```

`tokens.css` 的 reduce 块需要**追加新时长**（保持原有 5 个变量不动，测试按块内名称断言）：

```css
  --t-drag: 0s;
  --t-drawer: 0s;
  --t-toast: 0s;
  --t-exit: 0s;
```

**测试兼容三条红线**：
1. `tokens.css` 的 reduce 块里必须仍然显式出现 `--t-fast/--t-base/--t-slow/--t-entrance/--t-nav: 0s`（断言是 `[^}]*` 匹配整个 `:root` 块）。
2. 三个 layer 文件都必须含字面量 `prefers-reduced-motion`（现在都有，删 `shell.css:367` 的 reduce 块会挂）。
3. 任何地方都不能出现 `animation-iteration-count: infinite`（含 `animation: … infinite` 简写）。M10 的提交转圈是 Element 组件内部行为，我们不改；**自己写的 CSS 一律不写 infinite**。

**动效偏好设置项**（设置页「外观与动效」组）：
- 控件：`el-radio-group`（跟随系统 / 减弱）
- 生效：写入 `localStorage["foray.motion"]` + 即时切换 `document.documentElement.dataset.motion`
- 文案：`减弱动效会关闭过渡与动画，仅保留即时状态变化。`
- 该设置**只影响本应用**，且不试图关闭 Element 之外的系统级动画。

---

## 5. 无障碍规范

### 5.1 焦点可见

| 项 | 规范 |
|---|---|
| 焦点环令牌 | `--c-focus: #C7D2FF`（卡 11.11 / 画布 12.61 / 主色填充 3.12），替换 `base.css:107` 的 `--c-primary` |
| 样式 | `outline: var(--focus-ring) solid var(--c-focus); outline-offset: var(--focus-offset); border-radius: inherit;` 保留现有 `:focus-visible` 选择器（测试断言存在） |
| 为什么不用双色环 | 单色 `#C7D2FF` 在所有底（含主色按钮 3.12:1）都 ≥3:1，双色环只会增加复杂度 |
| 焦点不被遮挡 | 抽屉/弹窗打开时焦点进入内部；关闭后**归还给触发元素**（Element 会做，但 `FormDialog` 需确认 `:append-to-body` 与 `destroy-on-close` 下触发元素仍在 DOM） |
| 跳转链接 | `App.vue` 第一个子元素加 `<a class="skip-link" href="#main">跳到主要内容</a>`；`.skip-link` 默认 `position:absolute; top:-100%`，`:focus` 时回到可视区；`.page-body` 容器 `id="main" tabindex="-1"` |
| 路由切换 | hash 变化后 `requestAnimationFrame` 里把焦点放到 `h1.page-title`（`tabindex="-1"`，不显示焦点环），并写入 `aria-live`（见 5.8） |

### 5.2 键盘顺序与拖拽的等价操作

- **顺序即视觉顺序**：DOM 顺序 = 视觉顺序；不允许 `order`/`row-reverse` 制造阅读顺序错位。侧栏 → 顶栏 → 页头 → 内容 → 表格操作列。
- **工作台卡片拖拽**（唯一需要补充等价操作的地方）：

| 操作 | 指针 | 键盘 | 触摸 |
|---|---|---|---|
| 拿起 | 按住把手 | `Space` / `Enter` | 不支持拖拽（`disabled`），走菜单 |
| 移动 | `dragover` 计算占位 | `↑` / `↓` 逐位移动 | — |
| 放下 | 松手 | `Space` / `Enter` | — |
| 取消 | `Esc` | `Esc` | — |
| 替代 | — | 卡片菜单「上移 / 下移 / 重置布局」 | 同左（长按把手弹菜单） |

- 每次移动必须播报：`「本周工时」已移动到第 2 位，共 6 张`（`aria-live="polite"`）。
- **后端没有布局持久化接口**：拖拽结果只能存 `localStorage`，且必须在卡片区外显式标注「布局仅保存在本浏览器」（`EmptyState` 样式的小字），不得暗示"已同步到账号"。

### 5.3 触控目标 ≥44px

| 元素 | 现状 | 处置 |
|---|---|---|
| `.side-nav-item` | `min-height: var(--tap-min)` ✓ | 保留 |
| `.menu-btn` | 44×44 ✓ | 保留 |
| `.logout` | **36px**（`shell.css:205`） | 桌面：视觉 36 + `::after{inset:-4px}` 扩命中区；手机档直接 `height: var(--tap-min)` |
| 表格内小按钮（`DeleteButton size="small"` = 30px） | 30px ✗ | 保留视觉 30，命中区扩到 44：`.row-action{position:relative} .row-action::after{content:"";position:absolute;inset:-7px}` |
| `el-button` 默认 | 36px | `<900px` 时 Element 已把 `--el-component-size` 提到 44 ✓，但 `size="small"` 用的是 `--el-component-size-small:30` → 需在 `element/index.css` 的 900 块内追加 `.el-button--small{min-height:var(--tap-min)}`（只对"有文字的 small 按钮"，图标按钮用上面伪元素方案） |
| 表格行（手机档卡片化） | 行高 ~40px | 卡片化后 72–96px，整卡可点 |
| 复选框/单选框 | Element 默认 14px 视觉框 | 靠 `<label>` 整行可点，不单独缩命中区 |

> 判定口径：**命中区 ≥44×44**，视觉尺寸可小。评审时用「触控矩形」而不是「看按钮多大」。

### 5.4 对比度下限

| 文本/元素类型 | 下限 | 现状 | 判定 |
|---|---|---|---|
| 正文（≤16px） | 4.5:1 | ink/card 14.22、text-2/card 10.33 | ✓ |
| 说明文字（12–13px） | 4.5:1 | text-3/card 7.64 | ✓ |
| 元信息（12px） | 4.5:1 | text-4/card **4.55** 刚过；text-4/**surface 3.96** | ✗ 限用（见 1.2） |
| 主色文字 | 4.5:1 | primary-text/card 7.26 | ✓（但 `--c-primary` 当字 3.56 ✗，禁） |
| 填充按钮上的字 | 4.5:1 | 白/主色 4.64 | ✓ |
| 语义标签 | 4.5:1 | 6.75–7.85 | ✓ |
| **必要控件边界** | 3:1 | `--c-border` **1.73** | ✗ → `--c-border-strong` 3.44 |
| **焦点指示** | 3:1 | `--c-primary` 对主色按钮 **1.00** | ✗ → `--c-focus` 3.12 |
| 非文本图形（图标、图表元素、热力格） | 3:1 与邻接色 | 热力 0 档 1.05 与卡面几乎同色 | 需边界（见 5.5） |
| 禁用态 | 豁免 | muted 3.60 | 允许 |

> 落地时把这张表做成 4 条 lint 规则（可比色值、科学校验）：① 禁 `color: var(--c-primary)`；② 禁 `--c-text-4` 出现在 `--c-surface` 容器内；③ 输入类控件 `border-color` 只允许 `--c-border-strong` 或 `--c-focus`；④ 新色值必须先进 `tokens.css`。

### 5.5 状态不能只靠颜色

| 场景 | 颜色编码 | 必须叠加的非颜色编码 |
|---|---|---|
| **热力图** | 5 档色阶 `--c-heat-0..4` | ① 图例（色块 + 文字：「0h / 1–2h / 3–4h / 5–6h / 6h+」）② 每行末尾「周合计 32.5h」数字 ③ 异常日加 2px 顶部标记 + 图例文字「缺签退/请假」④ 提供「表格视图」切换（真 `<table>`：日期 / 星期 / 时长 / 状态）⑤ 每格 `aria-label` |
| **排行榜** | 条长 + 主色深浅 | ① 名次用真实文字 `1.` `2.` `3.`（**不用奖牌图标、不用淡金色**）② 数值 `32.5h` 常显 ③ `verdict` 输出文字标签「达标/未达标/无数据」④ `<ol>` 语义 |
| **状态标签** | `el-tag` 四色 | 标签内**必须有文字**（现状已满足：`待处理/进行中/已完成/逾期/临期`），禁止纯圆点/纯色块 |
| **列表行左条** | `.is-late/.is-soon` 2px 内阴影 | 左条**只能作为附加冗余**：同行必须有「逾期/临期」文字标签（`WorkbenchPage.vue` 已如此）；只出现在这两处，别的新页面不要发明第三种行标记 |
| **优先级 P0–P2** | 三色标签 | 标签文字里带级别（`P0` `P1` `P2` 本身就是文字，满足）；若改成色点，必须补 `aria-label="优先级 P0"` |
| **进度/占比** | `el-progress` | 旁边必须有 `<数字>` 与单位；进度条 `aria-hidden`（信息已由文本承载） |
| **审批结论** | 通过绿 / 驳回红 | 时间线里用 `✓ 通过` / `✕ 驳回` 文字前缀（Timeline 组件内置） |

### 5.6 提示不能只靠 hover

| 现状 | 位置 | 处置 |
|---|---|---|
| 迁入标签 `:title` | `TaskPage.vue:179`、`ProjectPage.vue:145`、`SchedulePage.vue:152` | 换 `LegacyBadge`：`trigger="click"` 的 `el-popover`，触发元素是 `<button>`，可 Tab 聚焦、可点、可 Esc 关闭；保留「旧飞书记录」字符串 |
| 表头缩写/省略号截断 | `.t-name` 长标题 | 用 `title` + `aria-label` 双管，或改可点展开；**移动端不得依赖 title** |
| `.card.liftable:hover` 暗示可点 | `components.css:18` | 卡片必须同时是 `<a>` 或 `role="link"`，不能只靠 hover 抬升表达"可点击" |
| tooltip 类 | `el-tooltip` | 一律加 `trigger="click"` 或 `:visible` 受控，禁止 `trigger="hover"` 于移动端可达的场景 |

### 5.7 表单（对齐硬约束）

`FormDialog` 必须一次性满足这 6 条，否则评审不通过：

1. **校验**：`el-form :rules`，必填 + 时间先后 + 数字范围；错误就地显示且**首个错误字段自动聚焦**。
2. **提交中**：`busy` 期间禁用提交按钮 + 文案改「提交中…」+ `aria-busy="true"`（现状已做 loading，补文案）。
3. **防重复**：`busy` 早退 guard（`DeleteButton` 已有，`FormDialog` 需在父层保证）；Esc 与遮罩点击在 `busy` 时禁止关闭。
4. **成功反馈**：关闭弹窗 → `NoticeBar tone="ok"` 出现在列表顶部 → 新行 300ms 底色闪（M8）→ 焦点回到"新建"按钮。
5. **失败恢复**：**不关弹窗、不清空已填内容**，`error` 用 `NoticeBar tone="error"` 在表单顶部，且保留用户滚动位置；网络错误给出「重试」按钮而不是让用户重填。
6. **标签**：每个控件必须有 `<label>`（`el-form-item` 的 `label` 即可）；必填用 `*` + `aria-required="true"`；日期/时间控件要有格式提示（`placeholder`）。

### 5.8 读屏与播报

| 场景 | 手段 |
|---|---|
| 路由切换 | `<div class="sr-only" role="status" aria-live="polite">{{ announce }}</div>`，内容「已进入：考勤」，与 `h1` 聚焦配合 |
| 表单成功/失败 | `NoticeBar` 自带 `role="status"`（ok/warn/info）/ `role="alert"`（error）；**不要**同时用 `el-message` 再播一次 |
| 拖拽移动 | `aria-live="polite"` 播报位置（见 5.2） |
| 表格排序/筛选变化 | 结果条数播报：「共 12 条，已按截止时间升序」 |
| 加载完成 | 列表容器 `aria-busy` 在加载中为 `true`，完成后移除；不播报"加载完成" |
| 语言 | `html lang="zh-CN"` 已有；`.topbar-chip` 等英文碎片加 `lang="en"` |
| 图标按钮 | 全部 `aria-label`（现 `DeleteButton` 缺）；纯装饰 SVG 加 `aria-hidden="true"`（`.signal-bar` 已如此） |
| 章节结构 | 每页唯一 `h1`（`.page-title`），区块 `h2`（`.module-title`/`SettingsGroup`），不跳级 |

---

## 6. 落地顺序与验收清单

### 6.1 顺序（每步都可独立合入、独立回滚）

| 步 | 内容 | 触碰文件 | 风险 |
|---|---|---|---|
| S1 | 令牌补齐（2.3 全段）+ z-index 替换 + `.kv`/`.hint`/`.tight` 补定义 | `tokens.css`、`base.css`、`shell.css`、`components.css` | 低（纯追加） |
| S2 | 无障碍急修：删 `app-enter`、`--c-focus`、`--c-border-strong`、skip-link、`.logout` 44px、reduce 兜底 | 上列 + `App.vue`、`element/index.css` | 中（会改变当前视觉，需截图对比） |
| S3 | 原语组件：`PanelCard` / `StatTile` / `NoticeBar` / `EmptyState` / `LegacyBadge` + `useBreakpoint` | `shared/ui/*`（新增） | 中 |
| S4 | 断点：`1279` 块、表格卡片化、`FormDialog` fullscreen、`LegacyBadge` 替换 3 处 | `shell.css`/`components.css`/`widgets.css`/`element/index.css`/页面 | 高（改动面大） |
| S5 | 新 IA 内容件：`Heatmap`/`RankList`/`Timeline`/`SettingsGroup`/`AdminTabs`/`DragHandle` | `widgets.css` + `shared/ui/*` | 中（后端缺失的要走 unsupported 态） |
| S6 | 动效收敛（M1–M10 只留允许项、偏好开关）| 设置页 + `main.ts` | 低 |

### 6.2 验收清单（可判定，评审逐条打勾）

**令牌与结构**
- [ ] `tokens.css` 新增令牌全部落地；`base/shell/components/widgets` 内无裸十六进制（含新增 `widgets.css` 已加入测试 `LAYERS`）。
- [ ] 全站 `z-index` 无字面量 `900/40/35/30`，只出现 `var(--z-*)`。
- [ ] 输入类控件描边为 `--c-border-strong`；焦点环为 `--c-focus`；主色按钮上可见焦点环。

**断点**
- [ ] 1280 / 1024 / 768 / 390 四个宽度下无横向滚动（热力图与标签栏的**有意**横滚区除外，且该区有可见滚动提示）。
- [ ] 390px 下：无固定 px 弹窗；表格全部为卡片列表；触控矩形 ≥44×44（抽查 10 个交互元素）。
- [ ] 断点只有 `1279` / `900` 两个数值，且 `900` 仍在 `components.css` 与 `element/index.css` 中作为字面量存在（测试断言）。

**动效**
- [ ] 页面加载无整页入场动画；`ENTER_MIN_MS` 已删除。
- [ ] 全仓 `grep -rn "infinite" web/src/shared/styles/` 为空；页面内 `animation` 仅出现在弹窗与骨架。
- [ ] 系统开启「减弱动态效果」后：过渡 ≤1ms、无弹窗位移、骨架静止、滚动瞬时；用户设置切「减弱」效果一致。

**无障碍**
- [ ] Tab 全流程可走完 5 个一级页；焦点始终可见（截图 3 处：主色按钮、输入框、侧栏项）。
- [ ] 无 `trigger="hover"` 的 `el-tag/el-tooltip` 承载信息；迁入信息可点可聚焦。
- [ ] 热力图在「色盲模拟（灰度）」下仍可读出异常日（因为异常有顶部标记 + 图例文字 + 表格视图）。
- [ ] 排行榜关闭 CSS 后仍是可读的有序列表（名次数字是文字）。
- [ ] 每个表单：首错聚焦、失败保留输入、成功有 `role="status"` 播报。
- [ ] 每页唯一 `h1`；全站图标按钮有 `aria-label`。

**诚实性**
- [ ] 通知铃、排行榜、多周热力图、管理中心四个未开通能力：入口要么不渲染，要么 `EmptyState(reason="unsupported")` 且写明缺失端点；**没有任何示例数字/占位列表**。
- [ ] 工作台布局持久化标注「仅本浏览器」。

---

## 附录 A · 新增类名索引（统一在 `widgets.css`，勿散落到 scoped）

```css
.stack.tight / .row.tight        /* gap 6px */
.kv (dl/dt/dd)                   /* 键值对，替换 AttendancePage 的无定义 .kv */
.hint                            /* 12px 说明文字 */
.legacy-badge                    /* 迁入标记按钮 */
.skip-link                       /* 跳转主要内容 */
.skeleton / .skeleton-line       /* 骨架屏（非 shimmer） */
.heatmap-grid / .heatmap-cell / .heatmap-legend
.rank-list / .rank-row / .rank-no / .rank-bar
.timeline / .timeline-item / .timeline-dot / .timeline-verb
.settings-group / .settings-row
.admin-tabs / .admin-tab
.notice-bar / .notice-bar--ok|warn|error|info
.empty-state / .empty-state--unsupported
.drag-handle / [data-dragging="true"]
```

## 附录 B · 改动时不可碰的测试红线

| 测试 | 断言 | 对本文件的约束 |
|---|---|---|
| `test_element_theme.py` | `imports[:4]` 精确、`imports[-1]=="element/index.css"` | 新层只能插在 `components.css` 之后 |
| `test_design_system.py` | layer 内 `border-radius` 只能 `var(--radius…)`/`50%`；无裸色值；无 `infinite`；`--tap-min`/`--touch-font` 值；`@media (max-width: 900px)` + `var(--touch-font)` 存在于 `components.css` | 所有新样式必须走令牌；`widgets.css` 记得进 `LAYERS` |
| `test_design_system.py` | reduce 块内必须列出 5 个 `--t-*: 0s` | 追加新时长时**不要重排/删除**原 5 行 |
| `test_frontend_contract.py` | Task/Project 页必须含「旧飞书记录」 | `LegacyBadge` 文案照抄这 5 个字 |
| `test_business_pages.py` | 页面不得重算业务统计口径 | 热力图/排行榜只做**展示层聚合**，不得在页面里重算工时口径；后端没有 aggregates 时走 unsupported 态 |