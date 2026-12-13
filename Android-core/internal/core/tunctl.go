package core

import (
	"errors"
	"log"
	"sync"

	"github.com/HagimeLab/SiphonGe/internal/router"
	"github.com/HagimeLab/SiphonGe/internal/track"
	"github.com/HagimeLab/SiphonGe/internal/tun"
)

type dnsFlusher interface {
	FlushCache() int
}

type tunCtl struct {
	mu  sync.Mutex
	cfg tun.Config
	r   *router.Router
	tm  *trafficSrc
	cur *tun.Tun
	dns dnsFlusher
}

func (c *tunCtl) SetTUNEnable(on bool) error {
	c.mu.Lock()
	defer c.mu.Unlock()

	if on == (c.cur != nil) {
		return nil
	}
	if !on {
		err := c.cur.Close()
		c.cur = nil
		c.tm.tun.Store(nil)
		if err != nil {
			return errors.New("TUN 已停止，但设备关闭报错: " + err.Error())
		}
		return nil
	}

	tu, err := tun.Start(c.cfg, &router.TUNBridge{R: c.r})
	if err != nil {
		return err
	}
	c.cur = tu
	c.tm.tun.Store(tu)
	return nil
}

func (c *tunCtl) TUNEnabled() bool {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.cur != nil
}

func (c *tunCtl) TUNDevice() string { return "fd" }

func (c *tunCtl) ReplaceTunFD(fd int, reset bool) error {
	if !tun.ExternalFD {
		return errors.New("当前平台的 TUN 不是外部注入的 fd，无法热替换")
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.cur == nil {
		return errors.New("TUN 未运行")
	}
	if err := c.cur.ReplaceFD(fd); err != nil {
		return err
	}
	if reset {
		c.resetNetworkLocked()
	}
	return nil
}

func (c *tunCtl) resetNetworkLocked() (closed, reset int) {
	if n := track.Default().CloseAll(); n > 0 {
		log.Printf("[TUN] 换网：已断开 %d 条挂在旧网络上的连接，等待应用重拨", n)
		closed = n
	}
	if n := c.r.ResetNetwork(); n > 0 {
		log.Printf("[TUN] 换网：已重置 %d 个带持久连接的出站", n)
		reset = n
	}
	if c.dns != nil {
		c.dns.FlushCache()
	}
	return closed, reset
}

func (c *tunCtl) ResetNetwork() (closed, reset int) {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.resetNetworkLocked()
}

func (c *tunCtl) TunFDGen() uint64 {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.cur == nil {
		return 0
	}
	return c.cur.DeviceGen()
}

func (c *tunCtl) FlushFakeIP() (int, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.cur == nil {
		return 0, errors.New("TUN 未运行")
	}
	if !c.cur.FakeIPEnabled() {
		return 0, errors.New("fake-ip 未启用")
	}
	return c.cur.FlushFakeIP(), nil
}

func (c *tunCtl) Close() {
	_ = c.SetTUNEnable(false)
}
