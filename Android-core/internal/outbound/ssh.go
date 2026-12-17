// SSH 出站（mihomo 的 type: ssh，对应 go-gost / xray 的 ssh 出站）。
//
// 协议本身不是代理协议：SSH 只是"通道"，真正转发靠的是 SSH 连接复用里的
// direct-tcpip 通道（RFC 4254 §7.2）。所以这条出站只做三件事：
//  1. 和普通 SSH 客户端一样完成握手（password / private-key / 键盘交互不做）；
//  2. 复用同一条 SSH 连接开多条 direct-tcpip 通道 —— 否则每个 TCP 连接都重握一次
//     15 轮密钥交换，移动端握手延迟直接翻倍；
//  3. 半死连接（NAT 超时后最常见的形态：写不报错、读永远等不到）在拨号失败时
//     丢弃重建并重试一次，而不是把失败甩给上层。
//
// UDP 不支持：SSH 的 direct-tcpip 只有流通道，UDP 转发不在标准里。
package outbound

import (
	"context"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"fmt"
	"net"
	"os"
	"strconv"
	"strings"
	"sync"
	"time"

	"golang.org/x/crypto/ssh"

	"github.com/HagimeLab/SiphonGe/internal/config"
	"github.com/HagimeLab/SiphonGe/internal/netx"
)

type SSH struct {
	tag          string
	server       string
	user         string
	auth         []ssh.AuthMethod
	hostKeyAlgos []string
	hostKeyCB    ssh.HostKeyCallback
	dialer       net.Dialer
	dialOverride

	mu     sync.Mutex
	client *ssh.Client
}

// NewSSH 按配置构造 SSH 出站。
//
// 支持的字段（与 mihomo 的 ssh 出站对齐）：
//
//	username / password / private-key / private-key-passphrase
//	host-key（允许的主机密钥 SHA256/MD5 指纹列表，留空则不校验主机密钥）
//	host-key-algorithms（限定主机密钥算法）
func NewSSH(p config.Proxy) (*SSH, error) {
	if p.Server == "" || p.Port == 0 {
		return nil, fmt.Errorf("%s: 缺少 server/port", p.Name)
	}
	user := p.Username
	if user == "" {
		return nil, fmt.Errorf("%s: ssh 缺少 username", p.Name)
	}
	s := &SSH{
		tag:    p.Name,
		server: net.JoinHostPort(p.Server, strconv.Itoa(p.Port)),
		user:   user,
		dialer: netx.Dialer(10 * time.Second),
	}
	if p.Password != "" {
		s.auth = append(s.auth, ssh.Password(p.Password))
	}
	// private-key：mihomo 允许写 PEM 内容，也允许写文件路径（很多订阅把密钥单独放文件）。
	if key := firstStr(p.Raw, "private-key", "private_key"); key != "" {
		pemBytes, err := loadSSHKey(key)
		if err != nil {
			return nil, fmt.Errorf("%s: %w", p.Name, err)
		}
		pass := firstStr(p.Raw, "private-key-passphrase", "private_key_passphrase")
		var signer ssh.Signer
		if pass != "" {
			signer, err = ssh.ParsePrivateKeyWithPassphrase(pemBytes, []byte(pass))
		} else {
			signer, err = ssh.ParsePrivateKey(pemBytes)
		}
		if err != nil {
			return nil, fmt.Errorf("%s: 解析 ssh 私钥失败: %w", p.Name, err)
		}
		s.auth = append(s.auth, ssh.PublicKeys(signer))
	}
	if len(s.auth) == 0 {
		return nil, fmt.Errorf("%s: ssh 需要 password 或 private-key 之一", p.Name)
	}

	if fps := firstStrList(p.Raw, "host-key", "host_key", "hostkey"); len(fps) > 0 {
		s.hostKeyCB = sshHostKeyFingerprints(fps)
	} else {
		// mihomo 的默认行为：不校验证书（SSH 节点列表里几乎没人填指纹）
		s.hostKeyCB = ssh.InsecureIgnoreHostKey()
	}
	s.hostKeyAlgos = firstStrList(p.Raw, "host-key-algorithms", "host_key_algorithms")
	return s, nil
}

func (s *SSH) Tag() string  { return s.tag }
func (s *SSH) Kind() string { return "ssh" }
func (s *SSH) ServerAddr() string { return s.server }

// Close 关闭复用的 SSH 连接。热重载时旧快照不再需要它，必须主动收掉，
// 否则旧 SSH 连接会一直挂到服务端超时。
func (s *SSH) Close() error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.client == nil {
		return nil
	}
	err := s.client.Close()
	s.client = nil
	return err
}

// Dial 拨目标。SSH 出错时重建连接并重试一次。
func (s *SSH) Dial(ctx context.Context, network, addr string) (net.Conn, error) {
	if network != "tcp" {
		return nil, fmt.Errorf("%s: SSH 出站只支持 TCP（direct-tcpip 没有 UDP 通道）", s.tag)
	}
	c, err := s.getClient(ctx)
	if err == nil {
		if conn, derr := c.DialContext(ctx, "tcp", addr); derr == nil {
			return conn, nil
		}
		// 多半是复用的 SSH 连接已经半死：丢掉重建后再试一次
		s.drop(c)
	}
	c2, cerr := s.getClient(ctx)
	if cerr != nil {
		if err != nil {
			return nil, fmt.Errorf("%s: 首次拨号失败（%v），重连也失败: %w", s.tag, err, cerr)
		}
		return nil, cerr
	}
	conn, derr := c2.DialContext(ctx, "tcp", addr)
	if derr != nil {
		s.drop(c2)
		return nil, fmt.Errorf("%s: 打开 direct-tcpip 通道到 %s 失败: %w", s.tag, addr, derr)
	}
	return conn, nil
}

func (s *SSH) drop(c *ssh.Client) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.client == c {
		_ = s.client.Close()
		s.client = nil
	}
}

// getClient 返回复用的 SSH 连接；没有就新建。
func (s *SSH) getClient(ctx context.Context) (*ssh.Client, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.client != nil {
		return s.client, nil
	}
	raw, err := s.dial(ctx, &s.dialer, "tcp", s.server)
	if err != nil {
		return nil, fmt.Errorf("%s: 连接 SSH 服务端 %s 失败: %w", s.tag, s.server, err)
	}
	// 握手超时：取 ctx 的截止时间与 15 秒的较小值，用 raw 的 deadline 兜住。
	deadline := time.Now().Add(15 * time.Second)
	if dl, ok := ctx.Deadline(); ok && dl.Before(deadline) {
		deadline = dl
	}
	_ = raw.SetDeadline(deadline)
	cfg := &ssh.ClientConfig{
		User:            s.user,
		Auth:            s.auth,
		HostKeyCallback: s.hostKeyCB,
		Timeout:         15 * time.Second,
	}
	if len(s.hostKeyAlgos) > 0 {
		cfg.HostKeyAlgorithms = s.hostKeyAlgos
	}
	conn, chans, reqs, err := ssh.NewClientConn(raw, s.server, cfg)
	if err != nil {
		_ = raw.Close()
		return nil, fmt.Errorf("%s: SSH 握手失败（认证方式/主机密钥算法不匹配？）: %w", s.tag, err)
	}
	_ = raw.SetDeadline(time.Time{})
	s.client = ssh.NewClient(conn, chans, reqs)
	return s.client, nil
}

// loadSSHKey 既接受内联 PEM（含 -----BEGIN），也接受文件路径。
func loadSSHKey(v string) ([]byte, error) {
	if strings.Contains(v, "-----BEGIN") {
		return []byte(v), nil
	}
	b, err := os.ReadFile(v)
	if err != nil {
		return nil, fmt.Errorf("读取 ssh 私钥文件 %q 失败: %w", v, err)
	}
	return b, nil
}

// sshHostKeyFingerprints 校验服务端主机密钥是否在允许列表里。
// 比较前做归一化：去掉 "SHA256:" / "MD5:" 前缀和结尾的 "=" 填充，
// 同一枚指纹无论来自 ssh-keyscan 还是手抄都能对上。
func sshHostKeyFingerprints(allowed []string) ssh.HostKeyCallback {
	set := make(map[string]struct{}, len(allowed)*2)
	for _, a := range allowed {
		a = strings.TrimSpace(strings.TrimPrefix(strings.TrimPrefix(a, "MD5:"), "SHA256:"))
		a = strings.TrimRight(a, "=")
		if a != "" {
			set[strings.ToLower(a)] = struct{}{}
		}
	}
	return func(hostname string, remote net.Addr, key ssh.PublicKey) error {
		sum := sha256.Sum256(key.Marshal())
		cands := map[string]struct{}{
			strings.ToLower(strings.TrimPrefix(strings.TrimRight(ssh.FingerprintSHA256(key), "="), "SHA256:")): {},
			strings.ToLower(strings.TrimPrefix(ssh.FingerprintLegacyMD5(key), "MD5:")):                         {},
			strings.ToLower(hex.EncodeToString(sum[:])):                                                        {},
			strings.ToLower(base64.RawStdEncoding.EncodeToString(sum[:])):                                      {},
		}
		for c := range cands {
			if _, ok := set[c]; ok {
				return nil
			}
		}
		return fmt.Errorf("ssh 主机密钥不被信任（%s）: %s", hostname, ssh.FingerprintSHA256(key))
	}
}

// firstStr 从 Raw 里取第一个非空字符串字段（YAML 解析后值是 any）。
func firstStr(m map[string]any, keys ...string) string {
	for _, k := range keys {
		switch v := m[k].(type) {
		case string:
			if s := strings.TrimSpace(v); s != "" {
				return s
			}
		case fmt.Stringer:
			if s := strings.TrimSpace(v.String()); s != "" {
				return s
			}
		}
	}
	return ""
}

// firstStrList 接受 YAML 列表或单个字符串两种写法。
func firstStrList(m map[string]any, keys ...string) []string {
	for _, k := range keys {
		switch v := m[k].(type) {
		case []any:
			out := make([]string, 0, len(v))
			for _, it := range v {
				if s, ok := it.(string); ok && strings.TrimSpace(s) != "" {
					out = append(out, strings.TrimSpace(s))
				}
			}
			if len(out) > 0 {
				return out
			}
		case []string:
			if len(v) > 0 {
				return v
			}
		case string:
			if s := strings.TrimSpace(v); s != "" {
				return []string{s}
			}
		}
	}
	return nil
}
