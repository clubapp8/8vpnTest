package main

import (
	"encoding/json"
	"os"
	"strconv"
	"strings"
)

// Identity is everything needed to reconnect to Cloudflare WARP over MASQUE.
type Identity struct {
	DeviceID       string `json:"device_id"`
	Token          string `json:"token"`
	PrivateKey     string `json:"private_key"`     // base64 of SEC1/DER ECDSA P-256 key
	EndpointPubPEM string `json:"endpoint_pubkey"` // PEM, used to pin the server
	EndpointV4     string `json:"endpoint_v4"`
	EndpointV6     string `json:"endpoint_v6"`
	LocalV4        string `json:"local_v4"`
	LocalV6        string `json:"local_v6"`
}

type Config struct {
	Identity Identity `json:"identity"`

	// Server name of the TLS ClientHello.
	//   "auto" (default): the core tests a list once, keeps the best name and remembers it
	//   "base": consumer-masque.cloudflareclient.com (what the WARP app sends)
	//   "a.com": that name only        "a.com,b.com": auto, but over this list
	SNI string `json:"sni"`
	// Optional gateway override host:port. Naming one skips the scan.
	Endpoint string `json:"endpoint"`
	// "h2" (TCP), "h3" (QUIC) or "auto" (h3 for a few seconds, then h2). Default auto.
	HTTP string `json:"http"`
	MTU  int    `json:"mtu"` // default 1280
	DNS  string `json:"dns"` // resolver(s) used inside the tunnel, comma separated, default 1.1.1.1

	// TLS fingerprint of the HTTP/2 carrier: chrome (default), chrome-120, firefox, safari,
	// ios, edge, go. HTTP/3 always uses Go's own TLS.
	Fingerprint string `json:"fingerprint"`

	// Encrypted ClientHello. Needs the Go TLS stack, so the fingerprint is ignored while it is on.
	ECH       bool   `json:"ech"`
	ECHDNS    string `json:"ech_dns"`    // udp://1.1.1.1, tcp://8.8.8.8, https://1.1.1.1/dns-query
	ECHDomain string `json:"ech_domain"` // domain whose HTTPS record carries the ECHConfigList

	// ClientHello fragmentation on HTTP/2.
	Fragment      bool   `json:"fragment"`
	FragmentSize  string `json:"fragment_size"`  // bytes per piece, "100-200"
	FragmentDelay string `json:"fragment_delay"` // ms between pieces, "10-20"

	// "off" (use the endpoint Cloudflare gave), "turbo", "balanced" (default) or "thorough".
	Scan string `json:"scan"`
	// "4" (default), "6" or "dual".
	IP string `json:"ip"`
	// What goes out before the QUIC handshake: "off" (default), "stun", "noise" or "quic-v2".
	Opener string `json:"opener"`
	// Do not try the last working gateway first.
	NoQuickReconnect bool `json:"no_quick_reconnect"`
}

func (c *Config) defaults() {
	if c.SNI == "" {
		c.SNI = "auto"
	}
	if c.HTTP == "" {
		c.HTTP = "auto"
	}
	if c.MTU == 0 {
		c.MTU = 1280
	}
	if c.DNS == "" {
		c.DNS = "1.1.1.1"
	}
	if c.Fingerprint == "" {
		c.Fingerprint = "chrome"
	}
	if c.ECHDNS == "" {
		c.ECHDNS = "udp://1.1.1.1"
	}
	if c.ECHDomain == "" {
		c.ECHDomain = "cloudflare-ech.com"
	}
	if c.FragmentSize == "" {
		c.FragmentSize = "100-200"
	}
	if c.FragmentDelay == "" {
		c.FragmentDelay = "10-20"
	}
	if c.Scan == "" {
		c.Scan = "balanced"
	}
	if c.IP == "" {
		c.IP = "4"
	}
	if c.Opener == "" {
		c.Opener = "off"
	}
}

func loadConfig(path string) (*Config, error) {
	b, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	c := &Config{}
	if err := json.Unmarshal(b, c); err != nil {
		return nil, err
	}
	c.defaults()
	return c, nil
}

func saveConfig(path string, c *Config) error {
	b, _ := json.MarshalIndent(c, "", "  ")
	return os.WriteFile(path, b, 0o600)
}

// parseRange reads "100-200" or "150" inside [lo, hi].
func parseRange(s string, lo, hi int) (int, int, bool) {
	parts := strings.Split(strings.TrimSpace(s), "-")
	if len(parts) < 1 || len(parts) > 2 {
		return 0, 0, false
	}
	var v [2]int
	for i, p := range parts {
		n, err := strconv.Atoi(strings.TrimSpace(p))
		if err != nil || n < lo || n > hi {
			return 0, 0, false
		}
		v[i] = n
	}
	if len(parts) == 1 {
		v[1] = v[0]
	}
	if v[0] > v[1] {
		v[0], v[1] = v[1], v[0]
	}
	return v[0], v[1], true
}

// dnsServers turns "1.1.1.1, 8.8.8.8:53, [2606:4700:4700::1111]" into host:port strings.
func dnsServers(s string) []string {
	var out []string
	for _, p := range strings.FieldsFunc(s, func(r rune) bool { return r == ',' || r == ';' || r == ' ' || r == '\n' }) {
		p = strings.TrimSpace(p)
		if p == "" {
			continue
		}
		if _, _, err := netSplit(p); err != nil {
			p = netJoin(strings.Trim(p, "[]"), "53")
		}
		out = append(out, p)
	}
	if len(out) == 0 {
		out = []string{"1.1.1.1:53"}
	}
	return out
}
