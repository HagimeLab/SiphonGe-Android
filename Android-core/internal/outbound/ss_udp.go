package outbound

import (
	"context"
	"crypto/cipher"
	"crypto/rand"
	"fmt"
	"io"
	"net"
	"net/netip"
	"strconv"
	"sync"
	"time"

	"github.com/HagimeLab/SiphonGe/internal/netx"
)

// ss 的 UDP 与 TCP 完全不是一套封装：每个数据报自成一体，一次 AEAD 就封完。
//
//	发送：salt(keyLen) + AEAD(nonce=全 0, 地址头 + 载荷)
//	接收：salt(keyLen) + 密文 → 明文 = 地址头 + 载荷
//
// 对照 shadowsocks-rust / mihomo 的 ss UDP，三个必须注意的点：
//  1. **每个包都用新的随机 salt**，nonce 恒为全 0（一个包只封一次，不像 TCP 那样递增）；
//  2. 没有 2 字节长度前缀、也不分片 —— 载荷必须整个塞进一个数据报，超了只能报错；
//  3. SIP003 插件只作用于 TCP，UDP 永远直连 ss 服务端（插件层在这里被忽略）。
const ssMaxUDPDatagram = 65507 // IPv4 UDP 载荷上限

// OpenUDP 满足 UDPOutbound。
//
// dialer-proxy 注入时不能像以前那样直接报错：ss 的 UDP 套不了 TCP 跳板，但可以整包
// 走下一跳的 UDPSession（目标写成本 ss 服务器），这样真实出口在下一跳那侧，不会从本机漏出去。
func (s *SS) OpenUDP(ctx context.Context) (UDPSession, error) {
	var pkt ssServerPacket
	if s.udpDial != nil {
		sess, err := s.udpDial(ctx, s.server)
		if err != nil {
			return nil, fmt.Errorf("%s: dialer-proxy 的 UDP 通道打开失败: %w", s.tag, err)
		}
		pkt = &ssSessionPacket{sess: sess, server: s.server}
	} else {
		c, err := netx.ListenUDP()
		if err != nil {
			return nil, err
		}
		server, err := s.resolveServer(ctx)
		if err != nil {
			_ = c.Close()
			return nil, err
		}
		pkt = &directSSPacket{c: c, server: server, strict: true}
	}
	if s.m22 != nil {
		u, uerr := newSS2022UDP(s.m22, pkt)
		if uerr != nil {
			_ = pkt.close()
			return nil, uerr
		}
		return u, nil
	}
	return &ssUDP{s: s, pkt: pkt, rbuf: make([]byte, ssMaxUDPDatagram)}, nil
}

type ssUDP struct {
	s   *SS
	pkt ssServerPacket

	// rbuf 复用读缓冲：入站对每条会话只跑一个读循环，不支持并发 ReadFrom。
	rbuf []byte
	// addrCache 缓存目标地址头，避免每包 SplitHostPort/ParseIP。
	addrCache addrHeaderCache
}

// resolveServer 解析 ss 服务端地址。域名必须走 netx.Resolve：
// TUN 起来以后系统解析器会把 DNS 查询送进 TUN，而 TUN 的出站又要解析节点域名 → 自环。
func (s *SS) resolveServer(ctx context.Context) (*net.UDPAddr, error) {
	host, portStr, err := net.SplitHostPort(s.server)
	if err != nil {
		return nil, fmt.Errorf("%s: 服务端地址 %q 非法: %w", s.tag, s.server, err)
	}
	port, err := strconv.Atoi(portStr)
	if err != nil || port <= 0 || port > 65535 {
		return nil, fmt.Errorf("%s: 服务端端口 %q 非法", s.tag, portStr)
	}
	ip := net.ParseIP(host)
	if ip == nil {
		rctx, cancel := context.WithTimeout(ctx, 5*time.Second)
		defer cancel()
		ips, rerr := netx.ResolveCached(rctx, host)
		if rerr != nil || len(ips) == 0 {
			return nil, fmt.Errorf("%s: 解析 %s 失败: %v", s.tag, host, rerr)
		}
		ip = net.IP(ips[0].AsSlice())
	}
	return &net.UDPAddr{IP: ip, Port: port}, nil
}

// 每包两次分配（明文 + 密文）在 TUN 转发下是每秒上千次的小对象，走池复用。
var (
	ssUDPPlainPool = sync.Pool{New: func() any { b := make([]byte, 0, ssMaxUDPDatagram); return &b }}
	ssUDPOutPool   = sync.Pool{New: func() any { b := make([]byte, 0, ssMaxUDPDatagram+512); return &b }}
)

// zeroHead 是只读零数组，用来给 append 补 salt/IV/padding，避免每包 make 临时切片。
var zeroHead [ss2022MaxPadding]byte

func (u *ssUDP) writeWithHeader(p, hdr []byte) error {
	pb := ssUDPPlainPool.Get().(*[]byte)
	buf := (*pb)[:0]
	buf = append(buf, hdr...)
	buf = append(buf, p...)
	*pb = buf

	ob := ssUDPOutPool.Get().(*[]byte)
	out, err := u.sealTo((*ob)[:0], buf)
	ssUDPPlainPool.Put(pb)
	if err != nil {
		ssUDPOutPool.Put(ob)
		return err
	}
	*ob = out
	defer ssUDPOutPool.Put(ob)

	if len(out) > ssMaxUDPDatagram {
		return fmt.Errorf("%s: UDP 载荷过大（%d 字节，ss 的 UDP 不分片）", u.s.tag, len(out))
	}
	if err := u.pkt.send(out); err != nil {
		return fmt.Errorf("%s: 写 ss UDP 包失败: %w", u.s.tag, err)
	}
	return nil
}

func (u *ssUDP) WriteTo(p []byte, addr string) error {
	hdr, err := u.addrCache.get(addr, appendAddrHeader)
	if err != nil {
		return err
	}
	return u.writeWithHeader(p, hdr)
}

func (u *ssUDP) WriteToAddrPort(p []byte, ap netip.AddrPort) error {
	if !ap.IsValid() || ap.Port() == 0 {
		return fmt.Errorf("%s: 目标地址无效 %v", u.s.tag, ap)
	}
	var hbuf [19]byte
	hdr := appendSocksAddrPort(hbuf[:0], ap)
	return u.writeWithHeader(p, hdr)
}

// sealTo 用**新的随机 salt** 把明文封成一个 ss UDP 数据报（流密码则是随机 IV），
// 结果追加到 dst（复用的输出缓冲），避免每次分配。
func (u *ssUDP) sealTo(dst, plain []byte) ([]byte, error) {
	if st := u.s.stream; st != nil {
		n := len(dst)
		dst = append(dst, zeroHead[:st.ivLen]...)
		if _, err := io.ReadFull(rand.Reader, dst[n:n+st.ivLen]); err != nil {
			return nil, err
		}
		cs, err := st.newStream(u.s.key, dst[n:n+st.ivLen], true)
		if err != nil {
			return nil, err
		}
		start := len(dst)
		dst = append(dst, plain...)
		cs.XORKeyStream(dst[start:], dst[start:])
		return dst, nil
	}
	n := len(dst)
	keyLen := u.s.spec.keyLen
	dst = append(dst, zeroHead[:keyLen]...)
	if _, err := io.ReadFull(rand.Reader, dst[n:n+keyLen]); err != nil {
		return nil, err
	}
	aead, err := u.aeadFor(dst[n : n+keyLen])
	if err != nil {
		return nil, err
	}
	nonce := zeroHead[:aead.NonceSize()]
	return aead.Seal(dst, nonce, plain, nil), nil
}

// open 按包头的 salt 派生密钥后解开，nonce 同样用全 0。
// 明文直接在 datagram 上原地解开，不再为每个下行包分配一块明文缓冲。
func (u *ssUDP) open(datagram []byte) ([]byte, error) {
	if st := u.s.stream; st != nil {
		if len(datagram) < st.ivLen {
			return nil, fmt.Errorf("ss udp: 数据报过短（%d 字节）", len(datagram))
		}
		cs, err := st.newStream(u.s.key, datagram[:st.ivLen], false)
		if err != nil {
			return nil, err
		}
		out := datagram[st.ivLen:]
		cs.XORKeyStream(out, out)
		return out, nil
	}
	keyLen := u.s.spec.keyLen
	if len(datagram) <= keyLen {
		return nil, fmt.Errorf("ss udp: 数据报过短（%d 字节）", len(datagram))
	}
	aead, err := u.aeadFor(datagram[:keyLen])
	if err != nil {
		return nil, err
	}
	nonce := zeroHead[:aead.NonceSize()]
	ct := datagram[keyLen:]
	return aead.Open(ct[:0], nonce, ct, nil)
}

func (u *ssUDP) aeadFor(salt []byte) (cipher.AEAD, error) {
	sub, err := ssSubkey(u.s.key, salt, u.s.spec.keyLen)
	if err != nil {
		return nil, err
	}
	return u.s.spec.newAEAD(sub)
}

// readPacket 读一个能解开的回包，返回载荷拷贝长度和来源地址。
// IP 来源直接给 AddrPort；域名来源给 host/port（ap 为零值）。
func (u *ssUDP) readPacket(p []byte) (n int, ap netip.AddrPort, host string, port uint16, err error) {
	for {
		rn, rerr := u.pkt.recv(u.rbuf)
		if rerr != nil {
			return 0, netip.AddrPort{}, "", 0, rerr
		}
		plain, oerr := u.open(u.rbuf[:rn])
		if oerr != nil {
			continue // 解不开的包直接丢：可能是上一条会话的残留或噪声
		}
		ap, host, port, hlen, ok := parseSocksAddrBytes(plain)
		if !ok {
			continue
		}
		return copy(p, plain[hlen:]), ap, host, port, nil
	}
}

func (u *ssUDP) ReadFrom(p []byte) (int, string, error) {
	n, ap, host, port, err := u.readPacket(p)
	if err != nil {
		return 0, "", err
	}
	if ap.IsValid() {
		return n, ap.String(), nil
	}
	return n, net.JoinHostPort(host, strconv.Itoa(int(port))), nil
}

func (u *ssUDP) ReadFromAddrPort(p []byte) (int, netip.AddrPort, error) {
	n, ap, _, _, err := u.readPacket(p)
	return n, ap, err
}

func (u *ssUDP) SetReadDeadline(t time.Time) error { return u.pkt.setReadDeadline(t) }
func (u *ssUDP) Close() error                      { return u.pkt.close() }
