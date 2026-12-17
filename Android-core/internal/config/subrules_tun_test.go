package config

import "testing"

func TestParseSubRulesAndTunPackages(t *testing.T) {
	y := `
tun:
  enable: true
  include-package: [com.a.app, "com.b.app"]
  exclude-package: com.c.app, com.d.app, com.a.app
sub-rules:
  net:
    - NETWORK,udp,DIRECT
    - MATCH,PROXY
rules:
  - SUB-RULE,(NETWORK,tcp),net
  - MATCH,DIRECT
`
	c, err := Parse([]byte(y))
	if err != nil {
		t.Fatal(err)
	}
	if len(c.SubRules["net"]) != 2 || c.SubRules["net"][1] != "MATCH,PROXY" {
		t.Fatalf("sub-rules 解析不对: %#v", c.SubRules)
	}
	inc, exc := c.TunIncludePackages, c.TunExcludePackages
	if len(inc) != 2 || inc[0] != "com.a.app" || inc[1] != "com.b.app" {
		t.Fatalf("include-package 解析不对: %#v", inc)
	}
	if len(exc) != 3 || exc[0] != "com.c.app" || exc[1] != "com.d.app" || exc[2] != "com.a.app" {
		t.Fatalf("exclude-package 解析不对: %#v", exc)
	}
	if len(c.Rules) != 2 {
		t.Fatalf("rules 解析不对: %#v", c.Rules)
	}
}