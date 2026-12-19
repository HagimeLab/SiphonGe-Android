//go:build android

package bridge

import (
	"log"
	"net/netip"
	"sync"
	"sync/atomic"
	"time"

	"github.com/HagimeLab/SiphonGe/internal/procinfo"
)

// ProcLookup 由 Kotlin 侧实现：Android 上“这条连接属于哪个应用”只能靠
// ConnectivityManager.getConnectionOwnerUid（API 29+）反查 uid，再经 PackageManager
// 映射包名。系统版本低、查询异常或连接已消失时返回 -1 / 空串，内核自动降级为
// “无进程信息”（PROCESS-NAME / PROCESS-PATH 规则不命中），不影响其余分流。
type ProcLookup interface {
	// PackageName 把 uid 映射成包名（Kotlin 侧建议做缓存）。
	PackageName(uid int32) string
	// OwnerUID 按连接端点反查所属 uid，失败返回 -1。
	OwnerUID(udp bool, srcIP string, srcPort int32, dstIP string, dstPort int32) int32
}

type procCacheKey struct {
	udp      bool
	src, dst string
}

type procCacheEnt struct {
	pkg string
	exp time.Time
}

const (
	procCacheHitTTL  = 10 * time.Second
	procCacheMissTTL = 2 * time.Second
	procCacheMax     = 4096
)

var (
	procMu      sync.Mutex
	procLookup  ProcLookup
	procCacheMu sync.Mutex
	procCache   = make(map[procCacheKey]procCacheEnt, 256)
	procHitOnce atomic.Bool // 首次成功反查到包名时打一条日志，便于真机确认按应用分流链路生效
)

// SetProcLookup 注册/撤销 Android 进程反查实现（nil 表示撤销）。
//
// 在 TUN 数据面每建一条连接都会查一次归属：这里用 (协议, 源端点, 目的端点) 做短 TTL 缓存，
// 避免 UDP 高频包或同站点多条连接每次都跨 JNI + 系统调用；命中缓存为空（查不到）的 TTL 更短，
// 防止短命连接刚建立时查不到被缓存过久。
func SetProcLookup(p ProcLookup) {
	procMu.Lock()
	procLookup = p
	procMu.Unlock()
	procCacheMu.Lock()
	procCache = make(map[procCacheKey]procCacheEnt, 256)
	procCacheMu.Unlock()
	if p == nil {
		log.Printf("[按应用] 进程反查已撤销，按应用规则不再命中")
		procinfo.SetConnLookup(nil)
		return
	}
	log.Printf("[按应用] 进程反查回调已注册，PROCESS-NAME/PROCESS-PATH 规则可按 uid 命中")
	procHitOnce.Store(false)
	procinfo.SetConnLookup(lookupProc)
}

func lookupProc(network string, src, dst netip.AddrPort) (string, bool) {
	key := procCacheKey{udp: network == "udp", src: src.String(), dst: dst.String()}
	now := time.Now()
	procCacheMu.Lock()
	if e, ok := procCache[key]; ok && now.Before(e.exp) {
		procCacheMu.Unlock()
		return e.pkg, e.pkg != ""
	}
	procCacheMu.Unlock()

	procMu.Lock()
	p := procLookup
	procMu.Unlock()
	pkg := ""
	if p != nil {
		uid := p.OwnerUID(key.udp, src.Addr().Unmap().String(), int32(src.Port()), dst.Addr().Unmap().String(), int32(dst.Port()))
		if uid >= 0 {
			pkg = p.PackageName(uid)
		}
		if pkg != "" && procHitOnce.CompareAndSwap(false, true) {
			log.Printf("[按应用] 进程反查生效：首次命中 uid=%d → %s（%s %s → %s）", uid, pkg, network, src, dst)
		}
	}

	ttl := procCacheHitTTL
	if pkg == "" {
		ttl = procCacheMissTTL
	}
	procCacheMu.Lock()
	if len(procCache) >= procCacheMax {
		procCache = make(map[procCacheKey]procCacheEnt, 256)
	}
	procCache[key] = procCacheEnt{pkg: pkg, exp: now.Add(ttl)}
	procCacheMu.Unlock()
	return pkg, pkg != ""
}
