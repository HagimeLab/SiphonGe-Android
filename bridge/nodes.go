//go:build android

package bridge

import (
	"encoding/json"
	"errors"
	"fmt"
)

type proxyMemberDTO struct {
	Name  string `json:"name"`
	Type  string `json:"type"`
	Delay int64  `json:"delay"`
	OK    bool   `json:"ok"`
}

type proxyGroupDTO struct {
	Name    string           `json:"name"`
	Type    string           `json:"type"`
	Now     string           `json:"now"`
	Members []proxyMemberDTO `json:"members"`
}

// ProxiesJSON 返回当前策略组与成员节点的 JSON 数组。
func ProxiesJSON() string {
	mu.RLock()
	defer mu.RUnlock()
	cur := inst
	if cur == nil {
		return "[]"
	}
	r := cur.Router()
	if r == nil {
		return "[]"
	}
	nodes := r.Nodes()
	order := r.Order()
	groups := make([]proxyGroupDTO, 0)
	for _, name := range order {
		g, ok := r.Group(name)
		if !ok || g == nil {
			continue
		}
		dto := proxyGroupDTO{
			Name:    g.Name,
			Type:    g.Type,
			Now:     g.Pick(),
			Members: make([]proxyMemberDTO, 0, len(g.Members)),
		}
		for _, m := range g.Members {
			kind := "unknown"
			if ob, exists := nodes[m]; exists && ob != nil {
				kind = ob.Kind()
			} else if mg, isGrp := r.Group(m); isGrp && mg != nil {
				kind = mg.Type
			}
			var delayMs int64
			var delayOK bool
			if d, ok, _, known := r.NodeStat(m); known && ok {
				delayMs = d.Milliseconds()
				if delayMs <= 0 {
					delayMs = 1
				}
				delayOK = true
			}
			dto.Members = append(dto.Members, proxyMemberDTO{
				Name:  m,
				Type:  kind,
				Delay: delayMs,
				OK:    delayOK,
			})
		}
		groups = append(groups, dto)
	}
	b, err := json.Marshal(groups)
	if err != nil {
		return "[]"
	}
	return string(b)
}

// PrimaryGroup 返回当前路由默认使用的主策略组名（与内核 fallbackName 同口径），
// 供健康探活与故障切换定位真正在用的分组，而不是盲取分组列表第一项。
func PrimaryGroup() string {
	mu.RLock()
	defer mu.RUnlock()
	cur := inst
	if cur == nil || cur.Router() == nil {
		return ""
	}
	return cur.Router().PrimaryGroup()
}

// SelectProxy 在指定策略组中切换当前选中节点（运行期热生效）。
func SelectProxy(group string, member string) error {
	mu.RLock()
	defer mu.RUnlock()
	cur := inst
	if cur == nil || cur.Router() == nil {
		return errors.New("内核未运行")
	}
	if !cur.Router().SelectGroup(group, member) {
		return fmt.Errorf("切换失败：分组 %q 或节点 %q 不存在", group, member)
	}
	if runCfgPath != "" {
		savePersistedSelection(cur.Router(), runCfgPath)
	}
	return nil
}

// Mode 返回当前路由模式：rule | global | direct。
func Mode() string {
	mu.RLock()
	defer mu.RUnlock()
	cur := inst
	if cur == nil {
		return "rule"
	}
	return cur.Mode()
}

// SetMode 运行期切换路由模式，不重启隧道。
func SetMode(mode string) error {
	mu.RLock()
	defer mu.RUnlock()
	cur := inst
	if cur == nil {
		return errors.New("内核未运行")
	}
	switch mode {
	case "rule", "global", "direct":
	default:
		return fmt.Errorf("未知路由模式 %q", mode)
	}
	return cur.SetMode(mode)
}
