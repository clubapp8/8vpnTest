# lancore

Lantern core (radiance, GPL-3.0) as a separate binary, built with `-tags novpn`.
The APK carries it as `liblantern.so` for arm64-v8a and armeabi-v7a (not x86_64).
The app runs `connect` for the Lantern route (`LanternCore.kt`). If the `lancore` job fails, the APK is built without it.

## Build
Run `bash patch-radiance.sh`, then `go mod tidy` and `go build` (see the `lancore`
job in the workflow). The script patches a copy of radiance and adds a `replace`
line to `go.mod`, so run it on a clean checkout and do not commit that change.

## Tests
    go test -tags "$TAGS" -ldflags=-checklinkname=0 .

`TAGS` is set in the `lancore` job. The tests cover argument parsing, the device ID,
the stdin commands and the data cap event; they do not connect to Lantern.

## Commands
- `version`
- `probe -data-dir DIR`: start and close the backend, without connecting
- `connect -data-dir DIR [-port N] [-device-id ID] [-timezone Asia/Tehran] [-timeout 90s] [-server TAG] [-routing full|smart] [-ad-block] [-skip-direct]`:
  automatic server unless `-server` is given, full tunnel unless `-routing smart`, ad blocking only with `-ad-block`, `-skip-direct` (smart routing only) drops the direct-only rules, SOCKS5 and HTTP on 127.0.0.1. Stop with SIGTERM.

- `locations -data-dir DIR`: print the server list and stop
- `quota -data-dir DIR`: print the data allowance and stop

- `account -data-dir DIR`: print the saved account (asks the server when signed in)
- `login -data-dir DIR`: sign in with your own account. Reads one line from stdin:
  `{"email":"...","password":"..."}`. If the account already has the most devices allowed,
  it prints `device_limit`; run it again with `"remove_device":"ID"` added.
- `logout -data-dir DIR`: sign out and go back to an anonymous user

Email and password sign-in only; Google and Apple sign-in are not supported.

Do not run `account`, `login`, `logout`, `locations` or `quota` while `connect` uses the same folder. A running
`connect` prints both by itself.

## Commands on stdin of `connect`
One JSON object per line, read after the connection is up:

    {"cmd":"select","tag":"TAG"}
    {"cmd":"select","tag":"auto"}

## Output
stdout has one JSON object per line. Logs are in `DIR/logs` and `DIR/lantern.log`.

    {"event":"status","status":"connecting"}
    {"event":"proxy","port":40123}
    {"event":"status","status":"connected"}
    {"event":"locations","servers":[{"tag":"...","protocol":"...","country":"...","country_code":"DE","city":"..."}]}
    {"event":"server","tag":"...","auto":true,"country_code":"DE","city":"..."}
    {"event":"datacap","enabled":true,"exhausted":false,"bytes_allotted":100,"bytes_used":40,"bytes_left":60,"reset_at":"..."}
    {"event":"error","error":"..."}
    {"event":"account","logged_in":true,"pro":true,"email":"...","expires_at":1800000000}
    {"event":"device_limit","devices":[{"id":"...","name":"..."}]}
    {"event":"status","status":"disconnected"}
    {"event":"status","status":"failed","error":"..."}

`connected` means sing-box started; it does not prove that data passes.
