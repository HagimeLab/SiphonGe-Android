//go:build android

// Package bridge 是 gomobile bind 的入口，只暴露 Kotlin 需要的最小面。
//
// 所有方法均遵循 gomobile 类型约束（基本类型 / error / 简单回调接口），
// 边界整型统一使用 int32（对应 Java/Kotlin Int，与 Android VpnService.protect/detachFd 一致），
// 结构化列表（节点组、流量、日志）统一以 JSON 字符串返回。
package bridge

import (
	"bufio"
	"context"
	"crypto/rand"
	"crypto/tls"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"net/netip"
	"net/url"
	"os"
	"path/filepath"
	"runtime"
	"runtime/debug"
	"strings"
	"sync"
	"time"

	"github.com/HagimeLab/SiphonGe/internal/core"
	"github.com/HagimeLab/SiphonGe/internal/logbuf"
	"github.com/HagimeLab/SiphonGe/internal/netx"
	"github.com/HagimeLab/SiphonGe/internal/outbound"
	"github.com/HagimeLab/SiphonGe/internal/sub"
	"github.com/HagimeLab/SiphonGe/internal/tun"
)

// Android 上 Go 运行时默认使用 MADV_FREE 归还堆内存（只有 GOOS=linux 才默认
// MADV_DONTNEED）：FreeOSMemory 后统计里 HeapReleased 很大，但页仍留在进程
// RSS/PSS 里。Go 的 os.Setenv 和 Application 里的 libc setenv 都赶不上
// goenvs() 在进程启动时对 envp 的快照，所以构建时用
// -ldflags="-X=runtime.godebugDefault=madvdontneed=1" 注入编译期默认值。

// randomSecret 给控制面生成一次性口令。UI 走桥接方法，不需要 REST。
func randomSecret() string {
	b := make([]byte, 16)
	if _, err := rand.Read(b); err != nil {
		return ""
	}
	return hex.EncodeToString(b)
}

// Protector 由 Kotlin 侧实现，内部转 VpnService.protect(fd)。
type Protector interface {
	Protect(fd int32) bool
}

var (
	mu      sync.Mutex
	inst    *core.Instance
	protect Protector
	dnsAddr string
	lastErr string
	// runCfgPath 是当前运行内核实际加载的配置文件绝对路径。
	// ImportConfig 只有在写入路径与它一致时才允许热重载——校验/探测用的临时文件
	// （cacheDir/sub_probe_*.yaml）绝不能把正在运行的配置顶掉。
	runCfgPath string

	rtTuned sync.Once
	rtMemMB int64 // tuneRuntime 定下的 GOMEMLIMIT（MB），仅用于日志
)

// samePath 判断两个路径是否指向同一个文件（尽量做绝对化 + 符号链接解析）。
func samePath(a, b string) bool {
	if a == "" || b == "" {
		return false
	}
	abs := func(p string) string {
		if q, err := filepath.Abs(p); err == nil {
			p = q
		}
		if r, err := filepath.EvalSymlinks(p); err == nil {
			p = r
		}
		return filepath.Clean(p)
	}
	return abs(a) == abs(b)
}

// tuneRuntime 一次性设置 Go 运行时的内存策略（移动端内存优先）。
//
//   - GOGC=50：默认 100 时堆可以涨到存活集的 2 倍；代理进程里还有
//     gVisor 每连接接收缓冲、UDP NAT 会话缓冲这类"按需吃内存"的对象，
//     压到 1.5 倍能把峰值压下来，代价只是 GC 稍微勤一点（并发 GC，停顿亚毫秒级）。
//   - GOMEMLIMIT：按设备物理内存给一个软上限（/proc/meminfo 的 MemTotal/64，
//     夹在 64–192MB）。堆逼近这个数时运行时会提前回收，而不是等系统低内存杀进程。
//
// 只在首次 Start 时做：SetGCPercent 是全局设置，重复调用没意义。
func tuneRuntime() {
	rtTuned.Do(func() {
		debug.SetGCPercent(50)
		limit := int64(128 << 20)
		if data, err := os.ReadFile("/proc/meminfo"); err == nil {
			// 第一行形如 "MemTotal:       16169604 kB"
			line := string(data)
			if i := strings.IndexByte(line, '\n'); i > 0 {
				line = line[:i]
			}
			var kb int64
			if _, err := fmt.Sscanf(line, "MemTotal: %d kB", &kb); err == nil && kb > 0 {
				limit = kb * 1024 / 64
			}
		}
		if limit < 64<<20 {
			limit = 64 << 20
		}
		if limit > 192<<20 {
			limit = 192 << 20
		}
		debug.SetMemoryLimit(limit)
		rtMemMB = limit >> 20
	})
}

// buildVersion 由 build/build-bridge.{sh,ps1} 通过
// -ldflags "-X=github.com/HagimeLab/SiphonGe/bridge.buildVersion=<version>-core" 注入；
// 裸跑 go test/build 时保留 dev 兜底值。
var buildVersion = "dev"

// Version 供 UI 显示桥接层版本。
func Version() string { return buildVersion }

// Init 注册 fd 保护回调与上游 DNS。可重复调用（换网后 DNS 会变）。
func Init(p Protector, dnsUpstream string) {
	mu.Lock()
	defer mu.Unlock()
	protect = p
	// dnsUpstream 可能是逗号分隔的多个上游（给 netx 多解析器并发用），
	// 但内核 Options.DefaultDNS 只接受单个地址：喂给它整串会拼出
	// "udp://a,b,c" 这种非法上游，导致 VPN 的 DNS 引擎整体失效、打不开外网。
	dnsAddr = ""
	if p != nil {
		netx.SetProtect(func(fd int) bool { return p.Protect(int32(fd)) })
	}
	if dnsUpstream != "" {
		netx.SetDNSServer(dnsUpstream)
		first := dnsUpstream
		if i := strings.IndexAny(first, ",; "); i >= 0 {
			first = first[:i]
		}
		first = strings.TrimSpace(first)
		if first != "" {
			if ip := net.ParseIP(first); ip != nil && strings.Contains(first, ":") && !strings.HasPrefix(first, "[") {
				first = "[" + first + "]:53"
			}
			dnsAddr = first
		}
	}
	// 底层网络切换（Wi-Fi ↔ 热点/蜂窝）后，旧网络解析出来的节点 IP 可能已经
	// 不可达，继续用缓存会让整组节点在几十秒内持续超时，这里必须整体作废。
	netx.ClearResolveCache()
	lastErr = ""
}

// AttachFD 把一个已经 detach 的 TUN fd 交给内核。
func AttachFD(fd int32) error {
	mu.Lock()
	defer mu.Unlock()
	if err := tun.AttachFD(int(fd)); err != nil {
		lastErr = err.Error()
		return err
	}
	lastErr = ""
	return nil
}

// Start 启动内核并接管传入的 TUN fd。cfgPath 指向应用私有目录里的 config.yaml。
func Start(cfgPath string, fd int32) error {
	mu.Lock()
	defer mu.Unlock()

	if cfgPath == "" {
		err := errors.New("配置文件路径为空")
		lastErr = err.Error()
		return err
	}
	if fd < 0 {
		err := errors.New("TUN fd 非法")
		lastErr = err.Error()
		return err
	}

	if inst != nil {
		_ = inst.Close()
		inst = nil
		runCfgPath = ""
	}

	// 首次启动时设定 Go 运行时的内存策略（GOGC / 软内存上限）。
	tuneRuntime()

	opts := core.DefaultOptions(cfgPath)
	opts.TunEnable = true
	opts.TunIPv6 = true // 接管 IPv6，避免双栈网络下 v6 绕过隧道
	opts.TunFD = int(fd)
	opts.APIAddr = "127.0.0.1:9090"
	// 配置里没写 dns: 段时，内核至少要有一条能用的直连上游；
	// 这里把平台给的系统 DNS（Wi-Fi/蜂窝的实际解析服务器）注入进去。
	opts.DefaultDNS = dnsAddr
	// Android 上 loopback 不按应用隔离：控制面必须带随机 secret，
	// 否则同机任意应用都能改配置、切节点、读日志。
	opts.Secret = randomSecret()

	started, err := core.Start(context.Background(), opts)
	if err != nil {
		lastErr = err.Error()
		runCfgPath = ""
		return err
	}
	inst = started
	if p, aerr := filepath.Abs(cfgPath); aerr == nil {
		runCfgPath = filepath.Clean(p)
	} else {
		runCfgPath = filepath.Clean(cfgPath)
	}
	lastErr = ""
	// core.Start 已经把 log 接到 logbuf 了，这行会出现在 App 的「日志」页里，便于确认策略生效。
	log.Printf("[内存] Go 运行时策略：GOGC=50，软上限=%dMB", rtMemMB)
	return nil
}

// ReplaceFD 换网后替换数据面 fd，同时断开旧网络上的在途连接并重置持久出站。
func ReplaceFD(fd int32) error {
	mu.Lock()
	cur := inst
	mu.Unlock()
	if cur == nil {
		err := errors.New("内核未运行")
		setLastErr(err.Error())
		return err
	}
	if err := cur.ReplaceFD(int(fd), true); err != nil {
		setLastErr(err.Error())
		return err
	}
	setLastErr("")
	return nil
}

// ResetNetwork 清连接并重绑数据面（同网卡换网时用）。
func ResetNetwork() error {
	mu.Lock()
	cur := inst
	mu.Unlock()
	if cur == nil {
		err := errors.New("内核未运行")
		setLastErr(err.Error())
		return err
	}
	netx.ClearResolveCache() // 换了底层网络，节点域名解析结果全部作废
	cur.ResetNetwork()
	setLastErr("")
	return nil
}

// Stop 优雅关闭内核并释放所有端口与 TUN 设备。
func Stop() {
	mu.Lock()
	cur := inst
	inst = nil
	runCfgPath = ""
	mu.Unlock()
	if cur != nil {
		_ = cur.Close()
	}
	netx.ClearResolveCache()
	// 内核对象虽然都释放了，但 Go 运行时只会让后台 scavenger 慢慢把空闲页还回去，
	// 实测断开后 Native Heap 还挂着 50MB 上下。这里隔半秒主动 GC + 归还（等残余
	// 协程收尾）；期间如果用户又点了连接，就不插手新实例的堆。
	go func() {
		time.Sleep(500 * time.Millisecond)
		mu.Lock()
		running := inst != nil
		mu.Unlock()
		if !running {
			debug.FreeOSMemory()
			var ms runtime.MemStats
			runtime.ReadMemStats(&ms)
			log.Printf("[内存] 内核已停止并归还空闲页：堆存活 %dMB，运行时保留 %dMB（其中已归还 OS %dMB），协程 %d",
				ms.HeapAlloc>>20, ms.Sys>>20, ms.HeapReleased>>20, runtime.NumGoroutine())
		}
	}()
}

// IsRunning 返回内核是否处于运行态。
func IsRunning() bool {
	mu.Lock()
	defer mu.Unlock()
	return inst != nil
}

// LastError 最近一次失败原因，UI 展示用。
func LastError() string {
	mu.Lock()
	defer mu.Unlock()
	return lastErr
}

// UpstreamDNS 回显当前上游 DNS，便于排查。
func UpstreamDNS() string {
	mu.Lock()
	defer mu.Unlock()
	return dnsAddr
}

func setLastErr(s string) {
	mu.Lock()
	lastErr = s
	mu.Unlock()
}

// ReloadConfig 从磁盘重新读取当前配置文件并热切换路由、DNS 与 TUN 嗅探设置。
func ReloadConfig() error {
	mu.Lock()
	cur := inst
	mu.Unlock()
	if cur == nil {
		return errors.New("内核未运行")
	}
	if err := cur.Reload("", true); err != nil {
		setLastErr(err.Error())
		return err
	}
	netx.ClearResolveCache()
	setLastErr("")
	return nil
}

// ImportConfig 导入配置或订阅（支持 http/https 订阅链接、Clash YAML、分享链接或 Base64 订阅文本），
// 校验通过后原子写入 outPath；只有当 outPath 正是当前运行内核加载的配置文件时才热重载。
// 探测/校验用的临时文件（如 cacheDir/sub_probe_*.yaml）只落盘、不触碰运行中的内核。
func ImportConfig(raw string, outPath string) error {
	text := strings.TrimSpace(raw)
	if text == "" {
		return errors.New("配置或订阅内容为空")
	}
	if outPath == "" {
		return errors.New("目标路径为空")
	}

	var data []byte
	if sub.IsRemote(text) {
		ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
		defer cancel()
		// 使用 netx.Dialer：即使 VPN 已开启，拉取订阅也会自动 protect 绕过 TUN。
		dialer := netx.Dialer(15 * time.Second)
		client := &http.Client{
			Timeout: 30 * time.Second,
			Transport: &http.Transport{
				DialContext: dialer.DialContext,
			},
		}
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, text, nil)
		if err != nil {
			return fmt.Errorf("订阅地址非法: %w", err)
		}
		req.Header.Set("User-Agent", "clash-verge/v2.0 pv-kernel")
		req.Header.Set("Accept", "*/*")
		resp, err := client.Do(req)
		if err != nil {
			return fmt.Errorf("拉取订阅失败: %w", err)
		}
		defer resp.Body.Close()
		if resp.StatusCode != http.StatusOK {
			return fmt.Errorf("拉取订阅失败: HTTP %d", resp.StatusCode)
		}
		b, err := io.ReadAll(io.LimitReader(resp.Body, 32<<20))
		if err != nil {
			return fmt.Errorf("读取订阅响应失败: %w", err)
		}
		data = b
	} else {
		data = []byte(text)
	}

	if _, err := sub.ParseBytes(data, outPath); err != nil {
		return fmt.Errorf("配置校验失败: %w", err)
	}

	if err := os.MkdirAll(filepath.Dir(outPath), 0o755); err != nil {
		return err
	}
	tmp := outPath + ".tmp"
	if err := os.WriteFile(tmp, data, 0o600); err != nil {
		return err
	}
	if err := os.Rename(tmp, outPath); err != nil {
		_ = os.Remove(tmp)
		return err
	}

	mu.Lock()
	cur := inst
	runningPath := runCfgPath
	mu.Unlock()
	if cur != nil && samePath(runningPath, outPath) {
		if err := cur.Reload(outPath, true); err != nil {
			return fmt.Errorf("配置已保存，但热重载失败: %w", err)
		}
	} else if cur != nil {
		log.Printf("[配置] 已写入 %s（非运行配置，跳过热重载）", filepath.Base(outPath))
	}
	return nil
}

// ConfigSummary 离线或在线校验配置并返回节点/规则统计 JSON：
// {"proxies":N,"groups":N,"rules":N,"warnings":[...]}。
func ConfigSummary(cfgPath string) string {
	cfg, err := sub.Load(context.Background(), cfgPath)
	if err != nil {
		b, _ := json.Marshal(map[string]any{"error": err.Error()})
		return string(b)
	}
	fakeIP := cfg.DNSOpts.FakeIPRange
	if fakeIP == "" {
		fakeIP = "198.19.0.0/16"
	}
	b, _ := json.Marshal(map[string]any{
		"proxies":  cfg.Stats.Proxies,
		"groups":   cfg.Stats.Groups,
		"rules":    cfg.Stats.Rules,
		"warnings": cfg.Stats.Warnings,
		"fakeIp":   fakeIP,
	})
	return string(b)
}

// TunPackages 返回配置里 tun.include-package / exclude-package（Android 分应用代理）：
// {"include":[...],"exclude":[...]}。解析失败返回空列表而不是报错，避免拖垮 VPN 建立。
func TunPackages(cfgPath string) string {
	res := map[string][]string{"include": {}, "exclude": {}}
	cfg, err := sub.Load(context.Background(), cfgPath)
	if err == nil && cfg != nil {
		if cfg.TunIncludePackages != nil {
			res["include"] = cfg.TunIncludePackages
		}
		if cfg.TunExcludePackages != nil {
			res["exclude"] = cfg.TunExcludePackages
		}
	}
	b, _ := json.Marshal(res)
	return string(b)
}

type proxyMemberDTO struct {
	Name  string `json:"name"`
	Type  string `json:"type"`
	Delay int64  `json:"delay"`
	OK    bool   `json:"ok"`
}

type proxyGroupDTO struct {
	Name    string           `json:"name"`
	Type    string           `json:"type"`
	Now     string           `json:"now"`
	Members []proxyMemberDTO `json:"members"`
}

// ProxiesJSON 返回当前策略组与成员节点的 JSON 数组。
func ProxiesJSON() string {
	mu.Lock()
	cur := inst
	mu.Unlock()
	if cur == nil || cur.Router() == nil {
		return "[]"
	}
	r := cur.Router()
	nodes := r.Nodes()
	order := r.Order()
	groups := make([]proxyGroupDTO, 0)
	for _, name := range order {
		g, ok := r.Group(name)
		if !ok || g == nil {
			continue
		}
		dto := proxyGroupDTO{
			Name:    g.Name,
			Type:    g.Type,
			Now:     g.Pick(),
			Members: make([]proxyMemberDTO, 0, len(g.Members)),
		}
		for _, m := range g.Members {
			kind := "unknown"
			if ob, exists := nodes[m]; exists && ob != nil {
				kind = ob.Kind()
			} else if mg, isGrp := r.Group(m); isGrp && mg != nil {
				kind = mg.Type
			}
			var delayMs int64
			var delayOK bool
			if d, ok, _, known := r.NodeStat(m); known && ok {
				delayMs = d.Milliseconds()
				if delayMs <= 0 {
					delayMs = 1
				}
				delayOK = true
			}
			dto.Members = append(dto.Members, proxyMemberDTO{
				Name:  m,
				Type:  kind,
				Delay: delayMs,
				OK:    delayOK,
			})
		}
		groups = append(groups, dto)
	}
	b, err := json.Marshal(groups)
	if err != nil {
		return "[]"
	}
	return string(b)
}

// SelectProxy 在指定策略组中切换当前选中节点（运行期热生效）。
func SelectProxy(group string, member string) error {
	mu.Lock()
	cur := inst
	mu.Unlock()
	if cur == nil || cur.Router() == nil {
		return errors.New("内核未运行")
	}
	if !cur.Router().SelectGroup(group, member) {
		return fmt.Errorf("切换失败：分组 %q 或节点 %q 不存在", group, member)
	}
	return nil
}

// Mode 返回当前路由模式：rule | global | direct。
func Mode() string {
	mu.Lock()
	cur := inst
	mu.Unlock()
	if cur == nil {
		return "rule"
	}
	return cur.Mode()
}

// SetMode 运行期切换路由模式，不重启隧道。
func SetMode(mode string) error {
	mu.Lock()
	cur := inst
	mu.Unlock()
	if cur == nil {
		return errors.New("内核未运行")
	}
	switch mode {
	case "rule", "global", "direct":
	default:
		return fmt.Errorf("未知路由模式 %q", mode)
	}
	return cur.SetMode(mode)
}

// ---- 手动测速的取消 / 与健康检查错峰 ----

var (
	speedMu      sync.Mutex
	speedSeq     uint64
	speedCancels = make(map[uint64]context.CancelFunc)
)

func registerSpeedCancel(cancel context.CancelFunc) uint64 {
	speedMu.Lock()
	speedSeq++
	id := speedSeq
	speedCancels[id] = cancel
	speedMu.Unlock()
	return id
}

func unregisterSpeedCancel(id uint64) {
	speedMu.Lock()
	delete(speedCancels, id)
	speedMu.Unlock()
}

// BeginSpeedTest 由 UI 在一轮手动测速开始时调用：暂停周期健康检查，
// 避免 16 路并发探测和测速抢手机上行（会把正常节点也挤成超时）。
func BeginSpeedTest() {
	mu.Lock()
	cur := inst
	mu.Unlock()
	if cur != nil && cur.Router() != nil {
		cur.Router().PauseHealth()
	}
}

// EndSpeedTest 与 BeginSpeedTest 成对调用，恢复健康检查。
func EndSpeedTest() {
	mu.Lock()
	cur := inst
	mu.Unlock()
	if cur != nil && cur.Router() != nil {
		cur.Router().ResumeHealth()
	}
}

// CancelSpeedTest 取消所有在飞的手动测速拨号（UI 点取消时调用）。
// 注意：gomobile 的阻塞调用没法从 Kotlin 侧强行打断，只能由 Go 侧取消 ctx。
func CancelSpeedTest() {
	speedMu.Lock()
	cs := make([]context.CancelFunc, 0, len(speedCancels))
	for _, c := range speedCancels {
		cs = append(cs, c)
	}
	speedCancels = make(map[uint64]context.CancelFunc)
	speedMu.Unlock()
	for _, c := range cs {
		c()
	}
}

// delayTarget 是解析后的测速目标。
type delayTarget struct {
	rawURL     string
	hostPort   string
	hostHeader string
	path       string
	hostName   string
	useTLS     bool
}

func parseDelayTarget(targetURL string) (delayTarget, bool) {
	u, err := url.Parse(targetURL)
	if err != nil || u.Hostname() == "" {
		return delayTarget{}, false
	}
	port := u.Port()
	if port == "" {
		if u.Scheme == "https" {
			port = "443"
		} else {
			port = "80"
		}
	}
	path := u.RequestURI()
	if path == "" {
		path = "/generate_204"
	}
	hostPort := net.JoinHostPort(u.Hostname(), port)
	hostHeader := u.Hostname()
	if (u.Scheme == "https" && port != "443") || (u.Scheme != "https" && port != "80") {
		hostHeader = hostPort
	}
	return delayTarget{
		rawURL:     targetURL,
		hostPort:   hostPort,
		hostHeader: hostHeader,
		path:       path,
		hostName:   u.Hostname(),
		useTLS:     strings.EqualFold(u.Scheme, "https"),
	}, true
}

// delayTargetFailed 表示节点本身已连上，但测速目标请求失败（读超时/重置/状态码异常）。
// 与 -1（节点拨号/TLS 失败）区分开：只有这一种情况才值得换下一个测速目标重试，
// 节点根本连不上时再换目标只是白白多吃一份超时。
const delayTargetFailed int64 = -5

// measureDelay 通过出站发一次最小 HTTP 请求并返回耗时（毫秒，失败 -1）。
//
//   - 整个探测共用一个 deadline：Dial 用剩下的预算，不再 Dial 完又新开一个 timeout（最坏翻倍）；
//   - 标记 outbound.WithProbe：VLESS / Hysteria2 探测不再重试 + 退避；
//   - 注册到 CancelSpeedTest，UI 取消时能立刻中断在飞的拨号/读取。
func measureDelay(ob outbound.Outbound, t delayTarget, timeout time.Duration) int64 {
	return measureDelayNamed(ob, "", t, timeout)
}

// errProbeDialStage 标记“经由节点拨到目标”这一步失败，用来区分节点/传输失败(-1)
// 和节点已连通但目标请求失败(-5)，后者才值得切换备用测速目标。
var errProbeDialStage = errors.New("probe dial stage")

// precheckServerTCP 在完整握手前先做一次 1s 的廉价 TCP 可达性检查，对齐 v2rayNG
// SpeedtestManager.socketConnectTime：死节点在 1s 内直接判负，不再把 3.5s 预算
// 全耗在 TLS/重试上。UDP 承载的协议（hysteria2 / tuic / wireguard）跳过。
func precheckServerTCP(ob outbound.Outbound, timeout time.Duration) error {
	switch strings.ToLower(ob.Kind()) {
	case "hysteria2", "tuic", "wireguard":
		return nil
	}
	ap, ok := ob.(interface{ ServerAddr() string })
	if !ok {
		return nil
	}
	hostPort := strings.TrimSpace(ap.ServerAddr())
	host, port, err := net.SplitHostPort(hostPort)
	if err != nil || host == "" || port == "" {
		return nil
	}

	ctx, cancel := context.WithTimeout(context.Background(), timeout)
	defer cancel()
	dialer := netx.Dialer(timeout)

	var addrs []netip.Addr
	if net.ParseIP(host) != nil {
		if ip, perr := netip.ParseAddr(host); perr == nil {
			addrs = []netip.Addr{ip}
		}
	} else {
		addrs, err = netx.ResolveCached(ctx, host)
		if err != nil || len(addrs) == 0 {
			// DNS 钩子偶发失败时退回系统解析器，避免把可用的节点误判为死节点
			c, derr := dialer.DialContext(ctx, "tcp", hostPort)
			if derr == nil {
				_ = c.Close()
				return nil
			}
			if err != nil {
				return fmt.Errorf("预检解析 %s 失败: %w", host, err)
			}
			return derr
		}
	}

	var lastErr error
	for _, ip := range addrs {
		if ctx.Err() != nil {
			break
		}
		target := net.JoinHostPort(ip.Unmap().String(), port)
		c, derr := dialer.DialContext(ctx, "tcp", target)
		if derr == nil {
			_ = c.Close()
			return nil
		}
		lastErr = derr
	}
	if lastErr == nil {
		lastErr = ctx.Err()
	}
	if lastErr == nil {
		lastErr = errors.New("无可用地址")
	}
	return lastErr
}

func measureDelayNamed(ob outbound.Outbound, label string, t delayTarget, timeout time.Duration) int64 {
	logTag := label
	if logTag == "" {
		logTag = ob.Tag()
	}
	// 测速前预解析节点域名：节点域名多为短 TTL 动态 DNS，首次查询在移动网络
	// 上常要几百毫秒，算进延迟会让数值明显高于 v2rayNG/Clash；放在计时之外，
	// 缓存命中后真正拨号即可复现真实握手+首包延迟。
	if ap, ok := ob.(interface{ ServerAddr() string }); ok {
		if host, _, err := net.SplitHostPort(ap.ServerAddr()); err == nil && net.ParseIP(host) == nil {
			wctx, wcancel := context.WithTimeout(context.Background(), 1500*time.Millisecond)
			_, werr := netx.ResolveCached(wctx, host)
			wcancel()
			if werr != nil {
				log.Printf("[测速] %s DNS 预解析 %s 失败: %v", logTag, host, werr)
			}
		}
	}
	// 1s TCP 预检不计入延迟数值，只用来让死节点快速失败（与 v2rayNG 一致）。
	t0 := time.Now()
	if err := precheckServerTCP(ob, time.Second); err != nil {
		log.Printf("[测速] %s TCP 预检失败(%s): %v", logTag, time.Since(t0).Round(time.Millisecond), err)
		return -1
	}

	deadline := time.Now().Add(timeout)
	baseCtx, cancel := context.WithCancel(context.Background())
	defer cancel()
	id := registerSpeedCancel(cancel)
	defer unregisterSpeedCancel(id)
	ctx, cancel2 := context.WithDeadline(baseCtx, deadline)
	defer cancel2()

	// 与 v2rayNG measureInstDelay 对齐：在同一条 HTTP keep-alive 连接上请求 2 次并取最小值。
	// 第一次包含节点建连 + 外层 TLS + VLESS + 目标建连 + 目标 TLS（冷启动）；
	// 第二次复用同一条连接，只剩 RTT。此前只做一次 Connection: close 冷请求，
	// 数值天然比 v2rayNG 高 2~4 个 RTT，不能直接对比。
	tr := &http.Transport{
		TLSHandshakeTimeout: 4 * time.Second,
		DisableKeepAlives:   false,
		DialContext: func(dctx context.Context, network, addr string) (net.Conn, error) {
			c, err := ob.Dial(outbound.WithProbe(dctx), network, addr)
			if err != nil {
				return nil, fmt.Errorf("%w: %v", errProbeDialStage, err)
			}
			return c, nil
		},
	}
	client := &http.Client{Transport: tr}
	defer tr.CloseIdleConnections()

	targetURL := t.rawURL
	if targetURL == "" {
		scheme := "http"
		if t.useTLS {
			scheme = "https"
		}
		targetURL = scheme + "://" + t.hostHeader + t.path
	}

	var best int64 = -1
	var firstMs, secondMs int64
	var lastErr error
	dialFailed := false
	targetFailed := false
	for attempt := 0; attempt < 2; attempt++ {
		if ctx.Err() != nil {
			break
		}
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, targetURL, nil)
		if err != nil {
			return -2
		}
		req.Header.Set("User-Agent", "SiphonGe-Delay")
		start := time.Now()
		resp, err := client.Do(req)
		if err != nil {
			lastErr = err
			// 超时/取消由 ctx 引起，不再用第二个请求重复吃满预算
			if errors.Is(err, errProbeDialStage) {
				dialFailed = true
			} else {
				targetFailed = true
			}
			log.Printf("[测速] %s 第 %d 次请求失败(%s): %v", logTag, attempt+1,
				time.Since(start).Round(time.Millisecond), err)
			if ctx.Err() != nil {
				break
			}
			continue
		}
		if resp.StatusCode < 200 || resp.StatusCode >= 400 {
			_ = resp.Body.Close()
			targetFailed = true
			lastErr = fmt.Errorf("状态异常 %d", resp.StatusCode)
			log.Printf("[测速] %s 第 %d 次状态异常(%s): %d", logTag, attempt+1,
				time.Since(start).Round(time.Millisecond), resp.StatusCode)
			continue
		}
		_, rerr := io.Copy(io.Discard, resp.Body)
		cerr := resp.Body.Close()
		if rerr != nil {
			lastErr = rerr
			targetFailed = true
			log.Printf("[测速] %s 第 %d 次读取失败(%s): %v", logTag, attempt+1,
				time.Since(start).Round(time.Millisecond), rerr)
			continue
		}
		if cerr != nil {
			lastErr = cerr
			targetFailed = true
			continue
		}
		ms := time.Since(start).Milliseconds()
		if ms <= 0 {
			ms = 1
		}
		if attempt == 0 {
			firstMs = ms
		} else {
			secondMs = ms
		}
		if best < 0 || ms < best {
			best = ms
		}
	}
	if best <= 0 {
		if targetFailed && !dialFailed {
			return delayTargetFailed
		}
		if lastErr != nil {
			log.Printf("[测速] %s 失败: %v", logTag, lastErr)
		}
		return -1
	}
	if secondMs > 0 {
		log.Printf("[测速] %s 成功 %dms（冷 %dms / 热 %dms）", logTag, best, firstMs, secondMs)
	} else {
		log.Printf("[测速] %s 成功 %dms", logTag, best)
	}
	return best
}

// TestGroupDelay 并发测速指定分组内的节点，返回 JSON map {节点名: 延迟ms(-1表示失败)}。
func TestGroupDelay(group string, targetURL string, timeoutMs int32) string {
	mu.Lock()
	cur := inst
	mu.Unlock()
	if cur == nil || cur.Router() == nil {
		return "{}"
	}
	r := cur.Router()
	g, ok := r.Group(group)
	if !ok || g == nil {
		return "{}"
	}
	if targetURL == "" {
		targetURL = "https://cp.cloudflare.com/generate_204"
	}
	if timeoutMs <= 0 {
		timeoutMs = 5000
	}
	tgt, ok := parseDelayTarget(targetURL)
	if !ok {
		return "{}"
	}
	timeout := time.Duration(timeoutMs) * time.Millisecond

	results := make(map[string]int64, len(g.Members))
	var rmu sync.Mutex
	var wg sync.WaitGroup
	sem := make(chan struct{}, 12)

	for _, member := range g.Members {
		if member == "DIRECT" || member == "REJECT" {
			continue
		}
		lease := r.ResolveLease(member)
		if lease == nil || lease.OB == nil {
			continue
		}
		wg.Add(1)
		go func(name string, ls *outbound.Lease, ob outbound.Outbound) {
			defer wg.Done()
			defer ls.Release()
			sem <- struct{}{}
			defer func() { <-sem }()

			ms := measureDelayNamed(ob, name, tgt, timeout)
			if ms <= 0 {
				ms = -1
			}
			rmu.Lock()
			results[name] = ms
			rmu.Unlock()
		}(member, lease, lease.OB)
	}
	wg.Wait()

	b, err := json.Marshal(results)
	if err != nil {
		return "{}"
	}
	return string(b)
}

// TestNodeDelay 只测一个成员的 TCP 握手加首字节延迟，单位毫秒。
// 供 UI 逐个节点刷新结果：每测完一个就能立刻显示。
// 返回值：>0 延迟；-1 连接或响应失败；-2 参数/成员非法；-3 内核未运行；-4 DIRECT/REJECT 跳过。
func TestNodeDelay(group string, member string, targetURL string, timeoutMs int32) int64 {
	mu.Lock()
	cur := inst
	mu.Unlock()
	if cur == nil || cur.Router() == nil {
		return -3
	}
	r := cur.Router()
	g, ok := r.Group(group)
	if !ok || g == nil {
		return -2
	}
	found := false
	for _, m := range g.Members {
		if m == member {
			found = true
			break
		}
	}
	if !found {
		return -2
	}
	if member == "DIRECT" || member == "REJECT" {
		return -4
	}
	if targetURL == "" {
		targetURL = "https://cp.cloudflare.com/generate_204"
	}
	if timeoutMs <= 0 {
		timeoutMs = 5000
	}
	tgt, ok := parseDelayTarget(targetURL)
	if !ok {
		return -2
	}
	timeout := time.Duration(timeoutMs) * time.Millisecond

	lease := r.ResolveLease(member)
	if lease == nil || lease.OB == nil {
		return -1
	}
	defer lease.Release()

	ms := measureDelayNamed(lease.OB, member, tgt, timeout)
	if ms <= 0 {
		// 保留 -5（目标级失败），让 Kotlin 侧知道可以换备用测速目标重试
		if ms == delayTargetFailed {
			return delayTargetFailed
		}
		return -1
	}
	return ms
}

// TrafficJSON 返回实时流量与活跃连接数 JSON：{"up":0,"down":0,"active":0}。
// EgressJSON 用指定分组的出口查一次真实出口 IP，并带上这个 IP 的属性。
//
// 为什么必须在内核里做：VpnService 用 addDisallowedApplication 把 App 自己
// 排除在隧道之外，Kotlin 侧直接发请求永远走物理网卡，查到的是本机公网 IP，
// 而不是节点出口。
//
// 分两步：
//  1. 1.1.1.1/cdn-cgi/trace —— 固定 IP 的纯文本端点，不吃 DNS 污染，拿真实出口 IP；
//  2. ip-api.com 查这个 IP 的归属、ISP、是否机房、是否代理。
//
// 任一步失败都在返回值里带 error 字段，UI 按「未知」处理。
// FailoverGroup 上报分组「真实出口探测失败」：把当前成员标记为不可用并切到组内下一个
// 已知存活（其次未探测）的节点。返回新选中的成员名；没有可替换成员时返回空串。
func FailoverGroup(group string) string {
	mu.Lock()
	cur := inst
	mu.Unlock()
	if cur == nil || cur.Router() == nil || strings.TrimSpace(group) == "" {
		return ""
	}
	return cur.Router().Failover(group)
}

// ProbeHealth 用当前分组出口做一次轻量 HTTPS 204 探测，供壳层健康监控用。
// 不再复用 EgressJSON：出口画像查询依赖第三方 geo 服务（api.ip.sb），
// 用它做 15s 一次的存活判断既容易被限流又把“节点可用”绑死在第三方身上。
func ProbeHealth(group string, timeoutMs int32) bool {
	mu.Lock()
	cur := inst
	mu.Unlock()
	if cur == nil || cur.Router() == nil {
		return false
	}
	if timeoutMs <= 0 {
		timeoutMs = 6000
	}
	timeout := time.Duration(timeoutMs) * time.Millisecond
	ctx, cancel := context.WithTimeout(context.Background(), timeout)
	defer cancel()
	lease := cur.Router().ResolveLease(strings.TrimSpace(group))
	if lease == nil || lease.OB == nil {
		if lease != nil {
			lease.Release()
		}
		return false
	}
	defer lease.Release()
	_, err := egressGet(ctx, lease, "www.gstatic.com:443", "www.gstatic.com", "/generate_204", timeout, true)
	return err == nil
}

func EgressJSON(group string, timeoutMs int32) string {
	mu.Lock()
	cur := inst
	mu.Unlock()
	if cur == nil || cur.Router() == nil {
		return `{"error":"vpn-down"}`
	}
	if timeoutMs <= 0 {
		timeoutMs = 8000
	}
	budget := time.Duration(timeoutMs) * time.Millisecond
	deadline := time.Now().Add(budget)

	// 冷启动竞态：刚连上那几秒「♻️自动选择」还没跑完健康检查，当前出站停在
	// Members[0]（机场默认推的 0.1 倍节点，多半是死的）。以前只试两轮、首轮还
	// 占掉 60% 预算，一次拨号被死节点拖满 4~7 秒，第二轮还没等到健康检查把活
	// 节点提上来就又撞上同一个死节点 —— 于是首连必报「出口未响应」，用户手动
	// 点重试（此时选路早切好了）却立刻成功。
	// 现在把预算切成短回合（每回合最多 2.2s）反复重取租约：重取时会重新
	// ResolveLease，健康检查一换节点，下一回合立刻走新节点成功。
	const attemptCap = 2200 * time.Millisecond
	for attempt := 0; attempt < 6; attempt++ {
		if attempt > 0 {
			time.Sleep(250 * time.Millisecond)
		}
		remain := time.Until(deadline)
		if remain <= 0 {
			break
		}
		timeout := remain
		if timeout > attemptCap {
			timeout = attemptCap
		}
		lease := cur.Router().ResolveLease(group)
		if lease == nil || lease.OB == nil {
			continue
		}
		ctx, cancel := context.WithTimeout(context.Background(), timeout)
		out := lookupEgress(ctx, lease, timeout)
		cancel()
		lease.Release()
		if out == nil {
			continue
		}
		b, err := json.Marshal(out)
		if err != nil {
			return `{"error":"encode"}`
		}
		return string(b)
	}
	return `{"error":"lookup-failed"}`
}

// egressGet 走 lease 的出口发一个极简 HTTP/HTTPS GET，返回响应体。
func egressGet(ctx context.Context, lease *outbound.Lease, hostPort, hostHeader, path string, timeout time.Duration, useTLS bool) (string, error) {
	raw, err := lease.OB.Dial(ctx, "tcp", hostPort)
	if err != nil {
		return "", err
	}
	defer raw.Close()
	// ctx 取消时立刻关闭连接，避免阻塞在读响应上等死整个 deadline。
	stopCancel := context.AfterFunc(ctx, func() { _ = raw.Close() })
	defer stopCancel()
	// 整个请求共用一个 deadline（与调用方的 ctx 对齐），避免 Dial 之后又新开一段超时。
	if dl, ok := ctx.Deadline(); ok {
		_ = raw.SetDeadline(dl)
	} else {
		_ = raw.SetDeadline(time.Now().Add(timeout))
	}
	var conn net.Conn = raw
	if useTLS {
		tlsConn := tls.Client(raw, &tls.Config{
			ServerName: hostHeader,
			MinVersion: tls.VersionTLS12,
		})
		if err := tlsConn.HandshakeContext(ctx); err != nil {
			return "", err
		}
		conn = tlsConn
	}
	req := fmt.Sprintf(
		"GET %s HTTP/1.1\r\nHost: %s\r\nUser-Agent: SiphonGe-Egress\r\nAccept: */*\r\nConnection: close\r\n\r\n",
		path, hostHeader,
	)
	if _, err := conn.Write([]byte(req)); err != nil {
		return "", err
	}
	resp, err := http.ReadResponse(bufio.NewReader(conn), &http.Request{Method: http.MethodGet})
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	if resp.StatusCode < 200 || resp.StatusCode >= 400 {
		return "", fmt.Errorf("status %d", resp.StatusCode)
	}
	body, err := io.ReadAll(io.LimitReader(resp.Body, 64<<10))
	if err != nil {
		return "", err
	}
	return string(body), nil
}

// lookupEgress 让节点自己去问 api.ip.sb「我是谁」：返回体里的 ip 字段就是
// 节点看到的本请求源地址，也就是真正的出口 IP，顺带带回 ISP/组织/ASN。
//
// 走 HTTPS 443（与 v2rayNG 的 IP_API_URL 同源）：此前用的 ip-api.com 免费版只有
// 明文 80 端口，校园网/部分节点会劫持或丢弃 80，导致出口画像与健康探活误报。
// 不再先打 1.1.1.1/cdn-cgi/trace 拿 IP：不少节点会拒掉裸 IP 的 80 端口。
func lookupEgress(ctx context.Context, lease *outbound.Lease, timeout time.Duration) map[string]any {
	body, err := egressGet(ctx, lease, "api.ip.sb:443", "api.ip.sb", "/geoip", timeout, true)
	if err != nil {
		return nil
	}
	var m struct {
		IP           string `json:"ip"`
		Country      string `json:"country"`
		City         string `json:"city"`
		ISP          string `json:"isp"`
		Organization string `json:"organization"`
		ASN          any    `json:"asn"`
		ASNOrg       string `json:"asn_organization"`
	}
	if json.Unmarshal([]byte(body), &m) != nil || m.IP == "" {
		return nil
	}
	org := m.Organization
	if org == "" {
		org = m.ISP
	}
	asField := ""
	if m.ASN != nil {
		asField = fmt.Sprintf("AS%v %s", m.ASN, m.ASNOrg)
	} else if m.ASNOrg != "" {
		asField = m.ASNOrg
	}
	return map[string]any{
		"ip":      m.IP,
		"country": m.Country,
		"city":    m.City,
		"isp":     m.ISP,
		"org":     org,
		"as":      strings.TrimSpace(asField),
		// api.ip.sb 不提供 proxy/hosting 标记；EgressProbe 会用 org/asn 关键词补判机房
		"proxy":   false,
		"hosting": false,
	}
}

func TrafficJSON() string {
	mu.Lock()
	cur := inst
	mu.Unlock()
	if cur == nil {
		return `{"up":0,"down":0,"active":0}`
	}
	up, down, active := cur.Traffic()
	b, _ := json.Marshal(map[string]int64{
		"up":     up,
		"down":   down,
		"active": active,
	})
	return string(b)
}

// LogsJSON 返回最近 limit 条内核日志 JSON。
func LogsJSON(limit int32) string {
	if limit <= 0 {
		limit = 50
	}
	entries := logbuf.Default().Snapshot()
	if len(entries) > int(limit) {
		entries = entries[len(entries)-int(limit):]
	}
	b, err := json.Marshal(entries)
	if err != nil {
		return "[]"
	}
	return string(b)
}
