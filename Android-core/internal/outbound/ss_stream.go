package outbound

import (
	"crypto/aes"
	"crypto/cipher"
	"crypto/md5"
	"crypto/rand"
	"crypto/rc4"
	"encoding/binary"
	"fmt"
	"io"
	"math/bits"
	"net"
	"strings"
	"sync"

	"golang.org/x/crypto/chacha20"
)

// Shadowsocks 旧版流密码（非 AEAD）：aes-*-cfb / aes-*-ctr / chacha20(-ietf) / xchacha20 /
// rc4-md5 / none。流密码没有完整性校验也不分片，只保留给老旧服务端用——AEAD 系列优先。
//
// 线路格式与 AEAD 不同：
//
//	TCP:  [IV(ivLen)][Stream(地址头 + 载荷)]，IV 只出现一次，之后一段流到底
//	UDP:  每个数据报 [IV(ivLen)][Stream(地址头 + 载荷)]，IV 每包随机
type ssStreamSpec struct {
	keyLen int
	ivLen  int
	// newStream 需要区分加/解密方向：CFB 的加密流与解密流不同（反馈的是密文），
	// CTR / ChaCha20 / RC4 两个方向共用同一套 XOR keystream。
	newStream func(key, iv []byte, enc bool) (cipher.Stream, error)
}

func ssStreamSpecOf(name string) (ssStreamSpec, bool) {
	name = strings.ToLower(strings.TrimSpace(name))
	block := func(bits int, ctr bool) ssStreamSpec {
		kl := bits / 8
		return ssStreamSpec{
			keyLen: kl,
			ivLen:  aes.BlockSize,
			newStream: func(key, iv []byte, enc bool) (cipher.Stream, error) {
				c, err := aes.NewCipher(key)
				if err != nil {
					return nil, err
				}
				if ctr {
					return cipher.NewCTR(c, iv), nil
				}
				if enc {
					return cipher.NewCFBEncrypter(c, iv), nil
				}
				return cipher.NewCFBDecrypter(c, iv), nil
			},
		}
	}
	aeadStream := func(ivLen int) ssStreamSpec {
		return ssStreamSpec{
			keyLen: 32,
			ivLen:  ivLen,
			newStream: func(key, iv []byte, _ bool) (cipher.Stream, error) {
				return chacha20.NewUnauthenticatedCipher(key, iv)
			},
		}
	}
	switch name {
	case "aes-128-cfb":
		return block(128, false), true
	case "aes-192-cfb":
		return block(192, false), true
	case "aes-256-cfb":
		return block(256, false), true
	case "aes-128-ctr":
		return block(128, true), true
	case "aes-192-ctr":
		return block(192, true), true
	case "aes-256-ctr":
		return block(256, true), true
	case "chacha20-ietf":
		return aeadStream(12), true
	case "xchacha20":
		return aeadStream(24), true
	case "chacha20":
		// 原始 ChaCha20：8 字节 nonce + 64 位计数器，x/crypto 不提供，这里自带实现
		return ssStreamSpec{
			keyLen: 32,
			ivLen:  8,
			newStream: func(key, iv []byte, _ bool) (cipher.Stream, error) {
				return newChaCha8(key, iv)
			},
		}, true
	case "rc4-md5":
		return ssStreamSpec{
			keyLen: 16,
			ivLen:  16,
			newStream: func(key, iv []byte, _ bool) (cipher.Stream, error) {
				h := md5.New()
				h.Write(key)
				h.Write(iv)
				return rc4.NewCipher(h.Sum(nil))
			},
		}, true
	case "none", "plain":
		return ssStreamSpec{
			keyLen: 0,
			ivLen:  0,
			newStream: func(_, _ []byte, _ bool) (cipher.Stream, error) {
				return nopStream{}, nil
			},
		}, true
	}
	return ssStreamSpec{}, false
}

type nopStream struct{}

func (nopStream) XORKeyStream(dst, src []byte) { copy(dst, src) }

// ssStreamConn 是流密码模式下的 SS 连接。
type ssStreamConn struct {
	net.Conn
	spec *ssStreamSpec
	key  []byte

	wMu  sync.Mutex
	wEnc cipher.Stream
	wbuf []byte

	rMu  sync.Mutex
	rDec cipher.Stream
}

func newSSStreamConn(c net.Conn, spec *ssStreamSpec, key []byte) *ssStreamConn {
	return &ssStreamConn{Conn: c, spec: spec, key: key}
}

func (c *ssStreamConn) Write(p []byte) (int, error) {
	c.wMu.Lock()
	defer c.wMu.Unlock()
	if c.wEnc == nil {
		iv := make([]byte, c.spec.ivLen)
		if _, err := io.ReadFull(rand.Reader, iv); err != nil {
			return 0, err
		}
		st, err := c.spec.newStream(c.key, iv, true)
		if err != nil {
			return 0, err
		}
		if len(iv) > 0 {
			if err := writeFull(c.Conn, iv); err != nil {
				return 0, err
			}
		}
		c.wEnc = st
	}
	if cap(c.wbuf) < len(p) {
		c.wbuf = make([]byte, len(p))
	}
	out := c.wbuf[:len(p)]
	c.wEnc.XORKeyStream(out, p)
	if err := writeFull(c.Conn, out); err != nil {
		return 0, err
	}
	return len(p), nil
}

func (c *ssStreamConn) Read(p []byte) (int, error) {
	c.rMu.Lock()
	defer c.rMu.Unlock()
	if c.rDec == nil {
		iv := make([]byte, c.spec.ivLen)
		if _, err := io.ReadFull(c.Conn, iv); err != nil {
			return 0, err
		}
		st, err := c.spec.newStream(c.key, iv, false)
		if err != nil {
			return 0, err
		}
		c.rDec = st
	}
	n, err := c.Conn.Read(p)
	if n > 0 {
		c.rDec.XORKeyStream(p[:n], p[:n])
	}
	return n, err
}

// ---- 原始 ChaCha20（8 字节 nonce） ----

// chacha8Stream 实现 DJB 原始 ChaCha20：状态里 64 位计数器占 word12/13，
// 64 位 nonce 占 word14/15（与 IETF 的 32 位计数器 + 96 位 nonce 布局不同）。
type chacha8Stream struct {
	key     [8]uint32
	nonce   [2]uint32
	counter uint64
	buf     [64]byte
	pos     int
}

func newChaCha8(key, nonce []byte) (*chacha8Stream, error) {
	if len(key) != 32 || len(nonce) != 8 {
		return nil, fmt.Errorf("chacha20: key 需 32 字节、nonce 需 8 字节")
	}
	s := &chacha8Stream{pos: 64}
	for i := 0; i < 8; i++ {
		s.key[i] = binary.LittleEndian.Uint32(key[i*4:])
	}
	s.nonce[0] = binary.LittleEndian.Uint32(nonce[0:])
	s.nonce[1] = binary.LittleEndian.Uint32(nonce[4:])
	return s, nil
}

func (s *chacha8Stream) refill() {
	var st [16]uint32
	st[0], st[1], st[2], st[3] = 0x61707865, 0x3320646e, 0x79622d32, 0x6b206574
	copy(st[4:12], s.key[:])
	st[12] = uint32(s.counter)
	st[13] = uint32(s.counter >> 32)
	st[14], st[15] = s.nonce[0], s.nonce[1]
	x := st
	for i := 0; i < 10; i++ {
		// 列轮
		qr(&x[0], &x[4], &x[8], &x[12])
		qr(&x[1], &x[5], &x[9], &x[13])
		qr(&x[2], &x[6], &x[10], &x[14])
		qr(&x[3], &x[7], &x[11], &x[15])
		// 对角轮
		qr(&x[0], &x[5], &x[10], &x[15])
		qr(&x[1], &x[6], &x[11], &x[12])
		qr(&x[2], &x[7], &x[8], &x[13])
		qr(&x[3], &x[4], &x[9], &x[14])
	}
	for i := 0; i < 16; i++ {
		binary.LittleEndian.PutUint32(s.buf[i*4:], x[i]+st[i])
	}
	s.counter++
	s.pos = 0
}

func qr(a, b, c, d *uint32) {
	*a += *b
	*d = bits.RotateLeft32(*d^*a, 16)
	*c += *d
	*b = bits.RotateLeft32(*b^*c, 12)
	*a += *b
	*d = bits.RotateLeft32(*d^*a, 8)
	*c += *d
	*b = bits.RotateLeft32(*b^*c, 7)
}

func (s *chacha8Stream) XORKeyStream(dst, src []byte) {
	for i := 0; i < len(src); i++ {
		if s.pos >= 64 {
			s.refill()
		}
		dst[i] = src[i] ^ s.buf[s.pos]
		s.pos++
	}
}
