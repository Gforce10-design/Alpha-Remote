package kr.local.alpharemote;

/** Consume a tap beside the sharing window without clicking through to another app. */
final class ShareWindowTap {
    record Bounds(long focus, int width, int height, int left, int top, int right, int bottom, int inset) {
        boolean outside(double x,double y) {
            if (width<=1 || height<=1 || left>=right || top>=bottom || inset<1 ||
                    right<=0 || bottom<=0 || left>=width || top>=height ||
                    !Double.isFinite(x) || !Double.isFinite(y)) return false;
            double px=x*(width-1), py=y*(height-1);
            return px>=inset && py>=inset && px<width-inset && py<height-inset &&
                (px<left-inset || px>=right+inset || py<top-inset || py>=bottom+inset);
        }
    }
    private Bounds start;
    private double x0,y0;
    private long when;
    void reset() { start=null; }

    boolean input(String kind,double x,double y,long now,Bounds area) {
        Bounds previous=start;
        reset();
        if (area==null || !area.outside(x,y)) return false;
        if ("down".equals(kind)) {
            start=area; x0=x; y0=y; when=now;
            return false;
        }
        return "up".equals(kind) && area.equals(previous) && now>=when && now-when<=450 &&
            Math.hypot((x-x0)*(area.width-1),(y-y0)*(area.height-1))<=area.inset;
    }
}
