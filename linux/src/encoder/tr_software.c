#include "tr_encoder.h"
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <libswscale/swscale.h>
#include <x264.h>

typedef struct {
    x264_t *encoder;
    x264_picture_t picture;
    struct SwsContext *scale;
    tr_packet_cb submit;
    uint32_t width, height, fps;
    int64_t seq;
    void *user;
} software_h264;

static void configure_rate(x264_param_t *params, uint32_t bps) {
    int kbps = (int)(bps / 1000u);
    if (kbps < 150) kbps = 150;
    params->rc.i_rc_method = X264_RC_ABR;
    params->rc.i_bitrate = kbps;
    params->rc.i_vbv_max_bitrate = kbps;
    params->rc.i_vbv_buffer_size = kbps / 3;
}

void *alpha_h264_create(const tr_encoder_cfg_t *cfg, tr_packet_cb submit, void *user) {
    if (cfg->codec != TR_CODEC_H264 || !cfg->width || !cfg->height ||
        (cfg->width & 1) || (cfg->height & 1)) return NULL;
    software_h264 *s = calloc(1, sizeof(*s));
    if (!s) return NULL;
    s->user = user;
    s->submit = submit;
    s->width = cfg->width;
    s->height = cfg->height;
    s->fps = cfg->fps ? cfg->fps : 60;
    x264_param_t params;
    if (x264_param_default_preset(&params, "ultrafast", "zerolatency") < 0) goto fail;
    params.i_width = (int)s->width;
    params.i_height = (int)s->height;
    params.i_fps_num = s->fps;
    params.i_fps_den = 1;
    params.i_timebase_num = 1;
    params.i_timebase_den = s->fps;
    params.b_vfr_input = 0;
    params.i_keyint_max = (int)(s->fps * 2);
    params.i_log_level = X264_LOG_ERROR;
    params.b_repeat_headers = 1;
    params.b_annexb = 1;
    params.i_threads = 4;
    params.b_sliced_threads = 1;
    configure_rate(&params, cfg->bitrate_bps);
    if (x264_param_apply_profile(&params, "baseline") < 0) goto fail;
    if (x264_picture_alloc(&s->picture, X264_CSP_I420, (int)s->width, (int)s->height)) goto fail;
    s->encoder = x264_encoder_open(&params);
    if (!s->encoder) {
        x264_picture_clean(&s->picture);
        goto fail;
    }
    return s;
fail:
    free(s);
    return NULL;
}

int alpha_h264_encode(void *ctx, const tr_frame_t *frame, bool force_idr) {
    software_h264 *s = ctx;
    if (frame->is_dmabuf || !frame->shm_data || frame->stride < frame->width * 4u ||
        frame->shm_size < (size_t)frame->height * frame->stride) return -1;
    struct timespec before, after;
    clock_gettime(CLOCK_MONOTONIC, &before);
    enum AVPixelFormat fmt = AV_PIX_FMT_BGRA;
    if (frame->drm_format == 0x34324258u || frame->drm_format == 0x34324241u) fmt = AV_PIX_FMT_RGBA;
    s->scale = sws_getCachedContext(s->scale, frame->width, frame->height, fmt,
        s->width, s->height, AV_PIX_FMT_YUV420P, SWS_FAST_BILINEAR, NULL, NULL, NULL);
    if (!s->scale) return -1;
    const uint8_t *src[4] = {frame->shm_data};
    int stride[4] = {(int)frame->stride};
    if (frame->y_invert) {
        src[0] += (size_t)(frame->height-1)*frame->stride;
        stride[0] = -stride[0];
    }
    if (sws_scale(s->scale, src, stride, 0, frame->height, s->picture.img.plane,
                  s->picture.img.i_stride) <= 0) return -1;
    s->picture.i_pts = s->seq++;
    s->picture.i_type = force_idr ? X264_TYPE_IDR : X264_TYPE_AUTO;
    x264_nal_t *nals = NULL;
    int count = 0;
    x264_picture_t out;
    int size = x264_encoder_encode(s->encoder, &nals, &count, &s->picture, &out);
    if (size < 0) return -1;
    if (!size || !count) return 0;
    clock_gettime(CLOCK_MONOTONIC, &after);
    tr_encoded_pkt_t packet = { .data=nals[0].p_payload, .size=(size_t)size, .pts_us=frame->pts_us,
        .is_keyframe=out.b_keyframe != 0,
        .encode_ms=(after.tv_sec-before.tv_sec)*1000.0 + (after.tv_nsec-before.tv_nsec)/1e6 };
    s->submit(&packet,s->user);
    return 0;
}

int alpha_h264_rate(void *ctx, uint32_t bitrate) {
    software_h264 *s = ctx;
    x264_param_t params;
    x264_encoder_parameters(s->encoder, &params);
    configure_rate(&params,bitrate);
    return x264_encoder_reconfig(s->encoder, &params);
}

void alpha_h264_destroy(void *ctx) {
    software_h264 *s = ctx;
    x264_encoder_close(s->encoder);
    x264_picture_clean(&s->picture);
    sws_freeContext(s->scale);
    free(s);
}
