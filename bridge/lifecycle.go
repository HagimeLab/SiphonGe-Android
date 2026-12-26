//go:build android

package bridge

import (
	"context"
	"errors"
	"github.com/HagimeLab/SiphonGe/internal/core"
	"github.com/HagimeLab/SiphonGe/internal/netx"
	"github.com/HagimeLab/SiphonGe/internal/tun"
	"log"
	"net"
	"path/filepath"
	"runtime"
	"runtime/debug"
	"strings"
	"syscall"
	"time"
)

// Init 注册 fd 保护回调与上游 DNS。可重复调用（换网后 DNS 会变）。
func Init(p Protector, dnsUpstream string) {
	mu.Lock()
	defer mu.Unlock()
	protect = p
	// dnsUpstream 可能是逗号分隔的多个上游（给 netx 多解析器并发用），
	// 但内核 Options.DefaultDNS 只接受单个地址：喂给它整串会拼出
	// "udp://a,b,c" 这种非法上游，导致 VPN 的 DNS 引擎整体失效、打不开外网。
	dnsAddr = ""
	if p != nil {
		netx.SetProtect(func(fd int) bool { return p.Protect(int32(fd)) })
	}
	if dnsUpstream != "" {
		netx.SetDNSServer(dnsUpstream)
		first := dnsUpstream
		if i := strings.IndexAny(first, ",; "); i >= 0 {
			first = first[:i]
		}
		first = strings.TrimSpace(first)
		if first != "" {
			if ip := net.ParseIP(first); ip != nil && strings.Contains(first, ":") && !strings.HasPrefix(first, "[") {
				first = "[" + first + "]:53"
			}
			dnsAddr = first
		}
	} else {
		netx.ClearDNSServer()
	}
	// 底层网络切换（Wi-Fi ↔ 热点/蜂窝）后，旧网络解析出来的节点 IP 可能已经
	// 不可达，继续用缓存会让整组节点在几十秒内持续超时，这里必须整体作废。
	netx.ClearResolveCache()
	lastErr = ""
}

// AttachFD 把一个已经 detach 的 TUN fd 交给内核。
func AttachFD(fd int32) error {
	mu.Lock()
	defer mu.Unlock()
	if fd < 0 {
		err := errors.New("TUN fd 非法")
		lastErr = err.Error()
		return err
	}
	if err := tun.AttachFD(int(fd)); err != nil {
		lastErr = err.Error()
		return err
	}
	lastErr = ""
	return nil
}

// Start 启动内核并接管传入的 TUN fd。cfgPath 指向应用私有目录里的 config.yaml。
func Start(cfgPath string, fd int32) error {
	mu.Lock()
	defer mu.Unlock()

	if cfgPath == "" {
		err := errors.New("配置文件路径为空")
		lastErr = err.Error()
		return err
	}
	if fd < 0 {
		err := errors.New("TUN fd 非法")
		lastErr = err.Error()
		return err
	}

	if inst != nil {
		_ = inst.Close()
		inst = nil
		runCfgPath = ""
	}
	if lifeCancel != nil {
		lifeCancel()
	}
	lifeCtx, lifeCancel = context.WithCancel(context.Background())

	// 首次启动时设定 Go 运行时的内存策略（GOGC / 软内存上限）。
	tuneRuntime()

	opts := core.DefaultOptions(cfgPath)
	opts.TunEnable = true
	opts.TunIPv6 = true // 接管 IPv6，避免双栈网络下 v6 绕过隧道
	opts.TunFD = int(fd)
	// 控制面收敛（M4.3）：App 全部经 gomobile 进程内调用，不依赖 127.0.0.1:9090 REST，
	// 默认不监听任何控制面端口（此前硬编码 9090 常驻监听，既占端口又多一个同机攻击面）。
	opts.DisableAPI = true
	// 配置里没写 dns: 段时，内核至少要有一条能用的直连上游；
	// 这里把平台给的系统 DNS（Wi-Fi/蜂窝的实际解析服务器）注入进去。
	opts.DefaultDNS = dnsAddr

	started, err := core.Start(lifeCtx, opts)
	if err != nil {
		lastErr = err.Error()
		runCfgPath = ""
		return err
	}
	if saved := loadPersistedSelection(cfgPath); saved.Member != "" || saved.Node != "" {
		started.Router().RestoreStartupSelection(saved.Group, saved.Member, saved.Node)
		// 嵌套 select 组：逐层恢复子组选择（顺序由保存时从主组向下）。
		for _, step := range saved.Path {
			if step.Group == "" || step.Member == "" {
				continue
			}
			started.Router().SelectGroup(step.Group, step.Member)
		}
		if saved.Node != "" {
			log.Printf("[选点] 恢复上次选择：%s（%s）", saved.Node, saved.Member)
		}
	}
	inst = started
	if p, aerr := filepath.Abs(cfgPath); aerr == nil {
		runCfgPath = filepath.Clean(p)
	} else {
		runCfgPath = filepath.Clean(cfgPath)
	}
	lastErr = ""
	// core.Start 已经把 log 接到 logbuf 了，这行会出现在 App 的「日志」页里，便于确认策略生效。
	log.Printf("[内存] Go 运行时策略：GOGC=50，软上限=%dMB", rtMemMB)
	return nil
}

// ReplaceFD 换网后替换数据面 fd，同时断开旧网络上的在途连接并重置持久出站。
func ReplaceFD(fd int32) error {
	if fd < 0 {
		err := errors.New("TUN fd 非法")
		setLastErr(err.Error())
		return err
	}
	mu.RLock()
	cur := inst
	if cur == nil {
		mu.RUnlock()
		// 内核已经停了，没人接管这个新 fd：由桥接层负责关闭，避免 fd 泄漏
		_ = syscall.Close(int(fd))
		err := errors.New("内核未运行")
		setLastErr(err.Error())
		return err
	}
	err := cur.ReplaceFD(int(fd), true)
	mu.RUnlock()
	if err != nil {
		// 失败时内核未接管 fd（只有 newFDDevice 构造成功才会进入设备持有），由桥接层关闭
		_ = syscall.Close(int(fd))
		setLastErr(err.Error())
		return err
	}
	setLastErr("")
	return nil
}

// ResetNetwork 清连接并重绑数据面（同网卡换网时用）。
func ResetNetwork() error {
	mu.RLock()
	cur := inst
	if cur == nil {
		mu.RUnlock()
		err := errors.New("内核未运行")
		setLastErr(err.Error())
		return err
	}
	netx.ClearResolveCache() // 换了底层网络，节点域名解析结果全部作废
	cur.ResetNetwork()
	mu.RUnlock()
	setLastErr("")
	return nil
}

// Stop 优雅关闭内核并释放所有端口与 TUN 设备。
func Stop() {
	// 先取消在飞测速/探活：它们可能正持读锁做网络 IO，等写锁前必须先打断，
	// 否则 Stop 会一直等到探测超时。
	CancelSpeedTest()
	mu.RLock()
	cancel := lifeCancel
	mu.RUnlock()
	if cancel != nil {
		cancel()
	}
	mu.Lock()
	cur := inst
	if cur != nil && runCfgPath != "" {
		// 断开前把当前实际选中的节点落盘，下次开启优先从它恢复。
		savePersistedSelection(cur.Router(), runCfgPath)
	}
	inst = nil
	runCfgPath = ""
	if lifeCancel != nil {
		lifeCancel()
		lifeCancel = nil
	}
	if cur != nil {
		_ = cur.Close()
		// 内核对象虽然都释放了，但 Go 运行时只会让后台 scavenger 慢慢把空闲页还回去，
		// 实测断开后 Native Heap 还挂着 50MB 上下。这里隔半秒主动 GC + 归还（等残余
		// 协程收尾）；整段在写锁下检查 + 执行，期间用户又点了连接就不插手新实例的堆。
		// 仅在真正停掉了实例时调度；重复 Stop（shutdownInternal + onDestroy 兜底）不重复触发。
		go func() {
			time.Sleep(500 * time.Millisecond)
			mu.Lock()
			if inst == nil {
				debug.FreeOSMemory()
				var ms runtime.MemStats
				runtime.ReadMemStats(&ms)
				log.Printf("[内存] 内核已停止并归还空闲页：堆存活 %dMB，运行时保留 %dMB（其中已归还 OS %dMB），协程 %d",
					ms.HeapAlloc>>20, ms.Sys>>20, ms.HeapReleased>>20, runtime.NumGoroutine())
			}
			mu.Unlock()
		}()
	}
	mu.Unlock()
	netx.ClearResolveCache()
}

// IsRunning 返回内核是否处于运行态。
func IsRunning() bool {
	mu.RLock()
	defer mu.RUnlock()
	return inst != nil
}

// LastError 最近一次失败原因，UI 展示用。
func LastError() string {
	mu.RLock()
	defer mu.RUnlock()
	return lastErr
}

// UpstreamDNS 回显当前上游 DNS，便于排查。
func UpstreamDNS() string {
	mu.RLock()
	defer mu.RUnlock()
	return dnsAddr
}
