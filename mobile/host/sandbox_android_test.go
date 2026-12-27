//go:build android && integration && alphatest

package main

import (
	"flag"
	"os"
	"path/filepath"
	"testing"
)

// In a JNI test library there is no standalone test main. Use a single
// testing.TB invocation for the same integration test and its cleanup hooks.
func init() {
	runAndroidTest = func() int {
		testing.Init()
		if flag.CommandLine.Parse([]string{"-test.benchtime=1x"}) != nil {
			return -4
		}
		calls, completed := 0, false
		result := testing.Benchmark(func(b *testing.B) {
			calls++
			b.Setenv("ALPHA_ANDROID_TEST_STREAM", filepath.Join(os.TempDir(), "AlphaSynthetic.avc"))
			privateNetworkRoundTrip(b)
			completed = !b.Failed() && !b.Skipped()
		})
		if completed && calls == 1 && result.N == 1 {
			return 1
		}
		return 0
	}
}
