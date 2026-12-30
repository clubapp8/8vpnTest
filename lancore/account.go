package main

// Signing in with the user's own Lantern account.
//
// These commands create the backend but never call Start: Start runs the config
// fetcher, which creates an anonymous user when there is none, and that could
// overwrite the account that is being signed in.

import (
	"context"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"path/filepath"
	"strings"
	"time"

	"github.com/getlantern/radiance/account"
	"github.com/getlantern/radiance/backend"
	"github.com/getlantern/radiance/common/settings"
)

// credentials is the line of JSON that "login" reads from stdin, so that the
// password never appears in the process list.
type credentials struct {
	Email    string `json:"email"`
	Password string `json:"password"`
	// RemoveDevice is the ID of a device to unlink first, taken from a
	// "device_limit" event.
	RemoveDevice string `json:"remove_device,omitempty"`
}

type device struct {
	ID   string `json:"id"`
	Name string `json:"name"`
}

func readCredentials(input io.Reader) (credentials, error) {
	var c credentials
	if err := json.NewDecoder(io.LimitReader(input, 4096)).Decode(&c); err != nil {
		// The decoder's message is left out: it can quote the input.
		return credentials{}, errors.New("stdin: expected one JSON object with email and password")
	}
	c.Email = strings.TrimSpace(c.Email)
	if c.Email == "" || c.Password == "" {
		return credentials{}, errors.New("email and password are required")
	}
	return c, nil
}

// accountCommand runs "account", "login" and "logout". It must not run while
// "connect" uses the same data-dir.
func accountCommand(ctx context.Context, name string, args []string, input io.Reader) error {
	fs := flag.NewFlagSet(name, flag.ContinueOnError)
	dir := fs.String("data-dir", "", "directory for Lantern's data and logs")
	id := fs.String("device-id", "", "device ID (empty: create once and keep in data-dir)")
	timeout := fs.Duration("timeout", 90*time.Second, "time limit")
	if err := fs.Parse(args); err != nil {
		return err
	}
	if fs.NArg() > 0 {
		return fmt.Errorf("unexpected argument %q", fs.Arg(0))
	}
	if *dir == "" {
		return errors.New("-data-dir is required")
	}
	var c credentials
	var err error
	if name == "login" {
		if c, err = readCredentials(input); err != nil {
			return err
		}
	}
	dataDir, err := filepath.Abs(*dir)
	if err != nil {
		return err
	}
	ctx, cancel := context.WithTimeout(ctx, *timeout)
	defer cancel()
	b, err := newBackend(ctx, dataDir, *id, "")
	if err != nil {
		return err
	}
	defer b.Close()

	switch name {
	case "login":
		return login(ctx, b, c)
	case "logout":
		return logout(ctx, b)
	}
	// "account": ask the server again, and fall back to the saved state.
	if settings.GetString(settings.EmailKey) != "" {
		if _, err := b.FetchUserData(ctx); err != nil {
			emit("error", map[string]any{"error": err.Error()})
		}
	}
	emitAccount(b)
	return nil
}

func login(ctx context.Context, b *backend.LocalBackend, c credentials) error {
	resp, err := b.Login(ctx, c.Email, c.Password)
	if err != nil {
		return fmt.Errorf("sign in: %w", err)
	}
	// A refused sign-in that lists devices means the account is full.
	if !resp.Success && len(resp.Devices) > 0 && c.RemoveDevice != "" {
		auth := account.DeviceLimitAuthorization{LegacyID: resp.LegacyID, LegacyToken: resp.LegacyToken}
		if _, err := b.RemoveDeviceForLogin(ctx, c.RemoveDevice, auth); err != nil {
			return fmt.Errorf("remove device: %w", err)
		}
		if resp, err = b.Login(ctx, c.Email, c.Password); err != nil {
			return fmt.Errorf("sign in: %w", err)
		}
	}
	if !resp.Success {
		if len(resp.Devices) == 0 {
			return errors.New("sign in was refused")
		}
		devices := make([]device, 0, len(resp.Devices))
		for _, d := range resp.Devices {
			devices = append(devices, device{ID: d.Id, Name: d.Name})
		}
		emit("device_limit", map[string]any{"devices": devices})
		return nil
	}
	// The saved email is what marks the account as signed in.
	if settings.GetString(settings.EmailKey) == "" {
		if err := settings.Set(settings.EmailKey, strings.ToLower(c.Email)); err != nil {
			return fmt.Errorf("save account: %w", err)
		}
	}
	// Refreshes the plan. The sign-in already succeeded, so a failure here is
	// only reported.
	if _, err := b.FetchUserData(ctx); err != nil {
		emit("error", map[string]any{"error": err.Error()})
	}
	emitAccount(b)
	return nil
}

func logout(ctx context.Context, b *backend.LocalBackend) error {
	email := settings.GetString(settings.EmailKey)
	if email != "" {
		// Logout also creates a new anonymous user. If only that step fails,
		// the account is already signed out and "connect" creates the user.
		if _, err := b.Logout(ctx, email); err != nil && settings.GetString(settings.EmailKey) != "" {
			return fmt.Errorf("sign out: %w", err)
		}
	}
	emitAccount(b)
	return nil
}

func emitAccount(b *backend.LocalBackend) {
	var expiration int64
	if data, err := b.UserData(); err == nil && data.LegacyUserData != nil {
		expiration = data.LegacyUserData.Expiration
	}
	emit("account", accountFields(
		settings.GetString(settings.EmailKey),
		settings.GetString(settings.UserLevelKey),
		expiration,
	))
}

// accountFields describes the saved account. Without an email the user is
// anonymous. expiration is in Unix seconds, 0 when unknown.
func accountFields(email, level string, expiration int64) map[string]any {
	fields := map[string]any{"logged_in": email != "", "pro": level == "pro"}
	if email != "" {
		fields["email"] = email
		if expiration > 0 {
			fields["expires_at"] = expiration
		}
	}
	return fields
}
