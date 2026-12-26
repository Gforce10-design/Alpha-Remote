// Local, synthetic video peer for mobile-safari.py. No screen or OS input API.
// Accept only the six expected input frames in memory. Report pass/fail only.
#include "tailrtc.h"
#include <stdatomic.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>
#include <time.h>

static atomic_int connected, matches;
static void ready(void *unused) { atomic_store(&connected, 1); }

static void receive(void *unused, const uint8_t *data, size_t size) {
    if (size < 4 || (data[0] != 5 && data[0] != 6)) return;
    static const char *keys[] = {"MetaLeft", "ShiftLeft", "Digit4", "Digit4", "ShiftLeft", "MetaLeft"};
    static const int mods[] = {8,9,9,9,8,0};
    int n = atomic_load(&matches);
    if (n < 0 || n >= 6 || data[0] != (n < 3 ? 5 : 6) || data[1] != mods[n] || data[2] != 0 ||
        data[3] != strlen(keys[n]) || size != 4 + strlen(keys[n]) ||
        memcmp(data + 4, keys[n], size - 4)) {
        atomic_store(&matches, -1);
    } else {
        atomic_store(&matches, n + 1);
        if (n == 5) {
            puts("MATCH");
            fflush(stdout);
        }
    }
}

int main(int argc, char **argv) {
    if (argc != 2) return 1;
    FILE *file = fopen(argv[1], "rb");
    if (!file) return 2;
    uint8_t image[65536];
    size_t length = fread(image, 1, sizeof image, file);
    fclose(file);
    if (!length || length == sizeof image) return 3;
    char sdp[65536] = {0}, answer[65536] = {0};
    if (!fread(sdp, 1, sizeof sdp - 1, stdin)) return 4;
    const char *ips[] = {"127.0.0.1"};
    tailrtc_config_t cfg = { .on_connected = ready, .on_datachannel_message = receive };
    tailrtc_t *rtc = tailrtc_create(&cfg);
    if (!rtc || tailrtc_handle_offer(rtc, sdp, ips, 1, answer, sizeof answer) < 0) return 5;
    printf("%sEND\n", answer);
    fflush(stdout);
    for (int i = 0; i < 800 && !atomic_load(&connected); ++i) usleep(10000);
    if (!atomic_load(&connected)) return 6;
    tailrtc_video_frame_t frame = {
        .codec = TAILRTC_CODEC_H264, .data = image, .len = length, .is_keyframe = 1
    };
    // Use an absolute schedule. macOS may coalesce individual usleep calls.
    const uint64_t epoch = clock_gettime_nsec_np(CLOCK_MONOTONIC);
    for (int i = 0; i < 600; ++i) {
        frame.rtp_timestamp_90khz = 2000000u + 1500u * i;
        if (tailrtc_send_video_frame_ex(rtc, &frame) <= 0) break;
        const uint64_t next = epoch + (i + 1) * 1000000000ull / 60;
        const uint64_t now = clock_gettime_nsec_np(CLOCK_MONOTONIC);
        if (now < next) usleep((useconds_t)((next - now) / 1000));
    }
    tailrtc_destroy(rtc);
    return atomic_load(&matches) == 6 ? 0 : 7;
}
