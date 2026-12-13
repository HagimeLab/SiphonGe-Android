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
│       │   ├── SiphonApp.kt            四页控制台（概览 / 节点 / 日志 / 设置 + 浮动 TabBar）
│       │   ├── Theme.kt                Apple 深色设计 token（OLED 黑 / 1C1C1E 卡 / 发丝线）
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
- 配置里不写 `dns:` 段时，内核的默认上游是 `tunnel://` + 系统 DNS + `223.5.5.5 / 119.29.29.29` 并发竞速（`opts.DefaultDNS` 由壳注入）。只剩 `tunnel://` 一条时，节点不可用会让整机解析全挂，表现为"开关亮着、流量恒为 0"。

## 界面

Apple App Mode 深色（OLED）：纯黑画布 `#000`、`#1C1C1E` 卡片、`rgba(255,255,255,.09/.16)` 发丝线、`#30D158 / #FF9F0A / #FF453A` 状态色，等宽数字（tabular）+ 12/17/24sp 层级。

- 概览：inline nav（版本胶囊 / 词标 / ＋ 圆钮）→ hero 卡（状态胶囊 + iOS 开关、出口节点、延迟徽标、24 段下行采样柱、上行/下行/活跃连接三列）→ 三档分段（规则 / 全局 / 直连）→ bento 双卡（配置摘要、上游 DNS）→ 快速切换列表。
- 节点 / 日志 / 设置：分组胶囊筛选 + 单选点节点行；内核日志按级别上色；设置用列表卡承载配置、DNS、重绑、版本与断开入口。
- 底部浮动半透明 TabBar 四页常驻；导入浮层、断开确认框与 Toast 都是同窗口自绘（不另开 Dialog 窗口），避免 OLED 界面下露出白色系统导航栏。
- 交互：页面按方向横移 + 交叉淡入；TabBar 选中态插值放大提亮；iOS 开关按下回弹（触感反馈）、状态胶囊随连接状态染绿/染橙；hero 首屏上浮落定、节点名纵向翻牌、指标数字滚动、采样柱逐帧长出；节点单选点由 0 长大、行内按下铺极淡白；设置行箭头按下内收；导入浮层可抓手下拉关闭（超过 110dp 松手才关，否则弹回）。

