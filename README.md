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
- 配置里不写 `dns:` 段时，内核的默认上游是 `tunnel://` + 系统 DNS + 两个 IP-DoH（`https://223.5.5.5/dns-query`、`https://1.12.12.12/dns-query`）并发竞速（`opts.DefaultDNS` 由壳注入），全部失败再退回明文 UDP `223.5.5.5 / 119.29.29.29` 兜底。只剩 `tunnel://` 一条时，节点不可用会让整机解析全挂，表现为"开关亮着、流量恒为 0"。

## 界面

石墨仪表盘深色：`#0B0D0F` 画布、`#14171A` 卡片、`#ECF0F1` 墨色选中填充块（配深色文字）、`#C2F05B` 青柠信号色只用于实时曲线与连接状态、语义色只表达状态；4pt 间距体系，字号 12/14/16/21/26sp，等宽字体只用于数字、地址与日志。

- 概览：路由标记 + 词标的顶栏 → 连接仪表卡（状态点 + 青柠开关、出口节点、延迟、最近 20 秒吞吐曲线与当前下行速率、下载/上传/连接数三列）→ 规则/全局/直连三档分段（墨色滑块 + 持久化）→ 运行配置面板（节点/分组/规则三列统计、上游 DNS 与 FakeIP）→ 横向快速切换节点卡片（选中卡片为墨色填充，末尾露出下一张卡片提示可滑动）。
- 节点：分组胶囊筛选 + 搜索框（节点多时出现）+ 列表行；选中行墨色填充并带对勾，行间发丝线分隔；测速时行内显示脉冲“测速中”。
- 日志：级别筛选胶囊、最新在上、本地时区时间、一键复制；每条日志独立圆角卡片。
- 设置：分「配置 / 连接 / 关于」三组卡片，含订阅更新、配置热重载、DNS 复制、重绑、滑动确认断开与版本信息。
- 底部为停靠式 TabBar（非悬浮），选中项为滑动的墨色填充胶囊，内容区与导航互不遮挡。
- 交互：页面横移 + 交叉淡入；浮层打开时底层页面缩小回退并压暗；导入浮层支持跟手下拉、距离或速度任一满足即关闭；断开确认采用「滑动断开」轨道（阈值 85%，未达回弹）；导入成功按钮变为完成态并触发对勾与粒子反馈；开关按下拇指拉长、按钮按下轻缩、数字与指标插值过渡、实时吞吐曲线平滑描画。
- 内核壳：路由模式持久化（重启/重连后沿用）、前台通知实时显示上下行速率与连接数、自定义通知小图标、网络断开/切换状态回显到界面；桥接层测速支持 HTTPS 目标并走租约机制，新增配置热重载入口。

