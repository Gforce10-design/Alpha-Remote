package main

import (
	"encoding/json"
	"net/netip"
	"strings"
	"testing"

	"tailscale.com/ipn/ipnstate"
	"tailscale.com/types/key"
	"tailscale.com/types/views"
)

func directoryFixture() *ipnstate.Status {
	s := &ipnstate.Status{BackendState: "Running", Self: &ipnstate.PeerStatus{ID: "self", Online: true, UserID: 42, DNSName: "alpha.table.test.ts.net."}, Peer: map[key.NodePublic]*ipnstate.PeerStatus{}}
	tags := views.SliceOf([]string{"tag:infra"})
	for _, n := range []*ipnstate.PeerStatus{
		{ID: "vpn", HostName: "My phone", UserID: 42, Online: true, OS: "android", TailscaleIPs: []netip.Addr{netip.MustParseAddr("100.64.1.1")}},
		{ID: "mac", HostName: "Office", UserID: 42, Online: true, OS: "macOS", DNSName: "desk.home.ts.net.", TailscaleIPs: []netip.Addr{netip.MustParseAddr("100.64.1.2")}},
		{ID: "cold", HostName: "Office", UserID: 42, Online: false, OS: "linux", DNSName: "older.home.ts.net."},
		{ID: "expired", HostName: "Old", UserID: 42, Expired: true},
		{ID: "nodns", HostName: "No DNS", UserID: 42, OS: "windows", Online: true},
		{ID: "other", UserID: 77, Online: true, HostName: "Excluded"},
		{ID: "foreign", UserID: 42, ShareeNode: true, HostName: "Excluded"},
		{ID: "tagged", UserID: 42, Tags: &tags, HostName: "Excluded"},
		{ID: "unsupported", UserID: 42, Online: true, OS: "other"},
		{ID: "self", UserID: 42, HostName: "Excluded"},
	} {
		s.Peer[key.NewNode().Public()] = n
	}
	return s
}
func TestDirectoryListsUnseenOfflineAndOnlyOwner(t *testing.T) {
	s := directoryFixture()
	roster := deviceDirectory(s, "100.64.1.1")
	if roster.State != "linked" || roster.Local != "My phone" || len(roster.Devices) != 5 {
		t.Fatal("wrong scope or count")
	}
	checks := map[string]string{"mac": "", "expired": "expired", "cold": "offline", "nodns": "no-address", "unsupported": "unsupported"}
	for _, d := range roster.Devices {
		expected, ok := checks[d.ID]
		if !ok || expected != d.Reason {
			t.Error("unexpected reason", d.ID, d.Reason)
		}
		if d.ID == "mac" && (d.DNS != "desk.home.ts.net" || d.Platform != "macos" || d.IP != "100.64.1.2") {
			t.Error("invalid mobile destination")
		}
		delete(checks, d.ID)
	}
	if len(checks) != 0 {
		t.Error("missing entries")
	}
	b, _ := json.Marshal(roster)
	for _, s := range []string{"Excluded", "PrivateKey", "UserID", "PeerAPIURL", "AuthURL", "PublicKey", "LastSeen"} {
		if strings.Contains(string(b), s) {
			t.Error("excess metadata")
		}
	}
}
func TestDirectoryRequiresMatchingLocalVPN(t *testing.T) {
	s := directoryFixture()
	for _, ip := range []string{"", "not an address", "100.64.9.8"} {
		if d := deviceDirectory(s, ip); d.State == "linked" || len(d.Devices) != 0 {
			t.Fatal("wrong account or missing VPN")
		}
	}
	s.Self.UserID = 0
	if d := deviceDirectory(s, "100.64.1.1"); d.State == "linked" || len(d.Devices) != 0 {
		t.Fatal("no owner")
	}
	s = directoryFixture()
	s.BackendState = "Stopped"
	if d := deviceDirectory(s, "100.64.1.1"); d.State == "linked" || len(d.Devices) != 0 {
		t.Fatal("stale backend data")
	}
}
func TestDirectoryNeverStartsUnregisteredNodeImplicitly(t *testing.T) {
	dir := t.TempDir()
	status := readDirectory(dir, "android", "100.64.1.1", false)
	if status.State != "link" || currentInstance() != nil {
		t.Fatal("directory must be opt-in before first sign-in")
	}
}
func TestDirectoryNameMissingOrSpoofedAddress(t *testing.T) {
	s := directoryFixture()
	for _, p := range s.Peer {
		if p.ID == "mac" {
			p.DNSName = "desk.home.ts.net/a"
			p.HostName = "\u202eguest\nname"
		}
	}
	for _, d := range deviceDirectory(s, "100.64.1.1").Devices {
		if d.ID == "mac" && (d.Reason != "no-address" || d.DNS != "" || d.Name != "guest name") {
			t.Error("invalid destination accepted")
		}
	}
}

func TestCompanionRequiresOneOwnedPhysicalNode(t *testing.T) {
	s := directoryFixture()
	const ip = "100.64.1.1"
	if got := companionID(s, ip, "android"); got != "vpn" {
		t.Fatalf("wanted current VPN, got %q", got)
	}
	for _, tt := range []struct{ ip, platform string }{{"", "android"}, {"100.64.1.2", "android"}, {ip, "ios"}, {"192.0.2.10", "android"}, {ip, "windows"}} {
		if companionID(s, tt.ip, tt.platform) != "" {
			t.Error("unrelated nodes must remain separate")
		}
	}
	for _, change := range []func(*ipnstate.PeerStatus){
		func(n *ipnstate.PeerStatus) { n.Online = false },
		func(n *ipnstate.PeerStatus) { n.Expired = true },
		func(n *ipnstate.PeerStatus) { n.UserID++ },
		func(n *ipnstate.PeerStatus) { n.ShareeNode = true },
		func(n *ipnstate.PeerStatus) { n.AltSharerUserID = 9 },
		func(n *ipnstate.PeerStatus) { tags := views.SliceOf([]string{"tag:infra"}); n.Tags = &tags },
		func(n *ipnstate.PeerStatus) { n.ID = "self" },
		func(n *ipnstate.PeerStatus) { n.ID = "" },
	} {
		v := directoryFixture()
		for _, n := range v.Peer {
			if n.ID == "vpn" {
				change(n)
			}
		}
		if companionID(v, ip, "android") != "" {
			t.Error("unsafe physical match")
		}
	}
	s.Peer[key.NewNode().Public()] = &ipnstate.PeerStatus{ID: "clone", Online: true, OS: "android", UserID: 42, TailscaleIPs: []netip.Addr{netip.MustParseAddr(ip)}}
	if companionID(s, ip, "android") != "" {
		t.Fatal("ambiguous IP")
	}
}
