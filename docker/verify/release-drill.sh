#!/usr/bin/env bash
# Foray OA 隔离发布演练：备份恢复 + 全部增量迁移 UP 两次/DOWN/再 UP + 失败回滚
#                    + 真实上一版本镜像回滚（previous 由基线提交构建，不是同构建 retag）
#
# 仅用于临时 Compose 项目（Actions ubuntu runner 或本机隔离栈），绝不连接 NAS/生产。
# 依赖：docker compose、curl、mysqldump（容器内）、python3、bash。
# 输入：ENV_FILE（默认仓库根 .env.verify）、COMPOSE_PROJECT_NAME（默认 foray-verify）、
#       EVIDENCE_DIR（默认仓库根 artifacts）、BASELINE_SHA（上一版本提交）、CURRENT_SHA（当前提交）、
#       PREVIOUS_IMAGE_TAG（默认 foray-oa-server:verify-previous）、DRILL_ADMIN_USERNAME/PASSWORD
#       （仅隔离环境一次性管理员凭据，由 workflow 随机生成后写入数据库，不落日志）。
# 输出：artifacts/recovery-drill.log、artifacts/rollback-drill.log、rollback-images.txt 与证据文件；
#       非零退出即演练失败。
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
. "$ROOT_DIR/docker/verify/guard.sh"
ENV_FILE="${ENV_FILE:-$ROOT_DIR/.env.verify}"
PROJECT="${COMPOSE_PROJECT_NAME:-${PROJECT:-foray-verify}}"
EVIDENCE_DIR="${EVIDENCE_DIR:-$ROOT_DIR/artifacts}"
mkdir -p "$EVIDENCE_DIR"
WORK_DIR="$(mktemp -d)"
trap 'rm -rf "$WORK_DIR"' EXIT
LOG="$EVIDENCE_DIR/recovery-drill.log"
ROLLBACK_LOG="$EVIDENCE_DIR/rollback-drill.log"
: > "$LOG"
: > "$ROLLBACK_LOG"

log() { printf '%s %s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$*" | tee -a "$LOG"; }
rlog() { printf '%s %s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$*" | tee -a "$ROLLBACK_LOG"; }
fail() { log "FAIL: $*"; exit 1; }

[ -f "$ENV_FILE" ] || fail "缺少 ENV_FILE=$ENV_FILE"
# 防误连生产/NAS：演练只接受隔离 Compose 项目与隔离 env 文件。
env_base="$(basename "$ENV_FILE")"
env_real_base="$(basename "$(readlink -f "$ENV_FILE" 2>/dev/null || printf '%s' "$ENV_FILE")")"
case "$env_base" in
  .env|.env.nas) fail "拒绝在发布演练中使用生产环境文件 ENV_FILE=$ENV_FILE" ;;
esac
case "$env_real_base" in
  .env|.env.nas) fail "拒绝在发布演练中使用指向生产环境的 ENV_FILE 符号链接" ;;
esac
case "$PROJECT" in
  foray-qa*|foray-verify*) ;;
  *) fail "拒绝演练：COMPOSE_PROJECT_NAME/PROJECT='$PROJECT' 不是隔离的 foray-qa*/foray-verify* 项目" ;;
esac
export PROJECT COMPOSE_PROJECT_NAME="$PROJECT"
ENV_FILE_BEFORE="$ENV_FILE"
ENV_REAL_BEFORE="$(readlink -f "$ENV_FILE")"
PROJECT_BEFORE="$PROJECT"
COMPOSE_PROJECT_BEFORE="${COMPOSE_PROJECT_NAME:-}"
set -a
# shellcheck disable=SC1090
. "$ENV_FILE"
set +a
if [ "${ENV_FILE:-}" != "$ENV_FILE_BEFORE" ] || [ "$(readlink -f "${ENV_FILE:-}" 2>/dev/null || true)" != "$ENV_REAL_BEFORE" ] \
    || [ "${PROJECT:-}" != "$PROJECT_BEFORE" ] || [ "${COMPOSE_PROJECT_NAME:-}" != "$COMPOSE_PROJECT_BEFORE" ]; then
  fail "ENV_FILE 不得改写 ENV_FILE/PROJECT/COMPOSE_PROJECT_NAME 隔离控制变量"
fi
PROJECT="$PROJECT_BEFORE"
COMPOSE_PROJECT_NAME="$PROJECT"
export PROJECT COMPOSE_PROJECT_NAME

DB="${FORAY_DB_NAME:-foray_oa}"
RESTORE_DB="${DB}_restore"
FAIL_DB="${DB}_fail"
MYSQL_ROOT_PASSWORD="${MYSQL_ROOT_PASSWORD:?缺少 MYSQL_ROOT_PASSWORD}"
export MYSQL_ROOT_PASSWORD
SERVER_PORT="${FORAY_SERVER_PORT:-48080}"
HTTP_PORT="${FORAY_HTTP_PORT:-18080}"
ADMIN_USERNAME="${DRILL_ADMIN_USERNAME:-admin}"
ADMIN_PASSWORD="${DRILL_ADMIN_PASSWORD:?缺少 DRILL_ADMIN_PASSWORD（仅隔离环境一次性管理员口令）}"
BASELINE_SHA="${BASELINE_SHA:?缺少 BASELINE_SHA（真实上一版本镜像对应的提交）}"
CURRENT_SHA="${CURRENT_SHA:-$(git -C "$ROOT_DIR" rev-parse HEAD 2>/dev/null || true)}"
PREVIOUS_IMAGE_REF="${PREVIOUS_IMAGE_TAG:-foray-oa-server:verify-previous}"
NEW_IMAGE_REF="foray-oa-server:local"

compose() {
  docker compose -p "$PROJECT" --env-file "$ENV_FILE" -f "$ROOT_DIR/docker-compose.yml" "$@"
}

compose_previous() {
  docker compose -p "$PROJECT" --env-file "$ENV_FILE" \
    -f "$ROOT_DIR/docker-compose.yml" -f "$WORK_DIR/compose-previous.yml" "$@"
}

mysql_exec() {
  local db="$1"; shift
  # 口令只经容器环境变量 MYSQL_PWD 传给客户端，不出现在宿主/容器进程参数中
  compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --default-character-set=utf8mb4 -uroot "$@"' sh "$@" "$db"
}

dump_db() {
  local db="$1"
  compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysqldump --default-character-set=utf8mb4 -uroot --single-transaction --routines --triggers --set-gtid-purged=OFF "$1"' sh "$db"
}

wait_health() {
  local url="$1" needle="$2" tries="${3:-90}"
  local i body="$EVIDENCE_DIR/.health.body"
  for ((i = 1; i <= tries; i++)); do
    code="$(curl -s -o "$body" -w '%{http_code}' "$url" || true)"
    if [ "$code" = "200" ] && grep -q "$needle" "$body"; then
      rm -f "$body"; return 0
    fi
    sleep 2
  done
  log "health 失败：$url (last code=${code:-none})"
  rm -f "$body"
  return 1
}

wait_container_healthy() {
  local svc="$1" tries="${2:-90}" cid status i
  cid="$(compose ps -q "$svc")"
  [ -n "$cid" ] || fail "找不到服务容器：$svc"
  for ((i = 1; i <= tries; i++)); do
    status="$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}' "$cid")"
    if [ "$status" = "healthy" ]; then
      log "容器健康：$svc status=healthy cid=${cid:0:12}"
      return 0
    fi
    sleep 2
  done
  log "容器未健康：$svc status=$status"
  return 1
}

server_image_id() { docker inspect -f '{{.Image}}' "$(compose ps -q server)" | tr -d '[:space:]'; }
server_image_label() {
  docker image inspect -f '{{ index .Config.Labels "org.opencontainers.image.revision" }}' "$1"
}

# 只输出业务字段；口令/Token 不入日志。所有 API 调用集中在隔离 Compose 的回环端口。
api() {
  local method="$1" path="$2" data="${3:-}" token="${4:-}"
  local args=(-sS -m 60 -X "$method" "http://127.0.0.1:${SERVER_PORT}/admin-api${path}" -H 'tenant-id: 1')
  [ -z "$token" ] || args+=(-H "Authorization: Bearer $token")
  if [ -n "$data" ]; then
    args+=(-H 'Content-Type: application/json' --data-binary "$data")
  fi
  curl "${args[@]}"
}

json_path() {
  python3 -c '
import json, sys
path = sys.argv[1]
d = json.load(sys.stdin)
if isinstance(d, dict) and "code" in d and d["code"] != 0:
    raise SystemExit("接口返回失败 code=%s msg=%s" % (d["code"], d.get("msg")))
cur = d
for part in path.split("."):
    if not part:
        continue
    if part.endswith("]"):
        name, idx = part[:-1].split("[")
        cur = cur[name][int(idx)]
    else:
        cur = cur[part]
print(cur)
' "$1"
}

api_login() {
  local payload resp
  payload="$(ADMIN_USERNAME="$ADMIN_USERNAME" ADMIN_PASSWORD="$ADMIN_PASSWORD" python3 -c '
import json, os
print(json.dumps({"username": os.environ["ADMIN_USERNAME"], "password": os.environ["ADMIN_PASSWORD"]}))
')"
  resp="$(api POST /system/auth/login "$payload")"
  printf '%s' "$resp" | json_path data.accessToken
}

check_schedule_readonly() {
  local token="$1" label="$2" schedule_id="$3" expected_name="$4" actual
  actual="$(api GET "/foray/schedule/get?id=${schedule_id}" "" "$token" | json_path data.name)"
  assert_eq "$label 日程 $schedule_id 名称" "$expected_name" "$actual"
  rlog "$label 日程 id=$schedule_id name=$actual 可读"
}

check_procurement_readonly() {
  local token="$1" label="$2" no amount
  no="$(api GET "/foray/procurement/application/get?id=900001" "" "$token" | json_path data.applicationNo)"
  amount="$(api GET "/foray/procurement/application/get?id=900001" "" "$token" | json_path data.totalAmount)"
  assert_eq "$label 采购单号" "2027-DRILL-0001" "$no"
  assert_eq "$label 采购金额" "12345.67" "$amount"
  rlog "$label 采购 id=900001 applicationNo=$no totalAmount=$amount 可读"
}

check_process_readonly() {
  local token="$1" label="$2" process_id="$3" definition_id="$4" got task_id
  got="$(api GET "/bpm/process-instance/get?id=${process_id}" "" "$token" | json_path data.id)"
  assert_eq "$label 流程实例" "$process_id" "$got"
  got="$(api GET "/bpm/process-instance/get?id=${process_id}" "" "$token" | json_path data.processDefinitionId)"
  assert_eq "$label 流程定义" "$definition_id" "$got"
  task_id="$(api GET "/bpm/task/list-by-process-instance-id?processInstanceId=${process_id}" "" "$token" | json_path 'data[0].id')"
  [ -n "$task_id" ] || fail "$label 流程任务历史为空"
  rlog "$label 流程实例 id=$process_id definition=$definition_id 任务历史 task=$task_id 可访问"
}

table_list() {
  mysql_exec "$1" -N -B -e "SELECT table_name FROM information_schema.tables WHERE table_schema='$1' AND table_type='BASE TABLE' ORDER BY table_name"
}

schema_dump() {
  local db="$1" out="$2"
  {
    mysql_exec "$db" -N -B -e "SELECT CONCAT('T|',table_name) FROM information_schema.tables WHERE table_schema='$db' AND table_type='BASE TABLE' ORDER BY table_name"
    mysql_exec "$db" -N -B -e "SELECT CONCAT('C|',table_name,'|',column_name,'|',column_type,'|',is_nullable,'|',IFNULL(column_default,'<null>'),'|',extra,'|',IFNULL(collation_name,'<null>')) FROM information_schema.columns WHERE table_schema='$db' ORDER BY table_name,ordinal_position"
    mysql_exec "$db" -N -B -e "SELECT CONCAT('I|',table_name,'|',index_name,'|',non_unique,'|',GROUP_CONCAT(column_name ORDER BY seq_in_index)) FROM information_schema.statistics WHERE table_schema='$db' GROUP BY table_name,index_name,non_unique ORDER BY table_name,index_name"
    mysql_exec "$db" -N -B -e "SELECT CONCAT('K|',table_name,'|',constraint_name,'|',column_name,'|',referenced_table_name,'|',referenced_column_name) FROM information_schema.key_column_usage WHERE table_schema='$db' AND referenced_table_name IS NOT NULL ORDER BY table_name,constraint_name,ordinal_position"
  } > "$out"
}

data_dump() {
  local db="$1" out="$2" t c n
  : > "$out"
  while IFS= read -r t; do
    [ -n "$t" ] || continue
    c="$(mysql_exec "$db" -N -B -e "CHECKSUM TABLE \`$t\`" | awk '{print $NF}')"
    n="$(mysql_exec "$db" -N -B -e "SELECT COUNT(*) FROM \`$t\`" | tr -d '[:space:]')"
    printf '%s|%s|%s\n' "$t" "$n" "$c" >> "$out"
  done < <(table_list "$db")
}

# 业务指纹：只取迁移不应改写的列（排除迁移新增/回填的 caliber/matched_by/grade/base_required/update_time）
FP_COLS="id,user_id,week_start_date,calculation_version,rule_id,required_minutes_per_week,worked_minutes,worked_hours,anomaly_minutes,anomaly_days,leave_days,CAST(on_leave AS UNSIGNED),CAST(met_required AS UNSIGNED),punch_fingerprint,settlement_source,deleted,tenant_id"
data_fp() {
  mysql_exec "$1" -N -B -e "SELECT $FP_COLS FROM foray_attendance_weekly_summary ORDER BY id" | sha256sum | awk '{print $1}'
}
schema_fp() {
  mysql_exec "$1" -N -B -e "
    SELECT CONCAT('C|',table_name,'|',column_name,'|',column_type,'|',is_nullable,'|',IFNULL(column_default,'<null>'),'|',extra) FROM information_schema.columns WHERE table_schema='$1' AND table_name IN ('foray_attendance_rule','foray_attendance_rule_target','foray_attendance_weekly_summary') ORDER BY table_name,ordinal_position;
    SELECT CONCAT('I|',table_name,'|',index_name,'|',non_unique,'|',GROUP_CONCAT(column_name ORDER BY seq_in_index)) FROM information_schema.statistics WHERE table_schema='$1' AND table_name IN ('foray_attendance_rule','foray_attendance_rule_target','foray_attendance_weekly_summary') GROUP BY table_name,index_name,non_unique ORDER BY table_name,index_name;
    SELECT CONCAT('T|',table_name) FROM information_schema.tables WHERE table_schema='$1' AND table_name IN ('foray_attendance_rule','foray_attendance_rule_target','foray_attendance_weekly_summary') ORDER BY table_name;
  " | sha256sum | awk '{print $1}'
}
summary_count() { mysql_exec "$1" -N -B -e "SELECT COUNT(*) FROM foray_attendance_weekly_summary WHERE calculation_version=1" | tr -d '[:space:]'; }

check_data() {
  local db="$1" label="$2" amount items schedule material
  amount="$(mysql_exec "$db" -N -B -e "SELECT SUM(total_amount) FROM foray_procurement_application WHERE id=900001" | tr -d '[:space:]')"
  items="$(mysql_exec "$db" -N -B -e "SELECT SUM(amount) FROM foray_procurement_item WHERE application_id=900001" | tr -d '[:space:]')"
  schedule="$(mysql_exec "$db" -N -B -e "SELECT name FROM foray_schedule WHERE id=900001")"
  material="$(mysql_exec "$db" -N -B -e "SELECT material_name FROM foray_procurement_item WHERE id=900001")"
  [ "$amount" = "12345.67" ] || fail "$label 采购合计金额变化：$amount"
  [ "$items" = "12345.67" ] || fail "$label 采购明细合计金额变化：$items"
  [ "$schedule" = "发布演练-中文日程" ] || fail "$label 日程中文内容变化：$schedule"
  [ "$material" = "中文物料-深沟球轴承" ] || fail "$label 采购中文内容变化：$material"
  [ "$(mysql_exec "$db" -N -B -e "SELECT COUNT(*) FROM foray_attendance_weekly_summary WHERE id IN (900001,900002)" | tr -d '[:space:]')" = "2" ] || fail "$label 周版本行数变化"
  log "$label 数据核对通过：金额合计=$amount 中文/日程/周版本行数保持"
}

# OA-10/11a/15/18 迁移演练夹具与断言（与 docker/verify/qa/api/oa_migrations.py 同口径）。
# 夹具 id 一律 990001/990002，避开历史种子与 QA 夹具。
q() { mysql_exec "$1" -N -B -e "$2" | tr -d '[:space:]'; }
assert_eq() {
  local label="$1" expected="$2" actual="$3"
  [ "$actual" = "$expected" ] || fail "$label：期望=$expected 实际=$actual"
}

seed_oa_drill_data() {
  local db="$1"
  mysql_exec "$db" <<'SQL' >> "$LOG" 2>&1 || return 1
SET NAMES utf8mb4;
-- OA-10：990001 为无策略行的历史公告（回滚不得改写状态）；990002 为已归档公告（DOWN 必须隐藏）
-- 重复演练时重置夹具状态，历史公告 990001 始终无策略行且保持可见
INSERT INTO system_notice (id,title,content,type,status,creator,create_time,updater,update_time,deleted,tenant_id)
VALUES (990001,'发布演练-历史公告','发布演练-历史公告正文',1,0,'1',NOW(),'1',NOW(),b'0',1),
       (990002,'发布演练-归档公告','发布演练-归档公告正文',1,0,'1',NOW(),'1',NOW(),b'0',1)
ON DUPLICATE KEY UPDATE status=0, deleted=b'0';
INSERT INTO oa_notice_policy (tenant_id,notice_id,important,pinned,publish_at,archived,archived_by,archived_at)
VALUES (1,990002,0,0,NULL,1,1,NOW())
ON DUPLICATE KEY UPDATE archived=1, archived_by=1, archived_at=NOW();
INSERT INTO oa_notice_receipt (tenant_id,notice_id,user_id,read_time,confirm_time)
VALUES (1,990001,990001,NOW(),NOW())
ON DUPLICATE KEY UPDATE read_time=NOW(), confirm_time=NOW();
INSERT INTO oa_notice_file (id,tenant_id,notice_id,owner_id,name,content,created_at)
VALUES (990001,1,990001,1,'drill.txt',0x616263,NOW())
ON DUPLICATE KEY UPDATE name='drill.txt', content=0x616263;
-- OA-15 审计、OA-18 事件箱与分类站内信、OA-11a 假勤申请
INSERT IGNORE INTO foray_member_audit (id,tenant_id,user_id,action,operator_id,reason,create_time)
VALUES (990001,1,990001,'JOIN',1,'发布演练归档',NOW());
INSERT IGNORE INTO foray_notify_event (id,tenant_id,event_key,user_id,user_type,category,content,status,attempts,sent_time,creator,create_time,updater,update_time,deleted)
VALUES (990001,1,'qa-migration',990001,2,'NOTICE','发布演练归档事件','SENT',1,NOW(),'1',NOW(),'1',NOW(),b'0');
INSERT INTO system_notify_message (id,user_id,user_type,template_id,template_code,template_nickname,template_content,template_type,template_params,category,business_type,business_id,event_key,read_status,read_time,creator,create_time,updater,update_time,deleted,tenant_id)
VALUES (990002,990001,2,1,'qa','QA','发布演练历史站内信',2,'{}','NOTICE','NOTICE','990001','qa-history',b'0',NULL,'1',NOW(),'1',NOW(),b'0',1)
ON DUPLICATE KEY UPDATE template_content='发布演练历史站内信', category='NOTICE', business_type='NOTICE', business_id='990001', event_key='qa-history', deleted=b'0';
INSERT IGNORE INTO foray_attendance_request (id,tenant_id,user_id,request_key,type,reason,status,approver_id,create_time,update_time,deleted)
VALUES (990001,1,990001,'drill-key','LEAVE','发布演练归档申请','APPROVED',1,NOW(),NOW(),0);
-- 3043 预存菜单与合成角色授权：迁移 UP/DOWN 必须保持原样（不新增/不删除真实角色授权）。
INSERT INTO system_role_menu (role_id,menu_id,creator,create_time,updater,update_time,deleted,tenant_id)
SELECT 990001,3043,'drill',NOW(),'drill',NOW(),b'0',1 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM system_role_menu WHERE role_id=990001 AND menu_id=3043 AND tenant_id=1 AND deleted=b'0');
SQL
}

check_menu_seed() {
  local db="$1" menu_id="$2" permission="$3" label="$4" ok
  ok="$(q "$db" "SELECT ((SELECT COUNT(*) FROM system_menu WHERE id=$menu_id AND permission='$permission' AND deleted=b'0') = 1) AND ((SELECT COUNT(*) FROM system_role_menu rm JOIN system_role r ON r.id=rm.role_id WHERE rm.menu_id=$menu_id AND rm.deleted=0 AND r.code='tenant_admin') = (SELECT COUNT(*) FROM system_role WHERE code='tenant_admin' AND deleted=b'0')) AND ((SELECT COUNT(*) FROM system_role_menu rm JOIN system_role r ON r.id=rm.role_id WHERE rm.menu_id=$menu_id AND rm.deleted=0 AND r.code<>'tenant_admin') = 0)")"
  assert_eq "$label 菜单 $menu_id 仅自动授予 tenant_admin" 1 "$ok"
}

check_oa_up_state() {
  local db="$1" label="$2" after_down="$3" t expected_990002
  expected_990002=0
  [ "$after_down" = "1" ] && expected_990002=1
  for t in oa_notice_policy oa_notice_receipt oa_notice_file; do
    assert_eq "$label OA-10 表 $t" 1 "$(q "$db" "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='$db' AND TABLE_NAME='$t'")"
  done
  assert_eq "$label OA-10 历史公告 990001 保持未隐藏" 0 "$(q "$db" "SELECT status FROM system_notice WHERE id=990001")"
  assert_eq "$label OA-10 历史公告 990001 无策略行" 0 "$(q "$db" "SELECT COUNT(*) FROM oa_notice_policy WHERE tenant_id=1 AND notice_id=990001")"
  assert_eq "$label OA-10 归档公告 990002 状态" "$expected_990002" "$(q "$db" "SELECT status FROM system_notice WHERE id=990002")"
  assert_eq "$label OA-10 归档策略保留" 1 "$(q "$db" "SELECT COUNT(*) FROM oa_notice_policy WHERE tenant_id=1 AND notice_id=990002 AND archived=1")"
  assert_eq "$label OA-10 回执保留" 1 "$(q "$db" "SELECT COUNT(*) FROM oa_notice_receipt WHERE tenant_id=1 AND notice_id=990001 AND user_id=990001")"
  assert_eq "$label OA-10 附件内容保留" 616263 "$(q "$db" "SELECT HEX(content) FROM oa_notice_file WHERE id=990001")"

  assert_eq "$label OA-15 审计表存在" 1 "$(q "$db" "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='$db' AND TABLE_NAME='foray_member_audit'")"
  check_menu_seed "$db" 2407 'system:member:manage' "$label OA-15"
  assert_eq "$label OA-15 现表夹具行数" "$([ "$after_down" = "1" ] && echo 0 || echo 1)" "$(q "$db" "SELECT COUNT(*) FROM foray_member_audit WHERE id=990001")"
  if [ "$after_down" = "1" ]; then
    assert_eq "$label OA-15 归档审计保留" 1 "$(q "$db" "SELECT COUNT(*) FROM foray_member_audit_archive WHERE id=990001 AND action='JOIN'")"
  fi

  assert_eq "$label OA-11a 申请表存在" 1 "$(q "$db" "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='$db' AND TABLE_NAME='foray_attendance_request'")"
  assert_eq "$label OA-11a 互斥表存在" 1 "$(q "$db" "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='$db' AND TABLE_NAME='foray_attendance_request_mutex'")"
  assert_eq "$label OA-11a 申请行保留" 1 "$(q "$db" "SELECT COUNT(*) FROM foray_attendance_request WHERE id=990001 AND reason='发布演练归档申请'")"
  assert_eq "$label OA-11a 归档表已还原撤销" 0 "$(q "$db" "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='$db' AND TABLE_NAME='foray_attendance_request_archive'")"

  assert_eq "$label OA-18 消息四列齐全" 4 "$(q "$db" "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='$db' AND TABLE_NAME='system_notify_message' AND COLUMN_NAME IN ('category','business_type','business_id','event_key')")"
  assert_eq "$label OA-18 消息两索引齐全" 2 "$(q "$db" "SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA='$db' AND TABLE_NAME='system_notify_message' AND INDEX_NAME IN ('uk_notify_msg_event','idx_notify_msg_category')")"
  assert_eq "$label OA-18 事件表存在" 1 "$(q "$db" "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='$db' AND TABLE_NAME='foray_notify_event'")"
  check_menu_seed "$db" 2408 'system:notify-message:update' "$label OA-18"
  assert_eq "$label OA-18 历史站内信行保留" 1 "$(q "$db" "SELECT COUNT(*) FROM system_notify_message WHERE id=990002 AND template_content='发布演练历史站内信'")"
  if [ "$after_down" = "1" ]; then
    assert_eq "$label OA-18 归档事件保留" 1 "$(q "$db" "SELECT COUNT(*) FROM foray_notify_event_archive WHERE id=990001 AND event_key='qa-migration'")"
    assert_eq "$label OA-18 重放 UP 不为历史行伪造分类深链" 1 "$(q "$db" "SELECT COUNT(*) FROM system_notify_message WHERE id=990002 AND category IS NULL AND business_type IS NULL AND business_id IS NULL AND event_key IS NULL")"
  else
    assert_eq "$label OA-18 分类深链夹具存在" 1 "$(q "$db" "SELECT COUNT(*) FROM system_notify_message WHERE id=990002 AND category='NOTICE' AND business_type='NOTICE' AND business_id='990001' AND event_key='qa-history'")"
  fi
  assert_eq "$label 3043 全队查看权限唯一有效" 1 "$(q "$db" "SELECT COUNT(*) FROM system_menu WHERE id=3043 AND permission='foray:attendance:week:team:query' AND deleted=b'0'")"
  assert_eq "$label 3043 权限码无重复" 1 "$(q "$db" "SELECT COUNT(*) FROM system_menu WHERE permission='foray:attendance:week:team:query' AND deleted=b'0'")"
  assert_eq "$label 3043 预存菜单仍由 system 持有" 1 "$(q "$db" "SELECT COUNT(*) FROM system_menu WHERE id=3043 AND creator='system'")"
  assert_eq "$label 3043 预存授权保留" 1 "$(q "$db" "SELECT COUNT(*) FROM system_role_menu WHERE role_id=990001 AND menu_id=3043 AND deleted=b'0'")"
  log "$label OA-10/11a/15/18 UP 状态/归档/夹具核对通过"
}

check_oa_down_state() {
  local db="$1" label="$2" audit_live_absent="$3" event_live_absent="$4" t
  for t in oa_notice_policy oa_notice_receipt oa_notice_file; do
    assert_eq "$label OA-10 表 $t 保留" 1 "$(q "$db" "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='$db' AND TABLE_NAME='$t'")"
  done
  assert_eq "$label OA-10 历史公告 990001 保持未隐藏" 0 "$(q "$db" "SELECT status FROM system_notice WHERE id=990001")"
  assert_eq "$label OA-10 归档公告 990002 已隐藏" 1 "$(q "$db" "SELECT status FROM system_notice WHERE id=990002")"
  assert_eq "$label OA-10 策略/回执/附件保留" 1 "$(q "$db" "SELECT (SELECT COUNT(*) FROM oa_notice_policy WHERE tenant_id=1 AND notice_id=990002 AND archived=1) = 1 AND (SELECT COUNT(*) FROM oa_notice_receipt WHERE tenant_id=1 AND notice_id=990001) = 1 AND (SELECT HEX(content) FROM oa_notice_file WHERE id=990001) = '616263'")"

  assert_eq "$label OA-15 菜单 2407 移除" 0 "$(q "$db" "SELECT COUNT(*) FROM system_menu WHERE id=2407")"
  assert_eq "$label OA-15 授权 2407 移除" 0 "$(q "$db" "SELECT COUNT(*) FROM system_role_menu WHERE menu_id=2407")"
  assert_eq "$label OA-15 归档审计保留" 1 "$(q "$db" "SELECT COUNT(*) FROM foray_member_audit_archive WHERE id=990001 AND action='JOIN'")"
  if [ "$audit_live_absent" = "1" ]; then
    assert_eq "$label OA-15 现表已撤" 0 "$(q "$db" "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='$db' AND TABLE_NAME='foray_member_audit'")"
  fi

  assert_eq "$label OA-11a 现表已撤" 0 "$(q "$db" "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='$db' AND TABLE_NAME='foray_attendance_request'")"
  assert_eq "$label OA-11a 互斥表已撤" 0 "$(q "$db" "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='$db' AND TABLE_NAME='foray_attendance_request_mutex'")"
  assert_eq "$label OA-11a 归档申请保留" 1 "$(q "$db" "SELECT COUNT(*) FROM foray_attendance_request_archive WHERE id=990001 AND reason='发布演练归档申请'")"

  assert_eq "$label OA-18 消息四列已撤" 0 "$(q "$db" "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='$db' AND TABLE_NAME='system_notify_message' AND COLUMN_NAME IN ('category','business_type','business_id','event_key')")"
  assert_eq "$label OA-18 消息两索引已撤" 0 "$(q "$db" "SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA='$db' AND TABLE_NAME='system_notify_message' AND INDEX_NAME IN ('uk_notify_msg_event','idx_notify_msg_category')")"
  assert_eq "$label OA-18 菜单 2408 移除" 0 "$(q "$db" "SELECT COUNT(*) FROM system_menu WHERE id=2408")"
  assert_eq "$label OA-18 授权 2408 移除" 0 "$(q "$db" "SELECT COUNT(*) FROM system_role_menu WHERE menu_id=2408")"
  assert_eq "$label OA-18 归档事件保留" 1 "$(q "$db" "SELECT COUNT(*) FROM foray_notify_event_archive WHERE id=990001 AND event_key='qa-migration'")"
  if [ "$event_live_absent" = "1" ]; then
    assert_eq "$label OA-18 现表已撤" 0 "$(q "$db" "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='$db' AND TABLE_NAME='foray_notify_event'")"
  fi
  assert_eq "$label OA-18 历史站内信行保留" 1 "$(q "$db" "SELECT COUNT(*) FROM system_notify_message WHERE id=990002 AND template_content='发布演练历史站内信'")"
  assert_eq "$label 3043 预存菜单 DOWN 后保留" 1 "$(q "$db" "SELECT COUNT(*) FROM system_menu WHERE id=3043 AND permission='foray:attendance:week:team:query' AND deleted=b'0' AND creator='system'")"
  assert_eq "$label 3043 预存授权 DOWN 后保留" 1 "$(q "$db" "SELECT COUNT(*) FROM system_role_menu WHERE role_id=990001 AND menu_id=3043 AND deleted=b'0'")"
  log "$label OA-10/11a/15/18 DOWN 归档/隐藏/菜单移除核对通过"
}

wait_health "http://127.0.0.1:${SERVER_PORT}/actuator/health" '"status":"UP"' || fail "server 初始 health 失败"
wait_health "http://127.0.0.1:${HTTP_PORT}/" '<div id="app"' || fail "ui 初始 health 失败"
wait_container_healthy server || fail "server 未健康"
log "初始健康检查通过（server/ui）"

# 平台表/种子/BPM 自动部署存在性校验（不登录、不使用任何账号口令）
wait_bpm_deploy() {
  local i n
  for ((i = 1; i <= 60; i++)); do
    n="$(mysql_exec "$DB" -N -B -e "SELECT COUNT(*) FROM bpm_process_definition_info WHERE deleted=0" 2>/dev/null | tr -d '[:space:]' || true)"
    if [ "${n:-0}" -gt 0 ] 2>/dev/null; then
      log "BPM 自动部署记录通过：bpm_process_definition_info=$n"
      return 0
    fi
    sleep 2
  done
  log "BPM 自动部署未发现流程定义记录（bpm_process_definition_info=0）"
  return 1
}
wait_bpm_deploy || fail "平台表/BPM 自动部署未生效（检查 00/01 初始化 SQL 与 server 启动日志）"
admin_users="$(mysql_exec "$DB" -N -B -e "SELECT COUNT(*) FROM system_users WHERE username='admin' AND deleted=0" | tr -d '[:space:]')"
[ "${admin_users:-0}" -ge 1 ] || fail "平台种子账号 admin 缺失（检查 00-yudao-schema.sql）"
log "平台表/种子校验通过（admin 种子存在，不登录）"

# 增量迁移清单：
#   combined:<file>  旧式合并文件，按 `-- DOWN` 分段（foray_attendance_rule_grades /
#                    foray_attendance_week_team_menu / foray_procurement_reconcile）
#   pair:<prefix>    #6 新增的分离 up/down 文件：<prefix>-up.sql / <prefix>-down.sql
#                    OA-10/15/18 在 sql/mysql；OA-11a 在 attendance 模块 resources/sql
ATT_SQL_DIR="$ROOT_DIR/yudao-module-foray-attendance/yudao-module-foray-attendance-server/src/main/resources/sql"
MIGRATION_SPECS=(
  "combined:$ROOT_DIR/sql/mysql/foray_attendance_rule_grades.sql"
  "combined:$ROOT_DIR/sql/mysql/foray_attendance_week_team_menu.sql"
  "combined:$ROOT_DIR/sql/mysql/foray_procurement_reconcile.sql"
  "pair:$ROOT_DIR/sql/mysql/oa-10"
  "pair:$ATT_SQL_DIR/oa11a"
  "pair:$ROOT_DIR/sql/mysql/oa-15"
  "pair:$ROOT_DIR/sql/mysql/oa-18"
)

migration_label() {
  local spec="$1" kind="${1%%:*}" path="${1#*:}"
  case "$kind" in
    combined) basename "$path" ;;
    pair) basename "${path}-up.sql" | sed 's/-up\.sql$//' ;;
    *) fail "未知迁移规格：$spec" ;;
  esac
}

# 剥离脚本里的 USE 语句：目标库由 mysql_exec 参数指定，失败注入库/恢复库不能切回主库。
strip_use() { sed -E '/^[[:space:]]*USE[[:space:]]+`?[A-Za-z0-9_]+`?[[:space:]]*;/d'; }

migration_sql() {
  local spec="$1" direction="$2" kind path
  kind="${spec%%:*}"
  path="${spec#*:}"
  case "$kind" in
    combined)
      if [ "$direction" = "up" ]; then
        awk '/^-- DOWN/{exit} {print}' "$path" | strip_use
      else
        awk 'found{print} /^-- DOWN/{found=1}' "$path" | strip_use
      fi
      ;;
    pair)
      [ -s "${path}-${direction}.sql" ] || { log "缺少迁移文件：${path}-${direction}.sql"; return 1; }
      strip_use < "${path}-${direction}.sql"
      ;;
    *) log "未知迁移规格：$spec"; return 1 ;;
  esac
}

for _spec in "${MIGRATION_SPECS[@]}"; do
  _path="${_spec#*:}"
  if [ "${_spec%%:*}" = "combined" ]; then
    [ -s "$_path" ] || fail "缺少旧式迁移文件：$_path"
    grep -q '^-- DOWN' "$_path" || fail "旧式迁移缺少 -- DOWN 分段：$_path"
    for _dir in up down; do
      [ -n "$(migration_sql "$_spec" "$_dir")" ] || fail "迁移内容为空：$_spec/$_dir"
    done
  else
    for _dir in up down; do
      [ -s "${_path}-${_dir}.sql" ] || fail "缺少迁移文件：${_path}-${_dir}.sql"
      [ -n "$(migration_sql "$_spec" "$_dir")" ] || fail "迁移内容为空：$_spec/$_dir"
    done
  fi
done
unset _spec _path _dir
log "发现增量迁移："
for _spec in "${MIGRATION_SPECS[@]}"; do log "  - $(migration_label "$_spec")"; done
unset _spec

apply_up() {
  local db="$1" spec
  for spec in "${MIGRATION_SPECS[@]}"; do
    log "  UP $(migration_label "$spec")"
    migration_sql "$spec" up | mysql_exec "$db" >> "$LOG" 2>&1 || { log "UP 失败：$spec"; return 1; }
  done
}
apply_down() {
  local db="$1" i spec
  for ((i = ${#MIGRATION_SPECS[@]} - 1; i >= 0; i--)); do
    spec="${MIGRATION_SPECS[$i]}"
    log "  DOWN $(migration_label "$spec")"
    migration_sql "$spec" down | mysql_exec "$db" >> "$LOG" 2>&1 || { log "DOWN 失败：$spec"; return 1; }
  done
}

ORIG_IMAGE_ID="$(docker image inspect -f '{{.Id}}' "$NEW_IMAGE_REF")" || fail "无法读取当前新镜像 $NEW_IMAGE_REF"
PREVIOUS_IMAGE_ID="$(docker image inspect -f '{{.Id}}' "$PREVIOUS_IMAGE_REF")" || fail "缺少上一版本镜像 $PREVIOUS_IMAGE_REF：真实回滚必须先由基线提交构建 previous 镜像"
PREVIOUS_REV="$(server_image_label "$PREVIOUS_IMAGE_REF" | tr -d '[:space:]')"
NEW_REV="$(server_image_label "$NEW_IMAGE_REF" | tr -d '[:space:]')"
[ "$ORIG_IMAGE_ID" != "$PREVIOUS_IMAGE_ID" ] || fail "previous 与 new 镜像 ID 相同，不是真实上一版本回滚"
[ "$PREVIOUS_REV" = "$BASELINE_SHA" ] || fail "previous 镜像 revision=$PREVIOUS_REV 与 BASELINE_SHA=$BASELINE_SHA 不一致"
[ -n "$CURRENT_SHA" ] || fail "无法确定当前提交 SHA"
[ "$NEW_REV" = "$CURRENT_SHA" ] || fail "new 镜像 revision=$NEW_REV 与当前提交 CURRENT_SHA=$CURRENT_SHA 不一致"
rlog "镜像身份核对通过：previous=$PREVIOUS_IMAGE_REF id=$PREVIOUS_IMAGE_ID revision=$PREVIOUS_REV；new=$NEW_IMAGE_REF id=$ORIG_IMAGE_ID revision=$NEW_REV；baseline=$BASELINE_SHA current=$CURRENT_SHA"
{
  echo "previous_image_ref=$PREVIOUS_IMAGE_REF"
  echo "previous_image_id=$PREVIOUS_IMAGE_ID"
  echo "previous_image_revision=$PREVIOUS_REV"
  echo "previous_image_digest=$PREVIOUS_IMAGE_ID"
  echo "previous_image_created=$(docker image inspect -f '{{ index .Config.Labels "org.opencontainers.image.created" }}' "$PREVIOUS_IMAGE_REF")"
  echo "new_image_ref=$NEW_IMAGE_REF"
  echo "new_image_id=$ORIG_IMAGE_ID"
  echo "new_image_revision=$NEW_REV"
  echo "new_image_digest=$ORIG_IMAGE_ID"
  echo "new_image_created=$(docker image inspect -f '{{ index .Config.Labels "org.opencontainers.image.created" }}' "$NEW_IMAGE_REF")"
  echo "baseline_sha=$BASELINE_SHA"
  echo "current_sha=$CURRENT_SHA"
} | tee "$EVIDENCE_DIR/rollback-images.txt" | tee -a "$ROLLBACK_LOG"

# 0) OA-10/11a/15/18 迁移基线：release 工作流已通过 oa_migrations.py stage 预置；
#    这里仅幂等执行 OA 分离迁移，保证备份/夹具包含 OA 结构、菜单种子与历史行。
#    旧式合并迁移仍留到第 3 步 UP1 从迁移前状态真实执行。
log "确保 OA-10/11a/15/18 迁移基线已应用（幂等）"
for _spec in "${MIGRATION_SPECS[@]}"; do
  case "$_spec" in
    pair:*)
      migration_sql "$_spec" up | mysql_exec "$DB" >> "$LOG" 2>&1 || fail "预置 OA 迁移基线失败：$_spec"
      ;;
  esac
done
unset _spec

# 1) 准备含数据隔离库 + 全库备份
compose stop server >> "$LOG" 2>&1
mysql_exec "$DB" < "$ROOT_DIR/docker/verify/sql/drill-data.sql" >> "$LOG" 2>&1
seed_oa_drill_data "$DB" || fail "OA 迁移演练夹具写入失败"
BACKUP="$WORK_DIR/${DB}-backup.sql"
dump_db "$DB" > "$BACKUP"
log "全库备份完成：大小=$(wc -c < "$BACKUP") 字节 sha256=$(sha256sum "$BACKUP" | awk '{print $1}')（文件仅留运行期临时目录，不上传）"
check_data "$DB" "备份前"

# 2) 恢复到全新隔离库并核对结构/数据
mysql_exec mysql -e "DROP DATABASE IF EXISTS \`$RESTORE_DB\`; CREATE DATABASE \`$RESTORE_DB\` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci" >> "$LOG" 2>&1
mysql_exec "$RESTORE_DB" < "$BACKUP" >> "$LOG" 2>&1
schema_dump "$DB" "$EVIDENCE_DIR/schema-main.txt"
schema_dump "$RESTORE_DB" "$EVIDENCE_DIR/schema-restore.txt"
diff -u "$EVIDENCE_DIR/schema-main.txt" "$EVIDENCE_DIR/schema-restore.txt" > "$EVIDENCE_DIR/schema.diff" || fail "恢复库结构/索引/外键与源库不一致，见 schema.diff"
data_dump "$DB" "$EVIDENCE_DIR/data-main.txt"
data_dump "$RESTORE_DB" "$EVIDENCE_DIR/data-restore.txt"
diff -u "$EVIDENCE_DIR/data-main.txt" "$EVIDENCE_DIR/data-restore.txt" > "$EVIDENCE_DIR/data.diff" || fail "恢复库表行数/校验和与源库不一致，见 data.diff"
check_data "$RESTORE_DB" "恢复库"
log "恢复核对通过：表结构/索引/外键、全表行数与 CHECKSUM 一致"
check_oa_up_state "$RESTORE_DB" "恢复库" 0

# 3) 迁移演练：UP 两次（幂等）→ DOWN → 再 UP
fp_before="$(data_fp "$DB")"
v1_before="$(summary_count "$DB")"
schema_before="$(schema_fp "$DB")"
log "迁移前业务指纹=$fp_before v1行数=$v1_before"

log "迁移 UP 第 1 次"
apply_up "$DB"
schema_up1="$(schema_fp "$DB")"
fp_up1="$(data_fp "$DB")"
[ "$fp_up1" = "$fp_before" ] || fail "UP 后业务数据指纹变化"
[ "$(summary_count "$DB")" = "$v1_before" ] || fail "UP 后旧版本行数变化"
check_data "$DB" "UP 后"
check_oa_up_state "$DB" "UP 第 1 次后" 0

log "迁移 UP 第 2 次（幂等）"
apply_up "$DB"
schema_up2="$(schema_fp "$DB")"
[ "$schema_up2" = "$schema_up1" ] || fail "UP 第二次结构不一致（非幂等）"
[ "$(data_fp "$DB")" = "$fp_before" ] || fail "UP 第二次业务数据指纹变化"
log "UP 幂等通过：schema=$schema_up1"
check_oa_up_state "$DB" "UP 第 2 次后" 0

log "迁移 DOWN（回滚）"
apply_down "$DB"
schema_down="$(schema_fp "$DB")"
[ "$schema_down" != "$schema_up1" ] || fail "DOWN 后结构未变化"
[ "$(data_fp "$DB")" = "$fp_before" ] || fail "DOWN 后业务数据指纹变化"
[ "$(summary_count "$DB")" = "$v1_before" ] || fail "DOWN 后旧版本行数变化"
check_data "$DB" "DOWN 后"
check_oa_down_state "$DB" "DOWN 后" 1 1

log "迁移再次 UP"
apply_up "$DB"
schema_final="$(schema_fp "$DB")"
[ "$schema_final" = "$schema_up1" ] || fail "再次 UP 后结构与首次 UP 不一致"
[ "$(data_fp "$DB")" = "$fp_before" ] || fail "再次 UP 后业务数据指纹变化"
[ "$(summary_count "$DB")" = "$v1_before" ] || fail "再次 UP 后旧版本行数变化"
check_data "$DB" "再次 UP 后"
check_oa_up_state "$DB" "再次 UP 后" 1
log "迁移往返通过：UP2=UP1、DOWN≠UP1、再次UP=UP1，业务指纹与 v1 行数不变"

# 记录元数据列（caliber/update_time）的变化；迁移对历史行回填 caliber='gt' 属已知元数据回填
{
  echo "== 迁移前 update_time =="
  echo "$schema_before"
  mysql_exec "$DB" -N -B -e "SELECT id,calculation_version,update_time FROM foray_attendance_weekly_summary WHERE id IN (900001,900002) ORDER BY id" 2>/dev/null || true
  echo "== 迁移后 caliber/update_time =="
  mysql_exec "$DB" -N -B -e "SELECT id,calculation_version,COALESCE(caliber,'<NULL>'),update_time FROM foray_attendance_weekly_summary WHERE id IN (900001,900002) ORDER BY id" 2>/dev/null || true
} >> "$EVIDENCE_DIR/metadata-check.log" 2>&1 || true
log "元数据核对记录见 artifacts/metadata-check.log（caliber/update_time 回填不改变业务指纹）"

# 4) 失败回滚演练：UP 后制造失败 → DOWN → 数据仍可读
mysql_exec mysql -e "DROP DATABASE IF EXISTS \`$FAIL_DB\`; CREATE DATABASE \`$FAIL_DB\` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci" >> "$LOG" 2>&1
mysql_exec "$FAIL_DB" < "$BACKUP" >> "$LOG" 2>&1
BROKEN="$WORK_DIR/broken-migration.sql"
{
  for spec in "${MIGRATION_SPECS[@]}"; do migration_sql "$spec" up; done
  printf '\n-- 故意注入的失败语句：模拟增量迁移中途失败\nSELECT * FROM foray_missing_table_rollback_drill;\n'
} > "$BROKEN"
if mysql_exec "$FAIL_DB" < "$BROKEN" >> "$LOG" 2>&1; then
  fail "故意失败的迁移竟然成功执行"
fi
log "失败注入命中：迁移中途失败（记录退出码非 0）"
check_oa_up_state "$FAIL_DB" "失败注入后（UP 已执行、回滚前）" 0
apply_down "$FAIL_DB"
[ "$(data_fp "$FAIL_DB")" = "$fp_before" ] || fail "失败后 DOWN 数据指纹变化"
[ "$(summary_count "$FAIL_DB")" = "$v1_before" ] || fail "失败后 DOWN 旧版本行数变化"
check_data "$FAIL_DB" "失败后 DOWN"
check_oa_down_state "$FAIL_DB" "失败后 DOWN" 1 1

# 5) 真实上一版本镜像回滚：
#    当前 UP 后用新镜像写入新增日程与 BPM 流程实例 → 停写/停消费者 → DOWN → 启动 previous 镜像
#    → 验证健康、登录、业务只读，以及新增数据与流程历史仍可访问。
log "启动当前新镜像并写入回滚前新增数据（日程）与流程历史"
compose up -d --no-build --force-recreate server >> "$LOG" 2>&1
wait_health "http://127.0.0.1:${SERVER_PORT}/actuator/health" '"status":"UP"' || fail "新版本写入前 health 失败"
wait_container_healthy server || fail "新版本写入前容器未健康"
assert_eq "写入前运行镜像为当前新镜像" "$ORIG_IMAGE_ID" "$(server_image_id)"
new_token="$(api_login)"

START_DATE="$(date -u +%F)"
new_schedule_payload="$(START_DATE="$START_DATE" python3 -c '
import json, os
print(json.dumps({"name": "发布回滚-新版本新增日程", "type": 1, "startDate": os.environ["START_DATE"],
                  "allDay": True, "precision": 1, "ownerUserId": 1}, ensure_ascii=False))
')"
new_schedule_resp="$(api POST /foray/schedule/create "$new_schedule_payload" "$new_token")"
new_schedule_id="$(printf '%s' "$new_schedule_resp" | json_path data)"
case "$new_schedule_id" in
  ''|*[!0-9]*) fail "新镜像创建日程返回无效 ID：$new_schedule_id" ;;
esac
check_schedule_readonly "$new_token" "新镜像写入后" "$new_schedule_id" "发布回滚-新版本新增日程"

definition_id="$(api GET "/bpm/process-definition/list?suspensionState=1" "" "$new_token" | python3 -c '
import json, sys
d = json.load(sys.stdin)
if d.get("code") != 0:
    raise SystemExit("流程定义列表失败 code=%s msg=%s" % (d.get("code"), d.get("msg")))
items = [x for x in (d.get("data") or []) if x.get("key") == "foray_procurement"]
if not items:
    raise SystemExit("未找到 foray_procurement 流程定义")
print(items[0]["id"])
')"
[ -n "$definition_id" ] || fail "未找到 foray_procurement 流程定义"
new_process_payload="$(python3 -c '
import json, sys
print(json.dumps({"processDefinitionId": sys.argv[1],
                  "variables": {"deptLeaderUserId": 1, "applicationNo": "ROLLBACK-DRILL", "totalAmount": 1}}))
' "$definition_id")"
new_process_resp="$(api POST /bpm/process-instance/create "$new_process_payload" "$new_token")"
new_process_id="$(printf '%s' "$new_process_resp" | json_path data)"
[ -n "$new_process_id" ] || fail "新镜像创建流程实例未返回 ID"
check_process_readonly "$new_token" "新镜像写入后" "$new_process_id" "$definition_id"

assert_eq "新镜像写入后新增日程落库" 1 "$(q "$DB" "SELECT COUNT(*) FROM foray_schedule WHERE id=${new_schedule_id} AND name='发布回滚-新版本新增日程' AND deleted=0")"
assert_eq "新镜像写入后流程实例落库" 1 "$(q "$DB" "SELECT COUNT(*) FROM ACT_HI_PROCINST WHERE ID_='${new_process_id}' AND PROC_DEF_ID_='${definition_id}'")"
task_count="$(q "$DB" "SELECT COUNT(*) FROM ACT_HI_TASKINST WHERE PROC_INST_ID_='${new_process_id}'")"
[ "$task_count" -ge 1 ] || fail "新镜像写入后流程任务历史为空"
rlog "回滚前新增数据已落库：日程 id=$new_schedule_id，流程实例 id=$new_process_id（历史任务 $task_count 条）"

log "停止新版本服务（停写/停消费者），随后执行迁移 DOWN"
compose stop server >> "$LOG" 2>&1
rlog "新版本服务已停止（停写/停消费者）；开始迁移 DOWN"
apply_down "$DB"
[ "$(data_fp "$DB")" = "$fp_before" ] || fail "回退前 DOWN 主库数据指纹变化"
[ "$(summary_count "$DB")" = "$v1_before" ] || fail "回退前 DOWN 旧版本行数变化"
check_data "$DB" "上一版本回滚前 DOWN"
check_oa_down_state "$DB" "上一版本镜像+DOWN" 0 0
if docker ps --filter "label=com.docker.compose.project=$PROJECT" --format '{{.Label "com.docker.compose.service"}}' | grep -qx 'server'; then
  fail "回退前仍存在运行中的 server 容器（未完成停写/停消费者）"
fi

# 生成回滚 override：固定上一版本镜像；上一版本回滚期间关闭进程内任务消费者与 XXL Job。
cat > "$WORK_DIR/compose-previous.yml" <<EOF
services:
  server:
    image: ${PREVIOUS_IMAGE_REF}
    environment:
      FORAY_IN_PROCESS_JOB_ENABLED: "false"
      FORAY_XXL_JOB_ENABLED: "false"
EOF
rlog "启动上一版本镜像：$PREVIOUS_IMAGE_REF ($PREVIOUS_IMAGE_ID, revision=$PREVIOUS_REV)"
compose_previous up -d --no-build --force-recreate server >> "$LOG" 2>&1
wait_health "http://127.0.0.1:${SERVER_PORT}/actuator/health" '"status":"UP"' || fail "上一版本镜像 + DOWN 后 health 失败"
wait_container_healthy server || fail "上一版本镜像 + DOWN 后容器未健康"
assert_eq "回滚后运行镜像为上一版本" "$PREVIOUS_IMAGE_ID" "$(server_image_id)"
prev_cid="$(compose ps -q server)"
docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$prev_cid" | grep -qx 'FORAY_IN_PROCESS_JOB_ENABLED=false' \
  || fail "上一版本回滚容器的进程内任务消费者未关闭"
rlog "上一版本镜像启动成功：health=UP，container=$(docker inspect -f '{{.Name}}' "$prev_cid") image=$PREVIOUS_IMAGE_ID，FORAY_IN_PROCESS_JOB_ENABLED=false"

old_token="$(api_login)"
rlog "上一版本镜像登录成功（admin）"
check_schedule_readonly "$old_token" "回滚后（上一版本镜像）" "$new_schedule_id" "发布回滚-新版本新增日程"
check_schedule_readonly "$old_token" "回滚后（上一版本镜像）" 900001 "发布演练-中文日程"
check_procurement_readonly "$old_token" "回滚后（上一版本镜像）"
check_process_readonly "$old_token" "回滚后（上一版本镜像）" "$new_process_id" "$definition_id"

assert_eq "回滚后新增日程行保留" 1 "$(q "$DB" "SELECT COUNT(*) FROM foray_schedule WHERE id=${new_schedule_id} AND name='发布回滚-新版本新增日程' AND deleted=0")"
assert_eq "回滚后流程实例历史保留" 1 "$(q "$DB" "SELECT COUNT(*) FROM ACT_HI_PROCINST WHERE ID_='${new_process_id}' AND PROC_DEF_ID_='${definition_id}'")"
task_count="$(q "$DB" "SELECT COUNT(*) FROM ACT_HI_TASKINST WHERE PROC_INST_ID_='${new_process_id}'")"
[ "$task_count" -ge 1 ] || fail "回滚后流程任务历史丢失"
rlog "回滚后数据保留：新增日程 id=${new_schedule_id}、流程实例 id=${new_process_id}（历史任务 ${task_count} 条）均存在且上一版本镜像可读"
check_data "$DB" "上一版本镜像+DOWN"
log "真实上一版本镜像回退通过：previous=$PREVIOUS_IMAGE_REF rev=$PREVIOUS_REV + DOWN 后 health=UP，登录/只读业务/新增数据/流程历史可访问"

# 6) 清理回滚容器并恢复最终状态：再 UP + 当前新镜像，health 与新增数据/流程历史仍可访问
compose stop server >> "$LOG" 2>&1
rlog "停止上一版本镜像容器，执行迁移 UP 并恢复当前新镜像"
apply_up "$DB"
compose up -d --no-build --force-recreate server >> "$LOG" 2>&1
wait_health "http://127.0.0.1:${SERVER_PORT}/actuator/health" '"status":"UP"' || fail "最终恢复后 health 失败"
wait_container_healthy server || fail "最终恢复后容器未健康"
assert_eq "最终恢复后运行镜像为当前新镜像" "$ORIG_IMAGE_ID" "$(server_image_id)"
[ "$(schema_fp "$DB")" = "$schema_up1" ] || fail "最终恢复后结构与 UP1 不一致"
check_data "$DB" "最终恢复"
check_oa_up_state "$DB" "最终恢复" 1
final_token="$(api_login)"
check_schedule_readonly "$final_token" "最终恢复（当前新镜像）" "$new_schedule_id" "发布回滚-新版本新增日程"
check_process_readonly "$final_token" "最终恢复（当前新镜像）" "$new_process_id" "$definition_id"
assert_eq "最终恢复后新增日程行保留" 1 "$(q "$DB" "SELECT COUNT(*) FROM foray_schedule WHERE id=${new_schedule_id} AND name='发布回滚-新版本新增日程' AND deleted=0")"
assert_eq "最终恢复后流程实例历史保留" 1 "$(q "$DB" "SELECT COUNT(*) FROM ACT_HI_PROCINST WHERE ID_='${new_process_id}' AND PROC_DEF_ID_='${definition_id}'")"
log "最终恢复通过：schema=UP1，当前镜像=$NEW_IMAGE_REF，新增数据/流程历史仍可访问，server healthy"
rlog "回滚演练完成：previous=$PREVIOUS_IMAGE_REF id=$PREVIOUS_IMAGE_ID sha=$BASELINE_SHA -> new=$NEW_IMAGE_REF id=$ORIG_IMAGE_ID sha=$CURRENT_SHA；回滚后健康/登录/只读/新增数据/流程历史通过；已恢复当前新镜像"

# 清理临时库（保留主库演练数据直到环境销毁；日志/证据已落盘）
mysql_exec mysql -e "DROP DATABASE IF EXISTS \`$RESTORE_DB\`; DROP DATABASE IF EXISTS \`$FAIL_DB\`" >> "$LOG" 2>&1 || true
log "DRILL_OK：备份恢复、迁移幂等/回滚、失败回滚、真实上一版本镜像回退（$PREVIOUS_IMAGE_REF → $NEW_IMAGE_REF）、恢复与健康检查全部通过（隔离临时项目 $PROJECT）"
