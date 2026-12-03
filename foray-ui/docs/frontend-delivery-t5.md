# t5 交付：日程模块（月历 / 周历 / 看板 + 详情抽屉）

> 范围：`/schedule` 一页，数据契约对齐后端 `foray_schedule`。骨架阶段只读 + 本地交互占位，写接口一条都没接。

## 1. 做了什么

| 合同要求 | 落地 |
| --- | --- |
| 数据契约对齐 `foray_schedule` | `src/api/schedule.ts` 补 `SchedulePriority`（LOW/NORMAL/HIGH/URGENT）、`ScheduleParticipantRole`（1 负责人 / 2 参与人 / 3 关注者）、`SCHEDULE_PRIORITY_LABEL / ORDER`、`toSchedulePriority()`；`ScheduleVO` 沿用后端 RespVO 字段，未另造 |
| 月历：时间点=标记，时间段=贯穿条，跨天断行 | `src/views/schedule/ScheduleMonth.vue`（+ `range.ts` 逐日切片：`start/middle/end/single`） |
| 周历 | `ScheduleWeek.vue`：6:00–24:00 轴，每小时 44px；重叠按「同一时刻最多几段」分列；今天的列提一档明度 + 现在时刻线 |
| 看板按优先级四列，拖拽只改本地状态 | `ScheduleBoard.vue`：列表头写明「拖拽只在这个页面里挪位置，不会改到库里的优先级」，不调 API、不写存档 |
| 详情抽屉（毛玻璃浮层）+ 提醒列表占位 | `ScheduleDetail.vue`（`el-drawer` 480px，视觉沿用 `element-theme.css` 对 drawer 的毛玻璃定义），含参与人按 role 分组、提醒（提前 N 分钟 / 触发时刻 / 状态）、备注、取消占位 |
| mock 放 `src/mock/schedule.ts` | 16 条：上月已完成、本周进行中、时间点（纯日期 / 精确时刻）、单日时间段、跨天跨周末、已取消、四档优先级齐全；另加两条**跨年**（明年 1 月）排期，12 月左翻不是空的 |
| 44px 行高与 4px 栅格 | 周历每小时 44px、块 4px 取整；月历条 20px（4×5）、格高 100px（4×25）；看板列最小高 264px（6×44） |

其他：`src/views/schedule/range.ts`（纯函数：切片、排序、42 格月网格、重叠判定）、`ScheduleChip.vue`（月条 / 周块 / 看板卡 / 列表行四种形态共用一个壳）、`src/utils/format.ts` 加 `startOfMonth` / `addMonths`、`src/mock/index.ts` 改为从 `./schedule` 转发（首页 `import { mockSchedules } from '@/mock'` 不受影响）。

## 2. 断点与几何

视口相关的列数一律由 JS 算好再传组件（t4 的教训：不要指望 SFC 里的媒体查询承载布局）。

| 视图 | ≥1280 | 768–1279 | <768 |
| --- | --- | --- | --- |
| 月历 | 7 列 × 6 行的日期格 | 同左 | **单列日程清单**（日期 + 条目，44px 行） |
| 周历 | 7 列 + 56px 时刻沟 | 同左（列变窄） | 横向可划，列宽 112px，沟 40px |
| 看板 | 4 列 | **1 列** | 1 列 |

看板为什么 <1280 直接一列：四列各塞一张 ~240px 的牌读不动；两列每列 ~310px 仍挤，且优先级四列被切成两屏反而看不出分布。单列纵向排，列头照样带计数与说明。

## 3. 交互

- 点任一条目 / 看板卡 → 右侧抽屉；抽屉内「取消这条日程」只给落点（`ElMessage` 说明接口接好后生效），文案写明结果。
- 看板：HTML5 拖拽（拖到某一列 = 追加到该列末尾，拖到某张牌 = 插到它前面）；键盘 `Alt + ↑↓` 换列、`Alt + ←→` 调列内顺序，重排后焦点回到同一张牌；列头/卡片 `aria-label` 带优先级与键位。
- 空区间：显示空态 + **前后最近三条**（可点击跳到对应月份/周），不是只给一个空盒子。
- 已取消的日程：月历显示为灰色划掉；周历不占时间轴（它不真正占时间），只出现在「全天」行。

## 4. 验证

| 检查 | 结果 |
| --- | --- |
| `npx prettier --check "src/**/*.{ts,vue,css,scss}"` | 全部通过 |
| `npx eslint . --max-warnings 0` | 通过 |
| `npx vue-tsc --noEmit` | 通过 |
| `npm run build` | ✓ 8.3s，`ScheduleView` chunk 26.0 kB / gzip 10.2 kB |
| 1440 月/周/看板 + 抽屉 | 截图 `docs/screenshots-t5/01–05` |
| 390 月/周/看板 | 截图 `06–08`；`scrollWidth == clientWidth == 390`，无横向滚动 |
| 1280 | `scrollWidth == clientWidth == 1280`；看板单列（`09`） |
| 看板 Alt+↓ | 探针：`110 预选赛赛程发布` 从紧急列（x=272）移到高列（x=563），焦点仍在 `data-board-card="110"`，四列计数 2/4/2/2（`04`） |

截图均在 headless Chrome（CDP 驱动：`Emulation.setDeviceMetricsOverride` + 真实 `KeyboardEvent`）下取得。

## 5. 已知偏差 / 留给后续

1. 写接口未接：新建/编辑/取消/参与人/提醒都只到界面与占位提示，`getSchedulesInRangeApi` 与页面之间还差一层 mock 切换（当前页面直接取 `mockSchedules` 再按区间过滤）。
2. 周历在上一个版本里出现过「同一列的多段日程被 0 宽度列位压成一整块色」的问题，原因是把「已排到第几列」当成了总列数；已改为先算「同一时刻最多几段」再分列。该缺陷说明：**密集日历的视觉断言必须看渲染后的块宽度，不能只看数据**。
3. 看板 <1280 单列是本轮的设计决定（见 §2），design-brief 只规定了 Bento 首页的 4/2/1 断点，未覆盖日程页；若设计侧要两列，改 `ScheduleView.vue` 的 `boardColumns` 一处即可。
4. 时间点在看板上只显示日期（`formatDateTime`），与月历「标记 + 时刻」的表述略有差别；统一到「日期 + 时刻」需要后端补 `startTime` 的纯时刻字段，暂按 VO 现有的 `startAt` 处理。