package main

import (
	"encoding/json"
	"os"
	"sync"
	"time"
)

// state is what the core learns while it runs: the server name that worked, the last working
// gateway and the gateways that just failed. It lives in warp-state.json beside the config.
type state struct {
	mu   sync.Mutex
	path string

	SNI      string           `json:"sni"`
	SNIAt    int64            `json:"sni_at"`
	SNIFails int              `json:"sni_fails"`
	Last     string           `json:"last_endpoint"`
	LastAt   int64            `json:"last_at"`
	Bad      map[string]int64 `json:"bad"`
}

const (
	sniMaxAge      = 7 * 24 * time.Hour
	lastMaxAge     = 24 * time.Hour
	badCooldown    = 10 * time.Minute
	sniRetestFails = 2
)

func loadState(path string) *state {
	s := &state{path: path, Bad: map[string]int64{}}
	if b, err := os.ReadFile(path); err == nil {
		_ = json.Unmarshal(b, s)
		if s.Bad == nil {
			s.Bad = map[string]int64{}
		}
	}
	return s
}

func (s *state) saveLocked() {
	b, _ := json.MarshalIndent(s, "", "  ")
	_ = os.WriteFile(s.path, b, 0o600)
}

func (s *state) cachedSNI() string {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.SNI == "" || s.SNIFails >= sniRetestFails || time.Since(time.Unix(s.SNIAt, 0)) > sniMaxAge {
		return ""
	}
	return s.SNI
}

func (s *state) lastEndpoint() string {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.Last == "" || time.Since(time.Unix(s.LastAt, 0)) > lastMaxAge {
		return ""
	}
	return s.Last
}

func (s *state) good(ep, sni string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.Last, s.LastAt = ep, time.Now().Unix()
	if sni != "" {
		if sni != s.SNI {
			s.SNI, s.SNIAt = sni, time.Now().Unix()
		}
		s.SNIFails = 0
	}
	delete(s.Bad, ep)
	s.saveLocked()
}

func (s *state) bad(ep string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.Bad[ep] = time.Now().Add(badCooldown).Unix()
	if s.Last == ep {
		s.Last = ""
	}
	s.saveLocked()
}

func (s *state) sniFailed() {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.SNIFails++
	s.saveLocked()
}

func (s *state) isBad(ep string) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	until, ok := s.Bad[ep]
	if !ok {
		return false
	}
	if time.Now().Unix() >= until {
		delete(s.Bad, ep)
		return false
	}
	return true
}
