#!/usr/bin/env bash
# 部署库初始化（阶段 6，在 NAS 上跑）
#
# 做三件事：等 MySQL 就绪 → 导入 yudao 官方表与账号 → 导入 11 份 foray schema。
# 幂等策略：库里 system_users 已有 admin 行时整体跳过；要重来先自己清库。
#
# 用法（在部署根目录）：
#   ./init-deploy-db.sh                # 读 env/foray.env
#   ./init-deploy-db.sh --force        # 跳过幂等检查，强行重导（会先 DROP 再建）
#
# 说明：
#   - 官方 SQL 里没有 CREATE DATABASE，库由 compose 的 MYSQL_DATABASE 建好。
#   - foray-legacy-origin-schema.sql 是 ALTER TABLE，只能跑一次；重复跑会报 Duplicate column，
#     这正是它防误跑的设计，不是 bug。
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT_DIR"

ENV_FILE="$ROOT_DIR/env/foray.env"
FORCE=0
while [[ $# -gt 0 ]]; do
  case "$1" in
    --env) ENV_FILE="$2"; shift 2 ;;
    --force) FORCE=1; shift ;;
    -h|--help) sed -n '2,15p' "${BASH_SOURCE[0]}"; exit 0 ;;
    *) echo "未知参数：$1" >&2; exit 2 ;;
  esac
done

[[ -f "$ENV_FILE" ]] || { echo "缺少 env 文件：$ENV_FILE" >&2; exit 1; }
set -a; . "$ENV_FILE"; set +a

CONTAINER="${FORAY_DB_CONTAINER:-foray-mysql}"
DB="${FORAY_DB_NAME:-foray_oa}"
ROOT_PW="${FORAY_DB_ROOT_PASSWORD:?env 里必须设 FORAY_DB_ROOT_PASSWORD}"

mysql_exec() { docker exec -i "$CONTAINER" mysql -uroot -p"$ROOT_PW" "$@"; }

echo "== 等 MySQL 就绪 =="
# 首次启动要跑完 mysqld --initialize（本机实测 4.5 分钟），所以给 300 秒而不是 120 秒
for i in $(seq 1 150); do
  if docker exec "$CONTAINER" mysqladmin ping -h127.0.0.1 -uroot -p"$ROOT_PW" --silent >/dev/null 2>&1; then
    echo "就绪（第 ${i} 次探测）"; break
  fi
  sleep 2
  [[ $i -eq 150 ]] && { echo "MySQL 300 秒仍未就绪，看 docker logs $CONTAINER" >&2; exit 1; }
done

if [[ $FORCE -eq 0 ]]; then
  existing=$(mysql_exec -N -B -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$DB' AND table_name='system_users';" 2>/dev/null || echo 0)
  if [[ "${existing//[[:space:]]/}" == "1" ]]; then
    admins=$(mysql_exec -N -B -e "SELECT COUNT(*) FROM $DB.system_users WHERE username='admin';" 2>/dev/null || echo 0)
    if [[ "${admins//[[:space:]]/}" != "0" ]]; then
      echo "== 库已初始化（system_users.admin 存在），跳过。要重来加 --force =="
      exit 0
    fi
  fi
else
  echo "== --force：先删库 =="
  mysql_exec -e "DROP DATABASE IF EXISTS \`$DB\`; CREATE DATABASE \`$DB\` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin;"
fi

echo "== 导入 yudao 官方表（sql/00-yudao-schema.sql，48 张表）=="
mysql_exec "$DB" < sql/00-yudao-schema.sql
echo "完成"

echo "== 导入 foray schema =="
# 顺序不是随手排的：
#   1) foray-schema.sql 建核心表（foray_project / foray_task / foray_milestone / foray_schedule…），
#      其余脚本要么外键引用它，要么 ALTER 它；
#   2) foray-legacy-origin-schema.sql 是 ALTER TABLE 给核心表加 legacy_id 列，必须排在最后；
#      按文件名 glob 排会把 legacy-origin 排到 schema 前面，报
#      ERROR 1146 Table 'foray_oa.foray_project' doesn't exist。
FORAY_SQL_ORDER=(
  foray-schema.sql
  foray-attendance-schema.sql
  foray-procurement-schema.sql
  foray-procurement-invoice-schema.sql
  foray-bpm-schema.sql
  foray-migration-schema.sql
  foray-legacy-cutover-schema.sql
  foray-notice-schema.sql
  foray-preference-schema.sql
  foray-audit-schema.sql
  foray-legacy-origin-schema.sql
)
for name in "${FORAY_SQL_ORDER[@]}"; do
  f="sql/$name"
  [[ -f "$f" ]] || { echo "缺文件：$f" >&2; exit 1; }
  printf '  %-45s' "$name"
  mysql_exec "$DB" < "$f"
  echo "ok"
done

echo "== 结果 =="
mysql_exec -N -B -e "SELECT CONCAT('表数量: ', COUNT(*)) FROM information_schema.tables WHERE table_schema='$DB';"
mysql_exec -N -B -e "SELECT CONCAT('foray 表: ', COUNT(*)) FROM information_schema.tables WHERE table_schema='$DB' AND table_name LIKE 'foray\\_%';"
mysql_exec -N -B -e "SELECT CONCAT('管理员账号: ', username) FROM $DB.system_users WHERE deleted=0 LIMIT 3;"
echo "下一步：docker compose --env-file env/foray.env -f compose/docker-compose.yml up -d"