package kr.local.alpharemote;

import android.hardware.display.VirtualDisplay;
import android.media.MediaCodec;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.view.Surface;

/** One instance per encoder, confined to its handler. Reuse the original display and consent. */
final class LiveFrameSource implements AutoCloseable {
    private final Handler handler;
    private final VirtualDisplay display;
    private final MediaCodec encoder;
    private final Surface surface;
    private final Runnable fail;
    private final FrameRefresh refresh=new FrameRefresh(SystemClock.elapsedRealtime());
    private final Runnable resume=this::reattach;
    private boolean closed, detached;

    LiveFrameSource(Handler handler, VirtualDisplay display, MediaCodec encoder, Surface surface, Runnable fail) {
        this.handler=handler;
        this.display=display;
        this.encoder=encoder;
        this.surface=surface;
        this.fail=fail;
    }

    void output() {refresh.frame(SystemClock.elapsedRealtime());}

    void poll(boolean needed) {
        if (closed || detached) return;
        try {
            switch(refresh.poll(SystemClock.elapsedRealtime(),needed)) {
                case NONE -> {}
                case SYNC -> requestSync();
                case REFRESH -> {
                    // Allow the compositor to apply the detach before reusing the
                    // surface. Otherwise both changes can coalesce into a no-op.
                    display.setSurface(null);
                    detached=true;
                    if (!handler.postDelayed(resume,80)) reattach();
                }
            }
        } catch (RuntimeException e) {close();fail.run();}
    }

    private void requestSync() {
        Bundle params=new Bundle();
        params.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME,0);
        encoder.setParameters(params);
    }

    private void reattach() {
        if (closed || !detached) return;
        try {
            requestSync();
            display.setSurface(surface);
            detached=false;
        } catch (RuntimeException e) {close();fail.run();}
    }

    @Override public void close() {
        closed=true;
        handler.removeCallbacks(resume);
    }
}
