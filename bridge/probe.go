//go:build android

package bridge

import (
	"bufio"
	"context"
	"crypto/tls"
	"encoding/json"
	"fmt"
	"github.com/HagimeLab/SiphonGe/internal/outbound"
	"io"
	"net"
	"net/http"
	"strings"
	"time"
)

// ProbeHealth 用当前分组出口做一次轻量 HTTPS 204 探测，供壳层健康监控用。
// 不再复用 EgressJSON：出口画像查询依赖第三方 geo 服务（api.ip.sb），
// 用它做 15s 一次的存活判断既容易被限流又把“节点可用”绑死在第三方身上。
func ProbeHealth(group string, timeoutMs int32) bool {
	mu.RLock()
	defer mu.RUnlock()
	cur := inst
	if cur == nil || cur.Router() == nil {
		return false
	}
	if timeoutMs <= 0 {
		timeoutMs = 6000
	}
	timeout := time.Duration(timeoutMs) * time.Millisecond
	// 跟随内核生命周期：Stop 取消 lifeCtx 时探测立即返回，不阻塞关闭流程
	ctx, cancel := context.WithTimeout(lifeCtx, timeout)
	defer cancel()
	lease := cur.Router().ResolveLease(strings.TrimSpace(group))
	if lease == nil {
		return false
	}
	if lease.OB == nil {
		lease.Release()
		return false
	}
	defer lease.Release()
	_, err := egressGet(ctx, lease, "www.gstatic.com:443", "www.gstatic.com", "/generate_204", timeout, true)
	return err == nil
}

func EgressJSON(group string, timeoutMs int32) string {
	mu.RLock()
	defer mu.RUnlock()
	cur := inst
	if cur == nil || cur.Router() == nil {
		return `{"error":"vpn-down"}`
	}
	if timeoutMs <= 0 {
		timeoutMs = 8000
	}
	budget := time.Duration(timeoutMs) * time.Millisecond
	deadline := time.Now().Add(budget)
	baseCtx := lifeCtx

	// 冷启动竞态：刚连上那几秒「♻️自动选择」还没跑完健康检查，当前出站停在
	// Members[0]（机场默认推的 0.1 倍节点，多半是死的）。以前只试两轮、首轮还
	// 占掉 60% 预算，一次拨号被死节点拖满 4~7 秒，第二轮还没等到健康检查把活
	// 节点提上来就又撞上同一个死节点 —— 于是首连必报「出口未响应」，用户手动
	// 点重试（此时选路早切好了）却立刻成功。
	// 现在把预算切成短回合（每回合最多 2.2s）反复重取租约：重取时会重新
	// ResolveLease，健康检查一换节点，下一回合立刻走新节点成功。
	const attemptCap = 2200 * time.Millisecond
	for attempt := 0; attempt < 6; attempt++ {
		if baseCtx.Err() != nil {
			return `{"error":"vpn-down"}`
		}
		if attempt > 0 {
			timer := time.NewTimer(250 * time.Millisecond)
			select {
			case <-timer.C:
			case <-baseCtx.Done():
				timer.Stop()
				return `{"error":"vpn-down"}`
			}
		}
		remain := time.Until(deadline)
		if remain <= 0 {
			break
		}
		timeout := remain
		if timeout > attemptCap {
			timeout = attemptCap
		}
		lease := cur.Router().ResolveLease(group)
		if lease == nil {
			continue
		}
		if lease.OB == nil {
			lease.Release()
			continue
		}
		ctx, cancel := context.WithTimeout(baseCtx, timeout)
		out := lookupEgress(ctx, lease, timeout)
		cancel()
		lease.Release()
		if out == nil {
			continue
		}
		b, err := json.Marshal(out)
		if err != nil {
			return `{"error":"encode"}`
		}
		return string(b)
	}
	return `{"error":"lookup-failed"}`
}

// egressGet 走 lease 的出口发一个极简 HTTP/HTTPS GET，返回响应体。
func egressGet(ctx context.Context, lease *outbound.Lease, hostPort, hostHeader, path string, timeout time.Duration, useTLS bool) (string, error) {
	raw, err := lease.OB.Dial(ctx, "tcp", hostPort)
	if err != nil {
		return "", err
	}
	defer raw.Close()
	// ctx 取消时立刻关闭连接，避免阻塞在读响应上等死整个 deadline。
	stopCancel := context.AfterFunc(ctx, func() { _ = raw.Close() })
	defer stopCancel()
	// 整个请求共用一个 deadline（与调用方的 ctx 对齐），避免 Dial 之后又新开一段超时。
	if dl, ok := ctx.Deadline(); ok {
		_ = raw.SetDeadline(dl)
	} else {
		_ = raw.SetDeadline(time.Now().Add(timeout))
	}
	var conn net.Conn = raw
	if useTLS {
		tlsConn := tls.Client(raw, &tls.Config{
			ServerName: hostHeader,
			MinVersion: tls.VersionTLS12,
		})
		if err := tlsConn.HandshakeContext(ctx); err != nil {
			return "", err
		}
		conn = tlsConn
	}
	req := fmt.Sprintf(
		"GET %s HTTP/1.1\r\nHost: %s\r\nUser-Agent: SiphonGe-Egress\r\nAccept: */*\r\nConnection: close\r\n\r\n",
		path, hostHeader,
	)
	if _, err := conn.Write([]byte(req)); err != nil {
		return "", err
	}
	resp, err := http.ReadResponse(bufio.NewReader(conn), &http.Request{Method: http.MethodGet})
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	// 仅 2xx 视为成功：3xx（认证门户/劫持页/重定向）不能证明节点出口健康
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return "", fmt.Errorf("status %d", resp.StatusCode)
	}
	body, err := io.ReadAll(io.LimitReader(resp.Body, 64<<10))
	if err != nil {
		return "", err
	}
	return string(body), nil
}

// lookupEgress 让节点自己去问 api.ip.sb「我是谁」：返回体里的 ip 字段就是
// 节点看到的本请求源地址，也就是真正的出口 IP，顺带带回 ISP/组织/ASN。
//
// 走 HTTPS 443（与 v2rayNG 的 IP_API_URL 同源）：此前用的 ip-api.com 免费版只有
// 明文 80 端口，校园网/部分节点会劫持或丢弃 80，导致出口画像与健康探活误报。
// 不再先打 1.1.1.1/cdn-cgi/trace 拿 IP：不少节点会拒掉裸 IP 的 80 端口。
func lookupEgress(ctx context.Context, lease *outbound.Lease, timeout time.Duration) map[string]any {
	body, err := egressGet(ctx, lease, "api.ip.sb:443", "api.ip.sb", "/geoip", timeout, true)
	if err != nil {
		return nil
	}
	var m struct {
		IP           string `json:"ip"`
		Country      string `json:"country"`
		City         string `json:"city"`
		ISP          string `json:"isp"`
		Organization string `json:"organization"`
		ASN          any    `json:"asn"`
		ASNOrg       string `json:"asn_organization"`
	}
	dec := json.NewDecoder(strings.NewReader(body))
	dec.UseNumber() // ASN 保持整数文本，避免 any→float64 被格式化成科学计数法
	if dec.Decode(&m) != nil || m.IP == "" {
		return nil
	}
	org := m.Organization
	if org == "" {
		org = m.ISP
	}
	asField := ""
	if m.ASN != nil {
		asField = fmt.Sprintf("AS%v %s", m.ASN, m.ASNOrg)
	} else if m.ASNOrg != "" {
		asField = m.ASNOrg
	}
	return map[string]any{
		"ip":      m.IP,
		"country": m.Country,
		"city":    m.City,
		"isp":     m.ISP,
		"org":     org,
		"as":      strings.TrimSpace(asField),
		// api.ip.sb 不提供 proxy/hosting 标记；EgressProbe 会用 org/asn 关键词补判机房
		"proxy":   false,
		"hosting": false,
	}
}
