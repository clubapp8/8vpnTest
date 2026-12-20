// warpcore: standalone Cloudflare WARP / MASQUE core.
//
//	warpcore register --out warp.json
//	warpcore --bind 127.0.0.1:10808 --config warp.json [--http h2|h3|auto] [--endpoint IP:443] [--sni NAME]
package main

import (
	"context"
	"flag"
	"fmt"
	"log"
	"os"
	"os/signal"
	"syscall"
	"time"
)

func main() {
	if len(os.Args) > 1 && os.Args[1] == "register" {
		fs := flag.NewFlagSet("register", flag.ExitOnError)
		out := fs.String("out", "warp.json", "where to save the identity")
		fs.Parse(os.Args[2:])
		cfg, err := register()
		if err != nil {
			log.Fatal(err)
		}
		if err := saveConfig(*out, cfg); err != nil {
			log.Fatal(err)
		}
		fmt.Println("registered device", cfg.Identity.DeviceID, "->", *out)
		return
	}

	bind := flag.String("bind", "127.0.0.1:10808", "local SOCKS5 address")
	path := flag.String("config", "warp.json", "config file")
	endpoint := flag.String("endpoint", "", "override endpoint host:port")
	sni := flag.String("sni", "", "override TLS SNI")
	httpv := flag.String("http", "", "h2, h3 or auto (default: from config, else auto)")
	_ = flag.String("log-level", "info", "log level")
	flag.Parse()

	cfg, err := loadConfig(*path)
	if err != nil {
		log.Fatal(err)
	}
	if *endpoint != "" {
		cfg.Endpoint = *endpoint
	}
	if *sni != "" {
		cfg.SNI = *sni
	}
	if *httpv == "h2" || *httpv == "h3" || *httpv == "auto" {
		cfg.HTTP = *httpv
	}

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	tun, err := newTunnel(cfg)
	if err != nil {
		log.Fatal(err)
	}
	go func() {
		if err := serveSOCKS5(ctx, *bind, tun, cfg.DNS); err != nil && ctx.Err() == nil {
			log.Fatal(err)
		}
	}()

	backoff := time.Second
	for ctx.Err() == nil {
		s, err := dialMasque(ctx, cfg) // the context also carries the session: no cancel on success
		if err != nil {
			log.Printf("connect failed: %v (retry in %s)", err, backoff)
			select {
			case <-time.After(backoff):
			case <-ctx.Done():
			}
			if backoff < 30*time.Second {
				backoff *= 2
			}
			continue
		}
		backoff = time.Second
		log.Printf("MASQUE up, SOCKS5 on %s", *bind)
		fmt.Println("WARPCORE_READY", *bind) // the app waits for this line
		pctx, pcancel := context.WithCancel(ctx)
		err = tun.pump(pctx, s)
		pcancel()
		s.Close()
		log.Printf("tunnel down: %v", err)
	}
}
