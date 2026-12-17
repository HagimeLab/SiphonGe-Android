package outbound

import (
	"context"
	"crypto/rand"
	"encoding/base64"
	"fmt"
	"net"
	"net/http"
	"strconv"
	"strings"
	"time"

	"github.com/HagimeLab/SiphonGe/internal/config"
	"github.com/HagimeLab/SiphonGe/internal/netx"
)

// Naive 出站（naiveproxy）：HTTPS 之上用 HTTP/2 CONNECT 建隧道。
//
//	TLS(ALPN=h2, 伪装成普通浏览器的 TLS) → HTTP/2 CONNECT 目标地址:端口
//	Header: Proxy-Authorization: Basic base64(user:pass)，外加随机 X-Padding 抗流量分析
//	服务端回 200 之后，这条 HTTP/2 流的双向 body 就是到目标的裸字节流。
//
// 只支持 TCP；UDP 不在 naiveproxy 协议范围内。
type Naive struct {
	tag        string
	server     string
	user       string
	pass       string
	sni        string
	fp         string
	skipVerify bool
	h3         bool // network: h3 / quic
	dialer     net.Dialer
	dialOverride
}

func NewNaive(p config.Proxy) (*Naive, error) {
	if p.Server == "" || p.Port == 0 {
		return nil, fmt.Errorf("%s: 缺少 server/port", p.Name)
	}
	if p.Username == "" {
		return nil, fmt.Errorf("%s: naive 需要 username（naiveproxy 的 Basic 鉴权）", p.Name)
	}
	n := &Naive{
		tag:        p.Name,
		server:     net.JoinHostPort(p.Server, strconv.Itoa(p.Port)),
		user:       p.Username,
		pass:       p.Password,
		sni:        p.SNI,
		fp:         p.Fingerprint,
		skipVerify: p.SkipCertVerify,
		dialer:     netx.Dialer(10 * time.Second),
	}
	if n.sni == "" {
		n.sni = p.Server
	}
	switch strings.ToLower(p.Network) {
	case "", "tcp", "h2", "http2":
	case "h3", "http3", "quic":
		return nil, fmt.Errorf("%s: naive 的 h3 传输暂未实现（请用 h2）", p.Name)
	default:
		return nil, fmt.Errorf("%s: naive 传输 %q 不支持（仅 h2）", p.Name, p.Network)
	}
	return n, nil
}

func (n *Naive) Tag() string  { return n.tag }
func (n *Naive) Kind() string { return "naive" }
func (n *Naive) Close() error { return nil }

func (n *Naive) Dial(ctx context.Context, network, addr string) (net.Conn, error) {
	if network != "tcp" {
		return nil, fmt.Errorf("%s: naive 只支持 TCP", n.tag)
	}
	raw, err := n.dial(ctx, &n.dialer, "tcp", n.server)
	if err != nil {
		return nil, fmt.Errorf("%s: 连接 %s 失败: %w", n.tag, n.server, err)
	}
	tlsConn, err := handshakeTLSALPN(ctx, raw, n.sni, n.fp, n.skipVerify, []string{"h2"})
	if err != nil {
		raw.Close()
		return nil, fmt.Errorf("%s: %w", n.tag, err)
	}
	if got := negotiatedALPN(tlsConn); got != "" && got != "h2" {
		tlsConn.Close()
		return nil, fmt.Errorf("%s: 服务端 ALPN 协商为 %q（naive 需要 h2）", n.tag, got)
	}

	auth := "Basic " + base64.StdEncoding.EncodeToString([]byte(n.user+":"+n.pass))
	hdr := http.Header{
		"Proxy-Authorization": {auth},
		"User-Agent":          {"Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"},
	}
	addNaivePadding(hdr)

	stream, err := dialH2Stream(ctx, tlsConn, http.MethodConnect, addr, "/", hdr)
	if err != nil {
		tlsConn.Close()
		return nil, err
	}
	return &naiveConn{Conn: stream, tls: tlsConn}, nil
}

// addNaivePadding 加一个随机长度的 X-Padding 头：naiveproxy 服务端忽略它，
// 作用是让 CONNECT 请求的头部长度不再固定，增加按长度做流量指纹的难度。
func addNaivePadding(h http.Header) {
	buf := make([]byte, 16+randIntn(48))
	_, _ = rand.Read(buf)
	h.Set("X-Padding", base64.StdEncoding.EncodeToString(buf))
}

// naiveConn 关闭时把 TLS 底层一并关掉（h2Conn.Close 只关自己的 raw，即 tlsConn，
// 这里保留字段是为了对齐其它出站的 Debug/关闭语义）。
type naiveConn struct {
	net.Conn
	tls net.Conn
}

func (c *naiveConn) Close() error {
	err := c.Conn.Close()
	_ = c.tls.Close()
	return err
}
