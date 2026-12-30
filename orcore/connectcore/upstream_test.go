package connectcore

import (
	"context"
	"encoding/binary"
	"io"
	"net"
	"strconv"
	"testing"
	"time"
)

// recordingSOCKS5 accepts a CONNECT, reports its target and answers with code.
func recordingSOCKS5(t *testing.T, code byte) (string, <-chan string) {
	t.Helper()
	l, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = l.Close() })
	targets := make(chan string, 16)
	go func() {
		for {
			c, err := l.Accept()
			if err != nil {
				return
			}
			go func() {
				defer c.Close()
				b := make([]byte, 262)
				if _, err := io.ReadFull(c, b[:3]); err != nil {
					return
				}
				_, _ = c.Write([]byte{5, 0})
				if _, err := io.ReadFull(c, b[:5]); err != nil || b[3] != 3 {
					return
				}
				n := int(b[4])
				if _, err := io.ReadFull(c, b[:n+2]); err != nil {
					return
				}
				targets <- net.JoinHostPort(string(b[:n]), strconv.Itoa(int(binary.BigEndian.Uint16(b[n:]))))
				_, _ = c.Write([]byte{5, code, 0, 1, 0, 0, 0, 0, 0, 0})
			}()
		}
	}()
	return l.Addr().String(), targets
}

func wantTarget(t *testing.T, targets <-chan string, want string) {
	t.Helper()
	select {
	case got := <-targets:
		if got != want {
			t.Fatalf("target = %s, want %s", got, want)
		}
	case <-time.After(5 * time.Second):
		t.Fatalf("nothing asked for %s", want)
	}
}

// The names below do not resolve, so each request can only arrive through the upstream.
func TestUpstreamCarriesEngineDials(t *testing.T) {
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	server, targets := recordingSOCKS5(t, 0)
	engine := New()
	engine.Upstream = server

	if _, err := engine.relayDialer()(ctx, "relay.invalid", 8443); err != nil {
		t.Fatal(err)
	}
	wantTarget(t, targets, "relay.invalid:8443")

	if !engine.networkAlive(ctx, []string{"front.invalid:443"}) {
		t.Fatal("network reported down")
	}
	wantTarget(t, targets, "front.invalid:443")

	// The server closes after its reply, so the request itself fails.
	_, _ = engine.tracedBrokerClient().Get("http://broker.invalid/")
	wantTarget(t, targets, "broker.invalid:80")

	bridge := engine.upstreamWebSocketDialer()
	conn, err := bridge.NetDialContext(ctx, "tcp", "cdn.invalid:443")
	if err != nil {
		t.Fatal(err)
	}
	_ = conn.Close()
	wantTarget(t, targets, "cdn.invalid:443")
}

func TestUpstreamRefusalFailsTheProbe(t *testing.T) {
	server, _ := recordingSOCKS5(t, 5)
	engine := New()
	engine.Upstream = server
	if _, err := engine.relayDialer()(context.Background(), "relay.invalid", 443); err == nil {
		t.Fatal("refused connect counted as reachable")
	}
}

func TestSOCKS5DialerHonorsCancel(t *testing.T) {
	l, err := net.Listen("tcp", "127.0.0.1:0") // accepts nothing, so no reply comes
	if err != nil {
		t.Fatal(err)
	}
	defer l.Close()
	d := SOCKS5Dialer{Server: l.Addr().String(), Timeout: 200 * time.Millisecond}
	if _, err := d.DialContext(context.Background(), "tcp", "relay.invalid:443"); err == nil {
		t.Fatal("no error")
	}
}
