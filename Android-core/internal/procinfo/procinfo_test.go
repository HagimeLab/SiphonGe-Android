package procinfo

import (
	"net/netip"
	"testing"
)

func TestLookupConnPrefersConnLookupAndFallsBack(t *testing.T) {
	src := netip.MustParseAddrPort("198.18.0.1:41000")
	dst := netip.MustParseAddrPort("142.250.72.14:443")

	t.Cleanup(func() { SetLookup(nil, nil); SetConnLookup(nil) })

	// 仅注入单端点实现：LookupConn 应退回它。
	SetLookup(nil, func(a netip.AddrPort) (string, bool) {
		if a == src {
			return "legacy.udp", true
		}
		return "", false
	})
	if p, ok := LookupConn("udp", src, dst); !ok || p != "legacy.udp" {
		t.Fatalf("fallback udp = (%q,%v), want legacy.udp", p, ok)
	}

	// 注入四元组实现：优先使用，且能拿到 dst。
	var gotNet string
	var gotSrc, gotDst netip.AddrPort
	SetConnLookup(func(network string, s, d netip.AddrPort) (string, bool) {
		gotNet, gotSrc, gotDst = network, s, d
		if network == "tcp" && s == src && d == dst {
			return "com.example.app", true
		}
		return "", false
	})
	if p, ok := LookupConn("tcp", src, dst); !ok || p != "com.example.app" {
		t.Fatalf("conn lookup = (%q,%v), want com.example.app", p, ok)
	}
	if gotNet != "tcp" || gotSrc != src || gotDst != dst {
		t.Fatalf("args = (%q,%v,%v)", gotNet, gotSrc, gotDst)
	}

	// 四元组实现查不到（返回 false）时仍要退回单端点实现。
	if p, ok := LookupConn("udp", src, dst); !ok || p != "legacy.udp" {
		t.Fatalf("conn miss fallback = (%q,%v), want legacy.udp", p, ok)
	}

	// 都撤销后：Available=false 且查询失败。
	SetLookup(nil, nil)
	SetConnLookup(nil)
	if Available() {
		t.Fatal("Available() should be false after revoking both lookups")
	}
	if _, ok := LookupConn("tcp", src, dst); ok {
		t.Fatal("LookupConn should fail with no implementations")
	}
}
