package tun

import (
	"net"
	"time"

	"gvisor.dev/gvisor/pkg/waiter"
)

// beginHandshake 登记一个待完成的 Forwarder 握手请求。返回 false 表示 TUN 正在拆除，
// 调用方应直接 Complete(true) 结束请求，不再创建端点。
func (t *Tun) beginHandshake(q *waiter.Queue) bool {
	t.hsMu.Lock()
	defer t.hsMu.Unlock()
	if t.closing.Load() {
		return false
	}
	t.pendingHS[q] = struct{}{}
	return true
}

func (t *Tun) endHandshake(q *waiter.Queue) {
	t.hsMu.Lock()
	delete(t.pendingHS, q)
	t.hsMu.Unlock()
}

// wakeHandshakes 唤醒当前所有卡在 performHandshake 的 goroutine，并返回剩余数量。
// Close 会循环调用几次，避免“刚登记、还没注册 waiter”的竞态漏唤醒。
func (t *Tun) wakeHandshakes() int {
	t.hsMu.Lock()
	qs := make([]*waiter.Queue, 0, len(t.pendingHS))
	for q := range t.pendingHS {
		qs = append(qs, q)
	}
	n := len(qs)
	t.hsMu.Unlock()
	for _, q := range qs {
		q.Notify(waiter.EventOut)
	}
	return n
}

// trackConn 登记在途连接；若 TUN 已进入关闭态则立即关闭，调用方无需再判断。
func (t *Tun) trackConn(c net.Conn) {
	if c == nil {
		return
	}
	t.connMu.Lock()
	if t.closing.Load() {
		t.connMu.Unlock()
		_ = c.Close()
		return
	}
	t.conns[c] = struct{}{}
	t.connMu.Unlock()
}

func (t *Tun) untrackConn(c net.Conn) {
	if c == nil {
		return
	}
	t.connMu.Lock()
	delete(t.conns, c)
	t.connMu.Unlock()
}

// closeTrackedConns 强制关闭所有在途 TCP 两端，让 handleTCP 里的 Bidirectional
// 立即退出（而不是等 15s 半关闭宽限期），断开后旧 *Tun 才能马上被 GC。
func (t *Tun) closeTrackedConns() {
	t.connMu.Lock()
	cs := make([]net.Conn, 0, len(t.conns))
	for c := range t.conns {
		cs = append(cs, c)
	}
	t.connMu.Unlock()
	for _, c := range cs {
		_ = c.Close()
	}
}

// waitHandshakesGone 给被唤醒的握手协程一点收尾时间；最多等 500ms，绝不阻塞关闭流程。
func (t *Tun) waitHandshakesGone(max time.Duration) {
	deadline := time.Now().Add(max)
	for time.Now().Before(deadline) {
		t.hsMu.Lock()
		n := len(t.pendingHS)
		t.hsMu.Unlock()
		if n == 0 {
			return
		}
		time.Sleep(5 * time.Millisecond)
	}
}