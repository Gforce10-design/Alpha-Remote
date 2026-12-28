//go:build integration

package main

import (
	"context"
	"net/http/httptest"
	"testing"
	"time"

	"tailscale.com/ipn/store/mem"
	"tailscale.com/tailcfg"
	"tailscale.com/tsnet"
	"tailscale.com/tstest/integration/testcontrol"
)

// Exercise the actual tsnet local API with a separate VPN, an embedded app
// registration and a third device. The only control server is local to the test.
func TestDirectoryPrivateNodes(t *testing.T) {
	t.Setenv("TS_NO_LOGS_NO_SUPPORT", "true")
	t.Setenv("TS_LOGS_DIR", t.TempDir())
	ctx, cancel := context.WithTimeout(context.Background(), 40*time.Second)
	defer cancel()
	ctrl := &testcontrol.Server{DERPMap: mobileTestRelay(t), DNSConfig: &tailcfg.DNSConfig{Proxied: true},
		MagicDNSDomain: "home.ts.net", AllOnline: true, AllNodesSameUser: true, Logf: discard}
	ctrl.HTTPTestServer = httptest.NewServer(ctrl)
	defer ctrl.HTTPTestServer.Close()
	add := func(name string) *tsnet.Server {
		s := &tsnet.Server{Dir: t.TempDir(), Hostname: name, ControlURL: ctrl.HTTPTestServer.URL, Store: new(mem.Store),
			Ephemeral: true, Logf: discard, UserLogf: discard}
		if _, err := s.Up(ctx); err != nil {
			t.Fatalf("test node %s did not start", name)
		}
		return s
	}
	vpn := add("handset")
	defer vpn.Close()
	target := add("studio")
	defer target.Close()
	app := add("alpha-android")
	ip, _ := vpn.TailscaleIPs()
	lifecycle.Lock()
	if device != nil {
		lifecycle.Unlock()
		app.Close()
		t.Fatal("non-test instance running")
	}
	device = &instance{net: app, ctx: ctx, cancel: cancel, platform: "android", directoryOnly: true, phase: "starting"}
	lifecycle.Unlock()
	defer func() { lifecycle.Lock(); stopNode(); lifecycle.Unlock() }()
	for {
		s := readDirectory(app.Dir, "android", ip.String(), false)
		if s.State == "linked" && len(s.Devices) == 1 {
			if s.Local != "handset" || s.Devices[0].Name != "studio" || s.Devices[0].DNS != "studio.home.ts.net" {
				t.Fatal("wrong registration, viewer, or host")
			}
			if currentInstance() != nil || sharedHost() != nil || device.certificate != nil {
				t.Fatal("opening list started sharing")
			}
			return
		}
		select {
		case <-ctx.Done():
			t.Fatal("directory never reached linked state", s.State, len(s.Devices))
		case <-time.After(250 * time.Millisecond):
		}
	}
}
