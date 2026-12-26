//go:build android

package main

// Android app UIDs cannot enumerate interfaces through Go's net.Interfaces.
// tsnet deliberately leaves this opt-in. Use its Android network and DNS
// support, which works without a VpnService or new Android permissions.
import _ "tailscale.com/feature/androidbin"
