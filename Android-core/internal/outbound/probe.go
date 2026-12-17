package outbound

import "context"

// ProbeContext 标记"这条 ctx 用于延迟探测（测速 / 健康检查）"。
//
// 探测有严格的时间预算，一个死节点不应该把 3 次重试和退避全吃满
// （VLESS / Hysteria2 的正常拨号重试对真实流量有意义，但对探测只是拖时间）。
type probeKey struct{}

// WithProbe 返回一个标记为探测用途的 ctx。
func WithProbe(ctx context.Context) context.Context {
	return context.WithValue(ctx, probeKey{}, true)
}

// IsProbe 判断 ctx 是否来自延迟探测。
func IsProbe(ctx context.Context) bool {
	return ctx.Value(probeKey{}) != nil
}
