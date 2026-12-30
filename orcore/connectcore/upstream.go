// 8VPN addition to connectcore v0.23.2 (see PATCH-8VPN.md).

package connectcore

import (
	"context"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"strconv"
	"time"

	"github.com/gorilla/websocket"
)

// contextDialer is what the engine's raw probes need from a dialer.
type contextDialer interface {
	DialContext(ctx context.Context, network, address string) (net.Conn, error)
}

// SOCKS5Dialer opens TCP connections through a SOCKS5 server without
// authentication. Host names are passed to the server, so they are resolved
// behind it.
type SOCKS5Dialer struct {
	Server  string        // host:port of the SOCKS5 server
	Timeout time.Duration // whole handshake; 0 leaves it to the context
}

// DialContext connects to address through the server. It never dials address directly.
func (d SOCKS5Dialer) DialContext(ctx context.Context, network, address string) (net.Conn, error) {
	switch network {
	case "tcp", "tcp4", "tcp6":
	default:
		return nil, fmt.Errorf("SOCKS5: network %q is not supported", network)
	}
	host, portText, err := net.SplitHostPort(address)
	if err != nil {
		return nil, err
	}
	port, err := strconv.ParseUint(portText, 10, 16)
	if err != nil {
		return nil, fmt.Errorf("SOCKS5: invalid port %q", portText)
	}
	request := []byte{5, 1, 0}
	if ip := net.ParseIP(host); ip == nil {
		if len(host) == 0 || len(host) > 255 {
			return nil, errors.New("SOCKS5: invalid host name")
		}
		request = append(request, 3, byte(len(host)))
		request = append(request, host...)
	} else if v4 := ip.To4(); v4 != nil {
		request = append(append(request, 1), v4...)
	} else {
		request = append(append(request, 4), ip.To16()...)
	}
	request = binary.BigEndian.AppendUint16(request, uint16(port))

	if d.Timeout > 0 {
		var cancel context.CancelFunc
		ctx, cancel = context.WithTimeout(ctx, d.Timeout)
		defer cancel()
	}
	conn, err := (&net.Dialer{}).DialContext(ctx, "tcp", d.Server)
	if err != nil {
		return nil, fmt.Errorf("SOCKS5 server: %w", err)
	}
	// Cancelling the context unblocks the handshake.
	stop := context.AfterFunc(ctx, func() { _ = conn.SetDeadline(time.Unix(1, 0)) })
	err = socks5Handshake(conn, request)
	if !stop() {
		err = errors.Join(ctx.Err(), err)
	}
	if err != nil {
		_ = conn.Close()
		return nil, fmt.Errorf("SOCKS5 connect to %s: %w", address, err)
	}
	return conn, nil
}

func socks5Handshake(conn net.Conn, request []byte) error {
	if _, err := conn.Write([]byte{5, 1, 0}); err != nil {
		return err
	}
	reply := make([]byte, 2)
	if _, err := io.ReadFull(conn, reply); err != nil {
		return err
	}
	if reply[0] != 5 || reply[1] != 0 {
		return errors.New("the server requires authentication or is not SOCKS5")
	}
	if _, err := conn.Write(request); err != nil {
		return err
	}
	head := make([]byte, 4)
	if _, err := io.ReadFull(conn, head); err != nil {
		return err
	}
	if head[1] != 0 {
		return fmt.Errorf("refused (code %d)", head[1])
	}
	// Skip the bound address and port.
	var size int
	switch head[3] {
	case 1:
		size = 4
	case 4:
		size = 16
	case 3:
		if _, err := io.ReadFull(conn, head[:1]); err != nil {
			return err
		}
		size = int(head[0])
	default:
		return fmt.Errorf("unknown address type %d", head[3])
	}
	_, err := io.CopyN(io.Discard, conn, int64(size)+2)
	return err
}

// NewUpstreamHTTPClient returns an HTTP client for broker requests that goes
// through the SOCKS5 server. It uses ordinary TLS: the local network only sees
// the upstream tunnel, so the ECH and no-SNI dialing is not needed. Like the
// brokerapi client it follows no redirects.
func NewUpstreamHTTPClient(server string) *http.Client {
	transport := http.DefaultTransport.(*http.Transport).Clone()
	transport.Proxy = nil
	transport.DialContext = SOCKS5Dialer{Server: server, Timeout: 30 * time.Second}.DialContext
	return &http.Client{
		Transport: transport,
		CheckRedirect: func(*http.Request, []*http.Request) error {
			return errors.New("broker redirects are not followed")
		},
	}
}

// probeDialerFor is the dialer of the engine's reachability probes.
func (s *Engine) probeDialerFor(timeout time.Duration) contextDialer {
	if s.Upstream != "" {
		return SOCKS5Dialer{Server: s.Upstream, Timeout: timeout}
	}
	return s.protectedNetDialer(timeout)
}

// upstreamBrokerClient is cached so that broker requests share connections.
func (s *Engine) upstreamBrokerClient() *http.Client {
	s.upstreamOnce.Do(func() { s.upstreamHTTP = NewUpstreamHTTPClient(s.Upstream) })
	return s.upstreamHTTP
}

// upstreamWebSocketDialer is nil without an upstream, which keeps wsscore's own dialer.
func (s *Engine) upstreamWebSocketDialer() *websocket.Dialer {
	if s.Upstream == "" {
		return nil
	}
	return &websocket.Dialer{NetDialContext: SOCKS5Dialer{Server: s.Upstream}.DialContext}
}
