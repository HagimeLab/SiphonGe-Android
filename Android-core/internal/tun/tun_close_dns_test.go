package tun

import (
	"net"
	"net/netip"
	"runtime"
	"testing"
	"time"

	"github.com/HagimeLab/SiphonGe/internal/dnsx"
	"gvisor.dev/gvisor/pkg/tcpip/header"
)

// TestCloseStopsWriteLoop：Close 必须让 writeLoop 真正退出并返回。
// 否则每次断开/重建 TUN 都会泄漏一个持有 *Tun（→ TUNBridge → Router/Snapshot）
// 的协程，长会话多轮切换后 Go 堆存活会涨到数百 MB。
func TestCloseStopsWriteLoop(t *testing.T) {
	dev := newFakeDevice()
	tu := newTun(Config{MTU: 1500, Addr: "198.18.0.1", PrefixLen: 16, Logf: t.Logf}, &fakeHandler{}, dev)
	if err := tu.startNetstack(); err != nil {
		t.Fatalf("startNetstack: %v", err)
	}
	closed := make(chan struct{})
	go func() {
		_ = tu.Close()
		close(closed)
	}()
	select {
	case <-closed:
	case <-time.After(3 * time.Second):
		t.Fatal("Close 超时：仍有循环没退出")
	}
	if tu.writeDone != nil {
		select {
		case <-tu.writeDone:
		default:
			t.Fatal("Close 返回后 writeLoop 仍在运行")
		}
	}
	if err := tu.Close(); err != nil {
		t.Fatalf("重复 Close 应幂等: %v", err)
	}
}

// TestCloseWithActiveTCP：仍有活跃 TCP 连接时 Close 也必须及时返回。
// 真机上分应用热重建时浏览器/探针可能保持着长连接，若 Close 等 st.Wait 卡死，
// 后续重建会永远停在 Bridge.stop()。
func TestCloseWithActiveTCP(t *testing.T) {
	h := &fakeHandler{peer: make(chan net.Conn, 1)}
	dev := newFakeDevice()
	tu := newTun(Config{MTU: 1500, Addr: "198.18.0.1", PrefixLen: 16, Logf: t.Logf}, h, dev)
	if err := tu.startNetstack(); err != nil {
		t.Fatalf("startNetstack: %v", err)
	}
	base := runtime.NumGoroutine()
	app := netip.MustParseAddrPort("198.18.0.1:41001")
	dst := netip.MustParseAddrPort("93.184.216.34:80")
	const seq = 0x2233_4455
	dev.in <- buildIPv4TCP(app, dst, header.TCPFlagSyn, seq)
	var synack []byte
	select {
	case synack = <-dev.out:
	case <-time.After(2 * time.Second):
		t.Fatal("等不到 SYN-ACK")
	}
	tcpH := header.TCP(header.IPv4(synack).Payload())
	dev.in <- buildIPv4TCPAck(app, dst, seq+1, tcpH.SequenceNumber()+1)
	deadline := time.Now().Add(2 * time.Second)
	for time.Now().Before(deadline) && h.dialed.Load() == 0 {
		time.Sleep(5 * time.Millisecond)
	}
	if h.dialed.Load() == 0 {
		t.Fatal("Handler.DialTCP 没被调用")
	}
	// 保留对端连接不关，模拟活跃长连接。
	peer := <-h.peer
	defer peer.Close()

	closed := make(chan struct{})
	go func() {
		_ = tu.Close()
		close(closed)
	}()
	select {
	case <-closed:
	case <-time.After(3 * time.Second):
		t.Fatal("活跃 TCP 连接存在时 Close 超时")
	}
	// 不能只是 Close 返回：handleTCP 必须立刻退出，而不是在 Bidirectional 里等 15s 宽限期。
	deadline = time.Now().Add(2 * time.Second)
	for time.Now().Before(deadline) && runtime.NumGoroutine() > base {
		time.Sleep(10 * time.Millisecond)
	}
	if n := runtime.NumGoroutine(); n > base {
		t.Fatalf("活跃 TCP 的 handleTCP 协程没有随 Close 退出：goroutines=%d base=%d", n, base)
	}
}

// TestCloseCancelsPendingHandshake：只发了 SYN、还没完成三次握手时 Close，
// 阻塞在 ForwarderRequest.CreateEndpoint/performHandshake 的协程也必须被唤醒退出。
func TestCloseCancelsPendingHandshake(t *testing.T) {
	h := &fakeHandler{peer: make(chan net.Conn, 1)}
	dev := newFakeDevice()
	tu := newTun(Config{MTU: 1500, Addr: "198.18.0.1", PrefixLen: 16, Logf: t.Logf}, h, dev)
	if err := tu.startNetstack(); err != nil {
		t.Fatalf("startNetstack: %v", err)
	}
	base := runtime.NumGoroutine()
	app := netip.MustParseAddrPort("198.18.0.1:41003")
	dst := netip.MustParseAddrPort("93.184.216.34:80")
	dev.in <- buildIPv4TCP(app, dst, header.TCPFlagSyn, 0x5566_7788)
	select {
	case <-dev.out:
	case <-time.After(2 * time.Second):
		t.Fatal("等不到 SYN-ACK")
	}
	time.Sleep(50 * time.Millisecond) // 等 handleTCP 进入 CreateEndpoint
	closed := make(chan struct{})
	go func() {
		_ = tu.Close()
		close(closed)
	}()
	select {
	case <-closed:
	case <-time.After(3 * time.Second):
		t.Fatal("有待完成握手时 Close 超时")
	}
	deadline := time.Now().Add(2 * time.Second)
	for time.Now().Before(deadline) && runtime.NumGoroutine() > base {
		time.Sleep(10 * time.Millisecond)
	}
	if n := runtime.NumGoroutine(); n > base {
		t.Fatalf("待握手协程没有随 Close 退出：goroutines=%d base=%d", n, base)
	}
}

// TestCloseAfterTCPPeerClosed：上游关闭后端点会进入 FIN-WAIT/TIME-WAIT，
// Close 仍应快速返回，不能因 Stack.Wait 等待清理端点而卡死。
func TestCloseAfterTCPPeerClosed(t *testing.T) {
	h := &fakeHandler{peer: make(chan net.Conn, 1)}
	dev := newFakeDevice()
	tu := newTun(Config{MTU: 1500, Addr: "198.18.0.1", PrefixLen: 16, Logf: t.Logf}, h, dev)
	if err := tu.startNetstack(); err != nil {
		t.Fatalf("startNetstack: %v", err)
	}
	app := netip.MustParseAddrPort("198.18.0.1:41002")
	dst := netip.MustParseAddrPort("93.184.216.34:80")
	const seq = 0x3344_5566
	dev.in <- buildIPv4TCP(app, dst, header.TCPFlagSyn, seq)
	var synack []byte
	select {
	case synack = <-dev.out:
	case <-time.After(2 * time.Second):
		t.Fatal("等不到 SYN-ACK")
	}
	tcpH := header.TCP(header.IPv4(synack).Payload())
	dev.in <- buildIPv4TCPAck(app, dst, seq+1, tcpH.SequenceNumber()+1)
	for i := 0; i < 200 && h.dialed.Load() == 0; i++ {
		time.Sleep(5 * time.Millisecond)
	}
	if h.dialed.Load() == 0 {
		t.Fatal("Handler.DialTCP 没被调用")
	}
	peer := <-h.peer
	_ = peer.Close()
	time.Sleep(150 * time.Millisecond)

	closed := make(chan struct{})
	go func() {
		_ = tu.Close()
		close(closed)
	}()
	select {
	case <-closed:
	case <-time.After(3 * time.Second):
		t.Fatal("上游已关闭的连接存在时 Close 超时")
	}
}

// TestFakeIPAnswersAuxiliaryQTypes：fake-ip 下 HTTPS/SVCB 辅助查询直接回 NODATA，
// 不再落到真实上游等待超时；A/AAAA 行为保持不变。
func TestFakeIPAnswersAuxiliaryQTypes(t *testing.T) {
	tu := newTun(Config{
		MTU:         1500,
		Addr:        "198.18.0.1",
		PrefixLen:   16,
		FakeIP:      true,
		FakeIPRange: "198.19.0.0/16",
	}, &fakeHandler{}, newFakeDevice())
	dst := netip.MustParseAddrPort("198.18.0.2:53")

	for _, qtype := range []uint16{dnsx.TypeHTTPS, dnsx.TypeSVCB} {
		q := dnsx.NewQuery("ipv6.baidu.com", qtype)
		if q == nil {
			t.Fatalf("NewQuery type %d failed", qtype)
		}
		resp := tu.answerDNS(q, dst)
		if resp == nil {
			t.Fatalf("type %d 应返回空应答，实际为 nil", qtype)
		}
		if rc := dnsx.RCode(resp); rc != 0 {
			t.Fatalf("type %d RCODE = %d，想要 0", qtype, rc)
		}
		if ans := dnsx.Answers(resp); len(ans) != 0 {
			t.Fatalf("type %d 应无答案记录，实际 %d 条", qtype, len(ans))
		}
	}
}