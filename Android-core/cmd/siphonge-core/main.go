package main

import (
	"context"
	"flag"
	"fmt"
	"io"
	"log"
	"net/http"
	_ "net/http/pprof"
	"os"
	"os/signal"
	"path/filepath"
	"strings"
	"syscall"
	"time"

	"github.com/HagimeLab/SiphonGe/internal/core"
	"github.com/HagimeLab/SiphonGe/internal/logbuf"
	"github.com/HagimeLab/SiphonGe/internal/router"
	"github.com/HagimeLab/SiphonGe/internal/rule"
	"github.com/HagimeLab/SiphonGe/internal/sub"
	"github.com/HagimeLab/SiphonGe/internal/tun"
)

func main() {
	cfgPath := flag.String("f", "", "配置文件路径")
	geoFlag := flag.String("geoip", "", "geoip.dat 路径（默认自动在配置目录/当前目录查找）")
	geositeFlag := flag.String("geosite", "", "geosite.dat 路径（默认自动在配置目录/当前目录查找）")
	tunOn := flag.Bool("tun", false, "启动时用已交进来的 TUN fd 接管系统流量（fd 由平台层创建，见 -tun-fd / PUT /tun/fd）")
	tunFD := flag.Int("tun-fd", -1, "外部创建好的 TUN 设备 fd（Linux /dev/net/tun、Android VpnService.establish 等）")
	tunCheck := flag.Bool("tun-check", false, "只做 TUN 前置检查后退出")
	tunMTU := flag.Int("tun-mtu", 1500, "TUN MTU")
	tunAddr := flag.String("tun-ip", "198.18.0.1", "内核视角的 TUN 地址（用于识别自环与 fake-ip 网段避让）")
	tunV6 := flag.Bool("tun-ipv6", false, "同时处理 IPv6 包（需平台层已把 v6 路由进 fd）")
	tunVerbose := flag.Bool("tun-log", false, "打开 TUN 的逐连接日志")
	tunMaxUDP := flag.Int("tun-max-udp", 2048, "TUN 并发 UDP 会话上限（QUIC/DNS 风暴保护，超限丢弃）")
	tunMaxUDPPer := flag.Int("tun-max-udp-per", 64, "单个目的 IP 的 UDP 会话上限（防单个 App 的 QUIC 重试吃满全表）")
	tunMaxTCP := flag.Int("tun-max-tcp", 2048, "TUN 并发 TCP 连接上限（超限直接 RST）")
	tunFakeIP := flag.Bool("tun-fakeip", true, "域名 → 假 IP，让 DOMAIN/DOMAIN-SUFFIX 规则在 TUN 路径上生效")
	tunFakeRange := flag.String("tun-fakeip-range", "198.19.0.0/16", "fake-ip 网段（不能与 -tun-ip 重叠）")
	tunSniff := flag.Bool("tun-sniff", true, "从首包嗅探 TLS SNI / HTTP Host（IP 直连时也能命中域名规则）")
	tunDNSHijack := flag.Bool("tun-dns-hijack", true, "劫持 :53（UDP 与 TCP），让 fake-ip 与域名规则覆盖硬编码 DNS 的应用")
	tunUDPNetstack := flag.Bool("tun-udp-netstack", false, "UDP 回退到 netstack 的对称语义（默认走真 Full-Cone 包级 NAT，P2P/WebRTC 打洞需要它）")
	mixedPort := flag.Int("mixed", 0, "覆盖混合入站端口")
	apiAddr := flag.String("api", "", "覆盖 external-controller 监听地址")
	secret := flag.String("secret", "", "覆盖 API secret")
	statsOnly := flag.Bool("stats", false, "只打印解析与编译统计后退出")
	bench := flag.Bool("bench", false, "运行规则匹配基准测试后退出")
	benchN := flag.Int("bench-n", 200000, "基准测试迭代次数")
	probeName := flag.String("probe", "", "探测单个节点：传节点名")
	probeAll := flag.Bool("probe-all", false, "并发探测全部节点并排名")
	probeTarget := flag.String("probe-target", "cp.cloudflare.com:80", "探测目标 host:port（建议明文 80）")
	probePath := flag.String("probe-path", "/generate_204", "探测目标的 HTTP 路径")
	probeTimeout := flag.Duration("probe-timeout", 8*time.Second, "单节点超时")
	probeConc := flag.Int("probe-conc", 12, "probe-all 并发数")
	debug := flag.Bool("debug", false, "打印拨号各阶段")
	tsv := flag.String("probe-tsv", "", "把探测结果写成 TSV 文件")
	udpProbe := flag.String("udp-probe", "", "对该节点做一次 UDP(DNS) 探测")
	udpTarget := flag.String("udp-target", "1.1.1.1:53", "UDP 探测目标")
	watch := flag.Bool("watch", true, "监听配置文件变化并热重载")
	health := flag.Bool("health", true, "周期探测 url-test/fallback 组成员，按延迟自动选路")
	flag.Parse()

	log.SetOutput(io.MultiWriter(os.Stderr, logbuf.Default()))

	if addr := os.Getenv("PV_PPROF"); addr != "" {
		go func() { log.Printf("[pprof] %s", addr); log.Println(http.ListenAndServe(addr, nil)) }()
	}

	if *cfgPath == "" {
		log.Fatal("必须通过 -f 指定配置文件")
	}

	if *tunCheck {
		if *tunFD >= 0 {
			if err := tun.AttachFD(*tunFD); err != nil {
				log.Fatalf("接管外部 TUN fd 失败: %v", err)
			}
		}
		for _, l := range tun.Check(tun.Config{MTU: *tunMTU, Addr: *tunAddr}) {
			log.Printf("[TUN 检查] %s", l)
		}
		return
	}

	// 一次性离线工具模式（-stats / -bench / -probe* / -udp-probe）
	if *statsOnly || *bench || *udpProbe != "" || *probeName != "" || *probeAll {
		t0 := time.Now()
		cfg, err := sub.Load(context.Background(), *cfgPath)
		if err != nil {
			log.Fatalf("加载配置失败: %v", err)
		}
		loadMS := time.Since(t0).Milliseconds()

		geoPath := *geoFlag
		if geoPath == "" {
			dir := filepath.Dir(*cfgPath)
			for _, cand := range []string{filepath.Join(dir, "geoip.dat"), "geoip.dat"} {
				if _, err := os.Stat(cand); err == nil {
					geoPath = cand
					break
				}
			}
		}
		var geo *rule.GeoIP
		if geoPath != "" {
			geo, _ = rule.LoadGeoIP(geoPath)
		}
		t1 := time.Now()
		engine := rule.CompileWithSources(cfg.Rules, geo, nil)
		compileMS := time.Since(t1).Milliseconds()
		core.PrintStats(cfg, engine, loadMS, compileMS)

		if *statsOnly {
			return
		}
		if *bench {
			runBench(engine, *benchN)
			return
		}
		r, err := router.New(cfg, engine)
		if err != nil {
			log.Fatalf("构建路由失败: %v", err)
		}
		defer r.Close()
		probeTSV = *tsv
		nt, np := normTarget(*probeTarget, *probePath)
		if *udpProbe != "" {
			runUDPProbe(r, *udpProbe, *udpTarget, *probeTimeout)
			return
		}
		if *probeName != "" {
			runProbe(r, *probeName, nt, np, *probeTimeout)
			return
		}
		runProbeAll(r, cfg, nt, np, *probeTimeout, *probeConc)
		return
	}

	setFlags := map[string]bool{}
	flag.Visit(func(f *flag.Flag) { setFlags[f.Name] = true })

	opts := core.Options{
		ConfigPath:     *cfgPath,
		GeoIPPath:      *geoFlag,
		GeoSitePath:    *geositeFlag,
		TunEnable:      *tunOn,
		TunFD:          *tunFD,
		TunMTU:         *tunMTU,
		TunAddr:        *tunAddr,
		TunIPv6:        *tunV6,
		TunVerbose:     *tunVerbose,
		TunMaxUDP:      *tunMaxUDP,
		TunMaxUDPPer:   *tunMaxUDPPer,
		TunMaxTCP:      *tunMaxTCP,
		TunFakeIP:      *tunFakeIP,
		TunFakeIPRange: *tunFakeRange,
		TunSniff:       *tunSniff,
		TunDNSHijack:   *tunDNSHijack,
		TunUDPNetstack: *tunUDPNetstack,
		MixedPort:      *mixedPort,
		APIAddr:        *apiAddr,
		Secret:         *secret,
		Watch:          *watch,
		Health:         *health,
		Debug:          *debug,
		SetFlags:       setFlags,
		StatsInterval:  30 * time.Second,
	}

	inst, err := core.Start(context.Background(), opts)
	if err != nil {
		log.Fatal(err)
	}
	defer inst.Close()

	sig := make(chan os.Signal, 1)
	signal.Notify(sig, os.Interrupt, syscall.SIGTERM)
	<-sig
	log.Print("正在退出…")
}

func runBench(engine *rule.Engine, n int) {
	ctxs := buildCtxs(engine)
	if len(ctxs) == 0 {
		log.Print("没有可用于基准测试的规则")
		return
	}
	log.Printf("基准：%d 条上下文 × %d 轮，规则数 %d", len(ctxs), n, engine.Len())

	run := func(name string, fn func(*rule.Ctx) rule.Result) {
		for _, c := range ctxs {
			fn(c)
		}
		start := time.Now()
		hit := 0
		for i := 0; i < n; i++ {
			if fn(ctxs[i%len(ctxs)]).Matched {
				hit++
			}
		}
		d := time.Since(start)
		per := float64(d.Nanoseconds()) / float64(n)
		log.Printf("%-12s 总耗时 %8.1f ms  单次 %7.0f ns  命中率 %.1f%%",
			name, float64(d.Milliseconds()), per, float64(hit)*100/float64(n))
	}

	run("索引匹配", engine.Match)
	run("线性扫描", engine.MatchLinear)
}

func buildCtxs(engine *rule.Engine) []*rule.Ctx {
	var ctxs []*rule.Ctx
	seen := make(map[string]bool)
	for _, raw := range engine.Raw() {
		e, err := rule.Parse(raw)
		if err != nil {
			continue
		}
		switch e.Kind {
		case rule.KDomain:
			if !seen[e.Payload] && len(ctxs) < 500 {
				seen[e.Payload] = true
				ctxs = append(ctxs, &rule.Ctx{Host: e.Payload, DstPort: 443, Network: "tcp"})
			}
		case rule.KDomainSuffix:
			h := "www." + strings.TrimPrefix(e.Payload, ".")
			if !seen[h] && len(ctxs) < 500 {
				seen[h] = true
				ctxs = append(ctxs, &rule.Ctx{Host: h, DstPort: 443, Network: "tcp"})
			}
		}
	}
	for i := 0; len(ctxs) < 500 && i < 100; i++ {
		h := fmt.Sprintf("no-such-host-%d.example.invalid", i)
		ctxs = append(ctxs, &rule.Ctx{Host: h, DstPort: 443, Network: "tcp"})
	}
	return ctxs
}
