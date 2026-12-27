package main

import (
	"bytes"
	"context"
	"encoding/json"
	"encoding/pem"
	"fmt"
	"net/http/httptest"
	"net/url"
	"os"
	"os/exec"
	"strings"
	"testing"
	"time"
)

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
	dimensions := fmt.Sprintf("%dx%d", width, height)
	frame, err := exec.Command("ffmpeg", "-v", "error", "-f", "lavfi", "-i",
		"color=teal:s="+dimensions+":r=30", "-frames:v", "1", "-c:v", "libx264",
		"-profile:v", "baseline", "-tune", "zerolatency", "-g", "1", "-f", "h264", "-").Output()
	if err != nil || len(frame) < 128 {
		t.Fatal("cannot prepare video fixture")
	}
	for _, mode := range []string{"android-control", "android-view", "ios-view"} {
		t.Run(mode, func(t *testing.T) {
			control := mode == "android-control"
			h := testHost(t, control)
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
			ticker := time.NewTicker(time.Second / 30)
			defer ticker.Stop()
			go h.watchdog()
			down, up, home := false, false, false
			for {
				select {
				case <-ticker.C:
					h.sendVideo(frame, true)
					batch := h.take()
					if batch == "" {
						continue
					}
					var events []action
					if json.Unmarshal([]byte(batch), &events) != nil || !control {
						t.Fatal("unexpected input")
					}
					for _, event := range events {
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
					if h.current() != nil {
						t.Fatal("logout did not release viewer")
					}
					return
				}
			}
		})
	}
}
