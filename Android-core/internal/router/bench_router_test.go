package router

import (
	"strconv"
	"testing"
)

// PickKey 在 load-balance/consistent-hashing 下每条新连接都会走一次：
// 环缓存命中时应该只剩哈希 + 二分查找，不应该每次都重建成员指纹。
func BenchmarkPickKeyConsistentHash(b *testing.B) {
	g := lbGroup("A", "B", "C", "D", "E", "F", "G", "H")
	keys := make([]string, 256)
	for i := range keys {
		keys[i] = "host" + strconv.Itoa(i) + ".example.com"
	}
	b.ReportAllocs()
	b.ResetTimer()
	for i := 0; i < b.N; i++ {
		if g.PickKey(keys[i&255]) == "" {
			b.Fatal("空成员")
		}
	}
}

func BenchmarkLbHash(b *testing.B) {
	const s = "www.example.com"
	b.ReportAllocs()
	b.ResetTimer()
	for i := 0; i < b.N; i++ {
		if lbHash(s) == 0 {
			b.Fatal("哈希不应为 0")
		}
	}
}
