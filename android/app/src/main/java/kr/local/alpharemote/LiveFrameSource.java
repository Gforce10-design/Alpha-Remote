package kr.local.alpharemote;

import android.hardware.display.VirtualDisplay;
import android.media.MediaCodec;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.view.Surface;
import java.util.function.BooleanSupplier;

/** One instance per encoder, confined to its handler. Reuse the original display and consent. */
final class LiveFrameSource implements AutoCloseable {
    private final Handler handler;
    private final VirtualDisplay display;
    private final MediaCodec encoder;
    private final Surface surface;
    private final Runnable fail;
    private final BooleanSupplier active;
    private final FrameRefresh refresh=new FrameRefresh(SystemClock.elapsedRealtime());
    private final Runnable resume=this::reattach;
    private boolean closed, watching;
    private boolean detached=true;

    // The virtual display must be created with a null surface. Keeping the
    // approved display alive lets another session resume without capturing
    // the intervening screen changes or reusing a projection token.
    LiveFrameSource(Handler handler, VirtualDisplay display, MediaCodec encoder, Surface surface,
                    BooleanSupplier active, Runnable fail) {
        this.handler=handler;
        this.display=display;
        this.encoder=encoder;
        this.surface=surface;
        this.active=active;
        this.fail=fail;
    }

    void output() {refresh.frame(SystemClock.elapsedRealtime());}

    boolean acceptsOutput() {return !closed && watching && !detached && active.getAsBoolean();}

    void poll(boolean needed) {
        if (closed) return;
        try {
            if (!active.getAsBoolean()) {
                if (watching) {
                    handler.removeCallbacks(resume);
                    if (!detached) display.setSurface(null);
                    detached=true;
                    watching=false;
                }
                return;
            }
            if (!watching) {
                watching=true;
                reattach();
                return;
            }
            if (detached) return;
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
            if (!active.getAsBoolean()) {
                watching=false;
                return;
            }
            requestSync();
            display.setSurface(surface);
            detached=false;
            refresh.frame(SystemClock.elapsedRealtime());
        } catch (RuntimeException e) {close();fail.run();}
    }

    @Override public void close() {
        closed=true;
        handler.removeCallbacks(resume);
    }
}
