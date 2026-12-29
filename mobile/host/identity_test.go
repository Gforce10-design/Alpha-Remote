package main

import (
	"encoding/json"
	"strings"
	"testing"
	"unicode/utf8"
)

func TestSharingIdentities(t *testing.T) {
	for _, c := range []struct {
		label                string
		tablet, control      bool
		platform, kind, want string
	}{
		{"Galaxy S25 Ultra", false, true, "android", "phone", "Galaxy S25 Ultra"},
		{"   거실\u202e 탭\n", true, false, "android", "tablet", "거실 탭"},
		{"여행용 iPad", true, false, "ios", "tablet", "여행용 iPad"},
		{"iPhone", false, false, "ios", "phone", "iPhone"},
	} {
		t.Run(c.label, func(t *testing.T) {
			h := testHost(t, c.control)
			h.identity = mobileIdentity(c.label, c.tablet)
			h.platform = c.platform
			before := h.authority
			resp := serve(h, "GET", "/api/device", "", nil)
			var info struct {
				Name, DeviceType, Platform string
				ViewOnly                   bool
			}
			if resp.Code != 200 || json.Unmarshal(resp.Body.Bytes(), &info) != nil ||
				info.Name != c.want || info.DeviceType != c.kind || info.ViewOnly == c.control || info.Platform != c.platform {
				t.Fatal("incorrect identity or permission label")
			}
			if h.authority != before {
				t.Fatal("label changed server address")
			}
			if serve(h, "GET", "/api/status", "", nil).Code != 401 {
				t.Fatal("authentication required")
			}
			key := signIn(t, h)
			status := serve(h, "GET", "/api/status", key, nil)
			if status.Code != 200 || json.Unmarshal(status.Body.Bytes(), &info) != nil ||
				info.Name != c.want || info.ViewOnly == c.control {
				t.Fatal("role changed after sign in")
			}
		})
	}
}
func TestMobileLabelsAreBounded(t *testing.T) {
	if r := mobileIdentity(strings.Repeat("폰", 99), false); utf8.RuneCountInString(r.name) != 48 {
		t.Fatal("label bound")
	}
	if r := mobileIdentity("\xff", true); r.name != "" {
		t.Fatal("invalid label")
	}
	h := testHost(t, false)
	if h.deviceType() != "mobile" || !strings.HasPrefix(h.platformName(), "Android · ") {
		t.Fatal("old client fallback")
	}
}

func TestCompanionHintStaysOptionalAndOwnerScoped(t *testing.T) {
	h := testHost(t, true)
	h.identity = mobileIdentity("Tablet", true)
	initial := serve(h, "GET", "/api/device", "", nil)
	if strings.Contains(initial.Body.String(), "vpnNodeID") {
		t.Fatal("empty hint sent")
	}
	h.identity.vpnNodeID = "fixture-mobile"
	authorized := serve(h, "GET", "/api/device", "", nil)
	var item struct {
		VPN   string `json:"vpnNodeID"`
		Ready bool
	}
	if authorized.Code != 200 || json.Unmarshal(authorized.Body.Bytes(), &item) != nil || item.VPN != "fixture-mobile" || !item.Ready {
		t.Fatal("missing owner hint")
	}
	h.owner = func(string) bool { return false }
	denied := serve(h, "GET", "/api/device", "", nil)
	if denied.Code != 403 || strings.Contains(denied.Body.String(), "fixture-mobile") {
		t.Fatal("unexpected metadata access")
	}
}
