package main

import (
	"math/rand"
	"net"
	"sync"
	"time"
)

// fragConn cuts the first write (the TLS ClientHello) into small pieces with short pauses,
// so a filter that looks for the server name in one packet does not find it.
type fragConn struct {
	net.Conn
	minSize, maxSize   int
	minDelay, maxDelay int
	mu                 sync.Mutex
	done               bool
}

func newFragConn(c net.Conn, cfg *Config) net.Conn {
	f := &fragConn{Conn: c, minSize: 100, maxSize: 200, minDelay: 10, maxDelay: 20}
	if a, b, ok := parseRange(cfg.FragmentSize, 1, 4096); ok {
		f.minSize, f.maxSize = a, b
	}
	if a, b, ok := parseRange(cfg.FragmentDelay, 0, 1000); ok {
		f.minDelay, f.maxDelay = a, b
	}
	return f
}

func between(lo, hi int) int {
	if hi <= lo {
		return lo
	}
	return lo + rand.Intn(hi-lo+1)
}

func (f *fragConn) Write(p []byte) (int, error) {
	f.mu.Lock()
	first := !f.done
	f.done = true
	f.mu.Unlock()
	if !first {
		return f.Conn.Write(p)
	}
	sent := 0
	for sent < len(p) {
		n := between(f.minSize, f.maxSize)
		if n > len(p)-sent {
			n = len(p) - sent
		}
		w, err := f.Conn.Write(p[sent : sent+n])
		sent += w
		if err != nil {
			return sent, err
		}
		if sent < len(p) {
			time.Sleep(time.Duration(between(f.minDelay, f.maxDelay)) * time.Millisecond)
		}
	}
	return sent, nil
}
