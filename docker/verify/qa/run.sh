#!/usr/bin/env bash
# Foray OA Issue 5 隔离 QA 运行入口（t25）
#
# 仅用于 github Actions ubuntu runner 上的临时 Compose 项目：
#   - 先等 4 个服务 healthy、后端 health UP、BPM 流程 foray_procurement 已部署；
#   - 按仓库根 cwd 依次调用 docker/verify/qa/api/run.sh 与 docker/verify/qa/browser/run.sh；
#   - API 入口在夹具及浏览器前置数据准备完成后写出本次专属 ready 标志 $QA_READY_FLAG；
#     仅标志存在时，API 普通断言失败也继续收集浏览器诊断；任一阶段失败最终仍失败；
#     基础设施/准备失败（API 未写标志）直接失败，不启动浏览器；
#   - 退出时把 server 日志最后 300 行脱敏后写到 $EVIDENCE_DIR/api/server-tail.log。
# 不部署、不连接 NAS/生产；不打印 ENV_FILE 内容；不在此脚本内 down 栈（由 workflow always 清理）。
#
# 输入：ENV_FILE（默认仓库根 .env.qa）、PROJECT/COMPOSE_PROJECT_NAME（默认 foray-qa）、
#       EVIDENCE_DIR（默认仓库根 artifacts/qa）、FORAY_API_URL、FORAY_UI_URL。
# 输出：白名单证据由 api/browser 脚本写入 EVIDENCE_DIR；本脚本只补 server-tail.log。
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
. "$ROOT_DIR/docker/verify/guard.sh"
ENV_FILE="${ENV_FILE:-$ROOT_DIR/.env.qa}"
PROJECT="${COMPOSE_PROJECT_NAME:-${PROJECT:-foray-qa}}"
# 防误连生产/NAS：QA 入口只接受隔离 Compose 项目与 QA env 文件（不打印文件内容）。
env_base="$(basename "$ENV_FILE")"
env_real_base="$(basename "$(readlink -f "$ENV_FILE" 2>/dev/null || printf '%s' "$ENV_FILE")")"
case "$env_base" in
  .env|.env.nas)
    echo "FATAL: 拒绝在 QA 入口使用生产环境文件（ENV_FILE 必须是隔离的 .env.qa/.env.verify）" >&2
    exit 1
    ;;
esac
case "$env_real_base" in
  .env|.env.nas)
    echo "FATAL: 拒绝在 QA 入口使用指向生产环境的 ENV_FILE 符号链接" >&2
    exit 1
    ;;
esac
case "$PROJECT" in
  foray-qa*|foray-verify*) ;;
  *)
    echo "FATAL: 拒绝运行：COMPOSE_PROJECT_NAME/PROJECT='$PROJECT' 不是隔离的 foray-qa*/foray-verify* 项目" >&2
    exit 1
    ;;
esac
# 新入口以显式 true 启用 OA；旧入口在 issue-6 传 false，仍依赖历史分支兼容。
# 在加载栈配置前锁定 workflow 入口，不能由 env 文件启用 QA 或伪造 hosted 身份。
case "${OA_QA-false}" in true|false) ;; *) echo 'FATAL: OA_QA 必须为 true 或 false' >&2; exit 1 ;; esac
case "${QA_PHASE3-false}" in true|false) ;; *) echo 'FATAL: QA_PHASE3 必须为 true 或 false' >&2; exit 1 ;; esac
OA_ENABLED=false
if [[ ${OA_QA:-false} == true || ${GITHUB_REF_NAME:-} == verify/issue-6-* || ${GITHUB_REF_NAME:-} == verify/issue-7-* ]]; then
  OA_ENABLED=true
  if [[ ${GITHUB_ACTIONS:-} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted \
      || ! ${GITHUB_RUN_ID:-} =~ ^[0-9]+$ || ! ${GITHUB_RUN_ATTEMPT:-} =~ ^[0-9]+$ \
      || ( $PROJECT != "foray-qa-${GITHUB_RUN_ID:-}-${GITHUB_RUN_ATTEMPT:-}" \
           && $PROJECT != "foray-verify-${GITHUB_RUN_ID:-}-${GITHUB_RUN_ATTEMPT:-}" ) ]]; then
    echo 'FATAL: OA QA 仅允许 GitHub-hosted runner 本次 run/attempt 的隔离栈' >&2
    exit 1
  fi
fi
export OA_QA="$OA_ENABLED"
readonly OA_ENABLED OA_QA QA_PHASE3 GITHUB_REF_NAME GITHUB_ACTIONS RUNNER_ENVIRONMENT GITHUB_RUN_ID GITHUB_RUN_ATTEMPT

EVIDENCE_DIR="${EVIDENCE_DIR:-$ROOT_DIR/artifacts/qa}"
mkdir -p "$EVIDENCE_DIR"
EVIDENCE_DIR="$(cd "$EVIDENCE_DIR" && pwd)"
QA_RUN_ID="${QA_RUN_ID:-${GITHUB_RUN_ID:-local}-$$}"
QA_READY_FLAG="${QA_READY_FLAG:-$EVIDENCE_DIR/.qa-ready-${QA_RUN_ID}}"
export ENV_FILE PROJECT
export COMPOSE_PROJECT_NAME="$PROJECT"
export EVIDENCE_DIR QA_RUN_ID QA_READY_FLAG
readonly EVIDENCE_DIR QA_RUN_ID QA_READY_FLAG

mkdir -p "$EVIDENCE_DIR/api" "$EVIDENCE_DIR/browser"

log() { printf '%s %s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$*"; }
fail() { log "FAIL: $*"; exit 1; }

[ -f "$ENV_FILE" ] || fail "缺少 ENV_FILE=$ENV_FILE"
[ -f "$ROOT_DIR/docker-compose.yml" ] || fail "缺少 docker-compose.yml"
cd "$ROOT_DIR"

# 只加载隔离 env 文件；不 echo、不 set -x，避免口令进入日志。
readonly ENV_FILE_BEFORE="$ENV_FILE"
readonly ENV_REAL_BEFORE="$(readlink -f "$ENV_FILE")"
readonly PROJECT_BEFORE="$PROJECT"
readonly COMPOSE_PROJECT_BEFORE="${COMPOSE_PROJECT_NAME:-}"
set -a
# shellcheck disable=SC1090
. "$ENV_FILE"
set +a
# 隔离 env 文件不得改写控制变量，否则 compose -p / 证据路径会被重定向到生产或其它栈。
if [ "${ENV_FILE:-}" != "$ENV_FILE_BEFORE" ] || [ "$(readlink -f "${ENV_FILE:-}" 2>/dev/null || true)" != "$ENV_REAL_BEFORE" ] \
    || [ "${PROJECT:-}" != "$PROJECT_BEFORE" ] || [ "${COMPOSE_PROJECT_NAME:-}" != "$COMPOSE_PROJECT_BEFORE" ]; then
  fail "ENV_FILE 不得改写 ENV_FILE/PROJECT/COMPOSE_PROJECT_NAME 隔离控制变量"
fi
PROJECT="$PROJECT_BEFORE"
COMPOSE_PROJECT_NAME="$PROJECT"
export PROJECT COMPOSE_PROJECT_NAME
export QA_DB_HOST=127.0.0.1

SERVER_PORT="${FORAY_SERVER_PORT:-48080}"
HTTP_PORT="${FORAY_HTTP_PORT:-18080}"
DB_NAME="${FORAY_DB_NAME:-foray_oa}"
MYSQL_ROOT_PASSWORD="${MYSQL_ROOT_PASSWORD:?缺少 MYSQL_ROOT_PASSWORD}"
export FORAY_SERVER_PORT="$SERVER_PORT" FORAY_HTTP_PORT="$HTTP_PORT" FORAY_DB_NAME="$DB_NAME"
FORAY_API_URL="${FORAY_API_URL:-http://127.0.0.1:${SERVER_PORT}}"
FORAY_UI_URL="${FORAY_UI_URL:-http://127.0.0.1:${HTTP_PORT}}"
FORAY_API_URL="${FORAY_API_URL%/}"
FORAY_UI_URL="${FORAY_UI_URL%/}"
foray_guard_loopback_url "$FORAY_API_URL" "FORAY_API_URL" || fail "QA 后端只能是本机回环地址"
foray_guard_loopback_url "$FORAY_UI_URL" "FORAY_UI_URL" || fail "QA 前端只能是本机回环地址"
export FORAY_API_URL FORAY_UI_URL
export QA_API_BASE="${FORAY_API_URL}/admin-api"

compose() {
  docker compose -p "$PROJECT" --env-file "$ENV_FILE" -f "$ROOT_DIR/docker-compose.yml" "$@"
}

# 口令只经容器环境变量 MYSQL_PWD 传给客户端，不出现在命令行参数。
mysql_exec() {
  local db="$1"; shift
  compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --default-character-set=utf8mb4 -uroot "$@"' sh "$@" "$db"
}

escape_sed_replacement() {
  printf '%s' "$1" | sed -e 's/[\\&|]/\\&/g'
}

capture_server_tail() {
  local tmp="$EVIDENCE_DIR/api/server-tail.log"
  mkdir -p "$EVIDENCE_DIR/api" 2>/dev/null || return 0
  {
    compose logs --no-color --tail=300 server 2>&1 \
      | sed -E \
        -e 's/(Bearer[[:space:]]+)[A-Za-z0-9._~+\/-]+/\1[REDACTED]/g' \
        -e 's/("(password|passwd|token|access_token|refresh_token|authorization|secret)"[[:space:]]*:[[:space:]]*")[^"]*/\1[REDACTED]/g' \
        -e 's/((password|passwd|token|access_token|refresh_token|authorization|secret)=)[^&[:space:]"]+/\1[REDACTED]/g' \
        -e 's/((password|passwd|token|access_token|refresh_token|authorization|secret)[[:space:]]*[:=][[:space:]]*")[^"]*/\1[REDACTED]/Ig' \
        -e 's/((password|passwd|token|access_token|refresh_token|authorization|secret)[[:space:]]*[:=][[:space:]]*)[^&",;[:space:]"]+/\1[REDACTED]/Ig' \
        -e 's/(Authorization[[:space:]]*[:=][[:space:]]*).*/\1[REDACTED]/Ig' \
        -e 's/((Set-)?Cookie[[:space:]]*:[[:space:]]*).*/\1[REDACTED]/Ig'
  } > "$tmp" 2>/dev/null || true
  # 合成随机口令本身也整体替换（防止以非标准格式落日志）。
  local v
  for v in "${MYSQL_ROOT_PASSWORD:-}" "${FORAY_DB_PASSWORD:-}" "${FORAY_REDIS_PASSWORD:-}" "${FORAY_ENCRYPTOR_PASSWORD:-}"; do
    [ -n "$v" ] || continue
    v="$(escape_sed_replacement "$v")"
    sed -i "s|${v}|[REDACTED]|g" "$tmp" 2>/dev/null || true
  done
  return 0
}

on_exit() {
  local rc=$?
  trap - EXIT
  capture_server_tail
  exit "$rc"
}
trap on_exit EXIT

wait_container_healthy() {
  local svc="$1" tries="${2:-60}" cid status i
  cid="$(compose ps -q "$svc" 2>/dev/null || true)"
  [ -n "$cid" ] || fail "找不到服务容器：$svc"
  for ((i = 1; i <= tries; i++)); do
    status="$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}' "$cid" 2>/dev/null || true)"
    if [ "$status" = "healthy" ]; then
      log "容器健康：$svc status=healthy cid=${cid:0:12}"
      return 0
    fi
    sleep 2
  done
  fail "容器未健康：$svc status=${status:-unknown}"
}

wait_http() {
  local url="$1" needle="$2" tries="${3:-60}" i code body="$EVIDENCE_DIR/.health.body"
  for ((i = 1; i <= tries; i++)); do
    code="$(curl -sS -o "$body" -w '%{http_code}' "$url" 2>/dev/null || true)"
    if [ "$code" = "200" ] && grep -q "$needle" "$body" 2>/dev/null; then
      rm -f "$body"
      log "健康检查通过：$url"
      return 0
    fi
    sleep 2
  done
  rm -f "$body"
  fail "健康检查失败：$url (last code=${code:-none})"
}

wait_bpm_definition() {
  local tries="${1:-120}" i count
  for ((i = 1; i <= tries; i++)); do
    count="$(mysql_exec "$DB_NAME" -N -B -e "SELECT COUNT(*) FROM bpm_process_definition_info i JOIN ACT_RE_PROCDEF p ON p.ID_ = i.process_definition_id WHERE i.deleted = 0 AND p.KEY_ = 'foray_procurement'" 2>/dev/null | tr -d '[:space:]' || true)"
    if [ -n "$count" ] && [ "$count" -gt 0 ] 2>/dev/null; then
      log "BPM 自动部署检查通过：foray_procurement 定义记录=$count"
      return 0
    fi
    sleep 2
  done
  fail "BPM 自动部署未就绪：foray_procurement 定义记录=0（已等待 $((tries * 2))s）"
}

log "QA 隔离环境：project=$PROJECT evidence=$EVIDENCE_DIR api=$FORAY_API_URL ui=$FORAY_UI_URL"
wait_container_healthy mysql
wait_container_healthy redis
wait_container_healthy server
wait_container_healthy ui
wait_http "${FORAY_API_URL}/actuator/health" '"status":"UP"' 90
wait_http "${FORAY_UI_URL}/" 'Foray OA' 90
wait_bpm_definition 120

API_RUNNER="$ROOT_DIR/docker/verify/qa/api/run.sh"
BROWSER_RUNNER="$ROOT_DIR/docker/verify/qa/browser/run.sh"
[ -f "$API_RUNNER" ] || fail "缺少 QA API 入口：$API_RUNNER"
[ -f "$BROWSER_RUNNER" ] || fail "缺少浏览器验收入口：$BROWSER_RUNNER"

log "第一阶段：QA API/DB 业务验证（$API_RUNNER）"
# 不用 `if ! ...` 包裹，避免丢失真实退出码；API 普通业务断言失败由 ready 标志区分：
# 标志存在表示夹具与浏览器前置数据已就绪，即使 API 失败也继续收集浏览器诊断；
# 标志不存在则按基础设施/准备失败处理，立即失败且不启动浏览器。
# 加载配置与健康检查之后清除旧标志，只认可 API 入口本次创建的普通文件。
rm -f -- "$QA_READY_FLAG"
set +e
QA_EVIDENCE_DIR="$EVIDENCE_DIR/api" \
  EVIDENCE_DIR="$EVIDENCE_DIR" \
  FORAY_API_URL="$FORAY_API_URL" \
  FORAY_UI_URL="$FORAY_UI_URL" \
  FORAY_DB_NAME="$DB_NAME" \
  FORAY_SERVER_PORT="$SERVER_PORT" \
  FORAY_HTTP_PORT="$HTTP_PORT" \
  bash "$API_RUNNER"
API_RC=$?
set -e

if [[ ! -f $QA_READY_FLAG || -L $QA_READY_FLAG ]]; then
  fail "API 阶段未创建本次 ready 标志（api exit=$API_RC, flag=$QA_READY_FLAG）；按基础设施/准备失败处理，不启动浏览器诊断"
fi

if [ "$API_RC" -eq 0 ]; then
  log "第一阶段 API/DB 通过；ready 标志已就绪，继续浏览器阶段"
else
  log "第一阶段 API/DB 存在失败（exit=$API_RC）；ready 标志已就绪，继续收集浏览器诊断（最终仍将失败）"
fi

oa_api() {
  TZ=Asia/Shanghai QA_EVIDENCE_DIR="$EVIDENCE_DIR/api" python3 "$ROOT_DIR/docker/verify/qa/api/$1.py" "${@:2}"
}
if [[ $OA_ENABLED == true ]]; then
  oa_api oa_migrations || fail 'OA migrations 失败，不启动浏览器验收'
  for scenario in oa08 oa10 oa11a oa11b oa15 oa18; do
    oa_api "$scenario" before || fail "OA $scenario before 失败，不启动浏览器验收"
  done
fi
log "第二阶段：浏览器页面验收（$BROWSER_RUNNER）"
set +e
QA_EVIDENCE_DIR="$EVIDENCE_DIR/browser" \
  EVIDENCE_DIR="$EVIDENCE_DIR" \
  FORAY_API_URL="$FORAY_API_URL" \
  FORAY_UI_URL="$FORAY_UI_URL" \
  FORAY_DB_NAME="$DB_NAME" \
  FORAY_SERVER_PORT="$SERVER_PORT" \
  FORAY_HTTP_PORT="$HTTP_PORT" \
  bash "$BROWSER_RUNNER"
BROWSER_RC=$?
set -e

if [ "$BROWSER_RC" -ne 0 ]; then
  log "FAIL: 浏览器阶段失败（exit=$BROWSER_RC）"
fi
# 第三阶段（Issue 7）：由 workflow 显式启用；失败必须传播到最终判定，
# 且不得进入仅在全成功后运行的 OA_QA after 钩子。QA 证据落 EVIDENCE_DIR/phase3。
PHASE3_RC=0
if [[ ${QA_PHASE3:-false} == true ]]; then
  PHASE3_RUNNER="$ROOT_DIR/docker/verify/qa/phase3/run.sh"
  [ -f "$PHASE3_RUNNER" ] || fail "缺少 Phase3 QA 入口：$PHASE3_RUNNER"
  log "第三阶段：Issue 7 Phase3 验收（$PHASE3_RUNNER）"
  set +e
  QA_EVIDENCE_DIR="$EVIDENCE_DIR/phase3" QA_PHASE3=true bash "$PHASE3_RUNNER"
  PHASE3_RC=$?
  set -e
  if [ "$PHASE3_RC" -ne 0 ]; then
    log "FAIL: Phase3 验收失败（exit=$PHASE3_RC）"
  fi
fi
if [ "$API_RC" -ne 0 ] || [ "$BROWSER_RC" -ne 0 ] || [ "$PHASE3_RC" -ne 0 ]; then
  fail "QA 未全部通过（api exit=$API_RC, browser exit=$BROWSER_RC, phase3 exit=$PHASE3_RC）；证据已保留"
fi

if [[ $OA_ENABLED == true ]]; then
  oa_api oa08 after
  oa_api oa09
  oa_api oa10 after
  oa_api oa11b after
  oa_api oa15 after
  oa_api oa18 after
  oa_api oa11a after
fi
log "QA 全部通过（api + browser）"
