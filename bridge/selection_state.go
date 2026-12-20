//go:build android

package bridge

import (
	"encoding/json"
	"log"
	"os"
	"path/filepath"

	"github.com/HagimeLab/SiphonGe/internal/router"
)

// persistedSelection 是跨 VPN 关闭/重启保留的选点状态：
// group 是主选择组，member 是用户在主组里选中的成员（可能是子分组或具体节点），
// node 是沿子分组解析出的实际叶子节点，用于下次启动按「上次节点 → 同国家 → 其他国家」选点。
type persistedSelection struct {
	Group  string `json:"group,omitempty"`
	Member string `json:"member,omitempty"`
	Node   string `json:"node,omitempty"`
}

func selectionFile(cfgPath string) string {
	if cfgPath == "" {
		return ""
	}
	if abs, err := filepath.Abs(cfgPath); err == nil {
		cfgPath = abs
	}
	return filepath.Join(filepath.Dir(cfgPath), "selection.json")
}

func loadPersistedSelection(cfgPath string) persistedSelection {
	path := selectionFile(cfgPath)
	if path == "" {
		return persistedSelection{}
	}
	data, err := os.ReadFile(path)
	if err != nil {
		return persistedSelection{}
	}
	var st persistedSelection
	if err := json.Unmarshal(data, &st); err != nil {
		log.Printf("[选点] 上次选点记录解析失败，忽略: %v", err)
		return persistedSelection{}
	}
	return st
}

func savePersistedSelection(r *router.Router, cfgPath string) {
	if r == nil {
		return
	}
	path := selectionFile(cfgPath)
	if path == "" {
		return
	}
	group, member, node := r.PrimaryLeaf()
	if group == "" || (member == "" && node == "") {
		return
	}
	data, err := json.Marshal(persistedSelection{Group: group, Member: member, Node: node})
	if err != nil {
		return
	}
	tmp := path + ".tmp"
	if err := os.WriteFile(tmp, data, 0o600); err != nil {
		log.Printf("[选点] 写入上次选点失败: %v", err)
		return
	}
	if err := os.Rename(tmp, path); err != nil {
		_ = os.Remove(tmp)
		log.Printf("[选点] 保存上次选点失败: %v", err)
	}
}