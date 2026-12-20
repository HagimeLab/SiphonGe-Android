package router

import (
	"testing"

	"github.com/HagimeLab/SiphonGe/internal/outbound"
)

func TestNodeCountry(t *testing.T) {
	cases := []struct {
		name string
		want string
	}{
		{"🇯🇵AWS日本09 | 电信移动联通推荐", "JP"},
		{"🇸🇬新加坡01-0.1倍", "SG"},
		{"🇺🇸美国圣何塞01-0.1倍", "US"},
		{"🇭🇰香港HKT | 高速专线-hy2", "HK"},
		{"🇹🇼台湾 | 避免晚高峰使用", "TW"},
		{"日本东京01-0.1倍", "JP"},
		{"新加坡 | 高速专线", "SG"},
		{"美国洛杉矶08 | 三网推荐", "US"},
		{"剩余流量：35.81 GB", ""},
		{"DIRECT", ""},
	}
	for _, tc := range cases {
		if got := nodeCountry(tc.name); got != tc.want {
			t.Errorf("nodeCountry(%q) = %q, want %q", tc.name, got, tc.want)
		}
	}
}

func TestRestoreStartupSelectionPrefersPreviousNode(t *testing.T) {
	main := &Group{Name: "🚀节点选择", Type: "select", Members: []string{"auto", "🇯🇵日本01", "🇯🇵日本02", "🇸🇬新加坡01"}}
	auto := &Group{Name: "auto", Type: "url-test", Members: []string{"🇯🇵日本01", "🇯🇵日本02", "🇸🇬新加坡01"}}
	r, s := testRouter(main, auto)
	s.nodes = map[string]outbound.Outbound{
		"🇯🇵日本01": nil, "🇯🇵日本02": nil, "🇸🇬新加坡01": nil,
	}
	s.order = []string{main.Name, auto.Name}
	r.cur.Store(s)

	r.RestoreStartupSelection(main.Name, "🇯🇵日本02", "🇯🇵日本02")
	if got := main.Pick(); got != "🇯🇵日本02" {
		t.Fatalf("主选择组应恢复关闭前选中的节点，实际 %q", got)
	}
	if got := auto.Pick(); got != "🇯🇵日本02" {
		t.Fatalf("自动组应预置关闭前节点，实际 %q", got)
	}

	// 同轮探测后：即使新加坡更快，启动首轮也要优先关闭前选中的日本 02。
	mark(r, "🇯🇵日本02", 300, true)
	mark(r, "🇯🇵日本01", 200, true)
	mark(r, "🇸🇬新加坡01", 20, true)
	r.applyHealth(s)
	if got := auto.Pick(); got != "🇯🇵日本02" {
		t.Fatalf("启动首轮应优先关闭前节点，实际 %q", got)
	}
	if got := main.Pick(); got != "🇯🇵日本02" {
		t.Fatalf("主选择组存活时不应被替换，实际 %q", got)
	}
}

func TestStartupFallbackSameCountryThenOther(t *testing.T) {
	main := &Group{Name: "🚀节点选择", Type: "select", Members: []string{"auto", "🇯🇵日本01", "🇯🇵日本02", "🇸🇬新加坡01", "🇺🇸美国01"}}
	auto := &Group{Name: "auto", Type: "url-test", Members: []string{"🇯🇵日本01", "🇯🇵日本02", "🇸🇬新加坡01", "🇺🇸美国01"}}
	r, s := testRouter(main, auto)
	s.nodes = map[string]outbound.Outbound{
		"🇯🇵日本01": nil, "🇯🇵日本02": nil, "🇸🇬新加坡01": nil, "🇺🇸美国01": nil,
	}
	s.order = []string{main.Name, auto.Name}
	r.cur.Store(s)

	r.RestoreStartupSelection(main.Name, "🇯🇵日本02", "🇯🇵日本02")
	mark(r, "🇯🇵日本02", 0, false) // 上次节点不可用
	mark(r, "🇯🇵日本01", 300, true)
	mark(r, "🇸🇬新加坡01", 20, true)
	mark(r, "🇺🇸美国01", 30, true)
	r.applyHealth(s)

	if got := main.Pick(); got != "🇯🇵日本01" {
		t.Fatalf("上次节点不可用时应先切到同国家存活节点，实际 %q", got)
	}
	if got := auto.Pick(); got != "🇯🇵日本01" {
		t.Fatalf("自动组应优先同国家存活节点（即使更慢），实际 %q", got)
	}
}

func TestStartupFallbackOtherCountryWhenSameCountryDead(t *testing.T) {
	main := &Group{Name: "🚀节点选择", Type: "select", Members: []string{"auto", "🇯🇵日本01", "🇯🇵日本02", "🇸🇬新加坡01", "🇺🇸美国01"}}
	auto := &Group{Name: "auto", Type: "url-test", Members: []string{"🇯🇵日本01", "🇯🇵日本02", "🇸🇬新加坡01", "🇺🇸美国01"}}
	r, s := testRouter(main, auto)
	s.nodes = map[string]outbound.Outbound{
		"🇯🇵日本01": nil, "🇯🇵日本02": nil, "🇸🇬新加坡01": nil, "🇺🇸美国01": nil,
	}
	s.order = []string{main.Name, auto.Name}
	r.cur.Store(s)

	r.RestoreStartupSelection(main.Name, "🇯🇵日本02", "🇯🇵日本02")
	mark(r, "🇯🇵日本01", 0, false)
	mark(r, "🇯🇵日本02", 0, false)
	mark(r, "🇸🇬新加坡01", 20, true)
	mark(r, "🇺🇸美国01", 80, true)
	r.applyHealth(s)

	if got := main.Pick(); got != "🇸🇬新加坡01" {
		t.Fatalf("同国家全挂时应切到其他国家最快存活节点，实际 %q", got)
	}
	if got := auto.Pick(); got != "🇸🇬新加坡01" {
		t.Fatalf("自动组同国家全挂时应选其他国家最快节点，实际 %q", got)
	}
}

func TestStartupEarlyPromoteKeepsPreferenceForFinalRound(t *testing.T) {
	main := &Group{Name: "🚀节点选择", Type: "select", Members: []string{"auto", "🇯🇵日本01", "🇯🇵日本02", "🇸🇬新加坡01"}}
	auto := &Group{Name: "auto", Type: "url-test", Members: []string{"🇯🇵日本01", "🇯🇵日本02", "🇸🇬新加坡01"}}
	r, s := testRouter(main, auto)
	s.nodes = map[string]outbound.Outbound{"🇯🇵日本01": nil, "🇯🇵日本02": nil, "🇸🇬新加坡01": nil}
	s.order = []string{main.Name, auto.Name}
	r.cur.Store(s)

	r.RestoreStartupSelection(main.Name, "🇯🇵日本02", "🇯🇵日本02")
	// 冷启动抢跑阶段：上次节点已探测失败，同国家节点还没探完，只有新加坡先活。
	mark(r, "🇯🇵日本02", 0, false)
	mark(r, "🇸🇬新加坡01", 20, true)
	r.applyHealthState(s, false)
	if got := main.Pick(); got != "🇯🇵日本02" {
		t.Fatalf("抢跑阶段不应把主选择组落到未确认同国家节点的其他国家，实际 %q", got)
	}
	if _, pending := r.startupPreference(); !pending {
		t.Fatal("抢跑阶段不应清除启动选点标记")
	}
	// 完整首轮：同国家日本01可用，应优先日本01。
	mark(r, "🇯🇵日本01", 300, true)
	r.applyHealth(s)
	if got := main.Pick(); got != "🇯🇵日本01" {
		t.Fatalf("完整首轮应回落到同国家的日本01，实际 %q", got)
	}
	if got := auto.Pick(); got != "🇯🇵日本01" {
		t.Fatalf("自动组完整首轮应选同国家日本01，实际 %q", got)
	}
}

func TestPostStartupDeadNodePrefersSameCountry(t *testing.T) {
	auto := &Group{Name: "auto", Type: "url-test", Members: []string{"🇯🇵日本01", "🇸🇬新加坡01", "🇯🇵日本02"}}
	r, s := testRouter(auto)
	s.nodes = map[string]outbound.Outbound{"🇯🇵日本01": nil, "🇸🇬新加坡01": nil, "🇯🇵日本02": nil}
	r.setPreferredNode("🇯🇵日本02")

	mark(r, "🇯🇵日本01", 30, true)
	mark(r, "🇸🇬新加坡01", 20, true)
	mark(r, "🇯🇵日本02", 250, true)
	r.applyHealth(s)
	if got := auto.Pick(); got != "🇯🇵日本01" {
		t.Fatalf("当前节点存活且未被明显拉开延迟时应保持，实际 %q", got)
	}
	// 当前日本节点挂了：同国家日本 02 仍可用，应优先它而不是更快的新加坡。
	mark(r, "🇯🇵日本01", 0, false)
	r.applyHealth(s)
	if got := auto.Pick(); got != "🇯🇵日本02" {
		t.Fatalf("当前节点失效应优先同国家存活节点，实际 %q", got)
	}
}

func TestPrimaryLeafFollowsSubGroup(t *testing.T) {
	main := &Group{Name: "🚀节点选择", Type: "select", Members: []string{"auto", "🇯🇵日本01"}}
	auto := &Group{Name: "auto", Type: "url-test", Members: []string{"🇯🇵日本01", "🇯🇵日本02"}}
	r, s := testRouter(main, auto)
	s.nodes = map[string]outbound.Outbound{"🇯🇵日本01": nil, "🇯🇵日本02": nil}
	s.order = []string{main.Name, auto.Name}
	r.cur.Store(s)
	main.set("auto")
	auto.setAuto("🇯🇵日本02")

	group, member, node := r.PrimaryLeaf()
	if group != main.Name || member != "auto" || node != "🇯🇵日本02" {
		t.Fatalf("PrimaryLeaf = (%q,%q,%q), want (%q,auto,🇯🇵日本02)", group, member, node, main.Name)
	}
}

func TestFailoverSelectPrefersSameCountryAlive(t *testing.T) {
	g := &Group{Name: "🚀节点选择", Type: "select", Members: []string{"🇯🇵日本01", "🇸🇬新加坡01", "🇯🇵日本02"}}
	r, s := testRouter(g)
	s.nodes = map[string]outbound.Outbound{"🇯🇵日本01": nil, "🇸🇬新加坡01": nil, "🇯🇵日本02": nil}
	s.order = []string{g.Name}
	r.cur.Store(s)
	g.set("🇯🇵日本01")
	mark(r, "🇯🇵日本01", 0, false)
	mark(r, "🇸🇬新加坡01", 20, true)
	mark(r, "🇯🇵日本02", 200, true)

	if got := r.Failover(g.Name); got != "🇯🇵日本02" {
		t.Fatalf("故障切换应优先当前节点同国家的存活节点，实际 %q", got)
	}
}