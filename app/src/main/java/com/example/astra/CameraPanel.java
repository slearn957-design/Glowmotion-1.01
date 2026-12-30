package com.example.astra;

import android.app.*;
import android.graphics.*;
import android.graphics.drawable.ColorDrawable;
import android.view.*;
import android.widget.*;
import java.util.*;
import static com.example.astra.Studio.*;

/** Compact, scrollable Move drawer. Only edits the currently selected strip. */
public final class CameraPanel {
    static volatile int dock,timelineTopY;
    public static void measured(int pixels){dock=pixels;}
    public static void timelineTop(int y){timelineTopY=y;}
    final Activity a;
    final Dialog dialog;
    final CameraKeys.Editor e;
    final Rig rig;
    final Rig.Layer layer;
    final Rig.Track before=new Rig.Track();
    final int duration,original;
    final LinearLayout root;
    final SeekBar seek;
    final SeekBar[] axes=new SeekBar[Rig.AXES];
    final TextView[] labels=new TextView[Rig.AXES];
    final String[] names={"X","Y","Z","Pitch","Yaw","Roll","Orbit tilt","Orbit pan","Pivot X","Pivot Y","Pivot Z","Zoom"};
    final int[] span={3000,3000,3000,3600,3600,3600,3600,3600,3000,3000,3000,400};
    final KeySync.FrameSteps frames=new KeySync.FrameSteps();
    final TextView key,clock,component;
    final LinearLayout[] axisRows=new LinearLayout[Rig.AXES];
    LinearLayout travel;
    int page;
    int time;
    boolean applied,rotation;
    final Ruler ruler;
    CameraPanel(Activity activity,CameraKeys.Editor editor,int index,int unused){
        a=activity;e=editor;rig=Rig.load(Rig.name(e));layer=rig.layers.get(index);
        before.putAll(layer.track);
        duration=Math.max(1,Rig.ms(num(e,"TotalProjectDuration")));
        time=original=Rig.ms(e.getCurrentTimeSecs());
        dialog=new Dialog(a,Shots.dark()?android.R.style.Theme_Material_Dialog_NoActionBar:android.R.style.Theme_Material_Light_Dialog_NoActionBar);
        root=column(); root.setBackgroundColor(Shots.background());
        // Two fingers on different rows must not race to edit one pose.
        root.setMotionEventSplittingEnabled(false);
        root.setPadding(dp(a,6),dp(a,3),dp(a,6),dp(a,4));
        LinearLayout top=row(root);
        text(top,layer.label(),null);
        key=text(top,"+ Key",this::toggle);
        component=text(top,"Position",this::switchComponent);
        text(top,"Cancel",dialog::dismiss);
        text(top,"Apply",()->{applied=true;KeySync.apply((Shots.State)e,rig,layer,before);dialog.dismiss();});
        for(int i=0;i<top.getChildCount();i++)top.getChildAt(i).getLayoutParams().height=dp(a,44);
        ruler=new Ruler();
        root.addView(ruler,-1,dp(a,layer.camera?16:22));
        LinearLayout timing=row(root);
        text(timing,"◀",()->step(-1));
        seek=new SeekBar(a);seek.setMax(duration);seek.setContentDescription("Timeline");
        timing.addView(seek,new LinearLayout.LayoutParams(0,dp(a,36),4f));
        clock=text(timing,"",this::timeDialog);clock.setTextSize(11);
        text(timing,"▶",()->step(1));
        seek.setOnSeekBarChangeListener(new Drag(){void change(int p){go(p);}});
        ScrollView sc=new ScrollView(a);
        LinearLayout values=column();sc.addView(values);
        root.addView(sc,new LinearLayout.LayoutParams(-1,0,1));
        if(layer.camera){
            LinearLayout modes=row(values);
            text(modes,"Move",()->page(0));
            text(modes,"Turn",()->page(1));
            text(modes,"Travel",()->page(2));
            text(modes,"Orbit",()->page(3));
            text(modes,"Pivot",()->page(4));
            text(modes,"Lens",()->page(5));
            travel=column();travel.setVisibility(View.GONE);values.addView(travel);
            LinearLayout line=row(travel);
            text(line,"Left",()->travel(-30,0,0));
            text(line,"Forward",()->travel(0,0,50));
            text(line,"Right",()->travel(30,0,0));
            line=row(travel);
            text(line,"Up",()->travel(0,-30,0));
            text(line,"Back",()->travel(0,0,-50));
            text(line,"Down",()->travel(0,30,0));
        }
        for(int i=0;i<(layer.camera?axes.length:6);i++){
            int axis=i;
            LinearLayout row=axisRows[i]=row(values);
            row.setVisibility(i<3?View.VISIBLE:View.GONE);
            TextView label=labels[i]=text(row,names[i],()->number(axis));
            label.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
            label.setLayoutParams(new LinearLayout.LayoutParams(dp(a,120),dp(a,38)));
            label.setOnLongClickListener(v->{write(axis,axis==2&&layer.camera?-5:0);return true;});
            ArcDial bar=new ArcDial(a);axes[i]=bar;
            bar.setContentDescription(names[i]);
            bar.onGestureStart(()->{
                final int at=time;
                Runnable undo=layer.track.restorePoint(rig,at);
                return ()->{undo.run();refresh();get(e,"astraRefresh");};
            });
            bar.setMax(2*span[i]);row.addView(bar,new LinearLayout.LayoutParams(0,dp(a,38),1));
            bar.setOnSeekBarChangeListener(new Drag(){
                void change(int v){write(axis,(v-span[axis])/units(axis));}
            });
        }
        dialog.setOnDismissListener(di->{
            if(!applied){
                synchronized(rig){layer.track.clear();layer.track.putAll(before);}
                e.setCurrentTimeSecs(original/1000f);
            }
            get(e,"astraRefresh");
        });
        refresh();
    }
    void switchComponent() {
        page(page==0?1:0);
    }
    static float units(int axis){
        if(axis>=3 && axis<=7)return 10f;
        return axis==2||axis==10||axis==Rig.LENS?100f:1f;
    }
    void page(int next) {
        page=next;
        rotation=page==1;
        component.setText(new String[]{"Position","Rotation","Travel","Orbit","Pivot","Lens"}[page]);
        component.setContentDescription(component.getText()+" controls");
        for(int i=0;i<axisRows.length && axisRows[i]!=null;i++){
            int tab=i<3?0:i<6?1:i<8?3:i<Rig.LENS?4:5;
            axisRows[i].setVisibility(tab==page?View.VISIBLE:View.GONE);
        }
        if(travel!=null)travel.setVisibility(page==2?View.VISIBLE:View.GONE);
    }
    void travel(int right,int down,int forward){
        if(!layer.active(time))return;
        float[] value=pose();
        ScenePose.travel(value,right,down,forward);
        for(int i=0;i<3;i++)if(Math.abs(value[i])*units(i)>span[i]){
            Shots.warn("At the edge of the current range");return;
        }
        savePose(value);
    }

    void step(int direction){
        int fps;
        try{fps=Integer.parseInt(String.valueOf(get(e,"getSelectedFps")).replaceAll("[^0-9]",""));}
        catch(NumberFormatException ignored){fps=60;}
        go(frames.next(time,layer.start,fps,direction));
    }
    void number(int i){
        EditText box=new EditText(a);
        box.setTextColor(Shots.ink());box.setText(Float.toString(i==Rig.LENS?(float)Math.pow(2,pose()[i]):pose()[i]));box.selectAll();
        box.setInputType(0x3002);
        Shots.dialog(a).setTitle(names[i]).setView(box).setNegativeButton("Cancel",null)
            .setPositiveButton("Apply",(di,w)->{
                try{
                    float n=Float.parseFloat(box.getText().toString().replace(',','.'));
                    if(i==Rig.LENS)n=(float)(Math.log(n)/Math.log(2));
                    if(!Float.isFinite(n) || Math.abs(n)*units(i)>span[i])throw new NumberFormatException();
                    write(i,n);
                }catch(NumberFormatException bad){Shots.warn("Value outside slider range");}
            }).show();
    }
    void timeDialog() {
        EditText field=new EditText(a);
        field.setTextColor(Shots.ink());
        field.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        field.setText(String.format(Locale.ROOT,"%.3f",time/1000f));
        field.selectAll();
        AlertDialog.Builder builder=Shots.dialog(a).setTitle("Time in seconds").setView(field)
            .setNegativeButton("Cancel",null).setPositiveButton("Seek",null);
        if(KeySync.has(layer,time))builder.setNeutralButton("Move key",null);
        AlertDialog popup=builder.show();
        popup.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->changeTime(popup,field,false));
        if(KeySync.has(layer,time))popup.getButton(AlertDialog.BUTTON_NEUTRAL)
            .setOnClickListener(v->changeTime(popup,field,true));
    }

    void changeTime(AlertDialog popup, EditText field, boolean move) {
        float seconds;
        try {
            seconds=Float.parseFloat(field.getText().toString().replace(',','.'));
            if(!Float.isFinite(seconds) || seconds<0 || seconds>duration/1000f)throw new NumberFormatException();
        }catch(NumberFormatException invalid){
            field.setError("Enter a time within the project");
            return;
        }
        int target=Rig.ms(seconds);
        if(move) {
            synchronized(rig) {
                if(!KeySync.move(layer,time,target)) {
                    field.setError("Choose a free time inside this layer");
                    return;
                }
            }
            get(e,"astraRefresh");
        }
        go(target);
        popup.dismiss();
    }

    void go(int ms){time=Math.max(0,Math.min(duration,ms)); e.setCurrentTimeSecs(time/1000f);refresh();}
    float[] pose(){
        return KeySync.pose(layer,time);
    }
    void write(int axis,float n){
        if(!layer.active(time))return;
        float[] p=pose();p[axis]=n;
        savePose(p);
    }
    void savePose(float[] p){
        synchronized(rig){
            Rig.Key previous = layer.track.get(time);
            layer.track.put(time,new Rig.Key(p,previous != null && previous.jump));
        }
        refresh();get(e,"astraRefresh");
    }
    void toggle(){
        if(!layer.active(time))return;
        synchronized(rig){
            KeySync.toggle(layer,time);
        }
        refresh();get(e,"astraRefresh");
    }
    void refresh(){
        float[] p=pose();
        seek.setProgress(time);ruler.invalidate();
        clock.setText(String.format(Locale.ROOT,"%.3fs",time/1000f));
        key.setText(KeySync.has(layer,time)?"− Key":"+ Key");
        boolean enabled=layer.active(time);
        key.setEnabled(enabled);key.setAlpha(enabled?1f:.35f);
        for(int i=0;i<axes.length&&axes[i]!=null;i++){
            axes[i].setEnabled(enabled);
            axes[i].setProgress(span[i]+Math.round(p[i]*units(i)));
            labels[i].setText(names[i]+"  "+display(i,p[i]));
        }
    }
    static String display(int axis,float value) {
        if(axis==Rig.LENS)return String.format(Locale.ROOT,"%.3f×",Math.pow(2,value));
        if(axis==2||axis==10)return String.format(Locale.ROOT,"%.2f",value);
        int hundredths=Math.round(value*100);
        String n=hundredths%100==0 ? Integer.toString(hundredths/100) : Float.toString(hundredths/100f);
        return axis>=3&&axis<=7 ? n+"°":n;
    }
    LinearLayout column(){LinearLayout v=new LinearLayout(a);v.setOrientation(LinearLayout.VERTICAL);return v;}
    LinearLayout row(LinearLayout parent){LinearLayout v=new LinearLayout(a);v.setGravity(Gravity.CENTER_VERTICAL);parent.addView(v,-1,-2);return v;}
    TextView text(LinearLayout parent,String title,Runnable action){
        TextView b=new TextView(a);b.setText(title);b.setTextSize(12);
        b.setTextColor(action==null?Shots.ink():Shots.accent());b.setGravity(Gravity.CENTER);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        if(action!=null)b.setOnClickListener(v->action.run());
        parent.addView(b,new LinearLayout.LayoutParams(0,dp(a,36),1));return b;
    }
    static abstract class Drag implements SeekBar.OnSeekBarChangeListener{
        abstract void change(int p);
        public void onProgressChanged(SeekBar b,int p,boolean user){if(user)change(p);}
        public void onStartTrackingTouch(SeekBar b){}
        public void onStopTrackingTouch(SeekBar b){}
    }
    final class Ruler extends View{
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        Ruler(){super(a);setContentDescription(layer.label()+" timeline");}
        float x(int ms){return dp(a,48)+(getWidth()-dp(a,56))*((float)ms/duration);}
        void lane(Canvas c,Rig.Layer l,float y){
            p.setColor(l.camera?Shots.accent():Shots.blue());p.setTextSize(dp(a,9));
            c.drawText(l.camera?"Camera":"Null",dp(a,3),y+dp(a,3),p);
            c.drawLine(x(l.start),y,x(l.out(duration)),y,p);
            for(int t:l.track.keySet())if(l.active(t)){
                c.save();c.translate(x(t),y);c.rotate(45);int r=dp(a,3);c.drawRect(-r,-r,r,r,p);c.restore();
            }
        }
        public void onDraw(Canvas c){
            if(!layer.camera)for(Rig.Layer other:rig.layers)if(other.camera)lane(c,other,getHeight()*.25f);
            lane(c,layer,getHeight()*(layer.camera?.5f:.75f));
            p.setColor(Shots.ink());c.drawRect(x(time),0,x(time)+dp(a,1),getHeight(),p);
        }
        public boolean onTouchEvent(MotionEvent ev){
            if(ev.getActionMasked()==MotionEvent.ACTION_UP){
                float pos=ev.getX(),near=dp(a,9);
                int ms=Math.round(duration*(pos-x(0))/(x(duration)-x(0)));
                for(int k:layer.track.keySet())if(layer.active(k)&&Math.abs(pos-x(k))<near){near=Math.abs(pos-x(k));ms=k;}
                go(ms);performClick();
            }return true;
        }
        public boolean performClick(){super.performClick();return true;}
    }
    void show(){
        dialog.setContentView(root);
        Window w=dialog.getWindow();w.setGravity(Gravity.BOTTOM);
        w.setBackgroundDrawable(new ColorDrawable(Shots.background()));
        w.setDimAmount(0);w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        dialog.show();
        Rect r=new Rect();a.getWindow().getDecorView().getWindowVisibleDisplayFrame(r);
        int h=Math.round(r.height()*.35f);
        // The row begins BELOW the lane heading and its ruler. The dock has
        // its own ruler, so it can use that band. Keep the player controls
        // clear, and retain the scroll fallback on short landscape screens.
        if(timelineTopY>r.top && timelineTopY<r.bottom-dp(a,152)){
            int heading=dp(a,layer.camera?48:26);
            h=Math.min(h,r.bottom-timelineTopY+heading);
        }
        w.setLayout(-1,Math.min(h,dp(a,layer.camera?260:230)));
    }
}
