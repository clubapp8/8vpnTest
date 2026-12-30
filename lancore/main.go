// lancore runs Lantern's core (radiance) as a separate process for 8VPN.
// Build with -tags novpn: there is no TUN device, only a local SOCKS5/HTTP listener.
package main

import (
	"context"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"os"
	"os/signal"
	"path/filepath"
	"syscall"
	"time"

	"github.com/getlantern/radiance/backend"
)

const version = "0.5"

// stdout carries only the JSON events.
var stdout io.Writer = os.Stdout

func main() {
	// Anything radiance or its libraries print goes to stderr.
	os.Stdout = os.Stderr
	_ = os.Setenv("RADIANCE_DISABLE_STDOUT_LOG", "true")

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	go func() {
		<-ctx.Done()
		// Last resort if closing the backend hangs.
		time.Sleep(15 * time.Second)
		os.Exit(1)
	}()
	if err := run(ctx, os.Args[1:]); err != nil {
		emit("status", map[string]any{"status": "failed", "error": err.Error()})
		os.Exit(1)
	}
}

func run(ctx context.Context, args []string) error {
	if len(args) == 0 {
		return errors.New("usage: lancore version | probe -data-dir DIR | connect -data-dir DIR [-port N] [-server TAG] | locations -data-dir DIR | quota -data-dir DIR | account -data-dir DIR | login -data-dir DIR | logout -data-dir DIR")
	}
	switch args[0] {
	case "version":
		emit("version", map[string]any{"version": version})
		return nil
	case "probe":
		return probe(args[1:])
	case "connect":
		return connect(ctx, args[1:], os.Stdin)
	case "locations", "quota":
		return query(ctx, args[0], args[1:])
	case "account", "login", "logout":
		return accountCommand(ctx, args[0], args[1:], os.Stdin)
	}
	return fmt.Errorf("unknown command %q", args[0])
}

// probe starts the backend and closes it again, without connecting.
func probe(args []string) error {
	fs := flag.NewFlagSet("probe", flag.ContinueOnError)
	dir := fs.String("data-dir", "", "directory for Lantern's data and logs")
	if err := fs.Parse(args); err != nil {
		return err
	}
	if *dir == "" {
		return errors.New("-data-dir is required")
	}
	logs := filepath.Join(*dir, "logs")
	if err := os.MkdirAll(logs, 0o700); err != nil {
		return err
	}
	b, err := backend.NewLocalBackend(context.Background(), backend.Options{
		DataDir:  *dir,
		LogDir:   logs,
		LogLevel: "info",
		Locale:   "fa-IR",
	})
	if err != nil {
		return fmt.Errorf("create backend: %w", err)
	}
	b.Start()
	b.Close()
	emit("status", map[string]any{"state": "ok"})
	return nil
}

// emit writes one JSON event per line, like orcore.
func emit(event string, fields map[string]any) {
	fields["event"] = event
	_ = json.NewEncoder(stdout).Encode(fields)
}
