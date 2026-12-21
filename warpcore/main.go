// warpcore: standalone Cloudflare WARP / MASQUE core.
//
//	warpcore register --out warp.json
//	warpcore --bind 127.0.0.1:10808 --config warp.json [options]
package main

import (
	"context"
	"flag"
	"fmt"
	"log"
	"os"
	"os/signal"
	"path/filepath"
	"syscall"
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
		cfg.defaults()
		if err := saveConfig(*out, cfg); err != nil {
			log.Fatal(err)
		}
		fmt.Println("registered device", cfg.Identity.DeviceID, "->", *out)
		return
	}

	bind := flag.String("bind", "127.0.0.1:10808", "local SOCKS5 address")
	httpBind := flag.String("http-proxy", "", "local HTTP proxy address (off when empty)")
	path := flag.String("config", "warp.json", "config file (created and registered when missing)")
	endpoint := flag.String("endpoint", "", "gateway host:port; skips the scan")
	flag.StringVar(endpoint, "peer", "", "same as --endpoint")
	sni := flag.String("sni", "", "server name: auto, base, one name, or a comma list")
	flag.StringVar(sni, "masque-sni", "", "same as --sni")
	httpv := flag.String("http", "", "h2, h3 or auto")
	h2 := flag.Bool("h2", false, "same as --http h2")
	h3 := flag.Bool("h3", false, "same as --http h3")
	fp := flag.String("fingerprint", "", "TLS fingerprint of HTTP/2: chrome, chrome-120, firefox, safari, ios, edge, go")
	ech := flag.Bool("ech", false, "offer Encrypted ClientHello")
	echDNS := flag.String("ech-dns", "", "DNS server for the ECH record: udp://1.1.1.1, tcp://8.8.8.8, https://1.1.1.1/dns-query")
	echDomain := flag.String("ech-domain", "", "domain of the ECH record")
	frag := flag.Bool("fragment", false, "fragment the TLS ClientHello (HTTP/2)")
	fragSize := flag.String("fragment-size", "", "bytes per fragment, e.g. 100-200")
	fragDelay := flag.String("fragment-delay", "", "ms between fragments, e.g. 10-20")
	scan := flag.String("scan", "", "off, turbo, balanced or thorough")
	ip := flag.String("ip", "", "4, 6 or dual")
	v4 := flag.Bool("4", false, "same as --ip 4")
	v6 := flag.Bool("6", false, "same as --ip 6")
	dual := flag.Bool("dual", false, "same as --ip dual")
	opener := flag.String("opener", "", "before the QUIC handshake: off, stun, noise or quic-v2")
	dns := flag.String("dns", "", "resolver(s) inside the tunnel, comma separated")
	mtu := flag.Int("mtu", 0, "tunnel MTU (default 1280)")
	noQuick := flag.Bool("no-quick-reconnect", false, "do not try the last working gateway first")
	_ = flag.Bool("quick-reconnect", true, "try the last working gateway first (default)")
	_ = flag.String("log-level", "info", "log level")
	flag.Parse()

	cfg, err := loadConfig(*path)
	if os.IsNotExist(err) {
		log.Printf("%s does not exist, registering a WARP device", *path)
		if cfg, err = register(); err == nil {
			cfg.defaults()
			err = saveConfig(*path, cfg)
		}
	}
	if err != nil {
		log.Fatal(err)
	}
	if *endpoint != "" {
		cfg.Endpoint = *endpoint
	}
	if *sni != "" {
		cfg.SNI = *sni
	}
	switch {
	case *h2:
		cfg.HTTP = "h2"
	case *h3:
		cfg.HTTP = "h3"
	case *httpv == "h2" || *httpv == "h3" || *httpv == "auto":
		cfg.HTTP = *httpv
	}
	if *fp != "" {
		cfg.Fingerprint = *fp
	}
	if *ech {
		cfg.ECH = true
	}
	if *echDNS != "" {
		cfg.ECHDNS = *echDNS
	}
	if *echDomain != "" {
		cfg.ECHDomain = *echDomain
	}
	if *frag {
		cfg.Fragment = true
	}
	if *fragSize != "" {
		cfg.FragmentSize = *fragSize
	}
	if *fragDelay != "" {
		cfg.FragmentDelay = *fragDelay
	}
	if *scan != "" {
		cfg.Scan = *scan
	}
	switch {
	case *dual:
		cfg.IP = "dual"
	case *v6:
		cfg.IP = "6"
	case *v4:
		cfg.IP = "4"
	case *ip == "4" || *ip == "6" || *ip == "dual":
		cfg.IP = *ip
	}
	if *opener != "" {
		cfg.Opener = *opener
	}
	if *dns != "" {
		cfg.DNS = *dns
	}
	if *mtu != 0 {
		cfg.MTU = *mtu
	}
	if *noQuick {
		cfg.NoQuickReconnect = true
	}
	cfg.defaults()

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	tun, err := newTunnel(cfg)
	if err != nil {
		log.Fatal(err)
	}
	a := &app{
		cfg: cfg, cfgPath: *path, tun: tun, dial: tun, dns: dnsServers(cfg.DNS),
		st: loadState(filepath.Join(filepath.Dir(*path), "warp-state.json")),
	}
	a.res = a.resolver()

	go func() {
		if err := serveSOCKS5(ctx, *bind, a); err != nil && ctx.Err() == nil {
			log.Fatal(err)
		}
	}()
	if *httpBind != "" {
		go func() {
			if err := serveHTTPProxy(ctx, *httpBind, a); err != nil && ctx.Err() == nil {
				log.Fatal(err)
			}
		}()
	}

	first := true
	a.run(ctx, func() {
		if first {
			first = false
			fmt.Println("WARPCORE_READY", *bind) // the app waits for this line
		}
	})
}
