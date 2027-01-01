package outbound

// Trojan 的 UDP：与 TCP 走同一条 TLS 流，命令字换成 3，之后每个 UDP 包自带目标地址：
//
//	请求头 = 56 字节 hex(sha224(password)) + CRLF + 0x03 + 地址 + CRLF
//	每个包 = [SOCKS5 风格地址+端口][uint16 载荷长度][CRLF][载荷]
//
// 三个必须注意的点（对照 xray proxy/trojan/protocol.go 与 mihomo transport/trojan）：
//  1. 单包载荷上限 8192（xray 服务端读到更大的会直接判 "oversize payload" 断流），
//     所以超过要按 8192 切片连发，而不是一次写完。
//  2. 长度字段后面**还有一个 CRLF**，漏写服务端会把它当成载荷的一部分，
//     表现是"能连上但第一个 DNS 查询永远收不到应答"。
//  3. 整条流可以服务多个目标：每个包都带自己的地址，所以一个会话不需要按目标建多条连接
//     （与 VLESS 的 UDP 不同，后者必须每目标一条流）。

import (
	"context"
	"encoding/binary"
	"fmt"
	"io"
	"net"
	"net/netip"
	"strconv"
	"sync"
	"time"
)

const trojanMaxPacket = 8192

// OpenUDP 满足 UDPOutbound。连接是懒建的：OpenUDP 时还不知道第一个目标，
// 而请求头里必须写一个地址，所以等第一次 WriteTo 再拨。
func (t *Trojan) OpenUDP(ctx context.Context) (UDPSession, error) {
	return &trojanUDP{t: t, ch: make(chan hy2UDPPacket, 256), quit: make(chan struct{})}, nil
}

// UDPOverStream 满足 StreamUDPOutbound：请求头走的是自己到服务器的 TLS 流，
// 那条流会被 dialer-proxy / relay 注入的拨号接管，所以 UDP 也跟着前置节点走。
func (t *Trojan) UDPOverStream() {}

type trojanUDP struct {
	t *Trojan

	mu     sync.Mutex
	stream net.Conn
	raw    net.Conn

	ch    chan hy2UDPPacket
	quit  chan struct{}
	once  sync.Once
	timer *time.Timer // 复用的读超时计时器（ReadFrom 单消费者）

	dmu      sync.Mutex
	deadline time.Time
	rmu      sync.Mutex // 串行化 ReadFrom 内的计时器复用

	addrCache addrHeaderCache
}

func (u *trojanUDP) ensure(addr string) (net.Conn, error) {
	u.mu.Lock()
	defer u.mu.Unlock()
	if u.stream != nil {
		return u.stream, nil
	}
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	stream, raw, err := u.t.dialStream(ctx)
	if err != nil {
		return nil, err
	}
	if err := u.t.writeHeader(stream, trojanCmdUDP, addr); err != nil {
		raw.Close()
		return nil, fmt.Errorf("%s: 写 trojan UDP 请求头失败: %w", u.t.tag, err)
	}
	u.stream, u.raw = stream, raw
	go u.readLoop(stream)
	return stream, nil
}

func (u *trojanUDP) WriteTo(p []byte, addr string) error {
	hdr, err := u.addrCache.get(addr, func(b []byte, a string) ([]byte, error) {
		return appendAddrPort(b, a), nil
	})
	if err != nil {
		return err
	}
	return u.writeWithHeader(p, addr, hdr)
}

func (u *trojanUDP) WriteToAddrPort(p []byte, ap netip.AddrPort) error {
	if !ap.IsValid() {
		return fmt.Errorf("%s: 目标地址无效 %v", u.t.tag, ap)
	}
	var hbuf [19]byte
	hdr := appendSocksAddrPort(hbuf[:0], ap)
	return u.writeWithHeader(p, "", hdr)
}

func (u *trojanUDP) writeWithHeader(p []byte, addr string, hdr []byte) error {
	if len(p) == 0 {
		// 旧行为只在空载荷时也不触发连接；但 ensure 先于长度判断，
		// 这里保持空载荷仍可触发懒建连的语义不变。
		_, err := u.ensure(addr)
		return err
	}
	stream, err := u.ensure(addr)
	if err != nil {
		return err
	}
	// 每个分片都是 [地址头][uint16 长度][CRLF][载荷]：缓冲池化复用，
	// 地址头直接 append 进去（不再单独分配一次）。
	bp := trojanUDPBufPool.Get().(*[]byte)
	buf := (*bp)[:0]
	defer func() {
		*bp = buf[:0]
		trojanUDPBufPool.Put(bp)
	}()
	for len(p) > 0 {
		n := len(p)
		if n > trojanMaxPacket {
			n = trojanMaxPacket
		}
		buf = buf[:0]
		buf = append(buf, hdr...)
		buf = binary.BigEndian.AppendUint16(buf, uint16(n))
		buf = append(buf, '\r', '\n')
		buf = append(buf, p[:n]...)
		if _, err := stream.Write(buf); err != nil {
			u.drop()
			return fmt.Errorf("%s: 写 trojan UDP 包失败: %w", u.t.tag, err)
		}
		p = p[n:]
	}
	return nil
}

var trojanUDPBufPool = sync.Pool{New: func() any {
	b := make([]byte, 0, 512)
	return &b
}}

func (u *trojanUDP) drop() {
	u.mu.Lock()
	raw := u.raw
	u.stream, u.raw = nil, nil
	u.mu.Unlock()
	if raw != nil {
		_ = raw.Close()
	}
}

func (u *trojanUDP) readLoop(stream net.Conn) {
	for {
		ap, host, port, err := readTrojanAddrAP(stream)
		if err != nil {
			return
		}
		var head [2]byte
		if _, err := io.ReadFull(stream, head[:]); err != nil {
			return
		}
		n := int(binary.BigEndian.Uint16(head[:]))
		if n == 0 {
			continue
		}
		if _, err := io.ReadFull(stream, head[:]); err != nil { // CRLF
			return
		}
		buf, bp := getUDPRecvBuf(n)
		if _, err := io.ReadFull(stream, buf); err != nil {
			putUDPRecvBuf(bp)
			return
		}
		addr := ""
		if !ap.IsValid() {
			addr = net.JoinHostPort(host, strconv.Itoa(int(port)))
		}
		pkt := hy2UDPPacket{data: buf, addr: addr, ap: ap, buf: bp}
		select {
		case u.ch <- pkt:
		default: // 消费端跟不上就丢
			pkt.release()
		}
	}
}

// readTrojanAddrAP 按 SOCKS5 风格读地址；IP 时直接给 AddrPort，不再先转字符串。
func readTrojanAddrAP(r io.Reader) (netip.AddrPort, string, uint16, error) {
	var typ [1]byte
	if _, err := io.ReadFull(r, typ[:]); err != nil {
		return netip.AddrPort{}, "", 0, err
	}
	var ap netip.AddrPort
	var host string
	switch typ[0] {
	case 0x01:
		var b [4]byte
		if _, err := io.ReadFull(r, b[:]); err != nil {
			return netip.AddrPort{}, "", 0, err
		}
		ap = netip.AddrPortFrom(netip.AddrFrom4(b), 0)
	case 0x04:
		var b [16]byte
		if _, err := io.ReadFull(r, b[:]); err != nil {
			return netip.AddrPort{}, "", 0, err
		}
		ap = netip.AddrPortFrom(netip.AddrFrom16(b).Unmap(), 0)
	case 0x03:
		var l [1]byte
		if _, err := io.ReadFull(r, l[:]); err != nil {
			return netip.AddrPort{}, "", 0, err
		}
		var b [255]byte
		if _, err := io.ReadFull(r, b[:l[0]]); err != nil {
			return netip.AddrPort{}, "", 0, err
		}
		host = string(b[:l[0]])
	default:
		return netip.AddrPort{}, "", 0, fmt.Errorf("trojan udp: 未知地址类型 0x%02x", typ[0])
	}
	var p [2]byte
	if _, err := io.ReadFull(r, p[:]); err != nil {
		return netip.AddrPort{}, "", 0, err
	}
	port := binary.BigEndian.Uint16(p[:])
	if ap.IsValid() {
		ap = netip.AddrPortFrom(ap.Addr(), port)
	}
	return ap, host, port, nil
}

// readTrojanAddr 按 SOCKS5 风格读一个地址：1=IPv4 3=域名 4=IPv6 + 2 字节端口。
func readTrojanAddr(r io.Reader) (string, int, error) {
	ap, host, port, err := readTrojanAddrAP(r)
	if err != nil {
		return "", 0, err
	}
	if ap.IsValid() {
		return ap.Addr().String(), int(port), nil
	}
	return host, int(port), nil
}

func (u *trojanUDP) waitPacket() (hy2UDPPacket, error) {
	u.rmu.Lock()
	defer u.rmu.Unlock()
	u.dmu.Lock()
	dl := u.deadline
	u.dmu.Unlock()

	var timeout <-chan time.Time
	if !dl.IsZero() {
		if u.timer == nil {
			u.timer = time.NewTimer(time.Until(dl))
		} else {
			if !u.timer.Stop() {
				select {
				case <-u.timer.C:
				default:
				}
			}
			u.timer.Reset(time.Until(dl))
		}
		timeout = u.timer.C
	} else if u.timer != nil {
		if !u.timer.Stop() {
			select {
			case <-u.timer.C:
			default:
			}
		}
	}
	select {
	case pkt := <-u.ch:
		return pkt, nil
	case <-timeout:
		return hy2UDPPacket{}, errDeadline
	case <-u.quit:
		return hy2UDPPacket{}, net.ErrClosed
	}
}

func (u *trojanUDP) ReadFrom(p []byte) (int, string, error) {
	pkt, err := u.waitPacket()
	if err != nil {
		return 0, "", err
	}
	defer pkt.release()
	addr := pkt.addr
	if addr == "" && pkt.ap.IsValid() {
		addr = pkt.ap.String()
	}
	return copy(p, pkt.data), addr, nil
}

func (u *trojanUDP) ReadFromAddrPort(p []byte) (int, netip.AddrPort, error) {
	pkt, err := u.waitPacket()
	if err != nil {
		return 0, netip.AddrPort{}, err
	}
	defer pkt.release()
	return copy(p, pkt.data), pkt.ap, nil
}

func (u *trojanUDP) SetReadDeadline(t time.Time) error {
	u.dmu.Lock()
	u.deadline = t
	u.dmu.Unlock()
	return nil
}

func (u *trojanUDP) Close() error {
	u.once.Do(func() {
		close(u.quit)
		u.drop()
		for {
			select {
			case pkt := <-u.ch:
				pkt.release()
			default:
				return
			}
		}
	})
	u.drop()
	return nil
}
