package outbound

import (
	"bytes"
	"context"
	"crypto/rand"
	"encoding/hex"
	"io"
	"net"
	"strconv"
	"testing"
	"time"
)

var streamCiphers = []string{
	"aes-128-cfb", "aes-192-cfb", "aes-256-cfb",
	"aes-128-ctr", "aes-192-ctr", "aes-256-ctr",
	"chacha20-ietf", "xchacha20", "chacha20", "rc4-md5", "none",
}

func startSSStreamServer(t *testing.T, cipherName, password string) net.Listener {
	t.Helper()
	st, ok := ssStreamSpecOf(cipherName)
	if !ok {
		t.Fatalf("不是流密码: %s", cipherName)
	}
	key := evpBytesToKey(password, st.keyLen)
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
			go func(c net.Conn) {
				defer c.Close()
				sc := newSSStreamConn(c, &st, key)
				target, err := readAddr(sc)
				if err != nil {
					return
				}
				rc, err := net.DialTimeout("tcp", target, 3*time.Second)
				if err != nil {
					return
				}
				defer rc.Close()
				go func() { _, _ = io.Copy(rc, sc) }()
				_, _ = io.Copy(sc, rc)
			}(c)
		}
	}()
	return ln
}

func TestSSStreamRoundTrip(t *testing.T) {
	echo := startEcho(t)
	defer echo.Close()

	for _, name := range streamCiphers {
		t.Run(name, func(t *testing.T) {
			// 构造阶段就要能识别该加密名
			if _, err := NewSS("t", "127.0.0.1:1", name, "test-password-123"); err != nil {
				t.Fatalf("构造失败: %v", err)
			}
			srv := startSSStreamServer(t, name, "test-password-123")
			defer srv.Close()
			ob2, err := NewSS("t", srv.Addr().String(), name, "test-password-123")
			if err != nil {
				t.Fatal(err)
			}
			ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
			defer cancel()
			conn, err := ob2.Dial(ctx, "tcp", echo.Addr().String())
			if err != nil {
				t.Fatalf("拨号失败: %v", err)
			}
			defer conn.Close()
			_ = conn.SetDeadline(time.Now().Add(5 * time.Second))

			// 大包跨多个 ChaCha20 块/流缓冲段，验证流位置连续
			payload := bytes.Repeat([]byte("hello stream 你好 "), 2000)
			go func() { _, _ = conn.Write(payload) }()
			got := make([]byte, len(payload))
			if _, err := io.ReadFull(conn, got); err != nil {
				t.Fatalf("读失败: %v", err)
			}
			if !bytes.Equal(got, payload) {
				t.Fatal("回显不一致")
			}
		})
	}
}

func TestSSStreamUDP(t *testing.T) {
	for _, name := range []string{"aes-256-cfb", "chacha20-ietf", "rc4-md5", "none"} {
		t.Run(name, func(t *testing.T) {
			st, _ := ssStreamSpecOf(name)
			key := evpBytesToKey("pw", st.keyLen)
			pc, err := net.ListenUDP("udp", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
			if err != nil {
				t.Fatal(err)
			}
			defer pc.Close()
			go func() {
				buf := make([]byte, 65535)
				for {
					n, from, err := pc.ReadFromUDP(buf)
					if err != nil {
						return
					}
					if n < st.ivLen {
						continue
					}
					stream, err := st.newStream(key, buf[:st.ivLen], false)
					if err != nil {
						continue
					}
					plain := make([]byte, n-st.ivLen)
					stream.XORKeyStream(plain, buf[st.ivLen:n])
					br := bytes.NewReader(plain)
					host, port, err := readTrojanAddr(br)
					if err != nil {
						continue
					}
					body := plain[len(plain)-br.Len():]
					hdr, _ := addrHeader(net.JoinHostPort(host, strconv.Itoa(port)))
					iv := make([]byte, st.ivLen)
					_, _ = io.ReadFull(rand.Reader, iv)
					enc, err := st.newStream(key, iv, true)
					if err != nil {
						continue
					}
					resp := make([]byte, st.ivLen, st.ivLen+len(hdr)+len(body))
					copy(resp, iv)
					resp = append(resp, hdr...)
					resp = append(resp, body...)
					enc.XORKeyStream(resp[st.ivLen:], resp[st.ivLen:])
					_, _ = pc.WriteToUDP(resp, from)
				}
			}()

			ob, err := NewSS("t", pc.LocalAddr().String(), name, "pw")
			if err != nil {
				t.Fatal(err)
			}
			sess, err := ob.(*SS).OpenUDP(context.Background())
			if err != nil {
				t.Fatal(err)
			}
			defer sess.Close()
			_ = sess.SetReadDeadline(time.Now().Add(3 * time.Second))
			msg := []byte("udp-stream-ping")
			if err := sess.WriteTo(msg, "1.2.3.4:53"); err != nil {
				t.Fatal(err)
			}
			buf := make([]byte, 2048)
			n, from, err := sess.ReadFrom(buf)
			if err != nil {
				t.Fatal(err)
			}
			if from != "1.2.3.4:53" || string(buf[:n]) != string(msg) {
				t.Fatalf("回包不一致: from=%s payload=%q", from, buf[:n])
			}
		})
	}
}

// 原始 ChaCha20（8 字节 nonce）已知向量：全零 key + 全零 nonce 的首块 keystream。
func TestChaCha8KnownVector(t *testing.T) {
	key := make([]byte, 32)
	nonce := make([]byte, 8)
	s, err := newChaCha8(key, nonce)
	if err != nil {
		t.Fatal(err)
	}
	out := make([]byte, 64)
	s.XORKeyStream(out, make([]byte, 64))
	want := "76b8e0ada0f13d90405d6ae55386bd28bdd219b8a08ded1aa836efcc8b770dc7" +
		"da41597c5157488d7724e03fb8d84a376a43b8f41518a11cc387b669b2ee6586"
	if hex.EncodeToString(out) != want {
		t.Fatalf("keystream 不符合已知向量:\n got %x\nwant %s", out, want)
	}
	// 跨块连续性：第 65 字节起应是下一块
	out2 := make([]byte, 1)
	s.XORKeyStream(out2, []byte{0})
	if out2[0] == out[0] {
		t.Fatal("第二块应与第一块不同")
	}
}
