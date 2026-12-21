package main

import (
	"bytes"
	"context"
	"crypto/ecdsa"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/base64"
	"encoding/pem"
	"errors"
	"fmt"
	"math/big"
	mrand "math/rand"
	"net"
	"time"

	connectip "github.com/quic-go/connect-ip-go"
	"github.com/quic-go/quic-go"
	"github.com/quic-go/quic-go/http3"
	"github.com/yosida95/uritemplate/v3"
)

// packetConn is one CONNECT-IP session, whatever carries it (HTTP/3 datagrams or HTTP/2 capsules).
type packetConn interface {
	ReadPacket(b []byte) (int, error)
	WritePacket(b []byte) error
	Close() error
}

type session struct {
	pc      packetConn
	closers []func()
	ep      string
	sni     string
	rtt     time.Duration
}

func (s *session) Close() {
	s.pc.Close()
	for _, f := range s.closers {
		f()
	}
}

// refusedError is a CONNECT-IP answer that is not 2xx. 401 and 403 mean the identity is not accepted.
type refusedError struct{ code int }

func (e refusedError) Error() string { return fmt.Sprintf("connect-ip refused: %d", e.code) }

func (e refusedError) identityRejected() bool { return e.code == 401 || e.code == 403 }

type h3Conn struct{ c *connectip.Conn }

func (h h3Conn) ReadPacket(b []byte) (int, error) { return h.c.ReadPacket(b) }
func (h h3Conn) WritePacket(b []byte) error       { _, err := h.c.WritePacket(b); return err }
func (h h3Conn) Close() error                     { return h.c.Close() }

func clientCert(c *Config) (tls.Certificate, error) {
	der, err := base64.StdEncoding.DecodeString(c.Identity.PrivateKey)
	if err != nil {
		return tls.Certificate{}, err
	}
	priv, err := x509.ParseECPrivateKey(der)
	if err != nil {
		return tls.Certificate{}, err
	}
	tpl := &x509.Certificate{
		SerialNumber: big.NewInt(0),
		Subject:      pkix.Name{},
		NotBefore:    time.Now().Add(-time.Hour),
		NotAfter:     time.Now().Add(24 * time.Hour),
		KeyUsage:     x509.KeyUsageDigitalSignature,
	}
	cert, err := x509.CreateCertificate(rand.Reader, tpl, tpl, &priv.PublicKey, priv)
	if err != nil {
		return tls.Certificate{}, err
	}
	return tls.Certificate{Certificate: [][]byte{cert}, PrivateKey: priv}, nil
}

// pinServer accepts the server only if its leaf key equals the key WARP gave us.
func pinServer(pemKey string) func([][]byte, [][]*x509.Certificate) error {
	blk, _ := pem.Decode([]byte(pemKey))
	var want *ecdsa.PublicKey
	if blk != nil {
		if k, err := x509.ParsePKIXPublicKey(blk.Bytes); err == nil {
			want, _ = k.(*ecdsa.PublicKey)
		}
	}
	return func(raw [][]byte, _ [][]*x509.Certificate) error {
		if want == nil {
			return errors.New("no pinned endpoint key")
		}
		if len(raw) == 0 {
			return errors.New("no server certificate")
		}
		leaf, err := x509.ParseCertificate(raw[0])
		if err != nil {
			return err
		}
		got, err := x509.MarshalPKIXPublicKey(leaf.PublicKey)
		if err != nil {
			return err
		}
		exp, _ := x509.MarshalPKIXPublicKey(want)
		if !bytes.Equal(got, exp) {
			return errors.New("endpoint key mismatch")
		}
		return nil
	}
}

// dialOpts is one connection attempt: a gateway, a server name, an optional ECHConfigList.
type dialOpts struct {
	ep      string
	sni     string
	ech     []byte
	timeout time.Duration
}

// dialMasque connects with the transport in c.HTTP. "auto" tries HTTP/3 for a few seconds, then HTTP/2.
// The context must outlive the session: it also carries the CONNECT stream.
func dialMasque(ctx context.Context, c *Config, o dialOpts) (*session, error) {
	cert, err := clientCert(c)
	if err != nil {
		return nil, err
	}
	if o.timeout == 0 {
		o.timeout = 15 * time.Second
	}
	var s *session
	switch c.HTTP {
	case "h2":
		s, err = dialH2(ctx, c, cert, o, o.timeout)
	case "h3":
		s, err = dialH3(ctx, c, cert, o, o.timeout)
	default:
		h3t := o.timeout / 2
		if h3t > 6*time.Second {
			h3t = 6 * time.Second
		}
		if s, err = dialH3(ctx, c, cert, o, h3t); err != nil {
			var rf refusedError
			if ctx.Err() != nil || errors.As(err, &rf) {
				return nil, err
			}
			s, err = dialH2(ctx, c, cert, o, o.timeout)
		}
	}
	if err != nil {
		return nil, err
	}
	s.ep, s.sni = o.ep, o.sni
	return s, nil
}

// attempt gives a dial its own timeout without cancelling the session when the dial succeeds.
func attempt(parent context.Context, d time.Duration) (context.Context, context.CancelFunc, func()) {
	ctx, cancel := context.WithCancel(parent)
	t := time.AfterFunc(d, cancel)
	return ctx, cancel, func() { t.Stop() }
}

// sendOpener writes something before the QUIC handshake so the first packet of the flow is
// not a bare Initial.
func sendOpener(udp *net.UDPConn, raddr *net.UDPAddr, kind string) {
	switch kind {
	case "stun":
		p := make([]byte, 20) // STUN binding request
		p[1], p[4], p[5], p[6], p[7] = 0x01, 0x21, 0x12, 0xA4, 0x42
		rand.Read(p[8:])
		udp.WriteToUDP(p, raddr)
		time.Sleep(15 * time.Millisecond)
	case "noise":
		for i := 0; i < 1+mrand.Intn(3); i++ {
			p := make([]byte, 20+mrand.Intn(41))
			rand.Read(p)
			p[0] &= 0x3F // not a QUIC long header
			udp.WriteToUDP(p, raddr)
			time.Sleep(time.Duration(5+mrand.Intn(10)) * time.Millisecond)
		}
	}
}

func dialH3(parent context.Context, c *Config, cert tls.Certificate, o dialOpts, timeout time.Duration) (*session, error) {
	start := time.Now()
	ctx, cancel, stop := attempt(parent, timeout)
	defer stop()
	raddr, err := net.ResolveUDPAddr("udp", o.ep)
	if err != nil {
		cancel()
		return nil, err
	}
	udp, err := net.ListenUDP("udp", nil)
	if err != nil {
		cancel()
		return nil, err
	}
	fail := func(err error) (*session, error) {
		cancel()
		udp.Close()
		return nil, err
	}
	sendOpener(udp, raddr, c.Opener)
	tlsConf := &tls.Config{
		Certificates:                   []tls.Certificate{cert},
		ServerName:                     o.sni,
		NextProtos:                     []string{http3.NextProtoH3},
		InsecureSkipVerify:             true, // real check is the pin below
		VerifyPeerCertificate:          pinServer(c.Identity.EndpointPubPEM),
		MinVersion:                     tls.VersionTLS13,
		EncryptedClientHelloConfigList: o.ech,
	}
	qconf := &quic.Config{
		EnableDatagrams:   true,
		KeepAlivePeriod:   30 * time.Second,
		InitialPacketSize: 1350,
	}
	if c.Opener == "quic-v2" {
		qconf.Versions = []quic.Version{quic.Version2, quic.Version1}
	}
	qc, err := quic.Dial(ctx, udp, raddr, tlsConf, qconf)
	if err != nil {
		return fail(err)
	}
	tr := &http3.Transport{EnableDatagrams: true}
	cc := tr.NewClientConn(qc)
	select {
	case <-cc.ReceivedSettings():
	case <-ctx.Done():
		qc.CloseWithError(0, "")
		return fail(ctx.Err())
	}
	tmpl := uritemplate.MustNew("https://cloudflareaccess.com")
	req, err := connectip.NewRequest(ctx, tmpl)
	if err != nil {
		qc.CloseWithError(0, "")
		return fail(err)
	}
	ipc, rsp, err := connectip.NewClientConn(cc).Dial(req)
	if err != nil {
		qc.CloseWithError(0, "")
		if rsp != nil {
			return fail(refusedError{rsp.StatusCode})
		}
		return fail(err)
	}
	return &session{pc: h3Conn{ipc}, rtt: time.Since(start), closers: []func(){
		func() { qc.CloseWithError(0, "") }, func() { udp.Close() }, cancel,
	}}, nil
}
