package com.example.astra;

import java.lang.reflect.Proxy;
import java.util.*;

public final class KeySyncChecks {
    static int count;
    static void check(boolean condition) {
        if (!condition) throw new AssertionError("Key sync check " + count);
        ++count;
    }
    static final class Item implements KeySync.Entry {
        KeySync.Change data;
        public KeySync.Change keyChange(){return data;}
        public void setKeyChange(KeySync.Change d){data=d;}
    }
    static String project="sync-test", kind=Shots.CAM, clip;
    static int ms=1250;
    static float exactSeek;
    static boolean enabled;
    static List<CameraKeys.Point> media = new ArrayList<>();
    static List<Item> undo=new ArrayList<>();
    static int refresh;
    static final class Point implements CameraKeys.Point {
        final float time;
        final String id;
        Point(float time, String id) { this.time=time; this.id=id; }
        public float getTimeSecs() { return time; }
        public String getTarget() { return "overlay"; }
        public float getPosX() { return 0; }
        public float getPosY() { return 0; }
        public float getScale() { return 1; }
        public float getRotation() { return 0; }
    }
    static Shots.State editor() {
        return (Shots.State) Proxy.newProxyInstance(Shots.State.class.getClassLoader(),
            new Class<?>[]{Shots.State.class},(o,m,a)->{
                switch(m.getName()) {
                    case "getCurrentTimeSecs": return ms/1000f;
                    case "setCurrentTimeSecs": exactSeek=(float)a[0];ms=Rig.ms(exactSeek);return null;
                    case "setPlaying":
                    case "notify": return null;
                    case "getCustomKeyframesList": return media;
                    case "astraSelectedClip": return new Shots.Timed() {
                        public float getStartSecs() { return .1f; }
                        public float getDurationSecs() { return .5f; }
                    };
                    case "astraBelongs": return ((Point)a[0]).id.equals(a[2]);
                    case "getSelectedTrackType": return kind;
                    case "getSelectedClipId": return clip;
                    case "getHasNullLayer": return enabled;
                    case "setHasNullLayer": enabled=(boolean)a[0];return null;
                    case "setSelectedTrackType": kind=(String)a[0];return null;
                    case "getProjectId": return project;
                    case "getUndoStack": return undo;
                    case "saveHistorySnapshot": undo=new ArrayList<>(undo);undo.add(new Item());return null;
                    case "astraRefresh": refresh++;return null;
                    default: throw new AssertionError(m.getName());
                }
            });
    }
    static Item last() {return undo.get(undo.size()-1);}
    static void indicator(Shots.State e,Rig.Layer l,boolean present) {
        check(KeySync.has(l,ms)==present);
        check(KeySync.shot(e,kind,e.getCurrentTimeSecs())==(present?1:0));
    }
    public static void main(String[] args) {
        for(int rate:new int[]{10,20,24,30,60,120}){
            for(int anchor:new int[]{0,171,18000000}){
                KeySync.FrameSteps cursor=new KeySync.FrameSteps();
                int position=anchor;
                for(int i=1;i<=rate*5;i++){
                    position=cursor.next(position,anchor,rate,1);
                    check(position==anchor+Math.round(i*1000d/rate));
                    if(anchor==0)
                        check(new KeySync.FrameSteps().next(position,anchor,rate,-1)==Math.round((i-1)*1000d/rate));
                }
                for(int i=rate*5-1;i>=0;i--){
                    position=cursor.next(position,anchor,rate,-1);
                    check(position==anchor+Math.round(i*1000d/rate));
                }
                check(position==anchor);
                int seek=cursor.next(1234,0,rate,1);
                check(cursor.next(seek,0,rate,-1)==1234);
            }
        }
        check("90.1°".equals(CameraPanel.display(4,90.1f)));
        check("360°".equals(CameraPanel.display(5,360f)));
        check("-3.25".equals(CameraPanel.display(0,-3.25f)));
        check("-5.00".equals(CameraPanel.display(2,-5f)));
        Shots.State e=editor();
        Rig r=Rig.load(project);
        Rig.Layer c=r.addLayer(true,0), n=r.addLayer(false,0), n2=r.addLayer(false,0);
        for (Rig.Layer layer:Arrays.asList(c,n,n2)) {
            r.selectedIndex=r.layers.indexOf(layer);
            kind=layer.camera ? Shots.CAM : Shots.NIL;
            indicator(e,layer,false);
            Rig.Track before=new Rig.Track();
            KeySync.toggle(layer,ms);
            KeySync.apply(e,r,layer,before);
            indicator(e,layer,true);
            check(layer.track.get(ms).p[2]==(layer.camera?-5:0));
            ms+=8; indicator(e,layer,false); ms-=8;
            KeySync.quick(e,r,ms);
            indicator(e,layer,false);
            Item redo=new Item();
            check(KeySync.restore(e,last(),redo));indicator(e,layer,true);
            check(KeySync.restore(e,redo,new Item()));indicator(e,layer,false);
            KeySync.quick(e,r,ms);
            indicator(e,layer,true);
            before.putAll(layer.track);
            KeySync.toggle(layer,ms);
            KeySync.apply(e,r,layer,before);
            indicator(e,layer,false);
            check(layer.track.isEmpty() && r.layers.size()==3);
            KeySync.quick(e,r,ms);
            check(layer.track.size()==1);
        }
        r.selectedIndex=1;
        KeySync.quick(e,r,ms);
        check(KeySync.has(c,ms) && !KeySync.has(n,ms) && KeySync.has(n2,ms));
        r.selectedIndex=2;
        check(KeySync.restore(e,last(),new Item()));
        check(KeySync.has(n,ms) && KeySync.has(n2,ms));
        n2.end=ms;
        int old=undo.size();
        KeySync.quick(e,r,ms);indicator(e,n2,false);
        check(undo.size()==old && n2.track.size()==1);
        n2.end=Rig.END;
        n2.track.put(ms+8,n2.track.remove(ms));
        indicator(e,n2,false);ms+=8;indicator(e,n2,true);
        check(r.deleteLayer(2));
        check(KeySync.shot(e,Shots.CAM,1.25f)==0);
        check(refresh>10);
        kind="overlay";clip="obj1";
        check(KeySync.shot(e,kind,1.25f)==-1);
        Rig.Track one=r.plane(clip),two=r.plane("obj2");
        one.put(ms,new Rig.Key(new float[]{0,0,2},false));
        two.putAll(one);
        check(KeySync.depth(e,clip,e.getCurrentTimeSecs()));
        check(!KeySync.removeDepth(e,"obj2",false));
        check(KeySync.removeDepth(e,clip,false));
        check(one.isEmpty() && two.size()==1 && r.layers.size()==2);
        check(KeySync.restore(e,last(),new Item()));
        check(one.get(ms).p[2]==2);
        e.saveHistorySnapshot("XY");
        check(KeySync.removeDepth(e,clip,true));
        check(!KeySync.restore(e,last(),new Item()) && one.size()==1);
        project="navigation";
        kind=Shots.NIL;
        clip=null;
        r=Rig.load(project);
        Rig.Layer other=r.addLayer(false,0);
        Rig.Layer target=r.addLayer(false,0);
        other.track.put(165,new Rig.Key(new float[3],false));
        for(int t:new int[]{0,171,180,200,500})target.track.put(t,new Rig.Key(new float[3],false));
        target.end=500;
        ms=160;
        check(KeySync.jump(e,true) && ms==171);
        check(KeySync.jump(e,true) && ms==180);
        check(KeySync.jump(e,false) && ms==171);
        check(KeySync.jump(e,false) && ms==0);
        check(KeySync.jump(e,false) && ms==0);
        ms=200;
        check(KeySync.jump(e,true) && ms==200);
        check(r.trim(target,171,500,700));
        check(KeySync.jump(e,false) && ms==180);
        check(KeySync.jump(e,false) && ms==171);
        check(KeySync.jump(e,false) && ms==171);
        float zoomed=110f*1.82f*2.75f;
        float scrolled=Math.round(.171f*zoomed)/zoomed;
        check(KeySync.scrub(e,scrolled,zoomed)==.171f);
        check(KeySync.scrub(e,scrolled+2/zoomed,zoomed)==scrolled+2/zoomed);
        check(!KeySync.move(target,171,180));
        check(!KeySync.move(target,171,170));
        Rig.Track beforeMove=new Rig.Track();
        beforeMove.putAll(target.track);
        Rig.Key movedKey=target.track.get(171);
        check(KeySync.move(target,171,192));
        KeySync.apply(e,r,target,beforeMove);
        check(!KeySync.has(target,171) && target.track.get(192)==movedKey);
        Item redoMove=new Item();
        check(KeySync.restore(e,last(),redoMove) && target.track.get(171)==movedKey);
        check(KeySync.restore(e,redoMove,new Item()) && target.track.get(192)==movedKey);
        check(other.track.containsKey(165));
        kind="overlay";
        clip="selected";
        media=Arrays.asList(new Point(.09f,clip), new Point(.1f,clip), new Point(.1742f,clip),
                            new Point(.18f,"other"), new Point(.601f,clip));
        r.plane(clip).put(177,new Rig.Key(new float[3],false));
        ms=0;
        check(KeySync.jump(e,true) && ms==100);
        check(KeySync.jump(e,true) && exactSeek==.1742f);
        check(KeySync.jump(e,true) && ms==177);
        check(KeySync.jump(e,true) && ms==177);
        check(KeySync.jump(e,false) && exactSeek==.1742f);
        check(!KeySync.sameTime(.1742f,.177f));
        project="structural-undo";
        r=Rig.load(project);kind=Shots.CAM;clip=null;ms=0;enabled=true;
        Rig.Layer eye=r.addLayer(true,0);
        Rig.Layer owner=r.addLayer(false,0);
        r.selectedIndex=0;
        check(r.assign(owner,eye.cameraMember(),true));
        KeySync.quick(e,r,0);
        Item keyEntry=last();
        KeySync.Change cut=KeySync.layout(e,r);
        check(r.splitLayer(0,1000,3000)==1);
        Rig.Layer right=r.layers.get(1);
        check(owner.members.contains(right.cameraMember()));
        KeySync.record(e,cut,"Split");
        Item splitEntry=last();
        KeySync.Change deletion=KeySync.layout(e,r);
        check(r.deleteLayer(1));
        KeySync.record(e,deletion,"Delete");kind=null;
        Item redoDelete=new Item(),redoCut=new Item(),redoKey=new Item();
        check(KeySync.restore(e,last(),redoDelete));
        check(owner.members.contains(right.cameraMember()) && r.layers.get(1)==right);
        check(Shots.CAM.equals(kind) && ms==1000);
        check(KeySync.restore(e,splitEntry,redoCut));
        check(r.layers.size()==2 && r.layers.get(0)==eye && eye.track.size()==1 && !owner.members.contains(right.cameraMember()));
        check(KeySync.restore(e,keyEntry,redoKey) && eye.track.isEmpty());
        check(KeySync.restore(e,redoKey,new Item()) && eye.track.containsKey(0));
        check(KeySync.restore(e,redoCut,new Item()) && r.layers.get(1)==right && owner.members.contains(right.cameraMember()));
        kind="overlay";clip="unrelated";
        check(KeySync.restore(e,redoDelete,new Item()) && r.layers.size()==2 && !owner.members.contains(right.cameraMember()));
        check("overlay".equals(kind) && "unrelated".equals(clip));
        System.out.println("Selected layer key sync and navigation checks passed: "+count);
    }
}
