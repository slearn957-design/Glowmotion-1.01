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
    static List<Item> undo=new ArrayList<>();
    static int refresh;
    static Shots.State editor() {
        return (Shots.State) Proxy.newProxyInstance(Shots.State.class.getClassLoader(),
            new Class<?>[]{Shots.State.class},(o,m,a)->{
                switch(m.getName()) {
                    case "getCurrentTimeSecs": return ms/1000f;
                    case "getSelectedTrackType": return kind;
                    case "getSelectedClipId": return clip;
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
        System.out.println("B44 key sync checks passed: "+count);
    }
}
