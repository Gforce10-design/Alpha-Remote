package main

/*
#include <stdlib.h>
*/
import "C"

import (
	"context"
	"encoding/json"
	"net/netip"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
	"time"

	"tailscale.com/ipn/ipnstate"
)

// This is an in-process UI snapshot, never an HTTP route or a saved log.
// Only the node's Tailscale IP is needed to verify DNS. Omit contact data, account IDs and keys.
type directoryEntry struct {
	ID       string `json:"id"`
	Name     string `json:"name"`
	DNS      string `json:"dns"`
	IP       string `json:"ip"`
	Platform string `json:"platform"`
	Reason   string `json:"reason"`
}
type directorySnapshot struct {
	State   string           `json:"state"`
	Local   string           `json:"local"`
	Devices []directoryEntry `json:"devices"`
}

var directoryDNS = regexp.MustCompile(`^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.ts\.net$`)
var vpnSpace = netip.MustParsePrefix("100.64.0.0/10")

func deviceDirectory(s *ipnstate.Status, vpn string) directorySnapshot {
	ip, err := netip.ParseAddr(vpn)
	if err != nil || !vpnSpace.Contains(ip) {
		return directorySnapshot{State: "vpn"}
	}
	if s == nil || s.BackendState != "Running" || s.Self == nil || !s.Self.Online {
		return directorySnapshot{State: "connecting"}
	}
	me := s.Self
	if me.UserID == 0 || me.IsTagged() || me.ShareeNode {
		return directorySnapshot{State: "account"}
	}
	result := directorySnapshot{State: "linked", Devices: []directoryEntry{}}
	localFound := false
	seen := make(map[string]bool)
	for _, node := range s.Peer {
		if node == nil || node.ID == "" || node.ID == me.ID || node.UserID != me.UserID || node.ShareeNode || node.AltSharerUserID != 0 || node.IsTagged() {
			continue
		}
		entry := directoryEntry{ID: string(node.ID), Name: mobileIdentity(node.HostName, false).name, Platform: strings.ToLower(node.OS)}
		dns := strings.TrimSuffix(strings.ToLower(node.DNSName), ".")
		if directoryDNS.MatchString(dns) {
			entry.DNS = dns
		}
		if entry.Name == "" {
			entry.Name = mobileIdentity(strings.SplitN(entry.DNS, ".", 2)[0], false).name
		}
		if entry.Name == "" {
			entry.Name = entry.ID
		}
		own := false
		for _, addr := range node.TailscaleIPs {
			if addr == ip {
				own = true
			}
			if addr.Is4() && vpnSpace.Contains(addr) && entry.IP == "" {
				entry.IP = addr.String()
			}
		}
		if own {
			localFound = true
			result.Local = entry.Name
			continue
		}
		if seen[entry.ID] {
			continue
		}
		seen[entry.ID] = true
		switch {
		case node.Expired:
			entry.Reason = "expired"
		case !node.Online:
			entry.Reason = "offline"
		case entry.Platform != "android" && entry.Platform != "ios" && entry.Platform != "linux" && entry.Platform != "macos" && entry.Platform != "windows":
			entry.Reason = "unsupported"
		case entry.DNS == "" || entry.IP == "":
			entry.Reason = "no-address"
		}
		result.Devices = append(result.Devices, entry)
	}
	// The active VPN may belong to a different user. Never mix those two accounts.
	if !localFound {
		return directorySnapshot{State: "account"}
	}
	sort.Slice(result.Devices, func(i, j int) bool { return result.Devices[i].ID < result.Devices[j].ID })
	return result
}

// A new viewer opts in once. A device that already shared its screen has
// a tsnet registration, so only the official local status API is needed.
func readDirectory(dir, kind, ip string, interactive bool) directorySnapshot {
	if dir == "" || (kind != "android" && kind != "ios") {
		return directorySnapshot{State: "error"}
	}
	if a, e := netip.ParseAddr(ip); e != nil || !vpnSpace.Contains(a) {
		return directorySnapshot{State: "vpn"}
	}
	lifecycle.Lock()
	if device == nil && !interactive {
		st, err := os.Stat(filepath.Join(dir, "tailscaled.state"))
		if err != nil || !st.Mode().IsRegular() || st.Size() == 0 {
			lifecycle.Unlock()
			return directorySnapshot{State: "link"}
		}
	}
	d := mobileNode(dir, kind)
	if d != nil && d.directoryOnly {
		scheduleDirectoryClose(d, 45*time.Second)
	}
	lifecycle.Unlock()
	if d == nil {
		return directorySnapshot{State: "error"}
	}
	ctx, cancel := context.WithTimeout(d.ctx, 4*time.Second)
	defer cancel()
	client, err := d.net.LocalClient()
	if err != nil {
		return directorySnapshot{State: "error"}
	}
	s, err := client.Status(ctx)
	if err != nil || s == nil || ctx.Err() != nil {
		return directorySnapshot{State: "error"}
	}
	if s.AuthURL != "" || s.BackendState == "NeedsLogin" {
		return directorySnapshot{State: "login"}
	}
	return deviceDirectory(s, ip)
}

// Only the current listing-only instance can be retired. An older timer cannot
// tear down a new registration or an active screen sharing session.
func scheduleDirectoryClose(d *instance, delay time.Duration) {
	if d.directoryTimer != nil {
		d.directoryTimer.Stop()
	}
	var timer *time.Timer
	timer = time.AfterFunc(delay, func() {
		lifecycle.Lock()
		defer lifecycle.Unlock()
		if device == d && d.directoryOnly && d.directoryTimer == timer {
			stopNode()
		}
	})
	d.directoryTimer = timer
}

//export AlphaDirectory
func AlphaDirectory(path, platform, ip *C.char, interactive C.int) *C.char {
	snapshot := readDirectory(C.GoString(path), C.GoString(platform), C.GoString(ip), interactive != 0)
	b, _ := json.Marshal(snapshot)
	return C.CString(string(b))
}

// Called only in direct response to the sign-in button. The one-time URL is
// opened by the system browser and is never part of a device list or log.
//
//export AlphaDirectoryLogin
func AlphaDirectoryLogin() *C.char {
	lifecycle.Lock()
	d := device
	if d == nil || !d.directoryOnly {
		lifecycle.Unlock()
		return C.CString("")
	}
	scheduleDirectoryClose(d, 2*time.Minute)
	lifecycle.Unlock()
	ctx, cancel := context.WithTimeout(d.ctx, 8*time.Second)
	defer cancel()
	client, err := d.net.LocalClient()
	if err != nil {
		return C.CString("")
	}
	for ctx.Err() == nil {
		s, err := client.Status(ctx)
		if err != nil || s == nil || s.BackendState == "Running" {
			break
		}
		if u, e := url.Parse(s.AuthURL); e == nil && u.Scheme == "https" && u.Host == "login.tailscale.com" && u.User == nil {
			return C.CString(s.AuthURL)
		}
		select {
		case <-ctx.Done():
		case <-time.After(250 * time.Millisecond):
		}
	}
	return C.CString("")
}

// companionID is a display hint only. Resolve the VPN interface reported by
// this phone against its current, same-owner Tailscale snapshot. Never use
// names, account names, remote IPs or hardware IDs as a pairing key.
func companionID(s *ipnstate.Status, vpn, platform string) string {
	ip, err := netip.ParseAddr(vpn)
	if err != nil || !vpnSpace.Contains(ip) || s == nil || s.BackendState != "Running" ||
		(platform != "android" && platform != "ios") || s.Self == nil || !s.Self.Online ||
		s.Self.UserID == 0 || s.Self.IsTagged() || s.Self.ShareeNode || s.Self.Expired || s.Self.AltSharerUserID != 0 {
		return ""
	}
	var id string
	for _, n := range s.Peer {
		if n == nil {
			continue
		}
		for _, addr := range n.TailscaleIPs {
			if addr != ip {
				continue
			}
			if id != "" || !n.Online || n.Expired || n.IsTagged() || n.ShareeNode || n.AltSharerUserID != 0 ||
				n.UserID != s.Self.UserID || n.ID == "" || n.ID == s.Self.ID || !strings.EqualFold(n.OS, platform) {
				return ""
			}
			id = string(n.ID)
		}
	}
	return id
}

// Called immediately before screen sharing, independently of opening the
// directory. A missing/mismatched system VPN never prevents normal sharing.
//
//export AlphaPairVPN
func AlphaPairVPN(localIP *C.char) {
	d := currentInstance()
	if d == nil {
		return
	}
	var id string
	if ip := C.GoString(localIP); ip != "" {
		ctx, cancel := context.WithTimeout(d.ctx, 1500*time.Millisecond)
		defer cancel()
		if client, err := d.net.LocalClient(); err == nil {
			if state, err := client.Status(ctx); err == nil {
				d.Lock()
				if d.state != nil && d.state.Self != nil && state != nil && state.Self != nil &&
					d.state.Self.ID == state.Self.ID && d.state.Self.UserID == state.Self.UserID {
					id = companionID(state, ip, d.platform)
				}
				d.Unlock()
			}
		}
	}
	d.Lock()
	defer d.Unlock()
	if d.share == nil {
		d.identity.vpnNodeID = id
	}
}
