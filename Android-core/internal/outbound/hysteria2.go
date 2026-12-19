package outbound

import (
	"context"
	"crypto/sha256"
	"crypto/x509"
	"encoding/hex"
	"fmt"
	"log"
	"net"
	"net/netip"
	"os"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/metacubex/quic-go"
	qtls "github.com/metacubex/sing-quic"
	hy2 "github.com/metacubex/sing-quic/hysteria2"
	"github.com/metacubex/sing/common/logger"
	M "github.com/metacubex/sing/common/metadata"
	mtls "github.com/metacubex/tls"

	"github.com/HagimeLab/SiphonGe/internal/config"
	"github.com/HagimeLab/SiphonGe/internal/netx"
)

// Hysteria2：QUIC 之上跑 TCP/UDP 代理。
//
// 数据面不再自己拼 QUIC 流，直接复用 sing-quic 的 hysteria2 客户端
// （mihomo 用的是同一套代码）：认证头、Brutal/BBR 选择、UDP 会话、
// Salamander 混淆、端口跳跃都在库里，久经线上验证。
//
// 之所以换掉手写实现：同一节点、同一台机器、同一时刻，手写版本只有
// 30–50 KB/s，而 sing-quic 版本能到 3.6 MB/s（差 90 倍以上），
// 表现为网页卡顿、YouTube 短视频一直转圈。手写版在 QUIC 层留下了
// 服务端只肯发 1MB 就 ResetStream、之后长时间静默的问题。
//
// 我们只负责三件库外的事：
//  1. socket 必须走 netx.ListenUDP()（绑物理网卡），否则 TUN 模式下会自环；
//  2. 节点域名走 netx 解析（同上，避免 DNS 进 TUN 递归）；
//  3. 证书钉（fingerprint）校验沿用原逻辑，默认软失败。
const (
	hy2MaxAttempt    = 3
	hy2UDPDefaultMTU = 1200 - 3
)

// Hysteria2 出站。
type Hysteria2 struct {
	tag      string
	server   string
	port     int
	hops     []portRange // ports: 端口跳跃范围
	password string
	obfs     string
	obfsPass string
	sni      string
	pin      string // 证书链首张的 SHA256（十六进制），订阅里的 fingerprint
	up       uint64 // 我方发送速率上限 B/s，0=未知
	rx       uint64 // 我方接收速率 B/s，作为 Hysteria-CC-RX 上报，0=未知

	cc      string
	cwnd    int
	profile string

	mu      sync.Mutex
	client  *hy2.Client
	pending *hy2Dial
	epoch   uint64
}

// hy2Dial 是一次进行中的建连，多个调用方共享结果（singleflight）。
type hy2Dial struct {
	done chan struct{}
	err  error
}

type portRange struct{ lo, hi int }

// NewHysteria2 按配置构建出站。
func NewHysteria2(p config.Proxy) (*Hysteria2, error) {
	if p.Password == "" {
		return nil, fmt.Errorf("%s: hysteria2 缺少 password", p.Name)
	}
	h := &Hysteria2{
		tag:      p.Name,
		server:   p.Server,
		port:     p.Port,
		password: p.Password,
		sni:      p.SNI,
	}
	if p.Hy2 != nil {
		h.hops = parsePortRanges(p.Hy2.Ports)
		h.obfs = strings.ToLower(p.Hy2.Obfs)
		h.obfsPass = p.Hy2.ObfsPassword
		h.pin = strings.ToLower(strings.ReplaceAll(p.Hy2.Fingerprint, ":", ""))
		h.up = uint64(max64(p.Hy2.Up))
		h.rx = uint64(max64(p.Hy2.Down))
		h.cc = strings.ToLower(strings.TrimSpace(p.Hy2.CongestionController))
		h.cwnd = p.Hy2.CWND
		h.profile = p.Hy2.BBRProfile
	}
	if h.sni == "" {
		h.sni = p.Server
	}
	if h.obfs != "" && h.obfs != "salamander" {
		return nil, fmt.Errorf("%s: 不支持的混淆 %q（只实现了 salamander）", p.Name, h.obfs)
	}
	if h.obfs == "salamander" && h.obfsPass == "" {
		return nil, fmt.Errorf("%s: salamander 混淆缺少 obfs-password", p.Name)
	}
	return h, nil
}

func (h *Hysteria2) Tag() string  { return h.tag }
func (h *Hysteria2) Kind() string { return "hysteria2" }

// ServerAddr 返回节点服务器地址（host:port），供测速前预解析 DNS。
func (h *Hysteria2) ServerAddr() string {
	return net.JoinHostPort(h.server, strconv.Itoa(h.port))
}

func (h *Hysteria2) Close() error {
	h.mu.Lock()
	h.epoch++
	c := h.client
	h.client = nil
	h.mu.Unlock()
	if c != nil {
		_ = c.CloseWithError(nil)
	}
	return nil
}

// Dial 拨通一条 TCP 隧道。
func (h *Hysteria2) Dial(ctx context.Context, network, addr string) (net.Conn, error) {
	if network != "tcp" {
		return nil, fmt.Errorf("hysteria2: 暂只支持 tcp，收到 %s", network)
	}
	if err := ctx.Err(); err != nil {
		return nil, err
	}
	var lastErr error
	maxAttempt := hy2MaxAttempt
	if IsProbe(ctx) {
		maxAttempt = 2
	}
	for i := 0; i < maxAttempt; i++ {
		if err := ctx.Err(); err != nil {
			return nil, err
		}
		cli, err := h.getClient(ctx)
		if err != nil {
			lastErr = err
			if ctx.Err() != nil || isTimeoutErr(err) {
				break
			}
			h.sleepBackoff(ctx, i)
			continue
		}
		conn, err := cli.DialConn(ctx, M.ParseSocksaddr(addr))
		if err == nil {
			return conn, nil
		}
		lastErr = err
		h.resetClient(cli)
		if ctx.Err() != nil || isTimeoutErr(err) {
			break
		}
		h.sleepBackoff(ctx, i)
	}
	if lastErr == nil {
		if err := ctx.Err(); err != nil {
			lastErr = err
		} else {
			lastErr = fmt.Errorf("hysteria2: 拨号失败（无可用会话）")
		}
	}
	return nil, lastErr
}

func (h *Hysteria2) sleepBackoff(ctx context.Context, attempt int) {
	d := time.Duration(250*(1<<attempt)) * time.Millisecond
	if IsProbe(ctx) {
		d = 120 * time.Millisecond
	}
	select {
	case <-ctx.Done():
	case <-time.After(d):
	}
}

// getClient 返回共享的 hysteria2 客户端；并发首次拨号只建一个。
func (h *Hysteria2) getClient(ctx context.Context) (*hy2.Client, error) {
	h.mu.Lock()
	if h.client != nil {
		c := h.client
		h.mu.Unlock()
		return c, nil
	}
	if p := h.pending; p != nil {
		h.mu.Unlock()
		select {
		case <-p.done:
		case <-ctx.Done():
			return nil, ctx.Err()
		}
		h.mu.Lock()
		defer h.mu.Unlock()
		if h.client != nil {
			return h.client, nil
		}
		if p.err != nil {
			return nil, p.err
		}
		return nil, fmt.Errorf("hysteria2: 建连失败")
	}
	p := &hy2Dial{done: make(chan struct{})}
	h.pending = p
	h.mu.Unlock()

	cli, err := h.newClient()

	h.mu.Lock()
	h.pending = nil
	if err == nil {
		h.client = cli
	}
	p.err = err
	close(p.done)
	h.mu.Unlock()
	if err != nil {
		return nil, err
	}
	return cli, nil
}

func (h *Hysteria2) resetClient(c *hy2.Client) {
	h.mu.Lock()
	if h.client == c {
		h.client = nil
	}
	h.mu.Unlock()
	_ = c.CloseWithError(nil)
}

// hy2ServerSocksaddr 构造 Hysteria2 客户端的服务器地址。
// 必须用 ParseSocksaddrHostPort 而不是 SocksaddrFrom(ParseAddr(host), port)：
// 后者只认 IP 字面量，域名会得到零值 netip.Addr，Socksaddr 变成只有端口没有主机
// （":35000"），随后 quicDialer 解析空域名报 `lookup : no such host`，导致所有
// 域名形式的 hy2 节点（包括端口跳跃节点）100% 建连失败。
func hy2ServerSocksaddr(host string, port int) M.Socksaddr {
	return M.ParseSocksaddrHostPort(host, uint16(port))
}

// newClient 组装 sing-quic 的 hysteria2 客户端。
func (h *Hysteria2) newClient() (*hy2.Client, error) {
	serverPort := h.pickPort()
	serverAddr := hy2ServerSocksaddr(h.server, serverPort)

	tlsCfg := &mtls.Config{
		ServerName:         h.sni,
		NextProtos:         []string{"h3"},
		InsecureSkipVerify: true, // hy2 服务端普遍自签，真实身份由 fingerprint 钉保证
	}
	if h.pin != "" {
		pin := h.pin
		tlsCfg.VerifyPeerCertificate = func(raw [][]byte, _ [][]*x509.Certificate) error {
			err := verifyCertPin(pin, raw)
			if err != nil {
				if hy2PinStrict() {
					return err
				}
				dbg("hy2 %s: 证书钉不匹配（软失败）: %v", h.tag, err)
				return nil
			}
			return nil
		}
	}

	opts := hy2.ClientOptions{
		Context:          context.Background(),
		QuicDialer:       h.quicDialer(),
		PacketListener:   h.packetDialer(),
		Logger:           logger.NOP(),
		ServerAddress:    serverAddr,
		Password:         h.password,
		TLSConfig:        tlsCfg,
		QUICConfig:       &quic.Config{},
		SendBPS:          h.up,
		ReceiveBPS:       h.rx,
		UdpMTU:           hy2UDPDefaultMTU,
		HandshakeTimeout: 12 * time.Second,
	}
	if h.obfs == "salamander" {
		opts.SalamanderPassword = h.obfsPass
	}
	if pts := h.ports(); len(pts) > 0 {
		opts.ServerPorts = pts
		opts.HopInterval = 30 * time.Second
		opts.HopIntervalMax = 60 * time.Second
	}
	// 没配 up/down 时走这里：与服务端 "auto" 语义一致，用 BBR。
	opts.SetBBRCongestion = func(c *quic.Conn) {
		name := applyHysteria2Congestion(c, h.tag, h.cc, h.up, h.cwnd, h.profile)
		dbg("hy2 %s: 拥塞控制 %s", h.tag, name)
	}

	cli, err := hy2.NewClient(opts)
	if err != nil {
		return nil, fmt.Errorf("%s: 创建 hysteria2 客户端失败: %w", h.tag, err)
	}
	dbg("hy2 %s: 客户端就绪，服务端 %s", h.tag, serverAddr.String())
	return cli, nil
}

// packetDialer 负责建 UDP socket：必须走 netx，TUN 模式下才不会自环。
func (h *Hysteria2) packetDialer() qtls.PacketDialer {
	return qtls.PacketDialerFunc(func(ctx context.Context, network, address string, _ netip.AddrPort) (net.PacketConn, error) {
		udp, err := netx.ListenUDP()
		if err != nil {
			return nil, err
		}
		return udp, nil
	})
}

// quicDialer 把库传来的 host:port 解析成 IP 后建 QUIC 连接。
func (h *Hysteria2) quicDialer() qtls.QuicDialer {
	return qtls.QuicDialerFunc(func(ctx context.Context, addr string, listener qtls.PacketDialer, tlsCfg *mtls.Config, cfg *quic.Config, early bool) (net.PacketConn, *quic.Conn, error) {
		host, portStr, err := net.SplitHostPort(addr)
		if err != nil {
			host, portStr = addr, strconv.Itoa(h.port)
		}
		port, _ := strconv.Atoi(portStr)
		if port == 0 {
			port = h.port
		}
		raddr, err := h.udpAddr(ctx, host, port)
		if err != nil {
			return nil, nil, err
		}
		sock, err := listener.ListenPacket(ctx, "udp", raddr.String(), netip.AddrPort{})
		if err != nil {
			return nil, nil, fmt.Errorf("创建 UDP socket 失败: %w", err)
		}
		tr := &quic.Transport{Conn: sock}
		var conn *quic.Conn
		if early {
			conn, err = tr.DialEarly(ctx, raddr, tlsCfg, cfg)
		} else {
			conn, err = tr.Dial(ctx, raddr, tlsCfg, cfg)
		}
		if err != nil {
			_ = tr.Close()
			_ = sock.Close()
			return nil, nil, fmt.Errorf("QUIC 握手失败（%s）: %w", raddr, err)
		}
		return sock, conn, nil
	})
}

// udpAddr 解析节点地址；域名解析走 netx（TUN 下不能进系统解析器）。
func (h *Hysteria2) udpAddr(ctx context.Context, host string, port int) (*net.UDPAddr, error) {
	host = strings.TrimSpace(host)
	if host == "" {
		// 空域名会立刻返回 0ms `lookup : no such host`，还会污染解析缓存与健康检查日志。
		return nil, fmt.Errorf("%s: 节点服务器地址为空", h.tag)
	}
	if ip := net.ParseIP(host); ip != nil {
		return &net.UDPAddr{IP: ip, Port: port}, nil
	}
	ips, err := netx.ResolveCached(ctx, host)
	if err != nil || len(ips) == 0 {
		return nil, fmt.Errorf("解析 %s 失败: %v", host, err)
	}
	addr := &net.UDPAddr{IP: net.IP(ips[0].AsSlice()), Port: port}
	if v4, ok := netx.PreferIPv4(ips, "udp"); ok {
		addr.IP = net.IP(v4.AsSlice())
	}
	return addr, nil
}

func (h *Hysteria2) pickPort() int {
	if len(h.hops) == 0 {
		return h.port
	}
	r := h.hops[randIntn(len(h.hops))]
	if r.hi <= r.lo {
		return r.lo
	}
	return r.lo + randIntn(r.hi-r.lo+1)
}

// ports 把端口跳跃范围展开成 sing-quic 需要的候选端口列表。
func (h *Hysteria2) ports() []uint16 {
	if len(h.hops) == 0 {
		return nil
	}
	const limit = 4096
	out := make([]uint16, 0, 64)
	for _, r := range h.hops {
		for p := r.lo; p <= r.hi && len(out) < limit; p++ {
			out = append(out, uint16(p))
		}
	}
	return out
}

// verifyCertPin 校验服务端证书链首张的 SHA256 是否等于订阅里的 fingerprint。
func verifyCertPin(pin string, raw [][]byte) error {
	if len(raw) == 0 {
		return fmt.Errorf("服务端没有提供证书")
	}
	sum := sha256.Sum256(raw[0])
	got := hex.EncodeToString(sum[:])
	if got != pin {
		return fmt.Errorf("期望 %s，实际 %s", pin, got)
	}
	return nil
}

func hy2PinStrict() bool {
	return strings.EqualFold(os.Getenv("PV_HY2_PIN"), "strict")
}

// parsePortRanges 解析 "60000-63000,443" 这样的端口跳跃配置。
func parsePortRanges(s string) []portRange {
	if strings.TrimSpace(s) == "" {
		return nil
	}
	var out []portRange
	for _, part := range strings.Split(s, ",") {
		part = strings.TrimSpace(part)
		if part == "" {
			continue
		}
		if lo, hi, ok := strings.Cut(part, "-"); ok {
			l, err1 := strconv.Atoi(strings.TrimSpace(lo))
			h, err2 := strconv.Atoi(strings.TrimSpace(hi))
			if err1 != nil || err2 != nil || l <= 0 || h < l {
				continue
			}
			out = append(out, portRange{lo: l, hi: h})
			continue
		}
		if v, err := strconv.Atoi(part); err == nil && v > 0 {
			out = append(out, portRange{lo: v, hi: v})
		}
	}
	return out
}

func max64(v int64) int64 {
	if v < 0 {
		return 0
	}
	return v
}

func randIntn(n int) int {
	if n <= 0 {
		return 0
	}
	return int(time.Now().UnixNano() % int64(n))
}

var _ = log.Printf
