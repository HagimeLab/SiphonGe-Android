package router

import (
	"testing"

	"github.com/HagimeLab/SiphonGe/internal/outbound"
)

// 回归：机场订阅通常把首个主组定义成 type: select（成员既有直连节点也有子分组），
// 用户点选某个节点后壳层健康探活连续失败会调 Failover(主组)。之前 Failover 直接
// 拒绝所有 select 组，导致真出口已经不通却永远不切换、日志也没有任何故障切换记录。
func TestFailoverSelectGroupSwitchesDeadNode(t *testing.T) {
	g := &Group{Name: "main", Type: "select", Members: []string{"A", "B", "C"}}
	r, s := testRouter(g)
	s.nodes = map[string]outbound.Outbound{"A": nil, "B": nil, "C": nil}
	r.cur.Store(s)
	g.set("A")
	r.selMu.Lock()
	r.sel = map[string]string{"main": "A"}
	r.selMu.Unlock()
	mark(r, "A", 0, false)
	mark(r, "B", 120, true)

	if got := r.Failover("main"); got != "B" {
		t.Fatalf("select 组手选死节点应故障切到活节点 B，实际 %q", got)
	}
	if got := g.Pick(); got != "B" {
		t.Fatalf("select 组当前成员应更新为 B，实际 %q", got)
	}
	if got := r.sel["main"]; got != "B" {
		t.Fatalf("钉住表应同步为 B（重载后保留），实际 %q", got)
	}
}

// select 组当前是子分组（如 ♻️自动选择）时交回子分组自己的健康检查，
// 不能把「自动选择」钉死成一个固定节点。
func TestFailoverSelectGroupSkipsSubGroup(t *testing.T) {
	g := &Group{Name: "main", Type: "select", Members: []string{"auto", "A", "B"}}
	r, s := testRouter(g)
	s.nodes = map[string]outbound.Outbound{"A": nil, "B": nil}
	r.cur.Store(s)
	g.set("auto")
	mark(r, "B", 100, true)

	if got := r.Failover("main"); got != "" {
		t.Fatalf("当前是子分组时 select 组不应被钉死，实际切到 %q", got)
	}
	if got := g.Pick(); got != "auto" {
		t.Fatalf("当前成员应保持 auto，实际 %q", got)
	}
}

// select 组用户显式选 DIRECT/REJECT，不能被真实出口探测失败改写。
func TestFailoverSelectGroupKeepsDirectAndReject(t *testing.T) {
	for _, cur := range []string{"DIRECT", "REJECT"} {
		g := &Group{Name: "main", Type: "select", Members: []string{cur, "A"}}
		r, s := testRouter(g)
		s.nodes = map[string]outbound.Outbound{"A": nil}
		r.cur.Store(s)
		g.set(cur)
		mark(r, "A", 50, true)
		if got := r.Failover("main"); got != "" {
			t.Fatalf("select 组选 %s 时不应切换，实际 %q", cur, got)
		}
		if got := g.Pick(); got != cur {
			t.Fatalf("select 组选 %s 应保持不变，实际 %q", cur, got)
		}
	}
}

// 组内只剩已知死节点时返回空串，不产生虚假的故障切换日志。
func TestFailoverAllDeadReturnsEmpty(t *testing.T) {
	g := &Group{Name: "auto", Type: "url-test", Members: []string{"A", "B"}}
	r, s := testRouter(g)
	s.nodes = map[string]outbound.Outbound{"A": nil, "B": nil}
	r.cur.Store(s)
	mark(r, "A", 0, false)
	mark(r, "B", 0, false)

	if got := r.Failover("auto"); got != "" {
		t.Fatalf("全死时不应切换，实际 %q", got)
	}
}

// 非 select 分组用户手动钉住时，故障切换应更新钉住目标而不是丢弃钉住。
func TestFailoverUpdatesPinOnAutoGroup(t *testing.T) {
	g := &Group{Name: "auto", Type: "url-test", Members: []string{"A", "B"}}
	r, s := testRouter(g)
	s.nodes = map[string]outbound.Outbound{"A": nil, "B": nil}
	r.cur.Store(s)
	g.set("A")
	r.selMu.Lock()
	r.sel = map[string]string{"auto": "A"}
	r.selMu.Unlock()
	mark(r, "A", 0, false)
	mark(r, "B", 80, true)

	if got := r.Failover("auto"); got != "B" {
		t.Fatalf("应切到 B，实际 %q", got)
	}
	if got := r.sel["auto"]; got != "B" {
		t.Fatalf("钉住目标应更新为 B，实际 %q", got)
	}
}
