package core

import (
	"strings"
	"testing"

	"github.com/HagimeLab/SiphonGe/internal/config"
)

func TestConfigAuditWithAPIDisabled(t *testing.T) {
	open := &config.Config{ExternalController: "0.0.0.0:9090"}
	if lines := ConfigAudit(open, tunOverrides{FakeIP: true}); !strings.Contains(strings.Join(lines, "\n"), "完全开放") {
		t.Fatalf("api enabled audit should warn about public controller: %v", lines)
	}
	lines := strings.Join(ConfigAuditWith(open, tunOverrides{FakeIP: true}, false), "\n")
	if strings.Contains(lines, "完全开放") {
		t.Fatalf("api disabled audit must not warn about open exposure: %s", lines)
	}
	if !strings.Contains(lines, "不会监听") {
		t.Fatalf("api disabled audit should note controller will not listen: %s", lines)
	}
	if got := ConfigAuditWith(&config.Config{}, tunOverrides{FakeIP: true}, false); len(got) != 0 {
		t.Fatalf("plain config with api disabled should produce no audit lines, got %v", got)
	}
}
