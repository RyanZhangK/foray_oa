# foray-ui 交互测试（真实页面 × 真实接口形状）

`npm run test` 用 `node --test` 驱动一套零额外依赖的交互测试：
真实 Vite 编译 `src/` 里的 Vue 页面，真实 axios 请求拦截器、Vue Router、Pinia 身份与权限判断，
**只有后端是假的**（`tests/lib/mock.mjs` 起的本地 HTTP 服务，按 API2 的接口契约应答）。

- 不连接数据库 / BPM / 远程服务；`/admin-api` 全部由本地 mock 应答，mock 监听随机端口。
- 浏览器用本机 Chrome/Chromium 无头模式（CDP，无需 puppeteer）；找不到时可用
  `BROWSER_CHROME_BIN=/path/to/chrome` 指定。
- 身份通过预置与登录后相同结构的 `localStorage`（`foray:accessToken`、`foray:user`
  平铺用户字段 + roles + permissions）切换，不绕过路由守卫与请求拦截器。
- 每个用例在末尾 `assertNoPageErrors`：页面有未捕获异常即失败。

运行：

```bash
cd foray-ui
npm run test
```

静态门禁仍是 `npm run typecheck`、`npm run lint`、`npm run build`；交互测试不依赖新增 npm 包。

## 覆盖的流程（按单元）

| 单元 | 用例文件内标题前缀 | 覆盖 |
| --- | --- | --- |
| 08 今日 | `08 首页` | 取消打卡不提交；失败保留并重试沿用同一 `clientRequestId`；成功后刷新今日记录与本周；今日记录不完整 / 待办失败的重试；待办数不冒充 0；看本周缺口深链 |
| 09 审批 | `09 审批` | 待办按 `taskId` 去重（四箱走同一 WorkPage）；流程记录抽屉；通过 `PUT /bpm/task/approve`、驳回失败保留原因并重试；无 `bpm:task:update` 或非本人任务不显示审批；抄送只读；`?processInstanceId` 关联流程；采购 / 假勤业务深链 |
| 10 公告 | `10 公告` | 打开自动已读但重要公告仍需显式确认（已读 ≠ 确认）；附件下载（非 JSON 判错）；不可见 / 无权限隐藏存在性并可重试；发布者管理列表、实名回执、归档、删除草稿、编辑更新；新建含重要确认与附件上传 |
| 11a 假勤申请 | `11a 申请` | `?date&weekStart` 预填补卡；缺原因 / 缺时间 / 时间倒挂前端拦截；提交失败重试沿用同一 `requestKey`；成功清空表单并深链新单；撤回后重拉；驳回修改重提带 `originalId` 且新 `requestKey`；非本人不显示操作；不可见隐藏存在性 |
| 11b 周结算 | `11b 考勤` | 实际 / 有效 / 目标 / 缺口 / 达标位；请假折算 20h 档 − 4h − 15h 实际 = 缺口 1h；版本历史（最新在上）与按本人+周起点查询；保留周起点入口 |
| 15 组织 | `15 组织` | 普通队员只见目录，无入队 / 交接 / 转组 / 离队；部门加载失败可重试；筛选下发 `keyword`、`deptId`；管理员入队缺目标部门拦截；转组失败保留弹窗重试；离队不传 `deptId`；交接缺任务 ID 拦截与 `{assigneeUserId, taskId, reason}` 请求 |
| 18 消息 | `18 消息` | 分类 / 已读筛选下发 `category`、`readStatus`；标为已读失败提示与重试（`PUT update-read?ids=`），成功后刷新状态；只对白名单合法的 `businessType` + `businessId` 渲染深链（NOTICE / REQUEST / PROCESS_INSTANCE），非法 id、空字段、0 编号不渲染；历史消息显示「其他」「状态未知」 |

接口形状以 API2 在任务 t2 给出的最终口径为准（组织 `GET /system/member/page` 行含
`id`=`userId`、`userId`、`nickname`、`deptId`、`deptName`、`mobile`、`email`；通知 `my-page`
过滤 `category` / `readStatus`，响应带 `category`、`businessType`、`businessId`；
`update-read?ids=1,2`；`handover` body `{taskId, assigneeUserId, reason}`）。
公告回执可见性（`canViewReceipts`）由后端按「本人所发或公告管理」返回，前端只按字段渲染。

## 目录

- `tests/interaction.test.mjs`：14 个用例，按单元分组；共享的 mock 路由注册函数在用例前就近定义。
- `tests/lib/harness.mjs`：启动 Vite 开发服务器（`/admin-api` 代理到 mock）+ 无头 Chrome，提供 `openAs(page, path, identity)`。
- `tests/lib/mock.mjs`：可记录请求（method / path / query / body）的本地 HTTP mock，返回 `{data}` 或 `{error}`。
- `tests/lib/cdp.mjs`：极简 CDP 客户端与 Chrome 查找 / 启动。
- `tests/lib/page.mjs`：页面导航、等待网络与脚本无异常、请求清空、`eval`。
- `tests/lib/actions.mjs`：按「当前可见」容器操作 Element Plus 的点击 / 填写 / 下拉 / 弹窗 / 确认框 / 附件等辅助函数。
