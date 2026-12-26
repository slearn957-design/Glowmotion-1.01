package com.example.astra;

import java.util.LinkedHashMap;
import java.util.Map;

/** Pixel bounds of the actual layer before the common pan/zoom/rotation transform.
 * Only geometry is retained, never a clip, bitmap, URI or Android view. */
public final class CanvasGeometry {
    private CanvasGeometry() {}
    private static final Map<String,Long> boxes = new LinkedHashMap<String,Long>(64,.75f,true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String,Long> eldest) {
            return size()>256;
        }
    };
    public static synchronized void layout(String id,float width,float height) {
        if(id==null || id.isEmpty() || !(width>0 && height>0) ||
           !Float.isFinite(width) || !Float.isFinite(height)) return;
        long size=((long)Math.round(width)<<32) | (Math.round(height)&0xffffffffL);
        Long old=boxes.get(id);
        if(old==null || old.longValue()!=size) boxes.put(id,size);
    }
    public static synchronized float width(String id,float fallback) {
        Long size=boxes.get(id);
        return size==null?fallback:(int)(size>>>32);
    }
    public static synchronized float height(String id,float fallback) {
        Long size=boxes.get(id);
        return size==null?fallback:(int)(long)size;
    }
    public static synchronized void reset() { boxes.clear(); }
}
