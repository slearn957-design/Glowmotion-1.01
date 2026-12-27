package com.example.astra;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.*;
import org.json.*;

/** Per-project perspective for planes, in editor pixels. Z increases toward the scene. */
public final class Rig {
    static final class Key {
        final float[] p;
        final boolean jump;
        Key(float[] position,boolean cut){p=Arrays.copyOf(position,5);jump=cut;}
    }
    static class Track extends TreeMap<Integer,Key> {
        float at(int ms,int axis){
            if(isEmpty())return 0;
            Map.Entry<Integer,Key> a=floorEntry(ms),b=ceilingEntry(ms);
            if(a==null)return b.getValue().p[axis];
            float start=a.getValue().p[axis];
            if(b==null||a.getKey().equals(b.getKey())||b.getValue().jump)return start;
            return start+(b.getValue().p[axis]-start)*(ms-a.getKey())/(b.getKey()-a.getKey());
        }
        float[] pose(int ms){
            return new float[]{at(ms,0),at(ms,1),at(ms,2),at(ms,3),at(ms,4)};
        }
    }
    final Track[] tracks={new Track(),new Track(),new Track(),new Track()};
    final Map<String,Track> planes=new LinkedHashMap<>();
    synchronized Track plane(String key){return planes.computeIfAbsent(key,k->new Track());}
    private static SharedPreferences prefs;
    private static final Map<String,Rig> cache=new HashMap<>();
    static void init(Context c){prefs=c.getSharedPreferences("astra.camera.v1",0);}
    static String name(Object editor){return String.valueOf(Studio.get(editor,"getProjectId"));}
    static synchronized Rig load(String id){
        Rig r=cache.get(id);
        if(r!=null)return r;
        r=new Rig();
        if(prefs!=null && id!=null){
            try{
                JSONArray all=new JSONArray(prefs.getString(id,"[]"));
                for(int i=0;i<all.length();i++){
                    JSONArray v=all.getJSONArray(i);
                    float[] p=new float[5];
                    for(int j=0;j<5;j++)p[j]=(float)v.optDouble(j+3,0);
                    (v.get(0) instanceof String ? r.plane(v.getString(0)) : r.tracks[v.getInt(0)]).put(v.getInt(1),new Key(p,v.getBoolean(2)));
                }
            }catch(JSONException|IndexOutOfBoundsException corrupt){r=new Rig();}
        }
        cache.put(id,r);return r;
    }
    synchronized void save(String id){
        JSONArray all=new JSONArray();
        for(int i=0;i<4;i++)for(Map.Entry<Integer,Key> k:tracks[i].entrySet()){
            JSONArray v=new JSONArray().put(i).put(k.getKey()).put(k.getValue().jump);
            for(float f:k.getValue().p)v.put(Float.valueOf(f));
            all.put(v);
        }
        for(Map.Entry<String,Track> e:planes.entrySet())for(Map.Entry<Integer,Key> k:e.getValue().entrySet()){
            JSONArray v=new JSONArray().put(e.getKey()).put(k.getKey()).put(k.getValue().jump);
            for(float f:k.getValue().p)v.put(Float.valueOf(f));
            all.put(v);
        }
        prefs.edit().putString(id,all.toString()).apply();
    }
    static int ms(float seconds){return Math.max(0,Math.round(seconds*1000));}
    public static boolean hasPlane(String id, String clipId) {
        if (id == null || clipId == null) return false;
        Rig rig = load(id);
        synchronized (rig) {
            Track track = rig.planes.get(clipId);
            return track != null && !track.isEmpty();
        }
    }

    public static float project(String id, float time, String type, int axis, float base) {
        return project(id, time, type, axis, base, true);
    }

    public static float project(String id,float time,String type,int axis,float base,boolean cameraEnabled){
        if(id==null)return base;
        Rig r=load(id);
        synchronized(r){
            int t=ms(time);
            Track cam=r.tracks[0],parent=r.tracks[1],plane=r.planes.get(type);
            if (!cameraEnabled) {
                if (axis == 2 && plane != null) {
                    double depth = Math.max(1, 1000 + plane.at(t, 2));
                    return (float) Math.min(10, Math.max(.1, 1000 / depth));
                }
                return axis == 2 ? 1f : 0f;
            }
            if(plane==null)plane=r.tracks[2];
            float roll=parent.at(t,3);
            if(axis==3)return base-roll-cam.at(t,3)+plane.at(t,3);
            double a=Math.toRadians(roll),yaw=Math.toRadians(cam.at(t,4)+parent.at(t,4));
            double x=plane.at(t,0)-parent.at(t,0)-cam.at(t,0)*Math.cos(a)+cam.at(t,1)*Math.sin(a);
            double y=plane.at(t,1)-parent.at(t,1)-cam.at(t,0)*Math.sin(a)-cam.at(t,1)*Math.cos(a);
            double z=1000+plane.at(t,2)-cam.at(t,2)-parent.at(t,2);
            double depth=z*Math.cos(yaw)+x*Math.sin(yaw);
            if(depth<=1)return axis==0?1000000f:axis==2?.1f:0;
            if(axis==2)return (float)Math.min(10,Math.max(.1,base*1000/depth));
            return base+(float)(axis==0?x*Math.cos(yaw)-z*Math.sin(yaw):y);
        }
    }
}
