package sub

import (
	"strings"
	"testing"
)

// 裸链接订阅的"规则模式"必须带默认分流：国内/私人直连、境外走节点。
// 回归点：以前只合成一条 MATCH → 节点选择，等于把规则模式做成全局代理，
// 抖音/微博等国内 App 被绕去境外出口后直接"网络错误 / 视频黑屏"。
func TestBuildFromURIsDefaultSplitRules(t *testing.T) {
	c, err := ParseBytes([]byte("ss://YWVzLTEyOC1nY206cGFzcw@127.0.0.1:8388#n1"), "links.txt")
	if err != nil {
		t.Fatalf("分享链接解析失败: %v", err)
	}
	if c.Mode != "rule" {
		t.Fatalf("默认模式 = %q，期望 rule", c.Mode)
	}
	if len(c.Rules) == 0 || c.Rules[len(c.Rules)-1] != "MATCH,🚀节点选择" {
		t.Fatalf("最后一条规则应为 MATCH → 节点选择，实际 %v", c.Rules)
	}
	want := []string{
		"GEOSITE,cn,DIRECT",
		"GEOSITE,private,DIRECT",
		"GEOSITE,geolocation-!cn,🚀节点选择",
		"GEOIP,CN,DIRECT",
		"IP-CIDR,192.168.0.0/16,DIRECT",
		"DOMAIN-SUFFIX,cn,DIRECT",
	}
	for _, w := range want {
		found := false
		for _, r := range c.Rules {
			if r == w {
				found = true
				break
			}
		}
		if !found {
			t.Errorf("默认分流缺少规则 %q（现有 %v）", w, c.Rules)
		}
	}
	// 域名类规则必须全部排在 IP 类规则前面：TUN + fake-ip 下，命中规则之前出现
	// 任何 IP 类规则都会强制先做一次真实 DNS 解析，被墙域名会白等解析超时。
	seenIP := false
	for _, r := range c.Rules {
		if strings.HasPrefix(r, "IP-CIDR") || strings.HasPrefix(r, "GEOIP") || strings.HasPrefix(r, "IP-CIDR6") {
			seenIP = true
			continue
		}
		if seenIP && (strings.HasPrefix(r, "GEOSITE") || strings.HasPrefix(r, "DOMAIN")) {
			t.Fatalf("域名规则 %q 排在 IP 类规则之后，会迫使 fake-ip 路径先做 DNS", r)
		}
	}
	if c.Stats.Rules != len(c.Rules) {
		t.Fatalf("Stats.Rules = %d，期望 %d", c.Stats.Rules, len(c.Rules))
	}
}