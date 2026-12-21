# warpcore

Standalone Cloudflare WARP core over MASQUE (CONNECT-IP). It registers a device, connects over
HTTP/3 or HTTP/2, runs a userspace IP stack (gVisor) and offers a local SOCKS5 proxy (CONNECT and UDP
ASSOCIATE) and an optional HTTP proxy.

    warpcore register --out warp.json
    warpcore --config warp.json --bind 127.0.0.1:10808 [options]

If the config file is missing, the core registers a device and writes it. It prints
`WARPCORE_READY <bind>` once the tunnel passes traffic.

## Options

| Flag | Meaning |
|---|---|
| `--http h2\|h3\|auto` (`--h2`, `--h3`) | carrier; auto = HTTP/3 for a few seconds, then HTTP/2 |
| `--sni auto\|base\|name\|a,b,c` (`--masque-sni`) | `auto` tests a list (starting with `www.chess.com`, the base name, as in ZedSecure) and remembers the winner; `base` sends only `www.chess.com` |
| `--endpoint host:port` (`--peer`) | fixed gateway, skips the scan |
| `--scan off\|turbo\|balanced\|thorough` | gateway search; the last working gateway is tried first |
| `--fingerprint chrome\|chrome-120\|firefox\|safari\|ios\|edge\|go` | TLS fingerprint of HTTP/2 (uTLS) |
| `--ech`, `--ech-dns`, `--ech-domain` | Encrypted ClientHello; the fingerprint is ignored while ECH is on |
| `--fragment`, `--fragment-size 100-200`, `--fragment-delay 10-20` | split the HTTP/2 ClientHello |
| `--opener off\|stun\|noise\|quic-v2` | what goes out before the QUIC handshake |
| `--ip 4\|6\|dual` (`-4`, `-6`, `--dual`) | address family of the gateway search |
| `--dns`, `--mtu`, `--http-proxy addr`, `--no-quick-reconnect` | as named |

State (working server name, last gateway, failed gateways) is kept in `warp-state.json` beside the config.

## What a connection does

1. Quick reconnect: the last working gateway with the remembered server name.
2. Otherwise a parallel sweep of gateways (the WARP seeds first, then the Cloudflare MASQUE ranges),
   once per server name, until one completes the handshake.
3. A data check: the tunnel must answer two DNS queries before it counts as up (a gateway that
   handshakes but passes nothing is put on a 10-minute cooldown).
4. A health check every 20 s; three failures reconnect. HTTP 401/403 from CONNECT-IP registers a new device.

## Not here (Aether has these)

WireGuard, gool/mim, Noize, Psiphon/Tor chaining, NAT64, `--handshake-via`. HTTP/3 uses Go's TLS, so
its fingerprint is Go's. The server is trusted only by its pinned key, never by name.

## Build

    go mod tidy
    CGO_ENABLED=0 go build -trimpath -ldflags "-s -w -buildid=" -o libwarpcore.so .
    go test -race ./...

Needs Go 1.26 or newer. gVisor is pinned to the go-branch commit the tests ran against.
