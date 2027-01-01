package outbound

import (
	"encoding/binary"
	"net/netip"
	"sync"
)

// 这一组小工具服务于 UDP 热路径：把 netip.AddrPort 直接编码成协议地址头，
// 以及从字节流里直接解析地址，尽量避免每包 SplitHostPort / ParseIP / String 往返。

// addrPortFromString 解析 "IP:port"；域名或非法地址返回 false。
func addrPortFromString(addr string) (netip.AddrPort, bool) {
	ap, err := netip.ParseAddrPort(addr)
	if err != nil {
		return netip.AddrPort{}, false
	}
	return netip.AddrPortFrom(ap.Addr().Unmap(), ap.Port()), true
}

// appendSocksAddrPort 追加 SOCKS5 风格地址头（1=IPv4，4=IPv6，3=域名）。
// 这是 SS / Trojan 使用的格式。
func appendSocksAddrPort(dst []byte, ap netip.AddrPort) []byte {
	ap = netip.AddrPortFrom(ap.Addr().Unmap(), ap.Port())
	if ap.Addr().Is4() {
		a := ap.Addr().As4()
		dst = append(dst, 0x01)
		dst = append(dst, a[:]...)
	} else {
		a := ap.Addr().As16()
		dst = append(dst, 0x04)
		dst = append(dst, a[:]...)
	}
	port := ap.Port()
	return append(dst, byte(port>>8), byte(port))
}

// parseSocksAddrBytes 解析 SOCKS5 风格地址（不包含载荷）。
// 地址为 IP 时 ap 有效；为域名时 host 非空、ap 为零值（调用方按需回落）。
func parseSocksAddrBytes(b []byte) (ap netip.AddrPort, host string, port uint16, n int, ok bool) {
	if len(b) < 1 {
		return netip.AddrPort{}, "", 0, 0, false
	}
	typ := b[0]
	b = b[1:]
	switch typ {
	case 0x01:
		if len(b) < 4+2 {
			return netip.AddrPort{}, "", 0, 0, false
		}
		var a [4]byte
		copy(a[:], b[:4])
		port = binary.BigEndian.Uint16(b[4:6])
		return netip.AddrPortFrom(netip.AddrFrom4(a), port), "", port, 1 + 4 + 2, true
	case 0x04:
		if len(b) < 16+2 {
			return netip.AddrPort{}, "", 0, 0, false
		}
		var a [16]byte
		copy(a[:], b[:16])
		port = binary.BigEndian.Uint16(b[16:18])
		return netip.AddrPortFrom(netip.AddrFrom16(a).Unmap(), port), "", port, 1 + 16 + 2, true
	case 0x03:
		if len(b) < 1 {
			return netip.AddrPort{}, "", 0, 0, false
		}
		l := int(b[0])
		if len(b) < 1+l+2 {
			return netip.AddrPort{}, "", 0, 0, false
		}
		port = binary.BigEndian.Uint16(b[1+l : 1+l+2])
		return netip.AddrPort{}, string(b[1 : 1+l]), port, 1 + 1 + l + 2, true
	default:
		return netip.AddrPort{}, "", 0, 0, false
	}
}

// appendVMessAddrPort 追加 VMess 地址头：端口在前，类型 1=IPv4 3=IPv6（2=域名）。
func appendVMessAddrPort(dst []byte, ap netip.AddrPort) []byte {
	ap = netip.AddrPortFrom(ap.Addr().Unmap(), ap.Port())
	port := ap.Port()
	dst = append(dst, byte(port>>8), byte(port))
	if ap.Addr().Is4() {
		a := ap.Addr().As4()
		dst = append(dst, 0x01)
		dst = append(dst, a[:]...)
	} else {
		a := ap.Addr().As16()
		dst = append(dst, 0x03)
		dst = append(dst, a[:]...)
	}
	return dst
}

// addrHeaderCache 缓存"目标地址 → 已编码地址头"。
// 同一条 UDP 会话通常只有一两个目标，缓存后每包只做一次 map 读取 + append 拷贝，
// 不再重复 SplitHostPort / ParseIP / 分配地址切片。
type addrHeaderCache struct {
	mu sync.Mutex
	m  map[string][]byte
}

func (c *addrHeaderCache) get(addr string, build func([]byte, string) ([]byte, error)) ([]byte, error) {
	c.mu.Lock()
	if b, ok := c.m[addr]; ok {
		c.mu.Unlock()
		return b, nil
	}
	c.mu.Unlock()

	b, err := build(nil, addr)
	if err != nil {
		return nil, err
	}
	c.mu.Lock()
	if c.m == nil {
		c.m = make(map[string][]byte, 4)
	}
	if len(c.m) >= 32 {
		c.m = make(map[string][]byte, 4)
	}
	c.m[addr] = b
	c.mu.Unlock()
	return b, nil
}
