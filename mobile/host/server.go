package main

import (
	"context"
	"crypto/rand"
	"crypto/tls"
	"embed"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io"
	"io/fs"
	"log"
	"net"
	"net/http"
	"net/netip"
	"strings"
	"sync"
	"time"
	"unicode"
	"unicode/utf8"

	"github.com/pion/ice/v4"
	"github.com/pion/webrtc/v4"
	"tailscale.com/ipn/ipnstate"
	"tailscale.com/tsnet"
)

//go:embed static/*
var assets embed.FS

type host struct {
	mu                  sync.Mutex
	auth                *authentication
	api                 *webrtc.API
	mux                 ice.UDPMux
	server              *http.Server
	viewer              *mobileSession
	platform, authority string
	identity            deviceIdentity
	width, height       int
	control, active     bool
	standby             bool
	paused              string
	viewerNumber        uint64
	pending             []action
	owner               func(string) bool
	ctx                 context.Context
	cancel              context.CancelFunc
}

type deviceIdentity struct {
	name, kind, vpnNodeID string
}

func mobileIdentity(label string, tablet bool) deviceIdentity {
	kind := "phone"
	if tablet {
		kind = "tablet"
	}
	if !utf8.ValidString(label) {
		return deviceIdentity{kind: kind}
	}
	clean := strings.Map(func(r rune) rune {
		if unicode.IsControl(r) || unicode.Is(unicode.Cf, r) || unicode.IsSpace(r) {
			return ' '
		}
		return r
	}, label)
	chars := []rune(strings.Join(strings.Fields(clean), " "))
	if len(chars) > 48 {
		chars = chars[:48]
	}
	return deviceIdentity{name: strings.TrimSpace(string(chars)), kind: kind}
}

func (h *host) deviceType() string {
	if h.identity.kind == "tablet" || h.identity.kind == "phone" {
		return h.identity.kind
	}
	return "mobile"
}

func randomID() string {
	var b [16]byte
	if _, err := rand.Read(b[:]); err != nil {
		panic("random source unavailable")
	}
	return hex.EncodeToString(b[:])
}
func (h *host) current() *mobileSession { h.mu.Lock(); defer h.mu.Unlock(); return h.viewer }

// An authenticated web request alone is not a request for screen frames.
// Wait until the current viewer has an actual WebRTC transport.
func (h *host) viewerActive() bool {
	if h == nil {
		return false
	}
	h.mu.Lock()
	defer h.mu.Unlock()
	s := h.viewer
	return h.active && h.paused == "" && s != nil && s.connected.Load() && !s.ended.Load() && h.auth.valid(s.grant)
}

// Local counter, never a credential or part of a network message.
func (h *host) standbyViewer() uint64 {
	if h == nil || !h.standby {
		return 0
	}
	h.mu.Lock()
	defer h.mu.Unlock()
	s := h.viewer
	if !h.active || h.paused != "" || s == nil || !s.connected.Load() || s.ended.Load() || !h.auth.valid(s.grant) {
		return 0
	}
	return h.viewerNumber
}

func (h *host) owns(s *mobileSession) bool {
	h.mu.Lock()
	defer h.mu.Unlock()
	return h.active && h.paused == "" && h.viewer == s && s != nil && h.auth.valid(s.grant)
}

// Called only by the local, explicitly enabled Android service. There is no
// network operation for enabling standby, unlocking or changing permissions.
func (h *host) standbyState(code int) {
	if h == nil || !h.standby {
		return
	}
	reason := "not-ready"
	switch code {
	case 0:
		reason = ""
	case 1:
		reason = "locked"
	case 2:
		reason = "screen-off"
	case 3:
		reason = "no-input"
	case 4:
		reason = "vpn"
	}
	h.mu.Lock()
	if !h.active || h.paused == reason {
		h.mu.Unlock()
		return
	}
	h.paused = reason
	old := h.viewer
	h.viewer = nil
	h.pending = nil
	h.auth.endSessions()
	h.mu.Unlock()
	if old != nil {
		go old.pc.Close()
	}
}
func (h *host) closeViewer(s *mobileSession) {
	if s == nil {
		return
	}
	h.mu.Lock()
	if h.viewer == s {
		h.viewer = nil
		h.pending = nil
	}
	h.mu.Unlock()
	s.pc.Close()
}
func (h *host) enqueue(s *mobileSession, a action) {
	h.mu.Lock()
	defer h.mu.Unlock()
	if !h.active || h.paused != "" || h.viewer != s || !h.control {
		return
	}
	q := h.pending
	if len(q) > 0 && q[len(q)-1].Kind == "move" && a.Kind == "move" {
		q[len(q)-1] = a
	} else if len(q) < 64 {
		h.pending = append(q, a)
	} else {
		// Losing a release must not leave a previous drag active.
		h.pending = []action{{Kind: "cancel"}}
	}
}
func (h *host) cancelInput(s *mobileSession) {
	h.mu.Lock()
	defer h.mu.Unlock()
	if h.active && h.control && h.viewer == s && s != nil {
		h.pending = []action{{Kind: "cancel"}}
	}
}
func (h *host) take() string {
	h.mu.Lock()
	defer h.mu.Unlock()
	if !h.control || !h.active || h.paused != "" || h.viewer == nil || !h.auth.valid(h.viewer.grant) || len(h.pending) == 0 {
		return ""
	}
	q := h.pending
	h.pending = nil
	payload, _ := json.Marshal(q)
	return string(payload)
}
func (h *host) dimensions(w, hgt int) {
	h.mu.Lock()
	defer h.mu.Unlock()
	h.width = w
	h.height = hgt
}
func (h *host) close() {
	h.mu.Lock()
	if !h.active {
		h.mu.Unlock()
		return
	}
	h.active = false
	h.mu.Unlock()
	h.cancel()
	h.closeViewer(h.current())
	if h.server != nil {
		h.server.Close()
	}
	h.mux.Close()
	h.mu.Lock()
	h.auth.finish()
	h.mu.Unlock()
}
func (h *host) watchdog() {
	tick := time.NewTicker(time.Second)
	defer tick.Stop()
	for {
		select {
		case <-h.ctx.Done():
			return
		case <-tick.C:
			s := h.current()
			if s != nil && (s.ended.Load() || !h.owns(s) || (!s.connected.Load() && time.Since(s.created) > 45*time.Second)) {
				h.closeViewer(s)
			}
		}
	}
}
func reply(w http.ResponseWriter, data any) {
	w.Header().Set("Content-Type", "application/json")
	_ = json.NewEncoder(w).Encode(data)
}
func (h *host) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("X-Content-Type-Options", "nosniff")
	w.Header().Set("X-Frame-Options", "DENY")
	ip, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil || !h.owner(ip) || r.Host != h.authority || r.TLS == nil ||
		(r.Method != http.MethodGet && r.Header.Get("Origin") != "https://"+h.authority) {
		http.Error(w, "Private HTTPS only", 403)
		return
	}
	route := r.URL.Path
	if !strings.HasPrefix(route, "/api/") {
		file := strings.TrimPrefix(route, "/")
		if route == "/" || strings.HasPrefix(route, "/display/") {
			file = "index.html"
		}
		if r.Method != "GET" || !fs.ValidPath(file) || (strings.Contains(file, "/") && !strings.HasPrefix(file, "i18n/")) {
			http.NotFound(w, r)
			return
		}
		http.ServeFileFS(w, r, assets, "static/"+file)
		return
	}
	h.mu.Lock()
	active := h.active
	paused := h.paused
	width, height := h.width, h.height
	h.mu.Unlock()
	if !active {
		http.Error(w, "Sharing ended", 410)
		return
	}
	if r.Method == "GET" && route == "/api/device" {
		info := map[string]any{"service": "alpharemote", "name": h.platformName(), "platform": h.platform,
			"ready": paused == "", "deviceType": h.deviceType(), "viewing": false, "viewOnly": !h.control}
		if h.standby {
			info["standby"] = true
		}
		if paused != "" {
			info["reason"] = paused
		}
		if h.identity.vpnNodeID != "" {
			info["vpnNodeID"] = h.identity.vpnNodeID
		}
		reply(w, info)
		return
	}
	if route == "/api/control-state" {
		reply(w, map[string]bool{"viewing": false})
		return
	}
	if route == "/api/wake" {
		http.NotFound(w, r)
		return
	}
	if paused != "" {
		http.Error(w, "Host paused", http.StatusLocked)
		return
	}
	var secret []byte
	if r.Method == "POST" && route == "/api/auth/password" {
		secret, err = io.ReadAll(http.MaxBytesReader(w, r.Body, 1024))
		if err != nil {
			http.Error(w, "Invalid request", 400)
			return
		}
		defer clear(secret)
	}
	id, ok := h.auth.authorize(w, r, ip, secret)
	if !ok {
		if id != 0 && route == "/api/auth/logout" {
			if v := h.current(); v != nil && v.grant == id {
				h.closeViewer(v)
			}
		}
		return
	}
	if r.Method == "GET" && route == "/api/status" {
		reply(w, map[string]any{"name": h.platformName(), "platform": h.platform, "deviceType": h.deviceType(), "screenRecording": true,
			"accessibility": h.control, "audioAvailable": false, "viewOnly": !h.control,
			"popupControl": h.platform == "android" && h.control,
			"displayModes": false, "virtualDisplays": false, "sameDevice": false, "codecs": []string{"H264"},
			"displays": []map[string]any{{"id": "screen", "name": h.platformName(), "width": width, "height": height,
				"pixelWidth": width, "pixelHeight": height, "refreshRate": 60, "primary": true}}})
		return
	}
	if r.Method == "POST" && route == "/api/offer" {
		var body struct {
			SDP string `json:"sdp"`
		}
		if json.NewDecoder(http.MaxBytesReader(w, r.Body, 512*1024)).Decode(&body) != nil {
			http.Error(w, "Invalid offer", 400)
			return
		}
		answer, sid, err := h.offer(body.SDP, id, ip)
		if err != nil {
			w.Header().Set("Content-Type", "application/json")
			w.WriteHeader(409)
			reply(w, map[string]string{"error": "Mobile screen is unavailable or already in use."})
			return
		}
		reply(w, map[string]string{"sdp": answer, "sessionID": sid})
		return
	}
	if strings.HasPrefix(route, "/api/sessions/") {
		s := h.current()
		if s == nil || s.peer != ip || s.grant != id {
			http.NotFound(w, r)
			return
		}
		base := "/api/sessions/" + s.id
		if route == base && r.Method == "DELETE" {
			h.closeViewer(s)
			reply(w, map[string]bool{"ok": true})
			return
		}
		if route == base+"/stream" && r.Method == "POST" {
			s.keyframe.Store(true)
			reply(w, map[string]bool{"ok": true})
			return
		}
	}
	http.NotFound(w, r)
}
func (h *host) platformName() string {
	if h.identity.name != "" {
		return h.identity.name
	}
	name := strings.Split(h.authority, ".")[0]
	if h.platform == "ios" {
		return "iPhone / iPad · " + name
	}
	return "Android · " + name
}

func newHost(network *tsnet.Server, state *ipnstate.Status, certificate *tls.Certificate, platform string, identity deviceIdentity, password []byte, w, height int, control bool) (*host, error) {
	record := passwordRecord(password)
	defer clear(record)
	return newHostFromRecord(network, state, certificate, platform, identity, record, w, height, control, false)
}

func newHostFromRecord(network *tsnet.Server, state *ipnstate.Status, certificate *tls.Certificate, platform string, identity deviceIdentity, record []byte, w, height int, control, standby bool) (*host, error) {
	if standby && (platform != "android" || !control || identity.vpnNodeID == "") {
		return nil, errors.New("standby requires a linked Android host")
	}
	if state == nil || state.Self == nil || state.Self.UserID == 0 || w <= 0 || height <= 0 {
		return nil, errors.New("not ready")
	}
	name, failure := certificateName(state)
	if failure != "" || certificate == nil || certificate.Leaf == nil || certificate.Leaf.VerifyHostname(name) != nil || !time.Now().Before(certificate.Leaf.NotAfter) {
		return nil, errors.New("HTTPS unavailable")
	}
	var ip netip.Addr
	for _, v := range state.TailscaleIPs {
		if v.Is4() {
			ip = v
			break
		}
	}
	if !ip.IsValid() {
		return nil, errors.New("IPv4 unavailable")
	}
	local, err := network.LocalClient()
	if err != nil {
		return nil, err
	}
	ownerID := state.Self.UserID
	authentication := authFromRecord(record)
	if authentication == nil {
		return nil, errors.New("invalid password")
	}
	udp, err := network.ListenPacket("udp4", ip.String()+":0")
	if err != nil {
		authentication.finish()
		return nil, err
	}
	api, mux, err := rtcAPI(udp, false)
	if err != nil {
		authentication.finish()
		udp.Close()
		return nil, err
	}
	// Listen only inside this tsnet node. Android and iOS do not have
	// tsnet.ListenTLS's desktop LocalAPI certificate route.
	tcp, err := network.Listen("tcp", ":7443")
	if err != nil {
		authentication.finish()
		mux.Close()
		return nil, err
	}
	listener := tls.NewListener(tcp, &tls.Config{
		MinVersion: tls.VersionTLS12,
		NextProtos: []string{"http/1.1"},
		GetCertificate: func(hello *tls.ClientHelloInfo) (*tls.Certificate, error) {
			if hello == nil || !strings.EqualFold(strings.TrimSuffix(hello.ServerName, "."), name) ||
				!time.Now().Before(certificate.Leaf.NotAfter) {
				return nil, errors.New("invalid HTTPS host")
			}
			return certificate, nil
		},
	})
	ctx, cancel := context.WithCancel(context.Background())
	h := &host{auth: authentication, api: api, mux: mux, platform: platform, identity: identity, authority: name + ":7443", width: w,
		height: height, control: control && platform == "android", active: true, ctx: ctx, cancel: cancel}
	if standby {
		h.standby = true
		h.paused = "not-ready"
	}
	h.owner = func(addr string) bool {
		c, stop := context.WithTimeout(ctx, 3*time.Second)
		defer stop()
		who, e := local.WhoIs(c, net.JoinHostPort(addr, "0"))
		return e == nil && who != nil && who.Node != nil && who.Node.User == ownerID
	}
	h.server = &http.Server{Handler: h, ReadHeaderTimeout: 5 * time.Second, ReadTimeout: 20 * time.Second, IdleTimeout: 25 * time.Second,
		ErrorLog: log.New(io.Discard, "", 0)}
	go func() { _ = h.server.Serve(listener) }()
	go h.watchdog()
	go func() {
		tick := time.NewTicker(6 * time.Second)
		defer tick.Stop()
		for {
			if snapshot, err := local.Status(ctx); err == nil {
				for _, p := range snapshot.Peer {
					if !p.Online || p.UserID != ownerID || (p.OS != "android" && p.OS != "iOS" && p.OS != "ios") {
						continue
					}
					for _, dst := range p.TailscaleIPs {
						if !dst.Is4() {
							continue
						}
						dial, stop := context.WithTimeout(ctx, 2*time.Second)
						conn, e := network.Dial(dial, "udp4", net.JoinHostPort(dst.String(), "52483"))
						stop()
						if e == nil {
							_, _ = conn.Write([]byte("AlphaRemote/1 " + h.authority))
							conn.Close()
						}
						break
					}
				}
			}
			select {
			case <-ctx.Done():
				return
			case <-tick.C:
			}
		}
	}()
	return h, nil
}
