package outbound

import (
	"context"
	"fmt"
	"net"
	"time"

	M "github.com/metacubex/sing/common/metadata"
)

// hy2UDPPacket 是各协议 UDP 会话共用的"一块数据 + 目标地址"载体
// （trojan / vless / vmess / tuic 都在用，改名要一起改）。
type hy2UDPPacket struct {
	data []byte
	addr string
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
}

func (c *hy2UDPConn) WriteTo(p []byte, addr string) error {
	target := M.ParseSocksaddr(addr)
	if !target.IsValid() || target.Port == 0 {
		return fmt.Errorf("hysteria2: 目标地址无效 %q", addr)
	}
	_, err := c.pc.WriteTo(p, target)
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

func (c *hy2UDPConn) SetReadDeadline(t time.Time) error { return c.pc.SetReadDeadline(t) }

func (c *hy2UDPConn) Close() error { return c.pc.Close() }