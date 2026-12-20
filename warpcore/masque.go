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

type session struct {
	ip   *connectip.Conn
	qc   quic.Connection
	udp  *net.UDPConn
}

func (s *session) Close() {
	s.ip.Close()
	s.qc.CloseWithError(0, "")
	s.udp.Close()
}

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

func dialMasque(ctx context.Context, c *Config) (*session, error) {
	cert, err := clientCert(c)
	if err != nil {
		return nil, err
	}
	host := c.Endpoint
	if host == "" {
		host = net.JoinHostPort(c.Identity.EndpointV4, "443")
	}
	raddr, err := net.ResolveUDPAddr("udp", host)
	if err != nil {
		return nil, err
	}
	udp, err := net.ListenUDP("udp", nil)
	if err != nil {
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
		udp.Close()
		return nil, err
	}
	tr := &http3.Transport{EnableDatagrams: true}
	cc := tr.NewClientConn(qc)
	select {
	case <-cc.ReceivedSettings():
	case <-ctx.Done():
		qc.CloseWithError(0, "")
		udp.Close()
		return nil, ctx.Err()
	}
	tmpl := uritemplate.MustNew("https://cloudflareaccess.com")
	ipc, rsp, err := connectip.Dial(ctx, cc, tmpl)
	if err != nil {
		qc.CloseWithError(0, "")
		udp.Close()
		return nil, err
	}
	if rsp.StatusCode/100 != 2 {
		return nil, errors.New("connect-ip refused: " + rsp.Status)
	}
	return &session{ip: ipc, qc: qc, udp: udp}, nil
}
