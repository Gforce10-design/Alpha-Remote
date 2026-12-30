//go:build integration

package main

// This test uses the official local Tailscale test control server, two disposable
// in-memory peers and an ephemeral TLS certificate. It does not join a real
// tailnet, change the machine trust store or access a screen or keyboard.
import (
	"bytes"
	"context"
	"crypto/ed25519"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"encoding/binary"
	"encoding/json"
	"encoding/pem"
	"fmt"
	"github.com/pion/rtp/codecs"
	"github.com/pion/webrtc/v4"
	"github.com/pion/webrtc/v4/pkg/media/samplebuilder"
	"io"
	"math/big"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"strconv"
	"strings"
	"tailscale.com/ipn/ipnlocal"
	"tailscale.com/ipn/ipnstate"
	"tailscale.com/ipn/store/mem"
	"tailscale.com/tailcfg"
	"tailscale.com/tsnet"
	"tailscale.com/tstest/integration/testcontrol"
	"testing"
	"time"
)

func TestPrivateNetworkRoundTrip(t *testing.T) {
	privateNetworkRoundTrip(t)
}

func privateNetworkRoundTrip(t testing.TB) {
	t.Setenv("TS_NO_LOGS_NO_SUPPORT", "true")
	t.Setenv("TS_LOGS_DIR", t.TempDir())
	seconds, budget := 900, 75*time.Second
	realTime := os.Getenv("ALPHA_REAL_TIME_LOGIN") == "1"
	if realTime {
		seconds = 300
		budget = 360 * time.Second
	}
	ctx, cancel := context.WithTimeout(t.Context(), budget)
	defer cancel()
	stopOn := func(err error, step string) {
		t.Helper()
		if err != nil {
			t.Fatalf("stage %s failed (%T)", step, err)
		}
	}
	mock := &testcontrol.Server{
		DERPMap:   mobileTestRelay(t),
		DNSConfig: &tailcfg.DNSConfig{Proxied: true}, MagicDNSDomain: "test-remote.ts.net",
		AllOnline: true, AllNodesSameUser: true, Logf: discard,
	}
	mock.HTTPTestServer = httptest.NewServer(mock)
	t.Cleanup(mock.HTTPTestServer.Close)
	node := func(label string) (*tsnet.Server, *ipnstate.Status) {
		t.Helper()
		n := &tsnet.Server{Dir: t.TempDir(), Hostname: label, ControlURL: mock.HTTPTestServer.URL, Store: new(mem.Store), Ephemeral: true, Logf: discard, UserLogf: discard}
		t.Cleanup(func() { n.Close() })
		s, err := n.Up(ctx)
		stopOn(err, "start-test-node")
		if s.Self == nil || len(s.CertDomains) == 0 || s.CurrentTailnet == nil || !s.CurrentTailnet.MagicDNSEnabled {
			t.Fatal("test topology is incomplete")
		}
		return n, s
	}
	sender, state := node("alpha-android")
	receiver, rec := node("alpha-viewer")
	if state.Self.UserID != rec.Self.UserID {
		t.Fatal("unexpected test user")
	}
	ip, _ := sender.TailscaleIPs()
	rip, _ := receiver.TailscaleIPs()
	hostname := strings.TrimSuffix(state.Self.DNSName, ".")
	t.Log("CHECK two isolated test nodes up")
	// The server gets a test-only leaf from the documented test hook. The client
	// validates both its chain and DNS name with a local, in-memory trust pool.
	pub, priv, err := ed25519.GenerateKey(rand.Reader)
	stopOn(err, "fixture-key")
	cert := &x509.Certificate{SerialNumber: big.NewInt(1), DNSNames: []string{hostname}, NotBefore: time.Now().Add(-time.Minute), NotAfter: time.Now().Add(time.Hour), KeyUsage: x509.KeyUsageDigitalSignature, ExtKeyUsage: []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth}}
	der, err := x509.CreateCertificate(rand.Reader, cert, cert, pub, priv)
	stopOn(err, "fixture-cert")
	cert, err = x509.ParseCertificate(der)
	stopOn(err, "read-fixture-cert")
	pool := x509.NewCertPool()
	pool.AddCert(cert)
	pk, err := x509.MarshalPKCS8PrivateKey(priv)
	stopOn(err, "fixture-pem")
	tsnet.TestHooks.LocalBackend(sender).ForTest().ConfigureCerts(func(name string) (*ipnlocal.TLSCertKeyPair, error) {
		if name != hostname {
			return nil, fmt.Errorf("unrecognized fixture name")
		}
		return &ipnlocal.TLSCertKeyPair{
			CertPEM: pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: der}),
			KeyPEM:  pem.EncodeToMemory(&pem.Block{Type: "PRIVATE KEY", Bytes: pk}),
		}, nil
	})
	identity, issue := certificateName(state)
	if identity != hostname || issue != "" {
		t.Fatal("invalid test certificate name")
	}
	provider := selfCertificate{sender, hostname}
	readyCert, phase := verifiedCertificate(ctx, provider, hostname, pool)
	if phase != "ready" || readyCert == nil {
		t.Fatal("preflight did not accept fixture certificate", phase)
	}
	if got, phase := verifiedCertificate(ctx, provider, hostname, x509.NewCertPool()); phase == "ready" || got != nil {
		t.Fatal("untrusted issuer accepted")
	}
	if got, phase := verifiedCertificate(ctx, provider, "unrelated.example.ts.net", pool); phase != "cert-name" || got != nil {
		t.Fatal("unexpected device name accepted")
	}
	t.Log("CHECK TLS preflight accepts the fixture trust chain and rejects an unknown issuer")
	secret := []byte(randomID())
	defer clear(secret)
	var samples []videoSample
	width, height := 1280, 720
	if path := os.Getenv("ALPHA_ANDROID_TEST_STREAM"); path != "" {
		samples = androidPattern(t, path)
		width, height = 1920, 1200
	}
	standby := os.Getenv("ALPHA_STANDBY_TEST") == "1"
	fixtureDevice := mobileIdentity("Galaxy Tab S10+", true)
	if standby {
		fixtureDevice.vpnNodeID = "test-only-registered-android"
	}
	record := passwordRecord(secret)
	defer clear(record)
	h, err := newHostFromRecord(sender, state, readyCert, "android", fixtureDevice, record, width, height, true, standby)
	stopOn(err, "start-production-host")
	defer h.close()
	endpoint := "https://" + h.authority
	transport := &http.Transport{TLSClientConfig: &tls.Config{RootCAs: pool, MinVersion: tls.VersionTLS12},
		DialContext: func(ctx context.Context, network, addr string) (net.Conn, error) {
			if addr != h.authority {
				return nil, fmt.Errorf("unexpected destination")
			}
			return receiver.Dial(ctx, "tcp", net.JoinHostPort(ip.String(), "7443"))
		}}
	defer transport.CloseIdleConnections()
	client := &http.Client{Transport: transport, Timeout: 10 * time.Second}
	var login struct {
		Session      string
		LoginSeconds int
	}
	send := func(method, path string, body []byte, status int, dst any) {
		t.Helper()
		req, err := http.NewRequestWithContext(ctx, method, endpoint+path, bytes.NewReader(body))
		stopOn(err, "build-request")
		req.Header.Set("Origin", endpoint)
		req.Header.Set("X-AlphaRemote-Login-Seconds", strconv.Itoa(seconds))
		if login.Session != "" {
			req.Header.Set("X-CokacRemote-Session", login.Session)
		}
		resp, err := client.Do(req)
		stopOn(err, "private-https")
		defer resp.Body.Close()
		if resp.StatusCode != status {
			t.Fatalf("unexpected HTTP %d for %s", resp.StatusCode, method)
		}
		if resp.TLS == nil || len(resp.TLS.VerifiedChains) == 0 {
			t.Fatal("TLS not verified")
		}
		if dst != nil {
			stopOn(json.NewDecoder(io.LimitReader(resp.Body, 1<<20)).Decode(dst), "json")
		}
	}
	var advert struct {
		Service, Platform string
		Name, DeviceType  string
		ViewOnly          bool
		Ready             bool
		Standby           bool
		Reason            string
	}
	if standby {
		send("GET", "/api/device", nil, 200, &advert)
		if !advert.Standby || advert.Ready {
			t.Fatal("standby opened before local checks")
		}
		send("POST", "/api/auth/password", secret, 423, nil)
		h.standbyState(0)
	}
	send("GET", "/api/device", nil, 200, &advert)
	if advert.Platform != "android" || advert.Service != "alpharemote" || !advert.Ready {
		t.Fatal("incorrect host report")
	}
	if advert.Name != "Galaxy Tab S10+" || advert.DeviceType != "tablet" || advert.ViewOnly {
		t.Fatal("incorrect device identity or access mode")
	}
	send("GET", "/api/status", nil, 401, nil)
	send("POST", "/api/auth/password", secret, 200, &login)
	start := time.Now()
	if login.LoginSeconds != seconds || len(login.Session) != 64 {
		t.Fatal("failed user login")
	}
	send("GET", "/api/status", nil, 200, nil)
	t.Logf("CHECK production mobile API and TLS, same owner, %d second login", seconds)
	exerciseMedia := func() {
		pc, err := receiver.ListenPacket("udp4", net.JoinHostPort(rip.String(), "0"))
		stopOn(err, "receiver-udp")
		t.Cleanup(func() { pc.Close() })
		cfg := webrtc.SettingEngine{}
		mux := webrtc.NewICEUDPMux(nil, pc)
		t.Cleanup(func() { mux.Close() })
		cfg.SetICEUDPMux(mux)
		cfg.SetNetworkTypes([]webrtc.NetworkType{webrtc.NetworkTypeUDP4})
		a := webrtc.NewAPI(webrtc.WithSettingEngine(cfg))
		session, err := a.NewPeerConnection(webrtc.Configuration{})
		stopOn(err, "peer")
		t.Cleanup(func() { session.Close() })
		seen := make(chan int, 1)
		session.OnTrack(func(track *webrtc.TrackRemote, recv *webrtc.RTPReceiver) {
			if !strings.EqualFold(track.Codec().MimeType, "video/H264") {
				seen <- -1
				return
			}
			seen <- matchSamples(track, samples)
		})
		channel, err := session.CreateDataChannel("input", nil)
		stopOn(err, "input")
		_, err = session.AddTransceiverFromKind(webrtc.RTPCodecTypeVideo, webrtc.RTPTransceiverInit{Direction: webrtc.RTPTransceiverDirectionRecvonly})
		stopOn(err, "receive")
		offer, err := session.CreateOffer(nil)
		stopOn(err, "offer")
		stopOn(session.SetLocalDescription(offer), "local-sdp")
		data, _ := json.Marshal(map[string]string{"sdp": offer.SDP})
		var answer struct{ SDP string }
		send("POST", "/api/offer", data, 200, &answer)
		if !strings.Contains(answer.SDP, " "+ip.String()+" ") {
			t.Fatal("private UDP candidate missing")
		}
		stopOn(session.SetRemoteDescription(webrtc.SessionDescription{Type: webrtc.SDPTypeAnswer, SDP: answer.SDP}), "remote-sdp")
		until := time.Now().Add(12 * time.Second)
		for (channel.ReadyState() != webrtc.DataChannelStateOpen || !h.viewerActive()) && time.Now().Before(until) {
			time.Sleep(30 * time.Millisecond)
		}
		if channel.ReadyState() != webrtc.DataChannelStateOpen {
			t.Fatalf("no SCTP channel (%s)", session.ConnectionState().String())
		}
		if !h.viewerActive() {
			t.Fatal("private video remained in standby after sign-in")
		}
		want := 1
		if len(samples) == 0 {
			for range 5 {
				h.sendVideo([]byte{0, 0, 0, 1, 0x65, 0x88, 0x80, 0x13, 0x02}, true)
				time.Sleep(30 * time.Millisecond)
			}
		} else {
			want = len(samples)
			ticker := time.NewTicker(time.Second / 60)
			for _, frame := range samples {
				<-ticker.C
				h.sendVideo(frame.payload, frame.sync)
			}
			ticker.Stop()
		}
		select {
		case count := <-seen:
			if count != want {
				t.Fatalf("H264 samples matched %d/%d", count, want)
			}
			t.Logf("CHECK H264 samples received %d/%d", count, want)
		case <-time.After(4 * time.Second):
			t.Fatal("H264 timed out")
		}
		for _, tag := range []byte{2, 3} {
			touch := make([]byte, 11)
			touch[0] = tag
			binary.LittleEndian.PutUint16(touch[3:], 32768)
			binary.LittleEndian.PutUint16(touch[5:], 16384)
			stopOn(channel.Send(touch), "tap")
		}
		events := []action{}
		for i := 0; i < 150 && len(events) < 2; i++ {
			time.Sleep(20 * time.Millisecond)
			if s := h.take(); s != "" {
				var batch []action
				stopOn(json.Unmarshal([]byte(s), &batch), "parse-event")
				events = append(events, batch...)
			}
		}
		if len(events) != 2 || events[0].Kind != "down" || events[1].Kind != "up" || events[0].X < .49 || events[0].X > .51 || events[1].Y < .24 || events[1].Y > .26 {
			t.Fatal("tap coordinates not received")
		}
		t.Log("CHECK WebRTC via private UDP: H264 packet and return tap at 50%,25%")
	}
	exerciseMedia()
	if standby {
		h.standbyState(1)
		if h.current() != nil || h.viewerActive() || h.take() != "" {
			t.Fatal("locked host kept media or input")
		}
		send("GET", "/api/device", nil, 200, &advert)
		if advert.Ready || advert.Reason != "locked" {
			t.Fatal("wrong lock state")
		}
		send("GET", "/api/status", nil, 423, nil)
		h.standbyState(0)
		send("GET", "/api/status", nil, 401, nil)
		login.Session = ""
		send("POST", "/api/auth/password", secret, 200, &login)
		start = time.Now()
		exerciseMedia()
		t.Log("CHECK standby blocked on lock, old login denied, fresh media and input confirmed")
	}
	if realTime {
		// Background video must close on idle. The same login must still be
		// accepted for a new media session up to the absolute deadline.
		waitUntil := func(seconds int) {
			t.Helper()
			select {
			case <-time.After(time.Until(start.Add(time.Duration(seconds) * time.Second))):
			case <-ctx.Done():
				t.Fatal("test context expired")
			}
		}
		waitUntil(105)
		if h.current() == nil {
			t.Fatal("video ended before idle deadline")
		}
		t.Log("CHECK 105s: original video still live")
		waitUntil(132)
		if h.current() != nil || h.viewerActive() {
			t.Fatal("idle video not retired")
		}
		send("GET", "/api/status", nil, 200, nil)
		exerciseMedia()
		t.Log("CHECK 132s: idle video closed, same login resumed video and input")
		for _, second := range []int{160, 190, 220, 250, 280, 295} {
			waitUntil(second)
			send("POST", "/api/auth/ping", nil, 200, nil)
			if h.current() == nil {
				t.Fatal("active connection ended early")
			}
		}
		t.Log("CHECK 295s: heartbeat still accepted")
		waitUntil(305)
		send("GET", "/api/status", nil, 401, nil)
		if h.current() != nil || h.viewerActive() {
			t.Fatal("absolute expiry left active media")
		}
		t.Log("CHECK 305s: both authentication and video expired")
		return
	}
	send("POST", "/api/auth/logout", nil, 200, nil)
	if h.current() != nil {
		t.Fatal("connection survived logout")
	}
	send("GET", "/api/status", nil, 401, nil)
	t.Log("CHECK teardown")
}

// Reassemble the complete Android AVC pattern over the two private test
// nodes and compare the bytes, not just RTP headers. The fast fixture runs
// the original packet-only check without a video file.
func matchSamples(track *webrtc.TrackRemote, samples []videoSample) int {
	if len(samples) == 0 {
		if _, _, err := track.ReadRTP(); err != nil {
			return 0
		}
		return 1
	}
	builder := samplebuilder.New(64, &codecs.H264Packet{}, 90000)
	matched, markers := 0, 0
	for matched < len(samples) {
		packet, _, err := track.ReadRTP()
		if err != nil {
			return matched
		}
		builder.Push(packet)
		if packet.Marker {
			markers++
			if markers == len(samples) {
				builder.Flush()
			}
		}
		for frame := builder.Pop(); frame != nil; frame = builder.Pop() {
			if matched >= len(samples) || !bytes.Equal(frame.Data, samples[matched].payload) {
				return matched
			}
			matched++
		}
	}
	return matched
}
