<div align="center">

<img src="banners/github-banner-en.png" alt="8 VPN" width="100%">

**English · [فارسی](README.fa.md) · [日本語](README.ja.md)**

[![Latest release](https://img.shields.io/github/v/release/clubapp8/8vpn?label=latest%20release&logo=github)](https://github.com/clubapp8/8vpn/releases/latest)
[![Telegram](https://img.shields.io/badge/Telegram-@Clubapp8-26A5E4?logo=telegram&logoColor=white)](https://t.me/Clubapp8)
[![License](https://img.shields.io/badge/license-AGPL--3.0-blue)](LICENSE)
![Version](https://img.shields.io/badge/version-8.11-brightgreen)
![Platform](https://img.shields.io/badge/platform-Android%208%2B-3DDC84?logo=android&logoColor=white)
![UI](https://img.shields.io/badge/UI-Jetpack%20Compose-4285F4?logo=jetpackcompose&logoColor=white)

</div>

---

# 8 VPN — English

A lightweight Android VPN client built on the **Aether** core, with **Psiphon**, **Tor**, **Firefox VPN**, **OpenRung**, **Lantern** and **WARP** beside it. **sing-box** (libbox) is the default TUN engine and **hev-socks5-tunnel** the fallback.
Jetpack Compose, Material 3, dark by default, English and Persian (RTL).

📢 Telegram channel: <https://t.me/Clubapp8>

## Latest release

⬇️ **[Download the latest version](https://github.com/clubapp8/8vpn/releases/latest)**: opens the newest release on GitHub, with the APK files under *Assets*.

## Features

- **Firefox VPN** (new in 8.8): a fourth core next to Aether, Psiphon and Tor. Sign in with your own free Firefox Account (the app links to <https://accounts.mozilla.org>, <https://accounts.firefox.com> and a temporary mail, <https://boomlify.com>, for making one). Server: Auto, Fast or a country you choose. It runs alone (**Firefox**) or behind Aether (**Aether → Firefox**: Mozilla is reached through Aether, HTTP/2 is used then), with the same Auto / Fast / chosen-country server options.
  - **Sign in with the browser**: if the sign-in form is refused (Mozilla's security check, a blocked network, a Google/Apple account) the app offers Mozilla's own sign-in page, inside the app; a button below the form opens it any time. The password never reaches the app.
  - **Account management**: order (up/down), turn each account on or off, update its data, "use now" while connected, and the percent of data after which the next account takes over.
  - **Daily usage chart** per account (or all together, 7 or 30 days), counted from the data left on each account. Light bars drawn on a plain Canvas.
  - **Low-data alert**: a notification when an account passes the percent you choose (default 90%) and when the active account changes. The ongoing notification also shows the data left.
  - **Backup and restore** of the accounts between devices: saved with the system file picker and locked with a password you choose (AES-256-GCM).
- **WARP · MASQUE** (replaces Clubflare): a fifth core, `warpcore` (source in `warpcore/`), a standalone Go core that connects to Cloudflare WARP over MASQUE (CONNECT-IP over HTTP/2 by default, HTTP/3 or Auto selectable). Tap **Register WARP device** once on the Home screen; the device is saved on the phone. Optional gateway `IP:port` and TLS server name (auto by default), TLS fingerprint for HTTP/2, ECH, ClientHello fragmentation, gateway search and more (see `warpcore/README.md`). The app uses it as SOCKS5 (TCP). It is new and not yet tested on devices.
- **Lantern**: automatic server or a location you choose, full tunnel or smart routing, ad blocking and sign-in with a Lantern account (email and password). A bar shows used and total data; you get a notification when the data is used up, with optional automatic switching to another route. New: please report problems. Not available on x86_64.
- **OpenRung**: connect automatically or pick a country or relay, with a custom broker, IPv4 preference and list refresh interval. It runs alone or behind Aether (**Aether → OpenRung**). New: please report problems. Not available on x86_64.
- **Two modes**: VPN (the whole device goes through the tunnel) or Proxy-only (a local SOCKS5 and optional HTTP proxy). The VPN / Proxy choice and the route switcher live in **Settings**, so the home screen stays clean.
- **Core tabs on the home screen**: Aether, Aether 2, Psiphon and Tor in the first row; Firefox, OpenRung, Lantern and WARP in the second. Disconnect to switch cores.
- **Location picker for OpenRung and Lantern**: a button under the connect button opens a searchable list grouped by country, with automatic selection as the default. OpenRung also lists single relays and your recent choices.
- **Route switcher**: Aether, Aether → Psiphon, Aether → Tor, Psiphon only, Tor only, and the reverse routes (Psiphon → MASQUE, Tor → MASQUE). Also Aether → Firefox, Aether → OpenRung, and Firefox, OpenRung, Lantern or WARP on their own.
  Aether protocols: MASQUE, WireGuard, WARP-in-MASQUE (Gool), WARP-in-WARP (Gool classic) and MASQUE-in-MASQUE. Psiphon has region and mode selection, Tor has bridge options including **custom bridges** (obfs4 and webtunnel lines in a fixed-size scrollable box, with a button to get bridges from the Telegram bot @GetBridgesBot and paste them).
- **Smart reconnect**: reconnects when the core dies, when pings fail, or when the network changes (Wi-Fi ↔ mobile data). It retries with a fresh gateway scan, or goes back quickly to the last working gateway.
- **Custom endpoint**: set your own gateway `IP:port` (outer and inner hop) and skip the scan.
- **Share the proxy with other devices**: let a laptop or another phone use the SOCKS5 / HTTP proxy through your hotspot or USB tethering. The *Share SOCKS5 and HTTP* section lists every address you can connect to in one box (tap to copy), with separate switches for HTTP on this phone and for other devices.
- **One address for everything**: *Share everything on one address* gives SOCKS5 and HTTP on a single port (default `1830`) that always carries the **final output** of the connected mode. This is the way to share **OpenRung** and **Lantern** with other devices, because their own proxies listen on this phone only.
- **Split tunneling**: include only selected apps or exclude them.
- **Routing rules**: block list and direct list (domains, IPs, CIDR, ports), custom DNS inside the tunnel, upstream proxy (`socks5://` or `http://`).
- **Pause and resume**: the Stop button turns the VPN off while the core keeps running, so Start resumes at once.
- **Tuning**: scan level, obfuscation profile, IP version, performance profile, TUN MTU, TCP buffer, ping interval and failure count, connection attempts and delay, extra Aether arguments.
- **Live info**: ping, download/upload speed, link speed, exit IP with country flag, the reason of the last drop, and logs you can copy or share.
- **Update check**: checks the latest GitHub release from the About screen. It never downloads or installs anything by itself.
- **Collapsible settings**: General, Split tunneling, Core and protocol, Routing, Psiphon, Tor, Share SOCKS5 and HTTP, Advanced and Clear cache are separate sections, and a logs button sits at the top of Settings.
- **Home-screen widget** (connect / disconnect, data left, 7-day mini chart) and a **long-press shortcut** on the app icon that connects or disconnects.
- Quick Settings tile (toggle the VPN from the status bar), start on boot, battery-optimization shortcut, dynamic color (Android 12+), dark / light theme.
- English and Persian UI with full RTL support.

## Screenshots

<p align="center">
  <img src="screenshots/01-home.jpg" width="180" alt="Home, connected">
  <img src="screenshots/02-settings.jpg" width="180" alt="Settings sections">
  <img src="screenshots/03-share.jpg" width="180" alt="Share SOCKS5 and HTTP">
  <img src="screenshots/04-light-theme.jpg" width="180" alt="Light theme">
  <img src="screenshots/05-about.jpg" width="180" alt="About">
</p>

## How it works

```
VPN mode:    apps -> VpnService (TUN) -> sing-box (gVisor stack) -> SOCKS5 127.0.0.1:1819 -> Aether / Psiphon / Tor / OpenRung / Lantern -> internet
Proxy-only:  apps -> SOCKS5 127.0.0.1:1819 (or HTTP 127.0.0.1:1822) -> Aether / Psiphon / Tor / OpenRung / Lantern -> internet
```

Ports: SOCKS5 `1819` (configurable), Tor `1820`, Psiphon `1821`, optional HTTP `1822` (configurable), shared single address `1830` (configurable, listens on `0.0.0.0` by default). OpenRung and Lantern serve SOCKS5 and HTTP together on the SOCKS5 port, on `127.0.0.1` only. In Aether → OpenRung, Aether uses `1823` internally.

**TUN engines** (Settings → VPN engine):

- **sing-box** (default): DNS is answered by sing-box (DNS over TCP through the proxy). For Psiphon and Tor, non-DNS UDP is refused at once, so apps fall back from QUIC to TCP.
- **hev-socks5-tunnel**: the lightweight alternative. The app falls back to it automatically if the sing-box library is missing or fails to start.

## Engines and credits

<img src="banners/engines-banner.png" alt="Engines" width="100%">

| Component | Role | Link | License |
|---|---|---|---|
| **Aether** (CluvexStudio) | Core engine used for every route | <https://github.com/CluvexStudio/Aether> | AGPL-3.0 |
| **sing-box** (libbox) | Default TUN engine (gVisor stack) | <https://github.com/SagerNet/sing-box> | GPL-3.0 with extra terms |
| **Psiphon** (psiphon-tunnel-core) | Censorship circumvention route | <https://github.com/Psiphon-Labs/psiphon-tunnel-core> | GPL-3.0 |
| **Tor** | Onion routing route | <https://www.torproject.org> | BSD-3-Clause |
| **Lyrebird** | Tor pluggable transports (obfs4, webtunnel) | <https://gitlab.torproject.org/tpo/anti-censorship/pluggable-transports/lyrebird> | BSD-3-Clause |
| **Firefox VPN core** (ClubWizard by clubapp8, uses Mozilla's servers) | Firefox VPN route | <https://github.com/clubapp8/ClubWizard> | GPL-3.0 |
| **warpcore** (this repo, `warpcore/`) | WARP · MASQUE route: SOCKS5 over Cloudflare WARP (CONNECT-IP, HTTP/3) | <https://github.com/quic-go/quic-go> | MIT |
| **Lantern** (radiance, by Lantern) | Lantern route | <https://github.com/getlantern/radiance> | GPL-3.0 |
| **OpenRung** (connectcore) | OpenRung route | <https://github.com/openrung/openrung> | MPL-2.0 (connectcore) |
| **hev-socks5-tunnel** | Fallback TUN → SOCKS5 engine | <https://github.com/heiher/hev-socks5-tunnel> | MIT |

> Please check each upstream repository for its current license terms.

## Notes

- Firefox VPN is an unofficial client. Firefox and Mozilla are trademarks of Mozilla; 8 VPN is not made or endorsed by Mozilla. Use only accounts you are allowed to use and follow Mozilla's terms.
- OpenRung and Lantern are third-party networks; 8 VPN is not made or endorsed by their projects. Both are new here and are not available on x86_64.

- Aether is AGPL-3.0, so this project is AGPL-3.0 too (see [LICENSE](LICENSE)).
- The Firefox VPN core, ClubWizard (GPL-3.0, <https://github.com/clubapp8/ClubWizard>), is downloaded and built from its own repository by the workflow, including its Android runner (`cmd/fxcore`); no part of it is kept in this repository. It is credited in the app under Settings → Firefox VPN and About.
- Aether's trademark policy asks derivative products to use their own name and branding, so the app is named **8 VPN** and the core is only credited.
- The Psiphon region list is static; the real set depends on Psiphon's servers.
- Custom Tor bridges only support obfs4, webtunnel and plain bridges; other transports are skipped.
- Sharing the proxy lets anyone on the same hotspot or Wi-Fi network use it. Use a strong hotspot password and turn sharing off when you are done.
