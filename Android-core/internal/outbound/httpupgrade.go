// HTTPUpgrade 传输（Xray / sing-box 的 network: httpupgrade）。
//
// 握手就是一次标准的 HTTP/1.1 Upgrade，但升级完**不跑 WebSocket 帧**：
// 101 之后的字节流就是隧道载荷本身。相比 WS：
//   - 省掉每帧 2~14 字节头 + 客户端掩码 XOR，大流量下 CPU 更省；
//   - 服务端实现更简单（Nginx/CDN 直接按 Upgrade 透传即可），部分 CDN 对
//     非 WS 的 Upgrade 更宽松。
//
// 客户端请求（Xray transport/internet/httpupgrade 的写法）：
//
//	GET <path> HTTP/1.1\r\n
//	Host: <host>\r\n
//	Connection: Upgrade\r\n
//	Upgrade: websocket\r\n
//	<自定义头>\r\n
//	\r\n
//
// 服务端回 101 Switching Protocols + 空行；随 101 一起到达的早期字节必须保留，
// 所以响应要用 bufio.Reader 读、剩下的缓冲在 Read 时优先吐出。
package outbound

import (
	"bufio"
	"context"
	"fmt"
	"io"
	"net"
	"net/http"
	"strings"
	"time"
)

// dialHTTPUpgrade 在既有连接（裸 TCP 或已握手的 TLS）上完成 HTTPUpgrade 握手，
// 返回升级后的裸流。conn 的所有权移交给返回值（失败时由调用方关闭 conn）。
func dialHTTPUpgrade(ctx context.Context, conn net.Conn, host, path string, extra http.Header) (net.Conn, error) {
	if host == "" {
		return nil, fmt.Errorf("httpupgrade: 缺少 host")
	}
	if path == "" {
		path = "/"
	}
	if !strings.HasPrefix(path, "/") {
		path = "/" + path
	}
	var sb strings.Builder
	sb.WriteString("GET " + path + " HTTP/1.1\r\n")
	sb.WriteString("Host: " + host + "\r\n")
	sb.WriteString("Connection: Upgrade\r\n")
	sb.WriteString("Upgrade: websocket\r\n")
	for k, vs := range extra {
		switch strings.ToLower(k) {
		case "host", "connection", "upgrade":
			continue // 这三个头由上面的握手行决定，重复写会让部分反代直接 400
		}
		for _, v := range vs {
			sb.WriteString(k + ": " + v + "\r\n")
		}
	}
	sb.WriteString("\r\n")

	dl := time.Now().Add(10 * time.Second)
	if d, ok := ctx.Deadline(); ok && d.Before(dl) {
		dl = d
	}
	_ = conn.SetDeadline(dl)
	if _, err := io.WriteString(conn, sb.String()); err != nil {
		return nil, fmt.Errorf("httpupgrade: 写请求失败: %w", err)
	}
	br := bufio.NewReaderSize(conn, 8<<10)
	resp, err := http.ReadResponse(br, &http.Request{Method: http.MethodGet})
	if err != nil {
		return nil, fmt.Errorf("httpupgrade: 读响应失败: %w", err)
	}
	if resp.StatusCode != http.StatusSwitchingProtocols {
		// 不要 Close resp.Body：101 之外的响应体可能悬挂在长连接上，这里只丢弃
		return nil, fmt.Errorf("httpupgrade: 服务端未升级（HTTP %d）", resp.StatusCode)
	}
	_ = conn.SetDeadline(time.Time{})
	return &upgradeConn{Conn: conn, r: br}, nil
}

// upgradeConn 把"缓冲里剩下的早期字节 + 底层连接"拼成一条 net.Conn。
type upgradeConn struct {
	net.Conn
	r *bufio.Reader
}

func (c *upgradeConn) Read(p []byte) (int, error) {
	if c.r != nil && c.r.Buffered() > 0 {
		return c.r.Read(p)
	}
	return c.Conn.Read(p)
}

// wsHostOf 从 ws-opts.headers 里取 Host（大小写不敏感，YAML 里写 Host / host 都认）。
func wsHostOf(headers map[string]string) string {
	for k, v := range headers {
		if strings.EqualFold(k, "host") {
			return v
		}
	}
	return ""
}

// wsExtraHeaders 复用 ssplugin.go 里的同名实现（顺带剔掉 Upgrade / Connection /
// Sec-WebSocket-*，HTTPUpgrade 的升级头由 dialHTTPUpgrade 自己写）。
