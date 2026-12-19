package config

// TUN MTU 的合法范围与默认值（与 WireGuard 出站配置同一区间，避免大包被下游分片/丢弃）。
const (
	DefaultTunMTU = 1500
	MinTunMTU     = 576
	MaxTunMTU     = 9000
)

// TunMTU 读取 tun: 段的 mtu 字段（整数或数字字符串均接受）。
//
// 返回值：
//   - present=false：配置没写 tun.mtu（调用方沿用默认值）；
//   - present=true, valid=false：写了但无法解析或超出 576–9000（调用方沿用默认值并告警）；
//   - present=true, valid=true：mtu 为生效值。
func TunMTU(c *Config) (mtu int, present, valid bool) {
	if c == nil || c.TunRaw == nil {
		return 0, false, false
	}
	v, ok := c.TunRaw["mtu"]
	if !ok || v == nil {
		return 0, false, false
	}
	n := num(c.TunRaw, "mtu")
	if n < MinTunMTU || n > MaxTunMTU {
		return 0, true, false
	}
	return n, true, true
}
