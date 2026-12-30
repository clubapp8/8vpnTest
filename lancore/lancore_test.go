package main

import (
	"bytes"
	"context"
	"encoding/json"
	"strings"
	"testing"
	"time"

	"github.com/getlantern/radiance/account"
)

func TestParseConnect(t *testing.T) {
	cfg, err := parseConnect([]string{"-data-dir", "d", "-port", "1080", "-server", "x"})
	if err != nil {
		t.Fatal(err)
	}
	if cfg.dataDir != "d" || cfg.port != 1080 || cfg.server != "x" || cfg.routing != "full" || cfg.adBlock || cfg.skipDirect || cfg.timeout != 90*time.Second {
		t.Fatalf("unexpected config: %+v", cfg)
	}
	for _, args := range [][]string{
		{},
		{"-data-dir", "d", "-port", "70000"},
		{"-data-dir", "d", "-timeout", "0s"},
		{"-data-dir", "d", "extra"},
		{"-data-dir", "d", "-routing", "other"},
	} {
		if _, err := parseConnect(args); err == nil {
			t.Errorf("parseConnect(%q): no error", args)
		}
	}
}

func TestParseConnectSwitches(t *testing.T) {
	cfg, err := parseConnect([]string{"-data-dir", "d", "-routing", "smart", "-ad-block", "-skip-direct"})
	if err != nil {
		t.Fatal(err)
	}
	if cfg.routing != "smart" || !cfg.adBlock || !cfg.skipDirect {
		t.Fatalf("unexpected config: %+v", cfg)
	}
}

func TestDeviceIDIsKept(t *testing.T) {
	dir := t.TempDir()
	first, err := deviceID(dir)
	if err != nil {
		t.Fatal(err)
	}
	second, err := deviceID(dir)
	if err != nil {
		t.Fatal(err)
	}
	if len(first) != 32 || first != second {
		t.Fatalf("IDs %q and %q", first, second)
	}
}

func TestReadCommands(t *testing.T) {
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	commands := readCommands(ctx, strings.NewReader("{\"cmd\":\"select\",\"tag\":\"a\"}\nnot json\n"))
	for _, want := range []command{{Cmd: "select", Tag: "a"}, {}} {
		select {
		case got := <-commands:
			if got != want {
				t.Fatalf("got %+v, want %+v", got, want)
			}
		case <-time.After(5 * time.Second):
			t.Fatal("no command")
		}
	}
}

func TestEmitDataCap(t *testing.T) {
	var out bytes.Buffer
	old := stdout
	stdout = &out
	defer func() { stdout = old }()

	emitDataCap(nil)
	if out.Len() != 0 {
		t.Fatalf("output for nil: %s", out.String())
	}

	emitDataCap(&account.DataCapInfo{
		Enabled: true,
		Usage:   &account.DataCapUsageDetails{BytesAllotted: "100", BytesUsed: "140"},
	})
	var event map[string]any
	if err := json.Unmarshal(out.Bytes(), &event); err != nil {
		t.Fatal(err)
	}
	if event["event"] != "datacap" || event["bytes_left"] != float64(0) || event["bytes_used"] != float64(140) {
		t.Fatalf("unexpected event: %v", event)
	}
}
