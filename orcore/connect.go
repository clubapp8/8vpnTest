package main

import (
	"context"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"net"
	"os"
	"strconv"
	"strings"
	"sync"

	"github.com/openrung/openrung/connectcore"
	"github.com/openrung/openrung/connectcore/client"
	"github.com/openrung/openrung/connectcore/proxyconfig"
)

type connectConfig struct {
	broker  string
	dataDir string
	singBox string
	country string
	relay   string
	port    int
	// upstream is a SOCKS5 server on loopback (Aether) that carries everything.
	upstream string

	preferIPv4 bool
}

// parseConnect reads the flags of "connect". No -country and no -relay means automatic.
func parseConnect(args []string) (connectConfig, error) {
	var cfg connectConfig
	fs := flag.NewFlagSet("connect", flag.ContinueOnError)
	fs.StringVar(&cfg.broker, "broker", "", "custom broker URL (empty: built-in fronts)")
	fs.StringVar(&cfg.dataDir, "data-dir", "", "writable folder for certificates and temporary files")
	fs.StringVar(&cfg.singBox, "sing-box", "", "path of the sing-box binary")
	fs.StringVar(&cfg.country, "country", "", "two-letter country code of the exit")
	fs.StringVar(&cfg.relay, "relay", "", "relay ID, as printed by list")
	fs.IntVar(&cfg.port, "port", 0, "SOCKS5 port on 127.0.0.1 (0: any free port)")
	fs.StringVar(&cfg.upstream, "upstream", "", "SOCKS5 server on loopback to connect through, as 127.0.0.1:PORT")
	fs.BoolVar(&cfg.preferIPv4, "prefer-ipv4", false, "treat the network as having no IPv6")
	if err := fs.Parse(args); err != nil {
		return cfg, err
	}
	cfg.country = strings.ToUpper(strings.TrimSpace(cfg.country))
	cfg.relay = strings.TrimSpace(cfg.relay)

	switch {
	case fs.NArg() > 0:
		return cfg, fmt.Errorf("unexpected argument %q", fs.Arg(0))
	case cfg.dataDir == "":
		return cfg, errors.New("-data-dir is required")
	case cfg.singBox == "":
		return cfg, errors.New("-sing-box is required")
	case cfg.country != "" && cfg.relay != "":
		return cfg, errors.New("use -country or -relay, not both")
	case cfg.country != "" && len(cfg.country) != 2:
		return cfg, fmt.Errorf("invalid country code %q", cfg.country)
	case cfg.port < 0 || cfg.port > 65535:
		return cfg, fmt.Errorf("invalid port %d", cfg.port)
	}
	if err := checkUpstream(cfg.upstream); err != nil {
		return cfg, err
	}
	return cfg, nil
}

// checkUpstream accepts no upstream or a loopback address: the SOCKS5 traffic to it
// is not encrypted and carries no password.
func checkUpstream(upstream string) error {
	if upstream == "" {
		return nil
	}
	host, port, err := net.SplitHostPort(upstream)
	if err != nil {
		return fmt.Errorf("invalid upstream %q: %w", upstream, err)
	}
	if ip := net.ParseIP(host); ip == nil || !ip.IsLoopback() {
		return fmt.Errorf("upstream %q is not on loopback", upstream)
	}
	if n, err := strconv.ParseUint(port, 10, 16); err != nil || n == 0 {
		return fmt.Errorf("invalid upstream port %q", port)
	}
	return nil
}

// event is one line of the JSON stream the app reads from stdout.
type event struct {
	Event   string `json:"event"` // "proxy", "status" or "log"
	Port    int    `json:"port,omitempty"`
	Status  string `json:"status,omitempty"`
	RelayID string `json:"relay_id,omitempty"`
	Relay   string `json:"relay,omitempty"`
	Error   string `json:"error,omitempty"`
	Line    string `json:"line,omitempty"`
}

// jsonSink turns engine events into JSON lines. It never calls back into the engine.
type jsonSink struct {
	mu   sync.Mutex
	enc  *json.Encoder
	done chan error // the end of the session
}

func newJSONSink(w io.Writer) *jsonSink {
	return &jsonSink{enc: json.NewEncoder(w), done: make(chan error, 1)}
}

func (s *jsonSink) write(e event) {
	s.mu.Lock()
	defer s.mu.Unlock()
	_ = s.enc.Encode(e)
}

func (s *jsonSink) StateChanged(state connectcore.State) {
	e := event{Event: "status", Status: string(state.Status)}
	if state.RelayLabel != nil {
		e.Relay = *state.RelayLabel
	}
	if state.LastError != nil {
		e.Error = *state.LastError
	}
	if state.Details != nil {
		e.RelayID = state.Details.RelayID
	}
	s.write(e)

	var end error
	switch state.Status {
	case connectcore.StatusFailed:
		if e.Error == "" {
			end = errors.New("connect failed")
		} else {
			end = errors.New(e.Error)
		}
	case connectcore.StatusDisconnected:
	default:
		return
	}
	select {
	case s.done <- end:
	default:
	}
}

func (s *jsonSink) Log(entry connectcore.LogEntry) {
	s.write(event{Event: "log", Line: entry.Line})
}

// runConnect keeps a tunnel up until ctx ends or the engine gives up.
func runConnect(ctx context.Context, args []string, stdout io.Writer) error {
	cfg, err := parseConnect(args)
	if err != nil {
		return err
	}
	if _, err := os.Stat(cfg.singBox); err != nil {
		return fmt.Errorf("sing-box: %w", err)
	}
	useAndroidRoots(cfg.dataDir)
	if cfg.port != 0 {
		if err := os.Setenv(proxyconfig.PortEnv, strconv.Itoa(cfg.port)); err != nil {
			return err
		}
	}

	sink := newJSONSink(stdout)
	engine := connectcore.New()
	engine.Sink = sink
	output := &lineWriter{emit: func(line string) { sink.write(event{Event: "log", Line: line}) }}
	engine.TunnelRuntime = singBoxRuntime{
		runner: client.SingBoxRunner{Path: cfg.singBox, Stdout: output, Stderr: output},
		dir:    cfg.dataDir,

		upstream: cfg.upstream,
	}
	engine.Upstream = cfg.upstream
	engine.Platform = connectcore.PlatformSDKAndroid
	engine.RelayDetails = true // the status events carry the relay ID
	engine.TelemetryDisabled = true
	if cfg.preferIPv4 {
		// The engine then uses a relay's public IPv4 endpoint where it knows one
		// and tries IPv6-only relays last.
		engine.UpdateNetworkState(connectcore.NetworkState{Up: true, IPv6Known: true, HasIPv6: false})
	}
	// No PunchEstablisher: punch-capable relays are reached through their hub.

	port, err := engine.LocalProxyPort()
	if err != nil {
		return err
	}
	engine.Start()
	defer engine.Stop()

	// The inbound is mixed: SOCKS5 and HTTP on the same loopback port.
	sink.write(event{Event: "proxy", Port: port})
	target := connectcore.RelayTarget{Country: cfg.country, RelayID: cfg.relay}
	if err := engine.ConnectTarget(cfg.broker, target); err != nil {
		return err
	}
	select {
	case <-ctx.Done():
		return nil
	case err := <-sink.done:
		return err
	}
}
