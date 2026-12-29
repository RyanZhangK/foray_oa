#!/usr/bin/env bash
# Issue 7 phase3 QA entry. Invoked by docker/verify/qa/run.sh only when QA_PHASE3=true
# (verify/issue-7-* hosted runs). Never touches production; synthetic data only.
set -uo pipefail
# QA dates must be evaluated in the same business timezone as the server (Asia/Shanghai).
export TZ="Asia/Shanghai"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../../../.." && pwd)"
. "$REPO_ROOT/docker/verify/qa/attachment_env.sh" "$REPO_ROOT" || exit 1
PHASE3_EVIDENCE="${QA_EVIDENCE_DIR:-${EVIDENCE_DIR:-${REPO_ROOT}/artifacts/qa}/phase3}"
case "${PHASE3_EVIDENCE}" in
  */phase3) ;;
  *) PHASE3_EVIDENCE="${PHASE3_EVIDENCE}/phase3" ;;
esac
export QA_PHASE3_EVIDENCE="${PHASE3_EVIDENCE}"
export QA_EVIDENCE_DIR="${PHASE3_EVIDENCE}"
mkdir -p "${PHASE3_EVIDENCE}/finance" "${PHASE3_EVIDENCE}/attendance" "${PHASE3_EVIDENCE}/migration" "${PHASE3_EVIDENCE}/auth" "${PHASE3_EVIDENCE}/browser/shots"

RC_AUTH=0; RC_FIN=0; RC_ATT=0; RC_BROWSER_SEED=0; RC_BROWSER=0; RC_INDEX=0
cd "${REPO_ROOT}"
echo "[phase3] evidence=${PHASE3_EVIDENCE} sha=${GITHUB_SHA:-local}"
# 1) identity + attendance/week seed (idempotent, QA7 ID segments only)
python3 "${SCRIPT_DIR}/prepare_fixture.py" 2>&1 | tee "${PHASE3_EVIDENCE}/fixtures.log" || { echo "[phase3] prepare_fixture failed"; exit 1; }
# 2) permission cache cold/hot/consecutive/reorder + denial (AUD-02); re-runs fixture after warm calls
python3 "${SCRIPT_DIR}/auth_cache_qa.py" 2>&1 | tee "${PHASE3_EVIDENCE}/auth/run.log"; RC_AUTH=${PIPESTATUS[0]}
# 3) finance API acceptance G1-G10 + X-cut
python3 "${SCRIPT_DIR}/finance_api_qa.py" 2>&1 | tee "${PHASE3_EVIDENCE}/finance/run.log"; RC_FIN=${PIPESTATUS[0]}
# 4) attendance API acceptance A1-A16
python3 "${SCRIPT_DIR}/attendance_api_qa.py" 2>&1 | tee "${PHASE3_EVIDENCE}/attendance/run.log"; RC_ATT=${PIPESTATUS[0]}
# 4.5) browser-only synthetic finance rows (approved app + real mixed payments), via real APIs
python3 "${SCRIPT_DIR}/browser/seed_finance.py" 2>&1 | tee "${PHASE3_EVIDENCE}/browser/fixture.log"; RC_BROWSER_SEED=${PIPESTATUS[0]}
# 5) real-browser matrix (needs finance/attendance fixtures already written)
QA_EVIDENCE_DIR="${PHASE3_EVIDENCE}/browser" PHASE3_BROWSER_SCENARIOS="${PHASE3_BROWSER_SCENARIOS:-full}" \
  bash "${SCRIPT_DIR}/browser/run.sh" 2>&1 | tee "${PHASE3_EVIDENCE}/browser/run.log"; RC_BROWSER=${PIPESTATUS[0]}
# 6) aggregate index/report (strict: missing/empty/skipped/index error => non-zero)
python3 "${SCRIPT_DIR}/acceptance_index.py" 2>&1 | tee "${PHASE3_EVIDENCE}/index.log"; RC_INDEX=${PIPESTATUS[0]}
echo "[phase3] auth=${RC_AUTH} finance=${RC_FIN} attendance=${RC_ATT} browser_seed=${RC_BROWSER_SEED} browser=${RC_BROWSER} index=${RC_INDEX}"
[ "${RC_AUTH}" -eq 0 ] && [ "${RC_FIN}" -eq 0 ] && [ "${RC_ATT}" -eq 0 ] && [ "${RC_BROWSER_SEED}" -eq 0 ] && [ "${RC_BROWSER}" -eq 0 ] && [ "${RC_INDEX}" -eq 0 ]
