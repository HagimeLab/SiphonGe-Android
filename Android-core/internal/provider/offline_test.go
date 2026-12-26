package provider

import (
	"os"
	"path/filepath"
	"testing"

	"github.com/HagimeLab/SiphonGe/internal/config"
)

func TestLoadOfflineReadsCacheWithoutFetching(t *testing.T) {
	dir := t.TempDir()
	cacheDir := filepath.Join(dir, "providers")
	if err := os.MkdirAll(cacheDir, 0o755); err != nil {
		t.Fatal(err)
	}
	body := `proxies:
  - {name: "香港缓存01", type: ss, server: 1.2.3.4, port: 443, cipher: aes-128-gcm, password: x}
  - {name: "香港缓存02", type: ss, server: 1.2.3.5, port: 443, cipher: aes-128-gcm, password: x}
`
	if err := os.WriteFile(filepath.Join(cacheDir, "air.yaml"), []byte(body), 0o644); err != nil {
		t.Fatal(err)
	}
	// URL 指向必然连不上的地址：若 LoadOffline 误联网会超时/失败并拿不到节点。
	specs := map[string]config.ProxyProvider{
		"air": {Type: "http", URL: "http://127.0.0.1:1/never", Path: "providers/air.yaml"},
	}
	m := New(specs, dir, t.Logf)
	if got := m.LoadOffline(); got != 2 {
		t.Fatalf("LoadOffline 应从缓存读 2 个节点，实际 %d", got)
	}
}

func TestLoadOfflineSkipsRemoteWithoutCacheAndReadsFileProvider(t *testing.T) {
	dir := t.TempDir()
	src := filepath.Join(dir, "local.yaml")
	body := `proxies:
  - {name: "本地文件01", type: ss, server: 1.2.3.6, port: 443, cipher: aes-128-gcm, password: x}
`
	if err := os.WriteFile(src, []byte(body), 0o644); err != nil {
		t.Fatal(err)
	}
	specs := map[string]config.ProxyProvider{
		"remote": {Type: "http", URL: "http://127.0.0.1:1/unreachable"},
		"local":  {Type: "file", Path: src},
	}
	m := New(specs, dir, t.Logf)
	if got := m.LoadOffline(); got != 1 {
		t.Fatalf("应只加载 file provider 的 1 个节点并跳过无缓存 http provider，实际 %d", got)
	}
	cfg := &config.Config{ProxyGroups: []config.ProxyGroup{{Name: "g", Type: "select", Use: []string{"local", "remote"}}}}
	m.Apply(cfg)
	if len(cfg.Proxies) != 1 || cfg.Proxies[0].Name != "本地文件01" {
		t.Fatalf("Apply 后节点 = %+v", names(cfg.Proxies))
	}
	if len(cfg.ProxyGroups[0].Proxies) != 1 {
		t.Fatalf("use 组成员 = %v", cfg.ProxyGroups[0].Proxies)
	}
}
