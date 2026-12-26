//go:build integration

package main

import (
	"crypto/sha256"
	"crypto/tls"
	"fmt"
	"net"
	"net/http"
	"net/http/httptest"
	"testing"

	"tailscale.com/derp/derpserver"
	"tailscale.com/net/stun/stuntest"
	"tailscale.com/tailcfg"
	"tailscale.com/types/key"
	"tailscale.com/types/logger"
	"tailscale.com/types/nettype"
)

// Use only the relay components here. The larger desktop integration harness
// also imports features which do not build on Android and iOS.
func mobileTestRelay(t testing.TB) *tailcfg.DERPMap {
	t.Helper()
	relay := derpserver.New(key.NewNode(), discard)
	web := httptest.NewUnstartedServer(derpserver.Handler(relay))
	web.Config.ErrorLog = logger.StdLogger(discard)
	web.Config.TLSNextProto = make(map[string]func(*http.Server, *tls.Conn, http.Handler))
	web.StartTLS()
	addr := web.Listener.Addr().(*net.TCPAddr)
	if !addr.IP.IsLoopback() {
		t.Fatal("test relay must stay on loopback")
	}
	stun, closeSTUN := stuntest.ServeWithPacketListener(t, nettype.Std{})
	t.Cleanup(func() { web.CloseClientConnections(); web.Close(); relay.Close(); closeSTUN() })
	const ip = "127.0.0.1"
	node := &tailcfg.DERPNode{Name: "test1", RegionID: 1, HostName: ip, IPv4: ip, IPv6: "none",
		STUNTestIP: ip, STUNPort: stun.Port, DERPPort: addr.Port,
		CertName: fmt.Sprintf("sha256-raw:%x", sha256.Sum256(web.Certificate().Raw))}
	return &tailcfg.DERPMap{Regions: map[tailcfg.DERPRegionID]*tailcfg.DERPRegion{1: {RegionID: 1, RegionCode: "test", Nodes: []*tailcfg.DERPNode{node}}}}
}
