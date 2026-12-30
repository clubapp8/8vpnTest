package main

import (
	"context"
	"errors"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"testing"
	"time"

	"github.com/openrung/openrung/connectcore/client"
)

const testConfig = `{"route":{"auto_detect_interface":true}}`

// fakeSingBox writes a shell script that stands in for the sing-box binary.
func fakeSingBox(t *testing.T, body string) string {
	t.Helper()
	if runtime.GOOS == "windows" {
		t.Skip("needs /bin/sh")
	}
	path := filepath.Join(t.TempDir(), "sing-box")
	if err := os.WriteFile(path, []byte("#!/bin/sh\n"+body+"\n"), 0o700); err != nil {
		t.Fatal(err)
	}
	return path
}

// The config files hold relay credentials, so none may be left behind.
func wantEmptyDir(t *testing.T, dir string) {
	t.Helper()
	files, err := os.ReadDir(dir)
	if err != nil || len(files) != 0 {
		t.Fatalf("left in %s: %v, err = %v", dir, files, err)
	}
}

func exitReport(t *testing.T, done <-chan error) error {
	t.Helper()
	select {
	case err := <-done:
		return err
	case <-time.After(10 * time.Second):
		t.Fatal("no exit report")
		return nil
	}
}

func TestRuntimeStop(t *testing.T) {
	rt := singBoxRuntime{runner: client.SingBoxRunner{Path: fakeSingBox(t, "exec sleep 30")}, dir: t.TempDir()}
	run, err := rt.Run(context.Background(), []byte(testConfig))
	if err != nil {
		t.Fatal(err)
	}
	if err := run.Stop(time.Second); err != nil {
		t.Fatal(err)
	}
	wantEmptyDir(t, rt.dir)
	if err := exitReport(t, run.Done()); err != nil {
		t.Fatalf("done = %v, want nil after Stop", err)
	}
}

func TestRuntimeCrash(t *testing.T) {
	var lines []string
	output := &lineWriter{emit: func(s string) { lines = append(lines, s) }}
	rt := singBoxRuntime{
		runner: client.SingBoxRunner{Path: fakeSingBox(t, "echo boom >&2; exit 3"), Stdout: output, Stderr: output},
		dir:    t.TempDir(),
	}
	run, err := rt.Run(context.Background(), []byte(testConfig))
	if err != nil {
		t.Fatal(err)
	}
	if err := exitReport(t, run.Done()); err == nil || !strings.HasPrefix(err.Error(), "sing-box exited") {
		t.Fatalf("done = %v", err)
	}
	if strings.Join(lines, "|") != "boom" {
		t.Fatalf("lines = %q", lines)
	}
	wantEmptyDir(t, rt.dir)
	if err := run.Stop(time.Second); err != nil {
		t.Fatalf("Stop after exit: %v", err)
	}
}

func TestRuntimeDoesNotStart(t *testing.T) {
	cancelled, cancel := context.WithCancel(context.Background())
	cancel()
	dir := t.TempDir()
	missing := singBoxRuntime{runner: client.SingBoxRunner{Path: filepath.Join(dir, "missing")}, dir: t.TempDir()}

	if _, err := missing.Run(cancelled, []byte(testConfig)); !errors.Is(err, context.Canceled) {
		t.Fatalf("err = %v, want context.Canceled", err)
	}
	for _, config := range []string{testConfig, `{}`, `not json`} {
		if _, err := missing.Run(context.Background(), []byte(config)); err == nil {
			t.Errorf("Run(%q): want an error", config)
		}
	}
	wantEmptyDir(t, missing.dir)
}
