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
// path 记录从主组向下一层或多层 select 组的选择链（嵌套策略组），启动恢复时逐层应用；
// 旧版本写入的文件没有 path 字段，保持兼容。
type persistedSelection struct {
	Group  string                 `json:"group,omitempty"`
	Member string                 `json:"member,omitempty"`
	Node   string                 `json:"node,omitempty"`
	Path   []router.SelectionStep `json:"path,omitempty"`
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
	data, err := json.Marshal(persistedSelection{
		Group:  group,
		Member: member,
		Node:   node,
		Path:   r.SelectionPath(),
	})
	if err != nil {
		return
	}
	// 使用唯一临时名：MCP 离线选点与桥接层保存可能并发写同一个 selection.json，
	// 固定 .tmp 名会互相覆盖临时文件；rename 原子替换保证最终内容完整。
	tmpFile, err := os.CreateTemp(filepath.Dir(path), filepath.Base(path)+".tmp-*")
	if err != nil {
		log.Printf("[选点] 创建选点临时文件失败: %v", err)
		return
	}
	tmp := tmpFile.Name()
	if _, err := tmpFile.Write(data); err != nil {
		_ = tmpFile.Close()
		_ = os.Remove(tmp)
		log.Printf("[选点] 写入上次选点失败: %v", err)
		return
	}
	if err := tmpFile.Close(); err != nil {
		_ = os.Remove(tmp)
		log.Printf("[选点] 写入上次选点失败: %v", err)
		return
	}
	if err := os.Rename(tmp, path); err != nil {
		_ = os.Remove(tmp)
		log.Printf("[选点] 保存上次选点失败: %v", err)
	}
}
