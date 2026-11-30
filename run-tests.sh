#!/usr/bin/env bash
# 仓库自检：只跑静态契约测试，不连后端、不连数据库。
# 任何失败都以非零退出，绝不吞错。
set -euo pipefail
repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
cd "$repo_root"
exec python3 -m pytest tests -q "$@"
