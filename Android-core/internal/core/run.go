package core

import (
	"context"
	"errors"
	"fmt"
	"io"
	"log"
	"net"
	"net/netip"
	"os"
	"path/filepath"
	"runtime"
	"sort"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/HagimeLab/SiphonGe/internal/api"
	"github.com/HagimeLab/SiphonGe/internal/config"
	"github.com/HagimeLab/SiphonGe/internal/dnsx"
	"github.com/HagimeLab/SiphonGe/internal/inbound"
	"github.com/HagimeLab/SiphonGe/internal/logbuf"
	"github.com/HagimeLab/SiphonGe/internal/netx"
	"github.com/HagimeLab/SiphonGe/internal/outbound"
	"github.com/HagimeLab/SiphonGe/internal/provider"
	"github.com/HagimeLab/SiphonGe/internal/router"
	"github.com/HagimeLab/SiphonGe/internal/rule"
	"github.com/HagimeLab/SiphonGe/internal/sub"
	"github.com/HagimeLab/SiphonGe/internal/track"
	"github.com/HagimeLab/SiphonGe/internal/tun"
)

// Instance 表示一个正在运行的 SiphonGe 内核实例。
// 调用方通过 Close() 释放全部监听端口、TUN 设备、路由与后台协程。
type Instance struct {
	cancel   context.CancelFunc
	r        *router.Router
	mx       *inbound.Mixed
	inbounds []*inbound.Mixed
	as       *api.Server
	dnsLn    *dnsListen
	tc       *tunCtl
	tm       *trafficSrc
	wt       *watcher
	cfgPath  string
	closeMu  sync.Once

	// lifeMu 串行化热重载与 Close：Close 先封口再拆资源，避免文件监听/API
	// 触发的热重载在实例关闭过程中继续改 DNS 引擎、换路由快照。
	lifeMu sync.Mutex
	closed bool
}

func (i *Instance) withReload(fn func() error) error {
	i.lifeMu.Lock()
	defer i.lifeMu.Unlock()
	if i.closed {
		return errors.New("内核实例已关闭")
	}
	return fn()
}

// Start 根据 opts 装配并启动完整的 SiphonGe 内核实例。
// 任何关键步骤失败都会自动回滚已启动的资源并返回 error，不会调用 os.Exit/log.Fatal。
func Start(parentCtx context.Context, opts Options) (*Instance, error) {
	if opts.ConfigPath == "" {
		return nil, errors.New("必须指定 ConfigPath")
	}
	if opts.TunMTU <= 0 {
		opts.TunMTU = 1500
	}
	if opts.TunAddr == "" {
		opts.TunAddr = "198.18.0.1"
	}
	if opts.TunFakeIPRange == "" {
		opts.TunFakeIPRange = "198.19.0.0/16"
	}
	if opts.TunMaxUDP <= 0 {
		opts.TunMaxUDP = 2048
	}
	if opts.TunMaxUDPPer <= 0 {
		opts.TunMaxUDPPer = 64
	}
	if opts.TunMaxTCP <= 0 {
		opts.TunMaxTCP = 2048
	}

	if opts.LogOutput != nil {
		log.SetOutput(io.MultiWriter(os.Stderr, logbuf.Default(), opts.LogOutput))
	} else {
		log.SetOutput(io.MultiWriter(os.Stderr, logbuf.Default()))
	}

	ctx, cancel := context.WithCancel(parentCtx)
	cleanupOnErr := true
	defer func() {
		if cleanupOnErr {
			cancel()
			// 平台层交进来的 fd 若还没被 TUN Start 取走，必须在这里关掉，
			// 否则每次启动失败都会漏一条 VPN 隧道。
			if opts.TunFD >= 0 {
				tun.DiscardPendingFD()
			}
		}
	}()

	// fd 一进来就接管：后面任何一步失败都由上面的 defer 统一关掉，
	// 不会出现"配置加载失败但 VPN 隧道还开着"的泄漏。
	if opts.TunFD >= 0 {
		if err := tun.AttachFD(opts.TunFD); err != nil {
			return nil, fmt.Errorf("接管外部 TUN fd 失败: %w", err)
		}
		log.Printf("[TUN] 已接收外部 fd=%d（建网卡/路由/DNS 由平台层负责）", opts.TunFD)
	}

	t0 := time.Now()
	cfg, err := sub.Load(ctx, opts.ConfigPath)
	if err != nil {
		return nil, fmt.Errorf("加载配置失败: %w", err)
	}
	loadMS := time.Since(t0).Milliseconds()

	// M4.2：tun.mtu 可配置。优先级：显式命令行 -tun-mtu > 配置 tun.mtu > 默认 1500。
	if mtu, present, valid := config.TunMTU(cfg); present && !opts.SetFlags["tun-mtu"] {
		if valid {
			opts.TunMTU = mtu
			log.Printf("[TUN] 按配置 tun.mtu=%d 生效", mtu)
		} else {
			log.Printf("[配置] tun.mtu 非法（只接受 %d–%d），沿用 %d", config.MinTunMTU, config.MaxTunMTU, opts.TunMTU)
		}
	}

	var pm *provider.Manager
	if len(cfg.ProxyProviders) > 0 {
		pm = provider.New(cfg.ProxyProviders, filepath.Dir(opts.ConfigPath), log.Printf)
		bp := time.Now()
		got := pm.Bootstrap(ctx)
		added := pm.Apply(cfg)
		log.Printf("[provider] %d 个 provider：缓存加载 %d 个节点，注入后新增 %d 个（%d ms）",
			pm.Len(), got, added, time.Since(bp).Milliseconds())
	}

	t1 := time.Now()
	geoPath := opts.GeoIPPath
	if geoPath == "" {
		dir := filepath.Dir(opts.ConfigPath)
		for _, cand := range []string{filepath.Join(dir, "geoip.dat"), "geoip.dat"} {
			if _, err := os.Stat(cand); err == nil {
				geoPath = cand
				break
			}
		}
	}
	var geo *rule.GeoIP
	if geoPath != "" {
		geo, err = rule.LoadGeoIP(geoPath)
		if err != nil {
			log.Printf("geoip.dat 加载失败（GEOIP 规则将跳过）: %v", err)
		} else if geo != nil {
			log.Printf("geoip.dat 已索引: %s", geoPath)
		}
	}

	gsPath := opts.GeoSitePath
	if gsPath == "" {
		dir := filepath.Dir(opts.ConfigPath)
		for _, cand := range []string{filepath.Join(dir, "geosite.dat"), "geosite.dat"} {
			if _, err := os.Stat(cand); err == nil {
				gsPath = cand
				break
			}
		}
	}
	if gsPath != "" {
		log.Printf("geosite.dat: %s（GEOSITE 规则出现时才加载）", gsPath)
	}

	// 始终建 manager：启动时没有 rule-providers，热重载后新加进来的也要能被加载/索引。
	rm := provider.NewRules(cfg.RuleProviders, filepath.Dir(opts.ConfigPath), log.Printf)
	if len(cfg.RuleProviders) > 0 {
		rp := time.Now()
		ok := rm.Bootstrap(ctx)
		log.Printf("[rule-provider] %d 个 provider：%d 个已加载（%d ms）", rm.Len(), ok, time.Since(rp).Milliseconds())
	}

	// 同样始终持有 Sources 指针：热重载钩子通过它更新 geosite 路径/文件指纹与 sub-rules。
	ps := &provider.Sources{GeoPath: gsPath, Rules: rm, Logf: log.Printf, SubRulesMap: cfg.SubRules}
	src := rule.WithSubRules(ps, cfg.SubRules)

	engine := rule.CompileWithSources(cfg.Rules, geo, src)
	compileMS := time.Since(t1).Milliseconds()
	if cfg.DNSOpts.Enabled() && cfg.DNSOpts.FallbackFilter.GeoIP && geo != nil {
		code := cfg.DNSOpts.FallbackFilter.GeoIPCode
		if code == "" {
			code = "CN"
		}
		log.Printf("[DNS] fallback-filter.geoip：%s 有 %d 条 CIDR（按需取值，热重载后自动跟随新数据）", code, len(geo.Prefixes(code)))
	}
	geo = nil
	runtime.GC()

	PrintStats(cfg, engine, loadMS, compileMS)

	r, err := router.New(cfg, engine)
	if err != nil {
		return nil, fmt.Errorf("构建路由失败: %w", err)
	}

	inst := &Instance{
		cancel:  cancel,
		r:       r,
		cfgPath: opts.ConfigPath,
	}
	defer func() {
		if cleanupOnErr {
			_ = inst.Close()
		}
	}()

	r.SetGeoPath(geoPath)
	r.SetSources(src)
	r.SetReloadHook(func(dir string, c *config.Config) rule.Sources {
		// 新增的 geoip.dat / geosite.dat：启动时目录里没有、后来放进去的，热重载时重新发现。
		if geoPath == "" {
			for _, cand := range []string{filepath.Join(dir, "geoip.dat"), "geoip.dat"} {
				if _, err := os.Stat(cand); err == nil {
					geoPath = cand
					r.SetGeoPath(cand)
					log.Printf("[热重载] geoip.dat 已发现并索引: %s", cand)
					break
				}
			}
		}
		if gsPath == "" {
			for _, cand := range []string{filepath.Join(dir, "geosite.dat"), "geosite.dat"} {
				if _, err := os.Stat(cand); err == nil {
					gsPath = cand
					break
				}
			}
		}
		if gsPath != "" {
			before := ps.GeoPath
			changed := ps.UpdateGeo(gsPath)
			if before == "" && before != gsPath {
				log.Printf("[热重载] geosite.dat 已发现并接上: %s", gsPath)
			} else if changed {
				log.Printf("[热重载] geosite.dat 已更新，重新索引: %s", gsPath)
			}
		}
		if len(c.RuleProviders) > 0 || rm.Len() > 0 {
			added, reloaded, removed := rm.Sync(context.Background(), c.RuleProviders)
			if added+reloaded+removed > 0 {
				log.Printf("[热重载] rule-providers 已同步：新增 %d / 变更 %d / 移除 %d（当前 %d 个）",
					added, reloaded, removed, rm.Len())
			}
		}
		ps.SubRulesMap = c.SubRules
		return ps
	})
	if pm != nil {
		r.SetProviders(pm)
	}
	if !opts.Health {
		r.SetHealth(false)
	}

	port := cfg.MixedPort
	if port == 0 {
		port = cfg.Port
	}
	if port == 0 {
		port = 7890
	}
	if opts.MixedPort != 0 {
		port = opts.MixedPort
	}
	if opts.Debug {
		outbound.Debug = true
	}

	dnsBridge := &router.TUNBridge{R: r}
	sniffInit := sniffCfgFrom(cfg, opts.TunSniff)
	var sniffCur atomic.Pointer[tun.SniffConfig]
	sniffCur.Store(&sniffInit)
	sniffFn := func() tun.SniffConfig { return *sniffCur.Load() }
	if cfg.HasSniffer {
		log.Printf("[sniffer] 已启用 sniffer: 段（enable=%v override-destination=%v TLS %d 端口 / HTTP %d 端口 / skip %d / force %d）",
			sniffInit.Enable, sniffInit.OverrideDestination, len(sniffInit.TLSPorts), len(sniffInit.HTTPPorts),
			len(sniffInit.SkipDomain), len(sniffInit.ForceDomain))
	}

	dnsDeps := dnsx.Deps{
		Tunnel: func(tctx context.Context, dst netip.AddrPort) (dnsx.Session, func(), error) {
			s, rel, err := dnsBridge.OpenUDP(tctx, netip.AddrPort{}, dst, "", false)
			if err != nil {
				return nil, nil, err
			}
			return s, rel, nil
		},
		RuleDial:           r.DialByRules,
		Logf:               log.Printf,
		CountryPrefixes:    r.CountryPrefixes,
		CountryPrefixesGen: r.GeoGen,
	}
	if ps != nil {
		// dnsx 通过方法动态读 Sources：热重载换 geosite.dat / 新增 rule-provider 后自动生效。
		dnsDeps.GeoSiteMatch = ps.MatchGeoSite
		if gsPath != "" {
			log.Printf("[DNS] nameserver-policy 的 geosite: 已接上 geosite.dat")
		}
		dnsDeps.RuleSetMatch = ps.MatchRuleSet
		dnsDeps.RuleSetKnown = ps.HasRuleSet
		if len(cfg.RuleProviders) > 0 {
			log.Printf("[DNS] nameserver-policy 的 rule-set: 已接上 rule-providers")
		}
	}

	// 没写 dns: 段时的默认上游：隧道解析（落地侧看域名）+ 物理链路的系统 DNS +
	// 两个公共 DNS。只有 tunnel:// 一条会出事：节点不可用时隧道解析必挂，而"直连
	// 兜底"要求调用方给出可用的目的地址，TUN 劫持场景里这个地址经常就是应用自己
	// 指定的 :53，于是整批 App 拿不到任何解析结果（表现为连上了但流量永远是 0）。
	// 系统 DNS 也可能是 VPN 作用域内的地址（实测 10.10.1.245 在保护 socket 上超时），
	// 所以再压两条公共 DNS 兜着；引擎是并发竞速，多一条不增加耗时。
	legacy := dnsx.Config{Nameservers: []string{"tunnel://"}, DirectFallback: true}
	seen := map[string]bool{"tunnel://": true}
	add := func(v string) {
		if v == "" || seen[v] {
			return
		}
		seen[v] = true
		legacy.Nameservers = append(legacy.Nameservers, v)
	}
	if sys := strings.TrimSpace(opts.DefaultDNS); sys != "" {
		add("udp://" + sys)
	}
	// 公共 DNS 优先走 DoH（两个地址的证书都含 IP SAN，不需要 bootstrap）：
	// 明文 UDP 53 在校园网/运营商侧经常被丢包或劫持，既慢又不安全。
	add("https://223.5.5.5/dns-query")
	add("https://1.12.12.12/dns-query")
	// 加密上游全部不可用时再退回明文 UDP，保证"永远能解析"。
	legacy.Fallback = []string{"udp://223.5.5.5", "udp://119.29.29.29"}
	dnsEng := &dnsReloader{deps: dnsDeps, legacy: legacy}
	if cfg.DNSOpts.Enabled() {
		dc, warns := dnsx.FromConfig(cfg.DNSOpts, dnsDeps)
		cfg.Stats.Warnings = append(cfg.Stats.Warnings, warns...)
		dnsEng.set(dnsx.New(dc, dnsDeps), cfg.DNSOpts.FakeIPFilter)
		log.Printf("[DNS] 已启用 dns: 段（nameserver %d / fallback %d / policy %d / hosts %d）",
			len(cfg.DNSOpts.Nameserver), len(cfg.DNSOpts.Fallback), len(cfg.DNSOpts.NameserverPolicy), len(cfg.DNSOpts.Hosts))
	} else {
		dnsEng.set(dnsx.New(legacy, dnsDeps), nil)
		log.Printf("[DNS] 未配置 dns: 段，使用内置路径（隧道 → %s → 明文兜底 %s）",
			strings.Join(legacy.Nameservers, " / "), strings.Join(legacy.Fallback, " / "))
	}

	netx.SetLookup(dnsEng.LookupIP)
	if len(cfg.DNSOpts.ProxyServerNameserver) > 0 {
		netx.SetResolverDial(dnsEng.ProxyResolverDial)
		log.Printf("[DNS] proxy-server-nameserver 已接管代理服务器域名解析（%d 个上游）",
			len(cfg.DNSOpts.ProxyServerNameserver))
	} else {
		netx.SetResolverDial(nil)
	}

	dnsLn := &dnsListen{}
	dnsLn.Apply(cfg.DNSOpts.Listen, dnsEng)
	inst.dnsLn = dnsLn

	tunOpts := ResolveTunOverrides(cfg, opts.TunIPv6, opts.TunFakeIP, opts.TunFakeIPRange, opts.SetFlags)
	if tunOpts.IPv6 != opts.TunIPv6 || tunOpts.FakeIP != opts.TunFakeIP || tunOpts.FakeIPRange != opts.TunFakeIPRange {
		log.Printf("[配置] TUN 开关按配置文件生效：ipv6=%v fake-ip=%v fake-ip-range=%s",
			tunOpts.IPv6, tunOpts.FakeIP, tunOpts.FakeIPRange)
	}
	logConfigAudit(ConfigAuditWith(cfg, tunOpts, !opts.DisableAPI), log.Printf)

	tunCfg := tun.Config{
		Engine:         dnsEng,
		FakeIPFilter:   cfg.DNSOpts.FakeIPFilter,
		FakeIPFilterFn: dnsEng.FakeIPFilter,
		MTU:            opts.TunMTU,
		Addr:           opts.TunAddr,
		IPv6:           tunOpts.IPv6,
		Timeout:        5 * time.Minute,
		Verbose:        opts.TunVerbose,
		MaxUDP:         opts.TunMaxUDP,
		MaxUDPPer:      opts.TunMaxUDPPer,
		MaxTCP:         opts.TunMaxTCP,
		FakeIP:         tunOpts.FakeIP,
		FakeIPRange:    tunOpts.FakeIPRange,
		Sniffer:        sniffInit,
		SnifferFn:      sniffFn,
		DNSHijackOff:   !opts.TunDNSHijack,
		UDPNetstack:    opts.TunUDPNetstack,
	}
	if opts.TunVerbose {
		tunCfg.Logf = log.Printf
	} else {
		tunCfg.Logf = func(string, ...any) {}
	}

	bindHost := resolveBindHost(cfg)
	authList := cfg.Authentication
	startInbound := func(proto inbound.Proto, p int) (*inbound.Mixed, error) {
		listenOn := net.JoinHostPort(bindHost, strconv.Itoa(p))
		ln, err := net.Listen("tcp", listenOn)
		if err != nil {
			return nil, fmt.Errorf("监听 %s（%s）失败: %w", listenOn, proto, err)
		}
		m := inbound.NewMixed(ln, r.Decide)
		m.SetProto(proto)
		if err := m.SetAuth(authList); err != nil {
			_ = ln.Close()
			return nil, fmt.Errorf("入站 authentication 配置非法: %w", err)
		}
		inst.inbounds = append(inst.inbounds, m)
		go func() {
			log.Printf("%s 入站停止: %v", proto, m.Serve())
		}()
		if m.AuthEnabled() {
			log.Printf("%s 入站已监听 %s（鉴权开启，用户 %v）", proto, listenOn, m.Users())
		} else {
			log.Printf("%s 入站已监听 %s", proto, listenOn)
		}
		return m, nil
	}

	var mx *inbound.Mixed
	if cfg.MixedPort > 0 || opts.MixedPort != 0 {
		p := cfg.MixedPort
		if opts.MixedPort != 0 {
			p = opts.MixedPort
		}
		mx, err = startInbound(inbound.ProtoMixed, p)
		if err != nil {
			return nil, err
		}
	}
	if cfg.Port > 0 {
		proto := inbound.ProtoHTTP
		if cfg.SocksPort <= 0 && cfg.MixedPort <= 0 && opts.MixedPort == 0 {
			proto = inbound.ProtoMixed
			log.Printf("只配置了 port: %d，未配置 socks-port/mixed-port，按旧行为在该口同时接 HTTP 与 SOCKS5", cfg.Port)
		}
		m, err := startInbound(proto, cfg.Port)
		if err != nil {
			return nil, err
		}
		if mx == nil {
			mx = m
		}
	}
	if cfg.SocksPort > 0 {
		m, err := startInbound(inbound.ProtoSOCKS5, cfg.SocksPort)
		if err != nil {
			return nil, err
		}
		if mx == nil {
			mx = m
		}
	}
	if mx == nil {
		mx, err = startInbound(inbound.ProtoMixed, port)
		if err != nil {
			return nil, err
		}
	}
	inst.mx = mx

	addr := cfg.ExternalController
	if addr == "" {
		addr = "127.0.0.1:9090"
	}
	if opts.APIAddr != "" {
		addr = opts.APIAddr
	}
	sc := cfg.Secret
	if opts.Secret != "" {
		sc = opts.Secret
	}
	tm := &trafficSrc{mx: mx}
	inst.tm = tm

	as := api.New(addr, sc, r, cfg, tm)
	inst.as = as
	as.SetInbound(mx)
	as.SetBindAddr(bindHost)
	as.SetOnPortChange(func(oldAddr, newAddr string) {
		log.Printf("[入站] 监听地址已切换 %s → %s", oldAddr, newAddr)
	})
	if pm != nil {
		as.SetProviders(pm)
	}
	as.SetRuleProviders(rm)

	applySide := func(c *config.Config) {
		dnsEng.Rebuild(c)
		dnsLn.Apply(c.DNSOpts.Listen, dnsEng)
		s := sniffCfgFrom(c, opts.TunSniff)
		sniffCur.Store(&s)
		log.Printf("[sniffer] 已同步（enable=%v override-destination=%v）", s.Enable, s.OverrideDestination)
	}

	var wt *watcher
	if opts.Watch {
		wt = newWatcher(opts.ConfigPath, r)
		wt.onReload = applySide
		wt.guard = inst.withReload
		inst.wt = wt
	}

	as.SetReloader(func(p string, force bool) error {
		if p == "" {
			p = opts.ConfigPath
			if wt != nil {
				p = wt.current()
			}
		}
		if wt == nil {
			return inst.withReload(func() error {
				c, err := r.ReloadFromFile(p, force)
				if err == nil {
					applySide(c)
				}
				return err
			})
		}
		return wt.reload(p, force)
	})
	as.SetOnReady(func(a net.Addr) {
		log.Printf("external-controller 已监听 %s（secret=%v）", a, sc != "")
	})
	if opts.DisableAPI {
		// 进程内调用方（gomobile）不需要 HTTP 控制面：不监听任何端口，
		// as 对象仍保留以复用同一套热重载/TUN 控制钩子。
		log.Printf("控制面 API 未启用（DisableAPI），external-controller 不监听")
	} else {
		go func() {
			if err := as.ListenAndServe(); err != nil {
				log.Printf("API 停止: %v", err)
			}
		}()
	}

	if wt != nil {
		log.Printf("已监听配置文件变化（%s，每 2s 检查）", opts.ConfigPath)
		go wt.run(ctx)
	}

	if pm != nil || rm != nil {
		reloadNow := func(why string) {
			_ = inst.withReload(func() error {
				p := opts.ConfigPath
				if wt != nil {
					p = wt.current()
				}
				c, err := r.ReloadFromFile(p, false)
				if err != nil {
					log.Printf("[%s] 刷新后重载失败，继续用旧配置: %v", why, err)
					return err
				}
				applySide(c)
				log.Printf("[%s] 已刷新并热重载（节点 %d，规则 %d）", why, len(r.Nodes())-2, r.Engine().Len())
				return nil
			})
		}
		if pm != nil {
			go pm.Run(ctx, func() { reloadNow("provider") })
		}
		go rm.Run(ctx, func() { reloadNow("rule-provider") })
	}

	tc := &tunCtl{cfg: tunCfg, r: r, tm: tm, dns: dnsEng}
	inst.tc = tc
	as.SetTUN(tc)
	as.SetTUNFD(tc)
	as.SetNetworkReset(tc)
	as.SetDNS(dnsEng)
	as.SetFakeIP(tc)

	if opts.TunEnable {
		if err := tc.SetTUNEnable(true); err != nil {
			if opts.TunFD >= 0 {
				return nil, fmt.Errorf("TUN 启动失败: %w", err)
			}
			log.Printf("[TUN] 启动失败（继续只提供 Mixed 入站）: %v", err)
		} else {
			log.Printf("[TUN] 已接管系统流量")
		}
	}

	if opts.StatsInterval > 0 {
		go func() {
			t := time.NewTicker(opts.StatsInterval)
			defer t.Stop()
			for {
				select {
				case <-ctx.Done():
					return
				case <-t.C:
				}
				act, tot, up, down := mx.Stats()
				if tu := tm.tun.Load(); tu != nil {
					tuUp, tuDown, tuAct := tu.Traffic()
					up += tuUp
					down += tuDown
					act += tuAct
				}
				log.Printf("[运行态] 活跃连接=%d 累计=%d 上行=%s 下行=%s",
					act, tot, human(up), human(down))
			}
		}()
	}

	cleanupOnErr = false
	return inst, nil
}

// Close 优雅停止内核实例并释放所有资源。幂等。
func (i *Instance) Close() error {
	i.closeMu.Do(func() {
		if i.cancel != nil {
			i.cancel()
		}
		// 先封口热重载（会等在途的一次重载结束），再拆 DNS/路由资源。
		i.lifeMu.Lock()
		i.closed = true
		i.lifeMu.Unlock()
		// 先断开并清空全局连接追踪表：残留连接会持有远端 socket/旧快照引用，
		// 不清掉的话 Stop 后的 FreeOSMemory 也回收不了。
		track.Default().CloseAll()
		if i.tc != nil {
			i.tc.Close()
		}
		if i.as != nil {
			_ = i.as.Close()
		}
		for _, m := range i.inbounds {
			_ = m.Close()
		}
		if i.dnsLn != nil {
			i.dnsLn.Close()
		}
		netx.SetLookup(nil)
		netx.SetResolverDial(nil)
		if i.r != nil {
			_ = i.r.Close()
		}
	})
	return nil
}

// ReplaceFD 替换外部 TUN fd；reset=true 时同时断开在途连接并重置持久出站。
func (i *Instance) ReplaceFD(fd int, reset bool) error {
	if i.tc == nil {
		return errors.New("TUN 控制器未初始化")
	}
	return i.tc.ReplaceTunFD(fd, reset)
}

// ResetNetwork 断开在途连接、重置出站持久连接并清空本地 DNS 缓存。
func (i *Instance) ResetNetwork() (closed, reset int) {
	if i.tc == nil {
		return 0, 0
	}
	return i.tc.ResetNetwork()
}

// Reload 从指定路径重新加载配置并热切换。
func (i *Instance) Reload(path string, force bool) error {
	if path == "" {
		path = i.cfgPath
	}
	if i.wt != nil {
		return i.wt.reload(path, force)
	}
	if i.r == nil {
		return errors.New("路由未初始化")
	}
	return i.withReload(func() error {
		_, err := i.r.ReloadFromFile(path, force)
		return err
	})
}

// Mode 返回当前路由模式（rule | global | direct）。
func (i *Instance) Mode() string {
	if i == nil || i.r == nil {
		return "rule"
	}
	return i.r.Mode()
}

// SetMode 运行期切换路由模式，不需要重启 TUN。
func (i *Instance) SetMode(mode string) error {
	if i == nil || i.r == nil {
		return errors.New("路由未初始化")
	}
	i.r.SetMode(mode)
	return nil
}

// Traffic 返回累计上行、下行字节数与当前活跃连接数。
func (i *Instance) Traffic() (up, down, active int64) {
	if i.tm == nil {
		return 0, 0, 0
	}
	return i.tm.Snapshot()
}

// Router 返回底层路由器（供桥接层查询节点与切换分组）。
func (i *Instance) Router() *router.Router { return i.r }

type trafficSrc struct {
	mx  *inbound.Mixed
	tun atomic.Pointer[tun.Tun]
}

func (t *trafficSrc) Snapshot() (up, down, active int64) {
	if t.mx != nil {
		up, down, active = t.mx.Snapshot()
	}
	if tu := t.tun.Load(); tu != nil {
		tuUp, tuDown, tuAct := tu.Traffic()
		up += tuUp
		down += tuDown
		active += tuAct
	}
	return up, down, active
}

// PrintStats 打印配置解析与规则编译统计。
func PrintStats(cfg *config.Config, engine *rule.Engine, loadMS, compileMS int64) {
	st := cfg.Stats
	es := engine.Stats()

	log.Printf("配置解析: %d ms，节点 %d（失败 %d），分组 %d，规则 %d，rule-providers %d",
		loadMS, st.Proxies, st.ProxyFailed, st.Groups, st.Rules, st.RuleProviders)
	log.Printf("规则编译: %d ms，可匹配 %d 条，未实现 %d 条，集合展开 %d 项",
		compileMS, len(engine.Raw()), es.Unsupported, es.Expanded)

	kinds := make([]string, 0, len(es.ByKind))
	for k := range es.ByKind {
		kinds = append(kinds, string(k))
	}
	sort.Strings(kinds)
	for _, k := range kinds {
		log.Printf("  %-16s %d", k, es.ByKind[rule.Kind(k)])
	}
	if len(es.UnsupportedK) > 0 {
		uk := make([]string, 0, len(es.UnsupportedK))
		for k := range es.UnsupportedK {
			uk = append(uk, string(k))
		}
		sort.Strings(uk)
		for _, k := range uk {
			log.Printf("  [未实现] %-16s %d", k, es.UnsupportedK[rule.Kind(k)])
		}
	}
	for _, w := range st.Warnings {
		log.Printf("  [告警] %s", w)
	}
}

func human(b int64) string {
	const unit = 1024
	if b < unit {
		return fmt.Sprintf("%d B", b)
	}
	div, exp := int64(unit), 0
	for n := b / unit; n >= unit; n /= unit {
		div *= unit
		exp++
	}
	return fmt.Sprintf("%.1f %cB", float64(b)/float64(div), "KMGTPE"[exp])
}
