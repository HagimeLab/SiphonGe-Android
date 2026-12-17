package core

import (
	"testing"
	"time"
)

// Close 必须等在途热重载结束后再封口并拆资源，封口后新的重载要被拒绝。
func TestCloseWaitsInflightReload(t *testing.T) {
	inst := &Instance{cancel: func() {}}
	started := make(chan struct{})
	release := make(chan struct{})
	reloadDone := make(chan error, 1)
	go func() {
		reloadDone <- inst.withReload(func() error {
			close(started)
			<-release
			return nil
		})
	}()
	<-started

	closed := make(chan struct{})
	go func() {
		_ = inst.Close()
		close(closed)
	}()

	select {
	case <-closed:
		t.Fatal("Close 不应越过在途热重载")
	case <-time.After(50 * time.Millisecond):
	}
	close(release)
	if err := <-reloadDone; err != nil {
		t.Fatalf("在途重载应正常完成: %v", err)
	}
	select {
	case <-closed:
	case <-time.After(time.Second):
		t.Fatal("Close 应在重载结束后完成")
	}

	if err := inst.withReload(func() error { return nil }); err == nil {
		t.Fatal("Close 之后的重载应被拒绝")
	}
}