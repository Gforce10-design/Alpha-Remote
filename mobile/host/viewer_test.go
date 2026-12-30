package main

import (
	"bytes"
	"context"
	"encoding/binary"
	"encoding/json"
	"encoding/pem"
	"fmt"
	"io"
	"net/http/httptest"
	"net/url"
	"os"
	"os/exec"
	"strings"
	"testing"
	"time"
)

type videoSample struct {
	payload []byte
	sync    bool
}

// Read only the deterministic, generated test pattern from AndroidVideoFixture.
// Preserve MediaCodec's access unit boundaries and key flags, including P frames.
func androidPattern(t testing.TB, path string) []videoSample {
	t.Helper()
	file, err := os.Open(path)
	if err != nil {
		t.Fatal("cannot open Android fixture")
	}
	defer file.Close()
	const limit = 32 << 20
	raw, err := io.ReadAll(io.LimitReader(file, limit+1))
	const magic = "ALPHA-TEST-AVC1"
	if err != nil || len(raw) > limit || !bytes.HasPrefix(raw, []byte(magic)) {
		t.Fatal("invalid Android fixture")
	}
	raw = raw[len(magic):]
	samples := make([]videoSample, 0, 90)
	for len(raw) >= 5 && len(samples) < 90 {
		size := binary.BigEndian.Uint32(raw)
		if size < 5 || size > 4<<20 || int(size) > len(raw)-5 || raw[4] > 1 {
			t.Fatal("invalid Android sample")
		}
		samples = append(samples, videoSample{raw[5 : 5+size], raw[4] == 1})
		raw = raw[5+size:]
	}
	if len(raw) != 0 || len(samples) != 90 || !samples[0].sync {
		t.Fatal("incomplete Android fixture")
	}
	return samples
}

// The mobile host sends an actual synthetic H.264 frame and receives normal
// viewer events. No real device, Tailscale account or screen permission is used.
// Set ALPHA_BROWSER_TEST=1 with ffmpeg, Node and Playwright installed.
func TestMobileViewer(t *testing.T) {
	if os.Getenv("ALPHA_BROWSER_TEST") != "1" {
		t.Skip("optional desktop or touch browser test")
	}
	width, height := 640, 360
	if os.Getenv("ALPHA_TABLET_STREAM") == "1" {
		width, height = 1920, 1200
	}
	interval := time.Second / 30
	var samples []videoSample
	if path := os.Getenv("ALPHA_ANDROID_TEST_STREAM"); path != "" {
		samples = androidPattern(t, path)
		width, height, interval = 1920, 1200, time.Second/60
	} else {
		frame, err := exec.Command("ffmpeg", "-v", "error", "-f", "lavfi", "-i",
			fmt.Sprintf("color=teal:s=%dx%d:r=30", width, height), "-frames:v", "1", "-c:v", "libx264",
			"-profile:v", "baseline", "-tune", "zerolatency", "-g", "1", "-f", "h264", "-").Output()
		if err != nil || len(frame) < 128 {
			t.Fatal("cannot prepare video fixture")
		}
		samples = []videoSample{{frame, true}}
	}
	dimensions := fmt.Sprintf("%dx%d", width, height)
	for _, mode := range []string{"android-control", "android-view", "ios-view"} {
		t.Run(mode, func(t *testing.T) {
			control := mode == "android-control"
			h := testHost(t, control)
			cadence := interval
			if control && os.Getenv("ALPHA_STANDBY_TEST") == "1" {
				h.standby = true
				cadence = 380 * time.Millisecond
			}
			h.platform = strings.Split(mode, "-")[0]
			h.owner = func(address string) bool { return address == "127.0.0.1" }
			h.dimensions(width, height)
			s := httptest.NewUnstartedServer(h)
			h.authority = s.Listener.Addr().String()
			s.StartTLS()
			defer s.Close()
			u, _ := url.Parse(s.URL)
			if u.Hostname() != "127.0.0.1" {
				t.Fatal("only a loopback origin is supported")
			}
			ctx, stop := context.WithTimeout(context.Background(), 36*time.Second)
			defer stop()
			cmd := exec.CommandContext(ctx, "node", "../../tests/e2e/mobile-host.mjs")
			if runner := os.Getenv("ALPHA_MAC_TEST_RUNNER"); runner != "" {
				cmd = exec.CommandContext(ctx, runner)
			}
			settings, _ := json.Marshal(map[string]string{
				"url": s.URL, "mode": mode, "dimensions": dimensions,
				"ca": string(pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: s.Certificate().Raw})),
			})
			cmd.Stdin = bytes.NewReader(settings)
			var output bytes.Buffer
			cmd.Stdout = &output
			if err := cmd.Start(); err != nil {
				t.Fatal("cannot start browser test")
			}
			completed := make(chan error, 1)
			go func() { completed <- cmd.Wait() }()
			ticker := time.NewTicker(cadence)
			defer ticker.Stop()
			go h.watchdog()
			down, up, home := false, false, false
			dragTest := control && os.Getenv("ALPHA_DESKTOP") != "1" && os.Getenv("ALPHA_MAC_TEST_RUNNER") == ""
			held, moved := false, false
			releases, drags, homes := 0, 0, 0
			popup := ""
			index := 0
			for {
				select {
				case <-ticker.C:
					if s := h.current(); s != nil && h.viewerActive() {
						if s.keyframe.Load() {
							index = 0
						}
						sample := samples[index]
						h.sendVideo(sample.payload, sample.sync)
						index = (index + 1) % len(samples)
					}
					batch := h.take()
					if batch == "" {
						continue
					}
					var events []action
					if json.Unmarshal([]byte(batch), &events) != nil || !control {
						t.Fatal("unexpected input")
					}
					for _, event := range events {
						if dragTest {
							switch event.Kind {
							case "down":
								if held {
									t.Fatal("duplicate press")
								}
								held, moved = true, false
							case "move":
								if held && !moved {
									moved = true
									drags++
									if drags == 1 {
										// The page waits for this message with its finger still down.
										h.notifyTouch(3)
									}
								}
							case "up":
								if !held {
									t.Fatal("extra release")
								}
								held = false
								releases++
								if releases == 1 {
									h.notifyTouch(1)
								}
							case "key":
								if event.Key == "Home" {
									homes++
								}
							case "window-begin":
								popup += "begin "
							case "window-move", "window-resize":
								if held || event.X <= 0 || event.Y <= 0 {
									t.Fatal("bad window direction")
								}
								popup += event.Kind + " "
								h.notifyTouch(6)
							}
						}
						down = down || event.Kind == "down"
						up = up || event.Kind == "up"
						home = home || (event.Kind == "key" && event.Key == "Home")
					}
				case err := <-completed:
					t.Log(strings.TrimSpace(output.String()))
					if err != nil {
						t.Fatal("browser fixture failed")
					}
					if control && !(down && up && home) {
						t.Fatalf("tap and home: down=%t up=%t home=%t", down, up, home)
					}
					if dragTest && (held || releases != 4 || drags != 2 || homes != 2) {
						t.Fatalf("precision input: held=%t releases=%d drags=%d home=%d", held, releases, drags, homes)
					}
					if dragTest && popup != "begin window-move begin window-resize " {
						t.Fatal("window commands did not arrive once, in order")
					}
					if h.current() != nil {
						t.Fatal("logout did not release viewer")
					}
					return
				}
			}
		})
	}
}
