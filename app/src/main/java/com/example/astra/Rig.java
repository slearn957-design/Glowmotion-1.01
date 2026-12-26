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
        Key(float[] position,boolean cut){p=position.clone();jump=cut;}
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
            return new float[]{at(ms,0),at(ms,1),at(ms,2),at(ms,3)};
        }
    }
    final Track[] tracks={new Track(),new Track(),new Track(),new Track()};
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
                    float[] p=new float[4];
                    for(int j=0;j<4;j++)p[j]=(float)v.getDouble(j+3);
                    r.tracks[v.getInt(0)].put(v.getInt(1),new Key(p,v.getBoolean(2)));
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
        prefs.edit().putString(id,all.toString()).apply();
    }
    static int ms(float seconds){return Math.max(0,Math.round(seconds*1000));}
    public static float project(String id,float time,String type,int axis,float base){
        if(id==null)return base;
        Rig r=load(id);
        synchronized(r){
            int t=ms(time);
            Track cam=r.tracks[0],parent=r.tracks[1],plane=r.tracks["overlay".equalsIgnoreCase(type)?3:2];
            if(axis==2){
                float distance=1000+plane.at(t,2)-cam.at(t,2)-parent.at(t,2);
                return Math.min(10,Math.max(.1f,base*1000/Math.max(100,distance)));
            }
            float angle=parent.at(t,3);
            if(axis==3)return base-angle-cam.at(t,3)+plane.at(t,3);
            double a=Math.toRadians(angle);
            float x=cam.at(t,0),y=cam.at(t,1);
            float offset=axis==0?(float)(x*Math.cos(a)-y*Math.sin(a)):(float)(x*Math.sin(a)+y*Math.cos(a));
            return base+plane.at(t,axis)-parent.at(t,axis)-offset;
        }
    }
}
