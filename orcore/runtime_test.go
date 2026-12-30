package main

import (
	"os"
	"strings"
	"testing"
	"time"

	"github.com/openrung/openrung/connectcore/client"
)

// With ORCORE_SAMPLE_CONFIG set, the config is also written there, so the
// workflow can run "sing-box check" on it.
func TestAppConfig(t *testing.T) {
	relay := relayAt("sample", "Germany", time.Now().Add(time.Hour))
	relay.ClientID = "11111111-2222-4333-8444-555555555555"
	relay.RealityPublicKey = strings.Repeat("A", 43) // 32 zero bytes in base64url
	relay.ShortID = "0123abcd"

	built, err := client.BuildSingBoxConfig(client.SingBoxConfigInput{
		Relay: relay, Mode: client.ModeProxy, ProxyListenAddress: "127.0.0.1", ProxyListenPort: 1080,
	})
	if err != nil {
		t.Fatal(err)
	}
	data, err := appConfig(built, "")
	if err != nil {
		t.Fatal(err)
	}
	if strings.Contains(string(data), "auto_detect_interface") {
		t.Fatalf("config = %s", data)
	}
	if strings.Contains(string(data), "detour\":\"upstream") {
		t.Fatalf("config = %s", data)
	}

	data, err = appConfig(built, "127.0.0.1:1819")
	if err != nil {
		t.Fatal(err)
	}
	for _, want := range []string{`"detour":"upstream"`, `"type":"socks"`, `"server_port":1819`} {
		if !strings.Contains(string(data), want) {
			t.Fatalf("no %s in config = %s", want, data)
		}
	}
	// The sample has the upstream, so "sing-box check" sees every outbound.
	if path := os.Getenv("ORCORE_SAMPLE_CONFIG"); path != "" {
		if err := os.WriteFile(path, data, 0o600); err != nil {
			t.Fatal(err)
		}
	}
}

// A relay on loopback is the WSS bridge; a detour would send its address to the upstream.
func TestUpstreamSkipsLoopbackRelay(t *testing.T) {
	data, err := appConfig([]byte(`{"route":{},"outbounds":[{"tag":"proxy","server":"127.0.0.1"}]}`), "127.0.0.1:1819")
	if err != nil || strings.Contains(string(data), "upstream") {
		t.Fatalf("config = %s, err = %v", data, err)
	}
	if _, err := appConfig([]byte(`{"route":{},"outbounds":[]}`), "127.0.0.1:1819"); err == nil {
		t.Fatal("a config without a proxy outbound must be refused")
	}
}

func TestLineWriter(t *testing.T) {
	var lines []string
	w := &lineWriter{emit: func(s string) { lines = append(lines, s) }}
	for _, part := range []string{"one\ntw", "o\r\n\nthree"} {
		if _, err := w.Write([]byte(part)); err != nil {
			t.Fatal(err)
		}
	}
	if strings.Join(lines, "|") != "one|two" {
		t.Fatalf("lines = %q", lines)
	}
}
