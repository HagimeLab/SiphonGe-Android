//go:build android

package netx

import (
	"context"
	"log"
	"net"
	"net/netip"
	"sync"
	"syscall"
	"time"
)

// Android 上没有"绑网卡"这回事：VPN 起来以后，本进程的 socket 默认也会被路由回 TUN，
// 于是"节点流量进 TUN → TUN 再拨节点 → 自己咬自己"在 Android 上表现为
// 死循环 + 流量原地打转。Android 的正确解法是 VpnService.protect(fd)：
// 把 socket 的 fd 交给系统，系统就把它从 VPN 路由里摘出来。
//
// 这件事只能由 Java 侧做（protect 是 VpnService 的实例方法），所以这里只留一个
// 回调钩子，由 VpnService 启动时 SetProtect 注入。没注入时（纯内核态测试）什么也不做。

var (
	protectMu sync.RWMutex
	protectFn func(fd int) bool

	dnsMu  sync.RWMutex
	dnsSrv = "223.5.5.5:53"
)

// SetProtect 注入 VpnService.protect 的 Go 侧回调：返回 false 表示系统拒绝接管该 fd。
func SetProtect(f func(fd int) bool) {
	protectMu.Lock()
	protectFn = f
	protectMu.Unlock()
}

// SetDNSServer 指定内核自己解析域名时用的上游 DNS（"1.1.1.1" 或 "1.1.1.1:53"）。
//
// Android 的 /etc/resolv.conf 不存在，Go 的解析器会退回 127.0.0.1:53（实测报
// `lookup www.baidu.com on [::1]:53: read: connection refused`），所以必须自带上游。
func SetDNSServer(addr string) {
	if addr == "" {
		return
	}
	if _, _, err := net.SplitHostPort(addr); err != nil {
		addr = net.JoinHostPort(addr, "53")
	}
	dnsMu.Lock()
	dnsSrv = addr
	dnsMu.Unlock()
}

func protect(fd int) {
	protectMu.RLock()
	f := protectFn
	protectMu.RUnlock()
	if f == nil {
		log.Printf("[protect] 未注入回调，fd=%d 仍会被 VPN 抓回", fd)
		return
	}
	if !f(fd) {
		log.Printf("[protect] 系统拒绝接管 fd=%d", fd)
	}
}

// BindToInterface / BoundInterface 在 Android 上无意义，保留同签名给共用代码调用。
func BindToInterface(int) {}

func BoundInterface() int { return 0 }

// Android 内核给 socket 的默认缓冲非常小：实测本机
//
//	net.ipv4.tcp_rmem = 524288 1048576 2097152   （最大只有 2MB）
//	net.ipv4.tcp_wmem = 262144 524288  1048576   （最大只有 1MB）
//	net.core.rmem_max = 8388608
//
// 跨境节点 RTT 普遍 80–120ms，按 BDP 算 1MB 窗口只够 80Mbps 理论值，实测单流会被
// 压在 40Mbps 左右（同一节点并发 4 条流能跑到 88Mbps，说明瓶颈是窗口不是带宽）。
// 显式 setsockopt 会关掉内核 auto-tune，直接按下面的值来；上限受 rmem_max 约束，
// 2MB 足以支撑 160Mbps 的单流，内存按实际排队量分配、不是预扣。
const (
	tcpRcvBuf = 2 << 20
	tcpSndBuf = 1 << 20
	udpRcvBuf = 2 << 20
	udpSndBuf = 1 << 20
)

// tuneSocket 给新 socket 放大收发缓冲。network 形如 tcp4/udp6。
func tuneSocket(fd int, network string) {
	switch network {
	case "tcp", "tcp4", "tcp6":
		_ = syscall.SetsockoptInt(fd, syscall.SOL_SOCKET, syscall.SO_RCVBUF, tcpRcvBuf)
		_ = syscall.SetsockoptInt(fd, syscall.SOL_SOCKET, syscall.SO_SNDBUF, tcpSndBuf)
	case "udp", "udp4", "udp6":
		// QUIC/HTTP3 下行突发同样吃缓冲，64KB 的默认值撑不住 4K 视频。
		_ = syscall.SetsockoptInt(fd, syscall.SOL_SOCKET, syscall.SO_RCVBUF, udpRcvBuf)
		_ = syscall.SetsockoptInt(fd, syscall.SOL_SOCKET, syscall.SO_SNDBUF, udpSndBuf)
	}
}

func control(network, address string, c syscall.RawConn) error {
	protectMu.RLock()
	has := protectFn != nil
	protectMu.RUnlock()
	var serr error
	if err := c.Control(func(fd uintptr) {
		if has {
			protect(int(fd))
		}
		tuneSocket(int(fd), network)
	}); err != nil {
		serr = err
	}
	return serr
}

// Dialer 返回"每个 socket 都 protect 过 + 自带上游解析器"的 dialer。
func Dialer(timeout time.Duration) net.Dialer {
	return net.Dialer{
		Timeout: timeout,
		Control: control,
		Resolver: &net.Resolver{
			PreferGo: true,
			Dial: func(ctx context.Context, network, _ string) (net.Conn, error) {
				if f := resolverDial(); f != nil {
					return f(ctx, network, "")
				}
				dnsMu.RLock()
				srv := dnsSrv
				dnsMu.RUnlock()
				d := net.Dialer{Timeout: 5 * time.Second, Control: control}
				return d.DialContext(ctx, "udp", srv)
			},
		},
	}
}

// ListenUDP 创建一个 protect 过的 UDP socket（QUIC/Hysteria2/直连 UDP 用）。
func ListenUDP() (*net.UDPConn, error) {
	lc := net.ListenConfig{Control: control}
	pc, err := lc.ListenPacket(context.Background(), "udp4", ":0")
	if err != nil {
		return nil, err
	}
	return pc.(*net.UDPConn), nil
}

// ListenUDP6 同上，强制 IPv6（WireGuard 的 endpoint 可能是 v6）。
func ListenUDP6() (*net.UDPConn, error) {
	lc := net.ListenConfig{Control: control}
	pc, err := lc.ListenPacket(context.Background(), "udp6", ":0")
	if err != nil {
		return nil, err
	}
	return pc.(*net.UDPConn), nil
}

// Resolve 解析域名，走自带上游 + protect 过的 socket。
//
// Android 上这是比 Windows 更要紧的安全阀：不 protect 的解析 socket 会被自己的
// VPN 抓走，而 TUN 转发又要求先解析节点域名——直接成环。
func Resolve(ctx context.Context, host string) ([]netip.Addr, error) {
	if ip, err := netip.ParseAddr(host); err == nil {
		return []netip.Addr{ip}, nil
	}
	NoteSelfHost(host)
	d := Dialer(5 * time.Second)
	return d.Resolver.LookupNetIP(ctx, "ip", host)
}
