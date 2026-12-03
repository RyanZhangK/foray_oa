# t6 交付说明 — 考勤模块页（/attendance）

> 范围：`foray-ui/src/views/attendance/*`、`foray-ui/src/mock/attendance.ts`、`foray-ui/src/api/attendance.ts`、
> `foray-ui/src/utils/format.ts`（新增两个格式化函数）、`foray-ui/src/components/ds/DsMetric.vue`（新增可选 `tone`）。
> 数据契约对齐后端 `foray_attendance_*` 表与 `ForayAttendanceWeekController` / `PunchController` / `LeaveController` / `DutyController`。

## 1. 页面回答的三个问题

| 区域 | 回答 | 落点 |
| --- | --- | --- |
| 本周打卡（左上，仅本周） | 现在能不能打卡、今天记了多少、时间轴走到哪 | `AttendanceToday.vue` |
| 周工时表（中） | 七天逐天记录 + 周合计 vs 30h 门槛 | `AttendanceWeekTable.vue` |
| 周结算历史（左下） | 这一周的结论是哪一次结算出的、之前各版本多少 | `AttendanceHistory.vue` |
| 请假与值日（右侧栏） | 谁请假、谁值日（跟随当前查看的那一周） | `AttendanceSide.vue` |
| 工时怎么算（右侧栏） | 规则四条，避免"为什么这天没算"的追问 | `AttendanceView.vue` |

## 2. 合同项对照

| 合同要求 | 实现 |
| --- | --- |
| 本周打卡卡：签到/签退按钮占位 + 时间轴 | 只在本周显示；按钮按「最后一条打卡」互斥启用（签到 / 签退），点击走 `punchApi({punchType, clientRequestId})`，mock 模式只提示「演示模式…」；时间轴 44px 行，每行 = 时刻 · 状态点 · 签到/签退/在岗中 · 段时长 |
| 周工时表：7 天 × 打卡/时长/异常 | 行网格 `minmax(150px,auto) minmax(0,1fr) 72px 96px`，行高 44px；日期格 = `12/3 周四` + 状态标签；打卡列 mono 11px；时长 `Xh Ym` mono；末列是当天条（宽 ≤96px，未闭合橙、其余中性灰、未来天不画） |
| 周合计 vs 要求进度条，达标绿 / 未达标橙 | 合计行 mono 15px + 门槛 12px + 结论（`TONE_TEXT_VAR` 染色的「还差 3h 30m」/「已达标」）+ 6px 进度条（`role=progressbar`）；橙 `#ff9f0a`、绿 `#30d158`，结算后未达标用 `#ff6b62` |
| 周结算历史：版本号 + 快照只追加 | 每行「周一 11/23 – 周日 11/29 · 版本 N · 达标/未达标 · 22h / 30h · 少了多少 · 结算于 …（定时任务/手动）」；版本号重复时提示「版本号会停在同一个值」 |
| 请假与值日侧栏 | 请假按日期倒序、类型词取 `LEAVE_KIND_LABEL`（事假/病假/公假/其他）；值日把「按日期」与「按星期」两条规则合成七天，按星期的那条标「每周轮值」 |
| 数值一律 SF Mono，时长「Xh Ym」 | 新增 `formatSpan(minutes)` → `3h 30m` / `45m` / `4h`；所有数值类文字 `font-family: var(--font-mono)` + `var(--font-numeric)` |
| 空态 / 加载态给方向 | 加载时 `.attend.is-loading` 降不透明度；今天未打卡时给「到实验室后点签到…」；本周未记录给「到实验室点一次签到，这里就会按天长出来」；历史为空给「第一次结算之后，这里会出现版本号与结论」 |
| 断点 | JS 计算（`viewportWidth` + resize）：≥1280 两列（主栏 1.55fr + 侧栏 1fr）、<1280 单列、<768 周表换卡片视图 |

## 3. 与后端的字段对齐（含两处前端宽容）

- 打卡请求体字段是 **`punchType: 1 | 2`**（不是 `type: 'IN' | 'OUT'`），`clientRequestId` 必填做幂等 —— `punchApi` 按这个签名。
- `getWeekVersionsApi(userId, weekStart, pageSize = 20)` 对齐 `/foray/attendance/week/versions`（按 `calculation_version` 升序，页面里最新的排最上面）。
- **宽容字段 `AttendanceDayVO.workedMinutes`**：后端 `DayRow` 只有 `workedSeconds`，折算后才有分钟；前端的 `dayMinutes(day)` 先看 `workedMinutes`，没有就用 `workedHours`，两者都没有就是 0。后端补上 `workedMinutes` 时页面无需改动。
- `week.days` 可以为空（后端未回填时）：周表给「这一周还没开始记」，合计行照常显示 0 / 30h。
- 打卡卡的「今天」= `/punch/my-page` 里 `punchTime` 是今天的记录；演示数据里今天的 3 条（09:02 / 12:10 / 13:20）与周表「未闭合」行是同一天同一对时间。

## 4. 演示数据（src/mock/attendance.ts）

- **所有日期都相对「今天」推**：`dayOfDate(offset)` 以今天为基准反推周一，`todayAt(h, m)` 直接是今天。原来用「周一 + N 天」，周四打开时「今天」的签到会落到周一，周六周日却挂着签到 —— 这个坑写进了文件头注释。
- `mockMyWeek`：26.5h / 30h，未结算，周三请假，今天那行「未闭合」（就一次签到 + 中午签退），未来三天空。
- `mockLastWeek`：已结算（版本 1，定时任务），22h 未达标。
- `mockWeekVersions`：四周，展示「指纹没变不涨版本」（上上周与上上上周都是版本 2）。
- `mockPunches`：周一、周二进出一对 + 周四一条作废签退；今天的 3 条由 `todayPunches` 提供，`mockTodayPunches` 是二者按 todayIso 过滤后的结果（页面只读周记录，不重复拼）。
- `mockLeaves`（事假/病假/公假各一条）、`mockDutyRows`（按日期 + 按星期各一条）、`mockDutyOf(dateIso)`。

## 5. 验证

| 检查 | 结果 |
| --- | --- |
| `npx prettier --check "src/**/*.{ts,vue,css,scss}"` | 通过 |
| `npx eslint . --max-warnings 0` | 通过 |
| `npx vue-tsc --noEmit` | 通过 |
| `npm run build` | 通过（AttendanceView chunk 约 20 kB / gzip 8 kB） |
| 1440 / 1280 / 390 三宽 `scrollWidth == clientWidth` | 是（1440 本周与上周都测了） |
| 周表行高 | 28px 表头 + 7×44px 行 |
| 进度条 | 26.5/30 → 橙 `rgb(255,159,10)`，88% |
| 点「签到」 | 弹「演示模式：签到没有写进数据库。接上后端后这里会真的打卡。」 |
| 390 宽 | 周表换 7 张卡片，单列侧栏 |

截图：`docs/screenshots-t6/`（01 本周 1440、02 上周 1440、03 1280、04 390、05 点签到后的提示）。

## 6. 已知偏差

1. 签到/签退、补卡、请假申请都没有接后端写接口（合同要求"按钮占位"）：点击只提示演示模式 / 下一阶段接入。
2. 打卡卡的时间轴按「签到→签退」线性配段，没有覆盖"一天多次进出 + 作废"的全部边角（作废打卡会被过滤掉，但不会在时间轴上划掉显示）。
3. 周表「打卡」列只显示当天首末两条（后端 DayRow 也只有这两个字段），中间的多段要等补卡/明细接口。
4. 值日只读 mock 的 `mockDutyRows`；真实项目要拉 `/duty/page` 才能拿到整周排班（接口已有，页面暂未接）。
