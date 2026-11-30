# Foray 设计系统资产（现代 Element Plus 主题）

本目录说明 `web/src/shared/styles/*.css`、`web/src/shared/element/*` 与 `web/src/portal/nav.ts` 这一层「可迁移资产」的边界与用法。

沿用 plan.md 第 7 节结论：白标主题（零圆角、酸性黄 #FFFA00、纸白、墨黑）已作废，改为**现代组件库 + 克制动效**方向，底层走 Element Plus。

## 文件与职责

| 文件 | 职责 | 不允许做的事 |
| --- | --- | --- |
| `web/src/shared/styles/tokens.css` | 调色板、圆角、阴影、间距、字号、动效曲线、布局常量（唯一来源） | 不放选择器样式；不写业务类名 |
| `web/src/shared/styles/base.css` | 重置、品牌信号条、`.sr-only`、`:focus-visible`、文字工具类、基础过渡 | 不定义布局与业务组件 |
| `web/src/shared/styles/shell.css` | 外壳：侧栏、顶栏、页头、内容区、窄屏抽屉导航 | 不无谓覆盖 Element Plus 组件内部结构 |
| `web/src/shared/styles/components.css` | 通用卡片/面板/布局工具类，补齐 Element 之上的门户语义层 | 不写业务数据的展示逻辑 |
| `web/src/shared/styles/element/index.css` | Element Plus 主题桥：把 `--el-*` 变量映射到 tokens | 不写裸色值，只走 `var()` / `color-mix()` |
| `web/src/portal/nav.ts` | 导航契约：三段式分组 + 编号 + `navNo()` / `navItem()` | 编号不得重排，只能追加 |

## 已拍板的前提（plan.md 第 7 节，用户 2026-11-28 确认）

1. **字体统一为 HarmonyOS Sans**：`--f-sans` 声明 `HarmonyOS Sans SC / HarmonyOS Sans`，回落到 `PingFang SC / Hiragino Sans GB / Microsoft YaHei / Source Han Sans SC / sans-serif`。`--f-cn / --f-wide / --f-num / --f-tech` 全部收敛到 `var(--f-sans)`。
2. **不迁移旧字体二进制**：仓库内**不提交**字体文件，CSS 无 `@font-face`，无 `/ui/fonts` 引用。字体由客户端系统提供，未安装的设备走回落链。
3. **等宽族只留给日志与代码块**：`--f-mono` 走系统等宽。

## 视觉契约（本次重制后）

- **主色：靛蓝** `--c-primary: #4F6EF7`（悬停/激活 `--c-primary-deep: #3B51D6`），语义色 ok / warn / danger / info 各自独立，**不引入酸性黄**。
- **中性灰阶**：画布 `--c-paper: #F4F6FA`、面板 `--c-surface: #EEF1F7`、正文 `--c-ink: #161C26`，次级文字走 `--c-text-2 / --c-text-3 / --c-text-4`。
- **圆角**：`--radius: 8px`（小 6px / 大 12px / 胶囊 999px），切角多边形（`--cut-*`）已移除。
- **阴影**：卡片 `--shadow-sm`，悬浮 `--shadow-md`，弹层 `--shadow-lg`；统一浅阴影，不用高对比描边。
- **信号条**：顶部 3px（`--bar-h`），靛蓝 → 紫罗兰渐变（`--c-signal-a → --c-signal-b`）。
- **克制动效**：过渡/入场用时走 `--t-fast / --t-base / --t-slow`，曲线走 `--ease-*`；允许透明度渐隐，但**不放无限循环动画**。
- **可读性**：`--c-ink / --c-text-2 / --c-text-3` 与语义色在画纸上对比度均 ≥ 4.5:1。
- **无障碍**：`:focus-visible` 描边、`.sr-only`、`prefers-reduced-motion` 下时长归零。
- **移动端**：统一 900px 断点；点击区 ≥ `--tap-min: 44px`，输入字号 ≥ `--touch-font: 16px`。
- **暗色**：`html.dark` 覆盖同一套变量（加分项，随系统偏好切换）。

## 单一来源

颜色、圆角、阴影、间距全部由 `tokens.css` 提供；样式层与 Element 主题层只引用变量，不散落色值或裸 `border-radius` 像素值。

## 导航

- 新增页面：在 `NAV` 对应分组末尾追加，编号取当前最大编号 +1；**不得重排既有编号**。
- 三段式：`MANAGEMENT`（总览 / 考勤 / 项目 / 事项 / 物资采购 / 日程）、`PERSONAL`（工作台）、`DIAGNOSTICS`（数据质量）。旧门户「09 外部接入指南」不迁移。

## 验证

```bash
python3 -m pytest tests -q
```

`tests/test_design_system.py` 覆盖：文件齐全、字体族与回落链、无 `@font-face` 与旧字体目录、圆角令牌与切角移除、靛蓝主色替代酸性黄、信号条渐变、卡片阴影悬停、克制动效且无无限循环、对比度 ≥ 4.5:1、无障碍原语、移动端点击区与输入字号、样式层无裸色值、导航三段式与连续编号且无外部接入入口。