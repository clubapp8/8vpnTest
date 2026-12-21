package main

import (
	"context"
	"errors"
	"fmt"
	"log"
	"net"
	"sync"
	"sync/atomic"
	"time"
)

// dialer opens connections through the tunnel.
type dialer interface {
	DialContext(ctx context.Context, network, addr string) (net.Conn, error)
}

type app struct {
	cfg      *Config
	cfgPath  string
	st       *state
	tun      *Tunnel
	dial     dialer // what the proxies dial through: the tunnel (a plain dialer in tests)
	dns      []string
	res      *net.Resolver
	patient  atomic.Bool
	mu       sync.Mutex
	rejected bool      // the last refusal was 401/403
	reregAt  time.Time // last re-registration
}

func (a *app) noteRefusal(err error) {
	var rf refusedError
	if errors.As(err, &rf) && rf.identityRejected() {
		a.mu.Lock()
		a.rejected = true
		a.mu.Unlock()
	}
}

func (a *app) takeRejected() bool {
	a.mu.Lock()
	defer a.mu.Unlock()
	r := a.rejected
	a.rejected = false
	return r
}

// reregister asks Cloudflare for a new device when the old identity is no longer accepted.
// At most once in ten minutes, because registration is rate limited.
func (a *app) reregister() error {
	a.mu.Lock()
	defer a.mu.Unlock()
	if time.Since(a.reregAt) < 10*time.Minute {
		return errors.New("identity rejected; a new registration was tried a moment ago")
	}
	a.reregAt = time.Now()
	log.Printf("the identity is not accepted any more, registering a new device")
	nc, err := register()
	if err != nil {
		return err
	}
	a.cfg.Identity = nc.Identity
	return saveConfig(a.cfgPath, a.cfg)
}

// ech returns the ECHConfigList to offer, or nil when ECH is off or cannot be fetched.
func (a *app) ech(ctx context.Context) []byte {
	if !a.cfg.ECH {
		return nil
	}
	l, err := fetchECH(ctx, a.cfg.ECHDNS, a.cfg.ECHDomain)
	if err != nil {
		log.Printf("ECH off, the server name goes out in cleartext: %v", err)
		return nil
	}
	log.Printf("offering an ECHConfigList of %d bytes", len(l))
	return l
}

// connect finds a gateway that completes the handshake, and the server name it accepts.
func (a *app) connect(ctx context.Context) (*session, error) {
	cfg := a.cfg
	ech := a.ech(ctx)
	names, auto := sniPlan(cfg, a.st.cachedSNI())
	m := scanModeOf(cfg.Scan)
	timeout := 8 * time.Second
	if a.patient.Load() {
		timeout = 15 * time.Second
	}

	// 1. quick reconnect: the gateway and name that worked last time.
	if last := a.st.lastEndpoint(); last != "" && !cfg.NoQuickReconnect && cfg.Endpoint == "" && cfg.Scan != "off" {
		s, err := dialMasque(ctx, cfg, dialOpts{ep: last, sni: names[0], ech: ech, timeout: timeout})
		if err == nil {
			log.Printf("reconnected to the last gateway %s", last)
			return s, nil
		}
		a.noteRefusal(err)
		log.Printf("the last gateway %s did not answer: %v", last, err)
	}

	eps := candidates(cfg, a.st)
	if len(eps) == 0 {
		return nil, errors.New("no gateway to try")
	}
	pinned := cfg.Endpoint != "" || cfg.Scan == "off"

	var lastErr error
	for i, sni := range names {
		if ctx.Err() != nil {
			return nil, ctx.Err()
		}
		var s *session
		if pinned {
			for _, ep := range eps {
				var err error
				s, err = dialMasque(ctx, cfg, dialOpts{ep: ep, sni: sni, ech: ech, timeout: timeout})
				if err == nil {
					break
				}
				a.noteRefusal(err)
				lastErr = err
			}
		} else {
			got := a.sweep(ctx, eps, sni, ech, m)
			if len(got) > 0 {
				s = got[0]
				for _, o := range got[1:] {
					o.Close()
				}
			}
		}
		if s == nil && pinned && isDialFailure(lastErr) {
			// the gateway itself is unreachable: another server name cannot help
			return nil, lastErr
		}
		if s == nil {
			if auto && i+1 < len(names) {
				log.Printf("no gateway answered with the server name %s, trying %s", sni, names[i+1])
			}
			continue
		}
		if i > 0 || (a.st.cachedSNI() != "" && a.st.cachedSNI() != sni) {
			log.Printf("reached gateways only with the server name (%s)", sni)
		}
		log.Printf("selected MASQUE gateway %s", s.ep)
		return s, nil
	}
	if lastErr == nil {
		lastErr = errors.New("no gateway answered")
	}
	if auto {
		a.st.sniFailed()
	}
	return nil, lastErr
}

// isDialFailure is a TCP connect that was refused or had no route, before any TLS was sent.
func isDialFailure(err error) bool {
	var oe *net.OpError
	return errors.As(err, &oe) && oe.Op == "dial" && !oe.Timeout()
}

// watch blocks until the tunnel breaks: the pump fails, or the health check fails three times.
func (a *app) watch(ctx context.Context, pumpErr <-chan error) error {
	t := time.NewTicker(20 * time.Second)
	defer t.Stop()
	fails := 0
	for {
		select {
		case err := <-pumpErr:
			return err
		case <-ctx.Done():
			return ctx.Err()
		case <-t.C:
			if err := dnsProbe(ctx, a.dial, a.dns[0], 5*time.Second); err != nil {
				fails++
				log.Printf("health check failed (%d/3): %v", fails, err)
				if fails >= 3 {
					return fmt.Errorf("tunnel stopped answering: %w", err)
				}
				continue
			}
			fails = 0
		}
	}
}

// run keeps one tunnel up until ctx ends.
func (a *app) run(ctx context.Context, ready func()) {
	backoff := time.Second
	for ctx.Err() == nil {
		s, err := a.connect(ctx)
		if err != nil {
			a.patient.Store(true)
			if a.takeRejected() {
				if e := a.reregister(); e != nil {
					log.Printf("%v", e)
				}
			}
			log.Printf("connect failed: %v (retry in %s)", err, backoff)
			select {
			case <-time.After(backoff):
			case <-ctx.Done():
			}
			if backoff < 30*time.Second {
				backoff *= 2
			}
			continue
		}
		pctx, pcancel := context.WithCancel(ctx)
		pumpErr := make(chan error, 1)
		go func() { pumpErr <- a.tun.pump(pctx, s) }()
		if err := a.validate(pctx); err != nil {
			log.Printf("gateway %s answered the handshake but passes no traffic: %v", s.ep, err)
			a.st.bad(s.ep)
			a.patient.Store(true)
			pcancel()
			s.Close()
			continue
		}
		backoff = time.Second
		a.st.good(s.ep, s.sni)
		log.Printf("MASQUE up through %s (server name %s, rtt %s)", s.ep, s.sni, s.rtt.Round(time.Millisecond))
		ready()
		started := time.Now()
		err = a.watch(pctx, pumpErr)
		pcancel()
		s.Close()
		log.Printf("tunnel down: %v", err)
		if time.Since(started) > 5*time.Minute {
			a.patient.Store(false) // a long healthy session: back to the fast timeouts
		} else {
			a.patient.Store(true)
			a.st.bad(s.ep)
		}
		select {
		case <-time.After(500 * time.Millisecond):
		case <-ctx.Done():
		}
	}
}
