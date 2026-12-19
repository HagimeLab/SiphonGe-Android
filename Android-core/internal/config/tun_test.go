package config

import "testing"

func TestTunMTU(t *testing.T) {
	cases := []struct {
		name    string
		yaml    string
		wantMTU int
		wantOK  bool
		present bool
	}{
		{"absent", "mode: rule\n", 0, false, false},
		{"int", "tun:\n  mtu: 1400\n", 1400, true, true},
		{"string", "tun:\n  mtu: \"1280\"\n", 1280, true, true},
		{"too-small", "tun:\n  mtu: 100\n", 0, false, true},
		{"too-big", "tun:\n  mtu: 20000\n", 0, false, true},
		{"garbage", "tun:\n  mtu: abc\n", 0, false, true},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			cfg, err := Parse([]byte(c.yaml))
			if err != nil {
				t.Fatalf("Parse: %v", err)
			}
			mtu, present, valid := TunMTU(cfg)
			if present != c.present || valid != c.wantOK || mtu != c.wantMTU {
				t.Fatalf("TunMTU = (%d, %v, %v), want (%d, %v, %v)", mtu, present, valid, c.wantMTU, c.wantOK, c.present)
			}
		})
	}
	if _, present, _ := TunMTU(nil); present {
		t.Fatal("nil config should report absent")
	}
}
