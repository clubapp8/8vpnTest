package main

import (
	"encoding/json"
	"os"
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
	SNI      string   `json:"sni"`      // default consumer-masque.cloudflareclient.com
	Endpoint string   `json:"endpoint"` // optional override host:port (e.g. a scanned IP)
	HTTP     string   `json:"http"`     // "h2", "h3" or "auto" (h3 first, then h2). Default auto
	MTU      int      `json:"mtu"`      // default 1280
	DNS      string   `json:"dns"`      // resolver used inside the tunnel, default 1.1.1.1:53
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
	if c.SNI == "" {
		c.SNI = "consumer-masque.cloudflareclient.com"
	}
	if c.HTTP == "" {
		c.HTTP = "auto"
	}
	if c.MTU == 0 {
		c.MTU = 1280
	}
	if c.DNS == "" {
		c.DNS = "1.1.1.1:53"
	}
	return c, nil
}

func saveConfig(path string, c *Config) error {
	b, _ := json.MarshalIndent(c, "", "  ")
	return os.WriteFile(path, b, 0o600)
}
