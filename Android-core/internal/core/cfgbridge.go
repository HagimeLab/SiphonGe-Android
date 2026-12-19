package core

import (
	"fmt"
	"net"
	"strings"

	"github.com/HagimeLab/SiphonGe/internal/config"
)

type tunOverrides struct {
	IPv6        bool
	FakeIP      bool
	FakeIPRange string
}

// ResolveTunOverrides 计算 TUN 侧最终生效的开关（显式 flag > YAML > 默认值）。
func ResolveTunOverrides(cfg *config.Config, flagIPv6, flagFakeIP bool, flagFakeRange string, set map[string]bool) tunOverrides {
	o := tunOverrides{IPv6: flagIPv6, FakeIP: flagFakeIP, FakeIPRange: flagFakeRange}
	if cfg == nil {
		return o
	}
	if !set["tun-ipv6"] && cfg.IPv6 {
		o.IPv6 = true
	}
	if !set["tun-fakeip-range"] && cfg.DNSOpts.FakeIPRange != "" {
		o.FakeIPRange = cfg.DNSOpts.FakeIPRange
	}
	if !set["tun-fakeip"] && cfg.DNSOpts.Enabled() {
		switch cfg.DNSOpts.EnhancedMode {
		case "redir-host":
			o.FakeIP = false
		case "fake-ip":
			o.FakeIP = true
		}
	}
	return o
}

// ConfigAudit 列出“配置里写了、但当前内核不会照做”的字段。
// apiEnabled 为 false（Options.DisableAPI）时不再对 external-controller 做开放面告警，
// 因为控制面根本没启动。ConfigAudit 保留旧签名等价于 apiEnabled=true。
func ConfigAudit(cfg *config.Config, o tunOverrides) []string {
	return ConfigAuditWith(cfg, o, true)
}

// ConfigAuditWith 同 ConfigAudit，可指定本次启动是否启用 HTTP 控制面。
func ConfigAuditWith(cfg *config.Config, o tunOverrides, apiEnabled bool) []string {
	if cfg == nil {
		return nil
	}
	var out []string
	if cfg.RedirPort > 0 {
		out = append(out, fmt.Sprintf("redir-port: %d 未生效：本内核不做 redir 入站（只支持 mixed / http / socks5），该字段仅出现在 /configs 回显里", cfg.RedirPort))
	}
	if lv := strings.ToLower(strings.TrimSpace(cfg.LogLevel)); lv != "" && lv != "info" {
		out = append(out, fmt.Sprintf("log-level: %q 未生效：内核日志不分级（全部输出），/logs 的级别是按关键字推断的，该字段仅用于面板显示", cfg.LogLevel))
	}
	if cfg.IPv6 && !o.IPv6 {
		out = append(out, "ipv6: true 被命令行 -tun-ipv6=false 覆盖，TUN 不会接管 IPv6")
	}
	if cfg.DNSOpts.Enabled() && cfg.DNSOpts.EnhancedMode == "redir-host" && o.FakeIP {
		out = append(out, "dns.enhanced-mode: redir-host 被命令行 -tun-fakeip 覆盖，仍按 fake-ip 运行")
	}
	if cfg.DNSOpts.Enabled() && cfg.DNSOpts.EnhancedMode == "redir-host" && !o.FakeIP {
		out = append(out, "dns.enhanced-mode: redir-host：TUN 不再分配假 IP，域名规则改由 sniffer 嗅探承担；未写 sniffer 段时请确认 -tun-sniff 为开")
	}
	switch strings.ToLower(strings.TrimSpace(cfg.Mode)) {
	case "", "rule", "global", "direct":
	default:
		out = append(out, fmt.Sprintf("mode: %q 不认识，运行时按 rule 处理（只支持 rule / global / direct）", cfg.Mode))
	}
	if cfg.AllowLan && cfg.Secret == "" && len(cfg.Authentication) == 0 {
		out = append(out, "allow-lan: true 且 secret / authentication 都为空：同网段任何人都能直接使用这个代理（开放代理），建议至少配置入站 authentication")
	}
	if apiEnabled && publiclyBound(cfg.ExternalController) && cfg.Secret == "" {
		out = append(out, fmt.Sprintf("external-controller: %s 监听在非回环地址且没有 secret：控制面 API 对同网段完全开放", cfg.ExternalController))
	}
	if !apiEnabled && strings.TrimSpace(cfg.ExternalController) != "" {
		out = append(out, fmt.Sprintf("external-controller: %s 已配置但本次启动禁用了控制面（DisableAPI），不会监听", cfg.ExternalController))
	}
	return out
}

func resolveBindHost(cfg *config.Config) string {
	if cfg == nil || !cfg.AllowLan {
		return "127.0.0.1"
	}
	h := strings.TrimSpace(cfg.BindAddress)
	if !cfg.BindAddressSet || h == "" || h == "*" {
		return "0.0.0.0"
	}
	return h
}

func publiclyBound(addr string) bool {
	if strings.TrimSpace(addr) == "" {
		return false
	}
	host, _, err := net.SplitHostPort(addr)
	if err != nil {
		return false
	}
	switch host {
	case "127.0.0.1", "localhost", "::1":
		return false
	case "", "0.0.0.0", "::", "[::]":
		return true
	}
	if ip := net.ParseIP(strings.Trim(host, "[]")); ip != nil {
		return !ip.IsLoopback()
	}
	return false
}

func logConfigAudit(lines []string, printf func(string, ...any)) {
	for _, l := range lines {
		printf("[配置审计] %s", l)
	}
}
