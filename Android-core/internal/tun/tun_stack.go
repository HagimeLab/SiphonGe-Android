// 设备 → gVisor netstack → Handler 的数据面。
//
// 这份文件不带 build tag，也不认识任何操作系统：device 由外部 fd 提供（见 tun_fd.go），
// 系统层配置（路由、DNS、网卡绑定）由平台层负责。内核只管建栈、转发、名额与缓冲。
package tun

import (
	"context"
	"fmt"
	"net"
	"net/netip"
	"os"
	"sort"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/HagimeLab/SiphonGe/internal/netx"
	"github.com/HagimeLab/SiphonGe/internal/sniff"
	"gvisor.dev/gvisor/pkg/buffer"
	"gvisor.dev/gvisor/pkg/tcpip"
	"gvisor.dev/gvisor/pkg/tcpip/adapters/gonet"
	"gvisor.dev/gvisor/pkg/tcpip/header"
	"gvisor.dev/gvisor/pkg/tcpip/link/channel"
	"gvisor.dev/gvisor/pkg/tcpip/network/ipv4"
	"gvisor.dev/gvisor/pkg/tcpip/network/ipv6"
	"gvisor.dev/gvisor/pkg/tcpip/stack"
	"gvisor.dev/gvisor/pkg/tcpip/transport/tcp"
	"gvisor.dev/gvisor/pkg/tcpip/transport/udp"
	"gvisor.dev/gvisor/pkg/waiter"
)

// sniffBufPool 给首包嗅探用的缓冲：每个被嗅探的连接取一次，2KB 够装下
// 带 SNI 的 ClientHello 与常见 HTTP 请求头，避免每次连接都新分配。
var sniffBufPool = sync.Pool{New: func() any {
	b := make([]byte, 2048)
	return &b
}}

// newTun 建好共享状态（含 fake-ip 池），不碰设备也不建栈 —— 两者留给平台各做各的：
// Windows 要先配地址/路由，Android 只需 startNetstack。
func newTun(cfg Config, h Handler, dev device) *Tun {
	cfg.fill()
	ctx, cancel := context.WithCancel(context.Background())
	t := &Tun{
		cfg:       cfg,
		dev:       dev,
		h:         h,
		done:      make(chan struct{}),
		ctx:       ctx,
		cancel:    cancel,
		pendingHS: make(map[*waiter.Queue]struct{}),
		conns:     make(map[net.Conn]struct{}),
		dstCount:  make(map[netip.AddrPort]int64, 256),
	}
	if a, err := netip.ParseAddr(cfg.Addr); err == nil {
		t.addr = a
		t.subnet = netip.PrefixFrom(a, cfg.PrefixLen)
	}
	if cfg.FakeIP {
		pfx, err := netip.ParsePrefix(cfg.FakeIPRange)
		if err != nil {
			cfg.Logf("[TUN] fake-ip 网段 %q 非法，回退 198.19.0.0/16", cfg.FakeIPRange)
			pfx = netip.MustParsePrefix("198.19.0.0/16")
		}
		if pfx.Overlaps(netip.PrefixFrom(netip.MustParseAddr(cfg.Addr), cfg.PrefixLen)) {
			cfg.Logf("[TUN] fake-ip 网段 %s 与 TUN 网段重叠，已改用 198.19.0.0/16", pfx)
			pfx = netip.MustParsePrefix("198.19.0.0/16")
		}
		t.fake = newFakePool(pfx)
		cfg.Logf("[TUN] fake-ip 已启用：%s（域名规则在 TUN 路径上生效）", pfx)
	}
	// 真 Full-Cone：非 DNS 的 UDP 走包级 NAT（见 udp_nat.go）。
	if !cfg.UDPNetstack {
		t.nat = newUDPNat(t)
	}
	return t
}

// startNetstack 建栈并挂上收发包循环；Verbose 时另起统计协程。
func (t *Tun) startNetstack() error {
	if err := t.startStack(); err != nil {
		return err
	}
	if t.cfg.Verbose {
		t.wg.Add(1)
		go func() {
			defer t.wg.Done()
			tk := time.NewTicker(10 * time.Second)
			defer tk.Stop()
			for {
				select {
				case <-t.done:
					return
				case <-tk.C:
					tl, ul, td, ud := t.Stats()
					t.cfg.Logf("[TUN 统计] tcp=%d udp=%d 丢弃 tcp=%d udp=%d 本地丢弃=%d DNS 命中/隧道/直连=%d/%d/%d 假IP合成=%d self旁路=%d 池=%d RST出=%d 重点目标: %s",
						tl, ul, td, ud, atomic.LoadInt64(&t.localDrop),
						atomic.LoadInt64(&t.dnsHit), atomic.LoadInt64(&t.dnsProxyOK), atomic.LoadInt64(&t.dnsDirectHit),
						atomic.LoadInt64(&t.fakeHit), atomic.LoadInt64(&t.selfBypass), t.fakeLen(), atomic.LoadInt64(&t.rstOut),
						strings.Join(t.topDst(5), " "))
				}
			}
		}()
	}
	return nil
}

func (t *Tun) topDst(n int) []string {
	t.dstMu.Lock()
	type kv struct {
		k netip.AddrPort
		v int64
	}
	all := make([]kv, 0, len(t.dstCount))
	for k, v := range t.dstCount {
		all = append(all, kv{k, v})
	}
	t.dstMu.Unlock()
	sort.Slice(all, func(i, j int) bool { return all[i].v > all[j].v })
	out := make([]string, 0, n)
	for i := 0; i < len(all) && i < n; i++ {
		out = append(out, fmt.Sprintf("%s×%d", all[i].k.String(), all[i].v))
	}
	return out
}

// ---------- netstack ----------

func (t *Tun) startStack() error {
	ep := channel.New(1024, uint32(t.cfg.MTU), "")
	t.ep = ep

	st := stack.New(stack.Options{
		NetworkProtocols: []stack.NetworkProtocolFactory{
			ipv4.NewProtocol,
			ipv6.NewProtocol,
		},
		TransportProtocols: []stack.TransportProtocolFactory{
			// 必须用 NewProtocolCUBIC：tcp.NewProtocol 是 reno，丢一个包 cwnd 直接减半、
			// 恢复走 slow start 的加性增长；跨境链路丢包常见，reno 单流吞吐能差一半。
			// CUBIC 是 Linux 默认算法，也是 mihomo/Clash 客户端侧的标准行为。
			tcp.NewProtocolCUBIC,
			udp.NewProtocol,
		},
	})
	t.st = st

	// TCP 调优：gvisor 默认接收缓冲 1MB 且不做缓冲调制，跨境高延迟链路上
	// 单连接吞吐会被窗口卡在 30Mbps 上下（1MB / RTT），4K 视频刚好卡在边缘。
	// 这里开 SACK + 收缓冲调制，并把收发缓冲上限抬到 8MB，让窗口跟着 BDP 长。
	sack := tcpip.TCPSACKEnabled(true)
	moderate := tcpip.TCPModerateReceiveBufferOption(true)
	rcvRange := tcpip.TCPReceiveBufferSizeRangeOption{
		Min:     4 << 10,
		Default: 256 << 10,
		Max:     8 << 20,
	}
	sndRange := tcpip.TCPSendBufferSizeRangeOption{
		Min:     4 << 10,
		Default: 256 << 10,
		Max:     8 << 20,
	}
	_ = st.SetTransportProtocolOption(tcp.ProtocolNumber, &sack)
	_ = st.SetTransportProtocolOption(tcp.ProtocolNumber, &moderate)
	_ = st.SetTransportProtocolOption(tcp.ProtocolNumber, &rcvRange)
	_ = st.SetTransportProtocolOption(tcp.ProtocolNumber, &sndRange)

	const nicID = tcpip.NICID(1)
	if err := st.CreateNIC(nicID, ep); err != nil {
		return fmt.Errorf("netstack 建网卡失败: %v", err)
	}
	// 允许网卡"假装"拥有任意地址：TUN 收到的包目的地址就是真实目标，不可能逐个 AddProtocolAddress
	st.SetSpoofing(nicID, true)
	st.SetPromiscuousMode(nicID, true)

	addr, err := netip.ParsePrefix(fmt.Sprintf("%s/%d", t.cfg.Addr, t.cfg.PrefixLen))
	if err != nil {
		return fmt.Errorf("网卡地址非法: %w", err)
	}
	t.subnet = addr.Masked()
	protoAddr := tcpip.AddrFromSlice(addr.Masked().Addr().AsSlice())
	if err := st.AddProtocolAddress(nicID, tcpip.ProtocolAddress{
		Protocol: header.IPv4ProtocolNumber,
		AddressWithPrefix: tcpip.AddressWithPrefix{
			Address:   protoAddr,
			PrefixLen: t.cfg.PrefixLen,
		},
	}, stack.AddressProperties{}); err != nil {
		return fmt.Errorf("netstack 配地址失败: %v", err)
	}

	routes := []tcpip.Route{{Destination: header.IPv4EmptySubnet, NIC: nicID}}
	if t.cfg.IPv6 {
		routes = append(routes, tcpip.Route{Destination: header.IPv6EmptySubnet, NIC: nicID})
	}
	st.SetRouteTable(routes)

	// TCP：每个进来的 SYN 生成一个 ForwarderRequest，我们把它变成一个 net.Conn。
	// 目的地址先解析一次（非法目标直接 RST，别占名额也别起协程），随请求带下去。
	// rcvWnd 给满 8MB（默认只有 1MB）：NewForwarder 会用 SetReceiveBufferSize
	// 把这值直接写进每个 accept 出来的连接并关掉自动调参（RcvAutoParams.Disabled），
	// 所以这个数就是单连接接收窗口的硬上限 —— 4MB 在 300ms 跨境 RTT 下只能撑到
	// ~105Mbps（4MB/0.3s），实测单流正好卡在 100Mbps 上下。抬到和
	// TCPReceiveBufferSizeRangeOption.Max 一样的 8MB 才不浪费这条链路。
	// maxInFlight 与 MaxTCP 对齐，否则第 1025 条并发连接会被直接 RST。
	tcpFwd := tcp.NewForwarder(st, 8<<20, t.cfg.MaxTCP, func(r *tcp.ForwarderRequest) {
		dst := t.dstOf(r.ID())
		if !dst.IsValid() {
			r.Complete(true)
			return
		}
		if !t.acquireTCP() {
			r.Complete(true)
			return
		}
		go t.handleTCP(r, dst)
	})
	st.SetTransportProtocolHandler(tcp.ProtocolNumber, tcpFwd.HandlePacket)

	// UDP：同样按五元组建端点，每个端点当一个"到某目标的私有 socket"。
	// DNS(53) 走自己的缓存/限流通道，不占 UDP 会话名额。
	// 目的地址在这里只解析一次、随协程带下去：组播/广播（mDNS 5353、SSDP 1900、LLMNR 5355）
	// 是持续背景流量，别为它们起空转协程，也别让 localDrop 被计两遍。
	udpFwd := udp.NewForwarder(st, func(r *udp.ForwarderRequest) {
		dst := t.dstOf(r.ID())
		if !dst.IsValid() {
			return
		}
		if !t.dnsHijacked(dst) && !t.acquireUDP() {
			return
		}
		go t.handleUDP(r, dst)
	})
	st.SetTransportProtocolHandler(udp.ProtocolNumber, udpFwd.HandlePacket)

	// 把 TUN 设备的包灌进 netstack。
	//
	// 设备缓冲是复用的，而 netstack 会长期持有 payload（TCP 重传队列），
	// 所以每个包必须复制一份。复制用的缓冲走 sync.Pool：gVisor 的
	// PacketBufferOptions.OnRelease 在最后一个引用释放时回调，正好把数组还回去。
	// 池容量按 MTU 固定，读缓冲区也是 MTU 大小，所以 sz 不会超。
	//
	// 读循环按"设备代"启动：Android 换网时换 fd 会关掉旧设备，旧循环拿到错误后
	// 发现代已变就安静退出，不会被当成"设备坏了"。写循环只有一条，每包现取
	// 当前设备——换 fd 瞬间的包写进新设备，不会扔进已关的旧 fd。
	gen, dev := t.takeDev()
	t.devMu.Lock()
	t.readDone = t.startReadLoop(dev, gen)
	t.devMu.Unlock()

	t.writeDone = make(chan struct{})
	go func() {
		defer close(t.writeDone)
		t.writeLoop()
	}()
	return nil
}

// takeDev 取当前设备与代。
func (t *Tun) takeDev() (uint64, device) {
	t.devMu.RLock()
	defer t.devMu.RUnlock()
	return t.devGen.Load(), t.dev
}

// currentDev 取当前设备；关闭后为 nil。
func (t *Tun) currentDev() device {
	t.devMu.RLock()
	d := t.dev
	t.devMu.RUnlock()
	return d
}

// startReadLoop 起一条读循环，返回它的退出信号。dev 为 nil（已关）时返回 nil。
// 返回的 channel 在循环真正 return 后关闭：换设备要能等到它退出。
func (t *Tun) startReadLoop(dev device, gen uint64) chan struct{} {
	if dev == nil {
		return nil
	}
	exited := make(chan struct{})
	// 池里每个对象自带 OnRelease 闭包（建池时绑定一次）。以前是每个包现写一个
	// 闭包 `func(){ *bp = data[:0]; pktPool.Put(bp) }`，它捕获了 bp/data/pktPool，
	// 每个包都要在堆上分配一个闭包对象；每秒几千个包时就是持续的短命小对象。
	// 把闭包固化在池对象上，Get/Put 路径就完全零分配。
	type pktBuf struct {
		b   []byte
		rel func()
	}
	pktPool := &sync.Pool{}
	pktPool.New = func() any {
		p := &pktBuf{b: make([]byte, t.cfg.MTU)}
		p.rel = func() {
			p.b = p.b[:0]
			pktPool.Put(p)
		}
		return p
	}
	go func() {
		defer close(exited)
		bufs := make([][]byte, 32)
		sizes := make([]int, 32)
		b := make([]byte, 32*t.cfg.MTU)
		// Write 走接口，切片字面量会逃逸成每包一次分配；ICMP 回包复用同一块。
		writeVec := make([][]byte, 1)
		for i := range bufs {
			bufs[i] = b[i*t.cfg.MTU : (i+1)*t.cfg.MTU]
		}
		for {
			n, err := dev.Read(bufs, sizes, 0)
			if err != nil {
				select {
				case <-t.done:
				default:
					// 代没变 = 真正的设备故障；代变了 = 我们自己关的旧设备，安静退出
					if t.devGen.Load() == gen {
						t.logf("[TUN] 读设备失败，退出收包循环: %v", err)
					}
				}
				return
			}
			for i := 0; i < n; i++ {
				sz := sizes[i]
				if sz == 0 {
					continue
				}
				var proto tcpip.NetworkProtocolNumber
				switch bufs[i][0] >> 4 {
				case 4:
					proto = header.IPv4ProtocolNumber
				case 6:
					proto = header.IPv6ProtocolNumber
				default:
					continue
				}
				// ping（ICMP/ICMPv6 Echo）在 netstack 外面直接回：gVisor 没注册 ICMP 端点，
				// 不接的话 `ping` 走 TUN 全丢包。回包直接写当前设备，不进 netstack。
				if rep := buildICMPEchoReply(bufs[i][:sz]); rep != nil {
					if d := t.currentDev(); d != nil {
						writeVec[0] = rep
						_, _ = d.Write(writeVec, 0)
					}
					continue
				}
				// 非 DNS 的 UDP 走包级 NAT（真 Full-Cone）：不经过 netstack 的五元组端点，
				// 这样远端从任意地址回包都能交回应用。:53 仍交给 netstack（劫持/缓存/fake-ip）。
				if proto == header.IPv4ProtocolNumber || proto == header.IPv6ProtocolNumber {
					if t.fastUDP(bufs[i][:sz]) {
						continue
					}
				}
				pb := pktPool.Get().(*pktBuf)
				data := pb.b[:sz]
				copy(data, bufs[i][:sz])
				pb.b = data
				pkt := buffer.MakeWithData(data)
				pkb := stack.NewPacketBuffer(stack.PacketBufferOptions{
					Payload:   pkt,
					OnRelease: pb.rel,
				})
				t.ep.InjectInbound(proto, pkb)
				pkb.DecRef()
			}
		}
	}()
	return exited
}

// writeLoop 把 netstack 的回包写回"当前"设备。AsSlices 可能给出多段，
// 拼进一块复用的暂存区（dev.Write 会拷进环形缓冲，只在这一轮有效）。
func (t *Tun) writeLoop() {
	var scratch []byte
	// 复用的单元素切片头：否则 dev.Write 的接口调用会让 [][]byte{scratch}
	// 每包逃逸一次（下行 TCP/UDP 的高频热路径）。
	writeVec := make([][]byte, 1)
	for {
		pkt := t.ep.ReadContext(context.Background())
		if pkt == nil {
			select {
			case <-t.done:
				return
			default:
				continue
			}
		}
		slices := pkt.AsSlices()
		var data []byte
		switch len(slices) {
		case 0:
		case 1:
			// 单段直接写，不拷进 scratch；pkt 在 dev.Write 返回后才 DecRef。
			data = slices[0]
		default:
			scratch = scratch[:0]
			for _, s := range slices {
				scratch = append(scratch, s...)
			}
			data = scratch
		}
		dev := t.currentDev()
		if len(data) > 0 && dev != nil {
			countPktFlags(t, data)
			writeVec[0] = data
			if _, err := dev.Write(writeVec, 0); err != nil {
				select {
				case <-t.done:
					pkt.DecRef()
					return
				default:
				}
			}
		}
		pkt.DecRef()
	}
}

// countPktFlags 统计发往应用的 TCP RST 数量。
// 用途：排查"规则拒绝了但客户端要等 2 秒才收到 refused"。
// rstOut=0 说明 netstack 根本没发出来；rstOut 涨得很快而客户端还在等，说明包发出去了但被客户端忽略。
func countPktFlags(t *Tun, pkt []byte) {
	if len(pkt) < 20 || pkt[0]>>4 != 4 || pkt[9] != 6 {
		return
	}
	off := int(pkt[0]&0x0f) * 4
	if len(pkt) < off+14 {
		return
	}
	if pkt[off+13]&0x04 != 0 {
		n := atomic.AddInt64(&t.rstOut, 1)
		if dumpPkt && n <= 10 {
			lim := len(pkt)
			if lim > 60 {
				lim = 60
			}
			t.logf("[TUN RST] %x", pkt[:lim])
		}
	}
}

var dumpPkt = os.Getenv("PV_TUN_PKT") != ""

// dstOf 取"应用要访问的目的地"。// 坑：在 tcp/udp Forwarder 里，ID().LocalAddress 才是目的地址（服务端），
// RemoteAddress 是发起方的地址（本机 TUN 上的 198.18.0.1:临时端口）。
// 写反的后果不是报错，而是自己拨自己 → 回环进 TUN → 无限递归 + 应用傻等。
// srcOf 取这条连接的源地址（应用侧），只给连接追踪展示用。
// gVisor 的 ForwarderRequest 里，目的地址在 LocalAddress/LocalPort，源在 RemoteAddress/RemotePort。
func (t *Tun) srcOf(id stack.TransportEndpointID) netip.AddrPort {
	ip, ok := netip.AddrFromSlice(id.RemoteAddress.AsSlice())
	if !ok {
		return netip.AddrPort{}
	}
	return netip.AddrPortFrom(ip.Unmap(), id.RemotePort)
}

func (t *Tun) dstOf(id stack.TransportEndpointID) netip.AddrPort {
	ip, ok := netip.AddrFromSlice(id.LocalAddress.AsSlice())
	if !ok {
		return netip.AddrPort{}
	}
	a := netip.AddrPortFrom(ip.Unmap(), id.LocalPort)
	if badDest(a.Addr()) {
		atomic.AddInt64(&t.localDrop, 1)
		return netip.AddrPort{}
	}
	if a.Addr() == t.addr {
		// 目的地址就是 TUN 自己：拒绝，避免包被原路写回形成自环
		return netip.AddrPort{}
	}
	return a
}

// badDest 判断这个目的地址该不该被代理。
// 实测教训：Windows 的 mDNS(5353) / SSDP(1900) / LLMNR(5355) 是持续组播，
// 每条都会在 TUN 里开一个 UDP 会话且会话数秒级增长，512 的并发上限几秒钟就被吃满，
// 吃满之后连正常的 DNS 都排不进来。组播/广播/链路本地一律不接管。
func badDest(ip netip.Addr) bool {
	if !ip.IsValid() || ip.IsUnspecified() || ip.IsLoopback() ||
		ip.IsLinkLocalUnicast() || ip.IsLinkLocalMulticast() || ip.IsMulticast() {
		return true
	}
	return ip == netip.AddrFrom4([4]byte{255, 255, 255, 255})
}

func (t *Tun) inSubnet(ip netip.Addr) bool {
	if !ip.IsValid() {
		return false
	}
	return t.subnet.Contains(ip)
}

// hostOf 用假 IP 反查域名；没开 fake-ip 或不是假 IP 就返回空串。
func (t *Tun) hostOf(dst netip.AddrPort) string {
	if t.fake == nil {
		return ""
	}
	h, _ := t.fake.Lookup(dst.Addr())
	return h
}

// fakeLen 池里已分配多少个域名（没开 fake-ip 就是 0）。
func (t *Tun) fakeLen() int {
	if t.fake == nil {
		return 0
	}
	return t.fake.Len()
}

// FakeIPEnabled 表示这次 TUN 是否带 fake-ip 池（配置里 fake-ip 关掉时就没有）。
func (t *Tun) FakeIPEnabled() bool { return t.fake != nil }

// FlushFakeIP 清空 fake-ip 映射，返回清掉的条数（没开 fake-ip 返回 0）。
// 面板的 POST /cache/fakeip/flush 与 PATCH /configs 里重建快照以外的场景都走它。
func (t *Tun) FlushFakeIP() int {
	if t.fake == nil {
		return 0
	}
	return t.fake.Flush()
}

// perDstAcquire 给某个目的 IP 记一个 UDP 会话额度；超过上限就拒绝。
// 实测：国内 App 的 QUIC 在校园网里连不通时，10 秒内对同一个 112.47.x.x:443
// 会开出 2000+ 个 5 元组（每个源端口一个会话），不按目的 IP 限流，
// 单个目标就能把整张 UDP 表吃满，把别的应用的正常 UDP 全挤掉。
func (t *Tun) perDstAcquire(ip netip.Addr) bool {
	max := t.cfg.MaxUDPPer
	if max <= 0 {
		max = 64
	}
	t.perMu.Lock()
	defer t.perMu.Unlock()
	if t.perDst == nil {
		t.perDst = make(map[netip.Addr]int, 64)
	}
	if t.perDst[ip] >= max {
		return false
	}
	t.perDst[ip]++
	return true
}

func (t *Tun) perDstRelease(ip netip.Addr) {
	t.perMu.Lock()
	defer t.perMu.Unlock()
	if n := t.perDst[ip]; n > 1 {
		t.perDst[ip] = n - 1
	} else {
		delete(t.perDst, ip)
	}
}

// addrOf 生成给下游用的目标地址：有域名就用域名，否则用 IP:端口。
func (t *Tun) addrOf(dst netip.AddrPort, host string) string {
	if host != "" {
		return net.JoinHostPort(host, strconv.Itoa(int(dst.Port())))
	}
	return dst.String()
}

// targetOf 是实际要发给下层的目标。
// byHost 由调用方判定：嗅探/反查得到的域名受 sniffer.override-destination
// （叠加 skip-domain / force-domain）支配，为假时仍拨原始 dst IP，域名只用于规则分流；
// fake-ip 反查出来的域名必须为真（假 IP 根本拨不出去）。
func (t *Tun) targetOf(dst netip.AddrPort, host string, byHost bool) string {
	if byHost && host != "" {
		return net.JoinHostPort(host, strconv.Itoa(int(dst.Port())))
	}
	return dst.String()
}

// acquireTCP 在起协程之前占一个并发名额；超限直接返回 false（调用方回 RST）。
func (t *Tun) acquireTCP() bool {
	if n := atomic.AddInt64(&t.tcpLive, 1); n > int64(t.cfg.MaxTCP) {
		atomic.AddInt64(&t.tcpLive, -1)
		atomic.AddInt64(&t.tcpDrop, 1)
		return false
	}
	return true
}

// acquireUDP 同上，作用于非 DNS 的 UDP 会话。
func (t *Tun) acquireUDP() bool {
	if n := atomic.AddInt64(&t.udpLive, 1); n > int64(t.cfg.MaxUDP) {
		atomic.AddInt64(&t.udpLive, -1)
		atomic.AddInt64(&t.udpDrop, 1)
		return false
	}
	return true
}

// dnsHijacked 判断这个目的地址是否该走内置 DNS（:53 UDP/TCP）。
// 关掉劫持（DNSHijackOff）后 :53 按普通流量处理，两端的名额计数才与转发路径一致。
func (t *Tun) dnsHijacked(dst netip.AddrPort) bool {
	return dst.Port() == 53 && !t.cfg.DNSHijackOff
}

// handleTCP 的 dst 由 forwarder 回调解析后带入（非法目标在回调里已经 RST 掉）。
func (t *Tun) handleTCP(r *tcp.ForwarderRequest, dst netip.AddrPort) {
	// 名额已由 forwarder 回调在起协程前占好，这里只负责归还。
	defer atomic.AddInt64(&t.tcpLive, -1)
	t.noteDst(dst)
	host := t.hostOf(dst)

	// TCP 上的 DNS（客户端 UDP 被丢/超时后的自动回退）必须和 UDP 走同一条应答路径。
	// 放在嗅探和拨号之前：这条连接的目的地就是 DNS 服务器，拨出去只会绕过 fake-ip。
	if t.dnsHijacked(dst) {
		t.handleTCPDNS(r, dst)
		return
	}
	// 顺序很重要：先建端点把连接接住，再嗅探、再拨号。
	// 旧顺序是"先拨号再建端点"，那时客户端首包还没人读，嗅探无从下手。
	//
	// src 必须在 Complete 之前取：Complete 之后 ForwarderRequest 就被回收了，
	// 再调 r.ID() 直接空指针 panic（契约测试踩出来的）。
	src := t.srcOf(r.ID())
	var wq waiter.Queue
	if !t.beginHandshake(&wq) {
		r.Complete(true)
		return
	}
	ep, gerr := r.CreateEndpoint(&wq)
	t.endHandshake(&wq)
	if gerr != nil {
		r.Complete(true)
		return
	}
	r.Complete(false)
	local := wrapOnceConn(gonet.NewTCPConn(&wq, ep))
	_ = local.SetDeadline(time.Time{})
	if t.closing.Load() {
		local.Close()
		return
	}
	// 登记并兜底关闭：TUN 拆除时 closeTrackedConns 会立即关掉它；
	// 正常结束也必须 Close，否则半关闭后端点会一直挂在栈里。
	t.trackConn(local)
	defer func() {
		local.Close()
		t.untrackConn(local)
	}()

	// 嗅探：mihomo 的四个开关都在 SniffConfig.wantSniff 里判——
	// 端口 / skip-src-address / skip-dst-address / force-dns-mapping / parse-pure-ip。
	// fromFake 的域名必须按域名拨（dst 是合成地址，拨不出去）；
	// 只有嗅探出来的域名才受 override-destination / force-domain / skip-domain 支配。
	var prefix []byte
	sn := t.sniffer()
	fromFake := host != ""
	proto := ""
	if sn.wantSniff(host, src, dst, true) {
		var sniffed string
		sniffed, prefix, proto = t.sniffHost(local)
		switch {
		case sniffed == "":
			// 没认出来：保留 fake-ip 反查到的域名（如果有）
		case sn.Skipped(sniffed):
			// skip-domain：读都读了，但域名不参与选路与拨号（这类服务通常靠 IP 更准）。
			// fake-ip 场景不能把 host 清掉——那个"IP"拨不出去。
		default:
			host = sniffed
		}
	}
	byHost := host != "" && (fromFake || sn.Override(proto, host))

	ctx, cancel := context.WithTimeout(t.ctx, 12*time.Second)
	defer cancel()

	conn, release, err := t.h.DialTCP(ctx, src, dst, host, byHost)
	if err != nil {
		// 明确拒绝：本地直接关掉，别让应用傻等
		t.logf("[TUN] tcp %s 拨号失败: %v", t.targetOf(dst, host, byHost), err)
		return
	}
	conn = wrapOnceConn(conn)
	defer release()
	t.trackConn(conn)
	defer func() {
		conn.Close()
		t.untrackConn(conn)
	}()
	if t.closing.Load() {
		return
	}

	if host != "" && !byHost {
		t.logf("[TUN] tcp %s（域名 %s 仅用于分流）", t.targetOf(dst, host, byHost), host)
	} else {
		t.logf("[TUN] tcp %s", t.targetOf(dst, host, byHost))
	}
	// 嗅探读掉的字节必须原样送往下游，否则 TLS 握手会从半截开始。
	var upSrc net.Conn = local
	if len(prefix) > 0 {
		upSrc = &prefixConn{Conn: local, prefix: prefix}
	}
	// 实时计数：原先等 Bidirectional 返回（连接关闭）才把总字节加到 t.up/t.down，
	// 长连接/keep-alive 下载期间速率恒 0、累计也不动。这里在客户端侧包一层，
	// Read=上行、Write=下行，每个数据块到达即累加。
	tc := &trafficConn{Conn: upSrc, t: t}
	_, _ = netx.Bidirectional(netx.WithIdle(tc, t.tcpIdle()), conn)
}

// trafficConn 在转发热路径上实时累计字节数（客户端侧视角）：
// 从客户端 Read 出来的是上行，写回客户端的是下行。
type trafficConn struct {
	net.Conn
	t *Tun
}

func (c *trafficConn) Read(p []byte) (int, error) {
	n, err := c.Conn.Read(p)
	if n > 0 {
		atomic.AddInt64(&c.t.up, int64(n))
	}
	return n, err
}

func (c *trafficConn) Write(p []byte) (int, error) {
	n, err := c.Conn.Write(p)
	if n > 0 {
		atomic.AddInt64(&c.t.down, int64(n))
	}
	return n, err
}

func (c *trafficConn) CloseWrite() error {
	if cw, ok := c.Conn.(interface{ CloseWrite() error }); ok {
		return cw.CloseWrite()
	}
	return nil
}

// sniffHost 从客户端首包里嗅探域名，返回（域名, 已读字节, 协议）。
// 认不出来时域名与协议留空、字节照样返回，由调用方原样回放。
func (t *Tun) sniffHost(c net.Conn) (string, []byte, string) {
	buf := sniffBufPool.Get().(*[]byte)
	defer sniffBufPool.Put(buf)

	// 超时从 200ms 收到 80ms：这一步卡在拨号之前串行执行，多等一毫秒都是
	// 首屏延迟。回环上首包通常个位数毫秒就到，80ms 只兜极端情况。
	_ = c.SetReadDeadline(time.Now().Add(80 * time.Millisecond))
	n, err := c.Read(*buf)
	_ = c.SetReadDeadline(time.Time{})
	if err != nil || n <= 0 {
		if t.cfg.Verbose {
			t.logf("[TUN] 嗅探没读到首包: n=%d err=%v", n, err)
		}
		return "", nil, ""
	}
	prefix := append([]byte(nil), (*buf)[:n]...)
	res, ok := sniff.Host(prefix)
	if !ok {
		return "", prefix, ""
	}
	if t.cfg.Verbose {
		t.logf("[TUN] 嗅探 %s → %s", res.Proto, res.Host)
	}
	return res.Host, prefix, res.Proto
}

// prefixConn 让"已经被嗅探读掉的首包"先于后续字节被读到。
// 写、超时、关闭全部直通底层连接，只有 Read 多了个前置缓冲。
type prefixConn struct {
	net.Conn
	prefix []byte
}

func (c *prefixConn) Read(p []byte) (int, error) {
	if len(c.prefix) > 0 {
		n := copy(p, c.prefix)
		c.prefix = c.prefix[n:]
		return n, nil
	}
	return c.Conn.Read(p)
}

// CloseWrite 必须透传：netx.Bidirectional 靠 CloseWrite 做半关闭，
// 嗅探一命中就套上这层包装，不透传等于把"客户端发完 FIN 就收尾"降级成
// 等 15 秒 Grace 强拆（文件下载/HTTP/1.0 这类短连接会明显变慢）。
func (c *prefixConn) CloseWrite() error {
	if cw, ok := c.Conn.(interface{ CloseWrite() error }); ok {
		return cw.CloseWrite()
	}
	return nil
}

// tcpIdle 是 TCP 侧的空闲超时。UDP 那个值（默认 5 分钟）对 TCP 偏短，
// 长轮询 / SSH / 远程桌面会被误杀，所以夹在 [2 分钟, 30 分钟] 之间。
func (t *Tun) tcpIdle() time.Duration {
	idle := t.cfg.Timeout
	if idle <= 0 {
		return 10 * time.Minute
	}
	if idle < 2*time.Minute {
		idle = 2 * time.Minute
	}
	if idle > 30*time.Minute {
		idle = 30 * time.Minute
	}
	return idle
}

// handleUDP 的 dst 由 forwarder 回调解析后带入（非法目标在回调里就被拦下，
// 不会走到这里，也不再重复累加 localDrop）。
func (t *Tun) handleUDP(r *udp.ForwarderRequest, dst netip.AddrPort) {
	// DNS 单独走一条路：缓存 + single-flight + 直连兜底，绝不一问一会话
	if t.dnsHijacked(dst) {
		t.handleDNS(r, dst)
		return
	}
	// UDP 数量必须封顶：浏览器 QUIC + 系统 DNS 会在几秒内开出上万个 5 元组，
	// 每个会话一套 gVisor 端点 + 两个 64KB 缓冲，不封顶就是 GB 级内存（实测 1.9GB）。
	// 名额由 forwarder 回调在起协程前占好（DNS 除外），这里只负责归还。
	defer atomic.AddInt64(&t.udpLive, -1)
	if !t.perDstAcquire(dst.Addr()) {
		atomic.AddInt64(&t.udpDrop, 1)
		return
	}
	defer t.perDstRelease(dst.Addr())
	t.noteDst(dst)
	host := t.hostOf(dst)

	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()

	// UDP 侧没有嗅探，host 只可能来自 fake-ip 反查 —— 那种域名必须按域名拨。
	byHost := host != ""
	sess, release, err := t.h.OpenUDP(ctx, t.srcOf(r.ID()), dst, host, byHost)
	if err != nil {
		t.logf("[TUN] udp %s 打开失败: %v", t.targetOf(dst, host, byHost), err)
		return
	}
	var wq waiter.Queue
	ep, gerr := r.CreateEndpoint(&wq)
	if gerr != nil {
		release()
		return
	}
	local := gonet.NewUDPConn(&wq, ep)
	defer release()
	defer local.Close()
	defer sess.Close()

	addrStr := t.targetOf(dst, host, byHost)

	// UDP 会话空转代价高，空闲超时用比 TCP 更短的独立值
	idle := t.cfg.Timeout
	if idle > time.Minute {
		idle = time.Minute
	}
	// DNS 是高频、每次一个新源端口：空闲超时必须短，否则会话数 ≈ QPS×超时，
	// 实测 119.29.29.29:53 单目标就压出 250 个会话，把并发上限吃满。
	if dst.Port() == 53 {
		idle = 5 * time.Second
	}

	// UDP 可能需要承载分片重组后的 64KB 大包（netstack 回退路径），沿用 64KB 池。
	up := t.getBuf()
	apw, hasAPW := sess.(udpAddrPortWriter)
	apr, hasAPR := sess.(udpAddrPortReader)

	// 上行：应用 → 出站
	go func() {
		defer t.putBuf(up) // 让上行缓冲尽早归还（defer 顺序：这里先执行）
		for {
			local.SetReadDeadline(time.Now().Add(idle))
			n, err := local.Read(up)
			if err != nil {
				return
			}
			var werr error
			if hasAPW && !byHost {
				werr = apw.WriteToAddrPort(up[:n], dst)
			} else {
				werr = sess.WriteTo(up[:n], addrStr)
			}
			if werr != nil {
				return
			}
			atomic.AddInt64(&t.up, int64(n))
		}
	}()

	// 下行：出站 → 应用
	down := t.getBuf()
	defer t.putBuf(down)
	for {
		if err := sess.SetReadDeadline(time.Now().Add(idle)); err != nil {
			return
		}
		var n int
		var err error
		if hasAPR {
			n, _, err = apr.ReadFromAddrPort(down)
		} else {
			n, _, err = sess.ReadFrom(down)
		}
		if err != nil {
			return
		}
		if _, err := local.Write(down[:n]); err != nil {
			return
		}
		atomic.AddInt64(&t.down, int64(n))
	}
}
