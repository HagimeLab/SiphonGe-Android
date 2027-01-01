package dnsx

import (
	"context"
	"net"
	"net/netip"
	"testing"
)

func benchAnswer() []byte {
	q := NewQuery("www.example.com", TypeA)
	qq, _ := ParseQuestion(q)
	return BuildAnswer(q, qq, []netip.Addr{netip.MustParseAddr("93.184.216.34")}, 60)
}

func BenchmarkParseQuestion(b *testing.B) {
	q := NewQuery("www.example.com", TypeA)
	b.ReportAllocs()
	for i := 0; i < b.N; i++ {
		if _, ok := ParseQuestion(q); !ok {
			b.Fatal("解析失败")
		}
	}
}

func BenchmarkMinTTL(b *testing.B) {
	resp := benchAnswer()
	b.ReportAllocs()
	for i := 0; i < b.N; i++ {
		if MinTTL(resp) == 0 {
			b.Fatal("TTL 为 0")
		}
	}
}

func BenchmarkWithTxID(b *testing.B) {
	q := NewQuery("www.example.com", TypeA)
	resp := benchAnswer()
	b.ReportAllocs()
	for i := 0; i < b.N; i++ {
		if len(WithTxID(resp, q)) == 0 {
			b.Fatal("空应答")
		}
	}
}

func BenchmarkWithTxIDInto(b *testing.B) {
	q := NewQuery("www.example.com", TypeA)
	resp := benchAnswer()
	dst := make([]byte, 0, 512)
	b.ReportAllocs()
	for i := 0; i < b.N; i++ {
		dst = WithTxIDInto(dst[:0], resp, q)
	}
}

func BenchmarkForEachAnswerIP(b *testing.B) {
	resp := benchAnswer()
	b.ReportAllocs()
	for i := 0; i < b.N; i++ {
		n := 0
		forEachAnswerIP(resp, func(netip.Addr) bool {
			n++
			return false
		})
		if n != 1 {
			b.Fatal("IP 数不对")
		}
	}
}

func BenchmarkBuildAnswer(b *testing.B) {
	q := NewQuery("www.example.com", TypeA)
	qq, _ := ParseQuestion(q)
	ips := []netip.Addr{netip.MustParseAddr("93.184.216.34")}
	b.ReportAllocs()
	for i := 0; i < b.N; i++ {
		_ = BuildAnswer(q, qq, ips, 60)
	}
}

func BenchmarkResolveCacheHit(b *testing.B) {
	pc, err := net.ListenPacket("udp", "127.0.0.1:0")
	if err != nil {
		b.Fatal(err)
	}
	defer pc.Close()
	go func() {
		buf := make([]byte, 4096)
		for {
			n, addr, err := pc.ReadFrom(buf)
			if err != nil {
				return
			}
			q := append([]byte(nil), buf[:n]...)
			if qq, ok := ParseQuestion(q); ok {
				_, _ = pc.WriteTo(BuildAnswer(q, qq, []netip.Addr{netip.MustParseAddr("1.2.3.4")}, 60), addr)
			}
		}
	}()
	e := New(Config{Nameservers: []string{pc.LocalAddr().String()}}, Deps{})
	q := NewQuery("cache.example.com", TypeA)
	if resp, src := e.Resolve(context.Background(), q, netip.MustParseAddrPort("1.1.1.1:53")); resp == nil || src == SourceFail {
		b.Fatalf("预热缓存失败: %v", src)
	}
	b.ReportAllocs()
	b.ResetTimer()
	for i := 0; i < b.N; i++ {
		if _, src := e.Resolve(context.Background(), q, netip.MustParseAddrPort("1.1.1.1:53")); src != SourceCache {
			b.Fatalf("应命中缓存，来源 %v", src)
		}
	}
}
