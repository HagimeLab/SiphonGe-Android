// Package track 记录每一条经过内核的连接：目标、命中的规则、链路、上下行字节与实时速率。
//
// /connections 面板与排障都靠它。转发热路径的代价只有两次原子加（每读/写一次各一次），
// 没有任何锁，也不在连接上挂额外 goroutine。
//
// 约定（与 netx.Bidirectional 一致）：客户端侧的**读**是上行、**写**是下行；
// 远端侧相反（写是上行、读是下行）。WrapClient / WrapRemote 按这个方向计数。
package track

import (
	"errors"
	"net"
	"net/netip"
	"sort"
	"sync"
	"sync/atomic"
	"time"
)

// Decision 是一次选路的结果，由 router 填好后交给入站。
type Decision struct {
	Rule        string   // 命中的规则类型（DOMAIN-SUFFIX 等）；空 = 没走规则引擎（direct/global 模式或兜底）
	RulePayload string   // 规则载荷（域名 / CIDR / 端口等）
	Target      string   // 规则目标（组名或节点名）
	Chains      []string // 从最外层分组到最终节点，如 ["🚀 节点选择", "🇯🇵 JP-01"]
	// DialerProxy 是最终节点配置的前置跳板名（节点或分组），没有就是空。
	// 单独放一个字段而不是塞进 Chains：面板要能区分"分组链路"和"前置跳板"。
	DialerProxy string
}

// Meta 是一条连接的静态信息，建连时确定，之后不再变。
type Meta struct {
	Network string // tcp | udp
	Type    string // HTTP | Socks5 | Socks5-UDP | TUN | TUN-UDP
	SrcIP   string
	SrcPort uint16
	DstIP   string
	DstPort uint16
	Host    string // 域名；目标是纯 IP 时为空
	Decision
}

// Conn 是一条被追踪的连接。
type Conn struct {
	id    string
	start time.Time

	up   atomic.Int64
	down atomic.Int64

	// closer 关掉底层连接 / 会话；面板上的"关闭连接"走它。
	closer func() error

	// mu 保护 meta 与速率采样。meta 会被 SetDecision 改写（UDP 每包重新选路），
	// 所以快照读取也必须上锁。
	mu        sync.Mutex
	meta      Meta
	lastUp    int64
	lastDown  int64
	lastAt    time.Time
	upSpeed   int64
	downSpeed int64

	closed atomic.Bool
	trk    *Tracker
}

func (c *Conn) ID() string       { return c.id }
func (c *Conn) Start() time.Time { return c.start }
func (c *Conn) Up() int64        { return c.up.Load() }
func (c *Conn) Down() int64      { return c.down.Load() }

func (c *Conn) Meta() Meta {
	c.mu.Lock()
	m := c.meta
	c.mu.Unlock()
	return m
}

// SetDecision 更新选路结果。UDP 入站每个包都重新选路，链路会随分组选择变化。
func (c *Conn) SetDecision(d Decision) {
	c.mu.Lock()
	c.meta.Decision = d
	c.mu.Unlock()
}

func (c *Conn) AddUp(n int64) {
	if n > 0 {
		c.up.Add(n)
		c.trk.upTotal.Add(n)
	}
}

func (c *Conn) AddDown(n int64) {
	if n > 0 {
		c.down.Add(n)
		c.trk.downTotal.Add(n)
	}
}

// Close 关掉底层连接并从追踪表里摘掉（面板的"关闭这条连接"）。
func (c *Conn) Close() error {
	var err error
	if c.closed.CompareAndSwap(false, true) {
		if c.closer != nil {
			err = c.closer()
		}
		c.trk.remove(c)
	}
	return err
}

// Done 只从追踪表里摘掉：连接已经自然结束，底层由调用方自己关。
func (c *Conn) Done() {
	if c.closed.CompareAndSwap(false, true) {
		c.trk.remove(c)
	}
}

// Tracker 是连接表。进程内单实例（Default），因为 mixed 入站与 TUN 都要写同一张表。
type Tracker struct {
	mu    sync.Mutex
	conns map[string]*Conn
	seq   atomic.Uint64

	upTotal   atomic.Int64
	downTotal atomic.Int64
}

func New() *Tracker { return &Tracker{conns: make(map[string]*Conn)} }

var def = New()

// Default 返回进程级追踪器。
func Default() *Tracker { return def }

// Add 登记一条连接。closer 可以为 nil（那种连接不支持主动关闭）。
func (t *Tracker) Add(m Meta, closer func() error) *Conn {
	now := time.Now()
	c := &Conn{
		id:     formatConnID(t.seq.Add(1)),
		meta:   m,
		start:  now,
		closer: closer,
		trk:    t,
		lastAt: now,
	}
	t.mu.Lock()
	t.conns[c.id] = c
	t.mu.Unlock()
	return c
}

// formatConnID 按 %%08x 的格式生成连接 id，避免每条连接走 fmt.Sprintf。
func formatConnID(n uint64) string {
	const hex = "0123456789abcdef"
	var buf [16]byte
	i := len(buf)
	if n == 0 {
		i--
		buf[i] = '0'
	} else {
		for n > 0 {
			i--
			buf[i] = hex[n&0xf]
			n >>= 4
		}
	}
	for len(buf)-i < 8 {
		i--
		buf[i] = '0'
	}
	return string(buf[i:])
}

func (t *Tracker) Get(id string) (*Conn, bool) {
	t.mu.Lock()
	c, ok := t.conns[id]
	t.mu.Unlock()
	return c, ok
}

// Close 按 id 关一条连接，返回是否存在。
func (t *Tracker) Close(id string) bool {
	c, ok := t.Get(id)
	if !ok {
		return false
	}
	_ = c.Close()
	return true
}

// CloseAll 关掉全部连接，返回关掉的条数。
func (t *Tracker) CloseAll() int {
	t.mu.Lock()
	list := make([]*Conn, 0, len(t.conns))
	for _, c := range t.conns {
		list = append(list, c)
	}
	t.mu.Unlock()
	for _, c := range list {
		_ = c.Close()
	}
	return len(list)
}

func (t *Tracker) Len() int {
	t.mu.Lock()
	n := len(t.conns)
	t.mu.Unlock()
	return n
}

// Totals 返回进程累计上下行字节（含已经关闭的连接）。
func (t *Tracker) Totals() (up, down int64) { return t.upTotal.Load(), t.downTotal.Load() }

func (t *Tracker) remove(c *Conn) {
	t.mu.Lock()
	if cur, ok := t.conns[c.id]; ok && cur == c {
		delete(t.conns, c.id)
	}
	t.mu.Unlock()
}

// Info 是给 API 用的连接快照。
type Info struct {
	ID        string
	Meta      Meta
	Start     time.Time
	Upload    int64
	Download  int64
	UpSpeed   int64 // 字节/秒
	DownSpeed int64
}

// Snapshot 返回当前所有连接（按开始时间升序），同时刷新每条连接的实时速率。
func (t *Tracker) Snapshot() []Info {
	now := time.Now()
	t.mu.Lock()
	list := make([]*Conn, 0, len(t.conns))
	for _, c := range t.conns {
		list = append(list, c)
	}
	t.mu.Unlock()

	out := make([]Info, 0, len(list))
	for _, c := range list {
		up, down := c.Up(), c.Down()
		c.mu.Lock()
		if d := now.Sub(c.lastAt).Seconds(); d > 0 {
			c.upSpeed = int64(float64(up-c.lastUp) / d)
			c.downSpeed = int64(float64(down-c.lastDown) / d)
			c.lastUp, c.lastDown, c.lastAt = up, down, now
		}
		us, ds := c.upSpeed, c.downSpeed
		meta := c.meta
		c.mu.Unlock()
		out = append(out, Info{
			ID: c.id, Meta: meta, Start: c.start,
			Upload: up, Download: down, UpSpeed: us, DownSpeed: ds,
		})
	}
	if len(out) > 1 {
		sort.Slice(out, func(i, j int) bool { return out[i].Start.Before(out[j].Start) })
	}
	return out
}

// ---- 计数包装 ----

// WrapClient 包住**客户端侧**连接：读 = 上行，写 = 下行。
func WrapClient(c net.Conn, tc *Conn) net.Conn { return &countConn{Conn: c, tc: tc, client: true} }

// WrapRemote 包住**远端侧**连接：写 = 上行，读 = 下行。
func WrapRemote(c net.Conn, tc *Conn) net.Conn { return &countConn{Conn: c, tc: tc} }

type countConn struct {
	net.Conn
	tc     *Conn
	client bool
}

func (c *countConn) Read(p []byte) (int, error) {
	if c == nil || c.Conn == nil {
		return 0, errors.New("track: 底层连接为空")
	}
	n, err := c.Conn.Read(p)
	if n > 0 {
		if c.client {
			c.tc.AddUp(int64(n))
		} else {
			c.tc.AddDown(int64(n))
		}
	}
	return n, err
}

func (c *countConn) Write(p []byte) (int, error) {
	if c == nil || c.Conn == nil {
		return 0, errors.New("track: 底层连接为空")
	}
	n, err := c.Conn.Write(p)
	if n > 0 {
		if c.client {
			c.tc.AddDown(int64(n))
		} else {
			c.tc.AddUp(int64(n))
		}
	}
	return n, err
}

// Close 显式实现而不是依赖内嵌 net.Conn 的提升方法：内嵌字段为 nil 时，
// 提升方法会直接解引用接口 itab（+0x18）触发 SIGSEGV，导致整个进程崩溃。
func (c *countConn) Close() error {
	if c == nil || c.Conn == nil {
		return errors.New("track: 底层连接为空")
	}
	return c.Conn.Close()
}

func (c *countConn) LocalAddr() net.Addr {
	if c == nil || c.Conn == nil {
		return nil
	}
	return c.Conn.LocalAddr()
}

func (c *countConn) RemoteAddr() net.Addr {
	if c == nil || c.Conn == nil {
		return nil
	}
	return c.Conn.RemoteAddr()
}

func (c *countConn) SetDeadline(t time.Time) error {
	if c == nil || c.Conn == nil {
		return errors.New("track: 底层连接为空")
	}
	return c.Conn.SetDeadline(t)
}

func (c *countConn) SetReadDeadline(t time.Time) error {
	if c == nil || c.Conn == nil {
		return errors.New("track: 底层连接为空")
	}
	return c.Conn.SetReadDeadline(t)
}

func (c *countConn) SetWriteDeadline(t time.Time) error {
	if c == nil || c.Conn == nil {
		return errors.New("track: 底层连接为空")
	}
	return c.Conn.SetWriteDeadline(t)
}

// CloseWrite 透传半关闭。
//
// netx.Bidirectional 用 `a.(closeWriter)` 判断能不能半关闭：包了一层之后这个断言恒为真，
// 所以底层不支持时必须在这里明确失败（netx 忽略返回值，效果与"没调"一致），
// 否则会假装半关闭成功，把对端挂到宽限期超时。
func (c *countConn) CloseWrite() error {
	if c == nil || c.Conn == nil {
		return errors.New("track: 底层连接为空")
	}
	cw, ok := c.Conn.(interface{ CloseWrite() error })
	if !ok {
		return errors.New("track: 底层连接不支持半关闭")
	}
	return cw.CloseWrite()
}

// UDPSession 与 outbound.UDPSession / tun.UDPSession 同形。
type UDPSession interface {
	WriteTo(p []byte, addr string) error
	ReadFrom(p []byte) (int, string, error)
	SetReadDeadline(t time.Time) error
	Close() error
}

// WrapSession 包住 UDP 会话：WriteTo = 上行，ReadFrom = 下行。
func WrapSession(s UDPSession, tc *Conn) UDPSession { return &countSession{s: s, tc: tc} }

type countSession struct {
	s  UDPSession
	tc *Conn
}

func (w *countSession) WriteTo(p []byte, addr string) error {
	if err := w.s.WriteTo(p, addr); err != nil {
		return err
	}
	w.tc.AddUp(int64(len(p)))
	return nil
}

// WriteToAddrPort 透传 TUN 的 netip.AddrPort 快路径。底层不支持时退回字符串接口，
// 保证所有出站/测试替身行为不变；计数语义与 WriteTo 完全一致。
func (w *countSession) WriteToAddrPort(p []byte, ap netip.AddrPort) error {
	var err error
	if fw, ok := w.s.(interface {
		WriteToAddrPort([]byte, netip.AddrPort) error
	}); ok {
		err = fw.WriteToAddrPort(p, ap)
	} else {
		err = w.s.WriteTo(p, ap.String())
	}
	if err != nil {
		return err
	}
	w.tc.AddUp(int64(len(p)))
	return nil
}

func (w *countSession) ReadFrom(p []byte) (int, string, error) {
	n, addr, err := w.s.ReadFrom(p)
	if n > 0 {
		w.tc.AddDown(int64(n))
	}
	return n, addr, err
}

// ReadFromAddrPort 透传下行的 netip.AddrPort 快路径。底层不支持时退回字符串接口并
// 解析成 AddrPort（域名地址解析失败时返回零值，调用方与旧路径一样回落到 lastDst）。
func (w *countSession) ReadFromAddrPort(p []byte) (int, netip.AddrPort, error) {
	var (
		n   int
		ap  netip.AddrPort
		err error
	)
	if fr, ok := w.s.(interface {
		ReadFromAddrPort([]byte) (int, netip.AddrPort, error)
	}); ok {
		n, ap, err = fr.ReadFromAddrPort(p)
	} else {
		var from string
		n, from, err = w.s.ReadFrom(p)
		if err == nil && from != "" {
			if parsed, perr := netip.ParseAddrPort(from); perr == nil {
				ap = netip.AddrPortFrom(parsed.Addr().Unmap(), parsed.Port())
			}
		}
	}
	if n > 0 {
		w.tc.AddDown(int64(n))
	}
	return n, ap, err
}

func (w *countSession) SetReadDeadline(t time.Time) error { return w.s.SetReadDeadline(t) }
func (w *countSession) Close() error                      { return w.s.Close() }
