# SiphonGe · Android 终端

Android 客户端：`VpnService` 壳 + `gomobile` 桥接 + Jetpack Compose 界面。
数据面、规则分流、FakeIP 与协议栈完全运行在 `Android-core` Go 内核中，Android 壳负责建立 TUN、传递 `fd`、监听网络切换并管理订阅与节点选择。

## 目录结构

```
SiphonGe-Android/
├── Android-core/                Android Go 内核（internal/core 为 CLI 与移动端共用入口）
├── bridge/                      gomobile bind 入口（replace 到 ../Android-core，同包多文件）
│   ├── bridge.go                包说明 + 共享状态（锁/实例/Protector/samePath/tuneRuntime/Version）
│   ├── lifecycle.go             Init/AttachFD/Start/ReplaceFD/ResetNetwork/Stop/IsRunning/LastError/UpstreamDNS
│   ├── config.go                ReloadConfig/ImportConfig/ConfigSummary/TunPackages
│   ├── nodes.go                 ProxiesJSON/SelectProxy/Mode/SetMode/PrimaryGroup
│   ├── inspect.go               InspectConfig（离线解析订阅节点/分组，供 MCP node_list 使用）
│   ├── speedtest.go             Begin/End/CancelSpeedTest、precheck/measureDelayNamed、TestGroupDelay/TestNodeDelay/FailoverGroup
│   ├── probe.go                 ProbeHealth/EgressJSON/egressGet/lookupEgress
│   ├── proclookup.go            SetProcLookup（ConnectivityManager.getConnectionOwnerUid → 包名）与短 TTL 缓存
│   ├── stats.go                 TrafficJSON/LogsJSON
│   └── go.mod
├── app/
│   ├── build.gradle.kts         版本号唯一来源（versionName；BuildConfig / ldflags 均取自这里）与 release 混淆/签名配置
│   ├── proguard-rules.pro       release 混淆与资源收缩规则（已启用 minify）
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── java/com/hagimelab/siphon/
│       │   │   ├── MainActivity.kt         VpnService 授权、通知权限、FLAG_SECURE 与首屏装配
│       │   │   ├── Theme.kt                手绘贴纸设计 token（奶油纸 / 墨色描边 / 粉与琥珀点缀）
│       │   │   ├── SiphonVpnService.kt     VpnService 壳：意图驱动启停收敛、健康探活与切网热替换
│       │   │   ├── SubscriptionStore.kt    多订阅档案（密文落盘、探测/激活/刷新）
│       │   │   ├── McpConfig.kt            MCP 配置（开关/端口 18765/局域网/令牌）
│       │   │   ├── McpService.kt           MCP 可选常驻前台服务（独立于 VPN 开关）
│       │   │   ├── McpServer.kt            进程内极简 Streamable HTTP 服务端 + 单例管理
│       │   │   ├── McpTls.kt               局域网 MCP 的自签 TLS 证书/私钥管理（PKCS#12 落盘）
│       │   │   ├── McpProtocol.kt          MCP JSON-RPC 2.0 协议与工具 schema
│       │   │   ├── McpController.kt        MCP 工具执行层（开关/订阅/节点/路由模式）
│       │   │   ├── Vault.kt                Android Keystore AES-256-GCM 订阅保险库
│       │   │   ├── RuntimeConfig.kt        运行时明文 config.yaml 生命周期（运行期生成、断开即清理）
│       │   │   ├── EgressProbe.kt          出口画像探测（出口 IP / 地区 / 纯净度）
│       │   │   ├── LogRedact.kt            日志脱敏（订阅 URL 只留 scheme://host 与长度）
│       │   │   ├── FriendlyError.kt        底层异常 → 中文语义错误映射
│       │   │   └── ui/                     Compose 界面（同 package，按职责拆分）
│       │   │       ├── SiphonApp.kt            顶层入口/导航/TabBar 宿主与全局状态
│       │   │       ├── Models.kt               UI 数据模型、常量与解析/格式化工具
│       │   │       ├── MotionComponents.kt     Modifier、图标、动效与贴纸组件
│       │   │       ├── CommonComponents.kt     通用按钮/胶囊/输入框/空态等
│       │   │       ├── Charts.kt               吞吐曲线、开关与模式分段
│       │   │       ├── Overlays.kt             DockTabBar、Toast、测速报告、滑动确认/确认弹窗
│       │   │       ├── HomeScreen.kt           概览页（HeroCard/EgressBlock/ConfigPanel 等）
│       │   │       ├── NodesScreen.kt          节点行、节点选择面板、订阅面板
│       │   │       ├── LogsScreen.kt           日志页
│       │   │       ├── SettingsScreen.kt       设置页与隐私政策浮层
│       │   │       ├── ImportDialogs.kt        导入浮层与表单控件
│       │   │       └── QrScanSheet.kt          ZXing 扫码导入
│       │   └── res/
│       └── test/java/com/hagimelab/siphon/ JVM 单测（LogRedactTest / FriendlyErrorTest）
├── docs/                        设计与问题记录
├── build/
│   ├── build-bridge.ps1         Windows 生成 app/libs/bridge.aar
│   └── build-bridge.sh          Linux/macOS 生成 app/libs/bridge.aar
├── gradle/wrapper/              Gradle 8.9 Wrapper（gradlew / gradlew.bat）
├── gradlew / gradlew.bat
├── .github/workflows/ci.yml     Go vet/test + Android 构建与单测
├── LICENSE                      GPL-3.0（与 Android-core/LICENSE 一致）
├── NOTICE.md                    第三方代码声明
├── PRIVACY.md                   隐私政策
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
$env:JAVA_HOME = "<JDK17 安装目录>"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$env:ANDROID_NDK_HOME = "$env:LOCALAPPDATA\Android\Sdk\ndk\<版本>"
.\build\build-bridge.ps1
.\gradlew.bat --no-daemon assembleDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

### Linux / macOS

```bash
export JAVA_HOME=<JDK17 安装目录>
export ANDROID_NDK_HOME=<NDK 目录>
chmod +x build/build-bridge.sh
./build/build-bridge.sh
./gradlew --no-daemon assembleDebug
```

生成的安装包位于 `app/build/outputs/apk/debug/app-debug.apk`，可通过 `adb install -r app/build/outputs/apk/debug/app-debug.apk` 安装到手机。

单元测试：

```bash
./gradlew :app:testDebugUnitTest          # Kotlin 侧 JVM 单测
cd Android-core && go test ./...          # Go 内核单测
```

### 版本号与构建变量

- 版本号只在 `app/build.gradle.kts` 的 `versionName` 维护一处：界面/UA 通过 `BuildConfig.VERSION_NAME` 读取，桥接层 `Version()` 由 `build-bridge` 脚本用 `-ldflags -X=.../bridge.buildVersion=<version>-core` 注入（裸跑 Go 时为 `dev`）。
- 两个 `build-bridge` 脚本默认只编 `android/arm64`；需要多 ABI 时设 `TARGET_ABIS=android/arm64,android/amd64`。
- `GOSUMDB` 默认启用（`sum.golang.org`）；国内代理等受限网络下校验报 EOF 时，可临时设 `SIPHON_ALLOW_SUMDB_OFF=1`（或直接设置环境变量 `GOSUMDB=off`）跳过校验。
- Release 构建：`./gradlew :app:assembleRelease` 默认启用 R8 混淆与资源收缩（规则见 `app/proguard-rules.pro`）。签名配置从仓库根目录未入库的 `keystore.properties`（`storeFile`/`storePassword`/`keyAlias`/`keyPassword`）或环境变量 `SIPHON_KEYSTORE_FILE`/`SIPHON_KEYSTORE_PASSWORD`/`SIPHON_KEY_ALIAS`/`SIPHON_KEY_PASSWORD` 读取；两者都未提供时产出未签名 APK。

### 内核运行时可调项

- `tun.mtu`：TUN MTU（576–9000，默认 1500），内核 `tun.Config.MTU` 与 `VpnService.Builder.setMtu()` 共用同一值；显式命令行 `-tun-mtu` 优先于配置。其余 gVisor / TCP 参数见 [docs/m4-runtime-notes.md](docs/m4-runtime-notes.md)。
- 控制面收敛：桥接层启动时置 `Options.DisableAPI=true`，Android 端不监听 `127.0.0.1:9090`（全部走 gomobile 进程内调用）。
- 按应用规则：Android 10+ 通过 `ConnectivityManager.getConnectionOwnerUid` 注入 `procinfo.SetConnLookup`，`PROCESS-NAME` / `PROCESS-PATH` 在 TUN 全局路径生效；低版本或查询失败自动降级为“无进程信息”。

### 已知坑

- 工程路径含中文时 AGP 会报 `non-ASCII characters`，`gradle.properties` 里已加 `android.overridePathCheck=true`。另：`testDebugUnitTest` 在中文路径下还会因 Gradle worker classpath argfile（UTF-8 写入 / JDK 17 按 GBK 读）报 `ClassNotFoundException`，把工程放在纯英文路径、或用目录联接（`mklink /J D:\siphon-ge <工程目录>`）后在该路径跑测试即可。
- `gomobile bind` 必须在 `bridge` 目录内执行，且依赖 `GOFLAGS=-mod=mod`、`JAVA_TOOL_OPTIONS=-Dfile.encoding=UTF-8`（javac 默认按 GBK 读源码，中文注释会报 illegal character）；脚本已默认设置并启用 `GOSUMDB=sum.golang.org`。国内网络若校验 EOF，可在环境里设 `SIPHON_ALLOW_SUMDB_OFF=1` 临时关闭（或已有空 go.mod 时清理后重试）。
- `app/libs/*.aar` 不入库，首次克隆后必须先跑一遍 `build-bridge.ps1`，否则 `assembleDebug` 会因为找不到 `bridge` 包失败。
- 配置里不写 `dns:` 段时，内核的默认上游是 `tunnel://` + 系统 DNS + 两个 IP-DoH（`https://223.5.5.5/dns-query`、`https://1.12.12.12/dns-query`）并发竞速（`opts.DefaultDNS` 由壳注入），全部失败再退回明文 UDP `223.5.5.5 / 119.29.29.29` 兜底。只剩 `tunnel://` 一条时，节点不可用会让整机解析全挂，表现为"开关亮着、流量恒为 0"。

## 界面

纸白贴纸风格：`#F7F2E8` 奶油纸画布、`#FFFDF8` 卡片、`#1B1A18` 墨色粗描边与硬阴影、`#F3A9AD` 粉与 `#F2B84B` 琥珀点缀；语义色只做小面积表意，且保证 4.5:1 对比度。

- 概览：路由标记 + 词标的顶栏 → 连接仪表卡（状态点 + 青柠开关、出口节点、延迟、最近 20 秒吞吐曲线与当前下行速率、下载/上传/连接数三列）→ 规则/全局/直连三档分段（墨色滑块 + 持久化）→ 运行配置面板（节点/分组/规则三列统计、上游 DNS 与 FakeIP）→ 横向快速切换节点卡片（选中卡片为墨色填充，末尾露出下一张卡片提示可滑动）。
- 节点：搜索框 + 分组胶囊筛选 + 列表行；选中行墨色填充并带对勾，行间发丝线分隔；测速时行内显示脉冲“测速中”。
- 日志：级别筛选胶囊、最新在上、本地时区时间、一键复制；每条日志独立圆角卡片。
- 设置：分「配置 / 连接 / 关于」三组卡片，含订阅更新、配置热重载、DNS 复制、重绑、滑动确认断开与版本信息。
- 底部为停靠式 TabBar（非悬浮），选中项为滑动的墨色填充胶囊，内容区与导航互不遮挡。
- 交互：页面横移 + 交叉淡入；浮层打开时底层页面缩小回退并压暗；导入浮层支持跟手下拉、距离或速度任一满足即关闭；断开确认采用「滑动断开」轨道（阈值 85%，未达回弹）；导入成功按钮变为完成态并触发对勾与粒子反馈；开关按下拇指拉长、按钮按下轻缩、数字与指标插值过渡、实时吞吐曲线平滑描画。
- 内核壳：路由模式持久化（重启/重连后沿用）、前台通知实时显示上下行速率与连接数、自定义通知小图标、网络断开/切换状态回显到界面；桥接层测速支持 HTTPS 目标并走租约机制，新增配置热重载入口。
- 设置页「断开连接」走 `SwipeConfirm` 滑动确认（阈值 85%）；测速可中途取消；订阅支持手动刷新与删除二次确认；导入表单名称/描述留空自动生成默认值。
- 没有可用订阅时点击代理只弹窗提示「需导入订阅才能开启代理」，不会拉起 VPN 服务或弹系统授权；开启代理后，前台通知标题会显示当前出口节点国家/地区（如 `SiphonGe · 日本`，国旗 emoji 或中英文地名识别；切换节点/故障切换后自动更新，无法识别时显示「未知」，直连节点显示「直连」）。
- 订阅删除优化（v0.0.1）：支持删除当前激活订阅（自动断开隧道并清除运行时配置），新增「管理」多选批量删除、统一二次确认与临时明文清理。
- 应用内更新（v0.0.1）：启动静默检查与设置页手动检查 GitHub 最新 Release，弹窗同步展示更新日志，下载 APK 后经 FileProvider 拉起系统安装器覆盖安装，保留全部已导入订阅与设置。

## 应用内更新（v0.0.1）

- 启动时与「设置 → 关于 → 检查更新」会访问 `https://api.github.com/repos/HagimeLab/SiphonGe-Android/releases/latest` 获取最新版本号、更新日志与安装包地址，不携带任何本地数据或账号凭据。
- 用户确认后从 GitHub Releases 下载 APK 到应用私有缓存 `cache/updates/`，通过 `FileProvider` 拉起系统安装器覆盖安装；覆盖安装不会清除应用数据，已导入的订阅（`files/subscriptions` 加密库）、设置与 Keystore 密钥都会保留。
- 更新检查请求不包含设备标识、订阅或节点信息；如不需要可仅在点击「检查更新」或更新提示弹窗时触发下载。

## MCP 控制服务（可选，默认关闭）

设置页「设置 → Agent · MCP」可开启内置 MCP 服务，让外部 Agent 通过 **Streamable HTTP** 控制代理与全部已导入订阅：

- 默认仅监听 `127.0.0.1:18765`（明文 HTTP，供 adb forward / 本机 Agent），所有 `/mcp` 请求必须携带 `Authorization: Bearer <token>`（或 `X-MCP-Token`）；本机模式额外校验 `Host` 为回环地址并拒绝带 `Origin` 的跨源请求（防 DNS rebinding）。可在设置页复制 URL/令牌/接入 JSON、开放局域网或重置令牌。
- 局域网模式监听 `0.0.0.0:18765` 并强制启用 TLS（HTTPS，自签 X.509 证书 RSA-2048/SHA256withRSA，含 `localhost`/`127.0.0.1`/当前局域网 IP 的 SAN），未加载到 TLS 上下文时拒绝启动、绝不降级明文；URL/接入 JSON 自动使用 `https://`，并继续强制 Bearer 令牌校验。证书与私钥保存在应用私有目录 `files/mcp_tls.p12`，首次开放局域网时生成并复用；设置页可复制 PEM 证书与 SHA-256 指纹，客户端需导入证书信任或固定指纹校验。开启局域网需二次确认。
- 独立前台服务 `McpService` 保证 VPN 关闭时也能连接并打开代理；Android 11+ USB 可用 `adb forward tcp:18765 tcp:18765` 映射到电脑（`adb reverse` 会在设备侧占用 18765 导致服务绑定失败）。
- 工具列表：
  - `proxy_status`：代理运行状态、激活订阅、路由模式、配置摘要
  - `proxy_switch`：`on / off / toggle`（`action` 必填）开关代理；无可用订阅时返回 `ok=false` 与错误「需导入订阅才能开启代理」且不启动服务；未授权 VPN 时返回 `needs_vpn_consent`，尝试打开应用并补发可点击的授权通知（`consent_notification_posted`；Android 10+ 后台拉起界面可能被系统限制，`opened_app_requested` 仅表示已请求，未弹出时需点击通知或手动打开 App）
  - `subscription_list`：列出全部已导入订阅
  - `subscription_switch`：切换激活订阅（运行中热重载，失败自动回滚原订阅；未运行下次连接生效）
  - `node_list`：枚举全部（或指定）订阅的所有节点与策略组；只读，不返回密码/UUID；`proxy-providers` 会离线展开本地缓存或 `file` 来源节点
  - `node_select`：选择任意订阅里的节点，必要时自动切换订阅；支持嵌套策略组路径（优先手动 `select` 组），运行中逐层 `SelectProxy` 并校验/回滚，未连接则写入含 `path` 的 `selection.json` 下次连接逐层恢复
  - `proxy_mode`：查询/切换 `rule / global / direct`（运行中先切换内核成功后落盘偏好）
- 协议实现：POST `/mcp`（兼容 `/mcp/`）JSON-RPC 2.0（`initialize`、`notifications/initialized`、`ping`、`tools/list`、`tools/call`）；`GET /health` 仅返回 `{"ok":true,"service":"siphonge-mcp"}`（不暴露版本/端口）；不提供服务端 SSE 推送流（GET `/mcp` 返回 405）；校验 `MCP-Protocol-Version` 请求头；有界工作线程/连接数、请求体上限 2 MB、5 秒读超时，并支持 `Expect: 100-continue`；所有响应带 `Cache-Control: no-store`。局域网模式在同一协议外层套 TLS，明文 HTTP 连接到 TLS 端口会被拒绝。
- 订阅节点离线解析由 Go Bridge `InspectConfig` 完成，临时解密文件使用 `sub_probe_mcp_` 前缀放在应用私有 `filesDir`（与运行时配置同目录，便于解析相对 provider 路径），解析后立即删除，启动清理与断开清理也会回收残留。

## 隐私与安全（v0.6.3）

- 完整隐私政策与第三方 SDK 清单见 [PRIVACY.md](PRIVACY.md)，应用内「设置 → 关于 → 隐私政策」同步提供入口。
- Android 端不启用 external-controller HTTP 控制面（`Options.DisableAPI=true`），不监听 9090 端口，所有控制操作经 gomobile 进程内调用。可选 MCP 服务默认关闭，开启后仅监听本机 `127.0.0.1:18765` 并强制 Bearer 令牌校验；局域网模式强制启用 TLS（HTTPS 自签证书，证书/私钥仅存应用私有目录）并继续校验 Bearer 令牌，需二次确认开启，可在设置页随时关闭。
- 订阅文件与订阅链接使用 Android Keystore AES-256-GCM 加密落盘（`SPG1` 密文），旧版明文数据首次启动自动加密迁移；运行时 `config.yaml` 仅在隧道存活期间存在，断开即删。启动代理只允许从保险库物化当前激活订阅：无激活订阅或解密/校验失败时直接阻断连接并提示明确错误（如「需导入订阅才能开启代理」「订阅配置无法解密或已损坏，请重新导入订阅」），不再写入默认直连配置兜底，避免订阅数据损坏/丢失时静默把流量切为直连。
- 桥接层 `ImportConfig` 仅当写入路径等于当前运行配置路径时才热重载，订阅校验的临时文件不再误替换正在运行的配置。
- VPN 服务采用「用户意图 → 单 worker 收敛」模型：快速连点只收敛到最终意图，`onDestroy` 先等 worker 退出再兜底停内核，消除启停竞态与残留状态。
- 连接后周期性出口探活，连续失败两次进入「节点不可用」错误态并更新通知栏；界面异常统一映射为中文提示，不再透出英文异常与内网地址端口。
- 导入日志对订阅 URL 脱敏（仅输出 `scheme://host` 与长度），日志中不出现 path/query/userinfo 里的 token。
- 日志标签：`SiphonVpn`（服务生命周期/启停/健康）、`SiphonSubs`（订阅拉取与迁移）、`SiphonVault`、`SiphonRuntimeCfg`，`adb logcat -s SiphonVpn SiphonSubs SiphonVault SiphonRuntimeCfg` 即可拿到关键链路诊断。

## v0.6.1 修复摘要

- 运行中经 UI 导入新订阅只写入订阅库，弹窗提示「是否切换」，由用户确认后再激活并热重载（不再打断当前连接）。
- 配置热重载时若分应用代理名单变化，重建 TUN 并重新 `establish`，`dumpsys` 中的 `AllowedUids` 随之更新。
- 流量统计改为连接/会话内实时增量累加，速率与通知单位量级自适应（B/s → KB/s → MB/s）。
- 健康探活改为自调度快速重探：死节点约 4–6s 判「节点不可用」，恢复 ≤5s；失败计数随连接/订阅切换重置；连续两次失败触发 `FailoverGroup` 自动切换；热重载后优先选择存活/未知节点，不再落回死节点。
- DNS 竞速落败方的取消不再记为超时；失败按上游 30s / 域名 60s 限频并加 2s 负缓存。
- 热重载重新发现 `geoip.dat` / `geosite.dat` 并同步 `rule-providers`；未就绪的 provider 不再阻塞启动。
- 导入浮层新增「粘贴文本」入口（自动识别剪贴板里的订阅链接 / YAML / 分享链接 / Base64），文件选择器放宽 MIME 到 `*/*`，支持拖拽把手/头部下拉关闭。
- 拒绝 VPN 授权后概览显示「未授权 VPN / 点开关重试并允许 VPN 授权」。
- 节点面板对小订阅同样展示搜索框与分组胶囊。
- 应用内隐私政策补齐为与 `PRIVACY.md` 一致的完整内容。
- Direct 直连模式出口位显示「直连（未检测）/ 直连模式」，不再误报「查询失败」。

## v0.6.2 修复摘要

- DNS（BUG-05）：支持 SVCB(64)/HTTPS(65) 记录解析；fake-ip 下对这两类记录直接回 NODATA 并按 TTL 缓存；UDP 53 超时后对同一上游自动做 1500ms 的 TCP 53 回退，成功不记失败日志；仅 UDP/TCP 均不可用时按上游限频输出错误；新增单测 `TestUDPTimeoutFallsBackToSameAddressTCP`。
- 长会话内存与重建稳定性（BUG-11）：Android 桥接编译期注入 `-X=runtime.godebugDefault=madvdontneed=1`，让 Go 运行时归还的空闲页真正 `MADV_DONTNEED` 释放给系统（断开后 PSS 明显回落，`Unknown` 区域由数百 MB 降至约 10MB）；新增配置热重载/关闭互斥与连接、Hysteria2 会话的幂等关闭包装，快速切换订阅或重建 TUN 不再出现 `Bridge.stop()` 空指针崩溃；新增生命周期与幂等关闭单测。
- 导入体验（BUG-07）：本地文件选择器选择 `.yaml` 后可解析、校验并落盘为新订阅；粘贴文本入口打开时自动识别剪贴板中的 HTTP(S) 订阅链接、YAML/分享链接/Base64 并预填；扫码导入支持相机与「从相册选二维码」，识别后自动回到导入表单预填订阅地址。

## v0.6.3 工程化摘要（规格书 M1–M4）

- M1 构建与 CI：`build-bridge.sh/.ps1` 行为对齐并默认启用 `GOSUMDB=sum.golang.org`；补齐 Gradle Wrapper、`app/build.gradle.kts` 规范化、仓库合规文件与 GitHub Actions CI（Go vet/test + Android 构建与单测）。
- M2 版本与文档：版本号单一来源（取自 `app/build.gradle.kts`，注入 BuildConfig 与桥接 ldflags）；清理 `Android-core/KERNEL-COMMIT`；同步 README 目录树、已知坑与隐私说明。
- M3 职责拆分（零行为变更）：`SiphonApp.kt` 拆为 ui/ 下多个界面文件，`bridge/bridge.go` 拆为 `probe.go`/`stats.go`/`proclookup.go` 等；`bridge` 独立 Go 模块并通过 vet/build。
- M4 运行时与性能：按应用分流接入 `ConnectivityManager.getConnectionOwnerUid` 进程反查（短 TTL 缓存 + 首次命中日志）；`tun.mtu` 可配置并在真机验证；控制面 9090 收敛关闭；wintun 间接依赖隔离检查。
- Release 构建：release 默认启用 R8 混淆与资源收缩，签名支持 `keystore.properties` 或 `SIPHON_KEYSTORE_*` 环境变量（均未提供时产出未签名 APK）。

