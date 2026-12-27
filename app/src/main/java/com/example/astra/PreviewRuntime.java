package com.example.astra;

import android.app.ActivityManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.os.Build;
import android.util.LruCache;
import kotlin.Pair;

public final class PreviewRuntime {
    private PreviewRuntime() {}
    private static volatile int requested = PreviewPolicy.DETAIL;
    private static volatile boolean limited;
    private static volatile float density=3f;
    public static float zoom(float requested, float duration) {
        return PreviewPolicy.zoom(requested,duration,density);
    }
    public static void init(Context context) {
        density=context.getResources().getDisplayMetrics().density;
        ActivityManager am = (ActivityManager)context.getSystemService(Context.ACTIVITY_SERVICE);
        limited = (am != null && am.isLowRamDevice()) || Runtime.getRuntime().maxMemory() < 256L*1024*1024;
        requested = context.getSharedPreferences("astra",0).getInt("preview",PreviewPolicy.DETAIL);
    }
    public static void select(Context context, int value) {
        context.getSharedPreferences("astra",0).edit().putInt("preview",value).apply();
        requested=value;
        frames.evictAll();
    }
    public static int mode() { return PreviewPolicy.level(requested, limited); }
    public static int photoSide(boolean low) {
        return PreviewPolicy.photoSide(PreviewPolicy.level(requested, low || limited));
    }
    public static Pair<Integer,Integer> limits(boolean low) {
        int quality=PreviewPolicy.level(requested, low || limited);
        return new Pair<>(PreviewPolicy.longSide(quality),PreviewPolicy.shortSide(quality));
    }
    public static int gradeSide(int requestedSide) {
        return Math.max(limited ? 1600 : 2160, requestedSide);
    }
    public static int frameHeight() { return PreviewPolicy.shortSide(mode()); }
    // Keep Detail's higher ceiling. The retriever fits within the input
    // dimensions, so a 144p source is never enlarged to a 1080p bitmap.
    public static int pausedHeight() { return Math.max(1440,frameHeight()); }
    // Smooth playback can reuse a frame. A paused playhead must address the original timestamp.
    public static long stepUs(boolean playing) {
        if (!playing) return 1L;
        return mode() == PreviewPolicy.SMOOTH ? 66667L : 33333L;
    }

    private static final LruCache<String, Bitmap> frames =
        new LruCache<String, Bitmap>(PreviewPolicy.cacheKiB(Runtime.getRuntime().maxMemory())) {
            @Override protected int sizeOf(String key, Bitmap value) {
                return value.isRecycled()? 1 : Math.max(1,(value.getAllocationByteCount()+1023)/1024);
            }
            // A Compose Image may still reference an evicted bitmap. Never recycle it here.
        };
    public static LruCache<String,Bitmap> cache() { return frames; }

    public static Bitmap readFrame(MediaMetadataRetriever decoder, long timeUs, int requestedHeight) {
        int side = Math.min(Math.max(requestedHeight, 1), 1440);
        int width = side >= 720 ? side * 16 / 9 : Math.max(120, side*2);
        int height = side >= 720 ? width : side;
        try {
            Bitmap image = null;
            // Prefer exact native-resolution frame decode for canvas previews (>= 1080)
            // so Android 15 OEM decoders never soften/downscale via getScaledFrameAtTime.
            if (side >= 1080) {
                try {
                    image=decoder.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST);
                    if (image == null)
                        image=decoder.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                } catch (RuntimeException ignored) { /* Fallback to scaled path below. */ }
            }
            if (image == null && Build.VERSION.SDK_INT >= 27) {
                try {
                    image=decoder.getScaledFrameAtTime(timeUs,MediaMetadataRetriever.OPTION_CLOSEST,width,height);
                    if (image == null)
                        image=decoder.getScaledFrameAtTime(timeUs,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,width,height);
                } catch (RuntimeException ignored) { /* Older vendor retriever. */ }
            }
            if(image==null) image=decoder.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST);
            if(image==null) image=decoder.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if(image==null) return null;
            int[] target=PreviewPolicy.fit(image.getWidth(),image.getHeight(),width,height);
            if(target[0]==image.getWidth() && target[1]==image.getHeight()) return image;
            Bitmap out=Bitmap.createScaledBitmap(image,target[0],target[1],true);
            if(out!=image) image.recycle();
            return out;
        } catch (OutOfMemoryError pressure) {
            frames.evictAll();
            return null;
        } catch (RuntimeException failed) { return null; }
    }
}
