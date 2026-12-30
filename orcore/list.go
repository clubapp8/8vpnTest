package main

import (
	"context"
	"encoding/json"
	"flag"
	"io"
	"sort"
	"time"

	"github.com/openrung/openrung/brokerapi"
	"github.com/openrung/openrung/connectcore"
	"github.com/openrung/openrung/connectcore/client"
	"github.com/openrung/openrung/connectcore/discovery"
)

// The largest page the engine asks the broker for (connectcore.DirectoryRelayLimit).
const relayLimit = 50

type relayInfo struct {
	ID          string `json:"id"`
	Label       string `json:"label"`
	Country     string `json:"country"`
	CountryCode string `json:"country_code"`
	City        string `json:"city"`
	Class       string `json:"class"`
	// Host and Port let the app keep the relay's address outside the tunnel.
	Host  string `json:"host"`
	Port  int    `json:"port"`
	Punch bool   `json:"punch"`
}

type listOutput struct {
	Broker     string      `json:"broker"`
	ServerTime time.Time   `json:"server_time"`
	Relays     []relayInfo `json:"relays"`
}

// summarize keeps the relays a client can connect to, ordered by country, city and label.
func summarize(broker string, resp brokerapi.RelayListResponse) listOutput {
	now := resp.ServerTime
	if now.IsZero() {
		now = time.Now()
	}
	out := listOutput{Broker: broker, ServerTime: now, Relays: []relayInfo{}}
	for _, r := range resp.Relays {
		if !client.IsUsableRelay(r, now) {
			continue
		}
		out.Relays = append(out.Relays, relayInfo{
			ID: r.ID, Label: r.Label,
			Country: r.Country, CountryCode: r.CountryCode, City: r.City,
			Class: r.NodeClass, Host: r.PublicHost, Port: r.PublicPort, Punch: r.PunchCapable,
		})
	}
	sort.SliceStable(out.Relays, func(i, j int) bool {
		a, b := out.Relays[i], out.Relays[j]
		if a.Country != b.Country {
			return a.Country < b.Country
		}
		if a.City != b.City {
			return a.City < b.City
		}
		return a.Label < b.Label
	})
	return out
}

func runList(ctx context.Context, args []string, stdout io.Writer) error {
	fs := flag.NewFlagSet("list", flag.ContinueOnError)
	broker := fs.String("broker", "", "custom broker URL (empty: built-in fronts)")
	dataDir := fs.String("data-dir", "", "writable folder for the extra root certificates")
	timeout := fs.Duration("timeout", 45*time.Second, "give up after this long")
	upstream := fs.String("upstream", "", "SOCKS5 server on loopback to connect through, as 127.0.0.1:PORT")
	if err := fs.Parse(args); err != nil {
		return err
	}
	if err := checkUpstream(*upstream); err != nil {
		return err
	}
	useAndroidRoots(*dataDir)

	ctx, cancel := context.WithTimeout(ctx, *timeout)
	defer cancel()
	options := discovery.Options{
		Limit:    relayLimit,
		Platform: brokerapi.PlatformAndroid,
	}
	if *upstream != "" {
		options.HTTPClient = connectcore.NewUpstreamHTTPClient(*upstream)
	}
	fetch, err := discovery.FirstReachable(ctx, brokerapi.BrokerCandidates(*broker), options)
	if err != nil {
		return err
	}
	return json.NewEncoder(stdout).Encode(summarize(fetch.BrokerURL, fetch.Response))
}
