package main

import (
	"bytes"
	"context"
	"io"
	"path/filepath"
	"strings"
	"testing"

	"github.com/openrung/openrung/connectcore"
)

func TestParseConnect(t *testing.T) {
	base := []string{"-data-dir", "d", "-sing-box", "s"}
	with := func(extra ...string) []string { return append(append([]string{}, base...), extra...) }

	cfg, err := parseConnect(with("-country", " de ", "-port", "1080"))
	if err != nil || cfg.country != "DE" || cfg.port != 1080 {
		t.Fatalf("cfg = %+v, err = %v", cfg, err)
	}
	if cfg.preferIPv4 {
		t.Fatal("prefer-ipv4 must be off by default")
	}
	if cfg, err := parseConnect(with("-prefer-ipv4")); err != nil || !cfg.preferIPv4 {
		t.Fatalf("cfg = %+v, err = %v", cfg, err)
	}
	if cfg, err := parseConnect(with("-upstream", "127.0.0.1:1819")); err != nil || cfg.upstream != "127.0.0.1:1819" {
		t.Fatalf("cfg = %+v, err = %v", cfg, err)
	}
	for _, args := range [][]string{
		nil,
		with("-upstream", "1819"),
		with("-upstream", "192.168.1.2:1819"),
		with("-upstream", "127.0.0.1:0"),
		{"-data-dir", "d"},
		{"-sing-box", "s"},
		with("-country", "DEU"),
		with("-country", "DE", "-relay", "x"),
		with("-port", "70000"),
		with("extra"),
	} {
		if _, err := parseConnect(args); err == nil {
			t.Errorf("parseConnect(%q): want an error", args)
		}
	}
}

func TestConnectNeedsSingBox(t *testing.T) {
	dir := t.TempDir()
	args := []string{"connect", "-data-dir", dir, "-sing-box", filepath.Join(dir, "missing")}
	if err := run(context.Background(), args, io.Discard); err == nil || !strings.HasPrefix(err.Error(), "sing-box:") {
		t.Fatalf("err = %v", err)
	}
}

func TestJSONSink(t *testing.T) {
	var out bytes.Buffer
	sink := newJSONSink(&out)
	sink.Log(connectcore.LogEntry{Line: "hi"})
	reason := "no relay"
	sink.StateChanged(connectcore.State{Status: connectcore.StatusFailed, LastError: &reason})

	want := `{"event":"log","line":"hi"}` + "\n" +
		`{"event":"status","status":"failed","error":"no relay"}` + "\n"
	if out.String() != want {
		t.Fatalf("output = %q", out.String())
	}
	if err := <-sink.done; err == nil || err.Error() != reason {
		t.Fatalf("done = %v", err)
	}
}

// Only "failed" and "disconnected" end a session, and a second end must not block.
func TestJSONSinkEnd(t *testing.T) {
	sink := newJSONSink(io.Discard)
	for _, status := range []connectcore.Status{connectcore.StatusPreparing, connectcore.StatusDisconnecting} {
		sink.StateChanged(connectcore.State{Status: status})
	}
	if len(sink.done) != 0 {
		t.Fatal("a passing status ended the session")
	}
	sink.StateChanged(connectcore.State{Status: connectcore.StatusDisconnected})
	sink.StateChanged(connectcore.State{Status: connectcore.StatusFailed})
	if err := <-sink.done; err != nil {
		t.Fatalf("done = %v, want nil", err)
	}

	sink.StateChanged(connectcore.State{Status: connectcore.StatusFailed})
	if err := <-sink.done; err == nil || err.Error() != "connect failed" {
		t.Fatalf("done = %v", err)
	}
}
