# M4 移动端运行时与性能优化记录（v0.6.3）

对应规格书 `siphonge_android_refactor_spec_v0_6_3.md` 的 M4 四项，逐项记录现状、改动与未验证项。

## M4.1 规则级按应用分流（已实现）

链路：`TUN 数据面 → router.TUNBridge.route() → procinfo.LookupConn(network, src, dst) → bridge.SetProcLookup 回调 → Kotlin AppProcLookup → ConnectivityManager.getConnectionOwnerUid → PackageManager.getPackagesForUid → 包名`

- 内核 `internal/procinfo`：新增 `ConnLookupFunc` / `SetConnLookup` / `LookupConn`。Android 的 `getConnectionOwnerUid` 必须同时给本机与远端端点，旧的单端点 `LookupFunc` 表达不了，因此新增完整四元组入口；未注入或未查到时仍退回旧的 `LookupTCP/LookupUDP`。
- 内核 `internal/router/tunbridge.go`：TUN 选路改用 `procinfo.LookupConn(network, src, dst)`，`PROCESS-NAME`（按包名匹配）与 `PROCESS-PATH` 在全局接管路径生效。
- 桥接层 `bridge/proclookup.go`：`ProcLookup` 接口（`OwnerUID` / `PackageName`）+ `SetProcLookup`；带短 TTL 缓存（命中 10s、未命中 2s，上限 4096 条，超限整表清空），避免 UDP 高频包与同站点多连接每次都跨 JNI。
- Android 壳 `AppProcLookup.kt`：`Build.VERSION.SDK_INT >= Q (29)` 才调用系统 API；任何异常返回 `-1` / 空串，内核降级为“无进程信息”，规则不命中但不影响其余分流；包名按 uid 在进程内缓存。
- `SiphonVpnService`：`bridgeInit()` 统一 `Bridge.init + Bridge.setProcLookup(procLookup)`（4 处 init 调用点全部替换）；`onDestroy` 里 `Bridge.setProcLookup(null)` 撤销。

未验证：真机上 `getConnectionOwnerUid` 对 VPN 虚拟地址（198.18.0.1）的命中率与 JNI 调用耗时（本机无真机/模拟器）。若命中率低可回退为 `VpnService` 侧按端口/uid 记录，或改用 `trafficStats` 方案。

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
- 未验证：吞吐/PSS/耗电对比基准（需要真机 `dumpsys meminfo` / `iperf3` 实测，本环境无设备）。

## M4.3 FakeIP 持久化与控制面收敛

- 控制面（已实现）：`core.Options` 新增 `DisableAPI`；`bridge.Start` 置 `DisableAPI=true` 且不再硬编码 `127.0.0.1:9090`，Android 端不再监听任何 HTTP 控制面端口（`api.Server` 对象保留以复用热重载/TUN 控制钩子）。`ConfigAuditWith(..., apiEnabled)` 在禁用时不再对 `external-controller` 做开放面告警，改为提示“已配置但不会监听”。Kotlin 默认配置模板同步去掉 `external-controller` 行。
- FakeIP 持久化（评估后不做）：当前 `fakePool` 在每次内核启动时从 `198.19.0.1` 重新分配，重连后同一域名可能换 FakeIP。但：(1) VPN 重连/换网本来就会打断应用已有连接，应用会重新 DNS 查询；(2) 假 IP 只在本次运行期内被 TUN 反查为域名，跨会话沿用旧映射反而可能把已过期域名留给新连接；(3) 内核的 FakeIP TTL 为 30 分钟，磁盘持久化需要额外处理文件锁、版本与并发清理。收益有限，先保留内存态。

## M4.4 wintun 间接依赖（已核实，无需改动）

- `go mod why -m golang.zx2c4.com/wintun`：`bridge → internal/outbound → golang.zx2c4.com/wireguard/device → golang.zx2c4.com/wireguard/tun → golang.zx2c4.com/wintun`。
- `GOOS=android GOARCH=arm64 go list -deps .` 结果不含 `golang.zx2c4.com/wintun`（仅 Windows 文件 `tun_windows.go` 引用），Android 产物无该代码。
- 无法在不 fork/替换 `golang.zx2c4.com/wireguard` 模块的情况下把它从 `go.mod/go.sum` 模块图中移除（Go 1.17+ 要求主模块记录所有平台的可导入包提供者）；当前代价仅为两个模块各 2 行 `go.sum` 哈希，保留即可。