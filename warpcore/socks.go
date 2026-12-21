package main

import (
	"context"
	"encoding/binary"
	"errors"
	"io"
	"net"
	"net/netip"
	"strconv"
	"sync"
	"time"
)

// resolver looks names up inside the tunnel through the configured DNS servers.
func (a *app) resolver() *net.Resolver {
	return &net.Resolver{PreferGo: true, Dial: func(c context.Context, n, _ string) (net.Conn, error) {
		var last error
		for _, s := range a.dns {
			conn, err := a.dial.DialContext(c, "udp", s)
			if err == nil {
				return conn, nil
			}
			last = err
		}
		return nil, last
	}}
}

// lookup resolves host to an address inside the tunnel, IPv4 first.
func (a *app) lookup(ctx context.Context, host string) (netip.Addr, error) {
	if ip, err := netip.ParseAddr(host); err == nil {
		return ip.Unmap(), nil
	}
	ips, err := a.res.LookupIPAddr(ctx, host)
	if err != nil || len(ips) == 0 {
		return netip.Addr{}, errors.New("cannot resolve " + host)
	}
	best, _ := netip.AddrFromSlice(ips[0].IP)
	for _, ip := range ips {
		if a4 := ip.IP.To4(); a4 != nil {
			best, _ = netip.AddrFromSlice(a4)
			break
		}
	}
	return best.Unmap(), nil
}

// dialHost dials host:port through the tunnel, resolving the name there.
func (a *app) dialHost(ctx context.Context, network, hostport string) (net.Conn, error) {
	host, port, err := net.SplitHostPort(hostport)
	if err != nil {
		return nil, err
	}
	ip, err := a.lookup(ctx, host)
	if err != nil {
		return nil, err
	}
	return a.dial.DialContext(ctx, network, net.JoinHostPort(ip.String(), port))
}

// serveSOCKS5 runs a no-auth SOCKS5 server: CONNECT and UDP ASSOCIATE, both through the tunnel.
func serveSOCKS5(ctx context.Context, bind string, a *app) error {
	ln, err := net.Listen("tcp", bind)
	if err != nil {
		return err
	}
	go func() { <-ctx.Done(); ln.Close() }()
	for {
		c, err := ln.Accept()
		if err != nil {
			return err
		}
		go handleSOCKS(ctx, c, a)
	}
}

func readAddr(c io.Reader, atyp byte) (string, error) {
	switch atyp {
	case 1:
		b := make([]byte, 4)
		if _, err := io.ReadFull(c, b); err != nil {
			return "", err
		}
		return net.IP(b).String(), nil
	case 4:
		b := make([]byte, 16)
		if _, err := io.ReadFull(c, b); err != nil {
			return "", err
		}
		return net.IP(b).String(), nil
	case 3:
		l := make([]byte, 1)
		if _, err := io.ReadFull(c, l); err != nil {
			return "", err
		}
		b := make([]byte, l[0])
		if _, err := io.ReadFull(c, b); err != nil {
			return "", err
		}
		return string(b), nil
	}
	return "", errors.New("bad address type")
}

func socksReply(c net.Conn, code byte, addr net.Addr) {
	r := []byte{5, code, 0, 1, 0, 0, 0, 0, 0, 0}
	if ta, ok := addr.(*net.UDPAddr); ok && ta != nil {
		if ip4 := ta.IP.To4(); ip4 != nil {
			copy(r[4:8], ip4)
			binary.BigEndian.PutUint16(r[8:], uint16(ta.Port))
		}
	}
	c.Write(r)
}

func handleSOCKS(ctx context.Context, c net.Conn, a *app) {
	defer c.Close()
	c.SetDeadline(time.Now().Add(15 * time.Second))
	h := make([]byte, 2)
	if _, err := io.ReadFull(c, h); err != nil || h[0] != 5 {
		return
	}
	io.CopyN(io.Discard, c, int64(h[1]))
	c.Write([]byte{5, 0})
	r := make([]byte, 4)
	if _, err := io.ReadFull(c, r); err != nil {
		return
	}
	host, err := readAddr(c, r[3])
	if err != nil {
		socksReply(c, 8, nil)
		return
	}
	pb := make([]byte, 2)
	if _, err := io.ReadFull(c, pb); err != nil {
		return
	}
	port := binary.BigEndian.Uint16(pb)

	switch r[1] {
	case 1: // CONNECT
		ip, err := a.lookup(ctx, host)
		if err != nil {
			socksReply(c, 4, nil)
			return
		}
		up, err := a.dial.DialContext(ctx, "tcp", net.JoinHostPort(ip.String(), strconv.Itoa(int(port))))
		if err != nil {
			socksReply(c, 5, nil)
			return
		}
		defer up.Close()
		socksReply(c, 0, nil)
		c.SetDeadline(time.Time{})
		done := make(chan struct{}, 2)
		go func() { io.Copy(up, c); done <- struct{}{} }()
		go func() { io.Copy(c, up); done <- struct{}{} }()
		<-done
	case 3: // UDP ASSOCIATE
		local, _ := c.LocalAddr().(*net.TCPAddr)
		pc, err := net.ListenUDP("udp", &net.UDPAddr{IP: local.IP})
		if err != nil {
			socksReply(c, 1, nil)
			return
		}
		defer pc.Close()
		socksReply(c, 0, pc.LocalAddr())
		c.SetDeadline(time.Time{})
		rctx, cancel := context.WithCancel(ctx)
		go relayUDP(rctx, pc, a)
		io.Copy(io.Discard, c) // the association lives as long as this TCP connection
		cancel()
	default:
		socksReply(c, 7, nil)
	}
}

// relayUDP moves SOCKS5 UDP datagrams between the client and the tunnel.
func relayUDP(ctx context.Context, pc *net.UDPConn, a *app) {
	go func() { <-ctx.Done(); pc.Close() }()
	var (
		mu     sync.Mutex
		client *net.UDPAddr
		ups    = map[string]net.Conn{}
	)
	defer func() {
		mu.Lock()
		for _, u := range ups {
			u.Close()
		}
		mu.Unlock()
	}()
	buf := make([]byte, 65535)
	for {
		n, src, err := pc.ReadFromUDP(buf)
		if err != nil {
			return
		}
		mu.Lock()
		if client == nil {
			client = src
		}
		fromClient := src.IP.Equal(client.IP) && src.Port == client.Port
		mu.Unlock()
		if !fromClient || n < 10 || buf[2] != 0 { // not the client, too short, or fragmented
			continue
		}
		p := buf[:n]
		var host string
		off := 4
		switch p[3] {
		case 1:
			host, off = net.IP(p[4:8]).String(), 8
		case 4:
			if n < 22 {
				continue
			}
			host, off = net.IP(p[4:20]).String(), 20
		case 3:
			l := int(p[4])
			if n < 5+l+2 {
				continue
			}
			host, off = string(p[5:5+l]), 5+l
		default:
			continue
		}
		if n < off+2 {
			continue
		}
		port := int(binary.BigEndian.Uint16(p[off:]))
		data := append([]byte(nil), p[off+2:]...)
		key := net.JoinHostPort(host, strconv.Itoa(port))

		mu.Lock()
		up := ups[key]
		mu.Unlock()
		if up == nil {
			ip, err := a.lookup(ctx, host)
			if err != nil {
				continue
			}
			up, err = a.dial.DialContext(ctx, "udp", net.JoinHostPort(ip.String(), strconv.Itoa(port)))
			if err != nil {
				continue
			}
			mu.Lock()
			ups[key] = up
			mu.Unlock()
			hdr := udpHeader(ip, port)
			go func(up net.Conn, key string, hdr []byte) {
				rb := make([]byte, 65535)
				for {
					up.SetReadDeadline(time.Now().Add(2 * time.Minute))
					m, err := up.Read(rb)
					if err != nil {
						mu.Lock()
						delete(ups, key)
						mu.Unlock()
						up.Close()
						return
					}
					mu.Lock()
					cl := client
					mu.Unlock()
					pc.WriteToUDP(append(append([]byte(nil), hdr...), rb[:m]...), cl)
				}
			}(up, key, hdr)
		}
		up.Write(data)
	}
}

func udpHeader(ip netip.Addr, port int) []byte {
	h := []byte{0, 0, 0}
	if ip.Is4() {
		h = append(h, 1)
	} else {
		h = append(h, 4)
	}
	h = append(h, ip.AsSlice()...)
	return binary.BigEndian.AppendUint16(h, uint16(port))
}
