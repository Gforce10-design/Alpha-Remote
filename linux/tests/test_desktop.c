// This executable is run only inside an isolated Xvfb server by CTest.
#include "desktop/alpha_desktop.h"
#include "capture/tr_capture_internal.h"
#include "tr_encoder.h"
#include <X11/Xlib.h>
#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>

extern void *alpha_h264_create(const tr_encoder_cfg_t *, tr_packet_cb, void *);
extern int alpha_h264_encode(void *, const tr_frame_t *, bool);
extern int alpha_h264_rate(void *, uint32_t);
extern void alpha_h264_destroy(void *);
static atomic_int frames, keys, failures;
static void *encoder;
static void packet(const tr_encoded_pkt_t *pkt, void *user) {
    (void)user;
    if (pkt->size<4 || !pkt->data || pkt->data[0] || pkt->data[1] ||
        (pkt->data[2]!=1 && pkt->data[3]!=1)) failures++;
    if (pkt->is_keyframe) keys++;
    frames++;
}
static void image(const tr_frame_t *frame, void *user) {
    (void)user;
    if (frame->width!=800 || frame->height!=600) failures++;
    if (frames==4 && alpha_h264_rate(encoder,2000000)!=0) failures++;
    if (alpha_h264_encode(encoder,frame,frames==0 || frames==8)) failures++;
}
int main(void) {
    if (!getenv("ALPHA_TEST_ISOLATED") || getenv("WAYLAND_DISPLAY")) return 2;
    if (!alpha_desktop_open() || !alpha_desktop_x11()) return 3;
    tr_display_t display;
    if (alpha_desktop_list(&display)!=1 || display.width!=800 || display.height!=600) return 4;
    tr_encoder_cfg_t cfg = {.codec=TR_CODEC_H264,.width=640,.height=480,.fps=30,.bitrate_bps=3000000};
    encoder = alpha_h264_create(&cfg,packet,NULL);
    if (!encoder) return 5;
    tr_capture_t cap = {.target_fps=30,.on_frame=image};
    atomic_init(&cap.stop_req,false);
    atomic_init(&cap.settle_req,false);
    if (pthread_create(&cap.thread,NULL,alpha_stream,&cap)) return 6;
    Display *probe = XOpenDisplay(NULL);
    if (!probe) return 7;
    Window root = DefaultRootWindow(probe), parent, child;
    GC pen = XCreateGC(probe,root,0,NULL);
    XSetForeground(probe,pen,WhitePixel(probe,0));
    for (int i=0; i<200 && frames<15; ++i) {
        XFillRectangle(probe,root,pen,i*2,i*2,100,100);
        XFlush(probe);
        usleep(50000);
    }
    void *controls = alpha_controls_new();
    if (!controls) return 8;
    alpha_move(controls,0.5,0.5);
    alpha_button(controls,0,true);
    alpha_key(controls,42,true);
    int x=0, y=0, wx=0, wy=0;
    unsigned state=0;
    usleep(50000);
    XQueryPointer(probe,root,&parent,&child,&x,&y,&wx,&wy,&state);
    if (x!=400 || y!=300 || !(state & Button1Mask) || !(state & ShiftMask)) failures++;
    alpha_controls_release(controls);
    usleep(50000);
    XQueryPointer(probe,root,&parent,&child,&x,&y,&wx,&wy,&state);
    if (state & (ShiftMask|Button1Mask)) failures++;
    alpha_controls_close(controls);
    cap.stop_req = true;
    pthread_join(cap.thread,NULL);
    XFreeGC(probe,pen);
    XCloseDisplay(probe);
    alpha_h264_destroy(encoder);
    alpha_desktop_close();
    printf("X11 800x600, H264 640x480, frames=%d keyframes=%d failures=%d\n", frames,keys,failures);
    return frames>=15 && keys>=2 && !failures?0:9;
}
