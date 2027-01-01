package outbound

import (
	"context"
	"fmt"
	"net"
	"net/netip"
	"sync"
	"time"

	M "github.com/metacubex/sing/common/metadata"
)

// hy2UDPPacket 是各协议 UDP 会话共用的"一块数据 + 目标地址"载体
// （trojan / vless / vmess / tuic 都在用，改名要一起改）。
type hy2UDPPacket struct {
	data []byte
	addr string
	ap   netip.AddrPort // IP 来源的快路径；域名/未知时为零值
	buf  *[]byte        // 非 nil 表示 data 来自 udpRecvBufPool，消费完成要 release
}

func (p *hy2UDPPacket) release() {
	if p != nil && p.buf != nil {
		putUDPRecvBuf(p.buf)
		p.buf = nil
	}
}

// OpenUDP 开一条 hysteria2 的 UDP 会话。
//
// 会话由 sing-quic 的 hysteria2 客户端管理：QUIC datagram + SessionID 复用、
// 分片与重组、UDP 不可用时的错误上报都在库里，这里只做接口适配。
func (h *Hysteria2) OpenUDP(ctx context.Context) (UDPSession, error) {
	cli, err := h.getClient(ctx)
	if err != nil {
		return nil, err
	}
	pc, err := cli.ListenPacket(ctx)
	if err != nil {
		h.resetClient(cli)
		return nil, fmt.Errorf("%s: 打开 UDP 会话失败: %w", h.tag, err)
	}
	return &hy2UDPConn{pc: pc}, nil
}

// hy2UDPConn 把 net.PacketConn 适配成内核自己的 UDPSession。
type hy2UDPConn struct {
	pc net.PacketConn

	mu    sync.Mutex
	addrs map[string]M.Socksaddr // 地址字符串 → 解析结果缓存（目标通常只有一两个）
}

func (c *hy2UDPConn) target(addr string) (M.Socksaddr, error) {
	c.mu.Lock()
	if t, ok := c.addrs[addr]; ok {
		c.mu.Unlock()
		return t, nil
	}
	c.mu.Unlock()
	target := M.ParseSocksaddr(addr)
	if !target.IsValid() || target.Port == 0 {
		return M.Socksaddr{}, fmt.Errorf("hysteria2: 目标地址无效 %q", addr)
	}
	c.mu.Lock()
	if c.addrs == nil {
		c.addrs = make(map[string]M.Socksaddr, 4)
	}
	if len(c.addrs) >= 32 {
		c.addrs = make(map[string]M.Socksaddr, 4)
	}
	c.addrs[addr] = target
	c.mu.Unlock()
	return target, nil
}

func (c *hy2UDPConn) WriteTo(p []byte, addr string) error {
	target, err := c.target(addr)
	if err != nil {
		return err
	}
	_, err = c.pc.WriteTo(p, target)
	return err
}

func (c *hy2UDPConn) WriteToAddrPort(p []byte, ap netip.AddrPort) error {
	if !ap.IsValid() || ap.Port() == 0 {
		return fmt.Errorf("hysteria2: 目标地址无效 %v", ap)
	}
	_, err := c.pc.WriteTo(p, M.SocksaddrFromNetIP(netip.AddrPortFrom(ap.Addr().Unmap(), ap.Port())))
	return err
}

func (c *hy2UDPConn) ReadFrom(p []byte) (int, string, error) {
	n, addr, err := c.pc.ReadFrom(p)
	if err != nil {
		return 0, "", err
	}
	if addr == nil {
		return n, "", nil
	}
	return n, addr.String(), nil
}

func (c *hy2UDPConn) ReadFromAddrPort(p []byte) (int, netip.AddrPort, error) {
	n, addr, err := c.pc.ReadFrom(p)
	if err != nil {
		return 0, netip.AddrPort{}, err
	}
	if addr == nil {
		return n, netip.AddrPort{}, nil
	}
	switch a := addr.(type) {
	case M.Socksaddr:
		if a.Addr.IsValid() {
			return n, netip.AddrPortFrom(a.Addr.Unmap(), a.Port), nil
		}
	case *net.UDPAddr:
		if ip, ok := netip.AddrFromSlice(a.IP); ok {
			return n, netip.AddrPortFrom(ip.Unmap(), uint16(a.Port)), nil
		}
	}
	return n, netip.AddrPort{}, nil
}

func (c *hy2UDPConn) SetReadDeadline(t time.Time) error { return c.pc.SetReadDeadline(t) }

func (c *hy2UDPConn) Close() error { return c.pc.Close() }
