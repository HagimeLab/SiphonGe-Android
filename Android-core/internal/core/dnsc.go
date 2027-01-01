package core

import (
	"context"
	"log"
	"net"
	"net/netip"
	"strings"
	"sync"
	"sync/atomic"

	"github.com/HagimeLab/SiphonGe/internal/config"
	"github.com/HagimeLab/SiphonGe/internal/dnsx"
	"github.com/HagimeLab/SiphonGe/internal/netx"
	"github.com/HagimeLab/SiphonGe/internal/tun"
)

type dnsReloader struct {
	deps   dnsx.Deps
	legacy dnsx.Config

	cur    atomic.Pointer[dnsx.Engine]
	filter atomic.Pointer[[]string]
	mu     sync.Mutex
}

func (h *dnsReloader) set(e *dnsx.Engine, filter []string) {
	h.cur.Store(e)
	f := append([]string(nil), filter...)
	h.filter.Store(&f)
}

func (h *dnsReloader) Load() *dnsx.Engine { return h.cur.Load() }

func (h *dnsReloader) Rebuild(c *config.Config) {
	if c == nil {
		return
	}
	h.mu.Lock()
	defer h.mu.Unlock()

	var (
		e      *dnsx.Engine
		filter []string
		warns  []string
	)
	if c.DNSOpts.Enabled() {
		dc, w := dnsx.FromConfig(c.DNSOpts, h.deps)
		warns = w
		e = dnsx.New(dc, h.deps)
		filter = c.DNSOpts.FakeIPFilter
	} else {
		e = dnsx.New(h.legacy, h.deps)
	}
	old := h.cur.Swap(e)
	f := append([]string(nil), filter...)
	h.filter.Store(&f)
	if len(c.DNSOpts.ProxyServerNameserver) > 0 {
		netx.SetResolverDial(h.ProxyResolverDial)
	} else {
		netx.SetResolverDial(nil)
	}
	for _, w := range warns {
		log.Printf("[DNS 热重载] 告警: %s", w)
	}
	_ = old
	log.Printf("[DNS 热重载] 已切换到新引擎（启用=%v nameserver %d / fallback %d / policy %d / hosts %d / fake-ip-filter %d）",
		c.DNSOpts.Enabled(), len(c.DNSOpts.Nameserver), len(c.DNSOpts.Fallback),
		len(c.DNSOpts.NameserverPolicy), len(c.DNSOpts.Hosts), len(filter))
}

func (h *dnsReloader) FakeIPFilter() []string {
	if p := h.filter.Load(); p != nil {
		return *p
	}
	return nil
}

func (h *dnsReloader) LookupIP(ctx context.Context, host string) ([]netip.Addr, error) {
	e := h.cur.Load()
	if e == nil {
		return nil, errNoDNS
	}
	return e.LookupIP(ctx, host)
}

func (h *dnsReloader) HostsAnswer(q []byte) []byte {
	e := h.cur.Load()
	if e == nil {
		return nil
	}
	return e.HostsAnswer(q)
}

func (h *dnsReloader) HostsAnswerQuestion(q []byte, qq dnsx.Question) []byte {
	e := h.cur.Load()
	if e == nil {
		return nil
	}
	return e.HostsAnswerQuestion(q, qq)
}

func (h *dnsReloader) Resolve(ctx context.Context, q []byte, dst netip.AddrPort) ([]byte, dnsx.Source) {
	e := h.cur.Load()
	if e == nil {
		return nil, dnsx.SourceFail
	}
	return e.Resolve(ctx, q, dst)
}

func (h *dnsReloader) ProxyResolverDial(ctx context.Context, network, address string) (net.Conn, error) {
	e := h.cur.Load()
	if e == nil {
		return nil, errNoDNS
	}
	return e.ProxyResolverDial(ctx, network, address)
}

func (h *dnsReloader) Query(ctx context.Context, name string, qtype uint16) ([]dnsx.Answer, int, error) {
	e := h.cur.Load()
	if e == nil {
		return nil, 0, errNoDNS
	}
	return e.Query(ctx, name, qtype)
}

func (h *dnsReloader) FlushCache() int {
	e := h.cur.Load()
	if e == nil {
		return 0
	}
	return e.FlushCache()
}

func (h *dnsReloader) CacheLen() int {
	e := h.cur.Load()
	if e == nil {
		return 0
	}
	return e.CacheLen()
}

var errNoDNS = &dnsErr{"dns 引擎未初始化"}

type dnsErr struct{ s string }

func (e *dnsErr) Error() string { return e.s }

type dnsListen struct {
	mu    sync.Mutex
	srv   *dnsx.Server
	tried string
	last  string
}

func (d *dnsListen) Apply(addr string, r dnsx.Resolver) {
	d.mu.Lock()
	defer d.mu.Unlock()
	addr = strings.TrimSpace(addr)
	if addr == d.tried {
		return
	}
	if d.srv != nil {
		_ = d.srv.Close()
		d.srv = nil
	}
	d.tried = addr
	if addr == "" {
		return
	}
	srv, err := dnsx.StartListen(addr, r, log.Printf)
	if err != nil {
		log.Printf("[DNS] listen %s 启动失败: %v", addr, err)
		d.last = err.Error()
		return
	}
	d.srv = srv
	d.last = ""
}

func (d *dnsListen) Close() {
	d.mu.Lock()
	defer d.mu.Unlock()
	if d.srv != nil {
		_ = d.srv.Close()
		d.srv = nil
	}
	d.tried = ""
}

func sniffCfgFrom(c *config.Config, fallbackOn bool) tun.SniffConfig {
	if c != nil && c.HasSniffer {
		s := c.Sniffer
		out := tun.SniffConfig{
			Enable:              s.Enable,
			OverrideDestination: s.OverrideDestination,
			ForceDNSMapping:     s.ForceDNSMapping,
			ParsePureIP:         s.ParsePureIP,
			TLSPorts:            s.TLSPorts,
			HTTPPorts:           s.HTTPPorts,
			QUICPorts:           s.QUICPorts,
			TLSOverride:         s.TLSOverride,
			HTTPOverride:        s.HTTPOverride,
			QUICOverride:        s.QUICOverride,
			SkipDomain:          s.SkipDomain,
			ForceDomain:         s.ForceDomain,
		}
		for _, item := range s.SkipSrcAddress {
			if p, err := netip.ParsePrefix(strings.TrimSpace(item)); err == nil {
				out.SkipSrcPrefixes = append(out.SkipSrcPrefixes, p)
			} else {
				log.Printf("[sniffer] skip-src-address 里的 %q 不是 CIDR，已忽略", item)
			}
		}
		for _, item := range s.SkipDstAddress {
			if p, err := netip.ParsePrefix(strings.TrimSpace(item)); err == nil {
				out.SkipDstPrefixes = append(out.SkipDstPrefixes, p)
			} else {
				log.Printf("[sniffer] skip-dst-address 里的 %q 不是 CIDR，已忽略", item)
			}
		}
		return out
	}
	d := tun.DefaultSniffConfig()
	d.Enable = fallbackOn
	return d
}
