package outbound

import (
	"context"
	"errors"
	"fmt"
	"net"
	"time"

	"github.com/HagimeLab/SiphonGe/internal/netx"
)

// DialFunc 是被 dialer-proxy 接管后的底层拨号函数，签名与 net.Dialer.DialContext 一致。
type DialFunc func(ctx context.Context, network, addr string) (net.Conn, error)

// dialerAware 由"底层 TCP 拨号可以被替换"的出站实现。
//
// QUIC 承载的出站（hysteria2 / tuic）故意不实现它：它们的连接建在 UDP 上，
// 套不了一层 TCP 拨号。dialer-proxy 指向这类节点时必须报错，而不是静默直连。
type dialerAware interface {
	SetDialer(d DialFunc)
}

// SetDialer 给出站注入 dialer-proxy 的拨号函数。
// 不支持的出站返回明确错误 —— 静默直连会让流量悄悄绕过前置节点。
func SetDialer(ob Outbound, d DialFunc) error {
	if ob == nil {
		return fmt.Errorf("出站为空")
	}
	if a, ok := ob.(dialerAware); ok {
		a.SetDialer(d)
		return nil
	}
	return fmt.Errorf("节点 %q（%s）不支持 dialer-proxy", ob.Tag(), ob.Kind())
}

// UDPDialFunc 是 dialer-proxy 接管后的底层 UDP 通道：
// 给一个目标地址，返回一条"目标随包携带"的会话。
// 纯 UDP 协议（wireguard）的握手也得走这里，否则前置节点形同虚设。
type UDPDialFunc func(ctx context.Context, addr string) (UDPSession, error)

// udpDialerAware 由"底层 UDP 通道可以被替换"的出站实现。
type udpDialerAware interface {
	SetUDPDialer(f UDPDialFunc)
}

// SetUDPDialer 给纯 UDP 出站注入 dialer-proxy 的下一跳通道。
func SetUDPDialer(ob Outbound, f UDPDialFunc) error {
	if ob == nil {
		return fmt.Errorf("出站为空")
	}
	if a, ok := ob.(udpDialerAware); ok {
		a.SetUDPDialer(f)
		return nil
	}
	return fmt.Errorf("节点 %q（%s）不支持 dialer-proxy", ob.Tag(), ob.Kind())
}

// dialOverride 嵌在出站里，提供 SetDialer 与"优先用注入函数"的拨号。
type dialOverride struct {
	fn DialFunc
}

func (d *dialOverride) SetDialer(fn DialFunc) { d.fn = fn }

// dial 用注入的函数拨号；没有注入就走默认 dialer。
//
// 节点服务器是域名时先走 netx.ResolveCached（TTL 缓存 + singleflight），
// 避免每次拨号都重新查一遍 DNS；解析出多个地址时先 IPv4 再 IPv6，
// 逐个试到连上为止（Android 上 AAAA 有记录但不通很常见）。
func (d *dialOverride) dial(ctx context.Context, def *net.Dialer, network, addr string) (net.Conn, error) {
	if d.fn != nil {
		return d.fn(ctx, network, addr)
	}
	host, port, err := net.SplitHostPort(addr)
	if err != nil || net.ParseIP(host) != nil {
		return def.DialContext(ctx, network, addr)
	}
	// 节点域名大量使用短 TTL / 动态 IP。解析结果失效时（IP 被换掉/被墙），
	// 探测场景要在同一份时间预算内强制刷新 DNS 再试一次，而不是直接判超时。
	var lastErr error
	for attempt := 0; attempt < 2; attempt++ {
		if attempt > 0 {
			netx.InvalidateResolve(host)
		}
		addrs, rerr := netx.ResolveCached(ctx, host)
		if rerr != nil || len(addrs) == 0 {
			// 缓存/解析失败不再直接判死：退回系统 dialer 再试一次，
			// 避免 DNS 偶发抖动把整批节点（共享同一域名）一起判成超时。
			c, derr := def.DialContext(ctx, network, addr)
			if derr == nil {
				return c, nil
			}
			if rerr == nil {
				rerr = fmt.Errorf("无解析结果")
			}
			lastErr = fmt.Errorf("解析节点域名 %s 失败: %w", host, rerr)
			if !IsProbe(ctx) || attempt == 1 || ctx.Err() != nil {
				return nil, lastErr
			}
			if dl, ok := ctx.Deadline(); ok && time.Until(dl) < 350*time.Millisecond {
				return nil, lastErr
			}
			continue
		}
		var v4, v6 []string
		for _, a := range addrs {
			ip := a.Unmap()
			switch {
			case ip.Is4():
				if network == "tcp6" {
					continue
				}
				v4 = append(v4, net.JoinHostPort(ip.String(), port))
			case ip.Is6():
				if network == "tcp4" {
					continue
				}
				v6 = append(v6, net.JoinHostPort(ip.String(), port))
			}
		}
		candidates := append(v4, v6...)
		if len(candidates) == 0 {
			return def.DialContext(ctx, network, addr)
		}
		// 多地址不再"逐个串行等超时"：很多节点域名有 2～5 个 A/AAAA 记录，
		// 在移动网络/热点下第一条记录被黑洞时，串行会把整个 4s 预算耗死在
		// 第一个 IP 上，后面的可用 IP 根本没机会试 → 误判超时且延迟高。
		// 改成 Happy Eyeballs 式错峰并发（IPv4 优先，间隔 80ms），谁先连通用谁。
		c, derr := dialAddrsRacy(ctx, def, network, candidates)
		if derr == nil {
			return c, nil
		}
		lastErr = derr
		// 解析缓存可能指向已下线的 IP：失效，让后续拨号（或下面探测重试）拿到新地址。
		netx.InvalidateResolve(host)
		if !IsProbe(ctx) || attempt == 1 || ctx.Err() != nil {
			return nil, lastErr
		}
		if dl, ok := ctx.Deadline(); ok && time.Until(dl) < 350*time.Millisecond {
			return nil, lastErr
		}
	}
	if lastErr == nil {
		lastErr = ctx.Err()
	}
	return nil, lastErr
}

// isTimeoutErr 判断错误是不是超时类（context deadline / net.Error Timeout）。
func isTimeoutErr(err error) bool {
	if err == nil {
		return false
	}
	if errors.Is(err, context.DeadlineExceeded) {
		return true
	}
	var ne net.Error
	return errors.As(err, &ne) && ne.Timeout()
}

// dialAddrsRacy 并发拨候选地址，第一个成功者胜出；其余连接/在途尝试全部取消。
func dialAddrsRacy(ctx context.Context, def *net.Dialer, network string, addrs []string) (net.Conn, error) {
	raceCtx, cancel := context.WithCancel(ctx)
	defer cancel()

	type dialResult struct {
		conn net.Conn
		err  error
	}
	ch := make(chan dialResult, len(addrs))
	// 探测场景（健康检查/手动测速）给单个地址建连设个上限：全部地址都黑洞时
	// 在 ~1.5s 内快速判死并触发 DNS 刷新重试，而不是把整个测速预算耗到 4s+。
	// 两轮（原始解析 + 刷新 DNS）加起来约 3s，能塞进单节点 3.5s 预算。
	probe := IsProbe(ctx)
	go func() {
		for i, a := range addrs {
			if i > 0 {
				select {
				case <-time.After(60 * time.Millisecond):
				case <-raceCtx.Done():
					return
				}
			}
			go func(a string) {
				attemptCtx := raceCtx
				var acancel context.CancelFunc
				if probe {
					attemptCtx, acancel = context.WithTimeout(raceCtx, 1500*time.Millisecond)
				}
				c, err := def.DialContext(attemptCtx, network, a)
				if acancel != nil {
					acancel()
				}
				ch <- dialResult{c, err}
			}(a)
		}
	}()

	var lastErr error
	for i := 0; i < len(addrs); i++ {
		select {
		case <-ctx.Done():
			return nil, ctx.Err()
		case r := <-ch:
			if r.err == nil && r.conn != nil {
				cancel()
				// 取消后仍可能有另一个已连上的 socket 迟到，统一收掉避免泄漏。
				remaining := len(addrs) - i - 1
				if remaining > 0 {
					go func() {
						deadline := time.After(3 * time.Second)
						for j := 0; j < remaining; j++ {
							select {
							case rr := <-ch:
								if rr.conn != nil {
									_ = rr.conn.Close()
								}
							case <-deadline:
								return
							}
						}
					}()
				}
				return r.conn, nil
			}
			if r.err != nil {
				lastErr = r.err
			}
		}
	}
	if lastErr == nil {
		lastErr = ctx.Err()
	}
	if lastErr == nil {
		lastErr = fmt.Errorf("全部 %d 个地址均拨号失败（%s）", len(addrs), network)
	}
	return nil, lastErr
}
