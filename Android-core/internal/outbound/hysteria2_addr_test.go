package outbound

import "testing"

// 回归：hy2 域名节点曾因 SocksaddrFrom(ParseAddr(host), port) 丢失 FQDN，
// 客户端地址变成 ":35000"，每次拨号都在解析空域名并报 lookup : no such host。
func TestHY2ServerSocksaddrKeepsDomain(t *testing.T) {
	for _, tc := range []struct {
		host string
		port int
		want string
	}{
		{"pq.us1.globals-download.com", 35000, "pq.us1.globals-download.com:35000"},
		{"pq.hy.hk.yydjc.top", 443, "pq.hy.hk.yydjc.top:443"},
		{"67.159.48.147", 60000, "67.159.48.147:60000"},
	} {
		got := hy2ServerSocksaddr(tc.host, tc.port)
		if got.String() != tc.want {
			t.Fatalf("hy2ServerSocksaddr(%q,%d) = %q, want %q", tc.host, tc.port, got.String(), tc.want)
		}
	}
	if a := hy2ServerSocksaddr("pq.us1.globals-download.com", 35000); a.Fqdn != "pq.us1.globals-download.com" || !a.IsValid() {
		t.Fatalf("域名未保留在 Socksaddr: %+v", a)
	}
	if a := hy2ServerSocksaddr("67.159.48.147", 60000); !a.Addr.IsValid() || a.Addr.String() != "67.159.48.147" {
		t.Fatalf("IPv4 未保留在 Socksaddr: %+v", a)
	}
}

// 防御：空 host 直接报明确错误，不落入 ResolveCached("") 刷 0ms DNS 失败日志。
func TestHY2UDPAddrRejectsEmptyHost(t *testing.T) {
	h := &Hysteria2{tag: "test", server: "pq.us1.globals-download.com", port: 35000}
	if _, err := h.udpAddr(t.Context(), "", 35000); err == nil {
		t.Fatal("空域名应返回错误")
	}
}
