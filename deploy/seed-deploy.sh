#!/usr/bin/env bash
# 部署后初始化业务数据（阶段 6）：建部门/角色/菜单 + 按需建成员账号
#
# 为什么要有它：foray-server 启动只会建 Flowable 表并部署 BPMN，
# 业务侧的组织结构（Foray 战队 → 五个组）、五个角色、六个一级菜单与按钮权限
# 都要显式跑一次 seed；成员账号更是必须逐个建。
#
# 用法：
#   ./seed-deploy.sh                                  # 只跑 seed，并打印部门/角色对照表
#   ./seed-deploy.sh --user mec001 --nickname 机械小王 --role foray_leader --dept 机械 --password 'xxx'
#   ./seed-deploy.sh --user alg001 --nickname 算法老李 --role foray_member --dept 算法 --password 'xxx'
#
# 说明：
#   - 所有请求都带租户头 tenant-id: 1（本工程与 yudao 演示数据的差别，漏了 BPM 待办查不到）。
#   - 账号已存在时不重复建，只补角色绑定（可反复跑）。
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ENV_FILE="$ROOT_DIR/env/foray.env"
[[ -f "$ENV_FILE" ]] && { set -a; . "$ENV_FILE"; set +a; }

BASE="${FORAY_API_BASE:-http://127.0.0.1:18080/admin-api}"
ADMIN_USER="${FORAY_ADMIN_USER:-admin}"
ADMIN_PW="${FORAY_ADMIN_PASSWORD:-admin123}"
TENANT="${FORAY_TENANT_ID:-1}"

U=""; NICK=""; ROLE=""; DEPT=""; PW=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    --user) U="$2"; shift 2 ;;
    --nickname) NICK="$2"; shift 2 ;;
    --role) ROLE="$2"; shift 2 ;;
    --dept) DEPT="$2"; shift 2 ;;
    --password) PW="$2"; shift 2 ;;
    -h|--help) sed -n '2,17p' "${BASH_SOURCE[0]}"; exit 0 ;;
    *) echo "未知参数：$1" >&2; exit 2 ;;
  esac
done

jget() { python3 -c "import json,sys; d=json.load(sys.stdin); print(eval(sys.argv[1]))" "$1"; }

echo "== 管理员登录 =="
TOKEN=$(curl -s -X POST "$BASE/system/auth/login" \
  -H 'Content-Type: application/json' -H "tenant-id: $TENANT" \
  -d "{\"username\":\"$ADMIN_USER\",\"password\":\"$ADMIN_PW\"}" | jget 'd["data"]["accessToken"]')
[[ -n "$TOKEN" ]] || { echo "登录失败：检查 admin 口令" >&2; exit 1; }
AUTH=(-H "Authorization: Bearer $TOKEN" -H "tenant-id: $TENANT")

echo "== 跑 seed（部门/角色/菜单/按钮权限）=="
SEED=$(curl -s -X POST "$BASE/foray/group/seed" "${AUTH[@]}" -H 'Content-Type: application/json')
echo "$SEED" | head -c 400; echo
[[ "$(echo "$SEED" | jget 'd["code"]')" == "0" ]] || { echo "seed 失败" >&2; exit 1; }

echo "== 当前部门 =="
DEPTS=$(curl -s "$BASE/system/dept/list?pageNo=1&pageSize=100" "${AUTH[@]}")
echo "$DEPTS" | python3 -c '
import json, sys
data = json.load(sys.stdin)["data"]
rows = data if isinstance(data, list) else data["list"]
print("  ".join("%s %s" % (r["id"], r["name"]) for r in rows))
'

echo "== 当前角色 =="
ROLES=$(curl -s "$BASE/system/role/page?pageNo=1&pageSize=100" "${AUTH[@]}")
echo "$ROLES" | python3 -c '
import json, sys
rows = json.load(sys.stdin)["data"]["list"]
print("  ".join("%s %s(%s)" % (r["id"], r["code"], r["name"]) for r in rows))
'

[[ -z "$U" ]] && { echo "== 只跑了 seed，没建账号 =="; exit 0; }

[[ -n "$PW" ]] || { echo "建账号必须给 --password" >&2; exit 1; }
DEPT_ID=$(echo "$DEPTS" | python3 -c "
import json, sys
data = json.load(sys.stdin)['data']
rows = data if isinstance(data, list) else data['list']
print(next((x['id'] for x in rows if x['name'] == sys.argv[1]), ''))
" "$DEPT")
ROLE_ID=$(echo "$ROLES" | python3 -c "import json,sys;d=json.load(sys.stdin);print(next((x['id'] for x in d['data']['list'] if x['code']==sys.argv[1]),''))" "$ROLE")
[[ -n "$DEPT_ID" ]] || { echo "找不到部门：$DEPT" >&2; exit 1; }
[[ -n "$ROLE_ID" ]] || { echo "找不到角色：$ROLE" >&2; exit 1; }

echo "== 建账号 $U（部门 $DEPT=$DEPT_ID，角色 $ROLE=$ROLE_ID）=="
CREATED=$(curl -s -X POST "$BASE/system/user/create" "${AUTH[@]}" -H 'Content-Type: application/json' \
  -d "{\"username\":\"$U\",\"nickname\":\"${NICK:-$U}\",\"password\":\"$PW\",\"deptId\":$DEPT_ID}")
CODE=$(echo "$CREATED" | jget 'd["code"]')
if [[ "$CODE" == "0" ]]; then
  echo "  已创建"
else
  echo "  未创建（${CREATED:0:160}），按已存在处理"
fi

UID_=$(curl -s "$BASE/system/user/page?pageNo=1&pageSize=10&username=$U" "${AUTH[@]}" \
  | python3 -c "import json,sys;d=json.load(sys.stdin);rows=d['data']['list'];print(rows[0]['id'] if rows else '')")
[[ -n "$UID_" ]] || { echo "查不到刚建的用户 $U" >&2; exit 1; }

echo "== 授角色（userId=$UID_）=="
curl -s -X POST "$BASE/system/permission/assign-user-role" "${AUTH[@]}" -H 'Content-Type: application/json' \
  -d "{\"userId\":$UID_,\"roleIds\":[$ROLE_ID]}" | head -c 200; echo

echo "== 完成：$U 可用账号密码登录 =="