package main

import (
	"context"
	"encoding/binary"
	"errors"
	"io"
	"log"
	"net"
	"time"
)

// serveSOCKS5 runs a minimal no-auth SOCKS5 server (CONNECT only) whose dialer is the tunnel.
// Domain names are resolved inside the tunnel through dnsAddr.
func serveSOCKS5(ctx context.Context, bind string, t *Tunnel, dnsAddr string) error {
	ln, err := net.Listen("tcp", bind)
	if err != nil {
		return err
	}
	go func() { <-ctx.Done(); ln.Close() }()
	res := &net.Resolver{PreferGo: true, Dial: func(c context.Context, n, _ string) (net.Conn, error) {
		return t.DialContext(c, "udp", dnsAddr)
	}}
	for {
		c, err := ln.Accept()
		if err != nil {
			return err
		}
		go handleSOCKS(ctx, c, t, res)
	}
}

func handleSOCKS(ctx context.Context, c net.Conn, t *Tunnel, res *net.Resolver) {
	defer c.Close()
	c.SetDeadline(time.Now().Add(15 * time.Second))
	h := make([]byte, 2)
	if _, err := io.ReadFull(c, h); err != nil || h[0] != 5 {
		return
	}
	io.CopyN(io.Discard, c, int64(h[1]))
	c.Write([]byte{5, 0})
	r := make([]byte, 4)
	if _, err := io.ReadFull(c, r); err != nil || r[1] != 1 {
		c.Write([]byte{5, 7, 0, 1, 0, 0, 0, 0, 0, 0})
		return
	}
	var host string
	switch r[3] {
	case 1:
		b := make([]byte, 4)
		io.ReadFull(c, b)
		host = net.IP(b).String()
	case 4:
		b := make([]byte, 16)
		io.ReadFull(c, b)
		host = net.IP(b).String()
	case 3:
		l := make([]byte, 1)
		io.ReadFull(c, l)
		b := make([]byte, l[0])
		io.ReadFull(c, b)
		host = string(b)
	default:
		return
	}
	pb := make([]byte, 2)
	io.ReadFull(c, pb)
	port := binary.BigEndian.Uint16(pb)

	if net.ParseIP(host) == nil {
		ips, err := res.LookupIPAddr(ctx, host)
		if err != nil || len(ips) == 0 {
			c.Write([]byte{5, 4, 0, 1, 0, 0, 0, 0, 0, 0})
			return
		}
		host = ips[0].IP.String()
	}
	up, err := t.DialContext(ctx, "tcp", net.JoinHostPort(host, itoa(int(port))))
	if err != nil {
		c.Write([]byte{5, 5, 0, 1, 0, 0, 0, 0, 0, 0})
		return
	}
	defer up.Close()
	c.Write([]byte{5, 0, 0, 1, 0, 0, 0, 0, 0, 0})
	c.SetDeadline(time.Time{})
	done := make(chan struct{}, 2)
	go func() { io.Copy(up, c); done <- struct{}{} }()
	go func() { io.Copy(c, up); done <- struct{}{} }()
	<-done
}

func itoa(n int) string {
	if n == 0 {
		return "0"
	}
	var b [6]byte
	i := len(b)
	for n > 0 {
		i--
		b[i] = byte('0' + n%10)
		n /= 10
	}
	return string(b[i:])
}

var errClosed = errors.New("closed")
var _ = log.Printf
