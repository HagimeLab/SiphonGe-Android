package bridge

import (
	"encoding/json"
	"os"
	"path/filepath"
	"testing"
)

func decodeInspect(t *testing.T, raw string) (proxies []inspectProxyDTO, groups []inspectGroupDTO, errMsg string) {
	t.Helper()
	var out struct {
		Proxies  []inspectProxyDTO `json:"proxies"`
		Groups   []inspectGroupDTO `json:"groups"`
		Error    string            `json:"error"`
		Warnings []string          `json:"warnings"`
	}
	if err := json.Unmarshal([]byte(raw), &out); err != nil {
		t.Fatalf("InspectConfig 返回非 JSON: %v: %s", err, raw)
	}
	return out.Proxies, out.Groups, out.Error
}

func TestInspectConfigParsesNodesAndGroups(t *testing.T) {
	dir := t.TempDir()
	cfg := `proxies:
  - {name: "香港01", type: ss, server: 1.2.3.4, port: 443, cipher: aes-128-gcm, password: x}
  - {name: "日本01", type: ss, server: 1.2.3.5, port: 443, cipher: aes-128-gcm, password: x}
proxy-groups:
  - name: "选择"
    type: select
    proxies: [香港01, 日本01]
  - name: "全部"
    type: select
    include-all: true
rules:
  - MATCH,选择
`
	path := filepath.Join(dir, "config.yaml")
	if err := os.WriteFile(path, []byte(cfg), 0o644); err != nil {
		t.Fatal(err)
	}
	proxies, groups, errMsg := decodeInspect(t, inspectConfigJSON(path))
	if errMsg != "" {
		t.Fatalf("unexpected error: %s", errMsg)
	}
	if len(proxies) != 2 || len(groups) != 2 {
		t.Fatalf("proxies=%d groups=%d", len(proxies), len(groups))
	}
	if len(groups[1].Members) != 2 {
		t.Fatalf("include-all 组成员应展开为 2 个节点，实际 %v", groups[1].Members)
	}
}

func TestInspectConfigExpandsOfflineProviderCache(t *testing.T) {
	dir := t.TempDir()
	if err := os.MkdirAll(filepath.Join(dir, "providers"), 0o755); err != nil {
		t.Fatal(err)
	}
	cache := `proxies:
  - {name: "机场节点01", type: ss, server: 1.2.3.4, port: 443, cipher: aes-128-gcm, password: x}
  - {name: "机场节点02", type: ss, server: 1.2.3.5, port: 443, cipher: aes-128-gcm, password: x}
`
	if err := os.WriteFile(filepath.Join(dir, "providers", "air.yaml"), []byte(cache), 0o644); err != nil {
		t.Fatal(err)
	}
	cfg := `proxy-providers:
  air:
    type: http
    url: http://127.0.0.1:1/never
    path: providers/air.yaml
proxy-groups:
  - name: "选择"
    type: select
    use: [air]
  - name: "全部"
    type: select
    include-all: true
`
	path := filepath.Join(dir, "config.yaml")
	if err := os.WriteFile(path, []byte(cfg), 0o644); err != nil {
		t.Fatal(err)
	}
	proxies, groups, errMsg := decodeInspect(t, inspectConfigJSON(path))
	if errMsg != "" {
		t.Fatalf("unexpected error: %s", errMsg)
	}
	if len(proxies) != 2 {
		t.Fatalf("应离线展开 provider 缓存节点 2 个，实际 %d: %+v", len(proxies), proxies)
	}
	if len(groups) != 2 || len(groups[0].Members) != 2 || len(groups[1].Members) != 2 {
		t.Fatalf("组成员应包含 provider 节点: %+v", groups)
	}
}

func TestInspectConfigReportsParseError(t *testing.T) {
	dir := t.TempDir()
	path := filepath.Join(dir, "config.yaml")
	if err := os.WriteFile(path, []byte("proxies: [\n"), 0o644); err != nil {
		t.Fatal(err)
	}
	_, _, errMsg := decodeInspect(t, inspectConfigJSON(path))
	if errMsg == "" {
		t.Fatal("非法 YAML 应返回 error 字段")
	}
	_, _, errMsg = decodeInspect(t, inspectConfigJSON(filepath.Join(dir, "missing.yaml")))
	if errMsg == "" {
		t.Fatal("不存在的文件应返回 error 字段")
	}
}
