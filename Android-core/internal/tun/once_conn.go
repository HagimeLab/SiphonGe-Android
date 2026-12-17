package tun

import (
	"net"
	"sync"
)

// onceCloseConn 保证底层连接只被真正关闭一次。
// TUN 关闭时 closeTrackedConns 会主动关在途连接，而 handleTCP/handleTCPDNS
// 的 defer 也会再关一次；对 QUIC 流等非幂等 net.Conn 并发/重复 Close 可能
// 触发内部空指针，这里统一包一层。
type onceCloseConn struct {
	net.Conn
	once sync.Once
	err  error
}

func wrapOnceConn(c net.Conn) net.Conn {
	if c == nil {
		return nil
	}
	if _, ok := c.(*onceCloseConn); ok {
		return c
	}
	return &onceCloseConn{Conn: c}
}

func (c *onceCloseConn) Close() error {
	c.once.Do(func() {
		c.err = c.Conn.Close()
	})
	return c.err
}