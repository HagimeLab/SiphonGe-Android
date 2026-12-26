package router

import (
	"log"
	"sort"
	"strings"
	"time"
	"unicode"
)

func preferFirstName(names []string, name string) []string {
	if name == "" {
		return names
	}
	for i, n := range names {
		if n != name {
			continue
		}
		if i == 0 {
			return names
		}
		out := make([]string, 0, len(names))
		out = append(out, name)
		out = append(out, names[:i]...)
		out = append(out, names[i+1:]...)
		return out
	}
	return names
}

// nodeCountry 从节点名提取国家/地区代码（ISO-3166 alpha-2 大写）。
// 优先识别国旗 emoji（区域指示符成对）；没有国旗时再匹配常见中英文地名。
// 识别不出来返回空串，排序时按"无国家"处理。
func nodeCountry(name string) string {
	runes := []rune(strings.TrimSpace(name))
	for i := 0; i+1 < len(runes); i++ {
		if isRegionalIndicator(runes[i]) && isRegionalIndicator(runes[i+1]) {
			return string(rune('A'+runes[i]-0x1F1E6)) + string(rune('A'+runes[i+1]-0x1F1E6))
		}
	}
	// 去 emoji 后的小写文本用于地名匹配，避免把色块等符号当成地名。
	plain := strings.Map(func(r rune) rune {
		if unicode.Is(unicode.So, r) || unicode.Is(unicode.Sk, r) || r == '\uFE0F' {
			return -1
		}
		return r
	}, name)
	lower := strings.ToLower(plain)
	for _, item := range countryNameKeys {
		for _, key := range item.keys {
			if strings.Contains(lower, key) {
				return item.code
			}
		}
	}
	return ""
}

func isRegionalIndicator(r rune) bool {
	return r >= 0x1F1E6 && r <= 0x1F1FF
}

type countryNameKey struct {
	code string
	keys []string
}

var countryNameKeys = []countryNameKey{
	{"HK", []string{"香港", "hong kong", "hkg"}},
	{"MO", []string{"澳门", "澳門", "macau", "macao"}},
	{"TW", []string{"台湾", "台灣", "taiwan"}},
	{"SG", []string{"新加坡", "狮城", "獅城", "singapore"}},
	{"JP", []string{"日本", "东京", "東京", "大阪", "japan"}},
	{"US", []string{"美国", "美國", "圣何塞", "聖何塞", "洛杉矶", "洛杉磯", "西雅图", "纽约", "united states", "usa"}},
	{"KR", []string{"韩国", "韓國", "首尔", "korea"}},
	{"GB", []string{"英国", "英國", "伦敦", "united kingdom"}},
	{"DE", []string{"德国", "德國", "法兰克福", "germany"}},
	{"FR", []string{"法国", "法國", "巴黎", "france"}},
	{"CA", []string{"加拿大", "多伦多", "温哥华", "canada"}},
	{"AU", []string{"澳大利亚", "澳洲", "悉尼", "australia"}},
	{"NL", []string{"荷兰", "阿姆斯特丹", "netherlands"}},
	{"RU", []string{"俄罗斯", "莫斯科", "russia"}},
	{"IN", []string{"印度", "孟买", "india"}},
	{"TR", []string{"土耳其", "伊斯坦布尔", "turkey"}},
	{"FI", []string{"芬兰", "赫尔辛基", "finland"}},
	{"SE", []string{"瑞典", "斯德哥尔摩", "sweden"}},
	{"CH", []string{"瑞士", "苏黎世", "switzerland"}},
	{"IT", []string{"意大利", "米兰", "italy"}},
	{"ES", []string{"西班牙", "马德里", "spain"}},
	{"AE", []string{"迪拜", "阿联酋", "dubai"}},
	{"MY", []string{"马来西亚", "吉隆坡", "malaysia"}},
	{"TH", []string{"泰国", "曼谷", "thailand"}},
	{"VN", []string{"越南", "vietnam"}},
	{"PH", []string{"菲律宾", "马尼拉", "philippines"}},
	{"ID", []string{"印尼", "印度尼西亚", "雅加达", "indonesia"}},
}

func sameCountry(a, b string) bool {
	ca, cb := nodeCountry(a), nodeCountry(b)
	return ca != "" && ca == cb
}

// startupPreference 返回上次关闭前实际使用的叶子节点，以及当前是否仍处于启动选点阶段。
func (r *Router) startupPreference() (node string, pending bool) {
	if r == nil {
		return "", false
	}
	r.prefMu.RLock()
	defer r.prefMu.RUnlock()
	return r.preferredNode, r.startupPending
}

func (r *Router) clearStartupPending() {
	if r == nil {
		return
	}
	r.prefMu.Lock()
	r.startupPending = false
	r.prefMu.Unlock()
}

// RecordNodeDelay 把一次成功的测速结果写进健康统计，供节点面板读取并参与后续自动选路。
func (r *Router) RecordNodeDelay(group, member string, delay time.Duration) {
	if r == nil || member == "" || member == "DIRECT" || member == "REJECT" || delay <= 0 {
		return
	}
	r.stat(member).record(true, delay)
	if s := r.cur.Load(); s != nil {
		if g, ok := s.groups[group]; ok && g != nil && g.probeKey != "" {
			r.specStat(g.probeKey, member).record(true, delay)
		}
	}
}

// setPreferredNode 记住当前实际选中的叶子节点（供下一次启动/故障回退做国家参考）。
func (r *Router) setPreferredNode(node string) {
	if r == nil {
		return
	}
	r.prefMu.Lock()
	if node != "" {
		r.preferredNode = node
	}
	r.prefMu.Unlock()
}

// RestoreStartupSelection 在 Start 加载配置后恢复上次关闭前的选择：
// 主选择组优先恢复关闭前的成员/节点；若节点已不在配置里，则先挑同国家的节点；
// url-test/fallback 子分组同时把自动候选预置为上次节点（或同国家节点），
// 首轮健康检查再根据实际存活结果按「上次节点 → 同国家 → 其他国家」落定。
func (r *Router) RestoreStartupSelection(group, member, node string) {
	if r == nil {
		return
	}
	group = strings.TrimSpace(group)
	member = strings.TrimSpace(member)
	node = strings.TrimSpace(node)
	if member == "" && node == "" {
		return
	}
	r.prefMu.Lock()
	r.preferredNode = node
	r.startupPending = true
	r.prefMu.Unlock()

	s := r.cur.Load()
	if s == nil {
		return
	}
	primaryName := s.fallbackName()
	primary := s.groups[primaryName]
	if primary != nil && strings.EqualFold(primary.Type, "select") && !strings.EqualFold(primary.Type, "relay") {
		want := ""
		// 只有仍是同一个主选择组时才沿用成员名；换订阅后成员名可能碰巧重名，优先按节点恢复。
		if group == "" || group == primaryName {
			if member != "" && primary.has(member) {
				want = member
			}
		}
		if want == "" && node != "" && primary.has(node) {
			want = node
		}
		if want == "" && node != "" {
			refCountry := nodeCountry(node)
			if refCountry != "" {
				for _, m := range primary.Members {
					if m == "" || m == "DIRECT" || m == "REJECT" {
						continue
					}
					if _, isNode := s.nodes[m]; !isNode {
						continue
					}
					if nodeCountry(m) == refCountry {
						want = m
						break
					}
				}
			}
		}
		if want != "" {
			primary.set(want)
			r.selMu.Lock()
			if r.sel == nil {
				r.sel = make(map[string]string)
			}
			r.sel[primaryName] = want
			r.selMu.Unlock()
		}
	}

	// 预置所有自动分组：上次节点还在就先用它；否则先放到同国家节点上。
	// 这里只是首轮探测前的候选，健康检查会用真实存活结果覆盖。
	pref := node
	if pref == "" {
		return
	}
	for _, g := range s.groups {
		switch strings.ToLower(g.Type) {
		case "url-test", "fallback":
		default:
			continue
		}
		if g.has(pref) {
			g.setAuto(pref)
			continue
		}
		refCountry := nodeCountry(pref)
		if refCountry == "" {
			continue
		}
		for _, m := range g.Members {
			if m == "" || m == "DIRECT" || m == "REJECT" {
				continue
			}
			if _, isNode := s.nodes[m]; !isNode {
				continue
			}
			if nodeCountry(m) == refCountry {
				g.setAuto(m)
				break
			}
		}
	}
}

// resolveNodeName 沿子分组一路解析到实际节点名（不访问网络）。
func (s *Snapshot) resolveNodeName(name string) string {
	if s == nil || name == "" {
		return name
	}
	if _, ok := s.nodes[name]; ok {
		return name
	}
	seen := make(map[string]bool, 4)
	for depth := 0; depth < 8 && name != ""; depth++ {
		if _, ok := s.nodes[name]; ok {
			return name
		}
		if seen[name] {
			return name
		}
		seen[name] = true
		g, ok := s.groups[name]
		if !ok || g == nil || strings.EqualFold(g.Type, "relay") {
			return name
		}
		next := g.Pick()
		if next == "" || next == name {
			return name
		}
		name = next
	}
	return name
}

// SelectionStep 是一层策略组选择：Group 选中了 Member（Member 可能是子组名或叶子节点名）。
type SelectionStep struct {
	Group  string `json:"group"`
	Member string `json:"member"`
}

// SelectionPath 返回从主策略组沿当前选择下沉到叶子节点的可持久化选择路径。
// 只记录需要手动钉住的 select 组：url-test/fallback/load-balance 等自动组
// 不写入路径，避免重启后被误当成手动选择而失去自动选路能力。
func (r *Router) SelectionPath() []SelectionStep {
	if r == nil {
		return nil
	}
	s := r.cur.Load()
	if s == nil {
		return nil
	}
	name := s.fallbackName()
	if name == "" || name == "DIRECT" {
		return nil
	}
	seen := make(map[string]bool, 8)
	steps := make([]SelectionStep, 0, 4)
	for depth := 0; depth < 16 && name != ""; depth++ {
		g, ok := s.groups[name]
		if !ok || g == nil || seen[name] {
			break
		}
		seen[name] = true
		if !strings.EqualFold(g.Type, "select") {
			break
		}
		member := g.Pick()
		if member == "" {
			break
		}
		steps = append(steps, SelectionStep{Group: name, Member: member})
		next, isGroup := s.groups[member]
		if !isGroup || next == nil {
			break
		}
		name = member
	}
	return steps
}

// PrimaryLeaf 返回主策略组当前选中的成员与实际叶子节点（供桥接层持久化）。
func (r *Router) PrimaryLeaf() (group, member, node string) {
	if r == nil {
		return "", "", ""
	}
	s := r.cur.Load()
	if s == nil {
		return "", "", ""
	}
	group = s.fallbackName()
	g := s.groups[group]
	if g == nil || len(g.Members) == 0 {
		return group, "", ""
	}
	member = g.Pick()
	if group == "DIRECT" || member == "" {
		return group, member, member
	}
	node = s.resolveNodeName(member)
	return group, member, node
}

// pickAliveByPreference 在已存活成员中按优先级挑选：
// 1) reference 本身仍存活；2) 与 reference 同国家的存活节点（取延迟最低）；
// 3) 其它国家的存活节点（取延迟最低）。
func (r *Router) pickAliveByPreference(g *Group, alive []string, reference string) string {
	if g == nil || len(alive) == 0 {
		return ""
	}
	delayOf := func(name string) time.Duration {
		if st := r.statFor(g, name); st != nil {
			if d := st.delay.Load(); d >= 0 {
				return time.Duration(d) * time.Millisecond
			}
		}
		return time.Duration(1<<62 - 1)
	}
	if reference != "" {
		for _, m := range alive {
			if m == reference {
				return m
			}
		}
	}
	refCountry := nodeCountry(reference)
	if refCountry != "" {
		bestSame, bestDelay := "", time.Duration(1<<62-1)
		for _, m := range alive {
			if nodeCountry(m) != refCountry {
				continue
			}
			d := delayOf(m)
			if bestSame == "" || d < bestDelay {
				bestSame, bestDelay = m, d
			}
		}
		if bestSame != "" {
			return bestSame
		}
	}
	best, bestDelay := alive[0], delayOf(alive[0])
	for _, m := range alive[1:] {
		if d := delayOf(m); d < bestDelay {
			best, bestDelay = m, d
		}
	}
	return best
}

// applyStartupSelectFallback 首轮健康检查后，若上次选中的主组节点已确认不可用，
// 按「同国家存活 → 其他国家存活」切换；仅在启动阶段生效，不覆盖用户后续手动选择。
func (r *Router) applyStartupSelectFallback(s *Snapshot, g *Group, pref string) {
	if s == nil || g == nil || !strings.EqualFold(g.Type, "select") {
		return
	}
	cur := g.Pick()
	if cur == "" || cur == "DIRECT" || cur == "REJECT" {
		return
	}
	if _, isNode := s.nodes[cur]; !isNode {
		return // 子分组交由它自己的健康检查处理
	}
	st := r.statFor(g, cur)
	if st == nil || st.ok.Load() {
		return // 未知或仍存活，保持原选择
	}
	alive := make([]string, 0, len(g.Members))
	for _, m := range g.Members {
		if m == "" || m == "DIRECT" || m == "REJECT" || m == cur {
			continue
		}
		if _, isNode := s.nodes[m]; !isNode {
			continue
		}
		if st := r.statFor(g, m); st != nil && st.ok.Load() {
			alive = append(alive, m)
		}
	}
	if len(alive) == 0 {
		return
	}
	// 以当前选中节点（也就是上次关闭前的节点）的国家为参考；缺失时退回启动偏好。
	ref := cur
	if nodeCountry(ref) == "" && pref != "" {
		ref = pref
	}
	cand := r.pickAliveByPreference(g, alive, ref)
	if cand == "" || cand == cur {
		return
	}
	g.set(cand)
	r.selMu.Lock()
	if r.sel == nil {
		r.sel = make(map[string]string)
	}
	r.sel[g.Name] = cand
	r.selMu.Unlock()
	log.Printf("[自动选点] %s：%s 不可用 → %s（同国家优先）", g.Name, cur, cand)
}

func aliveContains(list []string, name string) bool {
	for _, m := range list {
		if m == name {
			return true
		}
	}
	return false
}

func sortAliveByDelay(r *Router, g *Group, alive []string) {
	delayOf := func(name string) time.Duration {
		if st := r.statFor(g, name); st != nil {
			if d := st.delay.Load(); d >= 0 {
				return time.Duration(d) * time.Millisecond
			}
		}
		return time.Duration(1<<62 - 1)
	}
	sort.SliceStable(alive, func(i, j int) bool { return delayOf(alive[i]) < delayOf(alive[j]) })
}
