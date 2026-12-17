package provider

import (
	"fmt"
	"os"
	"sync"

	"github.com/HagimeLab/SiphonGe/internal/rule"
)

// Sources 把 geosite.dat 与 rule-providers 合起来，实现 rule.Sources。
//
// geosite.dat 是**懒加载**：文件 3.8MB、一千多个分类，而大部分订阅一条 GEOSITE 都没有。
// 只有规则里真的出现 GEOSITE 时才会被读到内存（首次编译触发），
// 省掉 3.8MB 常驻和无谓的 1–2ms 解析。
type Sources struct {
	GeoPath string       // geosite.dat 路径，空表示不可用
	Rules   *RuleManager // rule-providers，nil 表示没有
	Logf    func(string, ...any)
	// SubRulesMap 对应配置里的 sub-rules:（SUB-RULE 规则引用），可为空
	SubRulesMap map[string][]string

	mu       sync.Mutex
	geo      *rule.GeoSite // 懒加载结果，nil 表示尚未加载或加载失败
	geoStamp string        // 上次索引时 geosite.dat 的 mtime+size，用于热重载发现文件变化

	rsMu    sync.Mutex
	rsCache map[string]*ruleSetMatcher // nameserver-policy 的 rule-set: 预编译缓存
}

// ruleSetMatcher 把一个 rule-set 的预编译形态和它对应的 Set 绑在一起。
// rule-providers 定时刷新会换一份新 Set，指针一变就重建，避免用到过期内容。
type ruleSetMatcher struct {
	set *rule.Set
	m   *rule.SetMatcher
}

// MatchRuleSet 判断域名是否命中某个 rule-set（给 DNS 的 nameserver-policy 用）。
func (s *Sources) MatchRuleSet(tag, domain string) bool {
	if s == nil || s.Rules == nil {
		return false
	}
	set := s.Rules.RuleSet(tag)
	if set == nil {
		return false
	}
	s.rsMu.Lock()
	e := s.rsCache[tag]
	if e == nil || e.set != set {
		if s.rsCache == nil {
			s.rsCache = make(map[string]*ruleSetMatcher)
		}
		e = &ruleSetMatcher{set: set, m: set.Compile()}
		s.rsCache[tag] = e
	}
	s.rsMu.Unlock()
	return e.m.MatchDomain(domain)
}

// HasRuleSet 判断 tag 是否存在：nameserver-policy 写错 tag 时要能告警，
// 而不是留一条永远不命中的规则。
func (s *Sources) HasRuleSet(tag string) bool {
	if s == nil || s.Rules == nil {
		return false
	}
	return s.Rules.RuleSet(tag) != nil
}

func (s *Sources) GeoSite(code string) *rule.Set {
	if s == nil {
		return nil
	}
	g := s.geo
	if g == nil {
		if s.GeoPath == "" {
			return nil
		}
		s.mu.Lock()
		if s.geo == nil {
			loaded, err := rule.LoadGeoSite(s.GeoPath)
			if err != nil {
				if s.Logf != nil {
					s.Logf("geosite.dat 加载失败（GEOSITE 规则将跳过）: %v", err)
				}
				s.geo = nil
				s.GeoPath = ""
			} else {
				s.geo = loaded
				if loaded != nil && s.Logf != nil {
					s.Logf("geosite.dat 已索引: %s（%d 个分类）", s.GeoPath, len(loaded.Codes()))
				}
			}
		}
		s.mu.Unlock()
		g = s.geo
	}
	if g == nil {
		return nil
	}
	return g.GeoSite(code)
}

func (s *Sources) RuleSet(tag string) *rule.Set {
	if s == nil || s.Rules == nil {
		return nil
	}
	return s.Rules.RuleSet(tag)
}

// GeoSiteIndex 返回懒加载的 geosite 索引本身（可能触发一次读盘）。
//
// 给 dnsx 的 `nameserver-policy: geosite:xxx` 用：那边要的是"某个域名属不属于
// 这个分类"的布尔判定，不需要展开成规则。没有 geosite.dat 时返回 nil，
// 调用方就把这条 policy 当跳过处理。
func (s *Sources) GeoSiteIndex() *rule.GeoSite {
	if s == nil || s.GeoPath == "" {
		return nil
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.geo == nil {
		loaded, err := rule.LoadGeoSite(s.GeoPath)
		if err != nil {
			if s.Logf != nil {
				s.Logf("geosite.dat 加载失败（nameserver-policy 的 geosite: 将跳过）: %v", err)
			}
			s.GeoPath = ""
			return nil
		}
		s.geo = loaded
	}
	return s.geo
}

// UpdateGeo 在热重载时刷新 geosite.dat 路径/文件指纹。
// 路径变化或文件被替换（mtime/size 变化）时丢弃旧的懒加载索引，下次查询按新文件重新索引。
// 返回 true 表示索引已失效需要重新加载（由调用方打日志）。
func (s *Sources) UpdateGeo(path string) bool {
	if s == nil {
		return false
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if path == "" {
		return false
	}
	if path != s.GeoPath {
		// 首次发现文件（之前为空）只需记住路径；替换成另一份文件才丢弃旧索引
		if s.geo != nil {
			s.geo = nil
		}
		s.GeoPath = path
		s.geoStamp = ""
	}
	st, err := os.Stat(path)
	if err != nil {
		return false
	}
	stamp := fmt.Sprintf("%d:%d", st.ModTime().UnixNano(), st.Size())
	if s.geoStamp == "" {
		s.geoStamp = stamp
		return false
	}
	if stamp != s.geoStamp {
		s.geoStamp = stamp
		s.geo = nil
		return true
	}
	return false
}

// MatchGeoSite 按当前 geosite.dat 索引动态匹配（DNS nameserver-policy 的 geosite: 用）。
// 用方法而不是缓存 *GeoSite 指针：热重载换掉 geosite.dat 后调用方自动拿到新索引。
func (s *Sources) MatchGeoSite(site, domain string) bool {
	g := s.GeoSiteIndex()
	if g == nil {
		return false
	}
	return g.Match(site, domain)
}

// Ready 表示至少有一个数据源可用（否则引擎可以直接跳过集合类规则）。
func (s *Sources) Ready() bool {
	if s == nil {
		return false
	}
	if s.GeoPath != "" {
		return true
	}
	return s.Rules != nil && s.Rules.Len() > 0
}

// Release 把 geosite 的索引与解码缓存还给系统，保留 Sources.geo 指针，
// 下次 GeoSite() 会按 GeoPath 懒加载回来。
//
// 这里必须实现（并转发）：rule.CompileWithSources 拿到的是 *Sources 这个包装类型，
// 包装类不转发的话规则层的 Releaser 断言会落空，几 MB 数据一直挂着。
func (s *Sources) Release() {
	if s == nil {
		return
	}
	s.mu.Lock()
	g := s.geo
	s.mu.Unlock()
	if g != nil {
		g.Release()
	}
}

// SubRules 满足 rule.SubRuleSource：把配置里的 sub-rules 交给规则引擎编译 SUB-RULE。
func (s *Sources) SubRules() map[string][]string {
	if s == nil {
		return nil
	}
	return s.SubRulesMap
}

// 编译期断言：包装类必须满足 rule.Releaser，否则编译结束不会释放 geosite。
var _ rule.Releaser = (*Sources)(nil)
