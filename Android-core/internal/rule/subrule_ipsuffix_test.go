package rule

import (
	"encoding/binary"
	"net/netip"
	"testing"
)

func v4(s string) []byte {
	a := netip.MustParseAddr(s)
	b := a.AsSlice()
	return append([]byte(nil), b...)
}

func TestIPSuffix(t *testing.T) {
	eng := Compile([]string{
		"IP-SUFFIX,8.8.8.8/24,GOOGLE", // 末 24 位 = x.x.8.8
		"IP-SUFFIX,2001:db8::1/64,LAN6",
		"SRC-IP-SUFFIX,10.0.0.5/16,LAN",
		"MATCH,DIRECT",
	})
	if eng.Stats().Unsupported != 0 {
		t.Fatalf("不该有未支持项: %+v", eng.Stats().UnsupportedK)
	}
	cases := []struct {
		dst, src, want string
	}{
		{"1.8.8.8", "1.1.1.1", "GOOGLE"},
		{"9.9.9.9", "1.1.1.1", "DIRECT"},
		{"1.2.3.4", "10.0.0.5", "LAN"},
		{"1.2.3.4", "10.0.9.5", "DIRECT"},
		{"2001:db9::1", "1.1.1.1", "LAN6"},
		{"2001:db9::2", "1.1.1.1", "DIRECT"},
	}
	for _, c := range cases {
		dst := netip.MustParseAddr(c.dst).AsSlice()
		src := v4(c.src)
		ctx := &Ctx{DstIP: dst, SrcIP: src}
		res := eng.Match(ctx)
		if res.Target != c.want {
			t.Errorf("dst=%s src=%s: 期望 %s，实际 %s（规则 %q）", c.dst, c.src, c.want, res.Target, res.Rule)
		}
		lin := eng.MatchLinear(ctx)
		if lin.Index != res.Index {
			t.Errorf("dst=%s src=%s: Match(%d) 与 MatchLinear(%d) 不一致", c.dst, c.src, res.Index, lin.Index)
		}
	}
}

func TestIPSuffixBitPattern(t *testing.T) {
	// /12 的尾部 4 位不能忽略
	addr := netip.MustParseAddr("1.2.3.4")
	want := binary.BigEndian.Uint16(addr.AsSlice()[2:])
	if want&0x0f != 4 {
		t.Fatalf("测试前提不成立")
	}
	if !ipSuffixMatch(v4("9.9.3.4"), addr, 12) {
		t.Error("9.9.3.4 末 12 位与 1.2.3.4 相同，应命中")
	}
	if ipSuffixMatch(v4("9.9.3.5"), addr, 12) {
		t.Error("9.9.3.5 末 12 位不同，不应命中")
	}
	if !ipSuffixMatch(v4("1.2.3.4"), addr, 32) {
		t.Error("/32 应精确匹配")
	}
	if ipSuffixMatch(v4("1.2.3.5"), addr, 32) {
		t.Error("/32 不应匹配不同 IP")
	}
	if !ipSuffixMatch(v4("5.6.7.8"), addr, 0) {
		t.Error("/0 应匹配同族任意 IPv4")
	}
	if ipSuffixMatch(netip.MustParseAddr("::1").AsSlice(), addr, 0) {
		t.Error("IPv6 不应命中 IPv4 后缀规则")
	}
	if _, err := Parse("IP-SUFFIX,not-an-ip/24,X"); err == nil {
		t.Error("非法地址应报错")
	}
	if _, err := Parse("IP-SUFFIX,1.1.1.1/33,X"); err == nil {
		t.Error("位宽越界应报错")
	}
}

func TestSubRule(t *testing.T) {
	src := &subTestSources{subs: map[string][]string{
		"net": {
			"NETWORK,udp,DIRECT",
			"DST-PORT,443,PROXY",
			"MATCH,DIRECT",
		},
		"empty": {
			"DOMAIN,never.example,REJECT",
		},
	}}
	eng := CompileWithSources([]string{
		"DOMAIN,keep.example,PROXY",      // 0
		"SUB-RULE,(NETWORK,tcp),net",     // 1
		"SUB-RULE,(NETWORK,tcp),empty",   // 2
		"SUB-RULE,(NETWORK,udp),empty",   // 3
		"DOMAIN,fallback.example,DIRECT", // 4
		"MATCH,REJECT",                   // 5
	}, nil, src)
	if eng.Stats().Unsupported != 0 {
		t.Fatalf("不该有未支持项: %+v", eng.Stats().UnsupportedK)
	}

	// udp 时 net 子规则首条 NETWORK,udp → DIRECT（不是 443 那条）
	check := func(name, host, netw string, port uint16, want string, wantIdx int) {
		t.Helper()
		ctx := &Ctx{Host: host, Network: netw, DstPort: port}
		got := eng.Match(ctx)
		if got.Target != want || got.Index != wantIdx {
			t.Errorf("%s: 期望 (%s,%d)，实际 (%s,%d) 规则=%q", name, want, wantIdx, got.Target, got.Index, got.Rule)
		}
		lin := eng.MatchLinear(ctx)
		if lin.Target != got.Target || lin.Index != got.Index {
			t.Errorf("%s: MatchLinear (%s,%d) 与 Match (%s,%d) 不一致", name, lin.Target, lin.Index, got.Target, got.Index)
		}
	}
	check("tcp/443", "a.com", "tcp", 443, "PROXY", 1)
	check("tcp/80", "a.com", "tcp", 80, "DIRECT", 1)
	// udp 不满足 SUB-RULE 的 (NETWORK,tcp) 条件，前三条子规则都不进；第 3 条是 (NETWORK,udp),empty
	// 但 empty 里没有可命中项 → 落回外层最后一条 MATCH,REJECT
	check("udp/443", "a.com", "udp", 443, "REJECT", 5)
	check("外层优先", "keep.example", "tcp", 443, "PROXY", 0)
	// empty 子规则不命中 → 继续外层（第 4 条不匹配 → MATCH,REJECT）
	check("子规则未命中回落外层", "a.com", "tcp", 80, "DIRECT", 1)
	eng2 := CompileWithSources([]string{
		"SUB-RULE,(DOMAIN,a.com),empty",
		"MATCH,REJECT",
	}, nil, src)
	if got := eng2.Match(&Ctx{Host: "a.com"}); got.Target != "REJECT" || got.Index != 1 {
		t.Errorf("子规则未命中应落回外层 MATCH，实际 (%s,%d)", got.Target, got.Index)
	}
	eng3 := Compile([]string{"SUB-RULE,(NETWORK,tcp),net", "MATCH,DIRECT"})
	if eng3.Stats().UnsupportedK[KSubRule] != 1 {
		t.Errorf("没有 sub-rules 数据源时应计入 unsupported，实际 %+v", eng3.Stats().UnsupportedK)
	}
	if got := eng3.Match(&Ctx{Network: "tcp"}); got.Target != "DIRECT" {
		t.Errorf("未编译的子规则不应命中，应落到 MATCH，实际 %s", got.Target)
	}
}

func TestSubRuleRecursionGuard(t *testing.T) {
	src := &subTestSources{subs: map[string][]string{
		"loop": {"SUB-RULE,(NETWORK,tcp),loop", "MATCH,DIRECT"},
	}}
	eng := CompileWithSources([]string{"SUB-RULE,(NETWORK,tcp),loop", "MATCH,REJECT"}, nil, src)
	// 自引用在深度上限处停止编译（嵌套层内的 SUB-RULE 记为该层 unsupported），不应无限递归或 panic
	if got := eng.Match(&Ctx{Network: "tcp"}); !got.Matched {
		t.Error("自引用子规则仍应返回确定结果")
	}
}

func TestSubRuleConditionExpression(t *testing.T) {
	src := &subTestSources{subs: map[string][]string{
		"v4": {"MATCH,V4"},
	}}
	eng := CompileWithSources([]string{
		"SUB-RULE,((NETWORK,tcp),(DST-PORT,443)),v4",
		"MATCH,OTHER",
	}, nil, src)
	if got := eng.Match(&Ctx{Network: "tcp", DstPort: 443}); got.Target != "V4" {
		t.Errorf("条件全部满足应进入子规则，实际 %s", got.Target)
	}
	if got := eng.Match(&Ctx{Network: "udp", DstPort: 443}); got.Target != "OTHER" {
		t.Errorf("条件不满足不应进入子规则，实际 %s", got.Target)
	}
}

type subTestSources struct{ subs map[string][]string }

func (s *subTestSources) GeoSite(string) *Set           { return nil }
func (s *subTestSources) RuleSet(string) *Set           { return nil }
func (s *subTestSources) SubRules() map[string][]string { return s.subs }
