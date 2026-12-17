// ICMP / ICMPv6 Echo（ping）应答。
//
// gVisor 的 netstack 不替我们回 ping：ICMP 协议栈要在网卡上创建 endpoint 才能处理，
// 而 TUN 里绝大多数 ping 只是应用/网络诊断在测连通性，不值得为它拉一条完整
// ICMP endpoint。直接在原始 IP 包上做"类型 8→0 / 128→129、交换源目地址、重算校验和"
// 是最省的处理方式，效果和 mihomo / sing-box 的 TUN 一样：ping 任何走隧道的地址都通。
//
// 只处理最常见的两种形态：
//   - IPv4：协议号 1、非分片（MF=0 且片偏移=0）、类型 8 代码 0；
//   - IPv6：紧接基本头（无扩展头）的 ICMPv6（next header 58）、类型 128 代码 0。
//
// 带扩展头/分片的包交回 netstack 或丢弃（ping 包几乎不会带扩展头）。
package tun

import (
	"encoding/binary"
	"net/netip"
)

const (
	protoICMP   = 1
	protoICMPv6 = 58

	icmpEchoRequest4 = 8
	icmpEchoReply4   = 0
	icmpEchoRequest6 = 128
	icmpEchoReply6   = 129
)

// buildICMPEchoReply 尝试把 TUN 读到的原始 IP 包当成 Echo Request 造出 Echo Reply。
// 不是处理范围内的包返回 nil（调用方继续原有路径）。
func buildICMPEchoReply(pkt []byte) []byte {
	if len(pkt) < 20 {
		return nil
	}
	switch pkt[0] >> 4 {
	case 4:
		ihl := int(pkt[0]&0x0f) * 4
		if ihl < 20 || len(pkt) < ihl+8 || pkt[9] != protoICMP {
			return nil
		}
		// MF 置位或片偏移非 0：分片 ping（超大包）不接
		if binary.BigEndian.Uint16(pkt[6:8])&0x3fff != 0 {
			return nil
		}
		total := int(binary.BigEndian.Uint16(pkt[2:4]))
		if total < ihl+8 || total > len(pkt) {
			return nil
		}
		icmp := pkt[ihl:total]
		if icmp[0] != icmpEchoRequest4 || icmp[1] != 0 {
			return nil
		}
		dst := netip.AddrFrom4([4]byte(pkt[16:20]))
		if badDest(dst) {
			return nil
		}
		rep := make([]byte, total)
		copy(rep, pkt[:total])
		// 源/目的互换：对端是 93.184.216.34，回包就是 "来自 93.184.216.34 的 echo reply"
		copy(rep[12:16], pkt[16:20])
		copy(rep[16:20], pkt[12:16])
		rep[ihl] = icmpEchoReply4
		rep[ihl+2], rep[ihl+3] = 0, 0
		binary.BigEndian.PutUint16(rep[ihl+2:ihl+4], ^onesSum(rep[ihl:total]))
		// IPv4 头校验和：只交换了源/目的两个 16 位字，反码和不变，原校验和仍然有效。
		return rep

	case 6:
		if len(pkt) < 48 || pkt[6] != protoICMPv6 {
			return nil
		}
		plen := int(binary.BigEndian.Uint16(pkt[4:6]))
		if plen < 8 || 40+plen > len(pkt) {
			return nil
		}
		icmp := pkt[40 : 40+plen]
		if icmp[0] != icmpEchoRequest6 || icmp[1] != 0 {
			return nil
		}
		dst := netip.AddrFrom16([16]byte(pkt[24:40]))
		if badDest(dst) {
			return nil
		}
		rep := make([]byte, 40+plen)
		copy(rep, pkt[:40+plen])
		copy(rep[8:24], pkt[24:40])
		copy(rep[24:40], pkt[8:24])
		rep[40] = icmpEchoReply6
		rep[42], rep[43] = 0, 0
		// ICMPv6 校验和必带伪头部：src(16) + dst(16) + 上层长度(4) + 0(3) + next(1=58)
		var ph [40]byte
		copy(ph[0:16], rep[8:24])
		copy(ph[16:32], rep[24:40])
		binary.BigEndian.PutUint32(ph[32:36], uint32(plen))
		ph[39] = protoICMPv6
		cs := ^onesSum(ph[:], rep[40:40+plen])
		if cs == 0 {
			cs = 0xffff
		}
		binary.BigEndian.PutUint16(rep[42:44], cs)
		return rep
	}
	return nil
}
