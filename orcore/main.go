// Command orcore is the OpenRung core of 8VPN, shipped in the APK as libopenrung.so.
package main

import (
	"context"
	"fmt"
	"io"
	"os"
	"os/signal"
	"syscall"
)

const usage = `usage: orcore <command> [flags]

commands:
  list      print the relay list as JSON
  connect   run a tunnel with a SOCKS5 proxy on 127.0.0.1; events are JSON lines`

func run(ctx context.Context, args []string, stdout io.Writer) error {
	if len(args) == 0 {
		return fmt.Errorf("%s", usage)
	}
	switch args[0] {
	case "list":
		return runList(ctx, args[1:], stdout)
	case "connect":
		return runConnect(ctx, args[1:], stdout)
	default:
		return fmt.Errorf("unknown command %q\n%s", args[0], usage)
	}
}

func main() {
	useAndroidDNS()
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	if err := run(ctx, os.Args[1:], os.Stdout); err != nil {
		fmt.Fprintf(os.Stderr, "orcore: %v\n", err)
		os.Exit(1)
	}
}
