#!/usr/bin/env bash
# Release seed parity and least-privilege assertions. Run from repository root.
set -euo pipefail

for f in foray_attendance.sql foray_procurement_finance.sql foray_procurement.sql foray_schedule_menu.sql \
         foray_schedule_notify.sql foray_schedule.sql foray_single_tenant_cleanup.sql; do
  if cmp -s "docker/mysql/init/$f" "sql/mysql/$f"; then
    echo "SAME $f"
  else
    echo "DIFF $f"
    cmp "docker/mysql/init/$f" "sql/mysql/$f" || true
    exit 1
  fi
done
grep -q "foray:procurement:reconcile" sql/mysql/foray_procurement.sql
grep -q "25710" sql/mysql/foray_procurement.sql
grep -q "foray:attendance:week:team:query" sql/mysql/foray_attendance.sql
grep -q "(3043, '全队周结算查看/成员考勤查看', 'foray:attendance:week:team:query'" sql/mysql/foray_attendance.sql
if grep -q "'foray:attendance:week:team:query'" sql/mysql/foray_attendance.sql && \
   grep -q "INSERT INTO \`system_role_menu\`" sql/mysql/foray_attendance.sql; then
  echo "FAIL 3043 不得自动授予任何角色"; exit 1
fi
grep -q "foray:procurement:payment:register" sql/mysql/foray_procurement_finance.sql
grep -q "25748" sql/mysql/foray_procurement_finance.sql
grep -q "25753" sql/mysql/foray_procurement_finance.sql
if grep -q 'm.`id` IN (25700, 25701, 25702, 25703, 25704, 25705, 25706' sql/mysql/foray_procurement.sql; then
  echo "FAIL 维护员角色种子仍含被收回的业务写权限(25706-25709)"
  exit 1
fi
echo "PASS 七个 foray_*.sql 副本逐字一致；SQL 含 3043/25710/资金权限种子；3043 无自动角色授权；维护员未持有 submit/cancel/purchase/close"
