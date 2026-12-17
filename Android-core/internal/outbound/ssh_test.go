package outbound

import (
	"context"
	"crypto/ed25519"
	"crypto/rand"
	"encoding/pem"
	"io"
	"net"
	"strconv"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"golang.org/x/crypto/ssh"

	"github.com/HagimeLab/SiphonGe/internal/config"
)

// testSSHServer 是一个只实现 direct-tcpip 的极简 SSH 服务端。
type testSSHServer struct {
	ln       net.Listener
	port     int
	signer   ssh.Signer
	handshks atomic.Int32
}

func newTestSSHServer(t *testing.T, cfg *ssh.ServerConfig) *testSSHServer {
	t.Helper()
	_, priv, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	signer, err := ssh.NewSignerFromKey(priv)
	if err != nil {
		t.Fatal(err)
	}
	if cfg == nil {
		cfg = &ssh.ServerConfig{}
	}
	cfg.AddHostKey(signer)
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	s := &testSSHServer{ln: ln, port: ln.Addr().(*net.TCPAddr).Port, signer: signer}
	go func() {
		for {
			c, err := ln.Accept()
			if err != nil {
				return
			}
			go s.serve(c, cfg)
		}
	}()
	t.Cleanup(func() { ln.Close() })
	return s
}

func (s *testSSHServer) serve(c net.Conn, cfg *ssh.ServerConfig) {
	_, chans, reqs, err := ssh.NewServerConn(c, cfg)
	if err != nil {
		c.Close()
		return
	}
	s.handshks.Add(1)
	go ssh.DiscardRequests(reqs)
	for nc := range chans {
		if nc.ChannelType() != "direct-tcpip" {
			nc.Reject(ssh.UnknownChannelType, "只支持 direct-tcpip")
			continue
		}
		var req struct {
			Host       string
			Port       uint32
			OriginHost string
			OriginPort uint32
		}
		if err := ssh.Unmarshal(nc.ExtraData(), &req); err != nil {
			nc.Reject(ssh.Prohibited, err.Error())
			continue
		}
		target, derr := net.DialTimeout("tcp", net.JoinHostPort(req.Host, strconv.Itoa(int(req.Port))), 3*time.Second)
		if derr != nil {
			nc.Reject(ssh.ConnectionFailed, derr.Error())
			continue
		}
		ch, chReqs, aerr := nc.Accept()
		if aerr != nil {
			target.Close()
			continue
		}
		go ssh.DiscardRequests(chReqs)
		go func() {
			io.Copy(ch, target)
			ch.Close()
		}()
		go func() {
			io.Copy(target, ch)
			target.Close()
		}()
	}
}

// newEchoServer 起一个本机回显 TCP 服务，验证通道确实打通到目标。
func newEchoServer(t *testing.T) string {
	t.Helper()
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	go func() {
		for {
			c, err := ln.Accept()
			if err != nil {
				return
			}
			go func() {
				io.Copy(c, c)
				c.Close()
			}()
		}
	}()
	t.Cleanup(func() { ln.Close() })
	return ln.Addr().String()
}

func mustDialAndEcho(t *testing.T, ob Outbound, addr string) {
	t.Helper()
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	conn, err := ob.Dial(ctx, "tcp", addr)
	if err != nil {
		t.Fatalf("Dial 失败: %v", err)
	}
	defer conn.Close()
	_ = conn.SetDeadline(time.Now().Add(3 * time.Second))
	if _, err := conn.Write([]byte("siphonge-ssh-ping")); err != nil {
		t.Fatalf("写失败: %v", err)
	}
	buf := make([]byte, 64)
	n, err := io.ReadAtLeast(conn, buf, len("siphonge-ssh-ping"))
	if err != nil {
		t.Fatalf("读失败: %v", err)
	}
	if got := string(buf[:n]); got != "siphonge-ssh-ping" {
		t.Fatalf("回显内容不对: %q", got)
	}
}

func TestSSHPasswordDialAndReuse(t *testing.T) {
	srv := newTestSSHServer(t, &ssh.ServerConfig{
		PasswordCallback: func(c ssh.ConnMetadata, pass []byte) (*ssh.Permissions, error) {
			if c.User() == "alice" && string(pass) == "secret" {
				return nil, nil
			}
			return nil, io.ErrUnexpectedEOF
		},
	})
	echo := newEchoServer(t)

	ob, err := New(config.Proxy{
		Name: "ssh1", Type: "ssh", Server: "127.0.0.1", Port: srv.port,
		Username: "alice", Password: "secret", Raw: map[string]any{},
	})
	if err != nil {
		t.Fatalf("New: %v", err)
	}
	if ob.Kind() != "ssh" {
		t.Fatalf("Kind=%q", ob.Kind())
	}
	defer ob.Close()

	mustDialAndEcho(t, ob, echo)
	mustDialAndEcho(t, ob, echo)
	if n := srv.handshks.Load(); n != 1 {
		t.Fatalf("两条连接应复用同一条 SSH 连接，实际握手 %d 次", n)
	}
}

func TestSSHPrivateKeyAndHostKeyFingerprint(t *testing.T) {
	_, cpriv, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	csigner, err := ssh.NewSignerFromKey(cpriv)
	if err != nil {
		t.Fatal(err)
	}
	want := csigner.PublicKey().Marshal()
	srv := newTestSSHServer(t, &ssh.ServerConfig{
		PublicKeyCallback: func(c ssh.ConnMetadata, key ssh.PublicKey) (*ssh.Permissions, error) {
			if string(key.Marshal()) == string(want) {
				return nil, nil
			}
			return nil, io.ErrUnexpectedEOF
		},
	})
	blk, err := ssh.MarshalPrivateKey(cpriv, "")
	if err != nil {
		t.Fatal(err)
	}
	pemStr := string(pem.EncodeToMemory(blk))
	echo := newEchoServer(t)

	// 指纹正确：能拨通
	ob, err := New(config.Proxy{
		Name: "ssh2", Type: "ssh", Server: "127.0.0.1", Port: srv.port,
		Username: "bob", Raw: map[string]any{
			"private-key": pemStr,
			"host-key":    []any{ssh.FingerprintSHA256(srv.signer.PublicKey())},
		},
	})
	if err != nil {
		t.Fatalf("New: %v", err)
	}
	defer ob.Close()
	mustDialAndEcho(t, ob, echo)

	// 指纹不对：必须在握手阶段拒绝
	bad, err := New(config.Proxy{
		Name: "ssh3", Type: "ssh", Server: "127.0.0.1", Port: srv.port,
		Username: "bob", Raw: map[string]any{
			"private-key": pemStr,
			"host-key":    []any{"SHA256:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"},
		},
	})
	if err != nil {
		t.Fatalf("New: %v", err)
	}
	defer bad.Close()
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	if c, err := bad.Dial(ctx, "tcp", echo); err == nil {
		c.Close()
		t.Fatal("主机密钥不在白名单时不应握手成功")
	}
}

func TestSSHConfigValidation(t *testing.T) {
	// New 的约定：构建失败不返回 error，而是返回 *Unsupported（配置可加载、拨号报原因）。
	unsupportedReason := func(p config.Proxy) string {
		ob, err := New(p)
		if err != nil {
			return "err:" + err.Error()
		}
		u, ok := ob.(*Unsupported)
		if !ok {
			return ""
		}
		return u.Reason()
	}
	base := config.Proxy{Name: "x", Type: "ssh", Server: "127.0.0.1", Port: 22, Raw: map[string]any{}}
	if r := unsupportedReason(base); r == "" || !strings.Contains(r, "username") {
		t.Fatalf("缺 username 应返回 Unsupported(username)，实际 %q", r)
	}
	base.Username = "u"
	if r := unsupportedReason(base); r == "" || !strings.Contains(r, "password 或 private-key") {
		t.Fatalf("没有任何认证方式应返回 Unsupported，实际 %q", r)
	}
	base.Password = "p"
	ob, err := New(base)
	if err != nil {
		t.Fatalf("New: %v", err)
	}
	defer ob.Close()
	if _, err := ob.Dial(context.Background(), "udp", "1.2.3.4:53"); err == nil {
		t.Fatal("UDP 应明确报不支持")
	}
	if r := unsupportedReason(config.Proxy{
		Name: "bad", Type: "ssh", Server: "127.0.0.1", Port: 22,
		Username: "u", Raw: map[string]any{"private-key": "not-a-pem-and-not-a-path"},
	}); !strings.Contains(r, "私钥") {
		t.Fatalf("非法私钥应返回 Unsupported(私钥)，实际 %q", r)
	}
}

func TestSSHDeadConnectionReconnect(t *testing.T) {
	srv := newTestSSHServer(t, &ssh.ServerConfig{
		PasswordCallback: func(c ssh.ConnMetadata, pass []byte) (*ssh.Permissions, error) { return nil, nil },
	})
	echo := newEchoServer(t)
	ob, err := New(config.Proxy{
		Name: "ssh-dead", Type: "ssh", Server: "127.0.0.1", Port: srv.port,
		Username: "u", Password: "p", Raw: map[string]any{},
	})
	if err != nil {
		t.Fatal(err)
	}
	defer ob.Close()
	mustDialAndEcho(t, ob, echo)

	// 模拟 NAT 超时：直接掐掉服务端侧连接，客户端这条 SSH 连接就半死了
	s := ob.(*SSH)
	s.mu.Lock()
	_ = s.client.Close()
	s.mu.Unlock()

	// 不手工清 s.client：Dial 必须自己发现复用连接已坏、重连并成功
	mustDialAndEcho(t, ob, echo)
	if n := srv.handshks.Load(); n != 2 {
		t.Fatalf("应重连并完成第 2 次握手，实际 %d", n)
	}
}
