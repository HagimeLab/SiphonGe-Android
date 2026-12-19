//go:build android

package bridge

import (
	"encoding/json"
	"github.com/HagimeLab/SiphonGe/internal/logbuf"
)

func TrafficJSON() string {
	mu.RLock()
	defer mu.RUnlock()
	cur := inst
	if cur == nil {
		return `{"up":0,"down":0,"active":0}`
	}
	up, down, active := cur.Traffic()
	b, _ := json.Marshal(map[string]int64{
		"up":     up,
		"down":   down,
		"active": active,
	})
	return string(b)
}

// LogsJSON 返回最近 limit 条内核日志 JSON。
func LogsJSON(limit int32) string {
	if limit <= 0 {
		limit = 50
	}
	entries := logbuf.Default().Snapshot()
	if len(entries) > int(limit) {
		entries = entries[len(entries)-int(limit):]
	}
	b, err := json.Marshal(entries)
	if err != nil {
		return "[]"
	}
	return string(b)
}
