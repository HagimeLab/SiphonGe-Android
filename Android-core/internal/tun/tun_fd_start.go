package tun

// TUN 的唯一入口：外部交进来一条 fd。
//
// 平台中立的分界就画在这里——建网卡、配地址、写路由、设 DNS、监听网络切换、
// 换网时重新 establish，全部是平台层（Windows 壳 / VpnService / systemd-networkd）
// 的事；内核只做一件事：把这条 fd 上的裸 IP 包灌进 netstack，再把回包写回去。
//
// 这条约定同时解决了两件事：
//  1. 内核里不再有任何操作系统 API，三平台共用同一份数据面代码；
//  2. 换网热替换（ReplaceFD）对所有平台语义一致——换 fd 不拆栈。

import (
	"errors"
	"os"
	"sync"
	"time"
)

// ExternalFD 恒为 true：任何平台都只能通过外部 fd 接入 TUN，
// 因此 PUT /tun/fd 在所有平台都可用（不是 Android 专属能力）。
const ExternalFD = true

var (
	fdMu  sync.Mutex
	tunFD = -1
)

// AttachFD 由平台层在拿到 TUN fd 之后调用。
// fd 的所有权在 Start 成功后转移给 Tun（Close 会关掉它）；
// Start 失败时由内核负责关闭，平台层不要再关第二次（否则可能误关被复用的 fd 号）。
func AttachFD(fd int) error {
	if fd < 0 {
		return errors.New("TUN fd 非法")
	}
	fdMu.Lock()
	defer fdMu.Unlock()
	tunFD = fd
	return nil
}

// takeFD 取走已注入的 fd（取走后由 Tun 负责关闭）。
func takeFD() int {
	fdMu.Lock()
	defer fdMu.Unlock()
	fd := tunFD
	tunFD = -1
	return fd
}

// DiscardPendingFD 关闭一条"平台层已交、但内核没走到 TUN Start"的 fd。
// 例如配置加载失败时 fd 还停在槽位里，不关就会一直占着一条 VPN 隧道。
// 已被 Start 取走时是空操作。
func DiscardPendingFD() {
	if fd := takeFD(); fd >= 0 {
		_ = os.NewFile(uintptr(fd), "tun-fd-discard").Close()
	}
}

// Check 做启动前自检：唯一的前提是"已经有人把 fd 交进来了"。
func Check(Config) []string {
	fdMu.Lock()
	ok := tunFD >= 0
	fdMu.Unlock()
	if !ok {
		return []string{"TUN 需要平台层先创建虚拟网卡并把 fd 交进来（tun.AttachFD 或 PUT /tun/fd）"}
	}
	return nil
}

// Start 用已注入的 fd 起 TUN。没有 fd 就明确报错，不静默退化成"假分流"。
func Start(cfg Config, h Handler) (*Tun, error) {
	fd := takeFD()
	if fd < 0 {
		return nil, errors.New("TUN 需要平台层注入 fd（tun.AttachFD）")
	}
	dev, err := newFDDevice(fd)
	if err != nil {
		return nil, err
	}
	t := newTun(cfg, h, dev)
	if err := t.startNetstack(); err != nil {
		_ = t.Close()
		return nil, err
	}
	cfg.Logf("[TUN] 已接管（fd=%d addr=%s/%d mtu=%d）", fd, cfg.Addr, cfg.PrefixLen, cfg.MTU)
	return t, nil
}

// Close 拆除：关 NAT 表 → 关回包队列 → 关栈 → 关设备，并等读写循环退出。
// 没有路由要删：路由归平台层，内核从来不碰系统路由表。
func (t *Tun) Close() error {
	var err error
	t.once.Do(func() {
		t.closing.Store(true)
		close(t.done)
		if t.cancel != nil {
			t.cancel()
		}
		// 先强行关闭在途 TCP 两端：否则 Bidirectional 会等 15s 宽限期，
		// handleTCP 协程继续持有旧 *Tun（Router/geoip 索引约 20MB）。
		t.closeTrackedConns()
		// 叫醒卡在 ForwarderRequest.CreateEndpoint/performHandshake 的握手协程。
		// 这些 goroutine 只等 WritableEvents，Abort 的 HUp/Err 不会唤醒它们。
		for i := 0; i < 20; i++ {
			if t.wakeHandshakes() == 0 {
				break
			}
			time.Sleep(5 * time.Millisecond)
		}
		t.waitHandshakesGone(200 * time.Millisecond)
		// NAT 会话先关：读循环还在往设备写包，fd 关掉之后再写会打一堆错误。
		if t.nat != nil {
			t.nat.close()
		}
		// 关掉回包队列：writeLoop 阻塞在 ep.ReadContext 上，只有 Close 后才能退出。
		// done 必须在此之前关闭（上面已关），否则 ReadContext 返回 nil 会被当成伪唤醒空转。
		// 还漏过这一下：每次切断/重建 TUN 都留下一个 writeLoop 协程，它持有 *Tun →
		// TUNBridge → 旧 Router/Snapshot/规则与 geoip 索引，多轮操作后堆存活一路涨到数百 MB。
		if t.ep != nil {
			t.ep.Close()
		}
		// 只 Close 不 Wait：gVisor 的 Stack.Wait 会等待快照里的所有端点收到 HUp；
		// 但 Close 与转发器并发时，新 accept 的 TCP 端点可能在 Close 之后才注册，
		// 它不会被 Abort，Wait 就会永久阻塞在事件等待上（真机分应用热重建卡死在 Bridge.stop）。
		// st.Close 已经 Abort 现有端点，配合 ep.Close + track.CloseAll，协程退出后栈可被 GC。
		if t.st != nil {
			t.st.Close()
		}
		t.devMu.Lock()
		dev := t.dev
		readDone := t.readDone
		t.dev = nil
		t.readDone = nil
		t.devMu.Unlock()
		if dev != nil {
			err = dev.Close()
		}
		if readDone != nil {
			<-readDone
		}
		if t.writeDone != nil {
			<-t.writeDone
		}
		t.wg.Wait()
	})
	return err
}
