# Phase3 验收脚本（Issue #7）

真实运行仅限 GitHub-hosted 当前 run/attempt 创建并验证的 `foray-qa-<run>-<attempt>` 栈（`.env.qa` + 所有权记录 + DB-only 附件配置）；全部使用合成数据，不写生产、不打印凭据、不提交本地证据。

## 入口

`docker/verify/qa/run.sh` 在既有 API/browser 之后、失败判定之前增加（由 C2 接线）：

```bash
PHASE3_RC=0
if [[ ${QA_PHASE3:-false} == true ]]; then
  QA_EVIDENCE_DIR="$EVIDENCE_DIR/phase3" bash "$ROOT_DIR/docker/verify/qa/phase3/run.sh" || PHASE3_RC=$?
fi
```

新 full QA Workflow 显式启用 `QA_PHASE3=true`；旧入口仍只在 `verify/issue-7-*` 启用。`EVIDENCE_DIR` 为 `artifacts/qa`。
真实 QA 入口、Phase3 入口与浏览器入口会在业务 SQL、HTTP、Chrome 之前验证本轮拥有的容器及三个固定回环端口；不可使用其它本地栈或伪造 runner 标识。
本地只支持不访问真实栈的合成预检：

```bash
python3 -B docker/verify/qa/phase3/selftest.py
node --test docker/verify/qa/phase3/browser/upload-diagnostic.test.mjs
```

## 组成与顺序

1. `prepare_fixture.py` — 清理/重建 QA7 ID 段（9101–9199、7101–7102；业务 61001+；自增 ID 不硬编码），身份/角色/部门、考勤 13 周边界夹具；写 `fixture-meta.json`。
2. `finance_api_qa.py` — G1–G10 + X（资金/归还/退款/权限/幂等/并发/统计/离群保留/附件/通知），结果 `finance/results_finance.json`。
3. `attendance_api_qa.py` — A1–A16 中 API 可测部分（范围/阈值/跨日/请假/版本/权限/合约），结果 `attendance/results_attendance.json`。
4. `browser/run.sh` → `browser/phase3.mjs` — 零 npm 依赖真实 Chrome（CDP pipe，非 Playwright，真实 `/login`）：16 页 × 7 视口浅色、16 页深色 1366、3 页跟随系统、8 核心页 390 深色、1280 补充；9 页 loading/empty/error；a11y；3 个打印对象（PNG+PDF）；刷新联动。结果 `browser/report.{md,json}`、`layout.json`、`a11y.json`、`copy-scan.json`、`console.log`、`shots/`。
5. `acceptance_index.py` — 汇总 → `acceptance-index.json` + `report.md`；缺失结果组/浏览器断言一律 `not_run`，不静默通过。

## 场景

`PHASE3_BROWSER_SCENARIOS=full|matrix|states|finance-ui|attendance-ui|print|a11y|refresh`（逗号分隔）。

## 证据

CI：`artifacts/qa/phase3/**`（白名单：json/log/md/png/pdf，排除 env/凭据）；本地：`.dsh-tmp/phase3/qa/`、`.dsh-tmp/phase3/screenshots/`。证据记录 sha/run_id/attempt/seed；同版由 `GITHUB_SHA` 写入索引。

## 已知边界

- 本地不运行真实 Phase3 栈；合成预检不会连接 DB、API、UI 或 Docker daemon。
- 60s 低频刷新在 `QA_REFRESH_SLOW=1` 时等待 61s；隐藏/午夜/请求中二次变更由 t12 专项复核（浏览器报告标 skipped，不计通过）。
- 页面定位优先 `data-*`/角色文本回退；缺实现/缺 data 属性会以失败记录，不静默跳过。
- 9106 持 25750/25751 仍不得确认/作废应退返还（Captain 纠偏）；9106+25730 登记/指定 403；9104=25701 且保留 week:query；`/heatmap/members` 无参、排序 deptId asc(null 最后), userId asc。
