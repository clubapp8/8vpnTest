package main

// Locations, server selection and the remaining data allowance.

import (
	"bufio"
	"context"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"path/filepath"
	"slices"
	"strconv"
	"strings"
	"time"

	"github.com/getlantern/radiance/account"
	"github.com/getlantern/radiance/backend"
)

// location is one selectable server. Tag is what "-server" and "select" take.
type location struct {
	Tag         string `json:"tag"`
	Protocol    string `json:"protocol"`
	Country     string `json:"country,omitempty"`
	CountryCode string `json:"country_code,omitempty"`
	City        string `json:"city,omitempty"`
}

func locationList(b *backend.LocalBackend) []location {
	all := b.AllServers()
	list := make([]location, 0, len(all))
	for _, s := range all {
		list = append(list, location{
			Tag:         s.Tag,
			Protocol:    s.Type,
			Country:     s.Location.Country,
			CountryCode: s.Location.CountryCode,
			City:        s.Location.City,
		})
	}
	// The manager keeps servers in a map, so the order must be made stable here.
	slices.SortFunc(list, func(a, b location) int {
		return strings.Compare(a.Country+"\x00"+a.City+"\x00"+a.Tag, b.Country+"\x00"+b.City+"\x00"+b.Tag)
	})
	return list
}

// emitDataCap reports the allowance. The byte counts are left out when the server
// sends none or sends something that is not a whole number.
func emitDataCap(info *account.DataCapInfo) {
	if info == nil {
		return
	}
	fields := map[string]any{"enabled": info.Enabled, "exhausted": info.Exhausted}
	if usage := info.Usage; usage != nil {
		allotted, errAllotted := strconv.ParseInt(usage.BytesAllotted, 10, 64)
		used, errUsed := strconv.ParseInt(usage.BytesUsed, 10, 64)
		if errAllotted == nil && errUsed == nil {
			fields["bytes_allotted"] = allotted
			fields["bytes_used"] = used
			fields["bytes_left"] = max(allotted-used, 0)
		}
		if usage.AllotmentEndTime != "" {
			fields["reset_at"] = usage.AllotmentEndTime
		}
	}
	emit("datacap", fields)
}

// command is one line of JSON that the app writes to stdin of "connect".
type command struct {
	Cmd string `json:"cmd"`           // "select" or "locations"
	Tag string `json:"tag,omitempty"` // empty or "auto": automatic
}

// readCommands passes on the commands from input until it ends or ctx is done.
// A line that is not JSON is passed on as an empty command, to be reported.
func readCommands(ctx context.Context, input io.Reader) <-chan command {
	commands := make(chan command)
	go func() {
		scanner := bufio.NewScanner(input)
		for scanner.Scan() {
			var c command
			if json.Unmarshal(scanner.Bytes(), &c) != nil {
				c = command{}
			}
			select {
			case commands <- c:
			case <-ctx.Done():
				return
			}
		}
	}()
	return commands
}

// query runs "locations" and "quota": it starts the backend without connecting,
// prints one event and stops. It must not run while "connect" uses the same
// data-dir.
func query(ctx context.Context, name string, args []string) error {
	fs := flag.NewFlagSet(name, flag.ContinueOnError)
	dir := fs.String("data-dir", "", "directory for Lantern's data and logs")
	id := fs.String("device-id", "", "device ID (empty: create once and keep in data-dir)")
	timeout := fs.Duration("timeout", 60*time.Second, "time limit")
	if err := fs.Parse(args); err != nil {
		return err
	}
	if fs.NArg() > 0 {
		return fmt.Errorf("unexpected argument %q", fs.Arg(0))
	}
	if *dir == "" {
		return errors.New("-data-dir is required")
	}
	dataDir, err := filepath.Abs(*dir)
	if err != nil {
		return err
	}
	ctx, cancel := context.WithTimeout(ctx, *timeout)
	defer cancel()
	b, err := startBackend(ctx, dataDir, *id, "")
	if err != nil {
		return err
	}
	defer b.Close()

	if name == "quota" {
		info, err := b.DataCapInfo(ctx)
		if err != nil {
			return fmt.Errorf("data cap: %w", err)
		}
		emitDataCap(info)
		return nil
	}

	// The list is loaded from disk or arrives with the first config.
	ticker := time.NewTicker(500 * time.Millisecond)
	defer ticker.Stop()
	for {
		if list := locationList(b); len(list) > 0 {
			emit("locations", map[string]any{"servers": list})
			return nil
		}
		select {
		case <-ctx.Done():
			return fmt.Errorf("no server list: %w", ctx.Err())
		case <-ticker.C:
		}
	}
}
