package com.example.astra;

import java.lang.ref.WeakReference;
import java.util.*;

/**
 * Manual pan, zoom and roll keys live in the project's normal keyframe list.
 * These interfaces are supplied by the editor and exporter at integration time.
 * The XYZ rig and null parent are applied after this animation, exactly once.
 */
public final class CameraKeys {
    private CameraKeys() {}
    public interface Point {
        String getTarget();
        float getTimeSecs();
        float getPosX();
        float getPosY();
        float getScale();
        float getRotation();
    }
    public interface Editor {
        List<Point> getCustomKeyframesList();
        void setCustomKeyframesList(List<Point> list);
        Point astraCameraKey(float time,float x,float y,float zoom,float rotation);
        float getCurrentTimeSecs();
        void setCurrentTimeSecs(float seconds);
        void setPlaying(boolean playing);
        boolean getHasNullLayer();
        String getSelectedTrackType();
        float getNullCameraPanX();
        float getNullCameraPanY();
        float getNullCameraZoom();
        float getNullCameraRotation();
        void setNullCameraPanX(float x);
        void setNullCameraPanY(float y);
        void setNullCameraZoom(float scale);
        void setNullCameraRotation(float angle);
        void saveHistorySnapshot(String action);
        void notify(String message);
    }
    public static boolean camera(String type) {
        return "camera".equalsIgnoreCase(type) || "null_layer".equalsIgnoreCase(type);
    }
    public static boolean belongs(Point p) {
        return "camera".equals(p.getTarget());
    }
    // The editor and ExportConfig use snapshot lists. Index each new snapshot
    // only once, independently on the playback and export threads. Never retain
    // a project's media or motion tracking keys in the index.
    private static final class Index {
        final WeakReference<List<?>> source;
        final ArrayList<Point> points = new ArrayList<>();
        Index(List<? extends Point> list) {
            source = new WeakReference<>(list);
            for (Point p : list) if (belongs(p)) points.add(p);
            points.sort((a,b) -> Float.compare(a.getTimeSecs(), b.getTimeSecs()));
        }
    }
    private static final ThreadLocal<Index> last = new ThreadLocal<>();
    static List<Point> keys(List<? extends Point> list) {
        if (list == null || list.isEmpty()) return Collections.emptyList();
        Index index = last.get();
        if (index == null || index.source.get() != list) {
            index = new Index(list);
            last.set(index);
        }
        return index.points;
    }
    private static float component(Point p,int axis) {
        switch (axis) {
            case 0: return p.getPosX();
            case 1: return p.getPosY();
            case 2: return p.getScale();
            default: return p.getRotation();
        }
    }
    public static float value(List<? extends Point> list,float time,int axis,float fallback) {
        List<Point> points = keys(list);
        if (points.isEmpty()) return fallback;
        int lo=0, hi=points.size();
        while (lo<hi) {
            int mid=(lo+hi)>>>1;
            if (points.get(mid).getTimeSecs() <= time) lo=mid+1;
            else hi=mid;
        }
        if (lo==0) return component(points.get(0),axis);
        Point left=points.get(lo-1);
        float from=component(left,axis);
        if (lo==points.size()) return from;
        Point right=points.get(lo);
        float t=(time-left.getTimeSecs()) / Math.max(.0001f,right.getTimeSecs()-left.getTimeSecs());
        return from + (component(right,axis)-from)*t;
    }
    private static Point near(Editor state,float time) {
        Point found=null;
        float distance=.050001f;
        for (Point p: keys(state.getCustomKeyframesList())) {
            float d=Math.abs(time-p.getTimeSecs());
            if (d<=distance) { found=p; distance=d; }
        }
        return found;
    }
    public static boolean has(Editor state,float time) {return near(state,time)!=null;}
    public static float panX(Editor state) {return value(state.getCustomKeyframesList(),state.getCurrentTimeSecs(),0,state.getNullCameraPanX());}
    public static float panY(Editor state) {return value(state.getCustomKeyframesList(),state.getCurrentTimeSecs(),1,state.getNullCameraPanY());}
    public static float zoom(Editor state) {return value(state.getCustomKeyframesList(),state.getCurrentTimeSecs(),2,state.getNullCameraZoom());}
    public static float rotation(Editor state) {return value(state.getCustomKeyframesList(),state.getCurrentTimeSecs(),3,state.getNullCameraRotation());}
    public static void setPanX(Editor state,float v) {edit(state,0,v);}
    public static void setPanY(Editor state,float v) {edit(state,1,v);}
    public static void setZoom(Editor state,float v) {edit(state,2,v);}
    public static void setRotation(Editor state,float v) {edit(state,3,v);}

    private static void upsert(Editor s,Point previous,float x,float y,float zoom,float rotation) {
        List<Point> all=new ArrayList<>(s.getCustomKeyframesList());
        float time=previous==null?s.getCurrentTimeSecs():previous.getTimeSecs();
        Point key=s.astraCameraKey(time,x,y,zoom,rotation);
        if (previous!=null) all.set(all.indexOf(previous),key);
        else {
            int i=0;
            while (i<all.size() && all.get(i).getTimeSecs()<=time) i++;
            all.add(i,key);
        }
        s.setCustomKeyframesList(all);
    }
    private static void edit(Editor s,int axis,float v) {
        if (!Float.isFinite(v)) return;
        Point old=near(s,s.getCurrentTimeSecs());
        float x=axis==0?v:old==null?panX(s):old.getPosX();
        float y=axis==1?v:old==null?panY(s):old.getPosY();
        float z=axis==2?v:old==null?zoom(s):old.getScale();
        float r=axis==3?v:old==null?rotation(s):old.getRotation();
        s.setNullCameraPanX(x); s.setNullCameraPanY(y);
        s.setNullCameraZoom(z); s.setNullCameraRotation(r);
        if (!keys(s.getCustomKeyframesList()).isEmpty()) upsert(s,old,x,y,z,r);
    }
    public static boolean remove(Editor s) {
        Point old=near(s,s.getCurrentTimeSecs());
        if (old==null) return false;
        s.saveHistorySnapshot("Remove Camera Keyframe");
        List<Point> list=new ArrayList<>(s.getCustomKeyframesList());
        list.remove(old);
        s.setCustomKeyframesList(list);
        s.notify("Camera keyframe deleted");
        return true;
    }
    public static boolean toggle(Editor s,String target) {
        if (!camera(target) && !camera(s.getSelectedTrackType())) return false;
        if (!s.getHasNullLayer() || remove(s)) return true;
        s.saveHistorySnapshot("Add Camera Keyframe");
        upsert(s,null,panX(s),panY(s),zoom(s),rotation(s));
        s.notify("Camera keyframe added");
        return true;
    }
    public static void clear(Editor s) {
        if (keys(s.getCustomKeyframesList()).isEmpty()) return;
        List<Point> all=new ArrayList<>(s.getCustomKeyframesList());
        all.removeIf(CameraKeys::belongs);
        s.setCustomKeyframesList(all);
    }
}
