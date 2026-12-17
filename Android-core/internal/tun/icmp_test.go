package tun

import (
	"bytes"
	"encoding/binary"
	"net/netip"
	"testing"
	"time"
)

func buildTestICMPv4Echo(src, dst netip.Addr, id, seq uint16, payload []byte) []byte {
	b := make([]byte, 20+8+len(payload))
	b[0] = 0x45
	binary.BigEndian.PutUint16(b[2:4], uint16(len(b)))
	b[8] = 64
	b[9] = protoICMP
	s4, d4 := src.As4(), dst.As4()
	copy(b[12:16], s4[:])
	copy(b[16:20], d4[:])
	binary.BigEndian.PutUint16(b[10:12], ^onesSum(b[:20]))
	ic := b[20:]
	ic[0] = icmpEchoRequest4
	binary.BigEndian.PutUint16(ic[4:6], id)
	binary.BigEndian.PutUint16(ic[6:8], seq)
	copy(ic[8:], payload)
	binary.BigEndian.PutUint16(ic[2:4], ^onesSum(ic))
	return b
}

func buildTestICMPv6Echo(src, dst netip.Addr, id, seq uint16, payload []byte) []byte {
	b := make([]byte, 40+8+len(payload))
	b[0] = 0x60
	binary.BigEndian.PutUint16(b[4:6], uint16(8+len(payload)))
	b[6] = protoICMPv6
	b[7] = 64
	s16, d16 := src.As16(), dst.As16()
	copy(b[8:24], s16[:])
	copy(b[24:40], d16[:])
	ic := b[40:]
	ic[0] = icmpEchoRequest6
	binary.BigEndian.PutUint16(ic[4:6], id)
	binary.BigEndian.PutUint16(ic[6:8], seq)
	copy(ic[8:], payload)
	var ph [40]byte
	copy(ph[0:16], s16[:])
	copy(ph[16:32], d16[:])
	binary.BigEndian.PutUint32(ph[32:36], uint32(len(ic)))
	ph[39] = protoICMPv6
	binary.BigEndian.PutUint16(ic[2:4], ^onesSum(ph[:], ic))
	return b
}

func TestBuildICMPEchoReplyV4(t *testing.T) {
	app := netip.MustParseAddr("198.18.0.1")
	peer := netip.MustParseAddr("93.184.216.34")
	for _, payload := range []string{"abcdefgh", "ping!"} { // 偶数与奇数长度都要对
		req := buildTestICMPv4Echo(app, peer, 0x1234, 7, []byte(payload))
		rep := buildICMPEchoReply(req)
		if rep == nil {
			t.Fatalf("payload %q: 应生成 echo reply", payload)
		}
		if len(rep) != len(req) {
			t.Fatalf("长度变化: %d -> %d", len(req), len(rep))
		}
		ic := rep[20:]
		if ic[0] != icmpEchoReply4 || ic[1] != 0 {
			t.Fatalf("类型/代码 = %d/%d，想要 0/0", ic[0], ic[1])
		}
		if onesSum(ic) != 0xffff {
			t.Fatalf("ICMP 校验和自校验失败: sum=%#x", onesSum(ic))
		}
		if ipChecksum(rep[:20]) != 0 {
			t.Fatalf("IPv4 头校验和自校验失败")
		}
		if got := netip.AddrFrom4([4]byte(rep[12:16])); got != peer {
			t.Fatalf("回包源地址 = %s，想要 %s", got, peer)
		}
		if got := netip.AddrFrom4([4]byte(rep[16:20])); got != app {
			t.Fatalf("回包目的地址 = %s，想要 %s", got, app)
		}
		if binary.BigEndian.Uint16(ic[4:6]) != 0x1234 || binary.BigEndian.Uint16(ic[6:8]) != 7 {
			t.Fatalf("id/seq 没保留")
		}
		if !bytes.Equal(ic[8:], []byte(payload)) {
			t.Fatalf("载荷被改: %q", ic[8:])
		}
	}
}

func TestBuildICMPEchoReplyRejectsOthers(t *testing.T) {
	app := netip.MustParseAddr("198.18.0.1")
	peer := netip.MustParseAddr("93.184.216.34")
	req := buildTestICMPv4Echo(app, peer, 1, 1, []byte("x"))

	// Destination Unreachable（type 3）不是 echo request
	notEcho := append([]byte(nil), req...)
	notEcho[20] = 3
	if buildICMPEchoReply(notEcho) != nil {
		t.Fatal("非 echo request 不应回包")
	}
	// 分片
	frag := append([]byte(nil), req...)
	frag[6] |= 0x20 // MF
	if buildICMPEchoReply(frag) != nil {
		t.Fatal("分片包不应回包")
	}
	// 组播目的
	mcast := buildTestICMPv4Echo(app, netip.MustParseAddr("224.0.0.1"), 1, 1, []byte("x"))
	if buildICMPEchoReply(mcast) != nil {
		t.Fatal("组播目的不应回包")
	}
	// 截断：IP 头声称长度比实际长
	trunc := append([]byte(nil), req...)
	binary.BigEndian.PutUint16(trunc[2:4], uint16(len(trunc)+10))
	if buildICMPEchoReply(trunc) != nil {
		t.Fatal("截断包不应回包")
	}
	if buildICMPEchoReply([]byte{0x45}) != nil {
		t.Fatal("过短包不应 panic 或回包")
	}
	// IPv6：非 ICMPv6 next header
	v6 := buildTestICMPv6Echo(netip.MustParseAddr("fd00:1::1"), netip.MustParseAddr("2606:2800:220:1:248:1893:25c8:1946"), 1, 1, []byte("x"))
	v6tcp := append([]byte(nil), v6...)
	v6tcp[6] = protoUDP
	if buildICMPEchoReply(v6tcp) != nil {
		t.Fatal("IPv6 非 ICMPv6 不应回包")
	}
}

func TestBuildICMPEchoReplyV6(t *testing.T) {
	app := netip.MustParseAddr("fd00:1::1")
	peer := netip.MustParseAddr("2606:2800:220:1:248:1893:25c8:1946")
	req := buildTestICMPv6Echo(app, peer, 0xabcd, 3, []byte("ping6-odd"))
	rep := buildICMPEchoReply(req)
	if rep == nil {
		t.Fatal("应生成 ICMPv6 echo reply")
	}
	if len(rep) != len(req) {
		t.Fatalf("长度变化: %d -> %d", len(req), len(rep))
	}
	ic := rep[40:]
	if ic[0] != icmpEchoReply6 || ic[1] != 0 {
		t.Fatalf("类型/代码 = %d/%d，想要 129/0", ic[0], ic[1])
	}
	var ph [40]byte
	copy(ph[0:16], rep[8:24])
	copy(ph[16:32], rep[24:40])
	binary.BigEndian.PutUint32(ph[32:36], uint32(len(ic)))
	ph[39] = protoICMPv6
	if onesSum(ph[:], ic) != 0xffff {
		t.Fatalf("ICMPv6 校验和自校验失败")
	}
	if got := netip.AddrFrom16([16]byte(rep[8:24])); got != peer {
		t.Fatalf("回包源地址 = %s，想要 %s", got, peer)
	}
	if got := netip.AddrFrom16([16]byte(rep[24:40])); got != app {
		t.Fatalf("回包目的地址 = %s，想要 %s", got, app)
	}
	if binary.BigEndian.Uint16(ic[4:6]) != 0xabcd || binary.BigEndian.Uint16(ic[6:8]) != 3 {
		t.Fatalf("id/seq 没保留")
	}
}

// 端到端：把 ping 包喂进 TUN 设备的读循环，设备应直接拿到 echo reply，
// 且不触发任何一次 TCP/UDP 出站拨号。
func TestTunAnswersPingEndToEnd(t *testing.T) {
	h := &fakeHandler{}
	_, dev := startFakeTun(t, h)

	app4 := netip.MustParseAddr("198.18.0.1")
	peer4 := netip.MustParseAddr("93.184.216.34")
	dev.in <- buildTestICMPv4Echo(app4, peer4, 0x11, 1, []byte("e2e-v4"))

	rep := waitPkt(t, dev, 2*time.Second)
	if rep[0]>>4 != 4 || rep[9] != protoICMP {
		t.Fatalf("回包不是 IPv4 ICMP: ver=%d proto=%d", rep[0]>>4, rep[9])
	}
	if rep[20] != icmpEchoReply4 {
		t.Fatalf("回包类型 = %d，想要 echo reply(0)", rep[20])
	}
	if onesSum(rep[20:]) != 0xffff {
		t.Fatalf("回包 ICMP 校验和不对")
	}

	app6 := netip.MustParseAddr("fd00:1::1")
	peer6 := netip.MustParseAddr("2606:2800:220:1:248:1893:25c8:1946")
	dev.in <- buildTestICMPv6Echo(app6, peer6, 0x22, 1, []byte("e2e-v6"))
	rep6 := waitPkt(t, dev, 2*time.Second)
	if rep6[0]>>4 != 6 || rep6[6] != protoICMPv6 || rep6[40] != icmpEchoReply6 {
		t.Fatalf("IPv6 回包不对: ver=%d next=%d type=%d", rep6[0]>>4, rep6[6], rep6[40])
	}

	if h.dialed.Load() != 0 || h.opened.Load() != 0 {
		t.Fatalf("ping 不应触发任何出站拨号: dialed=%d opened=%d", h.dialed.Load(), h.opened.Load())
	}
}
