package router

// 健康检查：url-test / fallback / load-balance 三类组的成员必须真的被探过，
// 否则"自动选择"只是取列表第一个 —— 而列表第一个往往是机场默认推的 0.1 倍
// 节点，被链路层阻断时表现就是"内核在跑、但一上网就 502"。
//
// 约束：
//   - 探测是借租约做的，重载不会把正在探测的出站拔掉；
//   - 循环绑定在当前快照上，快照退休即退出，不会和下一代循环抢着打节点；
//   - 只维护"哪个能用、多快"，路由本身仍然走 Route()，不引入第二套选路逻辑。

import (
	"bufio"
	"context"
	"crypto/tls"
	"fmt"
	"log"
	"net"
	"net/url"
	"runtime/debug"
	"sort"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/HagimeLab/SiphonGe/internal/outbound"
)

const (
	defaultProbeURL      = "https://www.gstatic.com/generate_204"
	defaultProbeInterval = 300 * time.Second
	defaultProbeTimeout  = 5 * time.Second
	defaultTolerance     = 50 * time.Millisecond
	healthConcurrency    = 8
)

// nodeStat 是单个节点的最近一次探测结果。
type nodeStat struct {
	delay atomic.Int64 // 毫秒；-1 表示未知
	ok    atomic.Bool
	at    atomic.Int64 // unix nano
}

func (n *nodeStat) record(ok bool, d time.Duration) {
	if ok {
		n.delay.Store(d.Milliseconds())
	} else {
		n.delay.Store(-1)
	}
	n.ok.Store(ok)
	n.at.Store(time.Now().UnixNano())
}

// NodeStat 供控制面查询某节点最近一次探测结果。
// ok 为 false 时 delay 无意义；known 为 false 表示还没探过。
func (r *Router) NodeStat(name string) (delay time.Duration, ok bool, at time.Time, known bool) {
	v, found := r.stats.Load(name)
	if !found {
		return 0, false, time.Time{}, false
	}
	st := v.(*nodeStat)
	ms := st.delay.Load()
	if ms < 0 {
		return 0, false, time.Unix(0, st.at.Load()), true
	}
	return time.Duration(ms) * time.Millisecond, st.ok.Load(), time.Unix(0, st.at.Load()), true
}

func (r *Router) stat(name string) *nodeStat {
	if v, ok := r.stats.Load(name); ok {
		return v.(*nodeStat)
	}
	st := &nodeStat{}
	st.delay.Store(-1)
	v, _ := r.stats.LoadOrStore(name, st)
	return v.(*nodeStat)
}

// specStat 取"分组专用规格 + 节点"的统计项。
func (r *Router) specStat(key, name string) *nodeStat {
	k := key + "\x00" + name
	if v, ok := r.specStats.Load(k); ok {
		return v.(*nodeStat)
	}
	st := &nodeStat{}
	st.delay.Store(-1)
	v, _ := r.specStats.LoadOrStore(k, st)
	return v.(*nodeStat)
}

// statFor 返回某组该看的统计项：配了自己的 url / timeout 就看专用那份，否则看全局。
// 没探过的节点返回 nil（等价于"未知"，排序时按最慢处理）。
func (r *Router) statFor(g *Group, name string) *nodeStat {
	if g.probeKey != "" {
		if v, ok := r.specStats.Load(g.probeKey + "\x00" + name); ok {
			return v.(*nodeStat)
		}
		return nil
	}
	if v, ok := r.stats.Load(name); ok {
		return v.(*nodeStat)
	}
	return nil
}

// ClearPin 取消用户钉住，交回健康检查自动选择。
// 面板上"回到自动"就是调这个（也可以重新 SelectGroup 到某个成员再清）。
func (r *Router) ClearPin(group string) bool {
	s := r.cur.Load()
	if s == nil {
		return false
	}
	g, ok := s.groups[group]
	if !ok || g.Type == "select" {
		return false
	}
	g.clearPin()
	r.selMu.Lock()
	delete(r.sel, group)
	r.selMu.Unlock()
	return true
}

// Failover 在「真实出口探测失败」时把指定分组切到另一个可用成员。
// 背景：健康检查的探活目标（gstatic）被个别节点放行/劫持时，节点会被判活，
// 但真实业务流量不通；此时必须由探测器把失败反馈回来，主动换到真正可用的节点，
// 并保留用户手动钉住的分组语义（钉住时改钉住目标，自动分组则更新自动选择）。
func (r *Router) Failover(group string) string {
	s := r.cur.Load()
	if s == nil {
		return ""
	}
	g, ok := s.groups[group]
	if !ok || len(g.Members) == 0 || strings.EqualFold(g.Type, "relay") {
		// relay 组是固定链，不是普通选路组。
		return ""
	}
	cur := g.Pick()
	if g.Type == "select" {
		// select 组平时不受周期健康检查支配（healthTargets/probeJobs 均跳过 select），
		// 用户手选的节点会被健康检查保留。但这里是「真实出口连续探测失败」的应急路径：
		// 若当前选中的就是某个直连节点，允许换成本组下一个已知存活的直连节点并更新钉住；
		// 当前是子分组时交回子分组自己的健康检查（避免把「自动选择」钉死成单个节点），
		// 当前显式选 DIRECT/REJECT 时也不覆盖用户意图。
		if cur == "DIRECT" || cur == "REJECT" {
			return ""
		}
		if _, isNode := s.nodes[cur]; !isNode {
			return ""
		}
	}
	if cur != "" && cur != "DIRECT" && cur != "REJECT" {
		r.stat(cur).record(false, 0)
		if g.probeKey != "" {
			r.specStat(g.probeKey, cur).record(false, 0)
		}
	}
	n := len(g.Members)
	curIdx := -1
	for i, m := range g.Members {
		if m == cur {
			curIdx = i
			break
		}
	}
	best, bestScore := "", -1
	for k := 1; k <= n; k++ {
		m := g.Members[(curIdx+k+n)%n]
		if m == cur || m == "DIRECT" || m == "REJECT" {
			continue
		}
		if _, isNode := s.nodes[m]; !isNode {
			continue // 跳过子分组等非节点成员
		}
		// 先看是否已知存活，再在同档里优先当前节点同国家：
		// 同国家存活 25 > 其它国家存活 20 > 未探测 10(+5) > 已知死节点 0。
		score := 10 // 未探测过
		if st := r.statFor(g, m); st != nil {
			if st.ok.Load() {
				score = 20
			} else {
				score = 0
			}
		}
		if score > 0 && sameCountry(m, cur) {
			score += 5
		}
		if score > bestScore {
			best, bestScore = m, score
			if score == 25 {
				break // 已是同国家存活节点，不用再找
			}
		}
	}
	// 组内只剩已知死节点时不假装切换成功（留空让壳层维持「节点不可用」提示）。
	if best == "" || bestScore <= 0 {
		return ""
	}
	r.selMu.Lock()
	if r.sel == nil {
		r.sel = make(map[string]string)
	}
	if g.Type == "select" {
		// select 组的 Pick 只认 cur，不走 auto；切换必须写 cur 并同步钉住表，重载后才保留。
		g.set(best)
		r.sel[group] = best
	} else if _, pinned := r.sel[group]; pinned {
		g.set(best)
		r.sel[group] = best
	} else {
		g.setAuto(best)
		g.clearPin()
	}
	r.selMu.Unlock()
	if leaf := s.resolveNodeName(best); leaf != "" {
		r.setPreferredNode(leaf)
	}
	log.Printf("[故障切换] %s：%s → %s（真实出口不可用）", group, cur, best)
	return best
}

// SetHealth 打开/关闭健康检查；打开时立即为当前快照起一轮。
func (r *Router) SetHealth(on bool) {
	r.healthOn.Store(on)
	if on {
		r.startHealth(r.cur.Load())
	}
}

// HealthOn 查询健康检查是否开启。
func (r *Router) HealthOn() bool { return r.healthOn.Load() }

// PauseHealth / ResumeHealth 暂停 / 恢复周期健康检查。
// 手动测速期间暂停：16 路并发健康探测 + 手动测速会把手机上行打满，
// 正常节点也会被挤成超时。计数式，支持嵌套调用。
func (r *Router) PauseHealth() {
	r.healthPaused.Add(1)
	// 不仅拦住下一轮，还把正在跑的这一轮立刻取消：
	// 连接后的首轮健康检查有 16 路并发在飞，用户点测速时若只剩它继续跑，
	// 会和 8 路测速叠在一起把上行打满，导致整组超时/延迟虚高。
	r.healthAbortMu.Lock()
	if r.healthAbort != nil {
		r.healthAbort()
	}
	r.healthAbortMu.Unlock()
}

func (r *Router) ResumeHealth() {
	for {
		v := r.healthPaused.Load()
		if v <= 0 {
			return
		}
		if r.healthPaused.CompareAndSwap(v, v-1) {
			return
		}
	}
}

// HealthPaused 查询健康检查是否被手动测速等流程暂停。
func (r *Router) HealthPaused() bool { return r.healthPaused.Load() > 0 }

// startHealth 为一份快照启动健康检查循环。快照退休时自行退出。
func (r *Router) startHealth(s *Snapshot) {
	if s == nil || !r.healthOn.Load() {
		return
	}
	names := s.healthTargets()
	if len(names) == 0 {
		return
	}
	go r.healthLoop(s, names)
}

// healthTargets 要探测的节点：非 select 组的成员并集。
// select 组不自动选路，只按需（面板点延迟）探，不做周期扫描。
func (s *Snapshot) healthTargets() []string {
	seen := make(map[string]bool, len(s.nodes))
	var out []string
	for _, g := range s.groups {
		switch g.Type {
		case "url-test", "fallback", "load-balance":
		default:
			continue
		}
		for _, m := range g.Members {
			if seen[m] {
				continue
			}
			if _, ok := s.nodes[m]; ok {
				seen[m] = true
				out = append(out, m)
			}
		}
	}
	return out
}

// probeSpec 是一次探测的规格：探哪个 URL、超时多久、多久探一次。
type probeSpec struct {
	url      string
	timeout  time.Duration
	interval time.Duration
	// key 为 "" 表示默认规格，结果写进全局 stats（面板的节点延迟读它）；
	// 非空是分组专用规格（配了自己的 url / timeout），结果单独存，
	// 免得"某组测自己的 URL，把别的组的排序带歪"。
	key string
}

func groupProbeSpec(g *Group) probeSpec {
	raw := defaultProbeURL
	if g.URL != "" {
		raw = g.URL
	}
	to := defaultProbeTimeout
	if g.Timeout > 0 {
		to = time.Duration(g.Timeout) * time.Millisecond
	}
	iv := defaultProbeInterval
	if g.Interval > 0 {
		iv = time.Duration(g.Interval) * time.Second
	}
	s := probeSpec{url: raw, timeout: to, interval: iv}
	// interval 只影响节奏，不影响结果口径：只有 url / timeout 变了才算专用规格。
	if raw != defaultProbeURL || to != defaultProbeTimeout {
		s.key = raw + "|" + to.String()
	}
	return s
}

// probeJob 是一个规格下要探的一批节点，due 是下次到期时间。
type probeJob struct {
	spec  probeSpec
	names []string
	due   time.Time
}

// probeJobs 按 (url, timeout) 归并出探测任务：同一个规格的多个组共用一轮，
// 不同规格各自成组、各自用自己的节奏（见 healthLoop）。
func (s *Snapshot) probeJobs() []probeJob {
	var jobs []probeJob
	idx := make(map[string]int, 4)
	seen := make(map[string]map[string]bool, 4)
	for _, name := range s.order {
		g, ok := s.groups[name]
		if !ok {
			continue
		}
		switch g.Type {
		case "url-test", "fallback", "load-balance":
		default:
			continue
		}
		sp := groupProbeSpec(g)
		i, ok := idx[sp.key]
		if !ok {
			i = len(jobs)
			idx[sp.key] = i
			jobs = append(jobs, probeJob{spec: sp})
			seen[sp.key] = make(map[string]bool, len(g.Members))
		}
		for _, m := range g.Members {
			if seen[sp.key][m] {
				continue
			}
			if _, exists := s.nodes[m]; !exists {
				continue
			}
			seen[sp.key][m] = true
			jobs[i].names = append(jobs[i].names, m)
		}
	}
	return jobs
}

func (r *Router) healthLoop(s *Snapshot, names []string) {
	jobs := s.probeJobs()
	if len(jobs) == 0 {
		return
	}
	// 首轮稍等一下：让入站、系统代理先立起来，别和启动抢网络。
	select {
	case <-time.After(1200 * time.Millisecond):
	case <-s.done:
		return
	}

	for {
		// 手动测速进行中：延后到期任务（due 保持过期状态，恢复后立刻补跑）。
		if r.HealthPaused() {
			select {
			case <-time.After(2 * time.Second):
			case <-s.done:
				return
			}
			continue
		}
		now := time.Now()
		var due []probeJob
		var dueIdx []int
		for i := range jobs {
			if jobs[i].due.IsZero() || !now.Before(jobs[i].due) {
				due = append(due, jobs[i])
				dueIdx = append(dueIdx, i)
			}
		}
		if len(due) > 0 {
			aborted := r.healthRound(s, due, names)
			for _, i := range dueIdx {
				if aborted {
					// 被手动测速打断：保留过期状态，恢复后立刻补测
					jobs[i].due = time.Now()
				} else {
					jobs[i].due = now.Add(jobs[i].spec.interval)
				}
			}
		}

		// 睡到最早一条到期为止（没有到期的任务就退化成分钟级轮询）。
		wait := time.Hour
		for i := range jobs {
			if d := time.Until(jobs[i].due); d < wait {
				wait = d
			}
		}
		if wait < 50*time.Millisecond {
			wait = 50 * time.Millisecond
		}
		select {
		case <-time.After(wait):
		case <-s.done:
			return
		}
	}
}

// healthRound 并发探测一批任务（每个任务用自己的 URL / 超时），然后刷新自动选择。
// 返回 true 表示本轮被 PauseHealth（手动测速）中途取消，调用方不要推进下次到期时间。
func (r *Router) healthRound(s *Snapshot, jobs []probeJob, names []string) bool {
	if r.HealthPaused() {
		return true
	}
	start := time.Now()
	roundCtx, roundCancel := context.WithCancel(context.Background())
	defer roundCancel()
	r.healthAbortMu.Lock()
	if r.healthPaused.Load() > 0 {
		r.healthAbortMu.Unlock()
		return true
	}
	r.healthAbort = roundCancel
	r.healthAbortMu.Unlock()
	defer func() {
		r.healthAbortMu.Lock()
		r.healthAbort = nil
		r.healthAbortMu.Unlock()
	}()
	sem := make(chan struct{}, healthConcurrency)
	var wg sync.WaitGroup
	probed := 0
	pref, startup := r.startupPreference()
	for _, job := range jobs {
		target, path := splitProbeURL(job.spec.url)
		useTLS := strings.HasPrefix(strings.ToLower(job.spec.url), "https://")
		jobNames := job.names
		if startup && pref != "" {
			// 启动首轮把上次选中的节点排到最前，让它的延迟最先出来，也最快确认是否需要回退。
			jobNames = preferFirstName(jobNames, pref)
		}
		for _, name := range jobNames {
			select {
			case <-s.done:
				// 快照已退休，别再开新探测了。
				wg.Wait()
				return false
			case <-roundCtx.Done():
				wg.Wait()
				return true
			default:
			}
			wg.Add(1)
			probed++
			go func(name string) {
				defer wg.Done()
				select {
				case sem <- struct{}{}:
				case <-roundCtx.Done():
					return
				}
				defer func() { <-sem }()
				r.probeOne(roundCtx, s, name, target, path, job.spec.timeout, useTLS, job.spec.key)
			}(name)
		}
	}
	wg.Wait()
	if roundCtx.Err() != nil {
		return true
	}

	r.applyHealth(s)
	r.logRound(s, names, probed, time.Since(start))

	// 一轮探测会临时撑大堆（并发拨号缓冲 + 把 hy2 节点的 QUIC 会话焐热），
	// Go 不会主动把余量还给系统。几秒后收一次，让常驻数字回到真实水位。
	// 探测间隔是分钟级，这点开销可以忽略。
	go func() {
		select {
		case <-time.After(2 * time.Second):
			debug.FreeOSMemory()
		case <-s.done:
		}
	}()
	return false
}

// probeOne 借一份租约探测单个节点：TCP 建连 + 一个 HTTP 请求，看是否 2xx/204。
// key 非空表示这批结果属于某个分组专用规格，除了全局统计再单独记一份。
func (r *Router) probeOne(parent context.Context, s *Snapshot, name, target, path string, timeout time.Duration, useTLS bool, key string) {
	if r.HealthPaused() || parent.Err() != nil {
		return
	}
	ob, released := s.leaseOf(name)
	if ob == nil {
		released()
		return
	}
	defer released()

	rec := func(ok bool, d time.Duration) {
		// 被手动测速打断的探测不算数，否则会被误记为"死节点"污染自动选择
		if parent.Err() != nil {
			return
		}
		r.stat(name).record(ok, d)
		if key != "" {
			r.specStat(key, name).record(ok, d)
		}
	}

	// 整个探测共用一个 deadline：不能 Dial 完再新开一个 timeout（最坏翻倍）。
	deadline := time.Now().Add(timeout)
	ctx, cancel := context.WithDeadline(parent, deadline)
	defer cancel()

	t0 := time.Now()
	conn, err := ob.Dial(outbound.WithProbe(ctx), "tcp", target)
	if err != nil {
		rec(false, 0)
		if outbound.Debug {
			log.Printf("[健康检查] %s 拨号失败: %v", name, err)
		}
		return
	}
	defer conn.Close()
	_ = conn.SetDeadline(deadline)

	host := target
	if h, _, e := net.SplitHostPort(target); e == nil {
		host = h
	}
	var rw net.Conn = conn
	if useTLS {
		tc := tls.Client(conn, &tls.Config{ServerName: host, MinVersion: tls.VersionTLS12})
		if err := tc.HandshakeContext(ctx); err != nil {
			rec(false, 0)
			if outbound.Debug {
				log.Printf("[健康检查] %s TLS 握手失败: %v", name, err)
			}
			return
		}
		rw = tc
	}
	req := fmt.Sprintf("GET %s HTTP/1.1\r\nHost: %s\r\nUser-Agent: pv-health\r\nAccept: */*\r\nConnection: close\r\n\r\n", path, host)
	if _, err := rw.Write([]byte(req)); err != nil {
		rec(false, 0)
		return
	}
	br := bufio.NewReaderSize(rw, 4<<10)
	line, err := br.ReadString('\n')
	if err != nil {
		rec(false, 0)
		return
	}
	ttfb := time.Since(t0)
	if !strings.Contains(line, "200") && !strings.Contains(line, "204") && !strings.Contains(line, "202") {
		rec(false, 0)
		if outbound.Debug {
			log.Printf("[健康检查] %s 返回异常: %s", name, strings.TrimSpace(line))
		}
		return
	}
	rec(true, ttfb)

	// 冷启动抢跑：整轮要 7 秒，这期间 url-test 会一直停在 Members[0]（可能是个死节点）。
	// 第一个探测成功的节点立刻刷新一次选择，让用户从第 1 秒起就走活节点。
	if s.promoteNode(r, name) {
		// 冷启动抢跑只做临时切换，不结束启动选点阶段：
		// 等整轮探测结束再做「上次节点 → 同国家 → 其他国家」的最终落定。
		r.applyHealthState(s, false)
	}
}

// promoteNode 记录"本快照第一个探活的节点"，返回是否是第一次。
func (s *Snapshot) promoteNode(r *Router, name string) bool {
	if s.promoted.Load() {
		return false
	}
	if s.promoted.CompareAndSwap(false, true) {
		log.Printf("[健康检查] 冷启动首个活节点 %s，立即提为当前选择", name)
		return true
	}
	return false
}

// leaseOf 用指定快照借一个出站，返回释放函数。
// 快照已退休时不借：此时出站可能已被关闭，探了也没意义。
func (s *Snapshot) leaseOf(name string) (outbound.Outbound, func()) {
	if s.retired.Load() {
		return nil, func() {}
	}
	s.refs.Add(1)
	if s.retired.Load() {
		// 加引用和退休撞上了，退回去，别把已关闭的快照借出去。
		s.refs.Add(-1)
		return nil, func() {}
	}
	return s.resolve(name, 0, ""), func() { s.Release() }
}

// applyHealth 把探测结果落成分组选择。每组只看自己规格下的那份统计。
func (r *Router) applyHealth(s *Snapshot) {
	r.applyHealthState(s, true)
}

// applyHealthState 的 final 表示整轮探测是否已经结束：
// 冷启动抢跑（final=false）只做临时选路，启动偏好的最终落定与 select 兜底要等完整结果。
func (r *Router) applyHealthState(s *Snapshot, final bool) {
	r.applyMu.Lock()
	defer r.applyMu.Unlock()
	aliveOf := func(g *Group) []string {
		out := make([]string, 0, len(g.Members))
		for _, m := range g.Members {
			if st := r.statFor(g, m); st != nil && st.ok.Load() {
				out = append(out, m)
			}
		}
		return out
	}
	pref, startup := r.startupPreference()
	anyAlive := false

	for _, g := range s.groups {
		alive := aliveOf(g)
		if len(alive) > 0 {
			anyAlive = true
		}
		switch g.Type {
		case "url-test":
			if len(alive) == 0 {
				continue // 全挂就保持上一次的选择，别把用户踢到黑窟窿里
			}
			sortAliveByDelay(r, g, alive)
			best := alive[0]
			cur := g.Pick()
			if startup {
				// 启动首轮：优先关闭前选中的节点；不可用再选同国家最快；最后才看其他国家。
				ref := pref
				if ref == "" {
					ref = cur
				}
				best = r.pickAliveByPreference(g, alive, ref)
				g.setAuto(best)
				continue
			}
			curAlive := aliveContains(alive, cur)
			if !curAlive {
				// 当前节点挂了：以它的国家为第一顺位找替补（国家识别不出时退回启动偏好），
				// 同国家没有存活节点再按延迟选其他国家的。
				ref := cur
				if nodeCountry(ref) == "" {
					ref = pref
				}
				best = r.pickAliveByPreference(g, alive, ref)
			} else if cur != "" && cur != best {
				tol := defaultTolerance
				if g.Tolerance > 0 {
					tol = time.Duration(g.Tolerance) * time.Millisecond
				}
				// 粘性：只要当前节点还活着，就要求新节点"明显更快"才切换 ——
				// 差值既要超出迟滞 tolerance，又要至少快一倍（best + max(tol, best)）。
				// 起因：64 个节点延迟都在 80~120ms 时 50ms 迟滞挡不住抖动，
				// url-test 每轮健康检查都可能换节点（新加坡2↔新加坡4…），
				// 出口 IP 跟着变 → YouTube/Google 判定会话 IP 不一致，直接回
				// "异常流量 / 视频无法播放"（实测 146.235.17.47 ≠ 13.197.74.146）。
				bestD := time.Duration(0)
				curD := time.Duration(0)
				if st := r.statFor(g, best); st != nil {
					bestD = time.Duration(st.delay.Load()) * time.Millisecond
				}
				if st := r.statFor(g, cur); st != nil {
					curD = time.Duration(st.delay.Load()) * time.Millisecond
				}
				margin := tol
				if bestD > margin {
					margin = bestD
				}
				if curD <= bestD+margin {
					best = cur
				}
			}
			g.setAuto(best)

		case "fallback":
			if len(alive) == 0 {
				continue
			}
			if startup {
				// 启动阶段同样优先上次节点 → 同国家存活 → 原顺序首个存活。
				best := ""
				if pref != "" && aliveContains(alive, pref) {
					best = pref
				} else if pref != "" {
					for _, m := range alive {
						if sameCountry(m, pref) {
							best = m
							break
						}
					}
				}
				if best == "" {
					best = alive[0]
				}
				g.setAuto(best)
				continue
			}
			// 保持成员顺序里的第一个活节点（fallback 的语义是优先级，不是速度）。
			aliveSet := make(map[string]bool, len(alive))
			for _, m := range alive {
				aliveSet[m] = true
			}
			for _, m := range g.Members {
				if aliveSet[m] {
					g.setAuto(m)
					break
				}
			}

		case "load-balance":
			if len(alive) == 0 {
				continue
			}
			g.setAlive(alive)

		case "select":
			// 只在启动完整首轮兜底：上次选中的具体节点已确认不可用时，
			// 先切到同国家存活节点，再退到其他国家存活节点；后续不覆盖用户手动选择。
			if final && startup && g.Name == s.fallbackName() {
				r.applyStartupSelectFallback(s, g, pref)
			}
		}
	}
	if final && startup && anyAlive {
		r.clearStartupPending()
	}
}

func (r *Router) logRound(s *Snapshot, names []string, probed int, took time.Duration) {
	var alive, dead int
	for _, n := range names {
		if v, ok := r.stats.Load(n); ok {
			if v.(*nodeStat).ok.Load() {
				alive++
			} else {
				dead++
			}
		}
	}
	var acts []string
	for _, g := range s.groups {
		if g.Type == "url-test" || g.Type == "fallback" {
			// 空组（proxies: [] 或 use: 的 provider 拉取失败）必须跳过：
			// g.Members[0] 会在 len==0 时 panic，把整个进程带走。
			if len(g.Members) == 0 {
				continue
			}
			if now := g.Current(); now != g.Members[0] || len(g.Members) == 1 {
				acts = append(acts, fmt.Sprintf("%s→%s", g.Name, now))
			}
		}
	}
	sort.Strings(acts)
	log.Printf("[健康检查] %d 个节点：活 %d / 死 %d，耗时 %s%s",
		probed, alive, dead, took.Round(time.Millisecond), shortList(acts))
}

// shortList 把"每个组选了什么"压成一行，避免日志爆掉。
func shortList(items []string) string {
	if len(items) == 0 {
		return ""
	}
	const max = 4
	if len(items) > max {
		items = append(items[:max], fmt.Sprintf("…共 %d 组", len(items)))
	}
	return "；" + strings.Join(items, "，")
}

func splitProbeURL(raw string) (target, path string) {
	u, err := url.Parse(raw)
	if err != nil || u.Host == "" {
		return "www.gstatic.com:80", "/generate_204"
	}
	host := u.Hostname()
	port := u.Port()
	if port == "" {
		if u.Scheme == "https" {
			port = "443"
		} else {
			port = "80"
		}
	}
	path = u.Path
	if path == "" {
		path = "/"
	}
	return net.JoinHostPort(host, port), path
}
