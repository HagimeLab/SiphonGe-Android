//go:build android

// Package bridge 是 gomobile bind 的入口，只暴露 Kotlin 需要的最小面。
//
// 所有方法均遵循 gomobile 类型约束（基本类型 / error / 简单回调接口），
// 边界整型统一使用 int32（对应 Java/Kotlin Int，与 Android VpnService.protect/detachFd 一致），
// 结构化列表（节点组、流量、日志）统一以 JSON 字符串返回。
package bridge

import (
	"context"
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"github.com/HagimeLab/SiphonGe/internal/core"
	"github.com/HagimeLab/SiphonGe/internal/logbuf"
	"github.com/HagimeLab/SiphonGe/internal/netx"
	"github.com/HagimeLab/SiphonGe/internal/sub"
	"github.com/HagimeLab/SiphonGe/internal/tun"
)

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
)

// Version 供 UI 显示桥接层版本。
func Version() string { return "0.2.0-core" }

// Init 注册 fd 保护回调与上游 DNS。可重复调用（换网后 DNS 会变）。
func Init(p Protector, dnsUpstream string) {
	mu.Lock()
	defer mu.Unlock()
	protect = p
	dnsAddr = dnsUpstream
	if p != nil {
		netx.SetProtect(func(fd int) bool { return p.Protect(int32(fd)) })
	}
	if dnsUpstream != "" {
		netx.SetDNSServer(dnsUpstream)
	}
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
	}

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
		return err
	}
	inst = started
	lastErr = ""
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
	cur.ResetNetwork()
	setLastErr("")
	return nil
}

// Stop 优雅关闭内核并释放所有端口与 TUN 设备。
func Stop() {
	mu.Lock()
	cur := inst
	inst = nil
	mu.Unlock()
	if cur != nil {
		_ = cur.Close()
	}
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

// ImportConfig 导入配置或订阅（支持 http/https 订阅链接、Clash YAML、分享链接或 Base64 订阅文本），
// 校验通过后原子写入 outPath；若内核正在运行则立即热重载。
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
	mu.Unlock()
	if cur != nil {
		if err := cur.Reload(outPath, true); err != nil {
			return fmt.Errorf("配置已保存，但热重载失败: %w", err)
		}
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
	b, _ := json.Marshal(map[string]any{
		"proxies":  cfg.Stats.Proxies,
		"groups":   cfg.Stats.Groups,
		"rules":    cfg.Stats.Rules,
		"warnings": cfg.Stats.Warnings,
	})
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
		targetURL = "http://cp.cloudflare.com/generate_204"
	}
	if timeoutMs <= 0 {
		timeoutMs = 5000
	}
	u, err := url.Parse(targetURL)
	if err != nil || u.Hostname() == "" {
		return "{}"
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
	timeout := time.Duration(timeoutMs) * time.Millisecond

	results := make(map[string]int64, len(g.Members))
	var rmu sync.Mutex
	var wg sync.WaitGroup
	sem := make(chan struct{}, 8)

	for _, member := range g.Members {
		if member == "DIRECT" || member == "REJECT" {
			continue
		}
		ob, exists := r.Resolve(member)
		if !exists || ob == nil {
			continue
		}
		wg.Add(1)
		go func(name string) {
			defer wg.Done()
			sem <- struct{}{}
			defer func() { <-sem }()

			ctx, cancel := context.WithTimeout(context.Background(), timeout)
			defer cancel()

			start := time.Now()
			conn, err := ob.Dial(ctx, "tcp", hostPort)
			if err != nil {
				rmu.Lock()
				results[name] = -1
				rmu.Unlock()
				return
			}
			defer conn.Close()
			_ = conn.SetDeadline(time.Now().Add(timeout))
			req := fmt.Sprintf("GET %s HTTP/1.1\r\nHost: %s\r\nConnection: close\r\n\r\n", path, u.Hostname())
			if _, err := conn.Write([]byte(req)); err != nil {
				rmu.Lock()
				results[name] = -1
				rmu.Unlock()
				return
			}
			buf := make([]byte, 64)
			if _, err := conn.Read(buf); err != nil {
				rmu.Lock()
				results[name] = -1
				rmu.Unlock()
				return
			}
			ms := time.Since(start).Milliseconds()
			if ms <= 0 {
				ms = 1
			}
			rmu.Lock()
			results[name] = ms
			rmu.Unlock()
		}(member)
	}
	wg.Wait()

	b, err := json.Marshal(results)
	if err != nil {
		return "{}"
	}
	return string(b)
}

// TrafficJSON 返回实时流量与活跃连接数 JSON：{"up":0,"down":0,"active":0}。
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
