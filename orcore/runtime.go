package main

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"io"
	"net"
	"os"
	"strconv"
	"sync"
	"time"

	"github.com/openrung/openrung/connectcore"
	"github.com/openrung/openrung/connectcore/client"
)

// appConfig adapts the engine's sing-box config to an unprivileged Android app
// process, which may not watch the network interfaces (auto_detect_interface
// makes sing-box fail with "permission denied"). The app keeps orcore's traffic
// outside its VPN, so there is no interface to choose.
//
// With an upstream, the relay connection is made through that SOCKS5 server.
func appConfig(data []byte, upstream string) ([]byte, error) {
	dec := json.NewDecoder(bytes.NewReader(data))
	dec.UseNumber()
	var cfg map[string]any
	if err := dec.Decode(&cfg); err != nil {
		return nil, err
	}
	route, ok := cfg["route"].(map[string]any)
	if !ok {
		return nil, errors.New("sing-box config has no route section")
	}
	delete(route, "auto_detect_interface")
	if upstream != "" {
		if err := routeThrough(cfg, upstream); err != nil {
			return nil, err
		}
	}
	return json.Marshal(cfg)
}

// routeThrough makes the "proxy" outbound dial through the SOCKS5 server. A relay
// on loopback is the engine's WSS bridge, which already uses the upstream itself.
func routeThrough(cfg map[string]any, upstream string) error {
	host, portText, err := net.SplitHostPort(upstream)
	if err != nil {
		return err
	}
	port, err := strconv.Atoi(portText)
	if err != nil {
		return err
	}
	outbounds, _ := cfg["outbounds"].([]any)
	for _, raw := range outbounds {
		proxy, ok := raw.(map[string]any)
		if !ok || proxy["tag"] != "proxy" {
			continue
		}
		server, _ := proxy["server"].(string)
		if ip := net.ParseIP(server); server == "localhost" || (ip != nil && ip.IsLoopback()) {
			return nil
		}
		proxy["detour"] = "upstream"
		cfg["outbounds"] = append(outbounds, map[string]any{
			"type": "socks", "tag": "upstream", "version": "5",
			"server": host, "server_port": port,
		})
		return nil
	}
	// Never fall back to a direct connection.
	return errors.New("sing-box config has no proxy outbound")
}

// singBoxRuntime runs each connect candidate in its own sing-box process.
type singBoxRuntime struct {
	runner client.SingBoxRunner
	dir    string // for the config files, which hold relay credentials

	upstream string // SOCKS5 server the relay is reached through; may be empty
}

func (rt singBoxRuntime) Run(ctx context.Context, configJSON []byte) (connectcore.TunnelRun, error) {
	if err := ctx.Err(); err != nil {
		return nil, err
	}
	data, err := appConfig(configJSON, rt.upstream)
	if err != nil {
		return nil, err
	}
	file, err := os.CreateTemp(rt.dir, "singbox-*.json")
	if err != nil {
		return nil, err
	}
	path := file.Name()
	_, err = file.Write(data)
	if err = errors.Join(err, file.Close()); err != nil {
		_ = os.Remove(path)
		return nil, err
	}
	process, err := rt.runner.Start(path)
	if err != nil {
		_ = os.Remove(path)
		return nil, err
	}
	run := &singBoxRun{process: process, done: make(chan error, 1), cleaned: make(chan struct{})}
	go func() {
		exitErr := <-process.Done()
		_ = os.Remove(path)
		close(run.cleaned)
		run.done <- exitErr
		close(run.done)
	}()
	if err := ctx.Err(); err != nil {
		_ = run.Stop(connectcore.LadderKillGrace)
		return nil, err
	}
	return run, nil
}

type singBoxRun struct {
	process *client.SingBoxProcess
	done    chan error
	cleaned chan struct{}
}

func (r *singBoxRun) Done() <-chan error { return r.done }

func (r *singBoxRun) Stop(grace time.Duration) error {
	if err := r.process.Stop(grace); err != nil {
		return err
	}
	<-r.cleaned
	return nil
}

// lineWriter passes the output of sing-box on, one line at a time.
type lineWriter struct {
	mu   sync.Mutex
	rest []byte
	emit func(string)
}

var _ io.Writer = (*lineWriter)(nil)

func (w *lineWriter) Write(p []byte) (int, error) {
	w.mu.Lock()
	defer w.mu.Unlock()
	w.rest = append(w.rest, p...)
	for {
		i := bytes.IndexByte(w.rest, '\n')
		if i < 0 {
			return len(p), nil
		}
		if line := string(bytes.TrimRight(w.rest[:i], "\r")); line != "" {
			w.emit(line)
		}
		w.rest = w.rest[i+1:]
	}
}
