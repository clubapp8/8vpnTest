package main

import (
	"context"
	_ "embed"
	"errors"
	"net"
	"os"
	"path/filepath"
	"strings"
	"time"
)

// Root CAs that older Android system stores lack.
//
//go:embed extra-roots.pem
var extraRoots []byte

const (
	apexCerts   = "/apex/com.android.conscrypt/cacerts"
	systemCerts = "/system/etc/security/cacerts"
	userCerts   = "/data/misc/keychain/certs-added"
)

// A static Go binary on Android finds no resolver config, so names go to public resolvers.
func useAndroidDNS() {
	if _, err := os.Stat(systemCerts); err != nil {
		return // not Android
	}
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

// useAndroidRoots points Go's certificate checks at the roots Android trusts, plus extraRoots.
// Go reads these variables once, at the first verification, so this runs first.
func useAndroidRoots(dataDir string) {
	if _, err := os.Stat(systemCerts); err != nil {
		return // not Android
	}
	store := systemCerts
	if _, err := os.Stat(apexCerts); err == nil {
		store = apexCerts
	}
	_ = os.Setenv("SSL_CERT_DIR", strings.Join([]string{store, userCerts}, ":"))
	if dataDir == "" {
		return
	}
	file := filepath.Join(dataDir, "extra-roots.pem")
	if err := os.WriteFile(file, extraRoots, 0o600); err == nil {
		_ = os.Setenv("SSL_CERT_FILE", file)
	}
}
