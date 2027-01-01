package com.netspeed.app;

/** Optional app-owned numerical policy; Android still owns the sampler and lifecycle. */
public final class NativeMeter {
    public static native long[] topUsageNative(long[] rows);
    public static native long[] topRawUsageNative(long[] rows, int used);
    private NativeMeter() {}
    public static final boolean AVAILABLE;
    static {
        boolean ok;
        try { System.loadLibrary("netspeed_meter"); ok=true; }
        catch (LinkageError | SecurityException e) { ok=false; }
        AVAILABLE=ok;
    }
    public static native long pacingNative(long[] state,long chosen,double bps,boolean saver,long now);
    public static native double[] observeNative(int count,double mean,double variance,long duration,long bytes);
    public static native long displayNative(double down,double up,boolean bytes);
    public static native double[] graphNative(double[] down,double[] up,int next,int count);

    public static native boolean tickNative(long[] state,long chosen,double down,double up,boolean bytes,boolean saver,boolean automatic,long now);
    public static native long placementNative(int width,int height,int textWidth,int rowHeight,int position,
        int vertical,int leftInset,int rightInset,int cutoutLeft,int cutoutRight,int cutoutBottom);
    public static native long counterTotalNative(long rx,long tx);
    public static native long counterIntervalNative(long before,long after,long start,long end,boolean beforeVpn,boolean afterVpn);
}
