package main

import (
	"context"
	"crypto/tls"
	"errors"
	"net"
	"strings"

	utls "github.com/refraction-networking/utls"
)

// fingerprintID maps a fingerprint name to a uTLS ClientHello. ok is false for "go",
// which means Go's own TLS stack.
func fingerprintID(name string) (id utls.ClientHelloID, ok bool) {
	switch strings.ToLower(strings.TrimSpace(name)) {
	case "", "chrome":
		return utls.HelloChrome_Auto, true
	case "chrome-120":
		return utls.HelloChrome_120, true
	case "firefox":
		return utls.HelloFirefox_Auto, true
	case "safari":
		return utls.HelloSafari_Auto, true
	case "ios":
		return utls.HelloIOS_Auto, true
	case "edge":
		return utls.HelloEdge_Auto, true
	}
	return utls.ClientHelloID{}, false // go, semi-python, anything unknown
}

// tlsClient runs the TLS handshake of the HTTP/2 carrier on raw and returns the secured
// connection with its ALPN. The server is accepted only if its key is the pinned one.
func tlsClient(ctx context.Context, raw net.Conn, c *Config, sni string, cert tls.Certificate, ech []byte) (net.Conn, string, error) {
	pin := pinServer(c.Identity.EndpointPubPEM)
	id, useUTLS := fingerprintID(c.Fingerprint)
	if len(ech) > 0 {
		useUTLS = false // ECH needs the Go stack
	}
	if !useUTLS {
		tc := tls.Client(raw, &tls.Config{
			Certificates:                   []tls.Certificate{cert},
			ServerName:                     sni,
			NextProtos:                     []string{"h2"},
			InsecureSkipVerify:             true, // the real check is the pin
			VerifyPeerCertificate:          pin,
			MinVersion:                     tls.VersionTLS13,
			EncryptedClientHelloConfigList: ech,
		})
		if err := tc.HandshakeContext(ctx); err != nil {
			var rej *tls.ECHRejectionError
			if errors.As(err, &rej) {
				return nil, "", errors.New("the server rejected ECH: " + err.Error())
			}
			return nil, "", err
		}
		return tc, tc.ConnectionState().NegotiatedProtocol, nil
	}
	uc := utls.UClient(raw, &utls.Config{
		Certificates:          []utls.Certificate{{Certificate: cert.Certificate, PrivateKey: cert.PrivateKey}},
		ServerName:            sni,
		InsecureSkipVerify:    true, // the real check is the pin
		VerifyPeerCertificate: pin,
	}, id)
	if err := uc.HandshakeContext(ctx); err != nil {
		return nil, "", err
	}
	return uc, uc.ConnectionState().NegotiatedProtocol, nil
}
