module orcore

go 1.26

require (
	github.com/openrung/openrung/brokerapi v0.14.1
	github.com/openrung/openrung/connectcore v0.23.2
)

require (
	github.com/gorilla/websocket v1.5.3 // indirect
	github.com/hashicorp/yamux v0.1.2 // indirect
	github.com/openrung/openrung/punchcore v0.2.1 // indirect
	github.com/openrung/openrung/wsscore v0.9.0 // indirect
	golang.org/x/sys v0.45.0 // indirect
)

// A patched copy: see connectcore/PATCH-8VPN.md.
replace github.com/openrung/openrung/connectcore => ./connectcore

// The build may not reach golang.org, so the module comes from its GitHub mirror.
replace golang.org/x/sys => github.com/golang/sys v0.45.0
