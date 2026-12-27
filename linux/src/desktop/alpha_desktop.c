#include <stdio.h>
#include "alpha_desktop.h"
#include "capture/tr_capture_internal.h"
#include <libportal/portal.h>
#include <gst/app/gstappsink.h>
#include <gst/video/video.h>
#include <X11/Xlib.h>
#include <X11/extensions/XTest.h>
#include <linux/input-event-codes.h>
#include <stdatomic.h>
#include <math.h>
#include <unistd.h>

static enum { NATIVE_HYPR, DESKTOP_X, DESKTOP_PORTAL } backend;
static XdpPortal *portal;
static XdpSession *session;
static guint stream_id;
static atomic_int width, height;
static atomic_bool live;
static bool starting;

static void session_closed(XdpSession *s, gpointer user) {
    (void)s; (void)user;
    atomic_store(&live, false);
    starting = false;
}
static void started(GObject *obj, GAsyncResult *result, gpointer user) {
    (void)user;
    starting = false;
    if (!xdp_session_start_finish(XDP_SESSION(obj), result, NULL)) return;
    XdpDeviceType required = XDP_DEVICE_POINTER | XDP_DEVICE_KEYBOARD;
    if ((xdp_session_get_devices(session) & required) != required) return;
    GVariant *streams = xdp_session_get_streams(session);
    if (!streams || g_variant_n_children(streams) != 1) return;
    GVariant *props = NULL;
    g_variant_get_child(streams, 0, "(u@a{sv})", &stream_id, &props);
    int w = 0, h = 0;
    g_variant_lookup(props, "size", "(ii)", &w, &h);
    g_variant_unref(props);
    if (w <= 0 || h <= 0) return;
    width = w;
    height = h;
    live = true;
}
static void created(GObject *obj, GAsyncResult *result, gpointer user) {
    (void)user;
    session = xdp_portal_create_remote_desktop_session_finish(XDP_PORTAL(obj),result,NULL);
    if (!session) { starting = false; return; }
    g_signal_connect(session,"closed",G_CALLBACK(session_closed),NULL);
    xdp_session_start(session,NULL,NULL,started,NULL);
}

bool alpha_desktop_open(void) {
    if (g_getenv("HYPRLAND_INSTANCE_SIGNATURE") && g_getenv("WAYLAND_DISPLAY")) {
        backend = NATIVE_HYPR;
        return true;
    }
    if (!gst_init_check(NULL,NULL,NULL)) return false;
    if (g_getenv("WAYLAND_DISPLAY")) {
        // Ask the local user before sharing. Do not fall back to XWayland on denial.
        backend = DESKTOP_PORTAL;
        portal = xdp_portal_new();
        if (!portal) return false;
        starting = true;
        xdp_portal_create_remote_desktop_session(portal, XDP_DEVICE_POINTER|XDP_DEVICE_KEYBOARD,
            XDP_OUTPUT_MONITOR, XDP_REMOTE_DESKTOP_FLAG_NONE, XDP_CURSOR_MODE_HIDDEN,
            NULL, created, NULL);
        while (starting) g_main_context_iteration(NULL, TRUE);
        if (!live) { alpha_desktop_close(); return false; }
        return true;
    }
    backend = DESKTOP_X;
    if (!getenv("DISPLAY")) return false;
    XInitThreads();
    Display *display = XOpenDisplay(NULL);
    if (!display) return false;
    width = DisplayWidth(display,DefaultScreen(display));
    height = DisplayHeight(display,DefaultScreen(display));
    int event, error, major, minor;
    live = XTestQueryExtension(display,&event,&error,&major,&minor) != 0;
    XCloseDisplay(display);
    return live;
}

bool alpha_desktop_active(void) { return backend == NATIVE_HYPR || atomic_load(&live); }
bool alpha_desktop_external(void) { return backend != NATIVE_HYPR; }
bool alpha_desktop_x11(void) { return backend == DESKTOP_X; }
void alpha_desktop_poll(void) {
    if (backend == DESKTOP_PORTAL) while (g_main_context_iteration(NULL,FALSE)) {}
}
void alpha_desktop_close(void) {
    live = false;
    if (session) xdp_session_close(session);
    g_clear_object(&session);
    g_clear_object(&portal);
}
int alpha_desktop_list(tr_display_t *out) {
    if (!live) return 0;
    memset(out, 0, sizeof *out);
    g_strlcpy(out->id, backend == DESKTOP_X ? "x11" : "portal", sizeof out->id);
    g_strlcpy(out->name, backend == DESKTOP_X ? "X11 Desktop" : "Shared Monitor", sizeof out->name);
    out->width = width;
    out->height = height;
    out->primary = true;
    out->refresh_hz = 60;
    out->scale = 1.0f;
    return 1;
}

// A one-sample queue keeps the newest frame under receiver or encoder pressure.
void *alpha_stream(void *arg) {
    tr_capture_t *cap = arg;
    int fd = -1;
    char source[224];
    if (backend == DESKTOP_PORTAL) {
        fd = xdp_session_open_pipewire_remote(session);
        if (fd < 0) return NULL;
        snprintf(source, sizeof source,"pipewiresrc fd=%d path=%u do-timestamp=true",fd,stream_id);
    } else {
        snprintf(source, sizeof source,"ximagesrc use-damage=false show-pointer=false ! video/x-raw,framerate=%d/1",
                 cap->target_fps > 120 ? 120 : cap->target_fps);
    }
    char *description = g_strdup_printf("%s ! videoconvert ! video/x-raw,format=BGRx ! "
        "appsink name=screen max-buffers=1 drop=true sync=false",source);
    GError *error = NULL;
    GstElement *pipeline = gst_parse_launch(description,&error);
    g_free(description);
    GstElement *sink = pipeline && !error ? gst_bin_get_by_name(GST_BIN(pipeline),"screen") : NULL;
    if (error) { g_error_free(error); error = NULL; }
    if (sink && gst_element_set_state(pipeline,GST_STATE_PLAYING) != GST_STATE_CHANGE_FAILURE) {
        gint64 prev = 0;
        GstSample *last = NULL;
        while (!atomic_load(&cap->stop_req) && live) {
            GstSample *sample = gst_app_sink_try_pull_sample(GST_APP_SINK(sink), 100*GST_MSECOND);
            if (!sample && gst_app_sink_is_eos(GST_APP_SINK(sink))) break;
            gint64 now = g_get_monotonic_time();
            bool settle = atomic_exchange(&cap->settle_req,false);
            if (sample) {
                if (last) gst_sample_unref(last);
                last = sample;
            } else if (!settle || !last) continue;
            if (!settle && now - prev < 900000 / cap->target_fps) continue;
            GstVideoInfo info;
            GstVideoFrame image;
            if (!gst_video_info_from_caps(&info,gst_sample_get_caps(last)) ||
                !gst_video_frame_map(&image,&info,gst_sample_get_buffer(last),GST_MAP_READ)) continue;
            if (backend == DESKTOP_X) { width = info.width; height = info.height; }
            tr_frame_t frame = {
                .width = (uint32_t)info.width, .height = (uint32_t)info.height,
                .stride = (uint32_t)GST_VIDEO_FRAME_PLANE_STRIDE(&image,0),
                .drm_format = 0x34325258u, .dmabuf_fd = -1,
                .shm_data = GST_VIDEO_FRAME_PLANE_DATA(&image,0), .shm_size = image.info.size,
                .is_settle = settle, .pts_us = now
            };
            if (frame.width && frame.height && frame.stride >= 4 * frame.width) {
                cap->on_frame(&frame,cap->userdata);
                prev = now;
            }
            gst_video_frame_unmap(&image);
        }
        if (last) gst_sample_unref(last);
    }
    if (pipeline) gst_element_set_state(pipeline,GST_STATE_NULL);
    if (sink) gst_object_unref(sink);
    if (pipeline) gst_object_unref(pipeline);
    if (fd >= 0) close(fd);
    return NULL;
}

typedef struct {
    Display *display;
    bool keys[248], buttons[5];
    double dx, dy;
} controls;

void *alpha_controls_new(void) {
    if (!live) return NULL;
    controls *c = calloc(1,sizeof *c);
    if (c && backend == DESKTOP_X) {
        c->display = XOpenDisplay(NULL);
        if (!c->display) { free(c); return NULL; }
    }
    return c;
}
void alpha_move(void *handle, double x, double y) {
    controls *c = handle;
    if (!c || !live || !isfinite(x) || !isfinite(y)) return;
    int px = (int)lround(fmax(0,fmin(1,x)) * (width-1));
    int py = (int)lround(fmax(0,fmin(1,y)) * (height-1));
    if (c->display) {
        XTestFakeMotionEvent(c->display, -1, px, py, CurrentTime);
        XFlush(c->display);
    } else xdp_session_pointer_position(session,stream_id,px,py);
}
void alpha_button(void *handle, uint32_t button, bool down) {
    controls *c = handle;
    if (!c || !live || button>=5 || c->buttons[button]==down) return;
    const unsigned int xbuttons[] = {1,2,3,8,9};
    const int buttons[] = {BTN_LEFT, BTN_MIDDLE, BTN_RIGHT, BTN_SIDE, BTN_EXTRA};
    c->buttons[button] = down;
    if (c->display) {
        XTestFakeButtonEvent(c->display,xbuttons[button],down,CurrentTime);
        XFlush(c->display);
    } else xdp_session_pointer_button(session,buttons[button],down?XDP_BUTTON_PRESSED:XDP_BUTTON_RELEASED);
}
static void steps(Display *d, double *delta, int negative, int positive) {
    for (int i = 0; i < 16 && fabs(*delta) >= 40; ++i) {
        int key = *delta < 0 ? negative : positive;
        XTestFakeButtonEvent(d,key,True,CurrentTime);
        XTestFakeButtonEvent(d,key,False,CurrentTime);
        *delta += *delta < 0 ? 40 : -40;
    }
    *delta = fmod(*delta,40);
}
void alpha_scroll(void *handle,double dx,double dy) {
    controls *c = handle;
    if (!c || !live || !isfinite(dx) || !isfinite(dy)) return;
    if (!c->display) { xdp_session_pointer_axis(session,true,dx,dy); return; }
    c->dx+=dx; c->dy+=dy;
    steps(c->display,&c->dy,4,5);
    steps(c->display,&c->dx,6,7);
    XFlush(c->display);
}
void alpha_key(void *handle,uint32_t key,bool down) {
    controls *c = handle;
    if (!c || !live || !key || key>=248 || (!down && !c->keys[key])) return;
    c->keys[key]=down;
    if (c->display) {
        XTestFakeKeyEvent(c->display,key+8,down,CurrentTime);
        XFlush(c->display);
    } else xdp_session_keyboard_key(session,false,(int)key,down?XDP_KEY_PRESSED:XDP_KEY_RELEASED);
}
void alpha_controls_release(void *handle) {
    controls *c = handle;
    if (!c) return;
    for (unsigned i=0;i<5;i++) if (c->buttons[i]) alpha_button(c,i,false);
    for (unsigned i=1;i<248;i++) if (c->keys[i]) alpha_key(c,i,false);
}
void alpha_controls_close(void *handle) {
    controls *c = handle;
    if (!c) return;
    alpha_controls_release(c);
    if (c->display) XCloseDisplay(c->display);
    free(c);
}
