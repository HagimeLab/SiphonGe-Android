package core

import (
	"context"
	"fmt"
	"hash/crc32"
	"log"
	"os"
	"runtime/debug"
	"sync"
	"time"

	"github.com/HagimeLab/SiphonGe/internal/config"
	"github.com/HagimeLab/SiphonGe/internal/router"
)

type watcher struct {
	path     string
	r        *router.Router
	interval time.Duration

	onReload func(*config.Config)
	// guard 由 Instance 注入，保证重载与 Close 互斥（关闭后不再重载）。
	guard func(func() error) error

	mu     sync.Mutex
	sum    uint32
	size   int64
	inited bool

	failStreak int
}

func newWatcher(path string, r *router.Router) *watcher {
	return &watcher{path: path, r: r, interval: 2 * time.Second}
}

type fingerprint struct {
	size int64
	sum  uint32
}

func finger(path string) (fingerprint, error) {
	b, err := os.ReadFile(path)
	if err != nil {
		return fingerprint{}, err
	}
	return fingerprint{size: int64(len(b)), sum: crc32.ChecksumIEEE(b)}, nil
}

func (w *watcher) current() string { return w.path }

func (w *watcher) run(ctx context.Context) {
	fp, err := finger(w.path)
	if err != nil {
		log.Printf("[热重载] 首次读取 %s 失败: %v（仍会继续尝试）", w.path, err)
	}
	w.remember(fp)

	t := time.NewTicker(w.interval)
	defer t.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-t.C:
		}
		cur, err := finger(w.path)
		if err != nil {
			continue
		}
		if w.same(cur) {
			continue
		}
		select {
		case <-ctx.Done():
			return
		case <-time.After(w.interval / 2):
		}
		again, err := finger(w.path)
		if err != nil || again != cur {
			if err == nil {
				w.remember(again)
			}
			continue
		}
		w.remember(again)
		if err := w.reload(w.path, false); err != nil {
			log.Printf("[热重载] 失败，继续使用旧配置: %v", err)
		}
	}
}

func (w *watcher) same(f fingerprint) bool {
	w.mu.Lock()
	defer w.mu.Unlock()
	return w.inited && w.sum == f.sum && w.size == f.size
}

func (w *watcher) remember(f fingerprint) {
	w.mu.Lock()
	w.sum, w.size, w.inited = f.sum, f.size, true
	w.mu.Unlock()
}

func (w *watcher) reload(path string, force bool) error {
	if w.guard != nil {
		return w.guard(func() error { return w.reloadLocked(path, force) })
	}
	return w.reloadLocked(path, force)
}

func (w *watcher) reloadLocked(path string, force bool) error {
	t0 := time.Now()
	cfg, err := w.r.ReloadFromFile(path, force)
	if err != nil {
		w.failStreak++
		if w.failStreak <= 3 || w.failStreak%10 == 0 {
			return err
		}
		return fmt.Errorf("%v（连续第 %d 次）", err, w.failStreak)
	}
	if w.failStreak > 0 {
		log.Printf("[热重载] 已从连续 %d 次失败中恢复", w.failStreak)
		w.failStreak = 0
	}
	log.Printf("[热重载] 完成：%d ms，节点 %d，规则 %d，在途旧快照 %d",
		time.Since(t0).Milliseconds(), len(cfg.Proxies), len(cfg.Rules), w.r.Retained())
	for _, warn := range cfg.Stats.Warnings {
		log.Printf("  [告警] %s", warn)
	}

	if w.onReload != nil {
		w.onReload(cfg)
	}

	go func() {
		time.Sleep(3 * time.Second)
		if w.r.Retained() == 0 {
			debug.FreeOSMemory()
		}
	}()
	return nil
}
