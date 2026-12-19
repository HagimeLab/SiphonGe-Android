package core

import (
	"io"
	"time"
)

// Options 描述一次 SiphonGe 内核实例的启动参数。
// CLI 与 gomobile 桥接层共用这套参数，零默认值字段由 DefaultOptions 填充。
type Options struct {
	ConfigPath  string
	GeoIPPath   string
	GeoSitePath string

	TunEnable      bool
	TunFD          int
	TunMTU         int
	TunAddr        string
	TunIPv6        bool
	TunVerbose     bool
	TunMaxUDP      int
	TunMaxUDPPer   int
	TunMaxTCP      int
	TunFakeIP      bool
	TunFakeIPRange string
	TunSniff       bool
	TunDNSHijack   bool
	TunUDPNetstack bool

	MixedPort int
	APIAddr   string
	Secret    string
	// DisableAPI 为 true 时不启动 external-controller HTTP 控制面（127.0.0.1:9090）。
	// gomobile 桥接层全部走进程内调用，没有面板依赖 REST，默认应置 true：
	// 少一个常驻监听端口、少一份端口冲突风险，也避免同机其他应用探测到控制面。
	DisableAPI bool

	Watch  bool
	Health bool
	Debug  bool

	// DefaultDNS 是"配置里没写 dns: 段"时用的直连上游（物理链路的系统 DNS）。
	// 移动端由平台层注入；空着就只走 tunnel:// 一条路径。
	DefaultDNS string

	// SetFlags 记录 CLI 显式传入的 flag 名称，用于区分“默认值”和“显式覆盖”。
	SetFlags map[string]bool

	// LogOutput 非空时同步写入日志；默认仅写 os.Stderr + logbuf.Default()。
	LogOutput io.Writer

	// StatsInterval 为运行态日志周期，<=0 时不打周期性运行态日志（移动端可关闭省电）。
	StatsInterval time.Duration
}

// DefaultOptions 返回适合移动端/嵌入式场景的安全默认参数。
func DefaultOptions(cfgPath string) Options {
	return Options{
		ConfigPath:     cfgPath,
		TunEnable:      true,
		TunFD:          -1,
		TunMTU:         1500,
		TunAddr:        "198.18.0.1",
		TunMaxUDP:      2048,
		TunMaxUDPPer:   64,
		TunMaxTCP:      2048,
		TunFakeIP:      true,
		TunFakeIPRange: "198.19.0.0/16",
		TunSniff:       true,
		TunDNSHijack:   true,
		Watch:          true,
		Health:         true,
	}
}
