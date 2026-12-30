package com.example.astra;

import java.util.*;

/** Clip-owned filter state. A preview keeps an immutable before image only
 * until the picker is closed or the selected owner changes. */
public final class FilterLayers {
    private FilterLayers(){}
    static final String NONE="None", LOOK="astra.look/";
    public interface Grade {
        String getTrackType();
        String getAppliedFilter();
        float getFilterIntensity();
        List<String> getTargetLayerIds();
        float getStartSecs();
        float getDurationSecs();
    }
    public interface Clip extends Grade {
        String getId();
        boolean isHidden();
        String getName();
        void setStartSecs(float seconds);
        void setDurationSecs(float seconds);
        Object astraGrade();
        Clip astraCopyGrade(String id,float strength,Object params);
    }
    public interface Editor {
        Clip astraOwner();
        Clip astraNewFilter();
        List<Clip> getAdjustmentClips();
        List<Clip> getMainClips();
        List<Clip> getOverlayClips();
        void setAdjustmentClips(List<Clip> value);
        void setMainClips(List<Clip> value);
        void setOverlayClips(List<Clip> value);
        String getSelectedFilterName();
        float getFilterIntensity();
        void setSelectedFilterName(String id);
        void setActiveFilterAdjustment(String id);
        void setFilterIntensity(float mix);
        void setActiveAdjustLookId(String id);
        void setActiveAdjustLookIntensity(float mix);
        void clearToolSession();
        void beginToolSession(String name);
        List<String> getOrderedLayerTokens();
        Set<String> getHiddenTracks();
        float getCurrentTimeSecs();
    }

    private static final class Preview {
        final Clip original;
        final String globalName;
        final float globalMix;
        Preview(Editor e,Clip clip) {
            original=clip.astraCopyGrade(clip.getAppliedFilter(),clip.getFilterIntensity(),clip.astraGrade());
            globalName=e.getSelectedFilterName();
            globalMix=e.getFilterIntensity();
        }
    }
    private static final Map<Editor,Preview> pending=new WeakHashMap<>();

    // Autosave can run while an intensity slider is down. Preserve the live
    // picture, but write only the committed settings for that exact owner.
    // Copy onto the current row so a concurrent trim or rename is retained.
    public static synchronized List<Clip> committed(Editor e,List<Clip> rows) {
        Preview draft=pending.get(e);
        if(draft==null)return rows;
        Clip prior=draft.original;
        for(int i=0;i<rows.size();i++){
            Clip row=rows.get(i);
            if(!same(row,prior))continue;
            List<Clip> copy=new ArrayList<>(rows);
            copy.set(i,row.astraCopyGrade(prior.getAppliedFilter(),prior.getFilterIntensity(),prior.astraGrade()));
            return copy;
        }
        return rows;
    }
    public static synchronized String savedName(Editor e) {
        Preview draft=pending.get(e);
        return draft==null?e.getSelectedFilterName():draft.globalName;
    }
    public static synchronized float savedMix(Editor e) {
        Preview draft=pending.get(e);
        return draft==null?e.getFilterIntensity():draft.globalMix;
    }
    private static boolean valid(Clip c) {
        if(c==null)return false;
        String t=c.getTrackType();
        return "main".equals(t)||"overlay".equals(t)||"adjustment".equals(t);
    }
    private static boolean same(Clip a,Clip b) {
        return a!=null&&b!=null&&a.getTrackType().equals(b.getTrackType())&&a.getId().equals(b.getId());
    }
    static boolean isFilter(Clip c) {
        return c!=null && "adjustment".equals(c.getTrackType()) && c.getName()!=null
            && c.getName().startsWith("Filter");
    }
    // Use a new clip rather than mutating an object held by the undo stack.
    // An adjustment has no source offset. Only its project time changes.
    public static boolean trim(Editor e,String id,int start,int end) {
        Clip selected=e.astraOwner();
        if(!isFilter(selected)||!selected.getId().equals(id)||start<0||end-start<Rig.MIN_DURATION_MS||
            end>Rig.ms(((Shots.State)e).getTotalProjectDuration()))return false;
        List<Clip> result=new ArrayList<>(e.getAdjustmentClips());
        for(int i=0;i<result.size();i++) {
            Clip old=result.get(i);
            if(!same(old,selected))continue;
            if(Rig.ms(old.getStartSecs())==start && Rig.ms(old.getStartSecs()+old.getDurationSecs())==end)return true;
            Clip next=old.astraCopyGrade(old.getAppliedFilter(),old.getFilterIntensity(),old.astraGrade());
            next.setStartSecs(start/1000f);next.setDurationSecs((end-start)/1000f);
            result.set(i,next);
            e.clearToolSession();
            ((Shots.State)e).saveHistorySnapshot("Trim filter");
            e.setAdjustmentClips(result);
            ((Shots.State)e).astraRefresh();
            return true;
        }
        return false;
    }
    public static String look(Editor e) {
        Clip c=e.astraOwner();
        if(!valid(c))return null;
        String id=c.getAppliedFilter();
        return id!=null&&id.startsWith(LOOK)?id.substring(LOOK.length()):null;
    }
    public static float lookMix(Editor e) {
        return look(e)==null?100:e.astraOwner().getFilterIntensity();
    }
    public static String name(Editor e) {
        Clip c=e.astraOwner();
        return !valid(c)||look(e)!=null?NONE:c.getAppliedFilter();
    }
    public static float mix(Editor e) {
        Clip c=e.astraOwner();
        return !valid(c)||look(e)!=null?0:c.getFilterIntensity();
    }
    public static synchronized void end(Editor e){pending.remove(e);}
    public static synchronized void begin(Editor e) {
        Clip c=e.astraOwner();
        // The first filter tap with no selected media creates a normal,
        // trimmable adjustment row. Do not fall back to the playhead's clip.
        if(!valid(c)) {
            e.clearToolSession();
            c=e.astraNewFilter();
        }
        Preview draft=pending.get(e);
        if(valid(c)&&(draft==null||!same(c,draft.original)))pending.put(e,new Preview(e,c));
    }
    private static Clip change(Editor e,Clip owner,String id,float strength,Object grade){
        if(!valid(owner))return null;
        String t=owner.getTrackType();
        boolean main="main".equals(t),adj="adjustment".equals(t);
        List<Clip> next=new ArrayList<>(main?e.getMainClips():adj?e.getAdjustmentClips():e.getOverlayClips());
        for(int i=0;i<next.size();i++) {
            Clip c=next.get(i);
            if(!same(c,owner))continue;
            Clip result=c.astraCopyGrade(id,strength,grade);
            next.set(i,result);
            if(main)e.setMainClips(next);
            else if(adj)e.setAdjustmentClips(next);
            else e.setOverlayClips(next);
            return result;
        }
        return null;
    }
    public static void recordLook(Editor e,String look,float amount) {
        Clip c=e.astraOwner();
        if(valid(c))change(e,c,look==null?NONE:LOOK+look,look==null?0:amount,c.astraGrade());
    }
    public static void forgetLook(Editor e) {
        if(look(e)!=null)recordLook(e,null,0);
    }
    public static synchronized Clip add(Editor e){
        Preview draft=pending.remove(e);
        Clip current=e.astraOwner(),prior=draft==null?null:draft.original;
        boolean move=same(current,prior);
        e.clearToolSession();
        if(move)change(e,current,prior.getAppliedFilter(),prior.getFilterIntensity(),prior.astraGrade());
        Clip fresh=e.astraNewFilter();
        if(move) {
            String id=current.getAppliedFilter();
            // A LUT is independent of any previously committed manual grade.
            boolean hasLook=id!=null&&id.startsWith(LOOK);
            fresh=change(e,fresh,id,current.getFilterIntensity(),hasLook?current.astraGrade():fresh.astraGrade());
            e.setSelectedFilterName(name(e));
            e.setFilterIntensity(mix(e));
            e.setActiveFilterAdjustment(NONE.equals(name(e))?null:name(e));
            e.setActiveAdjustLookId(look(e));
            e.setActiveAdjustLookIntensity(lookMix(e));
            e.clearToolSession();
            e.beginToolSession("Filter");
        }
        return fresh;
    }
}
