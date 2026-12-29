package main

import (
	"github.com/pion/rtcp"
	"github.com/pion/rtp"
	"github.com/pion/webrtc/v4"
	"testing"
)

func TestPlayoutRequiresNegotiatedHeader(t *testing.T) {
	for _, e := range []webrtc.RTPHeaderExtensionParameter{
		{URI: "unrelated", ID: 7}, {URI: playoutURI, ID: 0}, {URI: playoutURI, ID: 15},
	} {
		if selectedPlayout([]webrtc.RTPHeaderExtensionParameter{e}) != 0 {
			t.Fatal("unsupported extension selected")
		}
	}
	s := new(mobileSession)
	p := new(rtp.Packet)
	s.markPlayout(p)
	if p.Extension {
		t.Fatal("unnegotiated extension")
	}
	s.playoutID = selectedPlayout([]webrtc.RTPHeaderExtensionParameter{{URI: playoutURI, ID: 7}})
	if s.playoutID != 7 {
		t.Fatal("playout extension missing")
	}
	for _, v := range []struct {
		jitter   uint32
		loss     uint8
		expected uint16
	}{
		{2, 0, 0}, {9, 0, 0}, {90 * 8, 0, 3}, {90 * 18, 0, 8}, {90, 10, 8}, {90, 0, 0},
	} {
		s.observeReception([]rtcp.ReceptionReport{{Jitter: v.jitter, FractionLost: v.loss}})
		p = &rtp.Packet{}
		s.markPlayout(p)
		var hint rtp.PlayoutDelayExtension
		if err := hint.Unmarshal(p.GetExtension(7)); err != nil || hint.MinDelay != 0 || hint.MaxDelay != v.expected {
			t.Fatal("invalid playout bounds")
		}
	}
	s.observeReception([]rtcp.ReceptionReport{{Jitter: 90 * 20}, {Jitter: 90}})
	if s.playoutBound.Load() != 8 {
		t.Fatal("slow report lost")
	}
}
