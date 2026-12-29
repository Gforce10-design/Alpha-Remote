package kr.local.alpharemote;

/** Encoder-thread timestamps only. Never retain a screen buffer or a frame. */
final class FrameRefresh {
    enum Action { NONE, SYNC, REFRESH }
    private long lastOutput, nextRefresh, nextSync;

    FrameRefresh(long now) { lastOutput=now; }

    void frame(long now) { lastOutput=now; }

    Action poll(long now, boolean needsKeyframe) {
        if (!needsKeyframe) {
            nextSync=0;
            return Action.NONE;
        }
        // A sync request can only affect an input buffer. A static display
        // might not produce one, even after several seconds.
        if (now-lastOutput>=220 && now>=nextRefresh) {
            nextRefresh=now+1000;
            nextSync=now+300;
            return Action.REFRESH;
        }
        if (now<nextSync) return Action.NONE;
        nextSync=now+300;
        return Action.SYNC;
    }
}
