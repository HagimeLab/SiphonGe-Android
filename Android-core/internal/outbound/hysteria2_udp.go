package outbound

import (
	"context"
	"encoding/binary"
	"fmt"
	"net"
	"sync"
	"sync/atomic"
	"time"

	"github.com/metacubex/quic-go"
	"github.com/metacubex/quic-go/quicvarint"
)

// Hysteria2 的 UDP 走 QUIC 的不可靠数据报（RFC 9221），报文格式（官方规范）：
//
//	[uint32 SessionID][uint16 PacketID][uint8 FragmentID][uint8 FragmentCount]
//	[varint 地址长度][地址字符串][payload]
//
// 会话 ID 由客户端分配，服务端按它映射到一个本机 UDP 端口，
// 所以"一个目标地址一个 SessionID"是必须的，不能所有目标共用一个。
const hy2MaxDatagram = 1100 // 留出 QUIC 与 IP 头余量，超过就分片

// OpenUDP 满足 UDPOutbound。
func (h *Hysteria2) OpenUDP(ctx context.Context) (UDPSession, error) {
	s, err := h.getSession(ctx)
	if err != nil {
		return nil, err
	}
	u := &hy2UDP{
		conn:   s.conn,
		byAddr: make(map[string]uint32),
		byID:   make(map[uint32]string),
		ch:     make(chan hy2UDPPacket, 256),
		quit:   make(chan struct{}),
		ctx:    ctx,
	}
	u.next.Store(uint32(randIntn(1<<30)) + 1)
	go u.readLoop()
	return u, nil
}

type hy2UDPPacket struct {
	data []byte
	addr string
}

type hy2UDP struct {
	conn *quic.Conn

	mu     sync.Mutex
	byAddr map[string]uint32
	byID   map[uint32]string
	next   atomic.Uint32

	pid atomic.Uint32

	ch   chan hy2UDPPacket
	quit chan struct{}
	once sync.Once
	ctx  context.Context

	dmu      sync.Mutex
	deadline time.Time
}

func (u *hy2UDP) sessionID(addr string) uint32 {
	u.mu.Lock()
	defer u.mu.Unlock()
	if id, ok := u.byAddr[addr]; ok {
		return id
	}
	id := u.next.Add(1)
	u.byAddr[addr] = id
	u.byID[id] = addr
	return id
}

func (u *hy2UDP) WriteTo(p []byte, addr string) error {
	sid := u.sessionID(addr)
	pid := uint16(u.pid.Add(1))

	// 分片：每片独立成包，FragmentCount=1 时按规范忽略 PacketID/FragmentID。
	// quic-go 的 SendDatagram 会自己拷贝 payload，所以同一块池化缓冲可以在分片间复用。
	chunks := (len(p) + hy2MaxDatagram - 1) / hy2MaxDatagram
	if chunks == 0 {
		chunks = 1
	}
	if chunks > 255 {
		return fmt.Errorf("UDP 包过大（%d 字节），超过分片上限", len(p))
	}
	bp := hy2UDPBufPool.Get().(*[]byte)
	buf := (*bp)[:0]
	defer func() {
		*bp = buf[:0]
		hy2UDPBufPool.Put(bp)
	}()
	for i := 0; i < chunks; i++ {
		lo := i * hy2MaxDatagram
		hi := lo + hy2MaxDatagram
		if hi > len(p) {
			hi = len(p)
		}
		chunk := p[lo:hi]
		buf = buf[:0]
		buf = binary.BigEndian.AppendUint32(buf, sid)
		buf = binary.BigEndian.AppendUint16(buf, pid)
		buf = append(buf, byte(i))
		buf = append(buf, byte(chunks))
		buf = quicvarint.Append(buf, uint64(len(addr)))
		buf = append(buf, addr...)
		buf = append(buf, chunk...)
		if err := u.conn.SendDatagram(buf); err != nil {
			return fmt.Errorf("发送 UDP 数据报失败: %w", err)
		}
	}
	return nil
}

var hy2UDPBufPool = sync.Pool{New: func() any {
	b := make([]byte, 0, 1400)
	return &b
}}

// readLoop 收数据报、重组分片、投递到 channel。
func (u *hy2UDP) readLoop() {
	type fragKey struct {
		sid uint32
		pid uint16
	}
	type fragState struct {
		parts [][]byte
		got   int
		total int
		addr  string
		seen  time.Time
	}
	frags := make(map[fragKey]*fragState)

	// 一个随会话生命周期存在的 ctx：原来每个数据报都 context.WithTimeout 建一个定时器，
	// 高包率 UDP 下光定时器分配就很可观。Close 时取消 ctx，屏蔽接收阻塞，goroutine 随即退出。
	ctx, cancel := context.WithCancel(u.conn.Context())
	defer cancel()
	go func() {
		select {
		case <-u.quit:
			cancel()
		case <-ctx.Done():
		}
	}()

	for {
		d, err := u.conn.ReceiveDatagram(ctx)
		if err != nil {
			select {
			case <-u.quit:
				return
			default:
			}
			if ctx.Err() != nil {
				return
			}
			// 连接关闭或瞬时错误：连接没了就退出，否则重试
			if u.conn.Context().Err() != nil {
				return
			}
			continue
		}
		if len(d) < 8 {
			continue
		}
		sid := binary.BigEndian.Uint32(d[0:4])
		pid := binary.BigEndian.Uint16(d[4:6])
		fid := d[6]
		fcnt := d[7]
		addrLen, n, err := quicvarint.Parse(d[8:])
		if err != nil || uint64(len(d)-8-n) < addrLen {
			continue
		}
		rest := d[8+n:]
		addr := string(rest[:addrLen])
		payload := rest[addrLen:]

		u.mu.Lock()
		if _, ok := u.byID[sid]; !ok && addr != "" {
			u.byID[sid] = addr
			u.byAddr[addr] = sid
		}
		u.mu.Unlock()

		if fcnt <= 1 {
			u.deliver(payload, addr)
			continue
		}
		key := fragKey{sid: sid, pid: pid}
		st, ok := frags[key]
		if !ok {
			st = &fragState{parts: make([][]byte, int(fcnt)), total: int(fcnt), addr: addr, seen: time.Now()}
			frags[key] = st
		}
		if int(fid) >= len(st.parts) || st.parts[fid] != nil {
			continue
		}
		cp := make([]byte, len(payload))
		copy(cp, payload)
		st.parts[fid] = cp
		st.got++

		if st.got == st.total {
			var whole []byte
			for _, p := range st.parts {
				whole = append(whole, p...)
			}
			delete(frags, key)
			u.deliver(whole, st.addr)
		}
		// 清理超过 5 秒没凑齐的残片，避免内存泄漏
		if len(frags) > 64 {
			for k, v := range frags {
				if time.Since(v.seen) > 5*time.Second {
					delete(frags, k)
				}
			}
		}
	}
}

func (u *hy2UDP) deliver(p []byte, addr string) {
	// p 的所有权归调用方所有（quic-go ReceiveDatagram 每包都是新切片 / 分片重组是新缓冲），
	// 直接入队，省掉每包一次 make+copy。
	select {
	case u.ch <- hy2UDPPacket{data: p, addr: addr}:
	default: // 消费端跟不上就丢，UDP 本来就不保证
	}
}

func (u *hy2UDP) ReadFrom(p []byte) (int, string, error) {
	u.dmu.Lock()
	dl := u.deadline
	u.dmu.Unlock()

	var timeout <-chan time.Time
	if !dl.IsZero() {
		t := time.NewTimer(time.Until(dl))
		defer t.Stop()
		timeout = t.C
	}
	select {
	case pkt := <-u.ch:
		n := copy(p, pkt.data)
		return n, pkt.addr, nil
	case <-timeout:
		return 0, "", errDeadline
	case <-u.quit:
		return 0, "", net.ErrClosed
	}
}

func (u *hy2UDP) SetReadDeadline(t time.Time) error {
	u.dmu.Lock()
	u.deadline = t
	u.dmu.Unlock()
	return nil
}

func (u *hy2UDP) Close() error {
	u.once.Do(func() { close(u.quit) })
	return nil
}
