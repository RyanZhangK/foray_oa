#!/usr/bin/env bash
# Foray OA 隔离发布演练：备份恢复 + 全部增量迁移 UP 两次/DOWN/再 UP + 失败回滚
#
# 仅用于临时 Compose 项目（Actions ubuntu runner 或本机隔离栈），绝不连接 NAS/生产。
# 依赖：docker compose、curl、mysqldump（容器内）、bash。
# 输入：ENV_FILE（默认仓库根 .env.verify）、COMPOSE_PROJECT_NAME（默认 foray-verify）、
#       EVIDENCE_DIR（默认仓库根 artifacts）。
# 输出：artifacts/recovery-drill.log 与证据文件；非零退出即演练失败。
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
ENV_FILE="${ENV_FILE:-$ROOT_DIR/.env.verify}"
PROJECT="${COMPOSE_PROJECT_NAME:-foray-verify}"
EVIDENCE_DIR="${EVIDENCE_DIR:-$ROOT_DIR/artifacts}"
mkdir -p "$EVIDENCE_DIR"
WORK_DIR="$(mktemp -d)"
trap 'rm -rf "$WORK_DIR"' EXIT
LOG="$EVIDENCE_DIR/recovery-drill.log"
: > "$LOG"

log() { printf '%s %s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$*" | tee -a "$LOG"; }
fail() { log "FAIL: $*"; exit 1; }

[ -f "$ENV_FILE" ] || fail "缺少 ENV_FILE=$ENV_FILE"
set -a
# shellcheck disable=SC1090
. "$ENV_FILE"
set +a

DB="${FORAY_DB_NAME:-foray_oa}"
RESTORE_DB="${DB}_restore"
FAIL_DB="${DB}_fail"
MYSQL_ROOT_PASSWORD="${MYSQL_ROOT_PASSWORD:?缺少 MYSQL_ROOT_PASSWORD}"
export MYSQL_ROOT_PASSWORD
SERVER_PORT="${FORAY_SERVER_PORT:-48080}"
HTTP_PORT="${FORAY_HTTP_PORT:-18080}"

compose() {
  docker compose -p "$PROJECT" --env-file "$ENV_FILE" -f "$ROOT_DIR/docker-compose.yml" "$@"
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
#   combined:<file>  旧式合并文件，按 `-- DOWN` 分段（foray_attendance_rule_grades / foray_procurement_reconcile）
#   pair:<prefix>    #6 新增的分离 up/down 文件：<prefix>-up.sql / <prefix>-down.sql
#                    OA-10/15/18 在 sql/mysql；OA-11a 在 attendance 模块 resources/sql
ATT_SQL_DIR="$ROOT_DIR/yudao-module-foray-attendance/yudao-module-foray-attendance-server/src/main/resources/sql"
MIGRATION_SPECS=(
  "combined:$ROOT_DIR/sql/mysql/foray_attendance_rule_grades.sql"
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

ORIG_IMAGE_ID="$(compose images -q server)"
[ -n "$ORIG_IMAGE_ID" ] || fail "无法读取 server 镜像 ID"
docker tag "$ORIG_IMAGE_ID" foray-oa-server:verify-baseline
log "baseline 镜像已标记：$ORIG_IMAGE_ID（同一构建的符号回退；真实发布须用上一发布镜像）"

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

# 5) 回退到旧镜像（同一构建的 baseline tag）与 DOWN 后主库仍可读/health
apply_down "$DB"
[ "$(data_fp "$DB")" = "$fp_before" ] || fail "回退前 DOWN 主库数据指纹变化"
check_oa_down_state "$DB" "旧镜像+DOWN" 0 0
docker tag foray-oa-server:verify-baseline foray-oa-server:local
compose up -d --no-build --force-recreate server >> "$LOG" 2>&1
wait_health "http://127.0.0.1:${SERVER_PORT}/actuator/health" '"status":"UP"' || fail "旧镜像 + DOWN 后 health 失败"
wait_container_healthy server || fail "旧镜像 + DOWN 后容器未健康"
check_data "$DB" "旧镜像+DOWN"
log "回退验证通过：baseline 镜像 + DOWN 数据库 health=UP，数据可读"

# 6) 恢复最终状态：再 UP + 恢复构建镜像，health 通过
apply_up "$DB"
docker tag "$ORIG_IMAGE_ID" foray-oa-server:local
compose up -d --no-build --force-recreate server >> "$LOG" 2>&1
wait_health "http://127.0.0.1:${SERVER_PORT}/actuator/health" '"status":"UP"' || fail "最终恢复后 health 失败"
wait_container_healthy server || fail "最终恢复后容器未健康"
[ "$(schema_fp "$DB")" = "$schema_up1" ] || fail "最终恢复后结构与 UP1 不一致"
check_data "$DB" "最终恢复"
check_oa_up_state "$DB" "最终恢复" 1
log "最终恢复通过：schema=UP1，server healthy"

# 清理临时库（保留主库演练数据直到环境销毁；日志/证据已落盘）
mysql_exec mysql -e "DROP DATABASE IF EXISTS \`$RESTORE_DB\`; DROP DATABASE IF EXISTS \`$FAIL_DB\`" >> "$LOG" 2>&1 || true
log "DRILL_OK：备份恢复、迁移幂等/回滚、失败回滚、健康检查全部通过（隔离临时项目 $PROJECT）"
