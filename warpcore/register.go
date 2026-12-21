package main

import (
	"bytes"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/x509"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"time"
)

const apiBase = "https://api.cloudflareclient.com/v0a4471"

func apiDo(method, url, token string, body any) (map[string]any, error) {
	var rd io.Reader
	if body != nil {
		b, _ := json.Marshal(body)
		rd = bytes.NewReader(b)
	}
	req, _ := http.NewRequest(method, url, rd)
	req.Header.Set("User-Agent", "WARP for Android")
	req.Header.Set("CF-Client-Version", "a-6.35-4471")
	req.Header.Set("Content-Type", "application/json; charset=UTF-8")
	req.Header.Set("Accept", "application/json")
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	cl := &http.Client{Timeout: 20 * time.Second}
	resp, err := cl.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	raw, _ := io.ReadAll(resp.Body)
	if resp.StatusCode/100 != 2 {
		return nil, fmt.Errorf("api %s: %d %s", url, resp.StatusCode, string(raw))
	}
	out := map[string]any{}
	return out, json.Unmarshal(raw, &out)
}

// register creates a new WARP device and enrolls an ECDSA key for MASQUE.
func register() (*Config, error) {
	priv, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		return nil, err
	}
	pubDER, _ := x509.MarshalPKIXPublicKey(&priv.PublicKey)
	privDER, _ := x509.MarshalECPrivateKey(priv)

	serial := make([]byte, 8)
	rand.Read(serial)
	placeholder := make([]byte, 32) // legacy WireGuard key slot, required by the API
	rand.Read(placeholder)

	reg, err := apiDo("POST", apiBase+"/reg", "", map[string]any{
		"key":           base64.StdEncoding.EncodeToString(placeholder),
		"install_id":    "",
		"fcm_token":     "",
		"tos":           time.Now().UTC().Format("2006-01-02T15:04:05.000Z"),
		"model":         "PC",
		"serial_number": hex.EncodeToString(serial),
		"os_version":    "",
		"key_type":      "curve25519", // same first step as the WARP app: WireGuard, then switch to MASQUE
		"tunnel_type":   "wireguard",
		"locale":        "en_US",
	})
	if err != nil {
		return nil, err
	}
	id, _ := reg["id"].(string)
	token, _ := reg["token"].(string)

	// Switch the device to a MASQUE (secp256r1) key.
	upd, err := apiDo("PATCH", apiBase+"/reg/"+id, token, map[string]any{
		"key":         base64.StdEncoding.EncodeToString(pubDER),
		"key_type":    "secp256r1",
		"tunnel_type": "masque",
	})
	if err != nil {
		return nil, err
	}
	return parseAccount(id, token, privDER, upd)
}

func parseAccount(id, token string, privDER []byte, m map[string]any) (*Config, error) {
	cfg, _ := m["config"].(map[string]any)
	peers, _ := cfg["peers"].([]any)
	if len(peers) == 0 {
		return nil, fmt.Errorf("no peers in response")
	}
	peer := peers[0].(map[string]any)
	ep, _ := peer["endpoint"].(map[string]any)
	iface, _ := cfg["interface"].(map[string]any)
	addrs, _ := iface["addresses"].(map[string]any)

	pemKey, _ := peer["public_key"].(string)
	c := &Config{Identity: Identity{
		DeviceID:       id,
		Token:          token,
		PrivateKey:     base64.StdEncoding.EncodeToString(privDER),
		EndpointPubPEM: pemKey,
		EndpointV4:     stripPort(str(ep["v4"])),
		EndpointV6:     stripPort(str(ep["v6"])),
		LocalV4:        str(addrs["v4"]),
		LocalV6:        str(addrs["v6"]),
	}}
	return c, nil
}

func str(v any) string { s, _ := v.(string); return s }

func stripPort(s string) string {
	for i := len(s) - 1; i >= 0; i-- {
		if s[i] == ':' {
			if s[0] == '[' {
				return s[1 : i-1]
			}
			// bare IPv6 has multiple colons; IPv4 has exactly one
			for j := 0; j < i; j++ {
				if s[j] == ':' {
					return s
				}
			}
			return s[:i]
		}
	}
	return s
}
