package main

import (
	"testing"
	"time"
)

func TestDragCannotCrossSessionOrQueueOverflow(t *testing.T) {
	s := &mobileSession{}
	h := &host{active: true, control: true, viewer: s}
	h.enqueue(s, action{Kind: "down"})
	for i := 0; i < 120; i++ {
		h.enqueue(s, action{Kind: "move", X: float64(i) / 120})
	}
	if len(h.pending) != 2 || h.pending[1].X != 119.0/120 {
		t.Fatal("lost most recent movement")
	}
	h.cancelInput(&mobileSession{})
	if len(h.pending) != 2 {
		t.Fatal("a stale connection cancelled this drag")
	}
	for i := 0; i < 63; i++ {
		h.enqueue(s, action{Kind: "wheel"})
	}
	if len(h.pending) != 1 || h.pending[0].Kind != "cancel" {
		t.Fatal("overflow kept a press")
	}
	h.enqueue(s, action{Kind: "down"})
	h.cancelInput(s)
	if len(h.pending) != 1 || h.pending[0].Kind != "cancel" {
		t.Fatal("disconnect kept a press")
	}
}

func TestMobileFrameTimeline(t *testing.T) {
	var c frameClock
	origin := time.Now()
	for _, sample := range []struct {
		millis int
		ticks  uint32
	}{{0, 0}, {17, 1530}, {142, 11250}, {159, 1530}, {4159, 360000}, {4176, 1530}} {
		if delta := c.advance(origin.Add(time.Duration(sample.millis) * time.Millisecond)); delta != sample.ticks {
			t.Errorf("at %d ms advance=%d want=%d", sample.millis, delta, sample.ticks)
		}
	}
	if c.advance(origin.Add(4176*time.Millisecond)) == 0 {
		t.Error("back-to-back samples reused same timestamp")
	}
}

func TestVideoAcknowledgementKeepsNextDelta(t *testing.T) {
	s := new(mobileSession)
	if !s.videoFeedback("video-ready") || s.keyframe.Load() {
		t.Fatal("first frame acknowledgement stalled deltas")
	}
	if !s.videoFeedback("request-keyframe") || !s.keyframe.Load() {
		t.Fatal("recovery request lost")
	}
	if !s.videoFeedback("video-ready") || !s.keyframe.Load() {
		t.Fatal("acknowledgement erased pending recovery")
	}
	if s.videoFeedback("unrecognized") {
		t.Fatal("invalid feedback")
	}
}
