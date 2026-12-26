package router

import (
	"testing"

	"github.com/HagimeLab/SiphonGe/internal/outbound"
)

func TestSelectionPathNestedSelectGroups(t *testing.T) {
	main := &Group{Name: "🚀节点选择", Type: "select", Members: []string{"🇭🇰香港子组", "🇯🇵日本01"}}
	sub := &Group{Name: "🇭🇰香港子组", Type: "select", Members: []string{"🇭🇰香港01", "🇭🇰香港02"}}
	r, s := testRouter(main, sub)
	s.nodes = map[string]outbound.Outbound{"🇭🇰香港01": nil, "🇭🇰香港02": nil, "🇯🇵日本01": nil}
	s.order = []string{main.Name, sub.Name}
	r.cur.Store(s)
	main.set(sub.Name)
	sub.set("🇭🇰香港02")

	steps := r.SelectionPath()
	if len(steps) != 2 {
		t.Fatalf("SelectionPath 长度 = %d, want 2: %+v", len(steps), steps)
	}
	if steps[0].Group != main.Name || steps[0].Member != sub.Name {
		t.Fatalf("第 1 层 = %+v, want {%s %s}", steps[0], main.Name, sub.Name)
	}
	if steps[1].Group != sub.Name || steps[1].Member != "🇭🇰香港02" {
		t.Fatalf("第 2 层 = %+v, want {%s 🇭🇰香港02}", steps[1], sub.Name)
	}
	if g, m, n := r.PrimaryLeaf(); g != main.Name || m != sub.Name || n != "🇭🇰香港02" {
		t.Fatalf("PrimaryLeaf = (%q,%q,%q)", g, m, n)
	}
}

func TestSelectionPathStopsAtAutoGroup(t *testing.T) {
	main := &Group{Name: "🚀节点选择", Type: "select", Members: []string{"auto", "🇯🇵日本01"}}
	auto := &Group{Name: "auto", Type: "url-test", Members: []string{"🇯🇵日本01", "🇸🇬新加坡01"}}
	r, s := testRouter(main, auto)
	s.nodes = map[string]outbound.Outbound{"🇯🇵日本01": nil, "🇸🇬新加坡01": nil}
	s.order = []string{main.Name, auto.Name}
	r.cur.Store(s)
	main.set(auto.Name)
	auto.setAuto("🇸🇬新加坡01")

	steps := r.SelectionPath()
	if len(steps) != 1 {
		t.Fatalf("自动组不应写入选择路径，实际 %+v", steps)
	}
	if steps[0].Group != main.Name || steps[0].Member != auto.Name {
		t.Fatalf("第 1 层 = %+v, want {%s %s}", steps[0], main.Name, auto.Name)
	}
}

func TestSelectionPathEmptyWithoutPrimaryGroup(t *testing.T) {
	r, s := testRouter()
	s.order = nil
	r.cur.Store(s)
	if steps := r.SelectionPath(); len(steps) != 0 {
		t.Fatalf("无策略组时 SelectionPath 应为空，实际 %+v", steps)
	}
	var nilRouter *Router
	if steps := nilRouter.SelectionPath(); len(steps) != 0 {
		t.Fatalf("nil Router 应返回空，实际 %+v", steps)
	}
}
