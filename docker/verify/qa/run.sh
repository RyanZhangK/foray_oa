#!/usr/bin/env bash
# Foray OA Issue 5 隔离 QA 运行入口（t25）
#
# 仅用于 github Actions ubuntu runner 上的临时 Compose 项目：
#   - 先等 4 个服务 healthy、后端 health UP、BPM 流程 foray_procurement 已部署；
#   - 按仓库根 cwd 依次调用 docker/verify/qa/api/run.sh 与 docker/verify/qa/browser/run.sh；
#   - 退出时把 server 日志最后 300 行脱敏后写到 $EVIDENCE_DIR/api/server-tail.log。
# 不部署、不连接 NAS/生产；不打印 ENV_FILE 内容；不在此脚本内 down 栈（由 workflow always 清理）。
#
# 输入：ENV_FILE（默认仓库根 .env.qa）、PROJECT/COMPOSE_PROJECT_NAME（默认 foray-qa）、
#       EVIDENCE_DIR（默认仓库根 artifacts/qa）、FORAY_API_URL、FORAY_UI_URL。
# 输出：白名单证据由 api/browser 脚本写入 EVIDENCE_DIR；本脚本只补 server-tail.log。
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
ENV_FILE="${ENV_FILE:-$ROOT_DIR/.env.qa}"
PROJECT="${COMPOSE_PROJECT_NAME:-${PROJECT:-foray-qa}}"
EVIDENCE_DIR="${EVIDENCE_DIR:-$ROOT_DIR/artifacts/qa}"
export ENV_FILE PROJECT
export COMPOSE_PROJECT_NAME="$PROJECT"
export EVIDENCE_DIR

mkdir -p "$EVIDENCE_DIR/api" "$EVIDENCE_DIR/browser"

log() { printf '%s %s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$*"; }
fail() { log "FAIL: $*"; exit 1; }

[ -f "$ENV_FILE" ] || fail "缺少 ENV_FILE=$ENV_FILE"
[ -f "$ROOT_DIR/docker-compose.yml" ] || fail "缺少 docker-compose.yml"
cd "$ROOT_DIR"

# 只加载隔离 env 文件；不 echo、不 set -x，避免口令进入日志。
set -a
# shellcheck disable=SC1090
. "$ENV_FILE"
set +a

SERVER_PORT="${FORAY_SERVER_PORT:-48080}"
HTTP_PORT="${FORAY_HTTP_PORT:-18080}"
DB_NAME="${FORAY_DB_NAME:-foray_oa}"
MYSQL_ROOT_PASSWORD="${MYSQL_ROOT_PASSWORD:?缺少 MYSQL_ROOT_PASSWORD}"
export FORAY_SERVER_PORT="$SERVER_PORT" FORAY_HTTP_PORT="$HTTP_PORT" FORAY_DB_NAME="$DB_NAME"
FORAY_API_URL="${FORAY_API_URL:-http://127.0.0.1:${SERVER_PORT}}"
FORAY_UI_URL="${FORAY_UI_URL:-http://127.0.0.1:${HTTP_PORT}}"
FORAY_API_URL="${FORAY_API_URL%/}"
FORAY_UI_URL="${FORAY_UI_URL%/}"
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
  for v in "${MYSQL_ROOT_PASSWORD:-}" "${FORAY_DB_PASSWORD:-}" "${FORAY_REDIS_PASSWORD:-}"; do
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
QA_EVIDENCE_DIR="$EVIDENCE_DIR/api" \
  EVIDENCE_DIR="$EVIDENCE_DIR" \
  FORAY_API_URL="$FORAY_API_URL" \
  FORAY_UI_URL="$FORAY_UI_URL" \
  FORAY_DB_NAME="$DB_NAME" \
  FORAY_SERVER_PORT="$SERVER_PORT" \
  FORAY_HTTP_PORT="$HTTP_PORT" \
  bash "$API_RUNNER"

log "第二阶段：浏览器页面验收（$BROWSER_RUNNER）"
QA_EVIDENCE_DIR="$EVIDENCE_DIR/browser" \
  EVIDENCE_DIR="$EVIDENCE_DIR" \
  FORAY_API_URL="$FORAY_API_URL" \
  FORAY_UI_URL="$FORAY_UI_URL" \
  FORAY_DB_NAME="$DB_NAME" \
  FORAY_SERVER_PORT="$SERVER_PORT" \
  FORAY_HTTP_PORT="$HTTP_PORT" \
  bash "$BROWSER_RUNNER"

log "QA 全部通过（api + browser）"
