# SiphonGe · Android 终端

Android 客户端：`VpnService` 壳 + `gomobile` 桥接 + Jetpack Compose 界面。
数据面、规则分流、FakeIP 与协议栈完全运行在 `Android-core` Go 内核中，Android 壳负责建立 TUN、传递 `fd`、监听网络切换并管理订阅与节点选择。

## 目录结构

```
SiphonGe-Android/
├── Android-core/                Android Go 内核（internal/core 为 CLI 与移动端共用入口）
├── bridge/                      gomobile bind 入口（replace 到 ../Android-core）
│   ├── bridge.go                Init/Start/ReplaceFD/ResetNetwork/Stop/ImportConfig/ProxiesJSON/SelectProxy/TestGroupDelay
│   └── go.mod
├── app/
│   ├── build.gradle.kts
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/com/hagimelab/siphon/
│       │   ├── MainActivity.kt         VpnService 授权、通知权限与首屏装配
│       │   ├── SiphonApp.kt            控制台界面（主卡/指标/快捷卡/节点列表/浮层）
│       │   ├── Theme.kt                黑白单色设计 token
│       │   └── SiphonVpnService.kt     VpnService 壳与切网热替换
│       └── res/
├── build/
│   ├── build-bridge.ps1         Windows 生成 app/libs/bridge.aar
│   └── build-bridge.sh          Linux/macOS 生成 app/libs/bridge.aar
├── settings.gradle.kts
└── gradle.properties
```

## 构建步骤

前提条件：
- **Go 1.27+** 与 `gomobile`（`go install golang.org/x/mobile/cmd/gomobile@latest && gomobile init`）
- **Android NDK**（已配置 `ANDROID_NDK_HOME`）
- **JDK 17**（不能是 JDK 25：Android Studio 自带的 `jbr` 会让 Gradle 8.9 直接失败）
- **Android SDK 35**（`platforms;android-35` + `build-tools;35.0.0`）

### Windows (PowerShell)

```powershell
$env:JAVA_HOME = "D:\toolchains\jdk\jdk-17.0.21.1+2"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
.\build\build-bridge.ps1
gradle --no-daemon assembleDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

### Linux / macOS

```bash
chmod +x build/build-bridge.sh
./build/build-bridge.sh
gradle wrapper --gradle-version 8.9
./gradlew assembleDebug
```

生成的安装包位于 `app/build/outputs/apk/debug/app-debug.apk`，可通过 `adb install -r app/build/outputs/apk/debug/app-debug.apk` 安装到手机。

### 已知坑

- 工程路径含中文时 AGP 会报 `non-ASCII characters`，`gradle.properties` 里已加 `android.overridePathCheck=true`。
- `gomobile bind` 必须在 `bridge` 目录内执行，且依赖 `GOSUMDB=off`、`GOFLAGS=-mod=mod`、`JAVA_TOOL_OPTIONS=-Dfile.encoding=UTF-8`（javac 默认按 GBK 读源码，中文注释会报 illegal character）。
- `app/libs/*.aar` 不入库，首次克隆后必须先跑一遍 `build-bridge.ps1`，否则 `assembleDebug` 会因为找不到 `bridge` 包失败。

## 界面

Compose 单页控制台，黑白单色设计：米白画布 + 纯黑主卡 + 细描边白卡，四类浮层分别对应底部弹层（导入订阅 / 选择节点）、侧边抽屉（内核日志与统计）、居中确认框（断开）、Toast（操作反馈）。

