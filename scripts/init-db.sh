#!/usr/bin/env bash
# 用 yudao 官方 SQL 初始化 Foray OA 的 system / infra 库表。
#
# 只管一件事：把 .ref/yudao-jdk17/sql/mysql/ruoyi-vue-pro.sql 导入 compose 起的那台 MySQL。
# 幂等策略：库里已有 system_users 表且至少有一行 admin 时直接跳过；加 --force-db 才重建库。
#
# 用法：
#   scripts/init-db.sh                       # 读 docker/foray.env
#   scripts/init-db.sh --env /path/to/x.env  # 指定其它 env 文件
#   scripts/init-db.sh --force-db            # 删库重建（会丢数据，只用于本地）
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ENV_FILE="${ROOT_DIR}/docker/foray.env"
SQL_FILE="${ROOT_DIR}/.ref/yudao-jdk17/sql/mysql/ruoyi-vue-pro.sql"
SERVICE="mysql"
FORCE_DB=0

while [[ $# -gt 0 ]]; do
  case "$1" in
    --env) ENV_FILE="$2"; shift 2 ;;
    --sql) SQL_FILE="$2"; shift 2 ;;
    --force-db) FORCE_DB=1; shift ;;
    -h|--help) sed -n '2,14p' "${BASH_SOURCE[0]}"; exit 0 ;;
    *) echo "未知参数：$1" >&2; exit 2 ;;
  esac
done

fail() { echo "错误：$*" >&2; exit 1; }

# ---------- 前置检查：docker 可用（不可用时给出可执行处置，而不是抛一段不可读的栈）----------
command -v docker >/dev/null 2>&1 || fail "未找到 docker 命令。请先安装 Docker Engine 后重跑本脚本。"
if ! docker info >/dev/null 2>&1; then
  cat >&2 <<'EOF'
错误：连不上 Docker 守护进程（permission denied 或 daemon 未启动）。处置二选一：

  1) 把当前用户加入 docker 组（推荐，需重新登录或执行 newgrp docker）：
       sudo usermod -aG docker "$USER"
       newgrp docker
  2) 本次用 sudo 跑：sudo docker info

Docker 已启动但权限不足时，docker info 会在 "Server:" 段之后打印 permission denied。
EOF
  exit 1
fi

[[ -f "$ENV_FILE" ]] || fail "缺少 env 文件：$ENV_FILE。先 cp docker/foray.env.example docker/foray.env 并改掉里面的 CHANGE-ME。"
[[ -f "$SQL_FILE" ]] || fail "缺少官方 SQL：$SQL_FILE。该文件来自只读对标的 yudao-cloud（docs/stage1-data.md 第 2 节有获取命令）。"

set -a
# shellcheck disable=SC1090
source "$ENV_FILE"
set +a

: "${FORAY_DB_ROOT_PASSWORD:?docker/foray.env 里必须设置 FORAY_DB_ROOT_PASSWORD}"
DB_NAME="${FORAY_DB_NAME:-foray_oa}"

if grep -q "CHANGE-ME" <<<"${FORAY_DB_ROOT_PASSWORD}"; then
  fail "FORAY_DB_ROOT_PASSWORD 还是模板里的 CHANGE-ME，请先改成你自己的口令。"
fi

compose() { docker compose --env-file "$ENV_FILE" --project-directory "$ROOT_DIR" "$@"; }
mysql_exec() { compose exec -T -e MYSQL_PWD="$FORAY_DB_ROOT_PASSWORD" "$SERVICE" mysql -uroot "$@"; }

echo "==> 启动 ${SERVICE} 并等待健康检查通过"
compose up -d "$SERVICE"

deadline=$(( SECONDS + 180 ))
until [[ "$(compose ps -q "$SERVICE" | xargs -r docker inspect -f '{{.State.Health.Status}}' 2>/dev/null)" == "healthy" ]]; do
  if (( SECONDS > deadline )); then
    compose logs --tail 40 "$SERVICE" >&2 || true
    fail "MySQL 180 秒内没有变成 healthy，见上面的容器日志。"
  fi
  sleep 3
done
echo "    MySQL 已就绪"

# ---------- 幂等判断 ----------
if [[ "$FORCE_DB" -eq 1 ]]; then
  echo "==> --force-db：删除并重建库 ${DB_NAME}"
  mysql_exec -e "DROP DATABASE IF EXISTS \`${DB_NAME}\`;"
fi

existing="$(mysql_exec -N -B -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='${DB_NAME}' AND table_name='system_users';" | tr -d '[:space:]')"
if [[ "$existing" == "1" ]]; then
  admin_rows="$(mysql_exec -N -B -e "SELECT COUNT(*) FROM \`${DB_NAME}\`.system_users WHERE username='admin';" | tr -d '[:space:]')"
  if [[ "$admin_rows" != "0" ]]; then
    echo "==> 库 ${DB_NAME} 已初始化过（system_users 有 ${admin_rows} 个 admin），跳过导入。"
    echo "    需要重建请加 --force-db。"
    exit 0
  fi
fi

# ---------- 导入 ----------
echo "==> 建库 ${DB_NAME}（utf8mb4 / utf8mb4_bin，与官方脚本一致）"
mysql_exec -e "CREATE DATABASE IF NOT EXISTS \`${DB_NAME}\` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin;"

echo "==> 导入官方 SQL：$(basename "$SQL_FILE")（$(du -h "$SQL_FILE" | cut -f1)）"
# 官方脚本不带建库语句，库名由 --database 指定；导入期间关外键检查已在脚本内部处理。
compose exec -T -e MYSQL_PWD="$FORAY_DB_ROOT_PASSWORD" "$SERVICE" \
  mysql -uroot --default-character-set=utf8mb4 --database="$DB_NAME" < "$SQL_FILE"

# ---------- 校验 ----------
echo "==> 校验建表结果"
for table in system_users system_dept system_role infra_file infra_config; do
  n="$(mysql_exec -N -B -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='${DB_NAME}' AND table_name='${table}';" | tr -d '[:space:]')"
  [[ "$n" == "1" ]] || fail "缺少表 ${DB_NAME}.${table}，导入可能被截断。"
done
tables_total="$(mysql_exec -N -B -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='${DB_NAME}';" | tr -d '[:space:]')"
admin_rows="$(mysql_exec -N -B -e "SELECT COUNT(*) FROM \`${DB_NAME}\`.system_users WHERE username='admin';" | tr -d '[:space:]')"
[[ "$admin_rows" == "1" ]] || fail "system_users 里没有唯一的 admin 账号，导入异常。"

# 应用账号（非 root）：compose 启动时 MYSQL_USER/MYSQL_PASSWORD 会自动建出来，
# 但那只对 FORAY_DB_NAME 里面的库授权；这里再显式补一次 grant，兼容库名后来改动的情况。
app_user="${FORAY_DB_USERNAME:-foray}"
app_password="${FORAY_DB_PASSWORD:-}"
if [[ -n "$app_user" && "$app_user" != "root" && -n "$app_password" ]]; then
  echo "==> 授权应用账号 ${app_user} 访问 ${DB_NAME}"
  mysql_exec -e "CREATE USER IF NOT EXISTS '${app_user}'@'%' IDENTIFIED BY '${app_password}'; GRANT ALL PRIVILEGES ON \`${DB_NAME}\`.* TO '${app_user}'@'%'; FLUSH PRIVILEGES;"
fi

cat <<EOF
==> 完成
    库：${DB_NAME}（${tables_total} 张表，含 system_* 与 infra_*）
    初始账号：admin，口令取自 system.user.init-password 配置项（官方 SQL 内为 123456）
    应用连库：${app_user}@${FORAY_DB_HOST:-127.0.0.1}:${FORAY_DB_PORT:-3306}/${DB_NAME}
    下一步：java -jar foray-server/target/foray-server-*.jar --spring.profiles.active=local
EOF