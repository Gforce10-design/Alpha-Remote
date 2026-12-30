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
func TestPopupCommandIsOnlyABoundedRelativeChange(t *testing.T) {
	if first,ok:=decodeAction([]byte(`{"type":"window-begin"}`)); !ok || first.Kind!="window-begin" {t.Fatal("popup begin rejected")}
	for _, kind := range []string{"window-move", "window-resize"} {
		event, ok := decodeAction([]byte(`{"type":"` + kind + `","dx":-0.5,"dy":0.23}`))
		if !ok || event.X != -.5 || event.Y != .23 || event.Kind != kind {
			t.Fatal("wrong relative popup change")
		}
	}
	for _, payload := range []string{
		`{"type":"window-begin","dx":0.2}`,
		`{"type":"window-move","dx":0.3}`,
		`{"type":"window-move","dx":0.1,"dy":0.76}`,
		`{"type":"window-resize","dx":"0.1","dy":0.1}`,
		`{"type":"window-resize","dx":0,"dy":0}`,
		`{"type":"window-focus","dx":0.2,"dy":0.5}`,
		`{"type":"window-move","dx":5e400,"dy":0.01}`,
		`{"type":"window-move","dx":null,"dy":0.01}`,
	} {
		if _, ok := decodeAction([]byte(payload)); ok {
			t.Fatal("accepted unsupported popup action")
		}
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
