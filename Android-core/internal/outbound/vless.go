package outbound

import (
	"bufio"
	"context"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/gorilla/websocket"

	"github.com/HagimeLab/SiphonGe/internal/config"
	"github.com/HagimeLab/SiphonGe/internal/netx"
)

// flowVision 是 Xray 的 xtls-rprx-vision 标识。
const flowVision = "xtls-rprx-vision"

// VLESS 出站：支持 REALITY / 普通 TLS / WS 三种组合，TCP 命令。
type VLESS struct {
	tag        string
	server     string
	uuid       [16]byte
	flow       string
	network    string // tcp | ws
	tls        bool
	sni        string
	fp         string
	skipVerify bool
	reality    *realityOpts
	wsPath     string
	wsHost     string
	wsHdr      http.Header // ws-opts.headers（httpupgrade 用；ws 仍走默认 UA 头）
	grpcName   string
	grpcUA     string
	h2Host     []string
	h2Path     string
	alpn       []string
	xhttp      *XHTTP
	dialer     net.Dialer
	dialOverride
}

// SetDialer 注入 dialer-proxy 的拨号函数。XHTTP 自己管连接池，必须一起转过去，
// 否则池里新建的连接会绕过前置节点。
func (v *VLESS) SetDialer(fn DialFunc) {
	v.dialOverride.SetDialer(fn)
	if v.xhttp != nil {
		v.xhttp.SetDialer(fn)
	}
}

// NewVLESS 按配置构造出站。任何必需字段缺失都在这里报错，不留到拨号时炸。
func NewVLESS(p config.Proxy) (*VLESS, error) {
	if p.Server == "" || p.Port == 0 {
		return nil, fmt.Errorf("%s: 缺少 server/port", p.Name)
	}
	uuid, err := parseUUID(p.UUID)
	if err != nil {
		return nil, fmt.Errorf("%s: %w", p.Name, err)
	}
	v := &VLESS{
		tag:        p.Name,
		server:     net.JoinHostPort(p.Server, strconv.Itoa(p.Port)),
		uuid:       uuid,
		flow:       normalizeFlow(p.Flow),
		network:    strings.ToLower(p.Network),
		tls:        p.TLS,
		sni:        p.SNI,
		fp:         p.Fingerprint,
		skipVerify: p.SkipCertVerify,
		alpn:       p.ALPN,
		dialer:     netx.Dialer(10 * time.Second),
	}
	if v.network == "" {
		v.network = "tcp"
	}
	if v.network != "tcp" && v.network != "ws" && v.network != "httpupgrade" && v.network != "grpc" && v.network != "h2" && v.network != "xhttp" {
		return nil, fmt.Errorf("%s: 传输 %q 未实现（当前支持 tcp / ws / httpupgrade / grpc / h2 / xhttp）", p.Name, p.Network)
	}
	if (v.network == "grpc" || v.network == "h2" || v.network == "xhttp" || v.network == "httpupgrade") && v.flow != "" {
		// Vision 依赖在裸 TLS 上切流，套一层 HTTP/2 之后没有 splice 的落点
		return nil, fmt.Errorf("%s: %s 传输不能与 flow=%s 同时使用", p.Name, v.network, p.Flow)
	}
	if v.sni == "" {
		v.sni = p.Server
	}

	if p.Reality != nil {
		key, err := b64DecodeKey(p.Reality.PublicKey)
		if err != nil {
			return nil, fmt.Errorf("%s: reality public-key 解码失败: %w", p.Name, err)
		}
		shortID, err := hexDecodeShortID(p.Reality.ShortID)
		if err != nil {
			return nil, fmt.Errorf("%s: %w", p.Name, err)
		}
		v.reality = &realityOpts{
			pubKey:     key,
			shortID:    shortID,
			serverName: v.sni,
			fp:         v.fp,
		}
		v.tls = true
	}
	if v.network == "ws" || v.network == "httpupgrade" {
		v.wsPath = "/"
		if p.WS != nil {
			if p.WS.Path != "" {
				v.wsPath = p.WS.Path
			}
			v.wsHost = wsHostOf(p.WS.Headers)
			v.wsHdr = wsExtraHeaders(p.WS.Headers)
		}
	}
	if v.network == "grpc" && p.Grpc != nil {
		v.grpcName = p.Grpc.ServiceName
		v.grpcUA = p.Grpc.UserAgent
	}
	if v.network == "xhttp" {
		x, err := newXHTTP(p, v.sni, v.fp, v.reality, v.dialer)
		if err != nil {
			return nil, err
		}
		v.xhttp = x
	}
	if v.network == "h2" {
		v.h2Path = "/"
		if p.H2 != nil {
			if p.H2.Path != "" {
				v.h2Path = p.H2.Path
			}
			v.h2Host = p.H2.Host
		}
		if len(v.h2Host) == 0 {
			v.h2Host = []string{v.sni}
		}
	}
	if !v.tls && v.network == "tcp" && v.flow == "" {
		// 明文 VLESS TCP：能跑，但没有 TLS 外壳，指纹和抗审查无从谈起
		return v, nil
	}
	return v, nil
}

func (v *VLESS) Tag() string  { return v.tag }
func (v *VLESS) Kind() string { return "vless" }

// ServerAddr 返回节点服务器地址（host:port），供测速前预解析 DNS，避免把
// 首次 DNS 查询耗时算进节点延迟里。
func (v *VLESS) ServerAddr() string { return v.server }

// Close 必须收掉 XHTTP 池：热重载时旧快照退休，不关就会漏掉池里的 TCP 连接、
// QUIC transport 和 UDP socket。
func (v *VLESS) Close() error {
	if v.xhttp != nil {
		return v.xhttp.Close()
	}
	return nil
}

// Dial 与 Xray 的 retry.ExponentialBackoff(5,200) 对齐：REALITY 节点在拥塞或
// 被旁路设备干扰时，单次拨号很容易吃到 RST/EOF，重试 3 次能显著提高成功率。
func (v *VLESS) Dial(ctx context.Context, network, addr string) (net.Conn, error) {
	if network != "tcp" {
		return nil, fmt.Errorf("VLESS 出站暂不支持 %s（UDP 需要 xudp 封装）", network)
	}
	var lastErr error
	maxAttempt := 3
	backoff := 250 * time.Millisecond
	if IsProbe(ctx) {
		// 测速/健康探测仍然重试：单次尝试遇到节点边缘的偶发 RST/EOF 就判死，
		// 在校园网/移动网络下会把大量本来可用的节点误判成超时；
		// 但把退避从 250/500ms 压到 120/240ms，两次快速失败总共只多花 ~0.4s。
		backoff = 120 * time.Millisecond
	}
	for attempt := 0; attempt < maxAttempt; attempt++ {
		if attempt > 0 {
			select {
			case <-ctx.Done():
				return nil, lastErr
			case <-time.After(time.Duration(attempt) * backoff):
			}
			dbg("%s: 第 %d 次重试", v.tag, attempt+1)
		}
		conn, err := v.dialOnce(ctx, network, addr)
		if err == nil && conn != nil {
			return conn, nil
		}
		if err == nil {
			err = fmt.Errorf("%s: 拨号返回空连接", v.tag)
		}
		lastErr = err
		// 超时/整体 ctx 已到点就别再重试了：多地址并发拨号已经把连接预算用满，
		// 再开一轮只会把失败时间翻倍（测速总时长被死节点拖长）。
		if ctx.Err() != nil || isTimeoutErr(err) || errors.Is(err, context.Canceled) {
			break
		}
	}
	return nil, lastErr
}

func (v *VLESS) dialOnce(ctx context.Context, network, addr string) (net.Conn, error) {
	host, portStr, err := net.SplitHostPort(addr)
	if err != nil {
		return nil, fmt.Errorf("目标地址 %q 非法: %w", addr, err)
	}
	port, err := strconv.Atoi(portStr)
	if err != nil || port <= 0 || port > 65535 {
		return nil, fmt.Errorf("目标端口 %q 非法", portStr)
	}

	raw, stream, err := v.dialTransport(ctx)
	if err != nil {
		return nil, err
	}

	// VLESS 请求头：版本 0 + UUID + addons + 命令 + 端口 + 地址
	hdr := v.encodeRequest(host, port)
	c := &vlessConn{Conn: raw, stream: stream, br: bufio.NewReaderSize(stream, 8<<10), uuid: v.uuid[:]}
	c.useVision = v.flow == flowVision && !visionRaw
	// XTLS splice 与外层是不是 REALITY 无关：xray 的 EnableXtls 只看**内层**流量
	// 是不是 TLS1.3（proxy/proxy.go 判 cipher 0x13xx），外层只要是 TLS 就能 peel。
	// 早先绑死 REALITY，导致普通 TLS + Vision 的节点在服务端 peel 之后客户端还在
	// 解外层 TLS：上行在第 33 个 padding 块发 Direct 后错位断流，下行只收到第一个
	// TLS 记录就卡死。实测 1MB 下载只拿到 1064 字节、5MB 上传 0.52s 断。
	c.splice = v.network == "tcp" && (v.reality != nil || v.tls)
	if c.useVision {
		c.vw = newVisionWriter(stream, v.uuid[:])
		if c.splice {
			c.peelCh = make(chan struct{})
			c.vw.raw = raw
			c.vw.splice = true
			c.vw.ready = &c.peeled
			c.vw.readyCh = c.peelCh
			c.vw.allowDirect = c.tls13.Load
		}
		c.vw.setPrefix(hdr) // 头必须与首块同批发出，否则服务端认不出 Vision
		if visionTrace {
			log.Printf("[vision] dial %s -> %s id=%d", v.tag, addr, c.vw.id)
		}
	}
	c.pending = hdr
	// 响应头在首次 Read 时惰性读取（见 vlessConn.Read）
	return c, nil
}

// encodeMuxRequest 生成 MUX 请求头：**只有** 版本 + UUID + addons + 命令，
// 没有端口和地址。Xray 的解码器对 RequestCommandMux 直接自己填 v1.mux.cool:0
// （encoding.go 的 switch request.Command），多写两个字节会被当成 mux 元数据长度，
// 表现为服务端报 "invalid metalen 666"。
func (v *VLESS) encodeMuxRequest() []byte {
	var addons []byte
	if v.flow != "" {
		addons = append(addons, 0x0A, byte(len(v.flow)))
		addons = append(addons, v.flow...)
	}
	b := make([]byte, 0, 1+16+1+len(addons)+1)
	b = append(b, 0)
	b = append(b, v.uuid[:]...)
	b = append(b, byte(len(addons)))
	b = append(b, addons...)
	b = append(b, vlessCmdMux)
	return b
}

// dialTransport 建立到服务端的传输层（TCP → REALITY/TLS → WS），TCP 与 UDP 共用。
func (v *VLESS) dialTransport(ctx context.Context) (raw net.Conn, stream net.Conn, err error) {
	// XHTTP 自己管理连接（要按实际 ALPN 决定 HTTP 版本，还要为 packet-up 开多条连接），
	// 所以在拨号之前就分出去，避免多开一条用不上的 TCP。
	if v.network == "xhttp" {
		c, terr := v.xhttp.Dial(ctx)
		if terr != nil {
			return nil, nil, fmt.Errorf("%s: %w", v.tag, terr)
		}
		if c == nil {
			return nil, nil, fmt.Errorf("%s: xhttp 返回空连接", v.tag)
		}
		return c, c, nil
	}

	raw, err = v.dial(ctx, &v.dialer, "tcp", v.server)
	if err != nil {
		return nil, nil, fmt.Errorf("%s: 连接服务端 %s 失败: %w", v.tag, v.server, err)
	}
	dbg("%s: TCP 已连 %s", v.tag, v.server)

	// gRPC / h2：自己握 TLS（ALPN 必须 h2），HTTP/2 层交给标准库跑在这条连接上
	if v.network == "grpc" || v.network == "h2" {
		if v.reality != nil {
			return nil, nil, fmt.Errorf("%s: %s 传输暂不支持 REALITY", v.tag, v.network)
		}
		tlsConn, terr := handshakeTLSALPN(ctx, raw, v.sni, v.fp, v.skipVerify, alpnOr(v.alpn, []string{"h2"}))
		if terr != nil {
			raw.Close()
			return nil, nil, dbgErr("TLS 握手", terr)
		}
		var c net.Conn
		if v.network == "grpc" {
			c, terr = dialGRPCStream(ctx, tlsConn, v.sni, v.grpcName, v.grpcUA)
		} else {
			host := v.h2Host[randIntn(len(v.h2Host))]
			c, terr = dialH2Stream(ctx, tlsConn, http.MethodPut, host, v.h2Path, http.Header{
				"Accept-Encoding": []string{"identity"},
			})
		}
		if terr != nil {
			raw.Close()
			return nil, nil, fmt.Errorf("%s: %w", v.tag, terr)
		}
		// 底层就是这条流本身：不需要 peel 闸门，也没有 Vision splice
		return c, c, nil
	}

	// 只有外层跑 TLS/REALITY 时才需要记录边界闸门：Vision 切裸流靠它保证零丢字节。
	// 明文裸 TCP（无 TLS）不能套，否则会把业务字节当成记录头解析。
	if v.reality != nil || v.tls {
		raw = newPeelConn(raw)
	}

	stream = raw
	if v.reality != nil {
		stream, err = handshakeReality(ctx, raw, *v.reality)
		if err != nil {
			raw.Close()
			return nil, nil, err
		}
	} else if v.tls {
		stream, err = handshakeTLSALPN(ctx, raw, v.sni, v.fp, v.skipVerify, alpnOr(v.alpn, []string{"http/1.1"}))
		if err != nil {
			raw.Close()
			return nil, nil, dbgErr("TLS 握手", err)
		}
		dbg("%s: TLS 完成 sni=%s fp=%s", v.tag, v.sni, v.fp)
	}
	if v.network == "ws" {
		stream, err = v.dialWS(ctx, stream)
		if err != nil {
			raw.Close()
			return nil, nil, dbgErr("WS 升级", err)
		}
		dbg("%s: WS 升级完成 path=%s host=%s", v.tag, v.wsPath, v.wsHost)
	}
	if v.network == "httpupgrade" {
		host := v.wsHost
		if host == "" {
			host = v.sni
		}
		stream, err = dialHTTPUpgrade(ctx, stream, host, v.wsPath, v.wsHdr)
		if err != nil {
			raw.Close()
			return nil, nil, dbgErr("HTTPUpgrade 升级", err)
		}
		dbg("%s: HTTPUpgrade 升级完成 path=%s host=%s", v.tag, v.wsPath, host)
	}
	return raw, stream, nil
}

const (
	vlessCmdTCP = 1
	vlessCmdUDP = 2
)

func (v *VLESS) encodeRequest(host string, port int) []byte {
	return v.encodeRequestCmd(host, port, vlessCmdTCP)
}

// encodeRequestCmd 生成 VLESS 请求头，cmd=1 为 TCP、2 为 UDP。
func (v *VLESS) encodeRequestCmd(host string, port int, cmd byte) []byte {
	// addons 是 protobuf：field 1 (string) = flow
	var addons []byte
	if v.flow != "" {
		addons = append(addons, 0x0A, byte(len(v.flow)))
		addons = append(addons, v.flow...)
	}
	b := make([]byte, 0, 1+16+1+len(addons)+1+2+1+len(host))
	b = append(b, 0) // 版本
	b = append(b, v.uuid[:]...)
	b = append(b, byte(len(addons)))
	b = append(b, addons...)
	b = append(b, cmd)
	b = append(b, byte(port>>8), byte(port))
	if ip := net.ParseIP(host); ip != nil {
		if v4 := ip.To4(); v4 != nil {
			b = append(b, 1)
			b = append(b, v4...)
		} else {
			b = append(b, 3)
			b = append(b, ip.To16()...)
		}
	} else {
		b = append(b, 2, byte(len(host)))
		b = append(b, host...)
	}
	return b
}

func (v *VLESS) dialWS(ctx context.Context, conn net.Conn) (net.Conn, error) {
	host := v.wsHost
	if host == "" {
		host = v.sni
	}
	path := v.wsPath
	if !strings.HasPrefix(path, "/") {
		path = "/" + path
	}
	u := "ws://" + host + path
	d := websocket.Dialer{
		HandshakeTimeout: 10 * time.Second,
		// gorilla 默认 4KB 读/写缓冲：一次 32K 的 Copy 会被拆成 8 个 WS 帧、8 个 TLS 记录，
		// 每帧还要单独做掩码和加密。放大到 64K 后一次 Copy 基本一帧出完。
		ReadBufferSize:  64 << 10,
		WriteBufferSize: 64 << 10,
		NetDialContext: func(context.Context, string, string) (net.Conn, error) {
			return conn, nil // TLS 已在外层完成，这里只在其上跑 HTTP Upgrade
		},
	}
	ws, _, err := d.DialContext(ctx, u, http.Header{
		"User-Agent": []string{"Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"},
	})
	if err != nil {
		return nil, fmt.Errorf("ws: 握手失败: %w", err)
	}
	ws.SetReadLimit(0) // 0 = 不限制
	return &wsConn{ws: ws}, nil
}

// vlessConn 把 Vision 编解码叠在传输流之上。
type vlessConn struct {
	net.Conn           // 底层 TCP，用于 Addr / Deadline / Close
	stream    net.Conn // tls 或 ws
	br        *bufio.Reader
	vw        *visionWriter
	vr        *visionReader
	uuid      []byte
	useVision bool
	splice    bool        // REALITY：内层 TLS1.3 确认后两端都会 peel 外层 TLS
	tls13     atomic.Bool // 已从 ServerHello 认出 TLS1.3
	peeled    atomic.Bool // 服务端已发 Direct（它已 peel 外层 TLS）
	peelCh    chan struct{}
	peelOnce  sync.Once
	hdrDone   bool
	hdrErr    error
	pending   []byte // 尚未发出的 VLESS 头
	sniffBuf  []byte // 增量收集下行开头，等待完整 ServerHello，避免 Read 分片时漏判 TLS1.3
	sniffDone bool   // 已确认/排除内层 TLS1.3，不再嗅探
}

// readResponseHeader 读服务端响应：版本 1B + addonsLen 1B + addons。
func (c *vlessConn) readResponseHeader() error {
	head := make([]byte, 2)
	if _, err := io.ReadFull(c.br, head); err != nil {
		return fmt.Errorf("读 VLESS 响应头失败（服务端可能拒绝了 UUID/flow）: %w", err)
	}
	if head[1] > 0 {
		if _, err := c.br.Discard(int(head[1])); err != nil {
			return fmt.Errorf("读 VLESS 响应 addons 失败: %w", err)
		}
	}
	return nil
}

func (c *vlessConn) Read(p []byte) (int, error) {
	if c.pending != nil {
		// 对端先等数据、我们还没写过：补一个纯 padding 首块把头带出去
		if c.vw != nil {
			if err := c.vw.emitEmpty(); err != nil {
				return 0, err
			}
			c.pending = nil
		} else {
			hdr := c.pending
			c.pending = nil
			if _, err := c.stream.Write(hdr); err != nil {
				return 0, err
			}
		}
	}
	if !c.hdrDone {
		c.hdrDone = true
		if err := c.readResponseHeader(); err != nil {
			c.hdrErr = err
			return 0, err
		}
		if c.useVision {
			c.vr = newVisionReader(c.br, c.uuid)
			if c.splice {
				c.vr.raw = c.Conn
				c.vr.onDirect = func() {
					c.peeled.Store(true)
					c.peelOnce.Do(func() { close(c.peelCh) })
					// 下行切裸流：闸门从此直接透传 TCP，Vision 层再读就是明文
					if peelMode != "none" && peelMode != "up" {
						if pc, ok := c.Conn.(*peelConn); ok {
							pc.SetPeeled()
						}
					}
				}
			}
		}
	}
	if c.hdrErr != nil {
		return 0, c.hdrErr
	}
	if c.vr != nil {
		n, err := c.vr.Read(p)
		if c.splice && n > 0 && !c.tls13.Load() && !c.sniffDone {
			c.observeServerHello(p[:n])
		}
		return n, err
	}
	return c.br.Read(p)
}

// observeServerHello 增量嗅探下行最前面的内层 TLS ServerHello。
// 旧实现假设单次 Read 一定拿到完整 ServerHello（n>=45），但适配层/TUN
// 的读缓冲可能很小或记录被切分，一旦漏判就永远不会 splice，只能退化到 End。
func (c *vlessConn) observeServerHello(data []byte) {
	// 只需要前 4KB；超过还没解析出来说明不是正常 ServerHello
	if len(c.sniffBuf)+len(data) > 4096 {
		remain := 4096 - len(c.sniffBuf)
		if remain > 0 {
			c.sniffBuf = append(c.sniffBuf, data[:remain]...)
		}
	} else {
		c.sniffBuf = append(c.sniffBuf, data...)
	}
	for {
		b := c.sniffBuf
		if len(b) == 0 {
			return
		}
		// 兼容 TLS1.3 中间盒兼容模式：ServerHello 前可能有一个哑 ChangeCipherSpec
		if b[0] == tlsChangeCipherSpec {
			if len(b) < 5 {
				return
			}
			if b[1] != 0x03 {
				c.sniffDone = true
				c.sniffBuf = nil
				return
			}
			recLen := int(b[3])<<8 | int(b[4])
			if recLen > 256 {
				c.sniffDone = true
				c.sniffBuf = nil
				return
			}
			if len(b) < 5+recLen {
				return
			}
			c.sniffBuf = b[5+recLen:]
			continue
		}
		if b[0] != tlsHandshake {
			c.sniffDone = true
			c.sniffBuf = nil
			return
		}
		if len(b) < 5 {
			return
		}
		if b[1] != 0x03 || b[2] > 0x04 {
			c.sniffDone = true
			c.sniffBuf = nil
			return
		}
		recLen := int(b[3])<<8 | int(b[4])
		if recLen < 4 || recLen > 16384 {
			c.sniffDone = true
			c.sniffBuf = nil
			return
		}
		if len(b) < 5+recLen {
			if len(b) >= 4096 {
				c.sniffDone = true
				c.sniffBuf = nil
			}
			return
		}
		if b[5] != 0x02 { // HandshakeType=ServerHello
			c.sniffDone = true
			c.sniffBuf = nil
			return
		}
		rec := b[:5+recLen]
		if len(rec) < 46 { // 5 rec + 4 hs + 2 ver + 32 random + 1 sidLen + 2 cipher
			c.sniffDone = true
			c.sniffBuf = nil
			return
		}
		sid := int(rec[43])
		if 44+sid+2 > len(rec) {
			c.sniffDone = true
			c.sniffBuf = nil
			return
		}
		cipher := uint16(rec[44+sid])<<8 | uint16(rec[45+sid])
		// TLS1.3 套件 0x13xx；TLS_AES_128_CCM_8_SHA256 (0x1305) Xray 不支持 splice
		if cipher>>8 == 0x13 && cipher != 0x1305 {
			c.tls13.Store(true)
		}
		c.sniffDone = true
		c.sniffBuf = nil
		return
	}
}

func (c *vlessConn) Write(p []byte) (int, error) {
	if c.pending != nil {
		hdr := c.pending
		c.pending = nil
		if c.vw == nil {
			// 非 Vision：一次 write 里把头和数据一起发出，少一个 TCP 段
			buf := make([]byte, 0, len(hdr)+len(p))
			buf = append(buf, hdr...)
			buf = append(buf, p...)
			if _, err := c.stream.Write(buf); err != nil {
				return 0, err
			}
			return len(p), nil
		}
		// Vision：头已作为 prefix 挂在 writer 上，随首块一起出去
	}
	if c.vw != nil {
		return c.vw.Write(p)
	}
	return c.stream.Write(p)
}

func (c *vlessConn) Close() error {
	// 一旦任一侧已切到裸 TCP，外层 TLS/REALITY 连接不再是线上的协议层；
	// 再调用它的 Close() 会把外层 close_notify 密文写进裸 TCP，服务端会当成
	// 内层 TLS 的垃圾记录（BAD_RECORD_MAC）。Xray 的 SuppressOuterCloseNotify
	// 就是处理这个问题，这里直接跳过外层，只关底层 raw TCP。
	spliced := c.splice && (c.peeled.Load() || (c.vw != nil && c.vw.peeledUp()))
	if !spliced && c.stream != nil && c.stream != c.Conn {
		if ws, ok := c.stream.(interface{ Close() error }); ok {
			_ = ws.Close()
		}
	}
	return c.Conn.Close()
}

func parseUUID(s string) ([16]byte, error) {
	var out [16]byte
	clean := strings.ReplaceAll(strings.TrimSpace(s), "-", "")
	if len(clean) != 32 {
		return out, errors.New("uuid 长度不对（需要 32 位十六进制）")
	}
	b, err := hex.DecodeString(clean)
	if err != nil {
		return out, fmt.Errorf("uuid 不是合法十六进制: %w", err)
	}
	copy(out[:], b)
	return out, nil
}

// normalizeFlow 兼容 xtls-rprx-vision-udp443 与空值。
func normalizeFlow(f string) string {
	f = strings.TrimSpace(strings.ToLower(f))
	if strings.HasPrefix(f, flowVision) {
		return flowVision
	}
	return f
}
