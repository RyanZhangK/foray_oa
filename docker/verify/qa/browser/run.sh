#!/usr/bin/env bash
# Issue #5 / #6 浏览器验收（A–F）入口。
#
# 调用约定（由 docker/verify/qa/run.sh 在四个容器 healthy 且 api 夹具载入后调用）：
#   QA_EVIDENCE_DIR=$EVIDENCE_DIR/browser bash docker/verify/qa/browser/run.sh
#
# 只连接已启动的真实 UI / API（不启停服务、不改库、不建身份）；证据只写
# QA_EVIDENCE_DIR（默认 $EVIDENCE_DIR/browser 或 /tmp/foray-qa-browser）。
#
# 退出码：0 全部断言通过；1 有断言失败（仍写报告与已采集截图）；2 环境/配置错误
# （缺 Node 20+、缺 Chrome、UI/API 不可达）。详见 README.md。
set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
QA_DIR="$(dirname "$SCRIPT_DIR")"
python3 -B "$QA_DIR/attachment_db.py" entry-check >/dev/null || exit 2

if ! command -v node >/dev/null 2>&1; then
  echo "[browser] 缺少 Node.js（需要 20+）；环境未就绪。" >&2
  exit 2
fi
NODE_MAJOR="$(node -p 'process.versions.node.split(".")[0]' 2>/dev/null || echo 0)"
if [ "${NODE_MAJOR:-0}" -lt 20 ]; then
  echo "[browser] Node.js 版本过低：$(node -v 2>/dev/null || echo unknown)，需要 20+。" >&2
  exit 2
fi

# 与 api 夹具/服务端（Asia/Shanghai）对齐「今日/本周」口径；CI 运行器默认 UTC 时必须固定。
export TZ="${BROWSER_TZ:-Asia/Shanghai}"

exec node "$SCRIPT_DIR/browser.mjs" "$@"
