//go:build android

package bridge

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"github.com/HagimeLab/SiphonGe/internal/config"
	"github.com/HagimeLab/SiphonGe/internal/netx"
	"github.com/HagimeLab/SiphonGe/internal/sub"
	"io"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"
)

// ReloadConfig 从磁盘重新读取当前配置文件并热切换路由、DNS 与 TUN 嗅探设置。
func ReloadConfig() error {
	mu.RLock()
	cur := inst
	if cur == nil {
		mu.RUnlock()
		return errors.New("内核未运行")
	}
	err := cur.Reload("", true)
	mu.RUnlock()
	if err != nil {
		setLastErr(err.Error())
		return err
	}
	netx.ClearResolveCache()
	setLastErr("")
	return nil
}

// ImportConfig 导入配置或订阅（支持 http/https 订阅链接、Clash YAML、分享链接或 Base64 订阅文本），
// 校验通过后原子写入 outPath；只有当 outPath 正是当前运行内核加载的配置文件时才热重载。
// 探测/校验用的临时文件（如 cacheDir/sub_probe_*.yaml）只落盘、不触碰运行中的内核。
func ImportConfig(raw string, outPath string) error {
	text := strings.TrimSpace(raw)
	if text == "" {
		return errors.New("配置或订阅内容为空")
	}
	if outPath == "" {
		return errors.New("目标路径为空")
	}

	var data []byte
	if sub.IsRemote(text) {
		ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
		defer cancel()
		// 使用 netx.Dialer：即使 VPN 已开启，拉取订阅也会自动 protect 绕过 TUN。
		dialer := netx.Dialer(15 * time.Second)
		tr := &http.Transport{DialContext: dialer.DialContext}
		defer tr.CloseIdleConnections()
		client := &http.Client{
			Timeout:   30 * time.Second,
			Transport: tr,
		}
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, text, nil)
		if err != nil {
			return fmt.Errorf("订阅地址非法: %w", err)
		}
		req.Header.Set("User-Agent", "clash-verge/v2.0 pv-kernel")
		req.Header.Set("Accept", "*/*")
		resp, err := client.Do(req)
		if err != nil {
			return fmt.Errorf("拉取订阅失败: %w", err)
		}
		defer resp.Body.Close()
		if resp.StatusCode != http.StatusOK {
			return fmt.Errorf("拉取订阅失败: HTTP %d", resp.StatusCode)
		}
		const maxSubBytes = 32 << 20
		// 多读 1 字节用于识别"超过上限被截断"，而不是静默拿到半份订阅去解析
		b, err := io.ReadAll(io.LimitReader(resp.Body, maxSubBytes+1))
		if err != nil {
			return fmt.Errorf("读取订阅响应失败: %w", err)
		}
		if len(b) > maxSubBytes {
			return fmt.Errorf("订阅内容超过 %dMB 上限", maxSubBytes>>20)
		}
		data = b
	} else {
		data = []byte(text)
	}

	if _, err := sub.ParseBytes(data, outPath); err != nil {
		return fmt.Errorf("配置校验失败: %w", err)
	}

	dir := filepath.Dir(outPath)
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return err
	}
	// 用 CreateTemp 生成唯一临时名再原子替换：并发导入同一目标路径时不会互相覆盖半成品
	f, err := os.CreateTemp(dir, filepath.Base(outPath)+".tmp-*")
	if err != nil {
		return err
	}
	tmp := f.Name()
	cleanupTmp := true
	defer func() {
		if cleanupTmp {
			_ = os.Remove(tmp)
		}
	}()
	if _, err := f.Write(data); err != nil {
		_ = f.Close()
		return err
	}
	if err := f.Close(); err != nil {
		return err
	}
	if err := os.Rename(tmp, outPath); err != nil {
		return err
	}
	cleanupTmp = false

	mu.RLock()
	cur := inst
	runningPath := runCfgPath
	reload := cur != nil && samePath(runningPath, outPath)
	var reloadErr error
	if reload {
		reloadErr = cur.Reload(outPath, true)
	}
	mu.RUnlock()
	if reload {
		if reloadErr != nil {
			return fmt.Errorf("配置已保存，但热重载失败: %w", reloadErr)
		}
		// 热重载可能切了订阅/节点域名，旧解析缓存一并作废
		netx.ClearResolveCache()
	} else if cur != nil {
		log.Printf("[配置] 已写入 %s（非运行配置，跳过热重载）", filepath.Base(outPath))
	}
	return nil
}

// ConfigSummary 离线或在线校验配置并返回节点/规则统计 JSON：
// {"proxies":N,"groups":N,"rules":N,"warnings":[...]}。
func ConfigSummary(cfgPath string) string {
	cfg, err := sub.Load(context.Background(), cfgPath)
	if err != nil {
		b, _ := json.Marshal(map[string]any{"error": err.Error()})
		return string(b)
	}
	fakeIP := cfg.DNSOpts.FakeIPRange
	if fakeIP == "" {
		fakeIP = "198.19.0.0/16"
	}
	b, _ := json.Marshal(map[string]any{
		"proxies":  cfg.Stats.Proxies,
		"groups":   cfg.Stats.Groups,
		"rules":    cfg.Stats.Rules,
		"warnings": cfg.Stats.Warnings,
		"fakeIp":   fakeIP,
	})
	return string(b)
}

// TunPackages 返回配置里 tun.include-package / exclude-package（Android 分应用代理）：
// {"include":[...],"exclude":[...]}。解析失败返回空列表而不是报错，避免拖垮 VPN 建立。
func TunPackages(cfgPath string) string {
	res := map[string][]string{"include": {}, "exclude": {}}
	cfg, err := sub.Load(context.Background(), cfgPath)
	if err == nil && cfg != nil {
		if cfg.TunIncludePackages != nil {
			res["include"] = cfg.TunIncludePackages
		}
		if cfg.TunExcludePackages != nil {
			res["exclude"] = cfg.TunExcludePackages
		}
	}
	b, _ := json.Marshal(res)
	return string(b)
}

// TunMTU 返回配置里 tun.mtu 的生效值（未配置或非法时为 1500），
// 供 VpnService.Builder.setMtu() 与内核 MTU 保持一致（M4.2）。
func TunMTU(cfgPath string) int32 {
	cfg, err := sub.Load(context.Background(), cfgPath)
	if err == nil && cfg != nil {
		if mtu, present, valid := config.TunMTU(cfg); present && valid {
			return int32(mtu)
		}
	}
	return config.DefaultTunMTU
}
