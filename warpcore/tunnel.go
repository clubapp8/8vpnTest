package main

import (
	"context"
	"net"
	"net/netip"

	"gvisor.dev/gvisor/pkg/buffer"
	"gvisor.dev/gvisor/pkg/tcpip"
	"gvisor.dev/gvisor/pkg/tcpip/adapters/gonet"
	"gvisor.dev/gvisor/pkg/tcpip/header"
	"gvisor.dev/gvisor/pkg/tcpip/link/channel"
	"gvisor.dev/gvisor/pkg/tcpip/network/ipv4"
	"gvisor.dev/gvisor/pkg/tcpip/network/ipv6"
	"gvisor.dev/gvisor/pkg/tcpip/stack"
	"gvisor.dev/gvisor/pkg/tcpip/transport/tcp"
	"gvisor.dev/gvisor/pkg/tcpip/transport/udp"
)

const nicID = 1

// Tunnel is a userspace TCP/IP stack whose "wire" is the MASQUE CONNECT-IP session.
type Tunnel struct {
	st *stack.Stack
	ep *channel.Endpoint
}

func newTunnel(c *Config) (*Tunnel, error) {
	st := stack.New(stack.Options{
		NetworkProtocols:   []stack.NetworkProtocolFactory{ipv4.NewProtocol, ipv6.NewProtocol},
		TransportProtocols: []stack.TransportProtocolFactory{tcp.NewProtocol, udp.NewProtocol},
	})
	ep := channel.New(512, uint32(c.MTU), "")
	if err := st.CreateNIC(nicID, ep); err != nil {
		return nil, tcpipErr(err)
	}
	add := func(s string, proto tcpip.NetworkProtocolNumber) {
		if s == "" {
			return
		}
		p, err := netip.ParsePrefix(s)
		if err != nil {
			a, err2 := netip.ParseAddr(s)
			if err2 != nil {
				return
			}
			p = netip.PrefixFrom(a, a.BitLen())
		}
		st.AddProtocolAddress(nicID, tcpip.ProtocolAddress{
			Protocol:          proto,
			AddressWithPrefix: tcpip.AddressWithPrefix{Address: tcpip.AddrFromSlice(p.Addr().AsSlice()), PrefixLen: p.Bits()},
		}, stack.AddressProperties{})
	}
	add(c.Identity.LocalV4, ipv4.ProtocolNumber)
	add(c.Identity.LocalV6, ipv6.ProtocolNumber)
	st.SetRouteTable([]tcpip.Route{
		{Destination: header.IPv4EmptySubnet, NIC: nicID},
		{Destination: header.IPv6EmptySubnet, NIC: nicID},
	})
	return &Tunnel{st: st, ep: ep}, nil
}

type tcpipError struct{ e tcpip.Error }

func (t tcpipError) Error() string { return t.e.String() }
func tcpipErr(e tcpip.Error) error { return tcpipError{e} }

// pump moves packets between the netstack and the MASQUE session until either side fails.
func (t *Tunnel) pump(ctx context.Context, s *session) error {
	errc := make(chan error, 2)
	go func() { // MASQUE -> stack
		buf := make([]byte, 65535)
		for {
			n, err := s.ip.ReadPacket(buf)
			if err != nil {
				errc <- err
				return
			}
			if n == 0 {
				continue
			}
			proto := ipv4.ProtocolNumber
			if buf[0]>>4 == 6 {
				proto = ipv6.ProtocolNumber
			}
			pkt := stack.NewPacketBuffer(stack.PacketBufferOptions{Payload: buffer.MakeWithData(append([]byte(nil), buf[:n]...))})
			t.ep.InjectInbound(proto, pkt)
			pkt.DecRef()
		}
	}()
	go func() { // stack -> MASQUE
		for {
			pkt := t.ep.ReadContext(ctx)
			if pkt == nil {
				errc <- ctx.Err()
				return
			}
			b := pkt.ToView().AsSlice()
			_, err := s.ip.WritePacket(append([]byte(nil), b...))
			pkt.DecRef()
			if err != nil {
				errc <- err
				return
			}
		}
	}()
	return <-errc
}

func (t *Tunnel) DialContext(ctx context.Context, network, addr string) (net.Conn, error) {
	ap, err := netip.ParseAddrPort(addr)
	if err != nil {
		return nil, err
	}
	proto := ipv4.ProtocolNumber
	if ap.Addr().Is6() {
		proto = ipv6.ProtocolNumber
	}
	fa := tcpip.FullAddress{NIC: nicID, Addr: tcpip.AddrFromSlice(ap.Addr().AsSlice()), Port: ap.Port()}
	if network == "udp" || network == "udp4" || network == "udp6" {
		return gonet.DialUDP(t.st, nil, &fa, proto)
	}
	return gonet.DialContextTCP(ctx, t.st, fa, proto)
}
