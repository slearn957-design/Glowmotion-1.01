package com.example.astra;

import android.app.*;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.text.InputType;
import android.widget.*;
import java.util.*;
import static com.example.astra.Studio.*;

/** One toolbar dispatch for both time tracks. Media callbacks are never used for a shot. */
public final class Shots {
    public interface State extends CameraKeys.Editor {
        String getSelectedClipId();
        String getProjectId();
        List<KeySync.Entry> getUndoStack();
        void saveHistorySnapshot(String action);
        void setSelectedClipId(String id);
        void setSelectedTrackType(String type);
        void setActiveToolSetting(String value);
        void setHasNullLayer(boolean enabled);
        void astraObserve();
        void astraRefresh();
        float getTotalProjectDuration();
        Timed astraSelectedClip();
        PlaneRender.Preview astraVisual(String token);
        CameraKeys.Point astraMarker(float time, String track, String id);
        boolean astraBelongs(CameraKeys.Point key, String type, String id);
    }
    public interface Source {
        String getTrackType();
    }
    public static boolean unbound(Source layer,List<?> all){
        int count=0;
        for(Object obj:all)if(layer.getTrackType().equals(((Source)obj).getTrackType()) && ++count>1)return false;
        return true;
    }
    public static boolean command(CameraKeys.Editor e,String name){
        if(!selected(e)){
            // Never let the old "delete null camera" fallback erase an unselected rig.
            return "Delete".equals(name) && e.getSelectedTrackType()==null && e.getHasNullLayer()
                && get(e,"getSelectedClipId")==null;
        }
        return action(e,name);
    }
    public interface Timed {
        float getStartSecs();
        float getDurationSecs();
    }
    public static boolean dark() {
        Activity a=foreground();
        Resources r=a==null?Resources.getSystem():a.getResources();
        return (r.getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
    }
    public static long surface(){return background() & 0xffffffffL;}
    public static int background(){return dark()?0xff000000:0xffffffff;}
    public static final int CYAN=0xff20e0fe;
    public static int accent(){return dark()?CYAN:0xff006679;}
    public static int blue(){return dark()?0xff72d4ff:0xff005b87;}
    public static int ink(){return dark()?0xfff8f8fa:0xff111111;}
    public static List<?> visible(List<?> clips,CameraKeys.Editor e) {
        float t=e.getCurrentTimeSecs();
        List<Object> result=new ArrayList<>();
        for(Object obj:clips) {
            Timed c=(Timed)obj;
            if(active(t,c.getStartSecs(),c.getDurationSecs()))result.add(obj);
        }
        return PlaneRender.order(result,((State)e).getProjectId(),t,e.getHasNullLayer(),true);
    }
    static boolean active(float t,float start,float length) {
        if (!(length>0 && t>=start)) return false;
        // Preserve sub-millisecond frame samples. Add authored millisecond
        // bounds as integers only when both really came from that grid.
        // 100 ms + 600 ms as floats rounds *above* 0.7f and otherwise
        // composites the outgoing and incoming filters on the same frame.
        long a=Math.round(start*1000d), n=Math.round(length*1000d);
        if (start==(float)(a/1000d) && length==(float)(n/1000d))
            return t < (float)((a+n)/1000d);
        return t < start+length;
    }
    static final String CAM="astra.camera", NIL="astra.null";
    static boolean selected(CameraKeys.Editor e){
        return CAM.equals(e.getSelectedTrackType()) || NIL.equals(e.getSelectedTrackType());
    }
    public static List<String> tools(List<String> items,CameraKeys.Editor e){
        if(ShakeEdits.selected(e)!=null)return Arrays.asList("Edit","Trim","Duplicate","Delete","Layers");
        if(CAM.equals(e.getSelectedTrackType()))return Arrays.asList("Trim","Duplicate","Delete","Move","View");
        if(NIL.equals(e.getSelectedTrackType()))return Arrays.asList("Trim","Duplicate","Delete","Move","Layers","View");
        if("adjustment".equals(e.getSelectedTrackType()) &&
            FilterLayers.isFilter(((FilterLayers.Editor)e).astraOwner())){
            List<String> tools=new ArrayList<>(items);
            tools.add(1,"+ Filter");
            return tools;
        }
        int pos=items.indexOf("Null Camera");
        if(pos<0)return items;
        List<String> copy=new ArrayList<>(items);
        copy.remove(pos);
        copy.addAll(Math.min(2,copy.size()),Arrays.asList("Camera","Null"));
        return copy;
    }
    static void select(CameraKeys.Editor editor,Rig r,int index){
        State e=(State)editor;
        e.setPlaying(false);
        e.setActiveToolSetting(null);
        e.setSelectedClipId(null);
        r.selectedIndex=index;
        e.setSelectedTrackType(index<0?null:r.layers.get(index).camera?CAM:NIL);
        e.setHasNullLayer(!r.layers.isEmpty());
        r.save(Rig.name(e));
        e.astraRefresh();
    }
    static void warn(String msg) {
        Activity a=foreground();
        if(a!=null)Toast.makeText(a,msg,Toast.LENGTH_SHORT).show();
    }
    // The AndroidView hosting a tall stack reports even the strips hidden
    // underneath Compose's action bar. Reserve real space above the bar.
    public static float timelineHeight(State state) {
        Activity a=foreground();
        if(a==null)return 175;
        Configuration cfg=a.getResources().getConfiguration();
        if(cfg.screenHeightDp<=cfg.screenWidthDp)return 175;
        int count=((FilterLayers.Editor)state).getOrderedLayerTokens().size();
        if(state.getProjectId()!=null)count+=Rig.load(state.getProjectId()).layers.size();
        float usable=Math.max(175f,Math.min(294f,cfg.screenHeightDp*.38f));
        return Math.min(usable,Math.max(175,36+Math.min(12,count)*21));
    }

    public static void resetToolbar(CameraKeys.Editor editor,String next){
        // Returning from a PIP used to keep the PIP tool offset, hiding
        // Add, Overlay, Camera and Null on the unselected toolbar.
        if(next!=null&&!"effect".equals(next)&&!selected(editor)&&!CAM.equals(next)&&!NIL.equals(next))return;
        if(Objects.equals(next,editor.getSelectedTrackType()))return;
        Object bar=get(editor,"getBottomToolsScrollState");
        if(bar==null)return;
        try{bar.getClass().getMethod("requestScrollToItem",int.class,int.class).invoke(bar,0,0);}
        catch(ReflectiveOperationException ignored){}
    }
    public static void choose(CameraKeys.Editor editor){
        Activity a=foreground();
        if(a==null)return;
        String[] choices={"Camera","Null"};
        dialog(a).setTitle("3D layers").setItems(choices,(d,i)->action(editor,choices[i]))
            .setNegativeButton("Cancel",null).show();
    }
    public static boolean action(CameraKeys.Editor editor,String name) {
        ShakeEdits.Row shake=ShakeEdits.selected(editor);
        if(shake!=null)return ShakeEdits.action((ShakeEdits.Host)editor,shake,name);
        if("adjustment".equals(editor.getSelectedTrackType()) &&
                ("Trim".equals(name)||"+ Filter".equals(name))) {
            FilterLayers.Editor state=(FilterLayers.Editor)editor;
            FilterLayers.Clip row=state.astraOwner();
            if(FilterLayers.isFilter(row)){
                editor.setPlaying(false);
                if("+ Filter".equals(name))FilterLayers.add(state);
                else if(foreground()!=null)filterRange(foreground(),state,row);
                return true;
            }
        }
        boolean add="Camera".equals(name)||"Null".equals(name);
        if(!selected(editor)&&!add)return false;
        State e=(State)editor;
        e.setPlaying(false);
        Rig r=Rig.load(Rig.name(e));
        int t=Rig.ms(e.getCurrentTimeSecs()), d=Rig.ms(e.getTotalProjectDuration());
        if(add) {
            if(d<=t)d=t+3000;
            KeySync.Change before=KeySync.layout(e,r);
            int idx=r.addLayerAt("Camera".equals(name),t,d);
            if(idx<0)warn(r.cameraAt(t)!=null?"Camera already here. Trim it or move to its end.":"Leave at least 0.10s for this layer.");
            else {KeySync.record(e,before,"Add "+name);select(e,r,idx);}
            return true;
        }
        int i=r.selectedIndex;
        if(i<0||i>=r.layers.size()){select(e,r,-1);return true;}
        Rig.Layer l=r.layers.get(i);
        Activity a=foreground();
        switch(name) {
            case "Delete":
            case "Duplicate":
            case "Split": {
                KeySync.Change before=KeySync.layout(e,r);
                int next;
                if("Delete".equals(name)){
                    if(!r.deleteLayer(i))break;
                    next=-1;
                }else if("Duplicate".equals(name)){
                    next=r.duplicateLayer(i,d);
                    if(next<0){warn("The next range is occupied. Trim first.");break;}
                }else{
                    next=r.splitLayer(i,t,d);
                    if(next<0){warn("Place the playhead inside the layer");break;}
                }
                KeySync.record(e,before,name+" "+l.label());
                select(e,r,next);
                if(next>=0)e.setCurrentTimeSecs(r.layers.get(next).start/1000f);
                break;
            }
            case "Key":
                if(!l.active(t)){warn("Move the playhead into this layer");break;}
                KeySync.quick(e,r,t);break;
            case "Trim":
                if(a!=null)trim(a,e,r,l,d,t);
                break;
            case "Layers":
                if(!l.camera && a!=null)members(a,e,r,l);
                break;
            case "View":
                if(a!=null)views(a,e,r);
                break;
            case "Move":
                if(!l.active(t))e.setCurrentTimeSecs(l.start/1000f);
                if(a!=null)new CameraPanel(a,e,i,0).show();
                break;
        }
        return true;
    }
    private static void views(Activity a, State editor, Rig rig) {
        String[] views = {"Active Camera", "Front", "Back", "Left", "Right", "Top", "Bottom", "Free 3D"};
        float[] pitch = {0, 0, 0, 0, 0, 90, -90};
        float[] yaw = {0, 0, 180, -90, 90, 0, 0};
        dialog(a).setTitle("Editing view").setItems(views,(di, which) -> {
            if (which == views.length-1) {
                freeView(a, editor, rig);
                return;
            }
            rig.editView(which == 0 ? null : pitch[which], yaw[which], true);
            editor.astraRefresh();
        }).show();
    }

    private static void freeView(Activity a, State editor, Rig rig) {
        LinearLayout values = new LinearLayout(a);
        values.setMotionEventSplittingEnabled(false);
        values.setOrientation(LinearLayout.VERTICAL);
        values.setPadding(dp(a,18),0,dp(a,18),0);
        ScenePose before=rig.editView;
        boolean parallel=rig.orthographicEditView;
        boolean[] keep={false};
        ArcDial pitch=new ArcDial(a), yaw=new ArcDial(a);
        pitch.setMax(1800);yaw.setMax(3600);
        boolean previous=before!=null&&!parallel;
        pitch.setProgress(previous?(int)Math.round(900+10*Math.toDegrees(Math.asin(
                Math.max(-1,Math.min(1,before.forward.y))))):650);
        yaw.setProgress(previous?(int)Math.round(1800+10*Math.toDegrees(
                Math.atan2(before.forward.x,before.forward.z))):2050);
        Runnable preview=()->{
            rig.editView((pitch.getProgress()-900)*.1f,(yaw.getProgress()-1800)*.1f,false);
            editor.astraRefresh();
        };
        for(ArcDial bar:Arrays.asList(pitch,yaw)){
            String name=bar==pitch?"Pitch":"Yaw";
            int zero=bar.getMax()/2;
            LinearLayout row=new LinearLayout(a);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            values.addView(row,-1,dp(a,49));
            TextView label=new TextView(a);
            label.setTextColor(ink());
            Runnable refresh=()->label.setText(String.format(Locale.ROOT,"%s  %.1f°",name,(bar.getProgress()-zero)*.1f));
            bar.onGestureStart(()->()->{refresh.run();preview.run();});
            refresh.run();
            label.setOnLongClickListener(v->{bar.setProgress(zero);refresh.run();preview.run();return true;});
            row.addView(label,new LinearLayout.LayoutParams(dp(a,118),-1));
            label.setGravity(android.view.Gravity.CENTER_VERTICAL);
            bar.setContentDescription(name);
            row.addView(bar,new LinearLayout.LayoutParams(0,-1,1));
            bar.setOnSeekBarChangeListener(new CameraPanel.Drag(){
                void change(int value){refresh.run();preview.run();}
            });
        }
        AlertDialog popup=dialog(a).setTitle("Free 3D view").setView(values)
                .setNegativeButton("Cancel",null).setPositiveButton("Apply",(di,which)->keep[0]=true).create();
        popup.setOnDismissListener(di->{
            if(keep[0])return;
            synchronized(rig){rig.editView=before;rig.orthographicEditView=parallel;}
            editor.astraRefresh();
        });
        popup.show();
        android.view.Window window=popup.getWindow();
        if(window!=null){
            window.setGravity(android.view.Gravity.BOTTOM);
            window.setDimAmount(.08f);
            window.setLayout(-1,-2);
        }
        preview.run();
    }

    static AlertDialog.Builder dialog(Activity a) {
        return new AlertDialog.Builder(a,dark()?android.R.style.Theme_Material_Dialog_Alert:
                                                     android.R.style.Theme_Material_Light_Dialog_Alert);
    }
    static void trim(Activity a,State e,Rig r,Rig.Layer l,int d,int t){
        LinearLayout rows=new LinearLayout(a);
        rows.setOrientation(LinearLayout.VERTICAL);
        int pad=dp(a,18); rows.setPadding(pad,0,pad,0);
        EditText[] box=new EditText[2];
        for(int i=0;i<2;i++){
            LinearLayout row=new LinearLayout(a);
            EditText x=box[i]=new EditText(a);
            x.setTextColor(ink()); x.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
            x.setText(Float.toString((i==0?l.start:l.out(d))/1000f));
            x.setContentDescription(i==0?"Start seconds":"End seconds");
            Button b=new Button(a); b.setText(i==0?"Start here":"End here");
            b.setOnClickListener(v->x.setText(Float.toString(t/1000f)));
            row.addView(x,new LinearLayout.LayoutParams(0,-2,1));row.addView(b);rows.addView(row);
        }
        AlertDialog dlg=dialog(a).setTitle("Trim · "+l.label()).setView(rows)
            .setNegativeButton("Cancel",null).setNeutralButton("Split",null).setPositiveButton("Apply",null).show();
        dlg.getButton(-3).setOnClickListener(v->{
            if(r.layers.indexOf(l)!=r.selectedIndex)return;
            if(t-l.start<Rig.MIN_DURATION_MS || l.out(d)-t<Rig.MIN_DURATION_MS){
                warn("Place the playhead inside the layer");return;
            }
            action(e,"Split");dlg.dismiss();
        });
        dlg.getButton(-1).setOnClickListener(v->{
            try {
                int from=Math.round(1000*Float.parseFloat(box[0].getText().toString().replace(',','.')));
                int to=Math.round(1000*Float.parseFloat(box[1].getText().toString().replace(',','.')));
                if(l.start==from && l.out(d)==to){dlg.dismiss();return;}
                KeySync.Change before=KeySync.layout(e,r);
                if(r.trim(l,from,to,d)){
                    KeySync.record(e,before,"Trim "+l.label());
                    select(e,r,r.layers.indexOf(l));dlg.dismiss();return;
                }
            }catch(NumberFormatException ignored){}
            warn("Check the range and overlapping layers");
        });
    }
    private static void filterRange(Activity a,FilterLayers.Editor e,FilterLayers.Clip owner){
        LinearLayout fields=new LinearLayout(a);
        fields.setOrientation(LinearLayout.VERTICAL);
        int pad=dp(a,18);fields.setPadding(pad,0,pad,0);
        EditText[] times=new EditText[2];
        for(int i=0;i<2;i++){
            LinearLayout row=new LinearLayout(a);
            EditText value=times[i]=new EditText(a);
            value.setSingleLine(true);value.setSelectAllOnFocus(true);
            value.setTextColor(ink());value.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
            value.setContentDescription(i==0?"Start seconds":"End seconds");
            value.setText(Float.toString(owner.getStartSecs()+(i==0?0:owner.getDurationSecs())));
            Button button=new Button(a);button.setText(i==0?"Start here":"End here");
            button.setOnClickListener(v->value.setText(Float.toString(e.getCurrentTimeSecs())));
            row.addView(value,new LinearLayout.LayoutParams(0,-2,1));row.addView(button);fields.addView(row);
        }
        AlertDialog dialog=dialog(a).setTitle("Trim · "+owner.getName()).setView(fields)
            .setNegativeButton("Cancel",null).setPositiveButton("Apply",null).show();
        dialog.getButton(-1).setOnClickListener(v->{
            try{
                float start=Float.parseFloat(times[0].getText().toString().replace(',','.'));
                float end=Float.parseFloat(times[1].getText().toString().replace(',','.'));
                if(Float.isFinite(start)&&Float.isFinite(end)&&start>=0&&
                    FilterLayers.trim(e,owner.getId(),Rig.ms(start),Rig.ms(end))){dialog.dismiss();return;}
            }catch(NumberFormatException ignored){}
            times[1].setError("Choose at least 0.10 s within the timeline");
        });
    }
    static void members(Activity a,State e,Rig r,Rig.Layer l){
        LinearLayout rows=new LinearLayout(a);rows.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll=new ScrollView(a);scroll.addView(rows);
        Set<String> draft=new LinkedHashSet<>(l.members);
        for(String kind:new String[]{"Main","Overlay","Text"}){
            int i=0;
            for(Object clip:(List<?>)get(e,"get"+kind+"Clips")){
                String id=(String)get(clip,"getId");
                memberOption(a, rows, r, l, draft, id, kind+" "+(++i)+" · "+get(clip,"getName"));
            }
        }
        for (Rig.Layer shot : r.layers) {
            if (shot.camera && l.start < shot.end && shot.start < l.end) {
                memberOption(a, rows, r, l, draft, shot.cameraMember(), shot.label());
            }
        }
        if(rows.getChildCount()==0) {warn("Add a video, photo or text first");return;}
        dialog(a).setTitle(l.label()+" · Layers").setView(scroll).setNegativeButton("Cancel",null)
            .setPositiveButton("Apply",(di,which)->{
                if(l.members.equals(draft))return;
                KeySync.Change before=KeySync.layout(e,r);
                synchronized(r){ l.members.clear();for(String id:draft)r.assign(l,id,true); }
                KeySync.record(e,before,"Link "+l.label());
                select(e,r,r.layers.indexOf(l));
            }).show();
    }

    private static void memberOption(Activity a, LinearLayout rows, Rig r, Rig.Layer l,
                                     Set<String> draft, String id, String label) {
        Rig.Layer owner=r.owner(l,id);
        CheckBox b=new CheckBox(a);
        b.setTextColor(ink());
        b.setText(label+(owner==null?"":"   ("+owner.label()+")"));
        b.setChecked(draft.contains(id));
        b.setEnabled(owner==null);
        if(owner!=null)b.setAlpha(.48f);
        b.setOnCheckedChangeListener((v,on)->{if(on)draft.add(id);else draft.remove(id);});
        rows.addView(b);
    }
}
