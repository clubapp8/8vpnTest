package main

import (
	"context"
	"crypto/rand"
	"encoding/hex"
	"errors"
	"flag"
	"fmt"
	"io"
	"net"
	"os"
	"path/filepath"
	"slices"
	"strconv"
	"strings"
	"time"

	"github.com/getlantern/radiance/account"
	"github.com/getlantern/radiance/backend"
	"github.com/getlantern/radiance/common/settings"
	"github.com/getlantern/radiance/config"
	"github.com/getlantern/radiance/events"
	"github.com/getlantern/radiance/vpn"
)

type connectConfig struct {
	dataDir    string
	port       int
	deviceID   string
	timeZone   string
	timeout    time.Duration
	server     string
	routing    string
	adBlock    bool
	skipDirect bool
}

func parseConnect(args []string) (connectConfig, error) {
	var cfg connectConfig
	fs := flag.NewFlagSet("connect", flag.ContinueOnError)
	fs.StringVar(&cfg.dataDir, "data-dir", "", "directory for Lantern's data and logs")
	fs.IntVar(&cfg.port, "port", 0, "SOCKS5/HTTP port on 127.0.0.1 (0: any free port)")
	fs.StringVar(&cfg.deviceID, "device-id", "", "device ID (empty: create once and keep in data-dir)")
	fs.StringVar(&cfg.timeZone, "timezone", "", "IANA time zone, for example Asia/Tehran")
	fs.DurationVar(&cfg.timeout, "timeout", 90*time.Second, "limit for the first connection")
	fs.StringVar(&cfg.server, "server", "", "server tag from \"locations\" (empty: automatic)")
	fs.StringVar(&cfg.routing, "routing", "full", "\"full\": everything through Lantern; \"smart\": follow Lantern's routing rules")
	fs.BoolVar(&cfg.adBlock, "ad-block", false, "block ads with Lantern's rules")
	fs.BoolVar(&cfg.skipDirect, "skip-direct", false, "with -routing smart: drop the rules that only connect directly")
	if err := fs.Parse(args); err != nil {
		return cfg, err
	}
	switch {
	case fs.NArg() > 0:
		return cfg, fmt.Errorf("unexpected argument %q", fs.Arg(0))
	case cfg.dataDir == "":
		return cfg, errors.New("-data-dir is required")
	case cfg.port < 0 || cfg.port > 65535:
		return cfg, fmt.Errorf("invalid port %d", cfg.port)
	case cfg.routing != "full" && cfg.routing != "smart":
		return cfg, fmt.Errorf("invalid -routing %q", cfg.routing)
	case cfg.timeout <= 0:
		return cfg, errors.New("-timeout must be positive")
	}
	return cfg, nil
}

// connect keeps a tunnel up until ctx ends or the tunnel stops.
func connect(ctx context.Context, args []string, input io.Reader) error {
	cfg, err := parseConnect(args)
	if err != nil {
		return err
	}
	// The path must stay valid after the chdir in prepare.
	if cfg.dataDir, err = filepath.Abs(cfg.dataDir); err != nil {
		return err
	}
	if cfg.port == 0 {
		if cfg.port, err = freePort(); err != nil {
			return fmt.Errorf("find a free port: %w", err)
		}
	}
	// Read by radiance's novpn build when it creates the inbound.
	address := net.JoinHostPort("127.0.0.1", strconv.Itoa(cfg.port))
	if err := os.Setenv("RADIANCE_SOCKS_ADDRESS", address); err != nil {
		return err
	}

	emit("status", map[string]any{"status": "connecting"})

	// The tunnel keeps the context given to ConnectVPN, so the time limit is a
	// timer that is stopped after success and not a context deadline.
	tunnelCtx, cancelTunnel := context.WithCancel(ctx)
	defer cancelTunnel()

	b, err := startBackend(tunnelCtx, cfg.dataDir, cfg.deviceID, cfg.timeZone)
	if err != nil {
		return err
	}
	defer b.Close()

	// radiance keeps these in data-dir, so they are set on every run. Before
	// ConnectVPN, so that nothing has to restart.
	if err := b.PatchSettings(settings.Settings{
		settings.SmartRoutingKey:           cfg.routing == "smart",
		settings.SmartRoutingSkipDirectKey: cfg.skipDirect,
		settings.AdBlockKey:                cfg.adBlock,
	}); err != nil {
		return fmt.Errorf("set routing settings: %w", err)
	}

	// Events arrive on separate goroutines and may be out of order, so an event
	// only wakes the loop below, which reads the current status.
	changed := make(chan string, 1)
	sub := events.Subscribe(func(evt vpn.StatusUpdateEvent) {
		select {
		case changed <- evt.Error:
		default:
		}
	})
	defer sub.Unsubscribe()

	// Like above, these only wake the loop.
	listChanged := make(chan struct{}, 1)
	configSub := events.Subscribe(func(config.NewConfigEvent) {
		select {
		case listChanged <- struct{}{}:
		default:
		}
	})
	defer configSub.Unsubscribe()
	serverChanged := make(chan struct{}, 1)
	serverSub := events.Subscribe(func(vpn.AutoSelectedEvent) {
		select {
		case serverChanged <- struct{}{}:
		default:
		}
	})
	defer serverSub.Unsubscribe()

	tag := cfg.server
	if tag == "" {
		tag = vpn.AutoSelectTag
	}
	// automatic says whether the server is chosen by Lantern.
	automatic := tag == vpn.AutoSelectTag

	timer := time.AfterFunc(cfg.timeout, cancelTunnel)
	err = b.ConnectVPN(tunnelCtx, tag)
	inTime := timer.Stop()
	switch {
	case ctx.Err() != nil: // stopped by the app while connecting
		emit("status", map[string]any{"status": "disconnected"})
		return nil
	case !inTime:
		return fmt.Errorf("no connection within %s: %w", cfg.timeout, errors.Join(err, context.DeadlineExceeded))
	case err != nil:
		return err
	}

	emit("proxy", map[string]any{"port": cfg.port})
	emit("status", map[string]any{"status": "connected"})

	var current string
	// emitServer reports the server in use when it has changed.
	emitServer := func() {
		used := tag
		if automatic {
			var err error
			if used, err = b.CurrentAutoSelectedServer(); err != nil {
				return
			}
		}
		if used == "" || used == current {
			return
		}
		current = used
		fields := map[string]any{"tag": used, "auto": automatic}
		if s, found := b.GetServerByTag(used); found {
			fields["country"] = s.Location.Country
			fields["country_code"] = s.Location.CountryCode
			fields["city"] = s.Location.City
		}
		emit("server", fields)
	}
	// emitLocations reports the server list: when it has changed, or always with force.
	var sent []location
	emitLocations := func(force bool) {
		list := locationList(b)
		if !force && (len(list) == 0 || slices.Equal(list, sent)) {
			return
		}
		sent = list
		emit("locations", map[string]any{"servers": list})
	}
	emitLocations(true)
	emitServer()
	commands := readCommands(ctx, input)

	last := vpn.Connected
	var lastError string

	// The stream behind DataCapUpdates can fail without a word, so the allowance is
	// also asked for now and every minute. The answers are emitted by the loop below.
	type capAnswer struct {
		info *account.DataCapInfo
		err  error
	}
	answers := make(chan capAnswer)
	go func() {
		poll := time.NewTicker(time.Minute)
		defer poll.Stop()
		for {
			capCtx, cancel := context.WithTimeout(tunnelCtx, 30*time.Second)
			info, err := b.DataCapInfo(capCtx)
			cancel()
			select {
			case answers <- capAnswer{info, err}:
			case <-tunnelCtx.Done():
				return
			}
			select {
			case <-poll.C:
			case <-tunnelCtx.Done():
				return
			}
		}
	}()
	// spent: the stream said the data is used up. Its word stands, because a
	// requested answer has no such mark and would take it back.
	var spent, capFailed bool

	// The ticker covers an event dropped because the channel was full.
	ticker := time.NewTicker(2 * time.Second)
	defer ticker.Stop()
	for {
		select {
		case <-ctx.Done():
			emit("status", map[string]any{"status": "disconnected"})
			return nil
		case message := <-changed:
			if message != "" {
				lastError = message
			}
		case <-ticker.C:
			emitServer()
			// The list can be empty at connect time and fill up without a config event.
			emitLocations(false)
		case <-serverChanged:
			emitServer()
		case <-listChanged:
			emitLocations(false)
		case info := <-b.DataCapUpdates():
			if info != nil {
				spent = info.Exhausted
			}
			emitDataCap(info)
		case a := <-answers:
			switch {
			case a.err != nil:
				if !capFailed { // said once, not every minute
					emit("error", map[string]any{"error": "data cap: " + a.err.Error()})
				}
				capFailed = true
			case !spent:
				capFailed = false
				emitDataCap(a.info)
			}
		case c := <-commands:
			if c.Cmd == "locations" { // the location screen was opened
				emitLocations(true)
				continue
			}
			if c.Cmd != "select" {
				emit("error", map[string]any{"error": "unknown command"})
				continue
			}
			next := c.Tag
			if next == "" {
				next = vpn.AutoSelectTag
			}
			if err := b.SelectServer(next); err != nil {
				emit("error", map[string]any{"error": err.Error()})
				continue
			}
			tag, automatic, current = next, next == vpn.AutoSelectTag, ""
			emitServer()
		}
		status := b.VPNStatus()
		if status == last {
			continue
		}
		last = status
		switch status {
		case vpn.Connected:
			emit("status", map[string]any{"status": "connected"})
		case vpn.Restarting, vpn.Connecting:
			emit("status", map[string]any{"status": "connecting"})
		case vpn.ErrorStatus, vpn.Disconnected:
			if lastError == "" {
				lastError = "tunnel stopped"
			}
			return errors.New(lastError)
		}
	}
}

// startBackend prepares dataDir (an absolute path) and starts radiance in it.
func startBackend(ctx context.Context, dataDir, id, timeZone string) (*backend.LocalBackend, error) {
	b, err := newBackend(ctx, dataDir, id, timeZone)
	if err != nil {
		return nil, err
	}
	b.Start()
	return b, nil
}

// newBackend is startBackend without starting radiance's background work.
func newBackend(ctx context.Context, dataDir, id, timeZone string) (*backend.LocalBackend, error) {
	logs, err := prepare(dataDir)
	if err != nil {
		return nil, err
	}
	if id == "" {
		if id, err = deviceID(dataDir); err != nil {
			return nil, fmt.Errorf("device ID: %w", err)
		}
	}
	b, err := backend.NewLocalBackend(ctx, backend.Options{
		DataDir:  dataDir,
		LogDir:   logs,
		LogLevel: "info",
		Locale:   "fa-IR",
		DeviceID: id,
		TimeZone: timeZone,
	})
	if err != nil {
		return nil, fmt.Errorf("create backend: %w", err)
	}
	return b, nil
}

// prepare creates the folders and moves the process into dataDir: an Android app
// process cannot write to its default working directory, and sing-box opens
// "lantern.log" relative to it.
func prepare(dataDir string) (logs string, err error) {
	logs = filepath.Join(dataDir, "logs")
	tmp := filepath.Join(dataDir, "tmp")
	for _, dir := range []string{logs, tmp} {
		if err := os.MkdirAll(dir, 0o700); err != nil {
			return "", err
		}
	}
	if err := os.Setenv("TMPDIR", tmp); err != nil {
		return "", err
	}
	return logs, os.Chdir(dataDir)
}

// deviceID returns the ID saved in dataDir, creating it on first use.
func deviceID(dataDir string) (string, error) {
	path := filepath.Join(dataDir, "device-id")
	saved, err := os.ReadFile(path)
	if err == nil {
		if id := strings.TrimSpace(string(saved)); id != "" {
			return id, nil
		}
	} else if !errors.Is(err, os.ErrNotExist) {
		return "", err
	}
	raw := make([]byte, 16)
	if _, err := rand.Read(raw); err != nil {
		return "", err
	}
	id := hex.EncodeToString(raw)
	return id, os.WriteFile(path, []byte(id), 0o600)
}

func freePort() (int, error) {
	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		return 0, err
	}
	defer listener.Close()
	return listener.Addr().(*net.TCPAddr).Port, nil
}
