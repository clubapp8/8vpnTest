module lancore

go 1.26.12

require github.com/getlantern/radiance v0.0.0-20261229191140-bad89a2d950f

// Copied from radiance's go.mod: replace directives are not inherited.
replace github.com/sagernet/sing-box => github.com/getlantern/sing-box-minimal v1.14.2-lantern.9
replace github.com/metacubex/utls => github.com/getlantern/utls-metacubex v1.8.7-lantern.1
replace github.com/sagernet/sing-quic => github.com/getlantern/sing-quic v0.7.1-lantern
replace github.com/hashicorp/yamux => github.com/getlantern/yamux v0.1.3-0.20261209132750-fc6505c7aee1
replace github.com/sagernet/sing-shadowsocks => github.com/getlantern/sing-shadowsocks v0.2.8-lantern.7
replace github.com/tetratelabs/wazero => github.com/getlantern/wazero v1.11.0-water.1
replace github.com/refraction-networking/water => github.com/getlantern/water v0.7.1-alpha.0.20260309190745-bd547c14b4aa
replace golang.getoutline.org/sdk/x => github.com/getlantern/outline-sdk/x v0.3.0-lantern.4
replace golang.getoutline.org/sdk => github.com/getlantern/outline-sdk v0.1.1-lantern.2
replace github.com/sagernet/gvisor => github.com/sagernet/gvisor v0.0.0-20260727.0-sing-box-mod.1
replace github.com/sagernet/sing => github.com/getlantern/sing v0.9.7-lantern.9
replace github.com/sagernet/sing-tun => github.com/getlantern/sing-tun v0.9.6-lantern
