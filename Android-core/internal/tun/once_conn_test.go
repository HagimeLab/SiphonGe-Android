package tun

import (
	"net"
	"sync"
	"sync/atomic"
	"testing"
)

type countCloseConn struct {
	net.Conn
	n atomic.Int32
}

func (c *countCloseConn) Close() error {
	if n := c.n.Add(1); n > 1 {
		panic("底层连接被重复关闭")
	}
	return c.Conn.Close()
}

// 在途连接会被 closeTrackedConns 与 handleTCP 的 defer 同时关闭，
// 包装层必须保证底层只关一次。
func TestOnceCloseConnConcurrentClose(t *testing.T) {
	a, b := net.Pipe()
	defer b.Close()
	base := &countCloseConn{Conn: a}
	c := wrapOnceConn(base)
	var wg sync.WaitGroup
	for i := 0; i < 8; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			_ = c.Close()
		}()
	}
	wg.Wait()
	if base.n.Load() != 1 {
		t.Fatalf("底层 Close 次数 = %d，应为 1", base.n.Load())
	}
}