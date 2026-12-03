# Reviewers note · Foray OA 前端

复核结论按任务记录，不覆盖原文；每条写明改动范围与理由，便于 reviewer 逐条回到文件核对。

---

## R-01 · t1 复核（captain，2026-12-03）→ 修订 t2 一并完成

### 结论摘要

t1 主体通过。两处需要修改，其中一处是阻断（阻断 1），另一处由工程侧兜底（阻断 2）。另有两条"做对了"的记录。

### 阻断 1：字级 22 / 30 超出契约 —— 判定偏离，接受并已撤销

captain 判定：frontend.md §2「密度 compact：字级 11–17px」是硬契约，t1 自认的"超出字面、有理由"不被接受。理由：亮点不需要大字号——「17px 衬线 + tabular-nums 数字 + 同行 12px 的 /30h 单位 + 紧跟一条 4px 高的门槛条」已足以承担"数字与 30h 门槛线的距离感"；而 dashboard 惯用的大字号 KPI 恰好落在 SKILL 警告的「大数字 + 小标签 + 渐变」默认脸里。

修订（t2 完成）：

| # | 改动 | 文件 / 位置 |
|---|---|---|
| 1 | 删除 `--font-size-30`、`--font-size-22`，字级集合回归 11 / 12 / 13 / 15 / 17 | `foray-ui/src/styles/design-tokens.css` 字级段；文件头规则 4/5 |
| 2 | `--font-size-17` 注释改为「页面标题 / 分区衬线标题 / 首页工时数字（字级上限）」 | 同上 |
| 3 | 亮点重写为「衬线数字 × 30h 周结算线 × 门槛条」，线框图与说明同步 | `design-brief.md` §3 |
| 4 | R1 改写：「衬线数字只出现在首页工时格，字号 17px；衬线数字 + 门槛条的组合全站仅此一处；其余数字 ≤15px」 | `design-brief.md` §4 规则表 |
| 5 | 字级表改为五档，去掉 22/30 两行 | `design-brief.md` §7 |
| 6 | 硬约束第 6 条改为「不允许出现 >17px 的文字」 | `design-brief.md` §9 |
| 7 | 偏差表两行合并为「已撤销」，说明改动与去向 | `design-brief.md` §10 |
| 8 | 本条记录 | 本文件 |

复核方式：`grep -n "font-size" foray-ui/src/styles/design-tokens.css` 只剩 11/12/13/15/17 五档；`grep -n "30px\|22px\|font-size-30" foray-ui/docs/design/design-brief.md` 命中的全部是"为什么不是 30px"的说明文字与撤销记录，没有任何 token 或规则再要求 >17px 的字号。

### 阻断 2：字体路径不可用 —— 工程侧兜底，设计侧只补约定

问题：`src/styles/fonts.css` 用相对路径指向字体文件，样式表被搬走后相对路径会多出一层目录，浏览器 404 后**静默回落**无衬线——标题会悄悄失去衬线，属于"看得见但不报错"的故障。

处理：由 ui-engineer 在 t3 把字体资源放到 `public/fonts/`。设计侧只补一条工程约定，`design-brief.md` §5 已加：字体入口由工程在 `public/fonts`，CSS 侧不再引用相对路径（原相对路径写法仅作离线交付留档）。

### 记录为"做对了"的两条（保留，不构成缺陷）

1. 系统色小字替身 `--color-on-surface-*`：合同色值一个没改，另配可读版本补齐可达性——按「偏差 + 有替代」记录，不算缺陷。
2. `docs/design/designers-note.md` 两遍法记录完整（计划 → 自评 → 修订原因），保留。

captain 另对 24 行对比度表做了独立重算（WCAG 相对亮度公式），抽查 16 组、误差 ≤0.01，判定可信。

### 同时确认给 t2 的输入

t2 的映射依据以 `design-tokens.css` 为准；引用 `--blur-glass` / `--backdrop-glass` / `--transition-color` 等的接口保持不变，t2 完成后不得改名。

---

## R-02 · t2 自检记录（design-lead）

- 未做真实浏览器截图：t2 只有 CSS 与文档，页面由 ui-engineer 在 t3 落地。Element Plus 组件的实际渲染（popper 箭头同色、drawer 关闭后的透明、message 关闭动画是否被 EP 的计数逻辑误判）需要 reviewer 在真实页面点一遍。
- `element-theme.css` 引入顺序是硬要求，顺序错了会出现"EP 自带 html.dark 覆盖我们"或"按需组件样式晚于我们的覆盖"两类问题，见 `design-brief.md` §11.1。