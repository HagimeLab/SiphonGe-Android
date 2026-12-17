package outbound

import (
	"bytes"
	"io"
	"net"
	"testing"
)

type memWriter struct{ b bytes.Buffer }

func (w *memWriter) Write(p []byte) (int, error) { return w.b.Write(p) }

// TestVisionRoundTrip 锁住 Vision 帧格式：写端产出必须能被读端原样还原，
// 且在检测到内层 TLS 应用数据后正确切到裸流。
func TestVisionRoundTrip(t *testing.T) {
	uuid := bytes.Repeat([]byte{0xAB}, 16)
	var out memWriter
	w := newVisionWriter(&out, uuid)

	payloads := [][]byte{
		[]byte("GET /generate_204 HTTP/1.1\r\nHost: cp.cloudflare.com\r\n\r\n"),
		append([]byte{0x17, 0x03, 0x03, 0x04, 0x00}, bytes.Repeat([]byte{0x5A}, 1024)...), // 内层 TLS 应用数据
		[]byte("tail-after-tls"),
	}
	var want []byte
	for _, p := range payloads {
		if _, err := w.Write(p); err != nil {
			t.Fatalf("写失败: %v", err)
		}
		want = append(want, p...)
	}
	// padding 结束后应该是裸流
	raw := []byte("raw-after-vision")
	if _, err := w.Write(raw); err != nil {
		t.Fatalf("写裸流失败: %v", err)
	}
	want = append(want, raw...)

	r := newVisionReader(bytes.NewReader(out.b.Bytes()), uuid)
	got, err := io.ReadAll(r)
	if err != nil {
		t.Fatalf("读失败: %v", err)
	}
	if !bytes.Equal(got, want) {
		t.Fatalf("回环不一致: got %d 字节, want %d 字节", len(got), len(want))
	}
}

// TestVisionReaderPassthrough 服务端未做 Vision 封装时，读端必须直接放行裸流。
func TestVisionReaderPassthrough(t *testing.T) {
	uuid := bytes.Repeat([]byte{0xAB}, 16)
	raw := []byte("HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n")
	r := newVisionReader(bytes.NewReader(raw), uuid)
	got, err := io.ReadAll(r)
	if err != nil {
		t.Fatalf("读失败: %v", err)
	}
	if !bytes.Equal(got, raw) {
		t.Fatalf("裸流未原样返回: %q", got)
	}
}

// TestVisionEmitEmpty 首包无业务数据时，要能发出一个纯 padding 块把头带出去。
func TestVisionEmitEmpty(t *testing.T) {
	uuid := bytes.Repeat([]byte{0xCD}, 16)
	hdr := []byte("VLESS-HEADER-BYTES")
	var out memWriter
	w := newVisionWriter(&out, uuid)
	w.setPrefix(hdr)
	if err := w.emitEmpty(); err != nil {
		t.Fatalf("emitEmpty 失败: %v", err)
	}
	b := out.b.Bytes()
	if !bytes.HasPrefix(b, hdr) {
		t.Fatal("首块没有带出 VLESS 头")
	}
	if len(b) < len(hdr)+vUUIDLen+5+900 {
		t.Fatalf("padding 不足，头容易被识别：总长 %d", len(b))
	}
	if !bytes.Equal(b[len(hdr):len(hdr)+vUUIDLen], uuid) {
		t.Fatal("首块 UUID 不对")
	}
}

// TestVisionReaderShortPassthrough 非 Vision 服务端返回不足 16 字节时不能丢失。
func TestVisionReaderShortPassthrough(t *testing.T) {
	uuid := bytes.Repeat([]byte{0xAB}, 16)
	raw := []byte("OK")
	r := newVisionReader(bytes.NewReader(raw), uuid)
	got, err := io.ReadAll(r)
	if err != nil {
		t.Fatalf("读失败: %v", err)
	}
	if !bytes.Equal(got, raw) {
		t.Fatalf("短裸流被丢弃: got %q want %q", got, raw)
	}
}

// TestVisionReaderDirectWaitsFrameEnd 锁定 peel 时序：
// Direct 帧的 content 读出来时不能立刻切裸 TCP，必须等 padding 也消费完；
// 否则跨外层 TLS 记录的 Direct 帧会被提前剥掉，后续帧尾/裸流错位。
func TestVisionReaderDirectWaitsFrameEnd(t *testing.T) {
	uuid := bytes.Repeat([]byte{0xAB}, 16)
	content := []byte("hello-direct-frame")
	pad := 7

	var frame bytes.Buffer
	frame.Write(uuid)
	frame.Write([]byte{vCmdDirect, byte(len(content) >> 8), byte(len(content)), byte(pad >> 8), byte(pad)})
	frame.Write(content)
	frame.Write(make([]byte, pad))

	rawTail := []byte("raw-inner-tls-bytes")
	directCalled := false
	r := newVisionReader(bytes.NewReader(frame.Bytes()), uuid)
	r.raw = bytes.NewReader(rawTail)
	r.onDirect = func() { directCalled = true }

	gotFirst := make([]byte, len(content))
	n, err := r.Read(gotFirst)
	if err != nil || n != len(content) {
		t.Fatalf("首次读 content 失败: n=%d err=%v", n, err)
	}
	if !bytes.Equal(gotFirst[:n], content) {
		t.Fatalf("content 不一致: %q", gotFirst[:n])
	}
	if directCalled {
		t.Fatal("padding 尚未消费就触发了 onDirect/SetPeeled")
	}

	gotTail, err := io.ReadAll(r)
	if err != nil {
		t.Fatalf("读裸流失败: %v", err)
	}
	if !directCalled {
		t.Fatal("进入裸流阶段前没有触发 onDirect")
	}
	if !bytes.Equal(gotTail, rawTail) {
		t.Fatalf("裸流不一致: got %q want %q", gotTail, rawTail)
	}
}

// TestPeelConnDrainsBuffered 切裸前 peelConn 里残留的同记录字节不能丢。
func TestPeelConnDrainsBuffered(t *testing.T) {
	client, server := net.Pipe()
	defer client.Close()
	defer server.Close()

	body := []byte("0123456789")
	rawAfter := []byte("RAWD")
	go func() {
		rec := append([]byte{0x17, 0x03, 0x03, 0x00, byte(len(body))}, body...)
		_, _ = server.Write(rec)
		_, _ = server.Write(rawAfter)
	}()

	pc := newPeelConn(client)
	head := make([]byte, 5)
	if _, err := io.ReadFull(pc, head); err != nil {
		t.Fatalf("读记录头失败: %v", err)
	}
	pc.SetPeeled()
	rest := make([]byte, len(body))
	if _, err := io.ReadFull(pc, rest); err != nil {
		t.Fatalf("读残留记录体失败: %v", err)
	}
	if !bytes.Equal(rest, body) {
		t.Fatalf("残留记录体丢失: got %q want %q", rest, body)
	}
	gotRaw := make([]byte, len(rawAfter))
	if _, err := io.ReadFull(pc, gotRaw); err != nil {
		t.Fatalf("读裸流失败: %v", err)
	}
	if !bytes.Equal(gotRaw, rawAfter) {
		t.Fatalf("裸流不一致: got %q", gotRaw)
	}
}

func buildServerHelloRecord(cipher uint16) []byte {
	body := make([]byte, 0, 64)
	body = append(body, 0x03, 0x03)                        // legacy_version
	body = append(body, make([]byte, 32)...)               // random
	body = append(body, 0)                                 // session_id length
	body = append(body, byte(cipher>>8), byte(cipher))     // cipher suite
	body = append(body, 0)                                 // compression
	body = append(body, 0, 0)                              // extensions length
	rec := make([]byte, 0, 5+4+len(body))
	rec = append(rec, 0x16, 0x03, 0x03)
	hsLen := len(body)
	rec = append(rec, byte((4+hsLen)>>8), byte(4+hsLen))
	rec = append(rec, 0x02, byte(hsLen>>16), byte(hsLen>>8), byte(hsLen))
	rec = append(rec, body...)
	return rec
}

// TestObserveServerHelloChunked 分片读取也要识别出 TLS1.3，否则永远无法 splice。
func TestObserveServerHelloChunked(t *testing.T) {
	rec := buildServerHelloRecord(0x1301)
	ccs := []byte{0x14, 0x03, 0x03, 0x00, 0x01, 0x01}
	for _, withCCS := range []bool{false, true} {
		data := rec
		if withCCS {
			data = append(append([]byte(nil), ccs...), rec...)
		}
		c := &vlessConn{}
		for i := range data {
			c.observeServerHello(data[i : i+1])
		}
		if !c.tls13.Load() || !c.sniffDone {
			t.Fatalf("chunked ServerHello 漏判 TLS1.3 (ccs=%v): tls13=%v done=%v", withCCS, c.tls13.Load(), c.sniffDone)
		}
	}

	// 0x1305 Xray 明确不做 splice
	c := &vlessConn{}
	rec1305 := buildServerHelloRecord(0x1305)
	c.observeServerHello(rec1305)
	if c.tls13.Load() {
		t.Fatal("0x1305 不应开启 TLS1.3 splice")
	}

	// 非 TLS 明文字符串必须快速结束嗅探
	c2 := &vlessConn{}
	c2.observeServerHello([]byte("HTTP/1.1 200 OK\r\n\r\n"))
	if c2.tls13.Load() || !c2.sniffDone {
		t.Fatal("非 TLS 流量不应被当成 TLS1.3")
	}
}

// TestVisionWriterSpliceSwitch 只有第二个完整应用数据记录才发 Direct，且 Direct 帧写出后才切裸写。
func TestVisionWriterSpliceSwitch(t *testing.T) {
	uuid := bytes.Repeat([]byte{0xAB}, 16)
	var outer, raw bytes.Buffer
	w := newVisionWriter(&outer, uuid)
	w.raw = &raw
	w.splice = true
	w.allowDirect = func() bool { return true }

	handshake := []byte{0x16, 0x03, 0x03, 0x00, 0x04, 1, 2, 3, 4}
	if _, err := w.Write(handshake); err != nil {
		t.Fatalf("写握手失败: %v", err)
	}
	app1 := append([]byte{0x17, 0x03, 0x03, 0x00, 0x04}, bytes.Repeat([]byte{'a'}, 4)...)
	if _, err := w.Write(app1); err != nil {
		t.Fatalf("写第一块 appdata 失败: %v", err)
	}
	if w.peeledUp() {
		t.Fatal("第一块 appdata 不应触发 peel")
	}
	app2 := append([]byte{0x17, 0x03, 0x03, 0x00, 0x04}, bytes.Repeat([]byte{'b'}, 4)...)
	if _, err := w.Write(app2); err != nil {
		t.Fatalf("写第二块 appdata 失败: %v", err)
	}
	if !w.peeledUp() {
		t.Fatal("第二块 appdata 后应切换裸写")
	}
	rawPayload := []byte("RAW-PAYLOAD")
	if _, err := w.Write(rawPayload); err != nil {
		t.Fatalf("写裸流失败: %v", err)
	}
	if raw.String() != string(rawPayload) {
		t.Fatalf("裸写内容不对: got %q want %q", raw.String(), rawPayload)
	}
	if bytes.Contains(outer.Bytes(), rawPayload) {
		t.Fatal("切裸后的载荷仍被写进外层 TLS")
	}
}

type closeSpyConn struct {
	net.Conn
	closed bool
}

func (c *closeSpyConn) Close() error {
	c.closed = true
	return nil
}

// TestVlessConnCloseSuppressesOuterTLS 切流后关闭连接时，不能向外层 TLS/REALITY 写 close_notify。
func TestVlessConnCloseSuppressesOuterTLS(t *testing.T) {
	raw := &closeSpyConn{}
	stream := &closeSpyConn{}
	c := &vlessConn{Conn: raw, stream: stream, splice: true}
	c.peeled.Store(true)
	if err := c.Close(); err != nil {
		t.Fatalf("Close 失败: %v", err)
	}
	if stream.closed {
		t.Fatal("切裸后仍关闭了外层 TLS/REALITY 连接（会写出 close_notify 污染裸 TCP）")
	}
	if !raw.closed {
		t.Fatal("底层 TCP 未被关闭")
	}
}
