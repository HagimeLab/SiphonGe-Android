package outbound

// VMess 的 UDP：请求头命令字用 2（UDP），请求体按**包**分帧。
//
// 与流模式的区别（Xray common/crypto/auth.go）：
//   - 流模式（命令 1）：一次 Write 可以被拆成多个 chunk，服务端按字节流拼接。
//   - 包模式（命令 2）：AuthenticationWriter.writePacket 对每个 buffer 单独 seal，
//     **一帧 = 一个 UDP 包**，服务端按帧边界往目标发包。拆帧就等于把一个包拆成两个包。
//
// 另外两个必须自己兜住的点：
//  1. 超限包：seal() 要求 `2 + 密文 + padding <= buf.Size(2048)`，超了 writePacket 里是
//     `continue`（**静默丢包**），所以客户端必须自己拦下并报错，而不是拆帧。
//  2. 目标地址在请求头里，所以**一个目标一条 VMess 连接**（与 VLESS UDP 同款），
//     多目标就是多条连接，每条连接一个读协程把帧塞回会话通道。

import (
	"context"
	"fmt"
	"net"
	"net/netip"
	"sync"
	"time"
)

// OpenUDP 满足 UDPOutbound。
func (v *VMess) OpenUDP(ctx context.Context) (UDPSession, error) {
	if v.mux != nil && !v.muxOnlyTCP {
		// MUX.Cool：一条子连接承载所有目标，每帧自带地址
		m, err := v.mux.pick(ctx)
		if err != nil {
			return nil, err
		}
		s, err := m.newSession(true, "")
		if err != nil {
			return nil, fmt.Errorf("%s: %w", v.tag, err)
		}
		dbg("%s: mux UDP 子连接 #%d", v.tag, s.id)
		return &vmessMuxUDP{s: s}, nil
	}
	return &vmessUDPSession{
		v:     v,
		flows: make(map[string]*vmessUDPFlow),
		ch:    make(chan hy2UDPPacket, 256),
		quit:  make(chan struct{}),
	}, nil
}

// UDPOverStream 满足 StreamUDPOutbound：UDP 帧走自己到服务器的连接（MUX.Cool 子连接
// 或独立流），那条连接由注入的拨号建立，所以 UDP 也跟着前置节点走。
func (v *VMess) UDPOverStream() {}

type vmessUDPSession struct {
	v *VMess

	mu    sync.Mutex
	flows map[string]*vmessUDPFlow

	ch    chan hy2UDPPacket
	quit  chan struct{}
	once  sync.Once
	timer *time.Timer

	dmu      sync.Mutex
	deadline time.Time
	rmu      sync.Mutex

	lastAP   netip.AddrPort
	lastAddr string
	lastFlow *vmessUDPFlow
}

type vmessUDPFlow struct {
	c    *vmessConn
	addr string
	ap   netip.AddrPort
	wmu  sync.Mutex
}

func (s *vmessUDPSession) flow(addr string) (*vmessUDPFlow, error) {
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

	c, err := s.v.dialCmd(context.Background(), addr, vmessCmdUDP, true)
	if err != nil {
		return nil, err
	}
	ap, _ := addrPortFromString(addr)
	f := &vmessUDPFlow{c: c, addr: addr, ap: ap}

	s.mu.Lock()
	if old, ok := s.flows[addr]; ok {
		s.lastAddr, s.lastFlow = addr, old
		if ap, ok := addrPortFromString(addr); ok {
			s.lastAP = ap
		} else {
			s.lastAP = netip.AddrPort{}
		}
		s.mu.Unlock()
		_ = c.Close()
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
	dbg("%s: UDP 连接已建 → %s", s.v.tag, addr)
	return f, nil
}

func (s *vmessUDPSession) flowAddrPort(ap netip.AddrPort) (*vmessUDPFlow, error) {
	s.mu.Lock()
	if f := s.lastFlow; f != nil && s.lastAP == ap {
		s.mu.Unlock()
		return f, nil
	}
	s.mu.Unlock()
	return s.flow(ap.String())
}

func (s *vmessUDPSession) WriteTo(p []byte, addr string) error {
	f, err := s.flow(addr)
	if err != nil {
		return err
	}
	return s.writeFlow(f, p)
}

func (s *vmessUDPSession) WriteToAddrPort(p []byte, ap netip.AddrPort) error {
	if !ap.IsValid() {
		return fmt.Errorf("vmess: 目标地址无效 %v", ap)
	}
	f, err := s.flowAddrPort(ap)
	if err != nil {
		return err
	}
	return s.writeFlow(f, p)
}

func (s *vmessUDPSession) writeFlow(f *vmessUDPFlow, p []byte) error {
	f.wmu.Lock()
	defer f.wmu.Unlock()
	if _, err := f.c.Write(p); err != nil {
		s.dropFlow(f.addr)
		return err
	}
	return nil
}

func (s *vmessUDPSession) dropFlow(addr string) {
	s.mu.Lock()
	f := s.flows[addr]
	delete(s.flows, addr)
	if s.lastAddr == addr {
		s.lastFlow, s.lastAddr, s.lastAP = nil, "", netip.AddrPort{}
	}
	s.mu.Unlock()
	if f != nil {
		_ = f.c.Close()
	}
}

func (s *vmessUDPSession) readFlow(addr string, f *vmessUDPFlow) {
	for {
		frame, bp, err := f.c.readFrameBuf()
		if err != nil {
			return
		}
		if len(frame) == 0 {
			if bp != nil {
				putUDPRecvBuf(bp)
			}
			continue
		}
		pkt := hy2UDPPacket{data: frame, addr: addr, ap: f.ap, buf: bp}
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

func (s *vmessUDPSession) waitPacket() (hy2UDPPacket, error) {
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

func (s *vmessUDPSession) ReadFrom(p []byte) (int, string, error) {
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

func (s *vmessUDPSession) ReadFromAddrPort(p []byte) (int, netip.AddrPort, error) {
	pkt, err := s.waitPacket()
	if err != nil {
		return 0, netip.AddrPort{}, err
	}
	defer pkt.release()
	return copy(p, pkt.data), pkt.ap, nil
}

func (s *vmessUDPSession) SetReadDeadline(t time.Time) error {
	s.dmu.Lock()
	s.deadline = t
	s.dmu.Unlock()
	return nil
}

func (s *vmessUDPSession) Close() error {
	s.once.Do(func() {
		close(s.quit)
		s.mu.Lock()
		for k, f := range s.flows {
			_ = f.c.Close()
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
