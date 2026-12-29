package com.example.astra;

import android.graphics.*;
import java.util.*;
import static com.example.astra.FilterLayers.*;

/** The same ordered clip and adjustment tints for inline, fullscreen and encoded media.
 * CC looks already have a native ColorAdjustParams pass and are never painted twice. */
public final class FilterStack {
    public interface Source extends Grade {
        String getClipId();
        boolean getHidden();
    }
    public interface Config {
        List<Source> getLayers();
        List<String> getLayerOrder();
        Set<String> getHiddenTracks();
    }
    public interface Painter {
        void astraTint(Canvas target,float width,float height,String id,float strength);
    }
    private final List<Grade> grades=new ArrayList<>();
    private static final ThreadLocal<FilterStack> export=new ThreadLocal<>();

    private static String id(Grade g){return g instanceof Clip?((Clip)g).getId():((Source)g).getClipId();}
    private static boolean tint(Grade g){
        String s=g.getAppliedFilter();
        return g.getFilterIntensity()>0 && s!=null && !s.isEmpty() &&
               !NONE.equalsIgnoreCase(s) && !s.startsWith(LOOK);
    }
    static FilterStack collect(Grade clip,List<? extends Grade> rows,List<String> order,
                               Set<String> hidden,float time){
        if(clip==null)return null;
        String kind=clip.getTrackType();
        if(!"main".equals(kind)&&!"overlay".equals(kind))return null;
        FilterStack stack=null;
        if(tint(clip)){stack=new FilterStack();stack.grades.add(clip);}
        if(rows==null||rows.isEmpty()||hidden!=null&&hidden.contains("adjustment"))return stack;
        if(order==null)order=Collections.emptyList();
        int idx=order.indexOf("clip:"+id(clip));
        if(idx<0)idx=order.indexOf("track:"+kind);
        TreeMap<Integer,List<Grade>> entries=new TreeMap<>(Collections.reverseOrder());
        for(Grade g:rows) {
            if(!"adjustment".equals(g.getTrackType())||!tint(g))continue;
            if(g instanceof Clip?((Clip)g).isHidden():((Source)g).getHidden())continue;
            float t=g.getStartSecs();
            if(time<t||time>=t+g.getDurationSecs())continue;
            int pos=order.indexOf("clip:"+id(g));
            if(pos<0)pos=order.indexOf("track:adjustment");
            List<String> targets=g.getTargetLayerIds();
            if(targets!=null&&!targets.isEmpty()){
                if(!targets.contains(id(clip))&&!targets.contains(kind)&&!targets.contains("clip:"+id(clip)))continue;
            }else if(idx>=0&&pos>=idx)continue;
            entries.computeIfAbsent(pos,k->new ArrayList<>()).add(g);
        }
        if(!entries.isEmpty()) {
            if(stack==null)stack=new FilterStack();
            for(List<Grade> items:entries.values())stack.grades.addAll(items);
        }
        return stack;
    }
    public int size(){return grades.size();}
    public String at(int i){return grades.get(i).getAppliedFilter();}
    static FilterStack preview(Shots.State state,String clip){
        if(!(state instanceof Editor)||clip==null)return null;
        Editor e=(Editor)state;
        Object c=state.astraVisual("clip:"+clip);
        if(!(c instanceof Clip))return null;
        List<Clip> rows=e.getAdjustmentClips();
        if(rows.isEmpty()&&!tint((Clip)c))return null;
        return collect((Clip)c,rows,e.getOrderedLayerTokens(),e.getHiddenTracks(),e.getCurrentTimeSecs());
    }
    public static void prepare(Config config,float time,Source source){
        export.set(collect(source,config.getLayers(),config.getLayerOrder(),config.getHiddenTracks(),time));
    }
    public static void clear(){export.remove();}
    public static void beforeBitmap(Canvas target){
        if(export.get()!=null)target.saveLayer(null,null);
    }
    public static boolean afterBitmap(Painter painter,Canvas target,float width,float height){
        FilterStack stack=export.get();
        export.remove();
        if(stack==null)return false;
        try{stack.apply(painter,target,width,height);}finally{target.restore();}
        return true;
    }
    void apply(Painter painter,Canvas target,float width,float height){
        // Constrain overlays to the coverage of this layer, including alpha holes.
        Paint paint=new Paint();
        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP));
        int count=target.saveLayer(null,paint);
        try {
            for(Grade g:grades)painter.astraTint(target,width,height,g.getAppliedFilter(),g.getFilterIntensity());
        }finally{target.restoreToCount(count);}
    }
}
