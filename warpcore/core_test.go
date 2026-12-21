package main

import (
	"bytes"
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/base64"
	"encoding/binary"
	"encoding/pem"
	"io"
	"math/big"
	"net"
	"strconv"
	"sync"
	"testing"
	"time"
)

func TestDNSAndECH(t *testing.T) {
	q := buildDNSQuery("cloudflare-ech.com", 65)
	// fake HTTPS answer: name pointer, type 65, ECH param (key 5) = "ECHLIST"
	resp := append([]byte(nil), q...)
	resp[2], resp[3] = 0x81, 0x80
	resp[7] = 1
	rd := []byte{0, 1, 0}       // priority 1, root target
	rd = append(rd, 0, 5, 0, 7) // key 5 len 7
	rd = append(rd, []byte("ECHLIST")...)
	ans := []byte{0xC0, 0x0C, 0, 65, 0, 1, 0, 0, 0, 60}
	ans = binary.BigEndian.AppendUint16(ans, uint16(len(rd)))
	resp = append(append(resp, ans...), rd...)
	if !dnsOK(q, resp) {
		t.Fatal("dnsOK")
	}
	got, err := echFromHTTPS(resp)
	if err != nil || string(got) != "ECHLIST" {
		t.Fatalf("ech = %q, %v", got, err)
	}
}

func TestSNIPlan(t *testing.T) {
	c := &Config{SNI: "auto"}
	n, auto := sniPlan(c, "")
	if !auto || n[0] != sniBase || len(n) != 7 {
		t.Fatal(n, auto)
	}
	n, _ = sniPlan(c, "chatgpt.com")
	if n[0] != "chatgpt.com" || len(n) != 7 {
		t.Fatal(n)
	}
	if n, auto = sniPlan(&Config{SNI: "base"}, ""); auto || n[0] != sniBase {
		t.Fatal(n)
	}
	if n, auto = sniPlan(&Config{SNI: "a.com"}, "x.com"); auto || len(n) != 1 || n[0] != "a.com" {
		t.Fatal(n, auto)
	}
	if n, auto = sniPlan(&Config{SNI: "a.com, b.com"}, ""); !auto || len(n) != 2 {
		t.Fatal(n, auto)
	}
	if n, _ = sniPlan(&Config{SNI: "bad name!"}, ""); n[0] != sniBase {
		t.Fatal(n)
	}
}

func TestFragConn(t *testing.T) {
	c1, c2 := net.Pipe()
	defer c1.Close()
	defer c2.Close()
	f := newFragConn(c1, &Config{FragmentSize: "10-20", FragmentDelay: "0-1"})
	payload := bytes.Repeat([]byte("x"), 100)
	go func() { f.Write(payload); f.Write([]byte("second")) }()
	var reads []int
	var all []byte
	buf := make([]byte, 4096)
	for len(all) < 106 {
		c2.SetReadDeadline(time.Now().Add(2 * time.Second))
		n, err := c2.Read(buf)
		if err != nil {
			t.Fatal(err)
		}
		reads = append(reads, n)
		all = append(all, buf[:n]...)
	}
	if !bytes.Equal(all, append(payload, "second"...)) {
		t.Fatal("data changed")
	}
	if len(reads) < 7 || reads[0] < 10 || reads[0] > 20 {
		t.Fatalf("not fragmented: %v", reads)
	}
	if reads[len(reads)-1] != 6 {
		t.Fatalf("second write was cut: %v", reads)
	}
}

func TestRanges(t *testing.T) {
	if a, b, ok := parseRange("100-200", 1, 4096); !ok || a != 100 || b != 200 {
		t.Fatal(a, b, ok)
	}
	if _, _, ok := parseRange("0-5000", 1, 4096); ok {
		t.Fatal("range accepted")
	}
	s := dnsServers("1.1.1.1, 8.8.8.8:5353;[2606:4700:4700::1111]")
	if len(s) != 3 || s[0] != "1.1.1.1:53" || s[1] != "8.8.8.8:5353" || s[2] != "[2606:4700:4700::1111]:53" {
		t.Fatal(s)
	}
}

func TestCandidates(t *testing.T) {
	st := &state{Bad: map[string]int64{}}
	c := &Config{Scan: "balanced", IP: "4", Identity: Identity{EndpointV4: "162.159.198.2"}}
	l := candidates(c, st)
	if l[0] != "162.159.198.2:443" || len(l) < 20 || len(l) > 60 {
		t.Fatal(len(l), l[:3])
	}
	seen := map[string]bool{}
	for _, e := range l {
		if seen[e] {
			t.Fatal("duplicate", e)
		}
		seen[e] = true
	}
	st.Bad["162.159.198.1:443"] = time.Now().Add(time.Hour).Unix()
	for _, e := range candidates(c, st) {
		if e == "162.159.198.1:443" {
			t.Fatal("bad gateway offered")
		}
	}
	if l := candidates(&Config{Scan: "off", IP: "4", Identity: Identity{EndpointV4: "1.2.3.4"}}, st); len(l) != 1 {
		t.Fatal(l)
	}
	if l := candidates(&Config{Endpoint: "9.9.9.9:443"}, st); len(l) != 1 || l[0] != "9.9.9.9:443" {
		t.Fatal(l)
	}
	if l := candidates(&Config{Scan: "turbo", IP: "dual"}, st); len(l) == 0 {
		t.Fatal("no dual candidates")
	}
}

// A TLS server with a pinned key: every fingerprint must pass, ALPN must be h2, the pin must hold,
// and the client certificate must arrive.
func TestTLSClientPin(t *testing.T) {
	key, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	tpl := &x509.Certificate{SerialNumber: big.NewInt(1), Subject: pkix.Name{CommonName: "x"},
		NotBefore: time.Now().Add(-time.Hour), NotAfter: time.Now().Add(time.Hour), DNSNames: []string{"a.test"}}
	der, _ := x509.CreateCertificate(rand.Reader, tpl, tpl, &key.PublicKey, key)
	pubDER, _ := x509.MarshalPKIXPublicKey(&key.PublicKey)
	pemKey := string(pem.EncodeToMemory(&pem.Block{Type: "PUBLIC KEY", Bytes: pubDER}))

	var mu sync.Mutex
	var gotSNI string
	var gotCert bool
	srv := &tls.Config{
		Certificates: []tls.Certificate{{Certificate: [][]byte{der}, PrivateKey: key}},
		NextProtos:   []string{"h2", "http/1.1"},
		ClientAuth:   tls.RequestClientCert,
		GetConfigForClient: func(h *tls.ClientHelloInfo) (*tls.Config, error) {
			mu.Lock()
			gotSNI = h.ServerName
			mu.Unlock()
			return nil, nil
		},
	}
	ln, err := tls.Listen("tcp", "127.0.0.1:0", srv)
	if err != nil {
		t.Fatal(err)
	}
	defer ln.Close()
	go func() {
		for {
			c, err := ln.Accept()
			if err != nil {
				return
			}
			go func() {
				tc := c.(*tls.Conn)
				if tc.Handshake() == nil && len(tc.ConnectionState().PeerCertificates) > 0 {
					mu.Lock()
					gotCert = true
					mu.Unlock()
				}
				io.Copy(io.Discard, c)
			}()
		}
	}()

	priv, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	privDER, _ := x509.MarshalECPrivateKey(priv)
	mk := func(fp, pin string) *Config {
		return &Config{Fingerprint: fp, Identity: Identity{
			PrivateKey: base64.StdEncoding.EncodeToString(privDER), EndpointPubPEM: pin}}
	}
	for _, fp := range []string{"chrome", "chrome-120", "firefox", "safari", "ios", "edge", "go", "semi-python"} {
		c := mk(fp, pemKey)
		cert, err := clientCert(c)
		if err != nil {
			t.Fatal(err)
		}
		raw, err := net.Dial("tcp", ln.Addr().String())
		if err != nil {
			t.Fatal(err)
		}
		ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		conn, proto, err := tlsClient(ctx, newFragConn(raw, &Config{FragmentSize: "50-80", FragmentDelay: "0-1"}), c, "a.test", cert, nil)
		cancel()
		if err != nil {
			t.Fatalf("%s: %v", fp, err)
		}
		mu.Lock()
		sniSeen := gotSNI
		mu.Unlock()
		if proto != "h2" || sniSeen != "a.test" {
			t.Fatalf("%s: proto=%q sni=%q", fp, proto, sniSeen)
		}
		conn.Close()
	}
	time.Sleep(100 * time.Millisecond)
	mu.Lock()
	certSeen := gotCert
	mu.Unlock()
	if !certSeen {
		t.Fatal("client certificate not sent")
	}
	// a different pinned key must be refused
	other, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	od, _ := x509.MarshalPKIXPublicKey(&other.PublicKey)
	bad := mk("chrome", string(pem.EncodeToMemory(&pem.Block{Type: "PUBLIC KEY", Bytes: od})))
	cert, _ := clientCert(bad)
	raw, _ := net.Dial("tcp", ln.Addr().String())
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	if _, _, err := tlsClient(ctx, raw, bad, "a.test", cert, nil); err == nil {
		t.Fatal("wrong pin accepted")
	}
}

type plainDialer struct{}

func (plainDialer) DialContext(ctx context.Context, n, a string) (net.Conn, error) {
	return (&net.Dialer{}).DialContext(ctx, n, a)
}

// SOCKS5 end to end with the tunnel replaced by the local network: CONNECT, UDP ASSOCIATE and the HTTP proxy.
func TestSOCKSAndHTTPProxy(t *testing.T) {
	a := &app{dial: plainDialer{}, dns: []string{"127.0.0.1:53"}}
	a.res = net.DefaultResolver

	tcpEcho, _ := net.Listen("tcp", "127.0.0.1:0")
	defer tcpEcho.Close()
	go func() {
		for {
			c, err := tcpEcho.Accept()
			if err != nil {
				return
			}
			go io.Copy(c, c)
		}
	}()
	udpEcho, _ := net.ListenPacket("udp", "127.0.0.1:0")
	defer udpEcho.Close()
	go func() {
		b := make([]byte, 2048)
		for {
			n, from, err := udpEcho.ReadFrom(b)
			if err != nil {
				return
			}
			udpEcho.WriteTo(append([]byte("echo:"), b[:n]...), from)
		}
	}()

	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	sl, _ := net.Listen("tcp", "127.0.0.1:0")
	bind := sl.Addr().String()
	sl.Close()
	go serveSOCKS5(ctx, bind, a)
	time.Sleep(200 * time.Millisecond)

	hs := func(c net.Conn, cmd byte, host net.IP, port int) (rep byte, bnd *net.UDPAddr) {
		c.Write([]byte{5, 1, 0})
		r := make([]byte, 2)
		io.ReadFull(c, r)
		req := []byte{5, cmd, 0, 1}
		req = append(req, host.To4()...)
		req = binary.BigEndian.AppendUint16(req, uint16(port))
		c.Write(req)
		resp := make([]byte, 10)
		if _, err := io.ReadFull(c, resp); err != nil {
			t.Fatal(err)
		}
		return resp[1], &net.UDPAddr{IP: net.IP(resp[4:8]), Port: int(binary.BigEndian.Uint16(resp[8:]))}
	}

	// CONNECT
	c, err := net.Dial("tcp", bind)
	if err != nil {
		t.Fatal(err)
	}
	defer c.Close()
	tp := tcpEcho.Addr().(*net.TCPAddr)
	if rep, _ := hs(c, 1, tp.IP, tp.Port); rep != 0 {
		t.Fatal("connect reply", rep)
	}
	c.Write([]byte("ping"))
	b := make([]byte, 4)
	c.SetReadDeadline(time.Now().Add(3 * time.Second))
	if _, err := io.ReadFull(c, b); err != nil || string(b) != "ping" {
		t.Fatal(string(b), err)
	}

	// UDP ASSOCIATE
	c2, _ := net.Dial("tcp", bind)
	defer c2.Close()
	rep, bnd := hs(c2, 3, net.IPv4zero, 0)
	if rep != 0 || bnd.Port == 0 {
		t.Fatal("associate reply", rep, bnd)
	}
	u, _ := net.DialUDP("udp", nil, bnd)
	defer u.Close()
	up := udpEcho.LocalAddr().(*net.UDPAddr)
	pkt := []byte{0, 0, 0, 1}
	pkt = append(pkt, up.IP.To4()...)
	pkt = binary.BigEndian.AppendUint16(pkt, uint16(up.Port))
	pkt = append(pkt, "hello"...)
	for i := 0; i < 2; i++ { // the second packet reuses the same upstream socket
		u.Write(pkt)
		u.SetReadDeadline(time.Now().Add(3 * time.Second))
		rb := make([]byte, 2048)
		n, err := u.Read(rb)
		if err != nil {
			t.Fatal(err)
		}
		if n < 10 || string(rb[10:n]) != "echo:hello" || rb[3] != 1 {
			t.Fatalf("udp reply %v", rb[:n])
		}
	}

	// HTTP proxy CONNECT
	hl, _ := net.Listen("tcp", "127.0.0.1:0")
	hb := hl.Addr().String()
	hl.Close()
	go serveHTTPProxy(ctx, hb, a)
	time.Sleep(200 * time.Millisecond)
	hc, err := net.Dial("tcp", hb)
	if err != nil {
		t.Fatal(err)
	}
	defer hc.Close()
	hc.Write([]byte("CONNECT " + tcpEcho.Addr().String() + " HTTP/1.1\r\nHost: x\r\n\r\n"))
	line := make([]byte, 39)
	hc.SetReadDeadline(time.Now().Add(3 * time.Second))
	if _, err := io.ReadFull(hc, line); err != nil || string(line[:12]) != "HTTP/1.1 200" {
		t.Fatal(string(line), err)
	}
	hc.Write([]byte("abc"))
	b3 := make([]byte, 3)
	if _, err := io.ReadFull(hc, b3); err != nil || string(b3) != "abc" {
		t.Fatal(string(b3), err)
	}
	_ = strconv.Itoa
}

func TestState(t *testing.T) {
	p := t.TempDir() + "/s.json"
	s := loadState(p)
	if s.cachedSNI() != "" || s.lastEndpoint() != "" {
		t.Fatal("not empty")
	}
	s.good("1.2.3.4:443", "chatgpt.com")
	s2 := loadState(p)
	if s2.cachedSNI() != "chatgpt.com" || s2.lastEndpoint() != "1.2.3.4:443" {
		t.Fatal("not persisted")
	}
	s2.bad("1.2.3.4:443")
	if !s2.isBad("1.2.3.4:443") || s2.lastEndpoint() != "" {
		t.Fatal("bad not recorded")
	}
	s2.sniFailed()
	s2.sniFailed()
	if s2.cachedSNI() != "" {
		t.Fatal("sni still trusted after failures")
	}
}
