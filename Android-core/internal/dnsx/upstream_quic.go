// QUIC 系 DNS 上游：DoQ（RFC 9250）与 DoH3（RFC 8484 over HTTP/3）。
//
// 与 DoH/DoT 一样的约束：socket 必须走 netx.ListenUDP()（带物理网卡绑定 /
// VpnService.protect），否则在 TUN 模式下解析请求会绕回隧道自己。
//
// 与 https:// 的差别：不为每次查询常驻客户端，每次 exchange 现建 QUIC 连接、
// 用完即关。DNS 有缓存，查询频次低；换来的好处是热重载 / 切网后不会留下
// 悬挂的 UDP socket 与半开 QUIC 状态，也不需要 respect-rules（RuleDial 只能
// 接管 TCP 拨号，QUIC 建在 UDP 上套不进去，这里保持直连-protect 通道）。
package dnsx

import (
	"bytes"
	"context"
	"encoding/binary"
	"io"
	"net"
	"net/http"
	"net/netip"
	"time"

	"github.com/metacubex/quic-go"
	"github.com/metacubex/quic-go/http3"
	"github.com/metacubex/tls"

	mhttp "github.com/metacubex/http"

	"github.com/HagimeLab/SiphonGe/internal/netx"
)

// pickAddr 在上游解析出的地址里轮询取一个（与 u.rr 共用），没有地址时返回零值。
func (u *upstream) pickAddr() netip.Addr {
	u.mu.Lock()
	defer u.mu.Unlock()
	if len(u.addrs) == 0 {
		return netip.Addr{}
	}
	a := u.addrs[u.rr%len(u.addrs)]
	u.rr++
	return a
}

// exchangeDoQ 发一条 DoQ 查询。
//
// 协议要点（RFC 9250）：
//   - ALPN 必须是 "doq"；
//   - 每条查询开一条双向流，流上先写 2 字节大端长度再写 DNS 报文；
//   - 客户端写完立刻关闭发送方向（FIN），服务端在同一流上回一条长度前缀的应答；
//   - 查询与应答同 ID，流结束即结束。
func (u *upstream) exchangeDoQ(ctx context.Context, q []byte) []byte {
	if len(q) < 12 || len(q) > 65535 {
		return nil
	}
	addr := u.pickAddr()
	if !addr.IsValid() {
		return nil
	}
	udp, err := netx.ListenUDP()
	if err != nil {
		return nil
	}
	defer udp.Close()
	tr := &quic.Transport{Conn: udp}
	defer tr.Close()

	ctx, cancel := context.WithTimeout(ctx, upstreamTimeout)
	defer cancel()
	tlsCfg := &tls.Config{
		ServerName: u.spec.Host,
		NextProtos: []string{"doq"},
		RootCAs:    testRootCAs,
		MinVersion: tls.VersionTLS13,
	}
	qcfg := &quic.Config{
		HandshakeIdleTimeout: 3 * time.Second,
		MaxIdleTimeout:       5 * time.Second,
		MaxIncomingStreams:   -1,
	}
	dst := &net.UDPAddr{IP: net.IP(addr.AsSlice()), Port: u.spec.Port}
	conn, err := tr.Dial(ctx, dst, tlsCfg, qcfg)
	if err != nil {
		return nil
	}
	defer conn.CloseWithError(0, "")

	deadline := time.Now().Add(upstreamTimeout)
	if dl, ok := ctx.Deadline(); ok && dl.Before(deadline) {
		deadline = dl
	}
	st, err := conn.OpenStreamSync(ctx)
	if err != nil {
		return nil
	}
	defer st.CancelRead(0)
	_ = st.SetDeadline(deadline)

	buf := make([]byte, 2+len(q))
	binary.BigEndian.PutUint16(buf[:2], uint16(len(q)))
	copy(buf[2:], q)
	if _, err := st.Write(buf); err != nil {
		return nil
	}
	// 关写方向 = 告诉服务端"查询发完了"；读方向仍然可用
	_ = st.Close()

	var lb [2]byte
	if _, err := io.ReadFull(st, lb[:]); err != nil {
		return nil
	}
	n := int(binary.BigEndian.Uint16(lb[:]))
	if n < 12 || n > 65535 {
		return nil
	}
	resp := make([]byte, n)
	if _, err := io.ReadFull(st, resp); err != nil {
		return nil
	}
	return resp
}

// exchangeH3 通过 HTTP/3 发一条 DoH 查询（POST application/dns-message）。
func (u *upstream) exchangeH3(ctx context.Context, q []byte) []byte {
	addr := u.pickAddr()
	if !addr.IsValid() {
		return nil
	}
	udp, err := netx.ListenUDP()
	if err != nil {
		return nil
	}
	defer udp.Close()
	tr := &quic.Transport{Conn: udp}
	defer tr.Close()

	ctx, cancel := context.WithTimeout(ctx, upstreamTimeout)
	defer cancel()
	tlsCfg := &tls.Config{
		ServerName: u.spec.Host,
		NextProtos: []string{"h3"},
		RootCAs:    testRootCAs,
		MinVersion: tls.VersionTLS13,
	}
	qcfg := &quic.Config{
		HandshakeIdleTimeout: 3 * time.Second,
		MaxIdleTimeout:       5 * time.Second,
	}
	dst := &net.UDPAddr{IP: net.IP(addr.AsSlice()), Port: u.spec.Port}
	h3 := &http3.Transport{
		TLSClientConfig:    tlsCfg,
		QUICConfig:         qcfg,
		DisableCompression: true,
		Dial: func(dctx context.Context, _ string, _ *tls.Config, cfg *quic.Config) (*quic.Conn, error) {
			return tr.Dial(dctx, dst, tlsCfg, cfg)
		},
	}
	defer h3.Close()

	req, err := http.NewRequestWithContext(ctx, http.MethodPost, u.urlString(), bytes.NewReader(q))
	if err != nil {
		return nil
	}
	req.Header.Set("Content-Type", "application/dns-message")
	req.Header.Set("Accept", "application/dns-message")
	resp, err := (&doh3Transport{t: h3}).RoundTrip(req)
	if err != nil {
		return nil
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		_, _ = io.Copy(io.Discard, resp.Body)
		return nil
	}
	body, err := io.ReadAll(io.LimitReader(resp.Body, 4096))
	if err != nil || len(body) < 12 {
		return nil
	}
	return body
}

// doh3Transport 把 metacubex/quic-go 的 http3.Transport 适配成标准库 http.RoundTripper
// （fork 的 http3 用 github.com/metacubex/http 的 Request/Response 类型，与标准库不兼容）。
// 与 outbound/h3adapter.go 同一套字段映射；dnsx 不能反向 import outbound，所以各留一份。
type doh3Transport struct {
	t *http3.Transport
}

func (h *doh3Transport) RoundTrip(req *http.Request) (*http.Response, error) {
	mreq := &mhttp.Request{
		Method:           req.Method,
		URL:              req.URL,
		Proto:            req.Proto,
		ProtoMajor:       req.ProtoMajor,
		ProtoMinor:       req.ProtoMinor,
		Header:           mhttp.Header(req.Header),
		Body:             req.Body,
		ContentLength:    req.ContentLength,
		TransferEncoding: req.TransferEncoding,
		Close:            req.Close,
		Host:             req.Host,
		Trailer:          mhttp.Header(req.Trailer),
	}
	mreq = mreq.WithContext(req.Context())
	mresp, err := h.t.RoundTrip(mreq)
	if err != nil {
		return nil, err
	}
	return &http.Response{
		Status:           mresp.Status,
		StatusCode:       mresp.StatusCode,
		Proto:            mresp.Proto,
		ProtoMajor:       mresp.ProtoMajor,
		ProtoMinor:       mresp.ProtoMinor,
		Header:           http.Header(mresp.Header),
		Body:             mresp.Body,
		ContentLength:    mresp.ContentLength,
		TransferEncoding: mresp.TransferEncoding,
		Close:            mresp.Close,
		Trailer:          http.Header(mresp.Trailer),
		Uncompressed:     mresp.Uncompressed,
		Request:          req,
	}, nil
}
