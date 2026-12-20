#!/usr/bin/env bash
# Shared isolation guard for verification entrypoints. Source only; no side effects.
# shellcheck shell=bash

# Accept only HTTP(S) URLs whose host is a loopback address.
foray_guard_loopback_url() {
  local url="${1:-}" label="${2:-URL}"
  if ! python3 - "$url" <<'PY'
import sys
import urllib.parse
try:
    u = urllib.parse.urlparse(sys.argv[1])
    ok = (u.scheme in ("http", "https")
          and (u.hostname or "").lower() in ("127.0.0.1", "localhost", "::1"))
except Exception:
    ok = False
raise SystemExit(0 if ok else 1)
PY
  then
    echo "FATAL: ${label} 必须是回环 HTTP(S) 地址，拒绝连接非本机目标" >&2
    return 1
  fi
}
