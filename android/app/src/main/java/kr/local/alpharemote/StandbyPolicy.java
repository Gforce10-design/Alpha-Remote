package kr.local.alpharemote;

/** Only the device owner can opt in. A paused host is discoverable but rejects login. */
final class StandbyPolicy {
    static final int READY=0, LOCKED=1, SCREEN_OFF=2, NO_TOUCH=3, NO_VPN=4, PAUSED=5;
    static final long SAMPLE_MS=380;
    private StandbyPolicy(){}
    static int availability(boolean enabled,boolean visible,boolean locked,boolean interactive,
                            boolean touch,boolean linked) {
        if(!enabled || !visible)return PAUSED;
        if(locked)return LOCKED;
        if(!interactive)return SCREEN_OFF;
        if(!touch)return NO_TOUCH;
        if(!linked)return NO_VPN;
        return READY;
    }
    static boolean capture(int status, boolean authorized, boolean pending, long now, long next) {
        return status==READY && authorized && !pending && now>=next;
    }
}
