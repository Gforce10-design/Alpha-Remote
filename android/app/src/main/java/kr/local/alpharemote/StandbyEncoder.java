package kr.local.alpharemote;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Point;
import android.graphics.Rect;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Surface;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.function.BooleanSupplier;

/** A low-rate live stream. Owned by the video worker only. Never caches a screen. */
final class StandbyEncoder implements AutoCloseable {
    interface Sender { void frame(byte[] bytes,int w,int h,boolean key); }
    static Point size(int w,int h) {
        double scale=Math.min(1,1600.0/Math.max(w,h));
        return new Point(Math.max(16,(int)(w*scale)/16*16),Math.max(16,(int)(h*scale)/16*16));
    }
    private final Sender sender;
    private final Paint filter=new Paint(Paint.FILTER_BITMAP_FLAG);
    private final MediaCodec.BufferInfo meta=new MediaCodec.BufferInfo();
    private final Rect target=new Rect();
    private MediaCodec codec;
    private Surface surface;
    private byte[] config;

    StandbyEncoder(Sender sender){this.sender=sender;}
    private void open(Point p) throws Exception {
        close();
        target.set(0,0,p.x,p.y);
        MediaFormat format=MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC,p.x,p.y);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        format.setInteger(MediaFormat.KEY_FRAME_RATE,3);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1);
        if(android.os.Build.VERSION.SDK_INT>=29)format.setInteger(MediaFormat.KEY_MAX_B_FRAMES,0);
        format.setInteger(MediaFormat.KEY_BIT_RATE,Math.max(900000,p.x*p.y*2));
        format.setInteger(MediaFormat.KEY_PROFILE,MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline);
        codec=MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        codec.configure(format,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
        surface=codec.createInputSurface();
        codec.start();
    }
    boolean submit(Bitmap picture,BooleanSupplier allowed,boolean sync) throws Exception {
        if (!allowed.getAsBoolean()) return false;
        Point p=size(picture.getWidth(),picture.getHeight());
        if (surface==null || target.width()!=p.x || target.height()!=p.y) {
            open(p);
            sync=true;
        }
        if (sync) {
            Bundle request=new Bundle();
            request.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME,0);
            codec.setParameters(request);
        }
        if (!allowed.getAsBoolean()) return false;
        Canvas canvas=surface.lockHardwareCanvas();
        try {
            canvas.drawColor(Color.BLACK);
            canvas.drawBitmap(picture,null,target,filter);
        } finally { surface.unlockCanvasAndPost(canvas); }

        long until=SystemClock.elapsedRealtime()+230;
        do {
            int i=codec.dequeueOutputBuffer(meta,20000);
            if (i<0) continue;
            try {
                if (meta.size==0) continue;
                ByteBuffer buf=codec.getOutputBuffer(i);
                if (buf==null) continue;
                buf.position(meta.offset);buf.limit(meta.offset+meta.size);
                if ((meta.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)!=0) {
                    config=new byte[meta.size];
                    buf.get(config);
                    continue;
                }
                if (!allowed.getAsBoolean()) return false;
                boolean key=(meta.flags&MediaCodec.BUFFER_FLAG_KEY_FRAME)!=0;
                int prefix=key && config!=null ? config.length:0;
                byte[] bytes=new byte[prefix+meta.size];
                try {
                    if(prefix!=0)System.arraycopy(config,0,bytes,0,prefix);
                    buf.get(bytes,prefix,meta.size);
                    if (!allowed.getAsBoolean()) return false;
                    sender.frame(bytes,p.x,p.y,key);
                    return true;
                } finally {Arrays.fill(bytes,(byte)0);}
            } finally {codec.releaseOutputBuffer(i,false);}
        } while(SystemClock.elapsedRealtime()<until && allowed.getAsBoolean());
        return false;
    }
    @Override public void close() {
        if (codec!=null) {
            try {codec.stop();} catch (IllegalStateException ignored){}
            codec.release();codec=null;
        }
        if (surface!=null) {surface.release();surface=null;}
        if (config!=null) {Arrays.fill(config,(byte)0);config=null;}
    }
}
