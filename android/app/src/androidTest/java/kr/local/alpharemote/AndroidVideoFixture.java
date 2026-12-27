package kr.local.alpharemote;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Surface;
import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;

/**
 * Test APK only. A private GLES surface feeds a moving rectangle to the
 * Android AVC encoder. No display mirroring, MediaProjection or user input.
 */
final class AndroidVideoFixture {
    private static final int WIDTH = 1920, HEIGHT = 1200, FPS = 60, COUNT = 90;
    private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
    private byte[] config;
    private int frames, syncFrames;
    private boolean onDemand;

    static String render(Context context) throws Exception {
        File root = context.getExternalFilesDir(null);
        if (root == null) throw new IllegalStateException("no test output directory");
        return new AndroidVideoFixture().create(new File(root, "AlphaSynthetic.avc"));
    }

    String create(File file) throws Exception {
        // Mirror ScreenShareService.resize for a landscape Galaxy Tab.
        MediaFormat fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, WIDTH, HEIGHT);
        fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, Math.max(2000000, WIDTH * HEIGHT * 4));
        fmt.setInteger(MediaFormat.KEY_FRAME_RATE, FPS);
        fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        fmt.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline);
        if (Build.VERSION.SDK_INT >= 29) fmt.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
        MediaCodec encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        Surface surface = null;
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(file)))) {
            encoder.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            surface = encoder.createInputSurface();
            encoder.start();
            out.writeBytes("ALPHA-TEST-AVC1");
            draw(encoder, surface, out);
            encoder.signalEndOfInputStream();
            drain(encoder, out, true);
            if (frames != COUNT || syncFrames < 2 || !onDemand)
                throw new AssertionError("frames=" + frames + " sync=" + syncFrames + " requested=" + onDemand);
            return "PASS - " + encoder.getName() + " " + WIDTH + "x" + HEIGHT + " frames=" + frames
                + " sync=" + syncFrames + " requested=" + onDemand;
        } finally {
            encoder.release();
            if (surface != null) surface.release();
        }
    }

    private static void require(boolean ok, String phase) {
        if (!ok) throw new AssertionError("EGL " + phase);
    }

    private void draw(MediaCodec encoder, Surface surface, DataOutputStream out) throws Exception {
        EGLDisplay display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        require(display != EGL14.EGL_NO_DISPLAY, "display");
        require(EGL14.eglInitialize(display, null, 0, null, 0), "initialize");
        EGLContext context = EGL14.EGL_NO_CONTEXT;
        EGLSurface window = EGL14.EGL_NO_SURFACE;
        try {
            int[] attrs = {
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGLExt.EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE
            };
            EGLConfig[] options = new EGLConfig[1];
            int[] count = new int[1];
            require(EGL14.eglChooseConfig(display, attrs, 0, options, 0, 1, count, 0) && count[0] > 0, "config");
            context = EGL14.eglCreateContext(display, options[0], EGL14.EGL_NO_CONTEXT,
                new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
            require(context != EGL14.EGL_NO_CONTEXT, "context");
            window = EGL14.eglCreateWindowSurface(display, options[0], surface, new int[]{EGL14.EGL_NONE}, 0);
            require(window != EGL14.EGL_NO_SURFACE, "surface");
            require(EGL14.eglMakeCurrent(display, window, window, context), "current");
            long start = SystemClock.elapsedRealtime();
            for (int i = 0; i < COUNT; i++) {
                long delay = start + 1000L * i / FPS - SystemClock.elapsedRealtime();
                if (delay > 0) SystemClock.sleep(delay);
                drain(encoder, out, false);
                if (i == 30) {
                    Bundle request = new Bundle();
                    request.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
                    encoder.setParameters(request);
                }
                GLES20.glDisable(GLES20.GL_SCISSOR_TEST);
                GLES20.glClearColor(0.05f, 0.17f, 0.39f, 1f);
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
                GLES20.glEnable(GLES20.GL_SCISSOR_TEST);
                GLES20.glScissor(64 + i * 17, HEIGHT / 4, 256, HEIGHT / 2);
                GLES20.glClearColor(0.98f, 0.76f, 0.32f, 1f);
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
                require(EGLExt.eglPresentationTimeANDROID(display, window, 1000000000L * (i + 1) / FPS), "time");
                require(EGL14.eglSwapBuffers(display, window), "swap");
            }
        } finally {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window);
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context);
            EGL14.eglReleaseThread();
            EGL14.eglTerminate(display);
        }
    }

    // Same access unit layout as the service. The test envelope preserves
    // sample boundaries and key flags for the Go WebRTC sender.
    private void drain(MediaCodec encoder, DataOutputStream out, boolean last) throws Exception {
        long until = SystemClock.elapsedRealtime() + 10000;
        while (SystemClock.elapsedRealtime() < until) {
            int i = encoder.dequeueOutputBuffer(info, last ? 20000 : 0);
            if (i == MediaCodec.INFO_TRY_AGAIN_LATER && !last) return;
            if (i < 0) continue;
            try {
                if (info.size > 0) {
                    ByteBuffer data = encoder.getOutputBuffer(i);
                    if (data == null) throw new AssertionError("missing sample");
                    data.position(info.offset);
                    data.limit(info.offset + info.size);
                    byte[] sample = new byte[info.size];
                    data.get(sample);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                        config = sample;
                    } else {
                        boolean sync = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
                        if (frames == 0 && !sync) throw new AssertionError("missing initial keyframe");
                        if (sync && config == null) throw new AssertionError("missing codec configuration");
                        out.writeInt(sample.length + (sync ? config.length : 0));
                        out.writeBoolean(sync);
                        if (sync) {
                            out.write(config);
                            syncFrames++;
                            if (frames >= 26 && frames <= 36) onDemand = true;
                        }
                        out.write(sample);
                        frames++;
                    }
                }
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return;
            } finally {
                encoder.releaseOutputBuffer(i, false);
            }
        }
        throw new AssertionError("encoder timeout");
    }
}
