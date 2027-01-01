package netx

import (
	"context"
	"log"
	"net/netip"
	"sort"
	"sync"
	"time"
)

// ResolveCached 是 Resolve 的缓存版本（TTL + singleflight）。
//
// 背景：代理出站每次拨号（测速、健康检查、普通连接）都要解析节点域名，
// Go 的 net.Resolver 不做缓存；一个订阅几十个节点共用几个域名时，等于每次
// 连接都要重付一次系统 DNS 的 RTT。这里合并并发解析并做短缓存。
//
// 缓存时间不能太长：机场节点大量使用动态 DNS（如 pq.aws49.yydjc.top 这类
// 按线路/可用性轮换 IP 的域名，权威 TTL 很短）。原来成功缓存 60s、失败缓存 5s，
// 一旦解析到的 IP 被换掉，整个周期内测速/健康检查都会一直打在一个死 IP 上，
// 表现为「其他客户端正常、这里全超时」。改为短缓存 + 拨号失败时主动失效重查。
const (
	resolveTTL    = 15 * time.Second
	resolveErrTTL = 2 * time.Second
	// resolveCacheMax 给缓存设硬上限，避免解析大量随机域名时 map 无界增长。
	resolveCacheMax = 1024
)

type resolveEntry struct {
	addrs []netip.Addr
	err   error
	exp   time.Time
}

type resolveCall struct {
	done  chan struct{}
	addrs []netip.Addr
	err   error
	gen   uint64
}

var (
	rcMu    sync.Mutex
	rcGen   uint64
	rcCache = make(map[string]resolveEntry)
	rcCalls = make(map[string]*resolveCall)
)

// ResolveCached 解析域名并缓存结果。IP 字面量原样返回。
func ResolveCached(ctx context.Context, host string) ([]netip.Addr, error) {
	if ip, err := netip.ParseAddr(host); err == nil {
		return []netip.Addr{ip.Unmap()}, nil
	}
	now := time.Now()
	rcMu.Lock()
	if e, ok := rcCache[host]; ok && now.Before(e.exp) {
		rcMu.Unlock()
		return cloneAddrs(e.addrs), e.err
	}
	if c, ok := rcCalls[host]; ok {
		rcMu.Unlock()
		select {
		case <-c.done:
			return cloneAddrs(c.addrs), c.err
		case <-ctx.Done():
			return nil, ctx.Err()
		}
	}
	c := &resolveCall{done: make(chan struct{}), gen: rcGen}
	rcCalls[host] = c
	rcMu.Unlock()

	start := time.Now()
	// 共享解析不跟随首个调用方的 ctx 取消：否则 leader 的探测预算一到，
	// 会把同时等待的其它节点一起判成解析失败并写入负缓存，放大成整组超时。
	rctx, rcancel := context.WithTimeout(context.WithoutCancel(ctx), 3*time.Second)
	addrs, err := Resolve(rctx, host)
	rcancel()
	dur := time.Since(start)
	if err == nil && len(addrs) > 1 {
		// 统一把 IPv4 排到前面：Hysteria2/TUIC 等 UDP 出站直接取 ips[0]，
		// 多解析器合并 / 系统优先 IPv6 时若把不通的 AAAA 放第一位，节点会整条连不上。
		sort.SliceStable(addrs, func(i, j int) bool {
			return addrs[i].Unmap().Is4() && addrs[j].Unmap().Is6()
		})
	}
	c.addrs, c.err = addrs, err

	rcMu.Lock()
	if rcCalls[host] == c {
		delete(rcCalls, host)
	}
	// 解析期间如果网络切换过（ClearResolveCache 递增了代次），不要把旧网络的
	// 解析结果写回缓存。
	if c.gen == rcGen {
		storedAt := time.Now()
		exp := storedAt.Add(resolveTTL)
		if err != nil {
			exp = storedAt.Add(resolveErrTTL)
		}
		if len(rcCache) >= resolveCacheMax {
			for k, e := range rcCache {
				if !storedAt.Before(e.exp) {
					delete(rcCache, k)
				}
			}
			if len(rcCache) >= resolveCacheMax {
				n := len(rcCache) / 8
				if n < 1 {
					n = 1
				}
				for k := range rcCache {
					delete(rcCache, k)
					n--
					if n == 0 {
						break
					}
				}
			}
		}
		rcCache[host] = resolveEntry{addrs: cloneAddrs(addrs), err: err, exp: exp}
	}
	rcMu.Unlock()
	close(c.done)

	if err != nil {
		log.Printf("[DNS] %s 解析失败(%dms): %v", host, dur.Milliseconds(), err)
	} else if dur >= 150*time.Millisecond {
		log.Printf("[DNS] %s → %d 个地址，耗时 %dms", host, len(addrs), dur.Milliseconds())
	}
	return cloneAddrs(addrs), err
}

// InvalidateResolve 让某个域名的缓存立即失效（拨号失败/疑似 IP 轮换时调用）。
func InvalidateResolve(host string) {
	rcMu.Lock()
	delete(rcCache, host)
	rcMu.Unlock()
}

// ClearResolveCache 清空解析缓存（网络切换 / 配置重载时调用）。
func ClearResolveCache() {
	rcMu.Lock()
	rcGen++
	rcCache = make(map[string]resolveEntry)
	rcMu.Unlock()
}

func cloneAddrs(in []netip.Addr) []netip.Addr {
	if len(in) == 0 {
		return nil
	}
	out := make([]netip.Addr, len(in))
	for i, a := range in {
		out[i] = a.Unmap()
	}
	return out
}
