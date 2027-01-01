package outbound

import (
	"net/netip"
	"testing"
)

func BenchmarkAppendSocksAddrPort(b *testing.B) {
	ap := netip.MustParseAddrPort("1.2.3.4:443")
	dst := make([]byte, 0, 32)
	b.ReportAllocs()
	for i := 0; i < b.N; i++ {
		dst = appendSocksAddrPort(dst[:0], ap)
	}
	if len(dst) != 7 {
		b.Fatal("地址头长度不对")
	}
}

func BenchmarkAppendSocksAddrPortV6(b *testing.B) {
	ap := netip.MustParseAddrPort("[2001:db8::1]:443")
	dst := make([]byte, 0, 32)
	b.ReportAllocs()
	for i := 0; i < b.N; i++ {
		dst = appendSocksAddrPort(dst[:0], ap)
	}
	if len(dst) != 19 {
		b.Fatal("地址头长度不对")
	}
}

func BenchmarkAppendVMessAddrPort(b *testing.B) {
	ap := netip.MustParseAddrPort("1.2.3.4:443")
	dst := make([]byte, 0, 32)
	b.ReportAllocs()
	for i := 0; i < b.N; i++ {
		dst = appendVMessAddrPort(dst[:0], ap)
	}
	if len(dst) != 7 {
		b.Fatal("地址头长度不对")
	}
}

func BenchmarkParseSocksAddrBytes(b *testing.B) {
	hdr := appendSocksAddrPort(nil, netip.MustParseAddrPort("1.2.3.4:443"))
	b.ReportAllocs()
	for i := 0; i < b.N; i++ {
		if _, _, _, _, ok := parseSocksAddrBytes(hdr); !ok {
			b.Fatal("解析失败")
		}
	}
}

func BenchmarkAddrHeaderCacheGet(b *testing.B) {
	var c addrHeaderCache
	hdr, err := c.get("1.2.3.4:443", func(dst []byte, addr string) ([]byte, error) {
		return addrHeader(addr)
	})
	if err != nil || len(hdr) == 0 {
		b.Fatal("预热失败")
	}
	build := func(dst []byte, addr string) ([]byte, error) { return addrHeader(addr) }
	b.ReportAllocs()
	for i := 0; i < b.N; i++ {
		if _, err := c.get("1.2.3.4:443", build); err != nil {
			b.Fatal(err)
		}
	}
}
