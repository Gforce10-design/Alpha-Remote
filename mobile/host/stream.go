package main

import (
	"encoding/binary"
	"encoding/json"
	"errors"
	"math"
	"net"
	"sync"
	"sync/atomic"
	"time"

	"github.com/pion/ice/v4"
	"github.com/pion/interceptor"
	"github.com/pion/rtcp"
	"github.com/pion/rtp"
	"github.com/pion/rtp/codecs"
	"github.com/pion/webrtc/v4"
)

type mobileSession struct {
	controlChannel atomic.Pointer[webrtc.DataChannel]
	pc             *webrtc.PeerConnection
	track          *webrtc.TrackLocalStaticRTP
	id             string
	grant          uint64
	peer           string
	connected      atomic.Bool
	keyframe       atomic.Bool
	ended          atomic.Bool
	created        time.Time
	frames         atomic.Uint64
	videoMu        sync.Mutex
	clock          frameClock
	packets        rtp.Packetizer
	playoutID      uint8
	playoutBound   atomic.Uint32
}

// These are normalized UI actions, not key codes for a privileged input device.
type action struct {
	Kind string  `json:"kind"`
	X    float64 `json:"x"`
	Y    float64 `json:"y"`
	DY   float64 `json:"dy,omitempty"`
	Key  string  `json:"key,omitempty"`
	Text string  `json:"text,omitempty"`
}

func decodeAction(data []byte) (a action, ok bool) {
	if len(data) < 2 || len(data) > 8192 {
		return
	}
	norm := func(b []byte) float64 { return float64(binary.LittleEndian.Uint16(b)) / 65535 }
	switch data[0] {
	case 1:
		if len(data) != 10 {
			return
		}
		a.Kind = "move"
		a.X = norm(data[2:])
		a.Y = norm(data[4:])
	case 2, 3:
		if len(data) != 11 {
			return
		}
		if data[2] == 2 && data[0] == 2 {
			a.Kind = "key"
			a.Key = "Escape"
			return a, true
		}
		if data[2] != 0 {
			return
		}
		if data[0] == 2 {
			a.Kind = "down"
		} else {
			a.Kind = "up"
		}
		a.X = norm(data[3:])
		a.Y = norm(data[5:])
	case 4:
		if len(data) != 15 {
			return
		}
		a.Kind = "wheel"
		a.X = norm(data[3:])
		a.Y = norm(data[5:])
		a.DY = float64(math.Float32frombits(binary.LittleEndian.Uint32(data[11:])))
		if math.IsNaN(a.DY) || math.IsInf(a.DY, 0) {
			return a, false
		}
	case 5:
		if len(data) < 5 || len(data) != int(data[3])+4 {
			return
		}
		a.Kind = "key"
		a.Key = string(data[4:])
		switch a.Key {
		case "Home", "Escape", "AppSwitch", "Backspace", "Enter", "ArrowLeft", "ArrowRight", "ArrowUp", "ArrowDown":
		default:
			return a, false
		}
	case '{':
		var input struct {
			Type, Text string
			DX, DY     *float64
		}
		if json.Unmarshal(data, &input) != nil {
			return
		}
		if input.Type=="window-begin" && len(data)<=64 && input.Text=="" && input.DX==nil && input.DY==nil {
			return action{Kind:"window-begin"},true
		}
		if input.Type == "window-move" || input.Type == "window-resize" {
			if len(data) > 192 || input.Text != "" || input.DX == nil || input.DY == nil ||
				math.Abs(*input.DX) > .75 || math.Abs(*input.DY) > .75 || math.Hypot(*input.DX, *input.DY) < .002 {
				return
			}
			return action{Kind: input.Type, X: *input.DX, Y: *input.DY}, true
		}
		if input.Type != "text" || len(input.Text) > 4096 {
			return
		}
		a.Kind = "text"
		a.Text = input.Text
	default:
		return
	}
	return a, true
}

func rtcAPI(conn net.PacketConn, loopback bool) (*webrtc.API, ice.UDPMux, error) {
	mux := ice.NewUDPMuxDefault(ice.UDPMuxParams{UDPConn: conn})
	var settings webrtc.SettingEngine
	settings.SetICEUDPMux(mux)
	settings.SetICEMulticastDNSMode(ice.MulticastDNSModeDisabled)
	settings.SetNetworkTypes([]webrtc.NetworkType{webrtc.NetworkTypeUDP4})
	settings.SetLite(true)
	settings.SetIncludeLoopbackCandidate(loopback)
	codecs := &webrtc.MediaEngine{}
	if err := codecs.RegisterDefaultCodecs(); err != nil {
		mux.Close()
		return nil, nil, err
	}
	if err := codecs.RegisterHeaderExtension(webrtc.RTPHeaderExtensionCapability{URI: playoutURI}, webrtc.RTPCodecTypeVideo); err != nil {
		mux.Close()
		return nil, nil, err
	}
	registry := &interceptor.Registry{}
	if err := webrtc.RegisterDefaultInterceptors(codecs, registry); err != nil {
		mux.Close()
		return nil, nil, err
	}
	return webrtc.NewAPI(webrtc.WithSettingEngine(settings), webrtc.WithMediaEngine(codecs), webrtc.WithInterceptorRegistry(registry)), mux, nil
}

func (h *host) offer(sdp string, id uint64, peer string) (string, string, error) {
	if sdp == "" {
		return "", "", errors.New("empty offer")
	}
	pc, err := h.api.NewPeerConnection(webrtc.Configuration{})
	if err != nil {
		return "", "", err
	}
	keep := false
	defer func() {
		if !keep {
			pc.Close()
		}
	}()
	track, err := webrtc.NewTrackLocalStaticRTP(webrtc.RTPCodecCapability{MimeType: webrtc.MimeTypeH264, ClockRate: 90000,
		SDPFmtpLine: "level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=42e01f"}, "screen", "alpha")
	if err != nil {
		return "", "", err
	}
	s := &mobileSession{pc: pc, id: randomID(), grant: id, peer: peer, track: track, created: time.Now()}
	s.packets = rtp.NewPacketizerWithOptions(1192, &codecs.H264Payloader{}, rtp.NewRandomSequencer(), 90000)
	s.keyframe.Store(true)
	pc.OnConnectionStateChange(func(state webrtc.PeerConnectionState) {
		s.connected.Store(state == webrtc.PeerConnectionStateConnected)
		if state == webrtc.PeerConnectionStateConnected {
			s.keyframe.Store(true)
		} else if state != webrtc.PeerConnectionStateConnecting && state != webrtc.PeerConnectionStateNew {
			h.cancelInput(s)
		}
		if state == webrtc.PeerConnectionStateFailed || state == webrtc.PeerConnectionStateClosed {
			s.ended.Store(true)
		}
	})
	pc.OnDataChannel(func(channel *webrtc.DataChannel) {
		if channel.Label() != "input" && channel.Label() != "mouse" {
			return
		}
		if channel.Label() == "input" {
			s.controlChannel.Store(channel)
			channel.OnClose(func() {
				if s.controlChannel.CompareAndSwap(channel, nil) {
					h.cancelInput(s)
				}
			})
		}
		channel.OnMessage(func(m webrtc.DataChannelMessage) {
			if !s.connected.Load() || !h.owns(s) {
				return
			}
			if m.IsString && s.videoFeedback(string(m.Data)) {
				return
			}
			if !h.control {
				return
			}
			a, ok := decodeAction(m.Data)
			if !ok || (channel.Label() == "mouse" && a.Kind == "move") {
				return
			}
			if (a.Kind == "window-begin" || a.Kind == "window-move" || a.Kind == "window-resize") &&
				(channel.Label() != "input" || !channel.Ordered() || !m.IsString || h.platform != "android") {
				return
			}
			h.enqueue(s, a)
		})
	})
	if err = pc.SetRemoteDescription(webrtc.SessionDescription{Type: webrtc.SDPTypeOffer, SDP: sdp}); err != nil {
		return "", "", err
	}
	sender, err := pc.AddTrack(track)
	if err != nil {
		return "", "", err
	}
	go func() {
		for {
			reports, _, err := sender.ReadRTCP()
			if err != nil {
				return
			}
			for _, r := range reports {
				switch report := r.(type) {
				case *rtcp.ReceiverReport:
					s.observeReception(report.Reports)
				case *rtcp.PictureLossIndication, *rtcp.FullIntraRequest:
					s.keyframe.Store(true)
				}
			}
		}
	}()
	answer, err := pc.CreateAnswer(nil)
	if err != nil {
		return "", "", err
	}
	done := webrtc.GatheringCompletePromise(pc)
	if err = pc.SetLocalDescription(answer); err != nil {
		return "", "", err
	}
	select {
	case <-done:
	case <-time.After(4 * time.Second):
		return "", "", errors.New("ICE timeout")
	}
	s.playoutID = selectedPlayout(sender.GetParameters().HeaderExtensions)
	h.mu.Lock()
	old := h.viewer
	if !h.active || h.paused != "" || !h.auth.valid(id) || (old != nil && !old.ended.Load() && old.grant != id) {
		h.mu.Unlock()
		return "", "", errors.New("unavailable")
	}
	h.viewerNumber++
	h.viewer = s
	h.pending = nil
	if old != nil && h.control {
		h.pending = []action{{Kind: "cancel"}}
	}
	h.mu.Unlock()
	if old != nil {
		old.pc.Close()
	}
	keep = true
	return pc.LocalDescription().SDP, s.id, nil
}

// Packetize increments the clock *after* emitting a frame. A captured
// desktop has a variable cadence. Advance by the elapsed interval before
// packetizing so a pause is not charged to the frame following a tap.
type frameClock struct {
	origin time.Time
	ticks  uint64
}

func (c *frameClock) advance(now time.Time) uint32 {
	if c.origin.IsZero() {
		c.origin = now
		return 0
	}
	us := now.Sub(c.origin).Microseconds()
	var next uint64
	if us > 0 {
		next = uint64(us) * 9 / 100
	}
	if next <= c.ticks {
		next = c.ticks + 1
	}
	dt := next - c.ticks
	c.ticks = next
	return uint32(dt)
}

func (s *mobileSession) videoFeedback(message string) bool {
	switch message {
	case "video-ready":
		// This confirms a successful decode. Do not block subsequent
		// deltas on another keyframe, or clear an independent loss report.
		return true
	case "request-keyframe":
		s.keyframe.Store(true)
		return true
	}
	return false
}

func (h *host) sendVideo(frame []byte, keyframe bool) {
	s := h.current()
	if s == nil || len(frame) == 0 {
		return
	}
	s.videoMu.Lock()
	defer s.videoMu.Unlock()
	if !s.connected.Load() || !h.owns(s) || (s.keyframe.Load() && !keyframe) {
		return
	}
	if keyframe {
		s.keyframe.Store(false)
	}
	s.packets.SkipSamples(s.clock.advance(time.Now()))
	packets := s.packets.Packetize(frame, 0)
	if len(packets) == 0 {
		if keyframe {
			s.keyframe.Store(true)
		}
		return
	}
	for _, p := range packets {
		s.markPlayout(p)
		if err := s.track.WriteRTP(p); err != nil {
			s.keyframe.Store(true)
			return
		}
	}
	s.frames.Add(1)
}
