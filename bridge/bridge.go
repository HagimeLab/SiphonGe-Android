//go:build android

// Package bridge 是 gomobile bind 的入口，只暴露 Kotlin 需要的最小面。
//
// 所有方法均遵循 gomobile 类型约束（基本类型 / error / 简单回调接口），
// 边界整型统一使用 int32（对应 Java/Kotlin Int，与 Android VpnService.protect/detachFd 一致），
// 结构化列表（节点组、流量、日志）统一以 JSON 字符串返回。
package bridge

import (
	"context"
	"fmt"
	"github.com/HagimeLab/SiphonGe/internal/core"
	"os"
	"path/filepath"
	"runtime/debug"
	"strings"
	"sync"
)

// Protector 由 Kotlin 侧实现，内部转 VpnService.protect(fd)。
type Protector interface {
	Protect(fd int32) bool
}

var (
	// mu 保护内核实例生命周期：Start/Stop 持写锁，其余使用 inst 的操作持读锁，
	// 避免"解锁后继续调用 cur.*"时被并发 Stop→Close 释放（use-after-close）。
	mu      sync.RWMutex
	inst    *core.Instance
	protect Protector
	dnsAddr string
	lastErr string
	// lifeCtx 跟随当前内核实例生命周期：Stop 时取消，进行中的探活/出口查询等
	// 网络操作会立即返回，从而尽快释放读锁让 Stop 拿到写锁。
	lifeCtx    context.Context = context.Background()
	lifeCancel context.CancelFunc
	// runCfgPath 是当前运行内核实际加载的配置文件绝对路径。
	// ImportConfig 只有在写入路径与它一致时才允许热重载——校验/探测用的临时文件
	// （cacheDir/sub_probe_*.yaml）绝不能把正在运行的配置顶掉。
	runCfgPath string

	rtTuned sync.Once
	rtMemMB int64 // tuneRuntime 定下的 GOMEMLIMIT（MB），仅用于日志
)

// samePath 判断两个路径是否指向同一个文件（尽量做绝对化 + 符号链接解析）。
func samePath(a, b string) bool {
	if a == "" || b == "" {
		return false
	}
	abs := func(p string) string {
		if q, err := filepath.Abs(p); err == nil {
			p = q
		}
		if r, err := filepath.EvalSymlinks(p); err == nil {
			p = r
		}
		return filepath.Clean(p)
	}
	return abs(a) == abs(b)
}

// tuneRuntime 一次性设置 Go 运行时的内存策略（移动端内存优先）。
//
//   - GOGC=50：默认 100 时堆可以涨到存活集的 2 倍；代理进程里还有
//     gVisor 每连接接收缓冲、UDP NAT 会话缓冲这类"按需吃内存"的对象，
//     压到 1.5 倍能把峰值压下来，代价只是 GC 稍微勤一点（并发 GC，停顿亚毫秒级）。
//   - GOMEMLIMIT：按设备物理内存给一个软上限（/proc/meminfo 的 MemTotal/64，
//     夹在 64–192MB）。堆逼近这个数时运行时会提前回收，而不是等系统低内存杀进程。
//
// 只在首次 Start 时做：SetGCPercent 是全局设置，重复调用没意义。
func tuneRuntime() {
	rtTuned.Do(func() {
		debug.SetGCPercent(50)
		limit := int64(128 << 20)
		if data, err := os.ReadFile("/proc/meminfo"); err == nil {
			// 第一行形如 "MemTotal:       16169604 kB"
			line := string(data)
			if i := strings.IndexByte(line, '\n'); i > 0 {
				line = line[:i]
			}
			var kb int64
			if _, err := fmt.Sscanf(line, "MemTotal: %d kB", &kb); err == nil && kb > 0 {
				limit = kb * 1024 / 64
			}
		}
		if limit < 64<<20 {
			limit = 64 << 20
		}
		if limit > 192<<20 {
			limit = 192 << 20
		}
		debug.SetMemoryLimit(limit)
		rtMemMB = limit >> 20
	})
}

// buildVersion 由 build/build-bridge.{sh,ps1} 通过
// -ldflags "-X=github.com/HagimeLab/SiphonGe/bridge.buildVersion=<version>-core" 注入；
// 裸跑 go test/build 时保留 dev 兜底值。
var buildVersion = "dev"

// Version 供 UI 显示桥接层版本。
func Version() string { return buildVersion }

func setLastErr(s string) {
	mu.Lock()
	lastErr = s
	mu.Unlock()
}
