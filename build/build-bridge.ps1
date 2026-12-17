$ErrorActionPreference = "Stop"

# 生成 gomobile 产物 app/libs/bridge.aar。
# 已实测的必要条件（缺一个都会失败）：
#   1) JAVA_HOME 必须是 JDK 17（Android Studio 自带的 jbr 是 JDK 25，Gradle/gomobile 都不认）
#   2) javac 要在 PATH 里，且强制 UTF-8，否则中文注释按 GBK 读会报 illegal character
#   3) GOSUMDB=off + GOFLAGS=-mod=mod，否则走 goproxy.cn 校验会 EOF，生成空 go.mod
#   4) ANDROID_NDK_HOME 指向 NDK（r26 及以上）

$Root = Split-Path -Parent $PSScriptRoot
$BridgeDir = Join-Path $Root "bridge"
$OutDir = Join-Path $Root "app\libs"
$OutAar = Join-Path $OutDir "bridge.aar"

if (-not $env:JAVA_HOME -or -not (Test-Path (Join-Path $env:JAVA_HOME "bin\javac.exe"))) {
    throw "请先把 JAVA_HOME 指向 JDK 17（例如 D:\toolchains\jdk\jdk-17.0.21.1+2）"
}
if (-not $env:ANDROID_NDK_HOME) {
    $ndk = Get-ChildItem "D:\android-ndk-*","$env:LOCALAPPDATA\Android\Sdk\ndk\*" -ErrorAction SilentlyContinue |
        Sort-Object Name -Descending | Select-Object -First 1
    if (-not $ndk) { throw "找不到 NDK，请设置 ANDROID_NDK_HOME" }
    $env:ANDROID_NDK_HOME = $ndk.FullName
}

$gomobile = (Get-Command gomobile -ErrorAction SilentlyContinue).Source
if (-not $gomobile) {
    $gomobile = Join-Path $env:GOPATH "bin\gomobile.exe"
    if (-not (Test-Path $gomobile)) {
        throw "gomobile 未安装，请先执行: go install golang.org/x/mobile/cmd/gomobile@latest"
    }
}

# 下面三个变量是本项目实测定下来的，别省。
$env:GOSUMDB = "off"
$env:GOFLAGS = "-mod=mod"
$env:JAVA_TOOL_OPTIONS = "-Dfile.encoding=UTF-8"
$env:PATH = (Join-Path $env:JAVA_HOME "bin") + ";" + $env:PATH

New-Item -ItemType Directory -Force -Path $OutDir | Out-Null

Push-Location $BridgeDir
try {
    Write-Host "[build-bridge] 编译 Android AAR -> $OutAar"
    & $gomobile bind -v -target="android/arm64" -androidapi=26 -ldflags="-s -w -X=runtime.godebugDefault=madvdontneed=1" -o $OutAar .
    if ($LASTEXITCODE -ne 0) { throw "gomobile bind 失败 (exit=$LASTEXITCODE)" }
    $size = [math]::Round((Get-Item $OutAar).Length / 1MB, 2)
    Write-Host "[build-bridge] 完成: $OutAar ($size MB)"
    Write-Host "[build-bridge] 下一步: gradle :app:assembleDebug 后用 adb install -r 装机"
} finally {
    Pop-Location
}
