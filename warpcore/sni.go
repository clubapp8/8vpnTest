package main

import (
	"regexp"
	"strings"
)

// The names auto mode tries, best first. The pinned server key (not the name) is what is
// trusted, so any name the network lets through will do.
var sniCandidates = []string{
	sniBase,
	"consumer-masque.cloudflareclient.com",
	"www.cloudflare.com",
	"chatgpt.com",
	"cloudflare.com",
	"spotify.com",
	"cloudflareaccess.com",
}

// sniBase is the base server name, the same one ZedSecure sends by default.
const sniBase = "www.chess.com"

var domainRe = regexp.MustCompile(`^([A-Za-z0-9_]([A-Za-z0-9_-]{0,61}[A-Za-z0-9_])?)(\.[A-Za-z0-9_]([A-Za-z0-9_-]{0,61}[A-Za-z0-9_])?)*\.?$`)

func validDomain(s string) bool {
	s = strings.TrimSuffix(s, ".")
	return s != "" && len(s) <= 253 && domainRe.MatchString(s)
}

// sniPlan says which names to try, in order, and whether the choice is remembered.
func sniPlan(c *Config, cached string) (names []string, auto bool) {
	v := strings.TrimSpace(c.SNI)
	switch strings.ToLower(v) {
	case "", "auto":
		names = append(names, sniCandidates...)
		auto = true
	case "base":
		return []string{sniBase}, false
	default:
		for _, p := range strings.Split(v, ",") {
			p = strings.TrimSpace(p)
			if p != "" && !strings.EqualFold(p, "auto") && validDomain(p) {
				names = append(names, p)
			}
		}
		if len(names) == 0 {
			return []string{sniBase}, false
		}
		if len(names) == 1 {
			return names, false
		}
		auto = true
	}
	if auto && cached != "" {
		out := []string{cached}
		for _, n := range names {
			if n != cached {
				out = append(out, n)
			}
		}
		names = out
	}
	return names, auto
}
