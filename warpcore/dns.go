package main

import (
	"context"
	"errors"
	"net"
	"time"
)

// A static Go binary on Android finds no resolver config (it asks 127.0.0.1:53 and gets
// "connection refused"), so name lookups (the WARP API) go to public resolvers instead.
func init() {
	d := &net.Dialer{Timeout: 5 * time.Second}
	net.DefaultResolver = &net.Resolver{
		PreferGo: true,
		Dial: func(ctx context.Context, network, _ string) (net.Conn, error) {
			for _, s := range []string{"1.1.1.1:53", "8.8.8.8:53"} {
				if c, err := d.DialContext(ctx, network, s); err == nil {
					return c, nil
				}
			}
			return nil, errors.New("no resolver reachable")
		},
	}
}
