package track

import (
	"testing"
	"time"
)

// BUG-12 回归：即使误把空连接传入 WrapClient/WrapRemote，
// 计数包装的 Close/Read/Write 也必须返回错误而不是空指针崩溃。
func TestCountConnNilUnderlyingIsSafe(t *testing.T) {
	tr := New()
	tc := tr.Add(Meta{Network: "tcp"}, nil)
	defer tc.Done()

	for _, w := range []interface {
		Read([]byte) (int, error)
		Write([]byte) (int, error)
		Close() error
		SetDeadline(time.Time) error
	}{WrapClient(nil, tc), WrapRemote(nil, tc)} {
		if _, err := w.Read(make([]byte, 1)); err == nil {
			t.Fatalf("空连接 Read 应返回错误")
		}
		if _, err := w.Write([]byte("x")); err == nil {
			t.Fatalf("空连接 Write 应返回错误")
		}
		if err := w.Close(); err == nil {
			t.Fatalf("空连接 Close 应返回错误")
		}
		if err := w.SetDeadline(time.Time{}); err == nil {
			t.Fatalf("空连接 SetDeadline 应返回错误")
		}
	}
}