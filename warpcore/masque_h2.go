package main

import (
	"bufio"
	"context"
	"crypto/tls"
	"errors"
	"io"
	"net"
	"net/http"
	"sync"
	"time"

	"github.com/quic-go/quic-go/quicvarint"
	"golang.org/x/net/http2"
)

// h2Conn carries CONNECT-IP over one HTTP/2 stream (RFC 9484 + RFC 9297 capsules):
// every IP packet is a DATAGRAM capsule: type 0, length, context id 0, packet.
type h2Conn struct {
	br   *bufio.Reader
	body io.Closer
	pw   *io.PipeWriter
	mu   sync.Mutex
}

func (h *h2Conn) ReadPacket(b []byte) (int, error) {
	for {
		typ, err := quicvarint.Read(h.br)
		if err != nil {
			return 0, err
		}
		l, err := quicvarint.Read(h.br)
		if err != nil {
			return 0, err
		}
		if l > 1<<20 {
			return 0, errors.New("capsule too large")
		}
		if typ != 0 { // ADDRESS_ASSIGN, ROUTE_ADVERTISEMENT and unknown capsules are skipped
			if _, err := io.CopyN(io.Discard, h.br, int64(l)); err != nil {
				return 0, err
			}
			continue
		}
		buf := make([]byte, l)
		if _, err := io.ReadFull(h.br, buf); err != nil {
			return 0, err
		}
		id, n, err := quicvarint.Parse(buf)
		if err != nil || id != 0 {
			continue // not an IP packet
		}
		return copy(b, buf[n:]), nil
	}
}

func (h *h2Conn) WritePacket(p []byte) error {
	c := make([]byte, 0, len(p)+8)
	c = quicvarint.Append(c, 0)                // DATAGRAM capsule
	c = quicvarint.Append(c, uint64(1+len(p))) // context id + packet
	c = quicvarint.Append(c, 0)                // context id 0 = IP packet
	c = append(c, p...)
	h.mu.Lock()
	defer h.mu.Unlock()
	_, err := h.pw.Write(c)
	return err
}

func (h *h2Conn) Close() error {
	h.pw.Close()
	return h.body.Close()
}

func dialH2(parent context.Context, c *Config, cert tls.Certificate, host string, timeout time.Duration) (*session, error) {
	ctx, cancel, stop := attempt(parent, timeout)
	defer stop()
	d := &net.Dialer{KeepAlive: 30 * time.Second}
	raw, err := d.DialContext(ctx, "tcp", host)
	if err != nil {
		cancel()
		return nil, err
	}
	tc := tls.Client(raw, &tls.Config{
		Certificates:          []tls.Certificate{cert},
		ServerName:            c.SNI,
		NextProtos:            []string{"h2"},
		InsecureSkipVerify:    true, // real check is the pin below
		VerifyPeerCertificate: pinServer(c.Identity.EndpointPubPEM),
		MinVersion:            tls.VersionTLS13,
	})
	fail := func(err error) (*session, error) {
		cancel()
		tc.Close()
		return nil, err
	}
	if err := tc.HandshakeContext(ctx); err != nil {
		return fail(err)
	}
	if tc.ConnectionState().NegotiatedProtocol != "h2" {
		return fail(errors.New("server did not negotiate h2"))
	}
	cc, err := (&http2.Transport{}).NewClientConn(tc)
	if err != nil {
		return fail(err)
	}
	pr, pw := io.Pipe()
	req, err := http.NewRequestWithContext(ctx, http.MethodConnect, "https://cloudflareaccess.com/", pr)
	if err != nil {
		return fail(err)
	}
	req.ContentLength = -1
	req.Header.Set(":protocol", "connect-ip") // extended CONNECT
	req.Header.Set("Capsule-Protocol", "?1")
	req.Header.Set("User-Agent", "WARP for Android")
	rsp, err := cc.RoundTrip(req)
	if err != nil {
		pw.Close()
		return fail(err)
	}
	if rsp.StatusCode/100 != 2 {
		pw.Close()
		rsp.Body.Close()
		return fail(errors.New("connect-ip refused: " + rsp.Status))
	}
	h := &h2Conn{br: bufio.NewReaderSize(rsp.Body, 64<<10), body: rsp.Body, pw: pw}
	return &session{pc: h, closers: []func(){func() { tc.Close() }, cancel}}, nil
}
