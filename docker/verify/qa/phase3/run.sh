#!/usr/bin/env bash
# Issue 7 phase3 QA entry. Invoked by docker/verify/qa/run.sh only when QA_PHASE3=true
# (verify/issue-7-* hosted runs). Never touches production; synthetic data only.
set -uo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../../../../.." && pwd)"
ROOT_DIR="${ROOT_DIR:-${REPO_ROOT}}"
PHASE3_EVIDENCE="${QA_EVIDENCE_DIR:-${EVIDENCE_DIR:-${REPO_ROOT}/artifacts/qa}/phase3}"
case "${PHASE3_EVIDENCE}" in
  */phase3) ;;
  *) PHASE3_EVIDENCE="${PHASE3_EVIDENCE}/phase3" ;;
esac
export QA_PHASE3_EVIDENCE="${PHASE3_EVIDENCE}"
export QA_EVIDENCE_DIR="${PHASE3_EVIDENCE}"
mkdir -p "${PHASE3_EVIDENCE}/finance" "${PHASE3_EVIDENCE}/attendance" "${PHASE3_EVIDENCE}/migration" "${PHASE3_EVIDENCE}/browser/shots"

RC_FIN=0; RC_ATT=0; RC_BROWSER=0
cd "${REPO_ROOT}"
echo "[phase3] evidence=${PHASE3_EVIDENCE} sha=${GITHUB_SHA:-local}"
# 1) identity + attendance/week seed (idempotent, QA7 ID segments only)
python3 "${SCRIPT_DIR}/prepare_fixture.py" 2>&1 | tee "${PHASE3_EVIDENCE}/fixtures.log" || { echo "[phase3] prepare_fixture failed"; exit 1; }
# 2) finance API acceptance G1-G10 + X-cut
python3 "${SCRIPT_DIR}/finance_api_qa.py" 2>&1 | tee "${PHASE3_EVIDENCE}/finance/run.log"; RC_FIN=${PIPESTATUS[0]}
# 3) attendance API acceptance A1-A16
python3 "${SCRIPT_DIR}/attendance_api_qa.py" 2>&1 | tee "${PHASE3_EVIDENCE}/attendance/run.log"; RC_ATT=${PIPESTATUS[0]}
# 4) real-browser matrix (needs finance/attendance fixtures already written)
QA_EVIDENCE_DIR="${PHASE3_EVIDENCE}/browser" PHASE3_BROWSER_SCENARIOS="${PHASE3_BROWSER_SCENARIOS:-full}" \
  bash "${SCRIPT_DIR}/browser/run.sh" 2>&1 | tee "${PHASE3_EVIDENCE}/browser/run.log"; RC_BROWSER=${PIPESTATUS[0]}
# 5) aggregate index/report (not_run for missing evidence; never silently pass)
python3 "${SCRIPT_DIR}/acceptance_index.py" || true
echo "[phase3] finance=${RC_FIN} attendance=${RC_ATT} browser=${RC_BROWSER}"
[ "${RC_FIN}" -eq 0 ] && [ "${RC_ATT}" -eq 0 ] && [ "${RC_BROWSER}" -eq 0 ]
