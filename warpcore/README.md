# warpcore

Standalone WARP + MASQUE (CONNECT-IP over HTTP/3) core with a local SOCKS5 proxy.
Same launch contract as `aether`: `--bind`, `--config`, `--log-level`.

## Build (needs Go 1.23+ and internet once)
    go mod tidy
    go get gvisor.dev/gvisor@go
    go build -o warpcore .
    # Android: GOOS=android GOARCH=arm64 CGO_ENABLED=1 CC=<ndk clang> go build -o libwarpcore.so .

## Transport
`--http h2` (TCP, works where QUIC is blocked), `--http h3`, or `--http auto` (h3 for 6 s, then h2).

## Use
    ./warpcore register --out warp.json
    ./warpcore --bind 127.0.0.1:10808 --config warp.json
    curl --socks5-hostname 127.0.0.1:10808 https://cloudflare.com/cdn-cgi/trace

## Not done
- UDP ASSOCIATE, ECH, SNI list/fragment, WireGuard-over-MASQUE, scanner.
- Never compiled or tested. connect-ip-go / quic-go APIs change between versions; expect small fixes.
