package main

import (
	"context"
	"errors"
	"time"
)

// dnsProbe sends one DNS query through the tunnel. A tunnel that answers it carries real traffic,
// not just a handshake.
func dnsProbe(ctx context.Context, t dialer, server string, timeout time.Duration) error {
	ctx, cancel := context.WithTimeout(ctx, timeout)
	defer cancel()
	conn, err := t.DialContext(ctx, "udp", server)
	if err != nil {
		return err
	}
	defer conn.Close()
	q := buildDNSQuery("cloudflare.com", 1)
	conn.SetDeadline(time.Now().Add(timeout))
	if _, err := conn.Write(q); err != nil {
		return err
	}
	buf := make([]byte, 1500)
	n, err := conn.Read(buf)
	if err != nil {
		return err
	}
	if !dnsOK(q, buf[:n]) {
		return errors.New("bad DNS answer through the tunnel")
	}
	return nil
}

// validate needs two answers in a row, so a gateway is trusted only once it passes traffic.
func (a *app) validate(ctx context.Context) error {
	timeout := 4 * time.Second
	if a.patient.Load() {
		timeout = 8 * time.Second
	}
	ok := 0
	var last error
	for i := 0; i < 4 && ok < 2; i++ {
		server := a.dns[i%len(a.dns)]
		if err := dnsProbe(ctx, a.dial, server, timeout); err != nil {
			last = err
			if ctx.Err() != nil {
				return ctx.Err()
			}
			continue
		}
		ok++
	}
	if ok < 2 {
		if last == nil {
			last = errors.New("no answer")
		}
		return last
	}
	return nil
}
