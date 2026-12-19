package router

import (
	"testing"
	"time"

	"github.com/HagimeLab/SiphonGe/internal/outbound"
)

// 造一个只含分组与健康计数的快照，用来单测"探测结果如何变成选路"。
// 不碰真实出站：applyHealth 只读 stats 与 group 字段。
func testRouter(groups ...*Group) (*Router, *Snapshot) {
	r := &Router{}
	s := &Snapshot{
		groups: map[string]*Group{},
		nodes:  map[string]outbound.Outbound{},
		done:   make(chan struct{}),
	}
	for _, g := range groups {
		s.groups[g.Name] = g
	}
	return r, s
}

func mark(r *Router, name string, ms int, ok bool) {
	if ok {
		r.stat(name).record(true, time.Duration(ms)*time.Millisecond)
	} else {
		r.stat(name).record(false, 0)
	}
}

func TestURLTestPicksFastest(t *testing.T) {
	g := &Group{Name: "auto", Type: "url-test", Members: []string{"A", "B", "C"}}
	r, s := testRouter(g)
	mark(r, "A", 300, true)
	mark(r, "B", 100, true)
	mark(r, "C", 200, true)

	r.applyHealth(s)
	if got := g.Pick(); got != "B" {
		t.Fatalf("url-test 应选最低延迟 B，实际 %s", got)
	}
}

func TestURLTestToleranceDoesNotFlap(t *testing.T) {
	g := &Group{Name: "auto", Type: "url-test", Members: []string{"A", "B"}}
	r, s := testRouter(g)
	mark(r, "A", 100, true)
	mark(r, "B", 120, true)

	// 先让 A 当选
	mark(r, "B", 130, true)
	r.applyHealth(s)
	if g.Pick() != "A" {
		t.Fatalf("首轮应选 A，实际 %s", g.Pick())
	}

	// B 快 20ms，小于默认 50ms 迟滞 → 不该来回跳
	mark(r, "B", 80, true)
	r.applyHealth(s)
	if g.Pick() != "A" {
		t.Fatalf("差异在迟滞内不应切换，实际切到了 %s", g.Pick())
	}

	// B 快 100ms，超出迟滞 → 该切
	mark(r, "B", 20, true)
	r.applyHealth(s)
	if g.Pick() != "B" {
		t.Fatalf("差异超过迟滞应切换，实际 %s", g.Pick())
	}
}

// 回归：同档次节点（80~120ms）来回跳会让出口 IP 变化，
// YouTube/Google 会判定「会话 IP 不一致」并回"异常流量 / 视频无法播放"。
// 迟滞必须挡住同档抖动，但当前节点挂掉或明显更慢时仍要切。
func TestURLTestStickyAmongSimilarNodes(t *testing.T) {
	g := &Group{Name: "auto", Type: "url-test", Members: []string{"A", "B", "C"}}
	r, s := testRouter(g)
	mark(r, "A", 88, true)
	mark(r, "B", 90, true)
	mark(r, "C", 92, true)
	r.applyHealth(s)
	if g.Pick() != "A" {
		t.Fatalf("首轮应选 A，实际 %s", g.Pick())
	}
	// 抖动：A 120 / B 88，差值在「快一倍」以内 → 不该跳
	mark(r, "A", 120, true)
	mark(r, "B", 88, true)
	r.applyHealth(s)
	if g.Pick() != "A" {
		t.Fatalf("同档次节点抖动不该切换，实际 %s", g.Pick())
	}
	// 超过 50ms 迟滞但没到「快一倍」：120 vs 70 → 仍不跳
	mark(r, "A", 120, true)
	mark(r, "B", 70, true)
	r.applyHealth(s)
	if g.Pick() != "A" {
		t.Fatalf("未明显更快（120 vs 70）不应切换，实际 %s", g.Pick())
	}
	// A 挂掉 → 立刻切到最快的 B
	mark(r, "A", 0, false)
	r.applyHealth(s)
	if g.Pick() != "B" {
		t.Fatalf("当前节点挂掉应切到 B，实际 %s", g.Pick())
	}
	// 复活后 A 明显更快（40 vs 300）→ 切回 A
	mark(r, "A", 40, true)
	mark(r, "B", 300, true)
	r.applyHealth(s)
	if g.Pick() != "A" {
		t.Fatalf("A 明显更快应切回，实际 %s", g.Pick())
	}
}

func TestFallbackKeepsMemberOrder(t *testing.T) {
	g := &Group{Name: "fb", Type: "fallback", Members: []string{"A", "B", "C"}}
	r, s := testRouter(g)
	mark(r, "A", 0, false) // 死
	mark(r, "B", 900, true)
	mark(r, "C", 50, true) // 更快，但 fallback 看顺序不看速度

	r.applyHealth(s)
	if got := g.Pick(); got != "B" {
		t.Fatalf("fallback 应选顺序上第一个活的 B，实际 %s", got)
	}
}

func TestLoadBalanceRotatesAlive(t *testing.T) {
	g := &Group{Name: "lb", Type: "load-balance", Members: []string{"A", "B", "C"}}
	r, s := testRouter(g)
	mark(r, "A", 100, true)
	mark(r, "B", 0, false) // 死
	mark(r, "C", 200, true)

	r.applyHealth(s)
	seen := map[string]int{}
	for i := 0; i < 4; i++ {
		seen[g.Pick()]++
	}
	if seen["B"] != 0 {
		t.Fatalf("死节点不该被轮询到")
	}
	if seen["A"] != 2 || seen["C"] != 2 {
		t.Fatalf("两个活节点应各轮一半，实际 %v", seen)
	}
}

func TestPinWinsOverHealth(t *testing.T) {
	g := &Group{Name: "auto", Type: "url-test", Members: []string{"A", "B"}}
	r, s := testRouter(g)
	mark(r, "A", 500, true)
	mark(r, "B", 10, true)

	g.set("A") // 用户手动选
	r.applyHealth(s)
	if got := g.Pick(); got != "A" {
		t.Fatalf("用户钉住应压过健康检查，实际 %s", got)
	}

	g.clearPin()
	if got := g.Pick(); got != "B" {
		t.Fatalf("取消钉住后应回到自动（B），实际 %s", got)
	}
}

func TestAllDeadKeepsPreviousChoice(t *testing.T) {
	g := &Group{Name: "auto", Type: "url-test", Members: []string{"A", "B"}}
	r, s := testRouter(g)
	mark(r, "A", 0, false)
	mark(r, "B", 30, true)
	r.applyHealth(s)
	if g.Pick() != "B" {
		t.Fatalf("应选 B，实际 %s", g.Pick())
	}

	// 一轮全挂：不能把用户踢到 Members[0]，应保持上次的 B
	mark(r, "B", 0, false)
	r.applyHealth(s)
	if got := g.Pick(); got != "B" {
		t.Fatalf("全挂时应保持上次选择 B，实际 %s", got)
	}
}

func TestLeaseOfRefusesRetiredSnapshot(t *testing.T) {
	_, s := testRouter()
	s.retired.Store(true)
	if ob, rel := s.leaseOf("A"); ob != nil {
		t.Fatal("已退休快照不应再借出出站")
	} else {
		rel() // 不应 panic
	}
}
