package com.example.astra;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.util.LruCache;
import java.util.*;
import java.util.concurrent.Semaphore;

/** Runs on the existing IO dispatcher. Reuse a single decoder per strip. */
public final class FrameLoader {
    private FrameLoader() {}
    private static final Semaphore decoders=new Semaphore(2,true);
    public static Map<Long,Bitmap> batch(Context ctx, Uri source, List<Long> times, int height, long bucket) {
        Map<Long,Bitmap> out=new LinkedHashMap<>();
        if (times==null || times.isEmpty() || source==null) return out;
        LruCache<String,Bitmap> frames=PreviewRuntime.cache();
        long step=height>=720 ? 1L : Math.max(1000L,bucket);
        String prefix=source+"_"+height+"_"+step+"_";
        MediaMetadataRetriever decoder=null;
        boolean acquired=false;
        try {
            for(Long time:times) {
                if(time==null) continue;
                String key=prefix+PreviewPolicy.sampleTime(time,step);
                Bitmap bitmap=frames.get(key);
                if(bitmap==null || bitmap.isRecycled()){
                    if(decoder==null) {
                        decoders.acquire();
                        acquired=true;
                        decoder=new MediaMetadataRetriever();
                        if("file".equals(source.getScheme())) decoder.setDataSource(source.getPath());
                        else decoder.setDataSource(ctx,source);
                    }
                    bitmap=PreviewRuntime.readFrame(decoder,Math.max(0L,time),height);
                    if(bitmap==null) continue;
                    frames.put(key,bitmap);
                }
                out.put(time,bitmap);
            }
        } catch(InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } catch(RuntimeException failed) {
            android.util.Log.w("Glowmotion","Preview frame unavailable",failed);
        } finally {
            if(decoder!=null) try{decoder.release();} catch(Exception ignored){}
            if(acquired) decoders.release();
        }
        return out;
    }
}
