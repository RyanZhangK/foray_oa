# Foray OA · 前端需求文档

## 1. 基底

- 暗黑主题为底层。
- 格栅化（Bento）布局为骨架。
- 提供可自定义的浏览体验（首页可拖拽 / 自定义布局）。

## 2. 设计规范（macOS 毛玻璃暗色）

### Token 体系

| 项 | 值 |
|---|---|
| 三层深灰 | `#1c1c1e` / `#2c2c2e` / `#3a3a3c` |
| 系统色 | 蓝 `#0a84ff` / 绿 `#30d158` / 橙 `#ff9f0a` / 红 `#ff453a` |
| 侧边栏 | 240px，`rgba(28,28,30,.8)` + `backdrop-blur 40px` |
| 卡片 | **不透明** `#2c2c2e`（毛玻璃仅用于侧边栏 / 浮层） |
| 分隔线 | 1px 白色 8%–12% |

### 字体

| 角色 | 字体 |
|---|---|
| 标题 | 衬线（中文思源宋体 Noto Serif SC / 数字英文 Georgia + SF Pro Text） |
| 正文 | SF Pro Text（系统无衬线） |
| 数值 | SF Mono（等宽，不做装饰） |

### 动效

- 时长 200ms，`ease-out`。
- **仅改颜色**，禁用位移 / 缩放。
- 尊重 `prefers-reduced-motion: reduce`。

### 密度

- `compact`：行高 44px、字级 11–17px、4px 基准栅格。

## 3. 页面

- 首页：Bento 自定义总览（可拖拽、可持久化布局）。
- 模块页：schedule（日历 / 看板）、attendance（工时表）、procurement（单据流）。
- 全部套用上述暗色 token。

## 4. 品控

- 采用 `frontend-design` 规范（anthropics/skills）稳定品控。
- 规则：动效仅改颜色、衬线标题 + 无衬线正文、层级靠明度差不靠描边。