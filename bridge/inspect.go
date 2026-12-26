//go:build android

package bridge

// InspectConfig 离线解析一份配置文件，返回节点列表与策略组结构（不启动内核、不发起任何网络请求）。
// 供 App 的 MCP 服务枚举所有已导入订阅里的节点；include-all 分组会展开顶层与本地可用 provider 的节点。
func InspectConfig(cfgPath string) string {
	return inspectConfigJSON(cfgPath)
}
