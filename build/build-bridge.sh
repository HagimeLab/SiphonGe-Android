#!/usr/bin/env bash
# 生成 gomobile 产物 app/libs/bridge.aar（与 build/build-bridge.ps1 行为保持一致）。
# 必需环境变量：
#   JAVA_HOME          JDK 17
#   ANDROID_NDK_HOME   Android NDK（r26 及以上）
# 可选环境变量：
#   TARGET_ABIS        默认 android/arm64，多 ABI 时传入如 "android/arm64,android/amd64"
#   VERSION            默认从 app/build.gradle.kts 的 versionName 读取
#   SIPHON_ALLOW_SUMDB_OFF=1 时关闭 GOSUMDB 校验（默认启用 sum.golang.org，仅受限网络临时使用）
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT_DIR="$ROOT/app/libs"
OUT_AAR="$OUT_DIR/bridge.aar"

TARGET_ABIS="${TARGET_ABIS:-android/arm64}"

if [ -z "${JAVA_HOME:-}" ] || [ ! -x "$JAVA_HOME/bin/javac" ]; then
  echo "请先设置 JAVA_HOME 指向 JDK 17（当前: ${JAVA_HOME:-<未设置>}）" >&2
  exit 1
fi
if [ -z "${ANDROID_NDK_HOME:-}" ] || [ ! -d "${ANDROID_NDK_HOME}" ]; then
  echo "请先设置 ANDROID_NDK_HOME 指向 Android NDK（r26 及以上）" >&2
  exit 1
fi

if ! command -v gomobile >/dev/null 2>&1; then
  echo "gomobile 未安装，请先执行: go install golang.org/x/mobile/cmd/gomobile@latest && gomobile init" >&2
  exit 1
fi

# 版本号：命令行 VERSION 优先，否则读 app/build.gradle.kts 的 versionName
if [ -z "${VERSION:-}" ]; then
  VERSION="$(sed -n 's/^[[:space:]]*versionName[[:space:]]*=[[:space:]]*"\([^"]*\)".*/\1/p' "$ROOT/app/build.gradle.kts" | head -n 1)"
fi
VERSION="${VERSION:-0.0.0}"

export PATH="$JAVA_HOME/bin:$PATH"
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:--Dfile.encoding=UTF-8}"
if [ -z "${GOSUMDB:-}" ]; then
  if [ "${SIPHON_ALLOW_SUMDB_OFF:-0}" = "1" ]; then
    export GOSUMDB="off"
    echo "[build-bridge] 提示: 已按 SIPHON_ALLOW_SUMDB_OFF=1 关闭 GOSUMDB 校验（仅建议受限网络使用）"
  else
    export GOSUMDB="sum.golang.org"
  fi
fi
export GOFLAGS="${GOFLAGS:--mod=mod}"

LDFLAGS="-s -w -X=runtime.godebugDefault=madvdontneed=1 -X=github.com/HagimeLab/SiphonGe/bridge.buildVersion=${VERSION}-core"

mkdir -p "$OUT_DIR"

cd "$ROOT/bridge"
echo "[build-bridge] 正在编译 Android AAR -> $OUT_AAR (target=$TARGET_ABIS, version=$VERSION)"
gomobile bind -v -target="$TARGET_ABIS" -androidapi=26 -ldflags="$LDFLAGS" -o "$OUT_AAR" .
echo "[build-bridge] 完成: $OUT_AAR"