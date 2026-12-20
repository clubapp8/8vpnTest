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
	"math/big"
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
}

func (s *session) Close() {
	s.pc.Close()
	for _, f := range s.closers {
		f()
	}
}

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

// dialMasque connects with the transport in c.HTTP. "auto" tries HTTP/3 for a few seconds, then HTTP/2.
// The context must outlive the session: it also carries the CONNECT stream.
func dialMasque(ctx context.Context, c *Config) (*session, error) {
	cert, err := clientCert(c)
	if err != nil {
		return nil, err
	}
	host := c.Endpoint
	if host == "" {
		host = net.JoinHostPort(c.Identity.EndpointV4, "443")
	}
	switch c.HTTP {
	case "h2":
		return dialH2(ctx, c, cert, host, 15*time.Second)
	case "h3":
		return dialH3(ctx, c, cert, host, 15*time.Second)
	}
	if s, err := dialH3(ctx, c, cert, host, 6*time.Second); err == nil {
		return s, nil
	} else if ctx.Err() != nil {
		return nil, err
	}
	return dialH2(ctx, c, cert, host, 15*time.Second)
}

// attempt gives a dial its own timeout without cancelling the session when the dial succeeds.
func attempt(parent context.Context, d time.Duration) (context.Context, context.CancelFunc, func()) {
	ctx, cancel := context.WithCancel(parent)
	t := time.AfterFunc(d, cancel)
	return ctx, cancel, func() { t.Stop() }
}

func dialH3(parent context.Context, c *Config, cert tls.Certificate, host string, timeout time.Duration) (*session, error) {
	ctx, cancel, stop := attempt(parent, timeout)
	defer stop()
	raddr, err := net.ResolveUDPAddr("udp", host)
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
	tlsConf := &tls.Config{
		Certificates:          []tls.Certificate{cert},
		ServerName:            c.SNI,
		NextProtos:            []string{http3.NextProtoH3},
		InsecureSkipVerify:    true, // real check is the pin below
		VerifyPeerCertificate: pinServer(c.Identity.EndpointPubPEM),
		MinVersion:            tls.VersionTLS13,
	}
	qc, err := quic.Dial(ctx, udp, raddr, tlsConf, &quic.Config{
		EnableDatagrams:   true,
		KeepAlivePeriod:   30 * time.Second,
		InitialPacketSize: 1350,
	})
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
	ipc, rsp, err := connectip.Dial(ctx, cc, tmpl)
	if err != nil {
		qc.CloseWithError(0, "")
		return fail(err)
	}
	if rsp.StatusCode/100 != 2 {
		ipc.Close()
		qc.CloseWithError(0, "")
		return fail(errors.New("connect-ip refused: " + rsp.Status))
	}
	return &session{pc: h3Conn{ipc}, closers: []func(){
		func() { qc.CloseWithError(0, "") }, func() { udp.Close() }, cancel,
	}}, nil
}
