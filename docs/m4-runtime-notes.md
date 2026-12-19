# M4 移动端运行时与性能优化记录（v0.6.3）

对应规格书 `siphonge_android_refactor_spec_v0_6_3.md` 的 M4 四项，逐项记录现状、改动与未验证项。

## M4.1 规则级按应用分流（已实现）

链路：`TUN 数据面 → router.TUNBridge.route() → procinfo.LookupConn(network, src, dst) → bridge.SetProcLookup 回调 → Kotlin AppProcLookup → ConnectivityManager.getConnectionOwnerUid → PackageManager.getPackagesForUid → 包名`

- 内核 `internal/procinfo`：新增 `ConnLookupFunc` / `SetConnLookup` / `LookupConn`。Android 的 `getConnectionOwnerUid` 必须同时给本机与远端端点，旧的单端点 `LookupFunc` 表达不了，因此新增完整四元组入口；未注入或未查到时仍退回旧的 `LookupTCP/LookupUDP`。
- 内核 `internal/router/tunbridge.go`：TUN 选路改用 `procinfo.LookupConn(network, src, dst)`，`PROCESS-NAME`（按包名匹配）与 `PROCESS-PATH` 在全局接管路径生效。
- 桥接层 `bridge/proclookup.go`：`ProcLookup` 接口（`OwnerUID` / `PackageName`）+ `SetProcLookup`；带短 TTL 缓存（命中 10s、未命中 2s，上限 4096 条，超限整表清空），避免 UDP 高频包与同站点多连接每次都跨 JNI。
- Android 壳 `AppProcLookup.kt`：`Build.VERSION.SDK_INT >= Q (29)` 才调用系统 API；任何异常返回 `-1` / 空串，内核降级为“无进程信息”，规则不命中但不影响其余分流；包名按 uid 在进程内缓存。
- `SiphonVpnService`：`bridgeInit()` 统一 `Bridge.init + Bridge.setProcLookup(procLookup)`（4 处 init 调用点全部替换）；`onDestroy` 里 `Bridge.setProcLookup(null)` 撤销。

真机验证（2026-12-19，M600 Pro / Android 11 SDK 30 / arm64）：日志页出现 `[按应用] 进程反查回调已注册`；随后首条 TUN 流量命中 `[按应用] 进程反查生效：首次命中 uid=10118 → com.feimi.browser（tcp 198.18.0.1:54262 → 211.95.34.139:80）`，另一次连接命中 `uid=10103 → com.huawei.hwid`；断开连接时输出 `[按应用] 进程反查已撤销，按应用规则不再命中`。说明 `getConnectionOwnerUid` 在本机 VPN 虚拟地址（198.18.0.1）上可正常反查并映射包名。

仍未端到端验证：带 `PROCESS-NAME` / `PROCESS-PATH` 规则的配置下按应用实际分流（测试订阅未含进程规则）；如需可再导入含规则配置补测。JNI 调用耗时未单独计时（缓存命中 10s / 未命中 2s，正常流量下每次连接最多一次跨 JNI）。

## M4.2 TUN / gVisor 参数（MTU 已可配置）

- `tun.mtu` 现在是真实生效的配置项：
  - `config.TunMTU(cfg)` 解析 `tun:` 段的 `mtu`（接受整数/数字字符串，范围 576–9000，非法值告警并回落默认）；
  - 优先级：显式 `-tun-mtu` 命令行 flag > 配置 `tun.mtu` > 默认 1500；
  - 桥接层新增 `Bridge.tunMTU(cfgPath)`，`SiphonVpnService.establish()` 用它调用 `VpnService.Builder.setMtu()`，保证系统侧 TUN MTU 与内核 `tun.Config.MTU` 一致。
- 其余 gVisor 参数现状（未改动，需要真机基准后再调）：
  - `channel.New(1024, MTU, "")` 端点队列；
  - TCP SACK + `TCPModerateReceiveBufferOption`，收发缓冲范围 4KB–8MB（默认 256KB）；
  - `tcp.NewForwarder(st, 8<<20, MaxTCP, ...)` 接收窗口上限 8MB；
  - 读缓冲 `32*MTU` 单槽位批读；
  - Go 运行时 `GOGC=50`，`GOMEMLIMIT` 按 `MemTotal/64` 夹在 64–192MB（`bridge/bridge.go:tuneRuntime`）。
- 真机验证（2026-12-19）：默认订阅连接后 `ip addr show tun0` 为 `mtu 1500`；把运行配置临时换成含 `tun: { mtu: 1400 }` 的单节点 YAML 后重连，`tun0` 变为 `mtu 1400` 且日志输出 `[TUN] 按配置 tun.mtu=1400 生效`；随后断开、删除临时配置并重连，自动从保险库物化原订阅，`tun0` 恢复 `mtu 1500`。
- 未验证：吞吐/PSS/耗电对比基准（需要真机 `dumpsys meminfo` / `iperf3` 实测）。

## M4.3 FakeIP 持久化与控制面收敛

- 控制面（已实现）：`core.Options` 新增 `DisableAPI`；`bridge.Start` 置 `DisableAPI=true` 且不再硬编码 `127.0.0.1:9090`，Android 端不再监听任何 HTTP 控制面端口（`api.Server` 对象保留以复用热重载/TUN 控制钩子）。`ConfigAuditWith(..., apiEnabled)` 在禁用时不再对 `external-controller` 做开放面告警，改为提示“已配置但不会监听”。Kotlin 默认配置模板同步去掉 `external-controller` 行。
- FakeIP 持久化（评估后不做）：当前 `fakePool` 在每次内核启动时从 `198.19.0.1` 重新分配，重连后同一域名可能换 FakeIP。但：(1) VPN 重连/换网本来就会打断应用已有连接，应用会重新 DNS 查询；(2) 假 IP 只在本次运行期内被 TUN 反查为域名，跨会话沿用旧映射反而可能把已过期域名留给新连接；(3) 内核的 FakeIP TTL 为 30 分钟，磁盘持久化需要额外处理文件锁、版本与并发清理。收益有限，先保留内存态。

## M4.4 wintun 间接依赖（已核实，无需改动）

- `go mod why -m golang.zx2c4.com/wintun`：`bridge → internal/outbound → golang.zx2c4.com/wireguard/device → golang.zx2c4.com/wireguard/tun → golang.zx2c4.com/wintun`。
- `GOOS=android GOARCH=arm64 go list -deps .` 结果不含 `golang.zx2c4.com/wintun`（仅 Windows 文件 `tun_windows.go` 引用），Android 产物无该代码。
- 无法在不 fork/替换 `golang.zx2c4.com/wireguard` 模块的情况下把它从 `go.mod/go.sum` 模块图中移除（Go 1.17+ 要求主模块记录所有平台的可导入包提供者）；当前代价仅为两个模块各 2 行 `go.sum` 哈希，保留即可。

## 真机烟测记录（2026-12-19，M600 Pro / Android 11 / arm64，debug 包）

- M4.3：日志页出现 `控制面 API 未启用（DisableAPI），external-controller 不监听`；`/proc/net/tcp` 无 9090（0x2382）监听项。
- 冷启动 → 密文订阅物化：断开状态删除 `files/config.yaml` 后重连，`ensureConfig` 从 vault 重新物化原订阅（33600 字节，64 节点），无需手动操作。
- 节点切换：在节点页选中 `🇸🇬新加坡 | 高速专线-hy2`，概览立即切换出口（77ms，出口 IP 变为节点侧地址）并完成出口画像。
- 测速：在节点页点测速，63 项约 25s 内全部出结果；本机所在 Wi-Fi 下 AWS 日本 01–10 全部成功且 79–93ms，hy2 新加坡 73–100ms，台湾 92–391ms；美国圣何塞/洛杉矶部分节点 TCP 预检 1s 超时，Cloudflare 前置域名（unamecf*/downloadcfpro*）出现 `connection reset by peer` / TLS 握手超时，日志有逐条失败原因（属当前网络环境，非测速逻辑卡死）。
- 换网：关闭 Wi-Fi 后概览显示“网络断开，等待重连…”且 VPN 不崩溃；4s 后 Wi-Fi 恢复，日志出现 `[TUN] 换网：已断开 8 条挂在旧网络上的连接，等待应用重拨` 与 `[TUN] 换网：已重置 64 个带持久连接的出站`，出口 IP 与连接状态自动恢复（本次连接计时未中断）。测试机无 SIM（`gsm.sim.state=ABSENT`），Wi-Fi↔蜂窝切换未实测。
- 断开：tun0 消失，`files/config.yaml` 被删除；logcat 近 2 万行中未出现订阅链接 token，订阅 URL 日志已脱敏。
- 已知观察项（未处理）：冷启动健康检查期间偶发 2 条 `[DNS]  解析失败(0ms): lookup : no such host`（空主机名解析请求，来源未定位）；`进程反查回调已注册` 日志在连接时打印两次（`bridgeInit()` 有多个调用点，SetProcLookup 幂等，仅重复日志与清空一次缓存）。
## v0.6.3 收尾验证（2026-12-19，本机构建）

- 版本号提升至 `0.6.3`（versionCode 12），`build-bridge.ps1` 默认 `GOSUMDB=sum.golang.org` 下重建 `bridge.aar` 成功（6.99 MB），脚本输出 `version=0.6.3`。
- `Android-core`：`go test ./...` 全部通过（缓存命中）；`bridge`：`GOOS=android GOARCH=arm64 CGO_ENABLED=0 go build/vet ./...` 通过。
- Gradle：`:app:testDebugUnitTest`（9 项测试，0 失败）与 `:app:assembleDebug` 成功；`:app:assembleRelease` 在离线跳过 `lintVital*` 后成功，R8 + 资源收缩产出约 22 MB APK（无签名 22.0 MB），`classes.dex` 中确认保留 `bridge/Bridge`、`bridge/ProcLookup`、`go/Seq`、`go/Universe`、`com/google/zxing/Result`，`lib/arm64-v8a/libgojni.so` 在包内。
- Release 签名配置：以 `SIPHON_KEYSTORE_*` 环境变量注入 `~/.android/debug.keystore` 重新构建 `app-release.apk` 成功，`apksigner verify --print-certs` 通过（CN=Android Debug），仅用于验证签名链路，未在真机安装 release 包。
- 说明：本机离线 Gradle 缓存缺 `com.android.tools.lint:lint-gradle:31.7.3`，故 `lintVitalAnalyzeRelease` 未在本地执行；CI 目前只跑 `assembleDebug` + 单测，联网环境执行 `assembleRelease` 时会正常触发 lintVital。