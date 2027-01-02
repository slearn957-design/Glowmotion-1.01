package com.example.astra;

import java.util.*;
import android.net.Uri;

import static com.example.astra.ShakeTimeline.*;
import static com.example.astra.ShakePresets.Item;
import static com.example.astra.FilterLayers.Clip;

/** Editing adapter for the real TimelineClip/effectClips collection.
 * Only committed row copies live in project JSON or the editor undo stack.
 * The draft is composited by preview only, never by the encoder or autosave. */
public final class ShakeEdits {
    private ShakeEdits() {}
    public interface Host extends ShakePresets.Editor, Shots.State {
        void setEffectClips(List<Item> rows);
        void setActiveEffectAdjustment(String name);
        Row astraNewShake(String id, String label);
    }
    public interface Row extends Item, Clip {
        Uri getUri();
        String getTextContent();
        void setTextContent(String v);
        void setName(String v);
        void setMediaType(String v);
        void setEffectName(String v);
        void setEffectIntensity(float v);
        void setTargetLayerIds(List<String> ids);
        void setLaneIndex(int v);
        int getLaneIndex();
        float getSourceOffsetSecs();
        float getSpeedMultiplier();
    }

    // Effect rows have no text renderer. Store a versioned source anchor in
    // their persisted text field, leaving ordinary layers and their IDs intact.
    private static final String LINK="astra.shake/1/";
    static final String INDEPENDENT="astra.shake/1";
    private static final String EMPTY="astra.no-target";
    private static final Map<Host,Row> draft = Collections.synchronizedMap(new WeakHashMap<>());
    static int ms(float s){return Math.round(s*1000f);}
    static int start(Clip c){return ms(c.getStartSecs());}
    static int end(Clip c){return start(c)+ms(c.getDurationSecs());}
    static String token(Clip c){return "clip:"+c.getId();}
    static boolean visual(Clip c){
        return c!=null && ("main".equals(c.getTrackType()) || "overlay".equals(c.getTrackType()));
    }
    static boolean shake(Object c){
        return c instanceof Row && "effect".equals(((Row)c).getTrackType())
                && (ShakePresets.known(((Row)c).getEffectName()) || ("Shake".equals(((Row)c).getEffectName()) && ((Row)c).getTextContent().startsWith(INDEPENDENT)));
    }
    static Row selected(CameraKeys.Editor e){
        if(!(e instanceof Host)||!"effect".equals(e.getSelectedTrackType()))return null;
        Clip c=((Host)e).astraOwner();
        return shake(c)?(Row)c:null;
    }
    public static boolean timed(String name){return "Shake".equals(name)||ShakePresets.known(name);}
    public static boolean strip(List<?> list){
        return list!=null && list.size()==1 && shake(list.get(0));
    }
    static List<Row> visuals(Host e,boolean visibleOnly){
        List<Row> all=new ArrayList<>();
        for(List<Clip> list:Arrays.asList(e.getMainClips(),e.getOverlayClips()))
            for(Clip c:list)if(visual(c)&&(!visibleOnly||(!c.isHidden()&&!e.getHiddenTracks().contains(c.getTrackType()))))
                all.add((Row)c);
        return all;
    }
    static List<String> visible(Host e){
        List<String> ids=new ArrayList<>();
        for(Row c:visuals(e,true))ids.add(token(c));
        return ids;
    }
    static List<String> targets(Host e,Row row){
        List<String> src=row.getTargetLayerIds();
        List<String> ids=new ArrayList<>();
        for(Row c:visuals(e,false)){
            if(src.contains(token(c))||src.contains(c.getId())||src.contains(c.getTrackType()))
                ids.add(token(c));
        }
        if(src.isEmpty())return visible(e);
        return ids;
    }
    static void target(Row c,Collection<String> tokens){
        c.setTargetLayerIds(tokens.isEmpty()?Collections.singletonList(EMPTY):new ArrayList<>(tokens));
    }
    static boolean linked(Row row){
        return row.getTextContent()!=null && row.getTextContent().startsWith(LINK);
    }
    static Row parent(Host e,Row fx) {
        if(!linked(fx)||fx.getTargetLayerIds().size()!=1)return null;
        String id=fx.getTargetLayerIds().get(0);
        for(Row row:visuals(e,false))if(token(row).equals(id))return row;
        return null;
    }
    static Row copy(Row x){
        return (Row)x.astraCopyGrade(x.getAppliedFilter(),x.getFilterIntensity(),x.astraGrade());
    }
    static void place(Row fx,ShakeTimeline range){
        fx.setStartSecs(range.start/1000f);
        fx.setDurationSecs(range.length()/1000f);
    }
    static int sourceIn(Row media){
        return ms(media.getSourceOffsetSecs()/Math.max(.05f,media.getSpeedMultiplier()));
    }
    static void bind(Row fx, Row owner) {
        if(owner==null){fx.setTextContent(INDEPENDENT);return;}
        fx.setTextContent(LINK+(start(fx)-start(owner)+sourceIn(owner))+"/"+ms(fx.getDurationSecs()));
    }
    // Project on read, without editing a clip held by the history stack.
    // The parent is resolved by immutable ID on every move, trim, undo or load.
    public static List<Item> project(Host e,List<Item> rows){
        if(rows==null||rows.isEmpty())return rows;
        List<Item> result=null;
        for(int i=0;i<rows.size();i++){
            Item item=rows.get(i);
            if(!shake(item)||!linked((Row)item))continue;
            Row fx=(Row)item, owner=parent(e,fx);
            ShakeTimeline range=null;
            if(owner!=null) {
                String[] parts=fx.getTextContent().substring(LINK.length()).split("/");
                if(parts.length!=2)continue;
                try{
                    range=follow(start(owner),end(owner),start(owner)-sourceIn(owner)+Integer.parseInt(parts[0]),
                            Integer.parseInt(parts[1]));
                }catch(NumberFormatException invalid){continue;}
            }
            if(range!=null&&start(fx)==range.start&&end(fx)==range.end)continue;
            if(result==null)result=new ArrayList<>(rows);
            if(range==null)result.remove(item);
            else {
                Row changed=copy(fx);place(changed,range);
                result.set(result.indexOf(item),changed);
            }
        }
        return result==null?rows:result;
    }

    /** Change only the displayed sequence. Scene stacking stays in its original order. */
    public static List<String> ordered(Host e){
        List<String> order=e.getOrderedLayerTokens();
        if(e.getEffectClips().isEmpty())return order;
        List<String> out=new ArrayList<>(order), below=new ArrayList<>();
        Map<String,List<String>> after=new HashMap<>();
        for(Item item:e.getEffectClips())if(shake(item)){
            Row r=(Row)item, owner=parent(e,r);
            out.remove(token(r));
            if(owner==null)below.add(token(r));
            else after.computeIfAbsent(token(owner),k->new ArrayList<>()).add(token(r));
        }
        List<String> ordered=new ArrayList<>();
        for(String key:out){
            ordered.add(key);
            if(after.containsKey(key))ordered.addAll(after.get(key));
        }
        ordered.addAll(below);
        return ordered;
    }
    static List<Item> with(List<Item> rows, Row change, boolean delete) {
        List<Item> next=new ArrayList<>(rows);
        for(int i=0;i<next.size();i++){
            if(((Row)next.get(i)).getId().equals(change.getId())){
                if(delete)next.remove(i);else next.set(i,change);
                return next;
            }
        }
        if(!delete)next.add(change);
        return next;
    }
    static List<Item> preview(ShakePresets.Editor editor,List<Item> rows){
        if(!(editor instanceof Host))return rows;
        Host e=(Host)editor;
        e.astraObserve();
        Row pending=draft.get(e);
        return pending==null?rows:with(rows,pending,false);
    }
    static void preview(Host e,Row change){
        if(change==null)draft.remove(e);else draft.put(e,change);
        e.astraRefresh();
    }
    static void select(Host e,Row r){
        e.setPlaying(false);
        e.setActiveEffectAdjustment(null);
        e.setActiveToolSetting(null);
        e.setSelectedTrackType(r==null?null:"effect");
        e.setSelectedClipId(r==null?null:r.getId());
        e.astraRefresh();
    }
    static int nextLane(Host e){
        int lane=0;
        for(Item item:e.getEffectClips())lane=Math.max(lane,((Row)item).getLaneIndex()+1);
        return lane;
    }
    static Row fresh(Host e,String name){
        Row fx=e.astraNewShake(UUID.randomUUID().toString(),"FX · "+name);
        fx.setMediaType("Effect");fx.setLaneIndex(nextLane(e));
        fx.setEffectName(name);fx.setEffectIntensity(70);
        return fx;
    }
    static void commit(Host e,Row row,String label,boolean remove) {
        draft.remove(e);
        e.clearToolSession();
        e.saveHistorySnapshot(label+" "+row.getEffectName());
        e.setEffectClips(with(e.getEffectClips(),row,remove));
        select(e,remove?null:row);
    }
    static int limit(Host e){
        int end=0;
        for(Row r:visuals(e,false))end=Math.max(end,end(r));
        return end;
    }
    static ShakeTimeline range(Host e,Row fx){
        Row owner=parent(e,fx);
        int min=owner==null?0:start(owner),max=owner==null?Math.max(end(fx),limit(e)):end(owner);
        if(max-min<MIN)return null;
        return new ShakeTimeline(min,max,start(fx),ms(fx.getDurationSecs()));
    }
    public static Row create(Host e,String name){
        Clip c=e.astraOwner();
        Row owner=visual(c)?(Row)c:null;
        int low=owner==null?0:start(owner),high=owner==null?limit(e):end(owner);
        if(high-low<MIN){Shots.warn("Shake needs at least 0.5 s of video or photo");return null;}
        int t=ms(e.getCurrentTimeSecs());
        if(owner==null && t>high-MIN){
            Shots.warn("Move the playhead at least 0.5 s before the end");return null;
        }
        List<String> ids=owner==null?visible(e):Collections.singletonList(token(owner));
        if(ids.isEmpty()||owner!=null&&(owner.isHidden()||e.getHiddenTracks().contains(owner.getTrackType()))){
            Shots.warn("Show a video or photo layer first");return null;
        }
        Row fx=fresh(e,name);
        target(fx,ids);place(fx,ShakeTimeline.place(low,high,t));bind(fx,owner);
        return fx;
    }
    public static void pick(Host e,String name) {
        Row fx=create(e,name);
        if(fx==null)return;
        e.setPlaying(false);
        e.setActiveEffectAdjustment(null);
        e.clearToolSession();
        e.setActiveToolSetting(null);
        if(linked(fx))ShakeDock.open(e,fx,"Add");
        else {
            commit(e,fx,"Add",false);
            Shots.warn("All visible layers · "+fx.getTargetLayerIds().size()+"   •   Tap Layers to choose");
        }
    }
    public static boolean action(Host e,Row row,String action){
        switch(action){
            case "Delete":
                commit(e,row,"Delete",true);
                return true;
            case "Duplicate":
                Row other=fresh(e,row.getEffectName());
                other.setStartSecs(row.getStartSecs());other.setDurationSecs(row.getDurationSecs());
                other.setEffectIntensity(row.getEffectIntensity());
                other.setTextContent(row.getTextContent());
                target(other,targets(e,row));
                commit(e,other,"Duplicate",false);
                return true;
            case "Edit":case "Trim":case "Layers":
                ShakeDock.open(e,copy(row),action);return true;
            default:return false;
        }
    }
}
