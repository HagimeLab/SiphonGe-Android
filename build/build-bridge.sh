#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT_DIR="$ROOT/app/libs"
OUT_AAR="$OUT_DIR/bridge.aar"

mkdir -p "$OUT_DIR"

if ! command -v gomobile >/dev/null 2>&1; then
  echo "gomobile 未安装，请先执行: go install golang.org/x/mobile/cmd/gomobile@latest && gomobile init" >&2
  exit 1
fi

cd "$ROOT/bridge"
echo "[build-bridge] 正在编译 Android AAR -> $OUT_AAR"
gomobile bind -v -target="android/arm64,android/amd64" -androidapi=26 -ldflags="-s -w" -o "$OUT_AAR" .
echo "[build-bridge] 完成: $OUT_AAR"
