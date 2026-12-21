package main

import (
	"context"
	"math/rand"
	"net"
	"net/netip"
	"sync"
	"time"
)

// Where Cloudflare serves MASQUE. The first ones are the gateways the WARP app itself uses.
var masqueSeedsV4 = []string{
	"162.159.198.2", "162.159.198.1", "162.159.197.3", "162.159.197.1", "162.159.196.1",
	"162.159.195.1", "162.159.192.1", "162.159.193.1", "162.159.199.2", "162.159.197.2",
}

var masqueCIDRsV4 = []string{
	"162.159.198.0/24", "162.159.197.0/24", "162.159.196.0/24", "162.159.195.0/24",
	"162.159.192.0/24", "162.159.193.0/24", "162.159.204.0/24", "162.159.199.0/24",
	"188.114.96.0/24", "188.114.97.0/24", "188.114.98.0/24", "188.114.99.0/24",
	"162.159.36.0/24", "162.159.46.0/24",
}

var masqueSeedsV6 = []string{"2606:4700:103::1"}

var masqueCIDRsV6 = []string{
	"2606:4700:103::/48", "2606:4700:102::/48", "2606:4700:d0::/48", "2606:4700:d1::/48",
}

type scanMode struct {
	limit    int // candidates tried
	parallel int
	want     int // successes that end the sweep
}

func scanModeOf(name string) scanMode {
	switch name {
	case "turbo":
		return scanMode{limit: 12, parallel: 4, want: 1}
	case "thorough":
		return scanMode{limit: 400, parallel: 12, want: 6}
	default: // balanced
		return scanMode{limit: 60, parallel: 8, want: 3}
	}
}

// candidates lists gateways to try, best first. A hand-given endpoint, or scan "off", is the whole list.
func candidates(c *Config, st *state) []string {
	if c.Endpoint != "" {
		return []string{c.Endpoint}
	}
	var out []string
	seen := map[string]bool{}
	add := func(ip string) {
		if ip == "" {
			return
		}
		ep := net.JoinHostPort(ip, "443")
		if !seen[ep] {
			seen[ep] = true
			out = append(out, ep)
		}
	}
	want4 := c.IP != "6"
	want6 := c.IP == "6" || c.IP == "dual"
	if want4 {
		add(c.Identity.EndpointV4)
	}
	if want6 {
		add(c.Identity.EndpointV6)
	}
	if c.Scan == "off" {
		return out
	}
	if want4 {
		for _, s := range masqueSeedsV4 {
			add(s)
		}
	}
	if want6 {
		for _, s := range masqueSeedsV6 {
			add(s)
		}
	}
	m := scanModeOf(c.Scan)
	var rest []string
	if want4 {
		rest = append(rest, spread(masqueCIDRsV4, 12)...)
	}
	if want6 {
		rest = append(rest, spread(masqueCIDRsV6, 6)...)
	}
	rand.Shuffle(len(rest), func(i, j int) { rest[i], rest[j] = rest[j], rest[i] })
	for _, ip := range rest {
		add(ip)
	}
	var live []string
	for _, ep := range out {
		if !st.isBad(ep) {
			live = append(live, ep)
		}
	}
	if len(live) > m.limit {
		live = live[:m.limit]
	}
	return live
}

// spread picks n host addresses out of each prefix: the low ones first (gateways sit at .1 to .3), then random.
func spread(cidrs []string, n int) []string {
	var out []string
	for _, cs := range cidrs {
		p, err := netip.ParsePrefix(cs)
		if err != nil {
			continue
		}
		a := p.Addr()
		for i := 0; i < n; i++ {
			if i < 3 {
				a = a.Next()
				out = append(out, a.String())
				continue
			}
			b := p.Addr().AsSlice()
			b[len(b)-1] = byte(1 + rand.Intn(254))
			if ip, ok := netip.AddrFromSlice(b); ok {
				out = append(out, ip.String())
			}
		}
	}
	return out
}

type probeResult struct {
	s   *session
	err error
}

// sweep opens a session to the candidates in parallel and returns the ones that answered, fastest first.
// Each is only a handshake: the data check comes after, on the one that is chosen.
func (a *app) sweep(ctx context.Context, eps []string, sni string, ech []byte, m scanMode) []*session {
	if len(eps) == 0 {
		return nil
	}
	timeout := 5 * time.Second
	if a.patient.Load() {
		timeout = 10 * time.Second
	}
	ctx2, cancel := context.WithCancel(ctx)
	defer cancel()
	// sessions must outlive this function: they carry their own context from ctx, not ctx2.
	var (
		mu   sync.Mutex
		wg   sync.WaitGroup
		got  []*session
		next int
	)
	worker := func() {
		defer wg.Done()
		for {
			mu.Lock()
			if next >= len(eps) || len(got) >= m.want || ctx2.Err() != nil {
				mu.Unlock()
				return
			}
			ep := eps[next]
			next++
			mu.Unlock()
			s, err := dialMasque(ctx, a.cfg, dialOpts{ep: ep, sni: sni, ech: ech, timeout: timeout})
			if err != nil {
				a.noteRefusal(err)
				continue
			}
			mu.Lock()
			got = append(got, s)
			done := len(got) >= m.want
			mu.Unlock()
			if done {
				cancel()
			}
		}
	}
	par := m.parallel
	if par > len(eps) {
		par = len(eps)
	}
	for i := 0; i < par; i++ {
		wg.Add(1)
		go worker()
	}
	wg.Wait()
	// fastest first
	for i := 1; i < len(got); i++ {
		for j := i; j > 0 && got[j].rtt < got[j-1].rtt; j-- {
			got[j], got[j-1] = got[j-1], got[j]
		}
	}
	return got
}
