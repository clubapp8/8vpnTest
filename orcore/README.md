# orcore

The OpenRung core of 8VPN. It is built for Android as `libopenrung.so` on top of the
published `brokerapi` module and a patched copy of `connectcore` (both MPL-2.0; the patch is
described in `connectcore/PATCH-8VPN.md`).

```
libopenrung.so list [-broker URL] [-data-dir DIR] [-timeout 45s] [-upstream 127.0.0.1:PORT]
```

`list` prints one JSON object on stdout: `broker`, `server_time` and `relays`
(`id`, `label`, `country`, `country_code`, `city`, `class`, `host`, `port`, `punch`).
Errors go to stderr with exit code 1.

```
libopenrung.so connect -data-dir DIR -sing-box PATH [-country DE | -relay ID] [-port N] [-broker URL] [-prefer-ipv4] [-upstream 127.0.0.1:PORT]
```

`connect` keeps a tunnel up and serves SOCKS5 and HTTP on the same 127.0.0.1 port, without
authentication. With no `-country` and no `-relay` the relay is picked automatically; `-port 0`
(the default) takes any free port. `DIR` must exist and be writable.

stdout is one JSON object per line:

| `event` | fields |
|---|---|
| `proxy` | `port`. Printed first; it does not mean that the tunnel is up yet. |
| `status` | `status` (`preparing`, `connecting`, `connected`, `disconnecting`, `disconnected`, `failed`) and, when known, `relay`, `relay_id`, `error` |
| `log` | `line`, from the engine or from sing-box |

Stop it with SIGTERM and wait for it to exit. After SIGKILL, sing-box keeps running and its
config file, which holds relay credentials, stays in `DIR`. A `failed` status ends the process
with exit code 1.

sing-box is a separate executable (`libsingbox.so`, built by the workflow from `SINGBOX_REF`
with `with_utls`, for arm64-v8a and armeabi-v7a only). The app must keep orcore and sing-box
outside its own VPN.

`-upstream` names a SOCKS5 server without authentication on loopback (Aether). Broker requests,
relay probes, the WSS bridge and the relay connection of sing-box all go through it, with no
direct fallback. Broker requests then use ordinary TLS.
The app uses it for the "Aether → OpenRung" route, with Aether on loopback port 1823.

Telemetry is off. There is no NAT hole punching: relays are reached through their hub.

## Tests

```
go mod tidy
go vet ./...
go test ./...
```

The tests use a shell script in place of sing-box and need no network. They do not make a
connection through a real relay.
