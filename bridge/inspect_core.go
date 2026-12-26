package bridge

import (
	"context"
	"encoding/json"
	"path/filepath"
	"strings"

	"github.com/HagimeLab/SiphonGe/internal/provider"
	"github.com/HagimeLab/SiphonGe/internal/sub"
)

type inspectProxyDTO struct {
	Name   string `json:"name"`
	Type   string `json:"type"`
	Server string `json:"server,omitempty"`
	Port   int    `json:"port,omitempty"`
}

type inspectGroupDTO struct {
	Name    string   `json:"name"`
	Type    string   `json:"type"`
	Members []string `json:"members"`
}

// inspectConfigJSON 是 InspectConfig 的平台无关实现，便于在宿主机上单测。
// 只读本地文件与 provider 的本地缓存/file 源，不发起任何网络请求；
// proxy-providers 有本地缓存或 file 来源时按运行时同样规则展开节点与组成员，
// 使仅依赖 provider 的订阅也能被 MCP 枚举与选择。
func inspectConfigJSON(cfgPath string) string {
	cfg, err := sub.Load(context.Background(), cfgPath)
	if err != nil {
		return marshalInspectError(err.Error())
	}
	if len(cfg.ProxyProviders) > 0 {
		// 配置目录与运行时一致（config.yaml 所在目录），相对 provider 路径与缓存位置才能对上。
		pm := provider.New(cfg.ProxyProviders, filepath.Dir(cfgPath), nil)
		if pm.LoadOffline() > 0 {
			pm.Apply(cfg)
		}
	}

	proxies := make([]inspectProxyDTO, 0, len(cfg.Proxies))
	names := make([]string, 0, len(cfg.Proxies))
	for _, p := range cfg.Proxies {
		name := strings.TrimSpace(p.Name)
		if name == "" {
			continue
		}
		names = append(names, name)
		proxies = append(proxies, inspectProxyDTO{
			Name:   name,
			Type:   p.Type,
			Server: p.Server,
			Port:   p.Port,
		})
	}
	groups := make([]inspectGroupDTO, 0, len(cfg.ProxyGroups))
	for _, g := range cfg.ProxyGroups {
		name := strings.TrimSpace(g.Name)
		if name == "" {
			continue
		}
		seen := make(map[string]bool, len(g.Proxies))
		members := make([]string, 0, len(g.Proxies))
		add := func(m string) {
			m = strings.TrimSpace(m)
			if m == "" || seen[m] {
				return
			}
			seen[m] = true
			members = append(members, m)
		}
		for _, m := range g.Proxies {
			add(m)
		}
		if g.IncludeAll {
			for _, n := range names {
				add(n)
			}
		}
		groups = append(groups, inspectGroupDTO{
			Name:    name,
			Type:    g.Type,
			Members: members,
		})
	}
	b, err := json.Marshal(map[string]any{
		"proxies":  proxies,
		"groups":   groups,
		"rules":    cfg.Stats.Rules,
		"warnings": cfg.Stats.Warnings,
	})
	if err != nil {
		return marshalInspectError(err.Error())
	}
	return string(b)
}

func marshalInspectError(msg string) string {
	b, _ := json.Marshal(map[string]any{"error": msg})
	return string(b)
}
