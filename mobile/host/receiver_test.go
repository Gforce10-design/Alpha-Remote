package main

import (
	"testing"
	"time"
)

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
