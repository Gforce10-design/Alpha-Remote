package main

import (
	"github.com/pion/rtcp"
	"github.com/pion/rtp"
	"github.com/pion/webrtc/v4"
)

const playoutURI = "http://www.webrtc.org/experiments/rtp-hdrext/playout-delay"

func selectedPlayout(extensions []webrtc.RTPHeaderExtensionParameter) uint8 {
	for _, e := range extensions {
		if e.URI == playoutURI && e.ID > 0 && e.ID < 15 {
			return uint8(e.ID)
		}
	}
	return 0
}

// Receiver reports use the 90 kHz video clock. FractionLost is an unsigned
// fraction with denominator 256. The playout extension is in 10 ms units.
func (s *mobileSession) observeReception(reports []rtcp.ReceptionReport) {
	if len(reports) == 0 {
		return
	}
	var bound uint32
	for _, report := range reports {
		if report.FractionLost >= 5 || report.Jitter >= 90*15 {
			bound = 8
			break
		}
		if report.FractionLost > 0 || report.Jitter >= 90*5 {
			bound = 3
		}
	}
	s.playoutBound.Store(bound)
}

var playoutPayloads = func() [9][]byte {
	var values [9][]byte
	for _, v := range []uint16{0, 3, 8} {
		values[v], _ = (rtp.PlayoutDelayExtension{MinDelay: 0, MaxDelay: v}).Marshal()
	}
	return values
}()

func (s *mobileSession) markPlayout(p *rtp.Packet) {
	if s.playoutID == 0 {
		return
	}
	// This extension is optional. A receiver which declines it continues
	// to use the standard WebRTC playback path.
	_ = p.Header.SetExtension(s.playoutID, playoutPayloads[s.playoutBound.Load()])
}
