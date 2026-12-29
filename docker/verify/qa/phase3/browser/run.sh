#!/usr/bin/env bash
# Phase3 real-browser acceptance wrapper (zero npm deps, real Chrome via CDP pipe).
# Only runs against the isolated QA stack; evidence stays under artifacts/qa/phase3 in CI.
set -uo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../../../../.." && pwd)"
. "$REPO_ROOT/docker/verify/qa/attachment_env.sh" "$REPO_ROOT" || exit 1
EVIDENCE_BASE="${QA_EVIDENCE_DIR:-${EVIDENCE_DIR:-${REPO_ROOT}/artifacts/qa}/phase3/browser}"
export QA_EVIDENCE_DIR="${EVIDENCE_BASE}"
mkdir -p "${QA_EVIDENCE_DIR}"
cd "${REPO_ROOT}"
exec node docker/verify/qa/phase3/browser/phase3.mjs "--scenarios=${PHASE3_BROWSER_SCENARIOS:-full}"
