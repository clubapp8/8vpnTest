package main

import (
	"bytes"
	"context"
	"crypto/tls"
	"encoding/binary"
	"errors"
	"io"
	"net"
	"net/http"
	"strings"
	"sync"
	"time"
)

var (
	echMu    sync.Mutex
	echCache = map[string]struct {
		list []byte
		at   time.Time
	}{}
)

// fetchECH asks dnsSpec for the HTTPS record of domain and returns its ECHConfigList.
// dnsSpec: udp://1.1.1.1  tcp://8.8.8.8  https://1.1.1.1/dns-query[@sni=name][@address=ip]
func fetchECH(ctx context.Context, dnsSpec, domain string) ([]byte, error) {
	key := dnsSpec + "|" + domain
	echMu.Lock()
	if e, ok := echCache[key]; ok && time.Since(e.at) < time.Hour {
		echMu.Unlock()
		return e.list, nil
	}
	echMu.Unlock()

	ctx, cancel := context.WithTimeout(ctx, 8*time.Second)
	defer cancel()
	q := buildDNSQuery(domain, 65)
	var resp []byte
	var err error
	scheme, rest, _ := strings.Cut(dnsSpec, "://")
	switch strings.ToLower(scheme) {
	case "udp":
		resp, err = dnsUDP(ctx, withPort(rest, "53"), q)
	case "tcp":
		resp, err = dnsTCP(ctx, withPort(rest, "53"), q)
	case "https":
		resp, err = dnsDoH(ctx, rest, q)
	default:
		return nil, errors.New("unsupported ECH DNS: " + dnsSpec)
	}
	if err != nil {
		return nil, err
	}
	if !dnsOK(q, resp) {
		return nil, errors.New("the ECH DNS server did not answer")
	}
	list, err := echFromHTTPS(resp)
	if err != nil {
		return nil, err
	}
	echMu.Lock()
	echCache[key] = struct {
		list []byte
		at   time.Time
	}{list, time.Now()}
	echMu.Unlock()
	return list, nil
}

func withPort(hp, port string) string {
	hp = strings.TrimSuffix(hp, "/")
	if _, _, err := net.SplitHostPort(hp); err == nil {
		return hp
	}
	return net.JoinHostPort(strings.Trim(hp, "[]"), port)
}

func dnsUDP(ctx context.Context, addr string, q []byte) ([]byte, error) {
	c, err := (&net.Dialer{}).DialContext(ctx, "udp", addr)
	if err != nil {
		return nil, err
	}
	defer c.Close()
	c.SetDeadline(time.Now().Add(5 * time.Second))
	if _, err := c.Write(q); err != nil {
		return nil, err
	}
	buf := make([]byte, 4096)
	n, err := c.Read(buf)
	return buf[:n], err
}

func dnsTCP(ctx context.Context, addr string, q []byte) ([]byte, error) {
	c, err := (&net.Dialer{}).DialContext(ctx, "tcp", addr)
	if err != nil {
		return nil, err
	}
	defer c.Close()
	c.SetDeadline(time.Now().Add(5 * time.Second))
	m := binary.BigEndian.AppendUint16(nil, uint16(len(q)))
	if _, err := c.Write(append(m, q...)); err != nil {
		return nil, err
	}
	var l [2]byte
	if _, err := io.ReadFull(c, l[:]); err != nil {
		return nil, err
	}
	buf := make([]byte, binary.BigEndian.Uint16(l[:]))
	_, err = io.ReadFull(c, buf)
	return buf, err
}

func dnsDoH(ctx context.Context, spec string, q []byte) ([]byte, error) {
	parts := strings.Split(spec, "@")
	url := "https://" + parts[0]
	if !strings.Contains(parts[0], "/") {
		url += "/dns-query"
	}
	var sni, addr string
	for _, p := range parts[1:] {
		k, v, _ := strings.Cut(p, "=")
		switch k {
		case "sni":
			sni = v
		case "address":
			addr = v
		}
	}
	tr := &http.Transport{TLSClientConfig: &tls.Config{ServerName: sni}}
	if addr != "" {
		tr.DialContext = func(ctx context.Context, network, a string) (net.Conn, error) {
			return (&net.Dialer{}).DialContext(ctx, network, withPort(addr, "443"))
		}
	}
	defer tr.CloseIdleConnections()
	req, _ := http.NewRequestWithContext(ctx, http.MethodPost, url, bytes.NewReader(q))
	req.Header.Set("Content-Type", "application/dns-message")
	req.Header.Set("Accept", "application/dns-message")
	rsp, err := (&http.Client{Transport: tr, Timeout: 8 * time.Second}).Do(req)
	if err != nil {
		return nil, err
	}
	defer rsp.Body.Close()
	if rsp.StatusCode != 200 {
		return nil, errors.New("DoH: " + rsp.Status)
	}
	return io.ReadAll(io.LimitReader(rsp.Body, 1<<16))
}
