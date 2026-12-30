package main

import (
	"encoding/json"
	"testing"
)

func TestStandbyRequiresFreshLoginAfterPause(t *testing.T) {
	h := testHost(t, true)
	h.standby = true
	old := signIn(t, h)
	for _, tc := range []struct {
		code   int
		reason string
	}{{1, "locked"}, {2, "screen-off"}, {3, "no-input"}, {4, "vpn"}, {5, "not-ready"}, {98, "not-ready"}} {
		h.standbyState(tc.code)
		var status struct {
			Ready, Standby bool
			Reason         string
		}
		reply := serve(h, "GET", "/api/device", "", nil)
		if reply.Code != 200 || json.Unmarshal(reply.Body.Bytes(), &status) != nil || status.Ready || !status.Standby || status.Reason != tc.reason {
			t.Fatal("wrong standby message", tc.code)
		}
		if h.viewerActive() || h.take() != "" {
			t.Fatal("inactive standby retained an input source")
		}
		if serve(h, "GET", "/api/status", old, nil).Code != 423 {
			t.Fatal("locked device accepted a viewer")
		}
		if serve(h, "POST", "/api/auth/password", "", []byte("a fixture value")).Code != 423 {
			t.Fatal("locked device offered login")
		}
	}
	h.standbyState(0)
	if serve(h, "GET", "/api/status", old, nil).Code != 401 {
		t.Fatal("stale login after unlock")
	}
	fresh := signIn(t, h)
	h.standbyState(0)
	if serve(h, "GET", "/api/status", fresh, nil).Code != 200 || h.viewerActive() {
		t.Fatal("standby login should not capture frames")
	}
}
func TestStandbyGateIsIsolatedFromHighSpeed(t *testing.T) {
	h := testHost(t, true)
	old := signIn(t, h)
	h.standbyState(1)
	if serve(h, "GET", "/api/status", old, nil).Code != 200 {
		t.Fatal("altered unrelated high speed share")
	}
}
