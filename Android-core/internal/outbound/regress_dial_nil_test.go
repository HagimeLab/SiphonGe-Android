package outbound

import (
	"context"
	"fmt"
	"net"
	"testing"
	"time"

	"github.com/HagimeLab/SiphonGe/internal/config"
	"github.com/HagimeLab/SiphonGe/internal/netx"
)

// BUG-12 回归：Hysteria2.Dial 在 ctx 已取消时必须返回错误，
// 不能返回 (nil, nil)——否则调用方会包装空连接，Close 时在 track.countConn.Close
// 解引用 nil itab 触发 SIGSEGV。
func TestHysteria2DialCanceledContextReturnsError(t *testing.T) {
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	conn, err := (&Hysteria2{tag: "hy2-test"}).Dial(ctx, "tcp", "example.com:80")
	if err == nil {
		t.Fatalf("ctx 已取消时 Dial 必须返回错误，实际 err=nil conn=%v", conn)
	}
	if conn != nil {
		t.Fatalf("失败时不应返回连接，实际 %T", conn)
	}
}

type failDNSConn struct{}

func (failDNSConn) Write(p []byte) (int, error)         { return 0, fmt.Errorf("upstream down") }
func (failDNSConn) Read(p []byte) (int, error)          { return 0, fmt.Errorf("upstream down") }
func (failDNSConn) Close() error                        { return nil }
func (failDNSConn) LocalAddr() net.Addr                 { return &net.UDPAddr{} }
func (failDNSConn) RemoteAddr() net.Addr                { return &net.UDPAddr{} }
func (failDNSConn) SetDeadline(t time.Time) error       { return nil }
func (failDNSConn) SetReadDeadline(t time.Time) error   { return nil }
func (failDNSConn) SetWriteDeadline(t time.Time) error  { return nil }

// BUG-12 回归：VMess.Dial 在 XHTTP 传输 DNS 解析失败时必须返回 nil 接口，
// 不能把 (*vmessConn)(nil) 当 net.Conn 返回（typed-nil 会在 Close 时崩溃）。
func TestVMessXHTTPDialResolverFailureReturnsNilConn(t *testing.T) {
	netx.SetResolverDial(func(ctx context.Context, network, address string) (net.Conn, error) {
		return failDNSConn{}, nil
	})
	defer netx.SetResolverDial(nil)
	netx.ClearResolveCache()
	defer netx.ClearResolveCache()

	v, err := NewVMess(config.Proxy{
		Name: "vmess-xhttp-test", Type: "vmess", Server: "sendflume.droicloud.com", Port: 443,
		UUID: "11111111-1111-1111-1111-111111111111", Network: "xhttp", TLS: true,
		XHTTP: &config.XHTTPOpts{Mode: "auto", Path: "/"},
	})
	if err != nil {
		t.Fatalf("NewVMess: %v", err)
	}
	defer v.Close()

	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()
	conn, derr := v.Dial(ctx, "tcp", "example.com:80")
	if derr == nil {
		t.Fatalf("DNS 解析失败时应返回错误")
	}
	if conn != nil {
		conn.Close()
		t.Fatalf("失败时 net.Conn 必须是 nil 接口，实际动态类型 %T", conn)
	}
}