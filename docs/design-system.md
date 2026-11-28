# Foray 设计系统资产（阶段 1 前端部分）

本目录说明 `web/src/shared/styles/*.css` 与 `web/src/portal/nav.ts` 这一层「可迁移资产」的边界与用法。
它们是旧门户 `~/Projects/foray_web` 设计系统的轻量重制，供后续 yudao 前端白标（plan.md 4.3-1）直接引用。

## 文件与职责

| 文件 | 职责 | 不允许做的事 |
| --- | --- | --- |
| `web/src/shared/styles/tokens.css` | 唯一的调色板与尺寸来源：颜色、字体族、字号阶、间距、切角、动效曲线、布局常量 | 不放任何选择器样式；不写业务类名 |
| `web/src/shared/styles/base.css` | 重置、画布纹理、`.sr-only`、`:focus-visible`、三色信号条、文字工具类、入场动效编排 | 不定义布局与业务组件 |
| `web/src/shared/styles/shell.css` | 外壳：侧栏导轨、顶栏、页头色块、内容区、桌面收纳态、窄屏抽屉导航 | 不覆盖 Element Plus 组件内部结构 |
| `web/src/shared/styles/components.css` | 组件层：按钮、筛选芯片、徽标、优先级、卡片、表格、行组件、表单、提示、弹窗、进度、日历、Toast、队标铭牌 | 不与 Element Plus 同名类冲突（统一用本仓类名前缀 `.ef-` 或语义类） |
| `web/src/portal/nav.ts` | 导航契约：三段式分组 + 编号 + `navNo()` / `navItem()` | 编号不得重排，只能追加 |

## 已拍板的前提（来自 plan.md 第 7 节，用户 2026-11-28 确认）

1. **字体统一为 HarmonyOS Sans**：`--f-sans` 声明 `HarmonyOS Sans SC / HarmonyOS Sans / HarmonyOS Sans SC VF`，回落到 `PingFang SC / Hiragino Sans GB / Microsoft YaHei / Noto Sans CJK SC / Source Han Sans SC / sans-serif`。
   `--f-cn / --f-wide / --f-num / --f-tech` 全部收敛到 `var(--f-sans)`。
2. **不迁移旧字体二进制**：仓库内**不提交**任何字体文件，CSS 里没有 `@font-face`，也没有 `/ui/fonts` 引用。
   HarmonyOS Sans 由客户端系统（鸿蒙 / 已安装该字体的桌面）提供；未安装的设备自动走回落链。若将来需要统一渲染，再单独引入字体文件与授权，不属本期范围。
3. **等宽族只留给日志与代码块**：`--f-mono` 走系统等宽（`ui-monospace / SFMono-Regular / Menlo / monospace`），不做自托管。

## 必须守住的视觉硬约束（plan.md 4.2，均有测试兜底）

- **零圆角**：`--radius: 0`，全仓不出现 `border-radius`；可点击元素用右下切角 `--cut-sm / --cut / --cut-btn` 表达。
- **单一强调色**：酸性黄 `--c-yellow: #FFFA00`，只用于「当前位置 / 主按钮 / 页头色块」。不引入第二个品牌色；黄色**不得**做进度填充（对纸底仅约 1.05:1）。
- **画布与文字**：纸白 `--c-paper: #FAFAFA`、墨黑 `--c-ink: #191919`。
- **三色信号条**：品红 / 黄 / 薄荷，只在页面顶部 3px（`--bar-h`），不做左右或底部装饰条。
- **悬停反馈**：行内容右移 `--hover-shift: 6px`，左侧落下一道 3px 墨条。
- **入场动效**：只用位移与 `clip-path` 几何变化，禁止 `opacity: 0 → 1` 淡入；不放无限循环动画。
- **可读性**：`--c-ink / --c-text-2 / --c-text-3` 在纸白与次级面板底上对比度均 ≥ 4.5:1；语义色（ok/warn/danger）按正文标准校验。
- **无障碍**：`:focus-visible` 描边、`.sr-only`、`prefers-reduced-motion` 下时长归零。
- **移动端适配**：统一 900px 断点（外壳与组件层一致）；点击区 ≥ `--tap-min: 44px`，输入框字号 ≥ `--touch-font: 16px`（防 iOS 聚焦缩放）。

## 用法

```ts
// 样式按依赖顺序引入一次即可
import "./shared/styles/tokens.css";
import "./shared/styles/base.css";
import "./shared/styles/shell.css";
import "./shared/styles/components.css";

// 导航
import { NAV, navNo, navItem } from "./portal/nav";
```

- 新增页面：在 `NAV` 对应分组末尾追加条目，编号取当前最大编号 +1；**不得重排既有编号**（旧书签与截图会错位）。
- 导航只有三段：`MANAGEMENT`（总览 / 考勤 / 项目 / 事项 / 物资采购 / 日程）、`PERSONAL`（工作台）、`DIAGNOSTICS`（数据质量）。
  按 plan.md 第 9 节排除项，旧门户的「09 外部接入指南」页不迁移——本系统不对外提供集成端点。

## 与旧门户的差异（实际比对结论）

- 字体：旧版 5 套自带字体（中英数宽体与数字族）全部移除，改为 HarmonyOS Sans 单一家族；`--f-mono` 改走系统等宽。
- 断点：旧版外壳在 1100px 收纳侧栏、组件层在 720px 做手机适配；本版统一为 **900px 抽屉式导航**，手机端布局与外壳同源，避免两套断点互相打架。
- 色值：旧版样式层散落裸十六进制，本版全部收敛为 `tokens.css` 变量（含半透明遮罩、纹理、描边），样式层零裸色值。
- 结构：旧版 `boot.css`（开机引导盖）与业务页样式不在本期范围，后续按需迁移。

## 验证

```bash
python3 -m pytest tests -q
```

`tests/test_design_system.py` 覆盖：文件齐全、字体族与回落链、无 `@font-face` 与旧字体目录、零圆角、强调色唯一且不用于进度、对比度 ≥ 4.5:1、信号条 3px、悬停位移 6px、入场无淡入与无无限动画、无障碍原语、移动端点击区与输入字号、样式层无裸色值、导航三段式与连续编号且无外部集成入口。