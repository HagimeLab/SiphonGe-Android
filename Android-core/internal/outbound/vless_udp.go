package outbound

import (
	"bufio"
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

// VLESS 的 UDP 有两条完全不同的路径，选错了服务端会直接断流：
//
//  1. 普通节点（无 flow）：命令字节 2，请求头后是 [uint16 长度][payload]。
//  2. Vision 节点：请求头必须改成**命令 3（MUX）+ 目标 v1.mux.cool:666**，
//     真实目标放在 XUDP 包元数据里。这是 Xray 的做法（proxy/vless/outbound/outbound.go:315），
//     Vision 服务端只按 mux 流处理 UDP，用命令 2 会被判成非法请求。
//
// XUDP 包格式（common/xudp/xudp.go）：
//
//	[2B 元数据长度][元数据][2B 载荷长度][载荷]
//	元数据 = [2B 会话ID][1B 命令][1B 选项][可选: 1B 0x02 + 2B 端口 + ATYP+地址 + 8B globalID]
//	命令：1=New（首包，带地址与 globalID）、2=Keep（后续）、4=Discard（读侧丢弃）
//	注意地址是**端口在前**（PortThenAddress），和普通 VLESS 头一致。
const (
	vlessCmdMux   = 3
	muxDestAddr   = "v1.mux.cool"
	muxDestPort   = 666
	xudpCmdNew    = 1
	xudpCmdKeep   = 2
	xudpCmdDiscrd = 4
)

// OpenUDP 满足 UDPOutbound。
func (v *VLESS) OpenUDP(ctx context.Context) (UDPSession, error) {
	s := &vlessUDPSession{
		v:     v,
		ch:    make(chan hy2UDPPacket, 256),
		flows: make(map[string]*vlessUDPFlow),
		quit:  make(chan struct{}),
	}
	return s, nil
}

// UDPOverStream 满足 StreamUDPOutbound：每条 UDP 流都是自己到服务器的那条连接，
// 被 dialer-proxy / relay 注入的拨号接管，所以 UDP 也跟着前置节点走。
func (v *VLESS) UDPOverStream() {}

type vlessUDPSession struct {
	v *VLESS

	mu    sync.Mutex
	flows map[string]*vlessUDPFlow

	ch    chan hy2UDPPacket
	quit  chan struct{}
	once  sync.Once
	timer *time.Timer

	dmu      sync.Mutex
	deadline time.Time
	rmu      sync.Mutex

	// 最近一次目标缓存：TUN NAT 同一会话通常固定一个目标，AddrPort 快路径
	// 命中时不必每次 ap.String() 再查 map。
	lastAP   netip.AddrPort
	lastAddr string
	lastFlow *vlessUDPFlow
}

var xudpZero8 [8]byte

type vlessUDPFlow struct {
	raw    net.Conn
	stream net.Conn
	addr   string
	ap     netip.AddrPort
	vision bool

	vw    *visionWriter
	vr    *visionReader
	br    *bufio.Reader
	first bool

	wmu      sync.Mutex
	wbuf     []byte // 复用写缓冲（受 wmu 保护）
	xudpBase []byte // 缓存 XUDP 元数据（地址固定，每包只有 cmd 字节不同）
}

func (s *vlessUDPSession) flow(addr string) (*vlessUDPFlow, error) {
	s.mu.Lock()
	if f, ok := s.flows[addr]; ok {
		s.lastAddr, s.lastFlow = addr, f
		if ap, ok := addrPortFromString(addr); ok {
			s.lastAP = ap
		} else {
			s.lastAP = netip.AddrPort{}
		}
		s.mu.Unlock()
		return f, nil
	}
	s.mu.Unlock()

	f, err := s.v.dialUDPFlow(context.Background(), addr)
	if err != nil {
		return nil, err
	}
	s.mu.Lock()
	if old, ok := s.flows[addr]; ok {
		s.lastAddr, s.lastFlow = addr, old
		if ap, ok := addrPortFromString(addr); ok {
			s.lastAP = ap
		} else {
			s.lastAP = netip.AddrPort{}
		}
		s.mu.Unlock()
		_ = f.raw.Close()
		return old, nil
	}
	s.flows[addr] = f
	s.lastAddr, s.lastFlow = addr, f
	if ap, ok := addrPortFromString(addr); ok {
		s.lastAP = ap
	} else {
		s.lastAP = netip.AddrPort{}
	}
	s.mu.Unlock()

	go s.readFlow(addr, f)
	return f, nil
}

func (s *vlessUDPSession) flowAddrPort(ap netip.AddrPort) (*vlessUDPFlow, error) {
	s.mu.Lock()
	if f := s.lastFlow; f != nil && s.lastAP == ap {
		s.mu.Unlock()
		return f, nil
	}
	s.mu.Unlock()
	return s.flow(ap.String())
}

// dialUDPFlow 建一条只服务该目标的 VLESS UDP 连接。
func (v *VLESS) dialUDPFlow(ctx context.Context, addr string) (*vlessUDPFlow, error) {
	host, portStr, err := net.SplitHostPort(addr)
	if err != nil {
		return nil, fmt.Errorf("目标地址 %q 非法: %w", addr, err)
	}
	port, err := strconv.Atoi(portStr)
	if err != nil || port <= 0 || port > 65535 {
		return nil, fmt.Errorf("目标端口 %q 非法", portStr)
	}
	raw, stream, err := v.dialTransport(ctx)
	if err != nil {
		return nil, err
	}
	ap, _ := addrPortFromString(addr)
	f := &vlessUDPFlow{
		raw:    raw,
		stream: stream,
		addr:   addr,
		ap:     ap,
		vision: v.flow == flowVision && !visionRaw,
		first:  true,
	}
	if f.vision {
		hdr := v.encodeMuxRequest()
		f.vw = newVisionWriter(stream, v.uuid[:])
		f.vw.setPrefix(hdr) // 头必须与首块同批发出
		f.br = bufio.NewReaderSize(stream, 16<<10)
	} else {
		hdr := v.encodeRequestCmd(host, port, vlessCmdUDP)
		if _, err := stream.Write(hdr); err != nil {
			raw.Close()
			return nil, fmt.Errorf("写 UDP 请求头失败: %w", err)
		}
	}
	dbg("%s: UDP 连接已建 → %s（vision=%v）", v.tag, addr, f.vision)
	return f, nil
}

// buildXUDP 造一个 XUDP 包。首包用 New（带地址与 globalID），后续用 Keep（仍带地址，便于服务端跟随）。
// 目标地址在一条流里固定，元数据基座只解析/拼一次，每包只改 cmd 字节并复用写缓冲。
// 调用方必须持有 f.wmu（f.first / f.wbuf 都不加锁访问）。
func (f *vlessUDPFlow) buildXUDP(payload []byte) []byte {
	if f.xudpBase == nil {
		host, portStr, err := net.SplitHostPort(f.addr)
		if err != nil {
			host, portStr = f.addr, "0"
		}
		port, _ := strconv.Atoi(portStr)
		meta := make([]byte, 0, 32+len(host))
		meta = append(meta, 0, 0) // 会话 ID，单流单目标恒为 0
		meta = append(meta, xudpCmdKeep)
		meta = append(meta, 1) // 选项
		meta = append(meta, 2) // 后面跟 UDP 地址
		meta = binary.BigEndian.AppendUint16(meta, uint16(port))
		if ip := net.ParseIP(host); ip != nil {
			if v4 := ip.To4(); v4 != nil {
				meta = append(meta, 1)
				meta = append(meta, v4...)
			} else {
				meta = append(meta, 3)
				meta = append(meta, ip.To16()...)
			}
		} else {
			meta = append(meta, 2, byte(len(host)))
			meta = append(meta, host...)
		}
		f.xudpBase = meta
	}
	base := f.xudpBase
	first := f.first
	if first {
		base[2] = xudpCmdNew
		f.first = false
	} else {
		base[2] = xudpCmdKeep
	}

	need := 2 + len(base) + 8 + 2 + len(payload)
	if cap(f.wbuf) < need {
		f.wbuf = make([]byte, 0, need)
	}
	out := f.wbuf[:0]
	metaLen := len(base)
	if first {
		metaLen += 8
	}
	out = binary.BigEndian.AppendUint16(out, uint16(metaLen))
	out = append(out, base...)
	if first {
		out = append(out, xudpZero8[:]...) // globalID，服务端会忽略
	}
	out = binary.BigEndian.AppendUint16(out, uint16(len(payload)))
	out = append(out, payload...)
	f.wbuf = out
	return out
}

func (s *vlessUDPSession) WriteTo(p []byte, addr string) error {
	if len(p) > 65535 {
		return fmt.Errorf("UDP 包过大（%d 字节）", len(p))
	}
	f, err := s.flow(addr)
	if err != nil {
		return err
	}
	return s.writeFlow(f, p)
}

func (s *vlessUDPSession) WriteToAddrPort(p []byte, ap netip.AddrPort) error {
	if len(p) > 65535 {
		return fmt.Errorf("UDP 包过大（%d 字节）", len(p))
	}
	f, err := s.flowAddrPort(ap)
	if err != nil {
		return err
	}
	return s.writeFlow(f, p)
}

func (s *vlessUDPSession) writeFlow(f *vlessUDPFlow, p []byte) error {
	f.wmu.Lock()
	defer f.wmu.Unlock()

	if f.vision {
		if _, err := f.vw.Write(f.buildXUDP(p)); err != nil {
			s.dropFlow(f.addr)
			return err
		}
		return nil
	}
	if cap(f.wbuf) < 2+len(p) {
		f.wbuf = make([]byte, 0, 2+len(p))
	}
	buf := binary.BigEndian.AppendUint16(f.wbuf[:0], uint16(len(p)))
	buf = append(buf, p...)
	f.wbuf = buf
	if _, err := f.stream.Write(buf); err != nil {
		s.dropFlow(f.addr)
		return err
	}
	return nil
}

func (s *vlessUDPSession) dropFlow(addr string) {
	s.mu.Lock()
	f := s.flows[addr]
	delete(s.flows, addr)
	if s.lastAddr == addr {
		s.lastFlow = nil
		s.lastAddr = ""
		s.lastAP = netip.AddrPort{}
	}
	s.mu.Unlock()
	if f != nil {
		_ = f.raw.Close()
	}
}

func (s *vlessUDPSession) readFlow(addr string, f *vlessUDPFlow) {
	if f.vision {
		// 先吃掉 VLESS 响应头（版本 + addons 长度 + addons），再按 Vision 帧解包
		head := make([]byte, 2)
		if _, err := io.ReadFull(f.br, head); err != nil {
			return
		}
		if head[1] > 0 {
			if _, err := io.CopyN(io.Discard, f.br, int64(head[1])); err != nil {
				return
			}
		}
		f.vr = newVisionReader(f.br, s.v.uuid[:])
		s.readXUDP(addr, f)
		return
	}
	s.readPlain(addr, f)
}

// readXUDP 解析 [2B 元数据长度][元数据][2B 载荷长度][载荷]。
func (s *vlessUDPSession) readXUDP(addr string, f *vlessUDPFlow) {
	var hdr [2]byte
	var metaBuf [1024]byte
	for {
		if _, err := io.ReadFull(f.vr, hdr[:]); err != nil {
			return
		}
		metaLen := int(binary.BigEndian.Uint16(hdr[:]))
		if metaLen < 4 || metaLen > len(metaBuf) {
			return
		}
		meta := metaBuf[:metaLen]
		if _, err := io.ReadFull(f.vr, meta); err != nil {
			return
		}
		discard := meta[2] == xudpCmdDiscrd
		if _, err := io.ReadFull(f.vr, hdr[:]); err != nil {
			return
		}
		n := int(binary.BigEndian.Uint16(hdr[:]))
		if n == 0 {
			continue
		}
		buf, bp := getUDPRecvBuf(n)
		if _, err := io.ReadFull(f.vr, buf); err != nil {
			putUDPRecvBuf(bp)
			return
		}
		if discard {
			putUDPRecvBuf(bp)
			continue
		}
		pkt := hy2UDPPacket{data: buf, addr: addr, ap: f.ap, buf: bp}
		select {
		case s.ch <- pkt:
		case <-s.quit:
			pkt.release()
			return
		default:
			pkt.release()
		}
	}
}

func (s *vlessUDPSession) readPlain(addr string, f *vlessUDPFlow) {
	var hdr [2]byte
	for {
		if _, err := io.ReadFull(f.stream, hdr[:]); err != nil {
			return
		}
		n := int(binary.BigEndian.Uint16(hdr[:]))
		if n == 0 {
			continue
		}
		buf, bp := getUDPRecvBuf(n)
		if _, err := io.ReadFull(f.stream, buf); err != nil {
			putUDPRecvBuf(bp)
			return
		}
		pkt := hy2UDPPacket{data: buf, addr: addr, ap: f.ap, buf: bp}
		select {
		case s.ch <- pkt:
		case <-s.quit:
			pkt.release()
			return
		default:
			pkt.release()
		}
	}
}

func (s *vlessUDPSession) waitPacket() (hy2UDPPacket, error) {
	s.rmu.Lock()
	defer s.rmu.Unlock()
	s.dmu.Lock()
	dl := s.deadline
	s.dmu.Unlock()

	var timeout <-chan time.Time
	if !dl.IsZero() {
		if s.timer == nil {
			s.timer = time.NewTimer(time.Until(dl))
		} else {
			if !s.timer.Stop() {
				select {
				case <-s.timer.C:
				default:
				}
			}
			s.timer.Reset(time.Until(dl))
		}
		timeout = s.timer.C
	} else if s.timer != nil {
		if !s.timer.Stop() {
			select {
			case <-s.timer.C:
			default:
			}
		}
	}
	select {
	case pkt := <-s.ch:
		return pkt, nil
	case <-timeout:
		return hy2UDPPacket{}, errDeadline
	case <-s.quit:
		return hy2UDPPacket{}, net.ErrClosed
	}
}

func (s *vlessUDPSession) ReadFrom(p []byte) (int, string, error) {
	pkt, err := s.waitPacket()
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

func (s *vlessUDPSession) ReadFromAddrPort(p []byte) (int, netip.AddrPort, error) {
	pkt, err := s.waitPacket()
	if err != nil {
		return 0, netip.AddrPort{}, err
	}
	defer pkt.release()
	return copy(p, pkt.data), pkt.ap, nil
}

func (s *vlessUDPSession) SetReadDeadline(t time.Time) error {
	s.dmu.Lock()
	s.deadline = t
	s.dmu.Unlock()
	return nil
}

func (s *vlessUDPSession) Close() error {
	s.once.Do(func() {
		close(s.quit)
		s.mu.Lock()
		for k, f := range s.flows {
			_ = f.raw.Close()
			delete(s.flows, k)
		}
		s.lastFlow, s.lastAddr, s.lastAP = nil, "", netip.AddrPort{}
		s.mu.Unlock()
		for {
			select {
			case pkt := <-s.ch:
				pkt.release()
			default:
				return
			}
		}
	})
	return nil
}
