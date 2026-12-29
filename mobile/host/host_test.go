package main

import (
	"bytes"
	"context"
	"encoding/binary"
	"encoding/json"
	"github.com/pion/webrtc/v4"
	"net"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func testHost(t *testing.T, control bool) *host {
	t.Helper()
	pc, err := net.ListenPacket("udp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	api, mux, err := rtcAPI(pc, true)
	if err != nil {
		t.Fatal(err)
	}
	ctx, cancel := context.WithCancel(context.Background())
	h := &host{api: api, mux: mux, auth: newAuth([]byte("a fixture value")), platform: "android",
		width: 1280, height: 720, active: true, control: control, authority: "test.demo.ts.net:7443",
		ctx: ctx, cancel: cancel, owner: func(addr string) bool { return addr == "100.82.1.1" }}
	if h.auth == nil {
		t.Fatal("no verifier")
	}
	t.Cleanup(h.close)
	return h
}
func serve(h *host, method, path, credential string, body []byte) *httptest.ResponseRecorder {
	req := httptest.NewRequest(method, "https://"+h.authority+path, bytes.NewReader(body))
	req.RemoteAddr = "100.82.1.1:34100"
	req.Header.Set("Origin", "https://"+h.authority)
	req.Header.Set("X-AlphaRemote-Login-Seconds", "3600")
	if credential != "" {
		req.Header.Set("X-CokacRemote-Session", credential)
	}
	response := httptest.NewRecorder()
	h.ServeHTTP(response, req)
	return response
}
func signIn(t *testing.T, h *host) string {
	t.Helper()
	login := serve(h, "POST", "/api/auth/password", "", []byte("a fixture value"))
	var req struct {
		Session      string
		LoginSeconds int
	}
	if login.Code != 200 || json.Unmarshal(login.Body.Bytes(), &req) != nil || req.LoginSeconds != 3600 || len(req.Session) != 64 {
		t.Fatal("unexpected login result")
	}
	return req.Session
}
func TestPrivateMobileAPI(t *testing.T) {
	h := testHost(t, false)
	if serve(h, "GET", "/api/status", "", nil).Code != 401 {
		t.Fatal("expected password")
	}
	for _, path := range []string{"/", "/app.js", "/api/device", "/display/screen"} {
		if serve(h, "GET", path, "", nil).Code != 200 {
			t.Errorf("missing %s", path)
		}
	}
	key := signIn(t, h)
	if !strings.Contains(serve(h, "GET", "/api/status", key, nil).Body.String(), `"viewOnly":true`) {
		t.Fatal("view-only state")
	}
	if serve(h, "POST", "/api/auth/logout", key, nil).Code != 200 || serve(h, "GET", "/api/status", key, nil).Code != 401 {
		t.Fatal("logout")
	}
}

func TestH264AndInput(t *testing.T) {
	h := testHost(t, true)
	if h.viewerActive() {
		t.Fatal("idle host requested video")
	}
	key := signIn(t, h)
	if h.viewerActive() {
		t.Fatal("login without a media connection requested video")
	}
	client, err := webrtc.NewPeerConnection(webrtc.Configuration{})
	if err != nil {
		t.Fatal(err)
	}
	defer client.Close()
	received := make(chan uint32, 8)
	client.OnTrack(func(track *webrtc.TrackRemote, _ *webrtc.RTPReceiver) {
		defer close(received)
		if !strings.EqualFold(track.Codec().MimeType, "video/H264") {
			return
		}
		for i := 0; i < 8; i++ {
			packet, _, e := track.ReadRTP()
			if e != nil {
				return
			}
			received <- packet.Timestamp
		}
	})
	input, err := client.CreateDataChannel("input", nil)
	if err != nil {
		t.Fatal(err)
	}
	_, err = client.AddTransceiverFromKind(webrtc.RTPCodecTypeVideo, webrtc.RTPTransceiverInit{Direction: webrtc.RTPTransceiverDirectionRecvonly})
	if err != nil {
		t.Fatal(err)
	}
	offer, err := client.CreateOffer(nil)
	if err != nil {
		t.Fatal(err)
	}
	if err = client.SetLocalDescription(offer); err != nil {
		t.Fatal(err)
	}
	payload, _ := json.Marshal(map[string]string{"sdp": offer.SDP})
	answer := serve(h, "POST", "/api/offer", key, payload)
	var reply struct{ SDP string }
	if answer.Code != 200 || json.Unmarshal(answer.Body.Bytes(), &reply) != nil {
		t.Fatal("host answer", answer.Code)
	}
	if client.SetRemoteDescription(webrtc.SessionDescription{Type: webrtc.SDPTypeAnswer, SDP: reply.SDP}) != nil {
		t.Fatal("answer not accepted")
	}
	stop := time.Now().Add(10 * time.Second)
	for (input.ReadyState() != webrtc.DataChannelStateOpen || !h.viewerActive()) && time.Now().Before(stop) {
		time.Sleep(20 * time.Millisecond)
	}
	if input.ReadyState() != webrtc.DataChannelStateOpen {
		t.Fatal("no data channel", client.ConnectionState())
	}
	if !h.viewerActive() {
		t.Fatal("authenticated media receiver did not start picture")
	}
	// A synthetic Annex-B keyframe. No screen capture in this test.
	// The image pauses before the fourth frame. Its timestamp, rather
	// than the fifth frame's, must carry the idle interval.
	var sent [8]time.Time
	for i := range sent {
		if i == 3 {
			time.Sleep(125 * time.Millisecond)
		} else {
			time.Sleep(17 * time.Millisecond)
		}
		sent[i] = time.Now()
		h.sendVideo([]byte{0, 0, 0, 1, 0x65, 0x88, 0x80, 0x13, 0x02}, true)
	}
	var previous uint32
	for i := range sent {
		select {
		case stamp, ok := <-received:
			if !ok {
				t.Fatal("expected H.264 data")
			}
			if i > 0 {
				want := sent[i].Sub(sent[i-1])
				got := time.Duration(stamp-previous) * time.Second / 90000
				t.Logf("frame %d interval actual=%dms RTP=%dms", i, want.Milliseconds(), got.Milliseconds())
				if diff := got - want; diff > 15*time.Millisecond || diff < -15*time.Millisecond {
					t.Errorf("timestamp mismatch at frame %d", i)
				}
			}
			previous = stamp
		case <-time.After(2 * time.Second):
			t.Fatal("no inbound video")
		}
	}
	for _, tag := range []byte{2, 3} {
		click := make([]byte, 11)
		click[0] = tag
		binary.LittleEndian.PutUint16(click[3:], 32768)
		binary.LittleEndian.PutUint16(click[5:], 16384)
		if input.Send(click) != nil {
			t.Fatal("could not send synthetic tap")
		}
	}
	actions := []action{}
	for i := 0; i < 50 && len(actions) < 2; i++ {
		time.Sleep(20 * time.Millisecond)
		if s := h.take(); s != "" {
			var batch []action
			json.Unmarshal([]byte(s), &batch)
			actions = append(actions, batch...)
		}
	}
	if len(actions) != 2 || actions[0].Kind != "down" || actions[1].Kind != "up" || actions[0].X < 0.49 || actions[0].Y > 0.26 {
		t.Fatal("touch mismatch")
	}
	if serve(h, "POST", "/api/auth/logout", key, nil).Code != 200 || h.current() != nil {
		t.Fatal("disconnect")
	}
	if h.viewerActive() {
		t.Fatal("logout left display active")
	}
}
