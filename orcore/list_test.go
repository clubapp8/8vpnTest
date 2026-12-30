package main

import (
	"context"
	"io"
	"testing"
	"time"

	"github.com/openrung/openrung/brokerapi"
)

func relayAt(id, country string, expires time.Time) brokerapi.RelayDescriptor {
	return brokerapi.RelayDescriptor{
		ID: id, PublicHost: "192.0.2.1", PublicPort: 443,
		RelayGeoLocation: brokerapi.RelayGeoLocation{Country: country},
		Protocol:         brokerapi.ProtocolVLESSRealityVision,
		Flow:             brokerapi.FlowVision,
		ExitMode:         brokerapi.ExitModeDirect,
		ClientID:         "c", RealityPublicKey: "k", ShortID: "s", ServerName: "example.com",
		ExpiresAt: expires,
	}
}

func TestSummarizeFiltersAndSorts(t *testing.T) {
	now := time.Now()
	broken := relayAt("broken", "Austria", now.Add(time.Hour))
	broken.ClientID = ""
	out := summarize("b", brokerapi.RelayListResponse{ServerTime: now, Relays: []brokerapi.RelayDescriptor{
		relayAt("nl", "Netherlands", now.Add(time.Hour)),
		relayAt("old", "France", now.Add(-time.Hour)),
		broken,
		relayAt("de", "Germany", now.Add(time.Hour)),
	}})
	if len(out.Relays) != 2 || out.Relays[0].ID != "de" || out.Relays[1].ID != "nl" {
		t.Fatalf("relays = %+v", out.Relays)
	}
}

func TestUnknownCommand(t *testing.T) {
	if run(context.Background(), []string{"nope"}, io.Discard) == nil {
		t.Fatal("want an error")
	}
}
