// qbench2: 通过系统 UDP（Android TUN）发起 HTTP/3 GET，用于验证隧道内 QUIC 通路。
package main

import (
	"context"
	"flag"
	"fmt"
	"net"
	"os"
	"strings"
	"time"

	mhttp "github.com/metacubex/http"
	mtls "github.com/metacubex/tls"
	"github.com/metacubex/quic-go"
	"github.com/metacubex/quic-go/http3"
)

func main() {
	host := flag.String("host", "www.google.com", "目标域名")
	ip := flag.String("ip", "142.250.66.100", "目标 IP")
	path := flag.String("path", "/", "请求路径")
	timeout := flag.Duration("timeout", 12*time.Second, "总超时")
	flag.Parse()

	target := *ip + ":443"
	rt := &http3.Transport{
		TLSClientConfig: &mtls.Config{
			ServerName: *host,
			NextProtos: []string{"h3"},
		},
		QUICConfig: &quic.Config{HandshakeIdleTimeout: *timeout, MaxIdleTimeout: 30 * time.Second},
		Dial: func(ctx context.Context, addr string, tlsCfg *mtls.Config, cfg *quic.Config) (*quic.Conn, error) {
			udpAddr, err := net.ResolveUDPAddr("udp", target)
			if err != nil {
				return nil, err
			}
			pc, err := net.ListenUDP("udp", nil)
			if err != nil {
				return nil, err
			}
			return quic.Dial(ctx, pc, udpAddr, tlsCfg, cfg)
		},
	}
	defer rt.Close()

	cli := &mhttp.Client{Transport: rt, Timeout: *timeout}
	url := "https://" + *host + *path
	start := time.Now()
	resp, err := cli.Get(url)
	if err != nil {
		fmt.Printf("H3 %s FAIL %v (%.0fms)\n", url, err, float64(time.Since(start).Milliseconds()))
		os.Exit(1)
	}
	defer resp.Body.Close()
	buf := make([]byte, 4096)
	n, _ := resp.Body.Read(buf)
	body := strings.ReplaceAll(string(buf[:n]), "\n", " ")
	if len(body) > 60 {
		body = body[:60]
	}
	fmt.Printf("H3 %s %d %s %.0fms body=%q\n", url, resp.StatusCode, resp.Proto, float64(time.Since(start).Milliseconds()), body)
}