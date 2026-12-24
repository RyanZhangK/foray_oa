#!/usr/bin/env bash
# Foray OA Issue 5 QA - API/DB 业务验证入口（t24）
#
# 由 docker/verify/qa/run.sh 在隔离 Compose 栈 health/BPM 就绪后调用。
# 只连接本 Compose 栈的 MySQL/后端，不使用生产配置或真实数据。
# 输出：$QA_EVIDENCE_DIR 下的 results_*.json / *.log；根证据目录 migration.log、recovery.log。
set -uo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$HERE"
ROOT_DIR="$(cd "$HERE/../../../.." && pwd)"
. "$ROOT_DIR/docker/verify/guard.sh"

# 父入口 docker/verify/qa/run.sh 为本次运行生成专属绝对路径并 export；直接调用缺少该变量时不能假装已就绪。
if [ -z "${QA_READY_FLAG:-}" ]; then
  echo "FATAL: QA_READY_FLAG is not set; invoke via docker/verify/qa/run.sh (ready flag is required for browser phase)" >&2
  exit 1
fi
rm -f "$QA_READY_FLAG"

# 允许直接调用：若父入口未加载 ENV_FILE，这里加载一次（内容不打印、不 set -x）。
if [ -z "${ENV_FILE:-}" ] || [ ! -f "$ENV_FILE" ]; then
  echo "FATAL: ENV_FILE 未设置或文件不存在；只能通过隔离 QA 入口运行" >&2
  exit 1
fi
env_base="$(basename "$ENV_FILE")"
env_real_base="$(basename "$(readlink -f "$ENV_FILE" 2>/dev/null || printf '%s' "$ENV_FILE")")"
case "$env_base" in
  .env|.env.nas) echo "FATAL: 拒绝 QA API 使用生产环境文件" >&2; exit 1 ;;
esac
case "$env_real_base" in
  .env|.env.nas) echo "FATAL: 拒绝 QA API 使用指向生产环境的 ENV_FILE" >&2; exit 1 ;;
esac
PROJECT="${PROJECT:-${COMPOSE_PROJECT_NAME:-}}"
case "$PROJECT" in
  foray-qa*|foray-verify*) ;;
  *) echo "FATAL: 拒绝 QA API：COMPOSE_PROJECT_NAME/PROJECT='$PROJECT' 不是隔离项目" >&2; exit 1 ;;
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
  echo "FATAL: ENV_FILE 不得改写 ENV_FILE/PROJECT/COMPOSE_PROJECT_NAME 隔离控制变量" >&2
  exit 1
fi
PROJECT="$PROJECT_BEFORE"
COMPOSE_PROJECT_NAME="$PROJECT"
export PROJECT COMPOSE_PROJECT_NAME
export QA_DB_HOST=127.0.0.1

ROOT_EVIDENCE="${EVIDENCE_DIR:-$ROOT_DIR/artifacts/qa}"
QA_EVIDENCE_DIR="${QA_EVIDENCE_DIR:-$ROOT_EVIDENCE/api}"
mkdir -p "$QA_EVIDENCE_DIR" "$ROOT_EVIDENCE"
export QA_EVIDENCE_DIR EVIDENCE_DIR="$ROOT_EVIDENCE" ROOT_EVIDENCE
# docker compose 命令可能在子目录执行（如 test_scheduler/test_recovery 的恢复校验）
export COMPOSE_FILE="$ROOT_DIR/docker-compose.yml"
export TZ=Asia/Shanghai

# 与后端/MySQL 保持同一业务时区，避免跨日时日期锚点与 Java 侧不一致。
export QA_API_BASE="${QA_API_BASE:-${FORAY_API_URL:-http://127.0.0.1:${FORAY_SERVER_PORT:-48080}}/admin-api}"
export QA_MIGRATION_LOG="$ROOT_EVIDENCE/migration.log"
export QA_RECOVERY_LOG="$ROOT_EVIDENCE/recovery.log"
foray_guard_loopback_url "$QA_API_BASE" "QA_API_BASE" || { echo "FATAL: QA API 只能是本机回环地址" >&2; exit 1; }
echo "QA API root=$ROOT_DIR evidence=$QA_EVIDENCE_DIR root_evidence=$ROOT_EVIDENCE api=$QA_API_BASE"

FAILED=()
run_py() { # name script [extra args...]
  local name="$1"; shift
  local log="$QA_EVIDENCE_DIR/${name}.log"
  echo "===== $name ====="
  python3 "$@" > >(tee "$log") 2>&1
  local rc=$?
  if [ "$rc" -ne 0 ]; then
    echo "FAILED: $name (exit=$rc)"
    FAILED+=("$name")
  else
    echo "PASSED: $name"
  fi
}

# 0) 空库迁移测试：隔离临时库，不影响业务库。
echo "===== migration ====="
python3 test_migration.py > >(tee "$QA_EVIDENCE_DIR/test_migration.log") 2>&1
rc=$?
if [ "$rc" -ne 0 ]; then
  echo "FAILED: migration (exit=$rc)"
  FAILED+=("migration")
else
  echo "PASSED: migration"
fi

# 0.1) 将增量迁移的 UP 段应用到业务库（init 基线为迁移前状态，模拟真实升级；两个迁移均幂等）。
#      test_migration 只在临时库验证；业务库不应用则审计表/等级列等增量对象缺失。
#      注意：只执行 `-- DOWN` 之前的 UP 段，绝不能整文件执行（否则会连 DOWN 的撤表/回滚一起跑）。
#      week_team_menu 的 UP 仅补 3043 权限定义（不授权），有效同码跳过、冲突显式报错；DOWN 不在此执行。
echo "===== migrate-main ====="
python3 - "$ROOT_DIR" > "$QA_EVIDENCE_DIR/migrate-main.log" 2>&1 <<'PY'
import os, re, sys
sys.path.insert(0, os.getcwd())
from lib import sql, DB_NAME
root = sys.argv[1]
for rel in ("sql/mysql/foray_procurement_reconcile.sql", "sql/mysql/foray_attendance_rule_grades.sql", "sql/mysql/foray_attendance_week_team_menu.sql"):
    with open(os.path.join(root, rel), encoding="utf-8") as f:
        text = f.read()
    m = re.search(r"(?m)^-- DOWN", text)
    if not m:
        raise SystemExit("no UP/DOWN boundary in " + rel)
    up = text[:m.start()]
    # 静态断言：UP 段内不得再出现 DOWN 标记，也不得包含删表/删列/删库语句。
    if re.search(r"(?m)^-- DOWN", up):
        raise SystemExit("DOWN marker found inside UP section in " + rel)
    bad = re.search(r"(?i)\bDROP\s+(TABLE|COLUMN|DATABASE)\b|\bTRUNCATE\s+TABLE\b", up)
    if bad:
        raise SystemExit("destructive DDL %r found inside UP section in %s" % (bad.group(0), rel))
    up = up.replace("USE foray_oa;", "USE `%s`;" % DB_NAME)
    sql(up)
    print("applied UP section to main DB:", rel)
print("MAIN_MIGRATIONS_OK")
PY
if [ $? -ne 0 ]; then
  echo "FATAL: applying incremental migrations to main DB failed; see api/migrate-main.log"
  exit 1
fi
echo "main DB migrations applied"

# 1) 生成并加载本轮日期锚定的夹具（每次执行都从同一基线重建业务数据）。
echo "===== fixtures ====="
if ! python3 gen_fixtures.py > "$QA_EVIDENCE_DIR/fixtures.log" 2>&1; then
  echo "FATAL: fixture generation failed; see api/fixtures.log"
  exit 1
fi
python3 - <<'PY' > "$QA_EVIDENCE_DIR/fixtures-load.log" 2>&1
import os, sys
sys.path.insert(0, os.getcwd())
from lib import sql, EVIDENCE
p = os.path.join(EVIDENCE, "fixtures.sql")
data = open(p, encoding="utf-8").read()
sql(data)
print("fixtures loaded, bytes=%d" % len(data))
PY
if [ $? -ne 0 ]; then
  echo "FATAL: fixture load failed; see api/fixtures-load.log"
  exit 1
fi
echo "fixtures loaded"

# 1.1) 浏览器前置数据：通过真实生命周期提交夹具草稿 30001，给 qa9002 留一条可审批的采购待办。
#      不新增申请行（仍为 138），五身份可见总量不变，只把一条草稿推进为在途并生成真实 BPM 任务。
#      此步可与业务断言独立；成功后写 ready 标志，父入口在业务断言失败时仍会继续浏览器诊断。
echo "===== prepare-browser ====="
if ! python3 prepare_browser.py > "$QA_EVIDENCE_DIR/prepare_browser.log" 2>&1; then
  echo "FATAL: browser pre-data preparation failed; see api/prepare_browser.log; ready flag not created" >&2
  exit 1
fi
mkdir -p "$(dirname "$QA_READY_FLAG")"
if ! : > "$QA_READY_FLAG"; then
  echo "FATAL: cannot create QA ready flag: $QA_READY_FLAG" >&2
  exit 1
fi
echo "browser pre-data ready; flag=$QA_READY_FLAG"

# 2) 业务回归：日程 1000 历史/窗口/隐私 + 采购 138 混合/统计/五身份/并发重放。
run_py test_read run_dated.py test_read.py
run_py test_lifecycle run_dated.py test_lifecycle.py
run_py test_invoice run_dated.py test_invoice.py
run_py test_reconcile run_dated.py test_reconcile.py
run_py test_attendance run_dated.py test_attendance.py

# 3) 调度：短 cron 启动隔离实例验证 NORMAL/COMPENSATION/提醒/互斥；会暂停主 server 避免抢任务。
run_py test_scheduler test_scheduler.py

# 3.1) OA-18 真实调度证据：真实 DB trigger 注入失败 + 短 cron 重试/退避/DEAD/僵死回收/事务回滚。
run_py test_notify_retry test_notify_retry.py

# 4) 当前运行栈的备份恢复校验（不修改业务库；完整失败回滚演练见 release-drill/t23 证据）。
run_py test_recovery test_recovery.py

echo "===== QA API SUMMARY ====="
if [ "${#FAILED[@]}" -gt 0 ]; then
  echo "FAILED: ${FAILED[*]}"
  exit 1
fi
echo "ALL API/DB CHECKS PASSED"
