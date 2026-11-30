# Foray 战队 OA 前端重制 —— 开源 UI 框架调研报告

> 结论先行：**主选 Element Plus（保留现库、重写主题层）**；备选 **Naive UI**、**PrimeVue**。
> 关键判断：`web/` 里现在**已经装了 Element Plus 并接线**（`app.use(ElementPlus)` + `src/shared/styles/element/index.css` 主题变量层），
> 而「太丑」的根因不是组件库本身，是当前那套**白标主题**把「零圆角 + 酸性黄 #FFFA00」强行套到了组件库上。
> 因此最高性价比的「重制」= **换主题（根治丑）+ 把组件铺开（补能力）**，而不是换库。

- 调研日期：2026-11-30
- 仓库：`/home/ryanz/Projects/foray_oa`，前端 `web/`（Vue 3.5.13 + Vite 6 + TypeScript 5.7 + Element Plus 2.14.9 已装）

---

## 1. 现状盘点（决定迁移成本的关键）

| 项 | 现状 | 对选型的含义 |
|---|---|---|
| UI 库 | `package.json` 已依赖 `element-plus@^2.14.9`，`theme.ts` 里 `setupElementPlus()` 全量 `app.use()` | Element Plus 已经是**零安装成本**的候选 |
| 主题 | `src/shared/styles/element/index.css` 用 `--el-*` 变量把圆角全归零、主色设成酸性黄，且全量引入 `element-plus/dist/index.css`（无 tree-shaking） | 「丑」主要来自这层白标，换库不改主题一样丑 |
| 组件使用量 | 仅 `MemberPage.vue` 用了 `el-table/el-tag/el-button`，其余页面均为自研 CSS（`components.css` 的 `.btn/.tbl/.card`） | 存量组件耦合极低，换库或铺开都容易 |
| 路由 | 无 vue-router，`App.vue` 里 `PAGES` 记录 + `go(href)` 的 hash 映射；已支持 `?id=` 深链 | 路由与 UI 库解耦，可独立决定 |
| 数据层 | `forayFetch`（`src/shared/element/theme.ts`，前缀 `/admin-api/foray`）+ `session.ts` 登录 + `api/foray.ts` 类型/hooks | 纯 fetch 封装，与 UI 库无关，**可整体保留** |

---

## 2. 候选框架事实核对（npm registry + GitHub，2026-11-30）

版本与发布日期取自 npm registry（`registry.npmjs.org` 的 `latest` 与 `time` 字段），stars / 最近 push 取自 GitHub API，license 取自各自仓库/npm 字段。

| 框架 | npm latest | 最新稳定版发布 | License | GitHub Stars | 最近 push | 维护态势 |
|---|---|---|---|---|---|---|
| **Element Plus** | 2.14.9 | 2026-11-27 | MIT | ~27.9k | 2026-11-30 | ✅ 活跃，约两周一发 |
| **Naive UI** | 2.45.3 | 2026-08-27 | MIT | ~18.6k | 2026-11-14 | ✅ 持续提交，npm 发版略慢（~3 个月） |
| **Ant Design Vue** | 4.2.6 | **2024-11-11** | MIT | ~21.7k | 2026-11-30 | ⚠️ 稳定版停发 >2 年，社区质疑（见下） |
| **Vuetify** | 4.3.5 | 2026-11-26 | MIT | ~41.0k | 2026-11-30 | ✅ 活跃，v4（MD3）已发布 |
| **PrimeVue** | 5.0.6 | 2026-11-27 | MIT | ~14.5k | 2026-09-24 | ✅ 活跃，v5 刚发 |
| **Quasar** | 2.36.0 | 2026-11-26 | MIT | ~27.2k | 2026-11-26 | ✅ 活跃 |
| **Arco Design Vue** | 2.59.0 | 2026-10-20 | MIT | ~3.1k | 2026-11-17 | ⚠️ 社区小、有「还在维护吗」质疑 |
| **shadcn-vue / Reka UI** | cli 2.9.0 / reka-ui 2.12.0 | 2026-11-27 | MIT | reka ~7.0k | 2026-11-30 | ✅ 活跃 |

来源：
- [element-plus（npm）](https://www.npmjs.com/package/element-plus) · [element-plus/element-plus（GitHub）](https://github.com/element-plus/element-plus)
- [naive-ui（npm）](https://www.npmjs.com/package/naive-ui) · [tusen-ai/naive-ui（GitHub，原仓库已迁至 tusen-ai）](https://github.com/tusen-ai/naive-ui)
- [ant-design-vue（npm）](https://www.npmjs.com/package/ant-design-vue) · [vueComponent/ant-design-vue（GitHub）](https://github.com/vueComponent/ant-design-vue)
- [vuetify（npm）](https://www.npmjs.com/package/vuetify) · [vuetifyjs/vuetify（GitHub）](https://github.com/vuetifyjs/vuetify)
- [primevue（npm）](https://www.npmjs.com/package/primevue) · [primefaces/primevue（GitHub）](https://github.com/primefaces/primevue)
- [quasar（npm）](https://www.npmjs.com/package/quasar) · [quasarframework/quasar（GitHub）](https://github.com/quasarframework/quasar)
- [@arco-design/web-vue（npm）](https://www.npmjs.com/package/@arco-design/web-vue) · [arco-design/arco-design-vue（GitHub）](https://github.com/arco-design/arco-design-vue)
- [reka-ui（npm）](https://www.npmjs.com/package/reka-ui) · [unovue/reka-ui（GitHub）](https://github.com/unovue/reka-ui) · [shadcn-vue changelog](https://www.shadcn-vue.com/docs/changelog)

> 关于 Ant Design Vue：npm `latest` 4.2.6 停在 2024-11-11，`next` 标签还停在 `4.0.0-rc.6`。仓库虽有提交但长期未发稳定版；
> 中文社区已有明确质疑（[V2EX：ant-design-vue 好像不怎么维护了（2025-05）](https://www.v2ex.com/t/1134102)）。团队内部工具选它，长期升级风险高，**不建议**。

---

## 3. 组件覆盖与能力矩阵

需求清单：数据表格（排序/分页/筛选）、表单（创建/编辑 + 校验）、对话框、状态 badge/tag、标签页、日期时间选择器、空状态、消息/通知、暗色模式、移动端轻量打卡页。

| 能力 | Element Plus | Naive UI | Ant Design Vue | Vuetify 4 | PrimeVue 5 | Quasar | Arco | shadcn-vue |
|---|---|---|---|---|---|---|---|---|
| 表格排序/分页/筛选 | ✅ 强 | ✅ 强 | ✅ 强 | ✅ 强（v-data-table） | ✅ 强 | ✅ 强 | ✅ | ⚠️ 需自拼（Reka 无高集表格，用 TanStack Table） |
| 表单 + 校验 | ✅ ElForm + async-validator | ✅ 强（内置校验模型） | ✅ 强 | ✅ | ✅ | ✅ | ✅ | ⚠️ 需自拼（Reka + vee-validate/zod） |
| 对话框/抽屉 | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ⚠️ Reka Dialog，需自己包 |
| badge / tag | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ⚠️ 自写 |
| 日期/日期时间选择器 | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ⚠️ Reka 有日历原语，需自拼 |
| 空状态 | ✅ ElEmpty | ✅ NEmpty | ✅ | ⚠️ 需自己写 | ⚠️ 需自己写 | ✅ | ✅ | ⚠️ 自写 |
| 消息/通知 | ✅ ElMessage/ElNotification | ✅ 强（MessageProvider） | ✅ | ✅ Snackbar | ✅ Toast | ✅ Notify | ✅ | ⚠️ 用 vue-sonner 等 |
| 暗色模式 | ✅ html.dark + CSS 变量 | ✅✅ 一等公民（darkTheme） | ✅ ConfigProvider | ✅ 主题 | ✅ 主题 | ✅ 内建 | ✅ arco-theme | ⚠️ 手动 Tailwind dark: |
| 移动端/响应式 | 桌面优先，el-row/col | 桌面优先，n-grid | 桌面优先 | ✅✅ 移动优先 | ✅ 响应式 grid | ✅✅ 最强调（PWA/Capacitor） | 桌面优先 | ⚠️ 手动 Tailwind |
| **整体现代感（默认观感）** | 中（企业风，可换肤变现代） | **高（自带现代轻量风）** | 中（Ant 企业风） | 高但强绑 Material | 高（Aura/Material 主题） | 中（Material） | 中 | **最高（shadcn/Radix 设计语言）** |

---

## 4. 逐框架评估（精简）

### Element Plus —— ⭐ 主选
- **视觉**：默认是标准「企业蓝 + 4px 圆角」，不惊艳但专业、克制；配上合理 token（圆角、现代无衬线、去酸性黄主色）可以做出很现代的后台。
- **覆盖**：需求清单**全部开箱即用**（el-table 排序/分页、el-form + rules、el-dialog、el-tag、el-tabs、el-date-picker/datetime、el-empty、ElMessage/ElNotification）。
- **工程**：Vue ^3.3.7 兼容（本工程 3.5.13 ✅）；`unplugin-vue-components` + `unplugin-auto-import` 做按需引入（本工程现在全量引入，是应修项）；MIT。
- **暗色**：`html.dark` 类 + `--el-*` 变量，官方文档齐全，与本工程现有「变量层」思路完全同构。
- **社区/维护**：Vue 生态最大、中文资料最多、发版最勤。
- **迁移**：**最低**——库已在、主题层已建，只需①重写 `element/index.css`（去零圆角/酸性黄），②从全量引入改按需引入，③把自研 `.btn/.tbl/.card` 逐步换成 El 组件。

### Naive UI —— 备选 1
- **视觉**：默认设计语言最「轻、现代、好看」，很多团队为了避免 Element/Ant 的「老气」而选它。
- **工程**：tree-shaking **默认即开**（无需插件）；**darkTheme 一等公民**（甚至单组件独立暗色）；TypeScript 原生、类型一流；MIT，Vue ^3.0 兼容。
- **隐忧**：作者主导、社区远小于 Element，npm 发版节奏稍慢（最近一次 2026-08），生态中文资料少。
- **迁移**：中等——要移除 Element Plus、`app.use` 换 `n-*` 组件、表单校验模型与日期选择器 API 全部重写。（[tusen-ai/naive-ui](https://github.com/tusen-ai/naive-ui)）

### PrimeVue —— 备选 2
- **视觉**：现代主题丰富（Aura / Material / Lara / Nora），且提供 **styled + unstyled 双模式**（unstyled 可接 Tailwind 做完全自定义）。
- **工程**：MIT（仓库与 [changelog](https://primevue.dev/changelog) 确认）；v5 已稳定，[v5 迁移指南](https://primevue.dev/migration/v5/) 齐全；`unplugin-vue-components` 按需；Vue ^3.5 兼容 ✅。
- **隐忧**：中文社区小、示例以英文为主；PrimeTek [「Next Chapter」品牌整合](https://primeui.dev/nextchapter) 带来一点长期不确定性；组件风格与 Element/Ant 差异大。
- **迁移**：中等偏高。

### 其余（不推荐，及原因）
- **Ant Design Vue**：稳定版停更 >2 年，风险高（[npm 4.2.6 = 2024-11-11](https://www.npmjs.com/package/ant-design-vue)；[V2EX 质疑](https://www.v2ex.com/t/1134102)）。
- **Vuetify 4**：质量与移动端一流（[v4.0.0 2026-02-23 发布](https://vuetifyjs.com/en/getting-started/release-notes/?version=v4.0.0)、[Material Design 3 迁移说明](https://vuetifyjs.com/en/getting-started/upgrade-guide/)），但**强绑 Material 设计语言**、要 Sass + `vite-plugin-vuetify`（peer 里强制 `vite-plugin-vuetify>=2.1.0`、Vue ^3.5），对「轻量重制 + 非 Material 视觉」过重。
- **Quasar**：最强大的移动端/PWA/多端一体化，但它是**完整框架（CLI + app-shell + 自家按钮/导航规范）**，侵入性强，对纯 Web 内部 OA 是「杀鸡用牛刀」。
- **Arco Design Vue**：字节出品、能力全，但社区小（GitHub ~3.1k stars），且仓库[「请问这个项目还有在维护吗？」](https://github.com/arco-design/arco-design-vue/issues/3566) 长期 open，[changelog](https://arco.design/vue/en-US/docs/changelog) 节奏偏慢——内部工具不宜押注。
- **shadcn-vue（Reka UI）**：现代观感最好、最自由，但它是「CLI 把源码拷进你仓库 + Tailwind + Reka 原语」的**无头方案**：表格/表单校验/空状态/通知都要自己组合（配 TanStack Table、vee-validate/zod、vue-sonner），**工作量和设计投入最大**，适合有明确设计诉求和 Tailwind 栈的团队；本工程当前是自研 CSS tokens、无 Tailwind，迁移成本最高。

---

## 5. 明确推荐

**主选：Element Plus（保留 + 重主题）**
**备选：Naive UI（要更现代的默认观感）、PrimeVue（要主题可换 + unstyled 自由度）**

### 推荐理由（关键 3 条）
1. **迁移成本最低**：Element Plus 已在本工程装好并接线（`setupElementPlus` + `--el-*` 变量层），「变好看」只需重写这层主题 + 换按需引入，不需换库、不需重写页面数据层。
2. **最稳、覆盖最全**：Vue 生态维护最活跃（两周一发、27.9k stars）、中文资料最多、需求清单里每一项组件（表格排序分页筛选 / 表单校验 / 对话框 / badge / 日期时间 / 空状态 / 消息）都原生齐全。
3. **暗色与主题机制与现有代码同构**：现有工程已经是「CSS 变量白标层」思路，Element Plus 的 `html.dark` + `--el-*` 变量正是同一套心智，重制后的现代主题可直接沿用现有 `tokens.css` 的单一来源。

### 何时改选 Naive UI / PrimeVue
- 若团队明确想要「开箱即更现代、更轻」的默认视觉，且愿意接受中等迁移量 → **Naive UI**。
- 若想用 Tailwind 把样式完全收进设计系统、或喜欢 Aura/Material 这类成体系主题 → **PrimeVue**。
- 若确实想走 shadcn 式「设计驱动、逐组件定制」的现代风 → 才动 **shadcn-vue**，但把它当作「要新引入 Tailwind 设计体系」的项目级决定，而非换库。

---

## 6. 迁移路径（主选 Element Plus 路线）

不改代码的调研结论，供重制阶段落地参考：

### 6.1 主题层：根治「丑」，而不是换库
- 重点改 `web/src/shared/styles/element/index.css` 与 `tokens.css`：
  - 去掉「零圆角」——给 `--el-border-radius-base` 等设正常圆角（如 6~8px）。
  - 去掉「酸性黄 #FFFA00 主色」——换成现代品牌色或中性色；语义色保留 4 档（success/warning/danger/info）。
  - 换掉 `clip-path: var(--cut-btn)` 的切角按钮、`inset 3px 0 0` 竖条等「旧门户复刻」痕迹。
  - 保留「不写裸色值、全部走 `--c-*` token」的既有纪律——这是工程里做得好的部分。
- 视觉目标可参考三类现代后台设计语言：中立灰底 + 单一强调色的「线性轻量风」（类 Linear/Notion）或标准 SaaS 蓝白风。

### 6.2 引入按需引入（修复体积）
- 现状 `app.use(ElementPlus)` + 全量 `dist/index.css` 属「全量引入、零 tree-shaking」。
- 改为 `unplugin-vue-components` + `unplugin-auto-import`（ElementPlusResolver），只打包用到的组件与样式；这属于开发期依赖变更，需在重制阶段统一做（本调研不执行）。

### 6.3 是否保留现有 fetch 封装 —— ✅ 保留
- `forayFetch`（`src/shared/element/theme.ts`）是纯 fetch 封装，与 UI 库解耦，且已集中处理 token / tenant-id / `code!==0` 错误判定 / 三态 `useForayQuery`。**整体保留不动**。
- 唯一动作：把 `forayFetch`/`session.ts` 从 `shared/element/` 目录名含义里「解绑 Element」——它们本就与 Element 无关，可移动/重命名到 `shared/api/`（可选，纯卫生）。
- 表单提交沿用 `forayPost/forayDelete`，加载态交给 UI 库的按钮 loading/表单校验，不回退成手写 try/catch。

### 6.4 是否保留现有路由方式 —— ✅ 默认保留 hash 映射
- 现有 `App.vue` 的 `PAGES` 记录 + `go(href)` hash 映射，对 9 个页面的内部 OA 足够、无依赖、且已验证「导航↔页面一一对应」的测试契约。
- 已存在的 `?id=` 深链（`requestedId/clearRequestedId`）用 query string 实现，可继续保留。
- **触发改 vue-router 的条件**（当下不满足，故不引入）：需要嵌套路由、`/tasks/:id` 语义化路径、浏览器前进后退、路由级守卫/权限拦截时再引入官方 `vue-router`（轻量、无 UI 库绑定）。

### 6.5 移动端轻量打卡页
- 主选 Element Plus 下，用 `el-row/el-col` + 断点（沿用现有 `@media (max-width:900px)` 与 `--tap-min` 44px 口径）+ `el-dialog/el-card` 做卡片式打卡，足够「轻量」。
- 若打卡页未来要做成真·独立移动端（PWA/离线/原生打包），再评估 Quasar——它才是那类需求的强项，但当前「轻量页」不值得为它引入整个框架。

---

## 7. License 合规结论
全部候选核心库均为 **MIT**（Vuetify 的 npm `license` 字段为 MIT；PrimeVue 仓库 LICENSE 为 MIT；Ant Design Vue 仓库标 MIT）。满足「团队内部工具、license 宽松开源」的硬约束，无合规阻断项。

---

*本报告为纯调研产物，未修改任何代码/plan.md/其它 docs，未安装任何依赖。*