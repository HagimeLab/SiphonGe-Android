//go:build android

package bridge

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"github.com/HagimeLab/SiphonGe/internal/netx"
	"github.com/HagimeLab/SiphonGe/internal/outbound"
	"io"
	"log"
	"net"
	"net/http"
	"net/netip"
	"net/url"
	"strings"
	"sync"
	"time"
)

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
	mu.RLock()
	defer mu.RUnlock()
	cur := inst
	if cur != nil && cur.Router() != nil {
		cur.Router().PauseHealth()
	}
}

// EndSpeedTest 与 BeginSpeedTest 成对调用，恢复健康检查。
func EndSpeedTest() {
	mu.RLock()
	defer mu.RUnlock()
	cur := inst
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
	return measureDelayNamed(context.Background(), ob, "", t, timeout)
}

// errProbeDialStage 标记“经由节点拨到目标”这一步失败，用来区分节点/传输失败(-1)
// 和节点已连通但目标请求失败(-5)，后者才值得切换备用测速目标。
var errProbeDialStage = errors.New("probe dial stage")

// precheckServerTCP 在完整握手前先做一次 1s 的廉价 TCP 可达性检查，对齐 v2rayNG
// SpeedtestManager.socketConnectTime：死节点在 1s 内直接判负，不再把 3.5s 预算
// 全耗在 TLS/重试上。UDP 承载的协议（hysteria2 / tuic / wireguard）跳过。
func precheckServerTCP(parentCtx context.Context, ob outbound.Outbound, timeout time.Duration) error {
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

	ctx, cancel := context.WithTimeout(parentCtx, timeout)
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

func measureDelayNamed(parentCtx context.Context, ob outbound.Outbound, label string, t delayTarget, timeout time.Duration) int64 {
	logTag := label
	if logTag == "" {
		logTag = ob.Tag()
	}
	// 提前派生并注册取消函数，确保 DNS 预解析和 TCP 预检也能响应 CancelSpeedTest / Stop。
	baseCtx, cancel := context.WithCancel(parentCtx)
	defer cancel()
	id := registerSpeedCancel(cancel)
	defer unregisterSpeedCancel(id)
	if baseCtx.Err() != nil {
		return -1
	}
	// 测速前预解析节点域名：节点域名多为短 TTL 动态 DNS，首次查询在移动网络
	// 上常要几百毫秒，算进延迟会让数值明显高于 v2rayNG/Clash；放在计时之外，
	// 缓存命中后真正拨号即可复现真实握手+首包延迟。
	if ap, ok := ob.(interface{ ServerAddr() string }); ok {
		if host, _, err := net.SplitHostPort(ap.ServerAddr()); err == nil && net.ParseIP(host) == nil {
			wctx, wcancel := context.WithTimeout(baseCtx, 1500*time.Millisecond)
			_, werr := netx.ResolveCached(wctx, host)
			wcancel()
			if baseCtx.Err() != nil {
				return -1
			}
			if werr != nil {
				log.Printf("[测速] %s DNS 预解析 %s 失败: %v", logTag, host, werr)
			}
		}
	}
	// 1s TCP 预检不计入延迟数值，只用来让死节点快速失败（与 v2rayNG 一致）。
	t0 := time.Now()
	if err := precheckServerTCP(baseCtx, ob, time.Second); err != nil {
		if baseCtx.Err() == nil {
			log.Printf("[测速] %s TCP 预检失败(%s): %v", logTag, time.Since(t0).Round(time.Millisecond), err)
		}
		return -1
	}
	if baseCtx.Err() != nil {
		return -1
	}

	deadline := time.Now().Add(timeout)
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
	mu.RLock()
	defer mu.RUnlock()
	cur := inst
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
	baseCtx := lifeCtx

	results := make(map[string]int64, len(g.Members))
	var rmu sync.Mutex
	var wg sync.WaitGroup
	sem := make(chan struct{}, 12)

	for _, member := range g.Members {
		if member == "DIRECT" || member == "REJECT" {
			continue
		}
		lease := r.ResolveLease(member)
		if lease == nil {
			continue
		}
		if lease.OB == nil {
			lease.Release()
			continue
		}
		wg.Add(1)
		go func(name string, ls *outbound.Lease, ob outbound.Outbound) {
			defer wg.Done()
			defer ls.Release()
			sem <- struct{}{}
			defer func() { <-sem }()

			ms := measureDelayNamed(baseCtx, ob, name, tgt, timeout)
			if ms <= 0 {
				ms = -1
			} else {
				// 成功的测速结果写回健康统计，打开节点页/轮询分组时能直接显示。
				r.RecordNodeDelay(group, name, time.Duration(ms)*time.Millisecond)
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
	mu.RLock()
	defer mu.RUnlock()
	cur := inst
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
	if lease == nil {
		return -1
	}
	if lease.OB == nil {
		lease.Release()
		return -1
	}
	defer lease.Release()

	ms := measureDelayNamed(lifeCtx, lease.OB, member, tgt, timeout)
	if ms <= 0 {
		// 保留 -5（目标级失败），让 Kotlin 侧知道可以换备用测速目标重试
		if ms == delayTargetFailed {
			return delayTargetFailed
		}
		return -1
	}
	// 成功的测速结果写回健康统计，供节点页通过 ProxiesJSON 自动显示延迟。
	r.RecordNodeDelay(group, member, time.Duration(ms)*time.Millisecond)
	return ms
}

// FailoverGroup 上报分组「真实出口探测失败」：把当前成员标记为不可用并切到组内下一个
// 已知存活（其次未探测）的节点。返回新选中的成员名；没有可替换成员时返回空串。
func FailoverGroup(group string) string {
	mu.RLock()
	defer mu.RUnlock()
	cur := inst
	if cur == nil || cur.Router() == nil || strings.TrimSpace(group) == "" {
		return ""
	}
	moved := cur.Router().Failover(group)
	if moved != "" && runCfgPath != "" {
		savePersistedSelection(cur.Router(), runCfgPath)
	}
	return moved
}
