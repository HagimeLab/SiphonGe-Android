package outbound

import (
	"context"
	"crypto/tls"
	"encoding/base64"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"strconv"
	"testing"
	"time"

	"github.com/HagimeLab/SiphonGe/internal/config"
)

// configProxy 把测试里的 map 拼成 config.Proxy（只填用得到的字段）。
func configProxy(t *testing.T, m map[string]any) config.Proxy {
	t.Helper()
	s := func(k string) string { v, _ := m[k].(string); return v }
	b, _ := m["skip-cert-verify"].(bool)
	port := 0
	switch v := m["port"].(type) {
	case int:
		port = v
	case int64:
		port = int(v)
	default:
		port, _ = strconv.Atoi(fmt.Sprint(m["port"]))
	}
	return config.Proxy{
		Name: s("name"), Type: s("type"), Server: s("server"), Port: port,
		Username: s("username"), Password: s("password"), Network: s("network"),
		SkipCertVerify: b,
	}
}

// startNaiveTestServer 起一个最小 naive 服务端：TLS + HTTP/2，只接受 CONNECT，
// 校验 Proxy-Authorization 后把流的两端对接给 echo 目标（这里直接把 body 原样回显，
// 等价于连到 echo 服务器）。
func startNaiveTestServer(t *testing.T, user, pass string) *httptest.Server {
	t.Helper()
	want := "Basic " + base64.StdEncoding.EncodeToString([]byte(user+":"+pass))
	h := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodConnect {
			http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
			return
		}
		if r.Header.Get("Proxy-Authorization") != want {
			http.Error(w, "proxy auth required", http.StatusProxyAuthRequired)
			return
		}
		if r.Header.Get("X-Padding") == "" {
			t.Errorf("缺少 X-Padding 头")
		}
		if r.ProtoMajor != 2 {
			t.Errorf("CONNECT 走的是 HTTP/%d，naive 需要 HTTP/2", r.ProtoMajor)
		}
		w.WriteHeader(http.StatusOK)
		if f, ok := w.(http.Flusher); ok {
			f.Flush()
		}
		// 逐块读 + 立即 Flush：Go 的 h2 服务端会攒响应体，不 flush 的话回显要等 handler 返回才发出
		buf := make([]byte, 4096)
		for {
			n, rerr := r.Body.Read(buf)
			if n > 0 {
				if _, werr := w.Write(buf[:n]); werr != nil {
					return
				}
				if f, ok := w.(http.Flusher); ok {
					f.Flush()
				}
			}
			if rerr != nil {
				return
			}
		}
	})
	srv := httptest.NewUnstartedServer(h)
	srv.EnableHTTP2 = true
	srv.TLS = &tls.Config{NextProtos: []string{"h2"}}
	srv.StartTLS()
	t.Cleanup(srv.Close)
	return srv
}

func TestNaiveConnectEcho(t *testing.T) {
	srv := startNaiveTestServer(t, "alice", "s3cret")
	host, portStr, _ := net.SplitHostPort(srv.Listener.Addr().String())
	port, _ := net.LookupPort("tcp", portStr)

	ob, err := New(configProxy(t, map[string]any{
		"name": "n1", "type": "naive", "server": host, "port": port,
		"username": "alice", "password": "s3cret", "skip-cert-verify": true,
	}))
	if err != nil {
		t.Fatal(err)
	}
	if ob.Kind() != "naive" {
		t.Fatalf("类型不对: %s", ob.Kind())
	}
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	conn, err := ob.Dial(ctx, "tcp", "example.com:443")
	if err != nil {
		t.Fatalf("拨号失败: %v", err)
	}
	defer conn.Close()
	_ = conn.SetDeadline(time.Now().Add(5 * time.Second))

	payload := []byte("hello naive over h2")
	if _, err := conn.Write(payload); err != nil {
		t.Fatalf("写失败: %v", err)
	}
	got := make([]byte, len(payload))
	if _, err := io.ReadFull(conn, got); err != nil {
		t.Fatalf("读失败: %v", err)
	}
	if string(got) != string(payload) {
		t.Fatalf("回显不一致: %q", got)
	}
}

func TestNaiveWrongPassword(t *testing.T) {
	srv := startNaiveTestServer(t, "alice", "right")
	host, portStr, _ := net.SplitHostPort(srv.Listener.Addr().String())
	port, _ := net.LookupPort("tcp", portStr)
	ob, err := New(configProxy(t, map[string]any{
		"name": "n1", "type": "naive", "server": host, "port": port,
		"username": "alice", "password": "wrong", "skip-cert-verify": true,
	}))
	if err != nil {
		t.Fatal(err)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	conn, err := ob.Dial(ctx, "tcp", "example.com:443")
	if err != nil {
		t.Fatalf("dial 不应失败（应答是异步的）: %v", err)
	}
	defer conn.Close()
	// 407 在后台 RoundTrip 里才会回来，Write/Read 都能看到错误
	if _, err := conn.Write([]byte("x")); err != nil {
		// pipe 写也可能直接返回错误，视时序而定
		return
	}
	_ = conn.SetDeadline(time.Now().Add(3 * time.Second))
	buf := make([]byte, 8)
	if _, err := conn.Read(buf); err == nil {
		t.Fatal("密码错误时应返回错误")
	}
}

func TestNaiveValidation(t *testing.T) {
	bad := []map[string]any{
		{"name": "a", "type": "naive", "server": "127.0.0.1", "port": 443, "password": "x"},                     // 缺 username
		{"name": "b", "type": "naive", "server": "127.0.0.1", "port": 443, "username": "u", "network": "h3"},    // h3 未实现
		{"name": "c", "type": "naive", "server": "127.0.0.1", "port": 443, "username": "u", "network": "weird"}, // 未知传输
	}
	for i, m := range bad {
		ob, err := New(configProxy(t, m))
		if err == nil {
			if _, ok := ob.(*Unsupported); !ok {
				t.Errorf("case %d 应返回 Unsupported，实际 %T", i, ob)
			}
			continue
		}
		if _, ok := ob.(*Unsupported); !ok {
			t.Errorf("case %d: 应包装成 Unsupported，实际 %T (%v)", i, ob, err)
		}
	}
	ob2, err := New(configProxy(t, map[string]any{
		"name": "ok", "type": "naive", "server": "127.0.0.1", "port": 443, "username": "u", "password": "p",
	}))
	if err != nil || ob2.Kind() != "naive" {
		t.Fatalf("合法 naive 配置应构造成功: %v", err)
	}
}
