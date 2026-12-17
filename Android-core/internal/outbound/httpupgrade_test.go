package outbound

import (
	"bufio"
	"context"
	"io"
	"net"
	"net/http"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/HagimeLab/SiphonGe/internal/config"
)

// fakeUpgradeServer 模拟 Xray / sing-box 的 HTTPUpgrade 服务端：
// 读完请求头后回 101 + 空行，紧接着就发服务端早期数据（EARLY），然后原样回显。
type fakeUpgradeServer struct {
	ln     net.Listener
	mu     sync.Mutex
	reqRaw string
	path   string
	host   string
	hdrs   map[string]string
}

func newFakeUpgradeServer(t *testing.T) *fakeUpgradeServer {
	t.Helper()
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	s := &fakeUpgradeServer{ln: ln}
	go func() {
		for {
			c, err := ln.Accept()
			if err != nil {
				return
			}
			go s.handle(c)
		}
	}()
	t.Cleanup(func() { ln.Close() })
	return s
}

func (s *fakeUpgradeServer) handle(c net.Conn) {
	defer c.Close()
	br := bufio.NewReader(c)
	var head strings.Builder
	line, err := br.ReadString('\n')
	if err != nil {
		return
	}
	head.WriteString(line)
	var reqPath, reqHost string
	if f := strings.Fields(line); len(f) >= 2 {
		reqPath = f[1]
	}
	hdrs := map[string]string{}
	for {
		h, herr := br.ReadString('\n')
		if herr != nil {
			return
		}
		head.WriteString(h)
		if h == "\r\n" || h == "\n" {
			break
		}
		if i := strings.Index(h, ":"); i > 0 {
			k := strings.ToLower(strings.TrimSpace(h[:i]))
			v := strings.TrimSpace(h[i+1:])
			hdrs[k] = v
			if k == "host" {
				reqHost = v
			}
		}
	}
	s.mu.Lock()
	s.reqRaw, s.path, s.host, s.hdrs = head.String(), reqPath, reqHost, hdrs
	s.mu.Unlock()
	if reqPath == "/reject" {
		_, _ = io.WriteString(c, "HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nno")
		return
	}
	if reqPath == "/notfound" {
		_, _ = io.WriteString(c, "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n")
		return
	}
	// 101 与早期数据同一批写出：专门打客户端"响应头之后的缓冲被丢掉"的坑
	_, _ = io.WriteString(c, "HTTP/1.1 101 Switching Protocols\r\nConnection: Upgrade\r\nUpgrade: websocket\r\n\r\nEARLY")
	_, _ = io.Copy(c, br)
}

func TestDialHTTPUpgradeHandshakeAndEarlyData(t *testing.T) {
	srv := newFakeUpgradeServer(t)
	raw, err := net.DialTimeout("tcp", srv.ln.Addr().String(), 3*time.Second)
	if err != nil {
		t.Fatal(err)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	conn, err := dialHTTPUpgrade(ctx, raw, "edge.example.com", "/up?ed=2048", http.Header{
		"X-Custom": []string{"v1"},
		"Host":     []string{"must-be-ignored.example"},
	})
	if err != nil {
		t.Fatalf("dialHTTPUpgrade: %v", err)
	}
	defer conn.Close()
	_ = conn.SetDeadline(time.Now().Add(3 * time.Second))

	// 早期数据必须第一个读到
	buf := make([]byte, 5)
	if _, err := io.ReadFull(conn, buf); err != nil || string(buf) != "EARLY" {
		t.Fatalf("早期数据丢失: %q err=%v", buf, err)
	}
	// 升级后的字节流是裸流：写什么回什么（没有 WS 帧/掩码）
	if _, err := conn.Write([]byte("ping-through-upgrade")); err != nil {
		t.Fatal(err)
	}
	got := make([]byte, len("ping-through-upgrade"))
	if _, err := io.ReadFull(conn, got); err != nil || string(got) != "ping-through-upgrade" {
		t.Fatalf("回显不对: %q err=%v", got, err)
	}

	srv.mu.Lock()
	defer srv.mu.Unlock()
	if srv.path != "/up?ed=2048" {
		t.Fatalf("请求路径 = %q", srv.path)
	}
	if srv.host != "edge.example.com" {
		t.Fatalf("Host 头 = %q（自定义头里的 Host 不应覆盖它）", srv.host)
	}
	if srv.hdrs["connection"] != "Upgrade" || srv.hdrs["upgrade"] != "websocket" {
		t.Fatalf("升级头缺失: %v", srv.hdrs)
	}
	if srv.hdrs["x-custom"] != "v1" {
		t.Fatalf("自定义头缺失: %v", srv.hdrs)
	}
	if n := strings.Count(strings.ToLower(srv.reqRaw), "host:"); n != 1 {
		t.Fatalf("Host 头应恰好出现 1 次，实际 %d\n%s", n, srv.reqRaw)
	}
}

func TestDialHTTPUpgradeRejectsNon101(t *testing.T) {
	srv := newFakeUpgradeServer(t)
	for _, path := range []string{"/reject", "/notfound"} {
		raw, err := net.DialTimeout("tcp", srv.ln.Addr().String(), 3*time.Second)
		if err != nil {
			t.Fatal(err)
		}
		conn, err := dialHTTPUpgrade(context.Background(), raw, "h.example", path, nil)
		if err == nil {
			conn.Close()
			t.Fatalf("%s: 非 101 响应不应成功", path)
		}
		if !strings.Contains(err.Error(), "未升级") {
			t.Fatalf("%s: 错误信息应说明未升级，实际 %v", path, err)
		}
		raw.Close()
	}
}

func TestHTTPUpgradeConfigParsingAndConstructors(t *testing.T) {
	yaml := `
proxies:
  - name: vless-upg
    type: vless
    server: 1.2.3.4
    port: 443
    uuid: 11111111-2222-3333-4444-555555555555
    tls: true
    network: httpupgrade
    ws-opts:
      path: /vl-up
      headers:
        Host: cdn.example.com
  - name: vmess-upg-xray
    type: vmess
    server: 1.2.3.5
    port: 443
    uuid: 11111111-2222-3333-4444-555555555555
    alterId: 0
    cipher: auto
    tls: true
    network: ws
    httpupgradeSettings:
      path: /vm-up
      host: edge.example.com
  - name: trojan-upg-mihomo
    type: trojan
    server: 1.2.3.6
    port: 443
    password: pw
    skip-cert-verify: true
    network: ws
    ws-opts:
      path: /tj-up
      v2ray-http-upgrade: true
      headers:
        Host: tj.example.com
  - name: trojan-grpc
    type: trojan
    server: 1.2.3.7
    port: 443
    password: pw
    network: grpc
    grpc-opts:
      grpc-service-name: tun-svc
  - name: trojan-h2
    type: trojan
    server: 1.2.3.8
    port: 443
    password: pw
    network: h2
    h2-opts:
      path: /tj-h2
      host:
        - h2.example.com
`
	cfg, err := config.Parse([]byte(yaml))
	if err != nil {
		t.Fatalf("config.Parse: %v", err)
	}
	byName := map[string]config.Proxy{}
	for _, p := range cfg.Proxies {
		byName[p.Name] = p
	}
	wantNet := map[string]string{
		"vless-upg": "httpupgrade", "vmess-upg-xray": "httpupgrade",
		"trojan-upg-mihomo": "httpupgrade", "trojan-grpc": "grpc", "trojan-h2": "h2",
	}
	for name, wn := range wantNet {
		p, ok := byName[name]
		if !ok {
			t.Fatalf("缺少节点 %s", name)
		}
		if p.Network != wn {
			t.Fatalf("%s: network=%q，期望 %q", name, p.Network, wn)
		}
		a, err := New(p)
		if err != nil {
			t.Fatalf("%s: New: %v", name, err)
		}
		if u, ok := a.(*Unsupported); ok {
			t.Fatalf("%s: 被当成 Unsupported: %s", name, u.Reason())
		}
	}
	// 检查字段确实落到了出站里
	if v := mustVLESS(t, byName["vless-upg"]); v.wsPath != "/vl-up" || v.wsHost != "cdn.example.com" {
		t.Fatalf("vless httpupgrade 参数没解析对: path=%q host=%q", v.wsPath, v.wsHost)
	}
	if m := mustVMess(t, byName["vmess-upg-xray"]); m.wsPath != "/vm-up" || m.wsHost != "edge.example.com" {
		t.Fatalf("vmess httpupgrade 参数没解析对: path=%q host=%q", m.wsPath, m.wsHost)
	}
	if tj := mustTrojan(t, byName["trojan-upg-mihomo"]); tj.network != "httpupgrade" || tj.wsPath != "/tj-up" || tj.wsHost != "tj.example.com" {
		t.Fatalf("trojan httpupgrade 参数没解析对: net=%q path=%q host=%q", tj.network, tj.wsPath, tj.wsHost)
	}
	if tj := mustTrojan(t, byName["trojan-grpc"]); tj.grpcName != "tun-svc" {
		t.Fatalf("trojan grpc serviceName=%q", tj.grpcName)
	}
	if tj := mustTrojan(t, byName["trojan-h2"]); tj.h2Path != "/tj-h2" || len(tj.h2Host) != 1 || tj.h2Host[0] != "h2.example.com" {
		t.Fatalf("trojan h2 参数没解析对: path=%q host=%v", tj.h2Path, tj.h2Host)
	}
}

func mustVLESS(t *testing.T, p config.Proxy) *VLESS {
	t.Helper()
	ob, err := New(p)
	if err != nil {
		t.Fatal(err)
	}
	v, ok := ob.(*VLESS)
	if !ok {
		t.Fatalf("期望 *VLESS，得到 %T", ob)
	}
	return v
}

func mustVMess(t *testing.T, p config.Proxy) *VMess {
	t.Helper()
	ob, err := New(p)
	if err != nil {
		t.Fatal(err)
	}
	v, ok := ob.(*VMess)
	if !ok {
		t.Fatalf("期望 *VMess，得到 %T", ob)
	}
	return v
}

func mustTrojan(t *testing.T, p config.Proxy) *Trojan {
	t.Helper()
	ob, err := New(p)
	if err != nil {
		t.Fatal(err)
	}
	v, ok := ob.(*Trojan)
	if !ok {
		if u, ok2 := ob.(*Unsupported); ok2 {
			t.Fatalf("trojan 被拒绝: %s", u.Reason())
		}
		t.Fatalf("期望 *Trojan，得到 %T", ob)
	}
	return v
}

func TestTrojanRejectsUnknownTransport(t *testing.T) {
	_, err := NewTrojan(config.Proxy{
		Name: "t", Type: "trojan", Server: "1.2.3.4", Port: 443, Password: "p",
		Network: "kcp", Raw: map[string]any{},
	})
	if err == nil || !strings.Contains(err.Error(), "未实现") {
		t.Fatalf("未知传输应报错，实际 %v", err)
	}
}
