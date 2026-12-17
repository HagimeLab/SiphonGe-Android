package dnsx

import (
	"context"
	stdtls "crypto/tls"
	"encoding/binary"
	"io"
	"net"
	"net/netip"
	"testing"
	"time"

	mhttp "github.com/metacubex/http"
	"github.com/metacubex/quic-go"
	"github.com/metacubex/quic-go/http3"
	mtls "github.com/metacubex/tls"
)

func TestParseSpecQUICSchemes(t *testing.T) {
	cases := []struct {
		raw, scheme, host string
		port              int
		path              string
	}{
		{"quic://dns.example", "quic", "dns.example", 853, ""},
		{"doq://dns.example:8853", "quic", "dns.example", 8853, ""},
		{"quic://1.1.1.1:853", "quic", "1.1.1.1", 853, ""},
		{"h3://dns.example/dns-query", "h3", "dns.example", 443, "/dns-query"},
		{"doh3://dns.example:8443/q", "h3", "dns.example", 8443, "/q"},
		{"h3://dns.example", "h3", "dns.example", 443, "/dns-query"},
	}
	for _, c := range cases {
		s, err := ParseSpec(c.raw)
		if err != nil {
			t.Fatalf("%s: %v", c.raw, err)
		}
		if s.Scheme != c.scheme || s.Host != c.host || s.Port != c.port || s.Path != c.path {
			t.Fatalf("%s: 解析结果 %+v，期望 scheme=%s host=%s port=%d path=%q", c.raw, s, c.scheme, c.host, c.port, c.path)
		}
		if !s.HasHost {
			t.Fatalf("%s: HasHost 应为 true", c.raw)
		}
	}
	if _, err := ParseSpec("quic://"); err == nil {
		t.Fatal("缺主机名应报错")
	}
	if _, err := ParseSpec("quic://dns.example:99999"); err == nil {
		t.Fatal("端口越界应报错")
	}
}

func quicCertFrom(t *testing.T, std stdtls.Certificate, alpn string) *mtls.Config {
	t.Helper()
	return &mtls.Config{
		Certificates: []mtls.Certificate{{Certificate: std.Certificate, PrivateKey: std.PrivateKey}},
		NextProtos:   []string{alpn},
		MinVersion:   mtls.VersionTLS13,
	}
}

// 起一个假 DoQ 服务端：每条双向流读 2 字节长度前缀的查询，回长度前缀的应答。
func startTestDoQServer(t *testing.T, cert stdtls.Certificate) string {
	t.Helper()
	ln, err := quic.ListenAddr("127.0.0.1:0", quicCertFrom(t, cert, "doq"), &quic.Config{MaxIdleTimeout: 5 * time.Second})
	if err != nil {
		t.Fatalf("ListenAddr: %v", err)
	}
	t.Cleanup(func() { _ = ln.Close() })
	go func() {
		for {
			conn, err := ln.Accept(context.Background())
			if err != nil {
				return
			}
			go func(conn *quic.Conn) {
				for {
					st, err := conn.AcceptStream(context.Background())
					if err != nil {
						return
					}
					go func(st *quic.Stream) {
						defer st.Close()
						var lb [2]byte
						if _, err := io.ReadFull(st, lb[:]); err != nil {
							return
						}
						n := int(binary.BigEndian.Uint16(lb[:]))
						if n < 12 || n > 4096 {
							return
						}
						q := make([]byte, n)
						if _, err := io.ReadFull(st, q); err != nil {
							return
						}
						resp := answerWith("7.7.7.7", 60)(q)
						out := make([]byte, 2+len(resp))
						binary.BigEndian.PutUint16(out[:2], uint16(len(resp)))
						copy(out[2:], resp)
						_, _ = st.Write(out)
					}(st)
				}
			}(conn)
		}
	}()
	return ln.Addr().String()
}

func TestDoQUpstream(t *testing.T) {
	cert, pool := testCert(t)
	old := testRootCAs
	testRootCAs = pool
	t.Cleanup(func() { testRootCAs = old })

	addr := startTestDoQServer(t, cert)
	e := New(Config{Nameservers: []string{"quic://" + addr}}, Deps{})
	resp, src := resolveA(t, e, "doq.example")
	if src != SourceUpstream {
		t.Fatalf("来源应为 upstream，得到 %v", src)
	}
	if got := answersIPs(resp); len(got) != 1 || got[0] != "7.7.7.7" {
		t.Fatalf("DoQ 上游应答不对: %v", got)
	}

	// 别名 doq:// 走同一条路径
	e2 := New(Config{Nameservers: []string{"doq://" + addr}}, Deps{})
	resp2, _ := resolveA(t, e2, "doq-alias.example")
	if got := answersIPs(resp2); len(got) != 1 || got[0] != "7.7.7.7" {
		t.Fatalf("doq:// 别名应答不对: %v", got)
	}
}

func TestH3Upstream(t *testing.T) {
	cert, pool := testCert(t)
	old := testRootCAs
	testRootCAs = pool
	t.Cleanup(func() { testRootCAs = old })

	ln, err := quic.ListenAddr("127.0.0.1:0", quicCertFrom(t, cert, "h3"), &quic.Config{MaxIdleTimeout: 5 * time.Second})
	if err != nil {
		t.Fatalf("ListenAddr: %v", err)
	}
	t.Cleanup(func() { _ = ln.Close() })
	srv := &http3.Server{
		Handler: mhttp.HandlerFunc(func(w mhttp.ResponseWriter, r *mhttp.Request) {
			if r.Method != mhttp.MethodPost {
				w.WriteHeader(405)
				return
			}
			q, _ := io.ReadAll(io.LimitReader(r.Body, 4096))
			w.Header().Set("Content-Type", "application/dns-message")
			_, _ = w.Write(answerWith("8.8.8.8", 60)(q))
		}),
		TLSConfig: quicCertFrom(t, cert, "h3"),
	}
	go func() { _ = srv.ServeListener(ln) }()
	t.Cleanup(func() { _ = srv.Close() })

	addr := ln.Addr().String()
	e := New(Config{Nameservers: []string{"h3://" + addr + "/dns-query"}}, Deps{})
	resp, src := resolveA(t, e, "doh3.example")
	if src != SourceUpstream {
		t.Fatalf("来源应为 upstream，得到 %v", src)
	}
	if got := answersIPs(resp); len(got) != 1 || got[0] != "8.8.8.8" {
		t.Fatalf("DoH3 上游应答不对: %v", got)
	}
}

// ALPN 不匹配（服务端只说 "other"）时 DoQ 必须在握手阶段快速失败返回 nil，不能挂到超时。
func TestDoQUpstreamALPNMismatchFailsFast(t *testing.T) {
	cert, pool := testCert(t)
	old := testRootCAs
	testRootCAs = pool
	t.Cleanup(func() { testRootCAs = old })

	ln, err := quic.ListenAddr("127.0.0.1:0", quicCertFrom(t, cert, "other"), &quic.Config{MaxIdleTimeout: 2 * time.Second})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = ln.Close() })
	go func() {
		for {
			c, err := ln.Accept(context.Background())
			if err != nil {
				return
			}
			_ = c.CloseWithError(0, "")
		}
	}()
	port := ln.Addr().(*net.UDPAddr).Port
	u := &upstream{
		spec:  Spec{Scheme: "quic", Host: "127.0.0.1", Port: port, HasHost: true},
		addrs: []netip.Addr{netip.MustParseAddr("127.0.0.1")},
	}
	q := NewQuery("alpn-mismatch.example", TypeA)
	if q == nil {
		t.Fatal("造查询失败")
	}
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
	defer cancel()
	start := time.Now()
	if resp := u.exchangeDoQ(ctx, q); resp != nil {
		t.Fatalf("ALPN 不匹配不应拿到应答: %d 字节", len(resp))
	}
	if d := time.Since(start); d > 1500*time.Millisecond {
		t.Fatalf("ALPN 不匹配应在握手阶段立刻失败，实际耗时 %v", d)
	}
}
