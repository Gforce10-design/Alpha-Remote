package kr.local.alpharemote;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Android and iOS hosts use the same Tailscale-only HTTPS and WebRTC engine. */
final class ShareEngine {
    static { System.loadLibrary("alphahost"); System.loadLibrary("alphabridge"); }
    static final ExecutorService work = Executors.newSingleThreadExecutor();
    static native void prepare(String appFolder);
    static native byte[] directory(String appFolder, String localIP, boolean interactive);
    static native String directoryLogin();
    static native String phase();
    static native String link();
    static native void pairVPN(String ip);
    static native void identity(byte[] label, boolean tablet);
    static native byte[] verifier(byte[] password);
    static native boolean beginVerified(byte[] verifier, int width, int height, boolean control);
    static native boolean beginStandby(byte[] verifier, int width, int height);
    static native void standbyState(int reason);
    static native long standbyViewer();
    static native void frame(byte[] data, int width, int height, boolean key);
    static native boolean needsKeyframe();
    static native boolean viewerActive();
    static native void videoSize(int width,int height);
    static native byte[] actions();
    static native void inputNotice(int reason);
    static native void stop();
    private ShareEngine() {}
}
