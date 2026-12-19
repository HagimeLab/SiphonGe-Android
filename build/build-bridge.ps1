$ErrorActionPreference = "Stop"

# 生成 gomobile 产物 app/libs/bridge.aar（与 build/build-bridge.sh 行为保持一致）。
# 已实测的必要条件（缺一个都会失败）：
#   1) JAVA_HOME 必须是 JDK 17（Android Studio 自带的 jbr 是 JDK 25，Gradle/gomobile 都不认）
#   2) javac 要在 PATH 里，且强制 UTF-8，否则中文注释按 GBK 读会报 illegal character
#   3) 国内网络下 GOSUMDB 校验容易 EOF（生成空 go.mod），本地默认 GOSUMDB=off；
#      需要严格校验时设置 SIPHON_STRICT_SUMDB=1
#   4) ANDROID_NDK_HOME 指向 NDK（r26 及以上）
#
# 可选环境变量：
#   TARGET_ABIS   默认 android/arm64，需要多 ABI 时传入如 "android/arm64,android/amd64"
#   VERSION       默认从 app/build.gradle.kts 的 versionName 读取

$Root = Split-Path -Parent $PSScriptRoot
$BridgeDir = Join-Path $Root "bridge"
$OutDir = Join-Path $Root "app\libs"
$OutAar = Join-Path $OutDir "bridge.aar"

if (-not $env:JAVA_HOME -or -not (Test-Path (Join-Path $env:JAVA_HOME "bin\javac.exe"))) {
    throw "请先把 JAVA_HOME 指向 JDK 17（例如 set JAVA_HOME=<JDK17 安装目录>）"
}
if (-not $env:ANDROID_NDK_HOME) {
    $candidates = @()
    if ($env:ANDROID_HOME) { $candidates += (Join-Path $env:ANDROID_HOME "ndk\*") }
    if ($env:LOCALAPPDATA) { $candidates += (Join-Path $env:LOCALAPPDATA "Android\Sdk\ndk\*") }
    $ndk = $candidates | ForEach-Object { Get-ChildItem $_ -ErrorAction SilentlyContinue } |
        Sort-Object Name -Descending | Select-Object -First 1
    if (-not $ndk) { throw "找不到 NDK，请设置 ANDROID_NDK_HOME 指向 Android NDK（r26 及以上）" }
    $env:ANDROID_NDK_HOME = $ndk.FullName
}

$gomobile = (Get-Command gomobile -ErrorAction SilentlyContinue).Source
if (-not $gomobile) {
    $gopath = $env:GOPATH
    if (-not $gopath) {
        $gopath = (& go env GOPATH 2>$null | Select-Object -First 1)
    }
    if ($gopath) {
        $cand = Join-Path $gopath "bin\gomobile.exe"
        if (Test-Path $cand) { $gomobile = $cand }
    }
    if (-not $gomobile) {
        throw "gomobile 未安装，请先执行: go install golang.org/x/mobile/cmd/gomobile@latest"
    }
}

# 版本号：命令行 VERSION 优先，否则读 app/build.gradle.kts 的 versionName
$Version = $env:VERSION
if (-not $Version) {
    $gradleFile = Get-Content (Join-Path $Root "app\build.gradle.kts") -Raw -Encoding UTF8
    if ($gradleFile -match 'versionName\s*=\s*"([^"]+)"') { $Version = $Matches[1] }
}
if (-not $Version) { $Version = "0.0.0" }

$Abis = $env:TARGET_ABIS
if (-not $Abis) { $Abis = "android/arm64" }

# 下面几个变量是本项目实测定下来的，别省。
if (-not $env:GOSUMDB) {
    if ($env:SIPHON_STRICT_SUMDB -eq "1") {
        $env:GOSUMDB = "sum.golang.org"
    } else {
        $env:GOSUMDB = "off"
        Write-Host "[build-bridge] 提示: 本地默认 GOSUMDB=off（国内代理校验易 EOF）；需要严格校验请设 SIPHON_STRICT_SUMDB=1"
    }
}
if (-not $env:GOFLAGS) { $env:GOFLAGS = "-mod=mod" }
if (-not $env:JAVA_TOOL_OPTIONS) { $env:JAVA_TOOL_OPTIONS = "-Dfile.encoding=UTF-8" }
$env:PATH = (Join-Path $env:JAVA_HOME "bin") + ";" + $env:PATH

$LdFlags = "-s -w -X=runtime.godebugDefault=madvdontneed=1 -X=github.com/HagimeLab/SiphonGe/bridge.buildVersion=$Version-core"

New-Item -ItemType Directory -Force -Path $OutDir | Out-Null

Push-Location $BridgeDir
try {
    Write-Host "[build-bridge] 编译 Android AAR -> $OutAar (target=$Abis, version=$Version)"
    & $gomobile bind -v -target="$Abis" -androidapi=26 -ldflags="$LdFlags" -o $OutAar .
    if ($LASTEXITCODE -ne 0) { throw "gomobile bind 失败 (exit=$LASTEXITCODE)" }
    $size = [math]::Round((Get-Item $OutAar).Length / 1MB, 2)
    Write-Host "[build-bridge] 完成: $OutAar ($size MB)"
    Write-Host "[build-bridge] 下一步: .\gradlew.bat :app:assembleDebug 后用 adb install -r 装机"
} finally {
    Pop-Location
}