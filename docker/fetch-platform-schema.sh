#!/usr/bin/env bash
# 下载上游 yudao-cloud 平台表 SQL 到 docker/mysql/init/00-yudao-schema.sql
#
# 为什么需要：平台 48 张表（system/infra 等）不在本仓库 SQL 里；MySQL 首次初始化时
# docker-entrypoint-initdb.d 按文件名顺序执行，00- 必须排在 foray_*.sql 之前。
# 该文件不进版本库（约 3.2MB，随上游提交固定）；校验 SHA256 防止下载漂移。
#
# 用法：bash docker/fetch-platform-schema.sh [输出路径]
# 环境变量：FORAY_PLATFORM_SQL_URL / FORAY_PLATFORM_SQL_SHA256 可覆盖（离线镜像源时用）。
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="${1:-$ROOT_DIR/docker/mysql/init/00-yudao-schema.sql}"
COMMIT="45b3f3c907f453ce9fc68a5d85ad4859277927e2"
URL="${FORAY_PLATFORM_SQL_URL:-https://raw.githubusercontent.com/YunaiV/yudao-cloud/${COMMIT}/sql/mysql/ruoyi-vue-pro.sql}"
EXPECTED="${FORAY_PLATFORM_SQL_SHA256:-5d78e059b2267ad37c15004c012adba49b333d7e425587e6904a0261c4ae4e6f}"

if [ ! -s "$DEST" ] || ! printf '%s  %s\n' "$EXPECTED" "$DEST" | sha256sum -c --status 2>/dev/null; then
  tmp="$(mktemp)"
  trap 'rm -f "$tmp"' EXIT
  echo "[platform-schema] 下载 $URL"
  curl -fsSL --retry 3 --retry-delay 2 --max-time 180 "$URL" -o "$tmp"
  actual="$(sha256sum "$tmp" | awk '{print $1}')"
  if [ "$actual" != "$EXPECTED" ]; then
    echo "[platform-schema] SHA256 不匹配：期望 $EXPECTED，实际 $actual" >&2
    exit 1
  fi
  mkdir -p "$(dirname "$DEST")"
  install -m 0644 "$tmp" "$DEST"
  echo "[platform-schema] 已写入 $DEST ($(wc -c < "$DEST") 字节, sha256=$actual)"
else
  echo "[platform-schema] 已存在且校验通过：$DEST"
fi

if grep -qE '^[[:space:]]*USE[[:space:]]+|CREATE DATABASE' "$DEST"; then
  echo "[platform-schema] 注意：平台 SQL 含 USE/CREATE DATABASE，与 init 执行方式不兼容" >&2
  exit 1
fi
echo "[platform-schema] OK"
