package com.example.astra;

import android.app.*;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.lang.ref.WeakReference;
import java.util.*;
import kotlin.Triple;
import kotlin.jvm.functions.Function1;

/** Adapters for the Compose editor in the pinned release. */
public final class Studio implements Function1<Context,View> {
    private static WeakReference<Activity> activity=new WeakReference<>(null);
    public static void init(Activity a){activity=new WeakReference<>(a); Rig.init(a);}
    static Activity foreground(){return activity.get();}
    private static final Map<Object,Boolean> gif=Collections.synchronizedMap(new WeakHashMap<>());
    private final Object[] fields;
    private final Object editor;
    public Studio(Object q,Object fps,Object rate,Object type,Object custom,Object dialog){
        fields=new Object[]{q,fps,rate,type,custom,dialog};editor=null;
    }
    public Studio(Object state){editor=state;fields=null;}
    static Object get(Object o,String name){
        try{return o.getClass().getMethod(name).invoke(o);}
        catch(ReflectiveOperationException e){throw new IllegalStateException(name,e);}
    }
    // Drawer adjustments can edit the clip before Bake. Restore the pre-drawer
    // version if it belongs to this media, while preserving unrelated edits.
    public static Object beforeCutout(Object clip,Object snapshot,String tool){
        if(snapshot==null||!"Cutout".equalsIgnoreCase(tool))return clip;
        String source="overlay".equals(get(clip,"getTrackType"))?"getOverlayClips":"getMainClips";
        for(Object candidate:(List<?>)get(snapshot,source)){
            if(Objects.equals(get(clip,"getId"),get(candidate,"getId"))
                &&Objects.equals(get(clip,"getMediaIdentity"),get(candidate,"getMediaIdentity")))return candidate;
        }
        return clip;
    }
    static float num(Object o,String name){return ((Number)get(o,"get"+name)).floatValue();}
    static float[] point(Object result){
        return new float[]{num(result,"TargetX"),num(result,"TargetY")};
    }
    private static float[] sample(List<?> list,float time,float[] fallback){
        int lo=0,hi=list.size();
        while(lo<hi){int m=(lo+hi)>>>1;if(num(list.get(m),"TimeSecs")<time)lo=m+1;else hi=m;}
        Object b=list.get(Math.min(lo,list.size()-1)),a=list.get(Math.max(0,lo-1));
        if(!(Boolean)get(a,"isValid")) return (Boolean)get(b,"isValid")?point(b):fallback;
        if(a==b||!(Boolean)get(b,"isValid"))return point(a);
        float dt=num(b,"TimeSecs")-num(a,"TimeSecs");
        float f=dt<=0?0:Math.max(0,Math.min(1,(time-num(a,"TimeSecs"))/dt));
        float[] p=point(a),q=point(b);
        return new float[]{p[0]+(q[0]-p[0])*f,p[1]+(q[1]-p[1])*f};
    }
    public static float[] aim(Object s,float width,float height){
        float[] uv={num(s,"MotionTrackAnchorX"),num(s,"MotionTrackAnchorY")};
        List<?> results=(List<?>)get(s,"getLastTrackingResults");
        if(!(Boolean)get(s,"isTrackingProcessing")&&!results.isEmpty()&&(Boolean)get(s,"isTrackingLocked"))
            uv=sample(results,num(s,"CurrentTimeSecs"),uv);
        Triple<?,?,?> layer=(Triple<?,?,?>)get(s,"getCurrentTargetLayerRenderTransform");
        Object t=layer.getFirst();
        float scale=num(t,"Scale");
        double a=Math.toRadians(num(t,"Rotation"));
        float x=(uv[0]-.5f)*width*scale*((Boolean)layer.getSecond()?-1:1);
        float y=(uv[1]-.5f)*height*scale*((Boolean)layer.getThird()?-1:1);
        // The host adds bias in the final offset. The inverse mapping already accounted for it.
        return new float[]{num(t,"X")+(float)(x*Math.cos(a)-y*Math.sin(a))-num(s,"MotionTrackBiasX"),
                num(t,"Y")+(float)(x*Math.sin(a)+y*Math.cos(a))-num(s,"MotionTrackBiasY")};
    }
    private static Object value(Object delegate,Object write){
        try{
            Class<?> type=Class.forName("androidx.compose.runtime.MutableState");
            if(write!=null)type.getMethod("setValue",Object.class).invoke(delegate,write);
            return type.getMethod("getValue").invoke(delegate);
        }catch(ReflectiveOperationException e){throw new IllegalStateException(e);}
    }
    static int dp(Context c,int v){return Math.round(c.getResources().getDisplayMetrics().density*v);}
    static TextView button(Context c,String text){
        TextView b=new TextView(c);
        b.setText(text);b.setTextColor(0xffffbe5d);b.setTextSize(14);b.setGravity(Gravity.CENTER);
        b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        b.setPadding(dp(c,8),0,dp(c,8),0);
        b.setMinHeight(dp(c,46));b.setFocusable(true);
        GradientDrawable bg=new GradientDrawable();bg.setColor(0xff23262a);bg.setCornerRadius(dp(c,9));
        b.setBackground(bg);return b;
    }
    private static final String[][] choices={
        {"144p","240p","360p","480p","720p","1080p","2K","4K"},
        {"10","24","30","60","120","Max"},
        {"Low","Medium","High","Custom"},
        {"MP4","Current frame · PNG","GIF","WebM Alpha"}};
    private static final String[] labels={"Quality","FPS","Bitrate","Format"};
    private static final String[] types={"Video","Frame","Video","WebM Alpha"};
    int selected(int i){
        String current=String.valueOf(value(fields[i],null));
        if(i==3 && current.equals("Video") && gif.containsKey(fields[3]))return 2;
        String[] keys=i==3?types:choices[i];
        for(int k=0;k<keys.length;k++) if(keys[k].equalsIgnoreCase(current)) return k;
        return -1;
    }
    private void choose(Context c,int i,Runnable changed){
        new AlertDialog.Builder(c).setTitle(labels[i]).setSingleChoiceItems(choices[i],selected(i),(dlg,k)->{
            dlg.dismiss();
            if(i==3){
                gif.clear();
                if(k==2)gif.put(fields[3],true);
            }
            if(i==2&&k==3)value(fields[5],true);
            else value(fields[i],i==3?types[k]:choices[i][k]);
            changed.run();
        }).show();
    }
    @Override public View invoke(Context context){
        Activity a=activity.get();Context c=a==null?context:a;
        if(editor!=null){
            LinearLayout bar=new LinearLayout(c);
            bar.setLayoutParams(new ViewGroup.LayoutParams(-1,-2));
            String[] titles={"Move Cam","+ Camera","+ Null"};
            for(int i=0;i<titles.length;i++){
                final int mode=i;
                TextView b=button(c,titles[i]);b.setPadding(0,0,0,0);b.setTextSize(12);
                b.setSingleLine(true);if(i==2)b.setTextColor(0xff72d4ff);
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(c,48),i==0?1.2f:1f);
                lp.setMargins(3,0,3,0);
                bar.addView(b,lp);
                b.setOnClickListener(v->{
                    Rig rig=Rig.load(Rig.name(editor));
                    int duration=Math.max(1,Rig.ms(num(editor,"TotalProjectDuration")));
                    int time=Math.min(duration,Rig.ms(num(editor,"CurrentTimeSecs")));
                    if(mode==1||mode==2){
                        int idx=rig.addLayerAt(mode==1,time<duration?time:0,duration);
                        rig.save(Rig.name(editor));
                        if(!(Boolean)get(editor,"getHasNullLayer"))get(editor,"toggleNullCameraLayer");
                        get(editor,"astraRefresh");
                        new CameraPanel(c,editor,idx,0).show();
                    }else{
                        int target=Math.max(0,Math.min(rig.selectedIndex,Math.max(0,rig.layers.size()-1)));
                        new CameraPanel(c,editor,target,0).show();
                    }
                });
            }
            return bar;
        }
        LinearLayout rows=new LinearLayout(c);rows.setOrientation(LinearLayout.VERTICAL);
        rows.setLayoutParams(new ViewGroup.LayoutParams(-1,-2));
        TextView[] values=new TextView[4];
        TextView hint=new TextView(c);hint.setTextColor(0xffbdc2c9);hint.setTextSize(12);
        Runnable refresh=()->{
            int format=selected(3);
            for(int i=0;i<4;i++){
                int k=selected(i);
                String label=k<0?String.valueOf(value(fields[i],null)):choices[i][k];
                if(i==2 && k==3)label=value(fields[4],null)+" Mbps";
                values[i].setText(label+"   ▾");
                values[i].setContentDescription(labels[i]+" "+label);
                ((View)values[i].getParent()).setVisibility(format==1&&(i==1||i==2)?View.GONE:View.VISIBLE);
            }
            hint.setText(format==2?"Renders MP4 first, then opens Save GIF · 12 fps, up to 540 px.":"");
            hint.setVisibility(format==2?View.VISIBLE:View.GONE);
        };
        for(int i=0;i<4;i++){
            final int row=i;
            LinearLayout line=new LinearLayout(c);line.setGravity(Gravity.CENTER_VERTICAL);
            TextView key=new TextView(c);key.setText(labels[i]);key.setTextColor(0xffe9ebef);key.setTextSize(15);
            line.addView(key,new LinearLayout.LayoutParams(0,-2,1));
            values[i]=button(c,"");line.addView(values[i],new LinearLayout.LayoutParams(-2,dp(c,46)));
            line.setPadding(0,dp(c,3),0,dp(c,3));
            View.OnClickListener open=v->choose(c,row,refresh);
            values[i].setOnClickListener(open);line.setOnClickListener(open);
            if(i==3)values[i].setTag("export_format_webm_alpha");
            rows.addView(line,new LinearLayout.LayoutParams(-1,-2));
        }
        rows.addView(hint);refresh.run();
        rows.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            public void onViewAttachedToWindow(View v){v.postDelayed(new Runnable(){
                public void run(){
                    if(!v.isAttachedToWindow())return;
                    if(selected(2)==3)refresh.run();
                    v.postDelayed(this,800);
                }
            },800);}
            public void onViewDetachedFromWindow(View v){}
        });
        return rows;
    }
    public static void afterExport(Object format,Object result){
        if(!gif.containsKey(format)||!(Boolean)get(result,"getSuccess"))return;
        Uri uri=(Uri)get(result,"getOutputUri");
        File file=(File)get(result,"getOutputFile");
        Activity a=activity.get();
        if(a!=null && (uri!=null||file!=null)){
            Uri source=file!=null&&file.isFile()?Uri.fromFile(file):uri;
            if(source!=null)a.runOnUiThread(()->AstraTools.render(a,source,true));
        }
    }
}
