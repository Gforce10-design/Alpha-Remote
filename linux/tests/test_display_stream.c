// Only for an empty Xvfb display created for this test. No desktop session,
// external listener or user input is required. Output is a moving test pattern.
#include "desktop/alpha_desktop.h"
#include "capture/tr_capture_internal.h"
#include "tr_encoder.h"
#include <X11/Xlib.h>
#include <inttypes.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <time.h>
#include <unistd.h>

extern void *alpha_h264_create(const tr_encoder_cfg_t *, tr_packet_cb, void *);
extern int alpha_h264_encode(void *, const tr_frame_t *, bool);
extern int alpha_h264_rate(void *, uint32_t);
extern void alpha_h264_destroy(void *);

static int width, height, rate;
static int64_t first, last;
static unsigned frames, keys, errors;
static double encode_ms;
static void *encoder;
static FILE *pattern;

static int64_t elapsed(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (int64_t)t.tv_sec * 1000000 + t.tv_nsec / 1000;
}
static void accept_frame(const tr_encoded_pkt_t *packet, void *user) {
    (void)user;
    if (!frames) first = packet->pts_us;
    else if (packet->pts_us <= last) ++errors;
    last = packet->pts_us;
    if (packet->is_keyframe) ++keys;
    if (!packet->data || packet->size == 0 ||
        fwrite(packet->data, 1, packet->size, pattern) != packet->size) ++errors;
    encode_ms += packet->encode_ms;
    ++frames;
}
static void capture(const tr_frame_t *raw, void *user) {
    (void)user;
    if (raw->width != (unsigned)width || raw->height != (unsigned)height) {
        ++errors;
        return;
    }
    if (frames == 20 && alpha_h264_rate(encoder, 5000000) != 0) ++errors;
    if (alpha_h264_encode(encoder, raw, frames == 0 || frames == 25) != 0) ++errors;
}
int main(int argc, char **argv) {
    if (argc != 4 || !getenv("ALPHA_TEST_ISOLATED") ||
        strcmp(getenv("ALPHA_TEST_ISOLATED"), "yes") || getenv("WAYLAND_DISPLAY") ||
        !getenv("DISPLAY") || getenv("DISPLAY")[0] != ':') return 2;
    width = atoi(argv[1]);
    height = atoi(argv[2]);
    rate = atoi(argv[3]);
    if (width<640 || height<360 || width>3840 || height>2160 || rate<24 || rate>120) return 3;
    if (!alpha_desktop_open() || !alpha_desktop_x11()) return 4;
    Display *dpy = XOpenDisplay(NULL);
    if (!dpy || DisplayWidth(dpy,0)!=width || DisplayHeight(dpy,0)!=height) return 5;
    Window root=DefaultRootWindow(dpy), r, p, *children=NULL;
    unsigned count=0;
    if (!XQueryTree(dpy,root,&r,&p,&children,&count) || count) return 6;
    if (children) XFree(children);
    pattern=fopen("synthetic.h264","wbx");
    if (!pattern) return 7;
    GC pen=XCreateGC(dpy,root,0,NULL);
    XSetForeground(dpy,pen,0x173450);
    XFillRectangle(dpy,root,pen,0,0,width,height);
    XSync(dpy,False);
    tr_encoder_cfg_t cfg={.codec=TR_CODEC_H264,.width=width,.height=height,
                          .fps=rate,.bitrate_bps=8500000};
    encoder=alpha_h264_create(&cfg,accept_frame,NULL);
    if (!encoder) return 8;
    tr_capture_t cap={.target_fps=rate,.on_frame=capture};
    atomic_init(&cap.stop_req, false);
    atomic_init(&cap.settle_req, false);
    if (pthread_create(&cap.thread,NULL,alpha_stream,&cap)) return 9;
    int64_t begin=elapsed();
    for (unsigned i=0;elapsed()-begin<4500000;i++) {
        XSetForeground(dpy,pen,0x173450);
        XFillRectangle(dpy,root,pen,0,0,width,height);
        XSetForeground(dpy,pen,0x4FE7BD);
        XFillRectangle(dpy,root,pen,(i*11)%(width-128),height/4,128,height/2);
        XSetForeground(dpy,pen,0xDAE6FF);
        XFillRectangle(dpy,root,pen,width/4,(i*5)%(height-32),width/2,32);
        XFlush(dpy);
        usleep(7000);
    }
    cap.stop_req=true;
    pthread_join(cap.thread,NULL);
    XFreeGC(dpy,pen);
    XCloseDisplay(dpy);
    alpha_h264_destroy(encoder);
    alpha_desktop_close();
    if (fclose(pattern)!=0 || frames<30 || last<=first) return 10;
    printf("width=%d height=%d target=%d frames=%u keyframes=%u elapsed_us=%" PRId64
           " fps=%.2f encode_ms=%.3f failures=%u\n",width,height,rate,frames,keys,
           last-first,(frames-1)*1000000.0/(last-first),encode_ms/frames,errors);
    return errors || keys < 2;
}
