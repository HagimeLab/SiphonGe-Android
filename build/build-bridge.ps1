$ErrorActionPreference = "Stop"

$Root = Split-Path -Parent $PSScriptRoot
$BridgeDir = Join-Path $Root "bridge"
$OutDir = Join-Path $Root "app\libs"
$OutAar = Join-Path $OutDir "bridge.aar"

New-Item -ItemType Directory -Force -Path $OutDir | Out-Null

if (-not (Get-Command gomobile -ErrorAction SilentlyContinue)) {
    throw "gomobile 未安装，请先执行: go install golang.org/x/mobile/cmd/gomobile@latest && gomobile init"
}

Push-Location $BridgeDir
try {
    Write-Host "[build-bridge] 正在编译 Android AAR -> $OutAar"
    & gomobile bind -v -target="android/arm64,android/amd64" -androidapi=26 -ldflags="-s -w" -o $OutAar .
    if ($LASTEXITCODE -ne 0) {
        throw "gomobile bind 失败 (exit=$LASTEXITCODE)"
    }
    Write-Host "[build-bridge] 完成: $OutAar"
} finally {
    Pop-Location
}
