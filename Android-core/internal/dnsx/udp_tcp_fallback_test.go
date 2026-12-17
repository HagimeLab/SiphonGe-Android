package dnsx

import (
	"fmt"
	"net"
	"sync/atomic"
	"testing"
	"time"
)

// 不少校园网/公共 Wi-Fi 会丢弃 UDP 53，但同地址 TCP 53 仍可用。
// 这里模拟“UDP 收到查询但不作答、TCP 同端口正常返回”，验证 UDP 超时后
// 会自动回退到同地址 TCP 并返回应答，而不是直接判上游失败。
func TestUDPTimeoutFallsBackToSameAddressTCP(t *testing.T) {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("起假 TCP 上游失败: %v", err)
	}
	t.Cleanup(func() { _ = ln.Close() })
	port := ln.Addr().(*net.TCPAddr).Port

	// 同端口绑定 UDP 并丢弃所有请求：让 exchangeUDP 真正等到 upstreamTimeout。
	pc, err := net.ListenPacket("udp", fmt.Sprintf("127.0.0.1:%d", port))
	if err != nil {
		t.Fatalf("绑定同端口 UDP 失败: %v", err)
	}
	t.Cleanup(func() { _ = pc.Close() })
	go func() {
		buf := make([]byte, 4096)
		for {
			if _, _, err := pc.ReadFrom(buf); err != nil {
				return
			}
		}
	}()

	var conns int32
	serveDNSFrames(t, ln, &conns)

	e := New(Config{Nameservers: []string{fmt.Sprintf("udp://127.0.0.1:%d", port)}}, Deps{})
	start := time.Now()
	resp, src := resolveA(t, e, "udp-fallback.example")
	if src != SourceUpstream {
		t.Fatalf("UDP 超时后应回退 TCP 成功，来源应为 upstream，得到 %v", src)
	}
	if got := answersIPs(resp); len(got) != 1 || got[0] != "4.4.4.4" {
		t.Fatalf("TCP 回退应答不对: %v", got)
	}
	if atomic.LoadInt32(&conns) == 0 {
		t.Fatal("未观察到 TCP 回退连接")
	}
	if elapsed := time.Since(start); elapsed < upstreamTimeout-time.Second {
		t.Fatalf("回退发生得过早（%v），疑似未先走 UDP 超时路径", elapsed)
	}
}