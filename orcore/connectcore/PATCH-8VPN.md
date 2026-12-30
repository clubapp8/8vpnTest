# connectcore v0.23.2, patched for 8VPN

A copy of `github.com/openrung/openrung/connectcore` v0.23.2 (MPL-2.0, see `LICENSE`),
without its tests. `orcore/go.mod` uses it through a `replace` line.

The patch adds `Engine.Upstream`, a SOCKS5 server that carries the engine's own traffic:

- `upstream.go`, `upstream_test.go` (new)
- `engine.go`: the `Upstream` field; relay probes use it
- `monitor.go`: the network-alive check uses it
- `reachability.go`: `relayTCPReachable` accepts any dialer
- `sockets.go`: broker requests use it
- `wss.go`: the WSS bridge uses it

The tunnel core (sing-box) is routed by `orcore` itself. Telemetry, punching and per-user
keys are not used by orcore and are not covered.

When updating connectcore, copy the new version and apply these changes again.
