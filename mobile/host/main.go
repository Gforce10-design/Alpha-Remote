// Alpha Remote: visible, user-initiated foreground sharing only.
package main

/*
#include <stdlib.h>
*/
import "C"
import (
	"context"
	"crypto/tls"
	"io"
	"log"
	"net/url"
	"os"
	"strings"
	"sync"
	"time"
	"unsafe"

	"github.com/pion/webrtc/v4"
	"tailscale.com/ipn/ipnstate"
	"tailscale.com/tsnet"
)

type instance struct {
	sync.Mutex
	net         *tsnet.Server
	platform    string
	identity    deviceIdentity
	state       *ipnstate.Status
	certificate *tls.Certificate
	link        string
	phase       string
	share       *host
	cancel      context.CancelFunc
	ctx         context.Context
	// Only accessed under lifecycle. A directory reader never runs d.start or requests a certificate.
	directoryOnly  bool
	directoryTimer *time.Timer
}

var lifecycle sync.Mutex
var device *instance

func main() {}
func currentInstance() *instance {
	lifecycle.Lock()
	defer lifecycle.Unlock()
	if device != nil && device.directoryOnly {
		return nil
	}
	return device
}
func discard(string, ...any) {}

//export AlphaPrepare
func AlphaPrepare(dir, kind *C.char) {
	platform := C.GoString(kind)
	if platform != "android" && platform != "ios" {
		return
	}
	lifecycle.Lock()
	defer lifecycle.Unlock()
	d := mobileNode(C.GoString(dir), platform)
	if d == nil || !d.directoryOnly {
		return
	}
	if d.directoryTimer != nil {
		d.directoryTimer.Stop()
		d.directoryTimer = nil
	}
	d.directoryOnly = false
	go d.start(d.ctx)
}

// Caller holds lifecycle. Listing and sharing use one registration, never two
// servers reading the same application's private state.
func mobileNode(private, platform string) *instance {
	if device != nil {
		if device.platform != platform || device.net.Dir != private {
			return nil
		}
		return device
	}
	if private == "" || os.MkdirAll(private, 0700) != nil {
		return nil
	}
	log.SetOutput(io.Discard)
	os.Setenv("TS_NO_LOGS_NO_SUPPORT", "true")
	// In an Android app HOME and TMPDIR can both be absent and the working
	// directory can be /. tsnet initializes its local support directory even
	// with log uploads disabled. Keep it within the app's private state.
	if os.Setenv("TS_LOGS_DIR", private) != nil {
		return nil
	}
	ctx, cancel := context.WithCancel(context.Background())
	name := "alpha-" + platform
	d := &instance{net: &tsnet.Server{Hostname: name, Dir: private, Logf: discard, UserLogf: discard},
		phase: "starting", platform: platform, cancel: cancel, ctx: ctx, directoryOnly: true}
	device = d
	return d
}

func (d *instance) start(ctx context.Context) {
	client, err := d.net.LocalClient()
	if err != nil {
		d.Lock()
		d.phase = "error"
		d.Unlock()
		return
	}
	for ctx.Err() == nil {
		result, err := client.Status(ctx)
		if ctx.Err() != nil {
			return
		}
		if err == nil {
			d.Lock()
			if result.BackendState == "Running" && result.Self != nil && result.Self.Online {
				d.link = ""
				name, failure := certificateName(result)
				if failure != "" {
					d.phase = failure
					d.Unlock()
					return
				}
				d.phase = "certifying"
				d.Unlock()
				certificate, phase := verifiedCertificate(ctx, selfCertificate{d.net, name}, name, nil)
				d.Lock()
				if ctx.Err() == nil {
					if phase == "ready" {
						d.state = result
						d.certificate = certificate
					}
					d.phase = phase
				}
				d.Unlock()
				return
			}
			if u, e := url.Parse(result.AuthURL); e == nil && u.Scheme == "https" && u.Host == "login.tailscale.com" && u.User == nil {
				d.link = result.AuthURL
				d.phase = "login"
			}
			d.Unlock()
		}
		select {
		case <-ctx.Done():
			return
		case <-time.After(time.Second):
		}
	}
}

//export AlphaPhase
func AlphaPhase() *C.char {
	d := currentInstance()
	if d == nil {
		return C.CString("off")
	}
	d.Lock()
	defer d.Unlock()
	if d.share.viewerActive() {
		return C.CString("connected")
	}
	return C.CString(d.phase)
}

//export AlphaLink
func AlphaLink() *C.char {
	d := currentInstance()
	if d == nil {
		return C.CString("")
	}
	d.Lock()
	defer d.Unlock()
	if d.phase == "login" {
		return C.CString(d.link)
	}
	if d.state != nil && d.state.Self != nil {
		return C.CString("https://" + strings.TrimSuffix(d.state.Self.DNSName, ".") + ":7443")
	}
	return C.CString("")
}

// Display metadata is independent of the Tailscale node name and certificate.
// Only an explicit display label and the form factor are provided by native UI.
//
//export AlphaIdentity
func AlphaIdentity(data unsafe.Pointer, length, tablet C.int) {
	d := currentInstance()
	if d == nil || data == nil || length < 1 || length > 384 {
		return
	}
	label := string(C.GoBytes(data, length))
	d.Lock()
	defer d.Unlock()
	if d.share == nil {
		d.identity = mobileIdentity(label, tablet != 0)
	}
}

//export AlphaPasswordRecord
func AlphaPasswordRecord(value unsafe.Pointer, length C.int, out unsafe.Pointer, capacity C.int) C.int {
	if value == nil || out == nil || length < 8 || length > 1024 || int(capacity) < maxRecordSize {
		return 0
	}
	record := passwordRecord(unsafe.Slice((*byte)(value), int(length)))
	defer clear(record)
	if len(record) == 0 {
		return 0
	}
	copy(unsafe.Slice((*byte)(out), int(capacity)), record)
	return C.int(len(record))
}

//export AlphaShare
func AlphaShare(data unsafe.Pointer, length, w, h, control C.int) C.int {
	if data == nil || length < 8 || length > 1024 {
		return 0
	}
	record := passwordRecord(unsafe.Slice((*byte)(data), int(length)))
	defer clear(record)
	return startVerifiedShare(record, w, h, control, false)
}

//export AlphaShareRecord
func AlphaShareRecord(data unsafe.Pointer, length, w, h, control C.int) C.int {
	if data == nil || length <= 0 || int(length) >= maxRecordSize {
		return 0
	}
	record := C.GoBytes(data, length)
	defer clear(record)
	return startVerifiedShare(record, w, h, control, false)
}

//export AlphaStandbyRecord
func AlphaStandbyRecord(data unsafe.Pointer, length, w, h C.int) C.int {
	if data == nil || length <= 0 || int(length) >= maxRecordSize {
		return 0
	}
	record := C.GoBytes(data, length)
	defer clear(record)
	return startVerifiedShare(record, w, h, 1, true)
}

//export AlphaStandbyState
func AlphaStandbyState(reason C.int) { sharedHost().standbyState(int(reason)) }

//export AlphaStandbyViewer
func AlphaStandbyViewer() C.longlong { return C.longlong(sharedHost().standbyViewer()) }

func startVerifiedShare(record []byte, w, h, control C.int, standby bool) C.int {
	d := currentInstance()
	if d == nil || len(record) == 0 {
		return 0
	}
	d.Lock()
	defer d.Unlock()
	if d.phase != "ready" || d.share != nil {
		return 0
	}
	share, err := newHostFromRecord(d.net, d.state, d.certificate, d.platform, d.identity, record, int(w), int(h), control != 0, standby)
	if err != nil {
		return 0
	}
	d.share = share
	d.phase = "sharing"
	return 1
}
func sharedHost() *host {
	d := currentInstance()
	if d == nil {
		return nil
	}
	d.Lock()
	defer d.Unlock()
	return d.share
}

//export AlphaFrame
func AlphaFrame(data unsafe.Pointer, length, w, height, key C.int) {
	if length <= 0 || length > 16*1024*1024 || data == nil {
		return
	}
	h := sharedHost()
	if h == nil {
		return
	}
	h.dimensions(int(w), int(height))
	if s := h.current(); s != nil && s.connected.Load() {
		h.sendVideo(C.GoBytes(data, length), key != 0)
	}
}

//export AlphaViewerActive
func AlphaViewerActive() C.int {
	if sharedHost().viewerActive() {
		return 1
	}
	return 0
}

//export AlphaVideoSize
func AlphaVideoSize(width, height C.int) {
	if h := sharedHost(); h != nil && width > 0 && height > 0 {
		h.dimensions(int(width), int(height))
	}
}

//export AlphaNeedsKeyframe
func AlphaNeedsKeyframe() C.int {
	if h := sharedHost(); h != nil {
		if s := h.current(); s != nil && s.connected.Load() && s.keyframe.Load() {
			return 1
		}
	}
	return 0
}

//export AlphaActions
func AlphaActions() *C.char {
	if h := sharedHost(); h != nil {
		return C.CString(h.take())
	}
	return C.CString("")
}

//export AlphaStop
func AlphaStop() {
	lifecycle.Lock()
	defer lifecycle.Unlock()
	if device == nil || device.directoryOnly {
		return
	}
	stopNode()
}

func stopNode() {
	d := device
	device = nil
	if d.directoryTimer != nil {
		d.directoryTimer.Stop()
		d.directoryTimer = nil
	}
	d.cancel()
	d.Lock()
	if d.share != nil {
		d.share.close()
	}
	d.share = nil
	d.certificate = nil
	d.link = ""
	d.Unlock()
	_ = d.net.Close()
}

// Only enumerated status messages go to the current authenticated input
// channel. No foreground package name, window details or gesture data.
//
//export AlphaInputNotice
func AlphaInputNotice(reason C.int) {
	sharedHost().notifyTouch(int(reason))
}

func (h *host) notifyTouch(reason int) {
	if h == nil || !h.control {
		return
	}
	s := h.current()
	if s == nil || !s.connected.Load() || !h.owns(s) {
		return
	}
	var msg string
	switch reason {
	case 1:
		msg = "alpha-touch-blocked"
	case 2:
		msg = "alpha-share-front"
	case 3:
		msg = "alpha-drag-interrupted"
	case 4:
		msg = "alpha-touch-held"
	case 5:
		msg = "alpha-window-unavailable"
	case 6:
		msg = "alpha-window-finished"
	case 7:
		msg = "alpha-window-unchanged"
	case 8:
		msg = "alpha-window-interrupted"
	default:
		return
	}
	channel := s.controlChannel.Load()
	if channel != nil && channel.ReadyState() == webrtc.DataChannelStateOpen && channel.BufferedAmount() < 4096 {
		_ = channel.SendText(msg)
	}
}
