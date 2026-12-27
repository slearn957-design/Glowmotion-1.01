package com.example.astra;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.ColorDrawable;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.util.*;
import static com.example.astra.Studio.*;

/** The tool occupies only the sequencer's measured space, below the canvas. */
public final class CameraPanel {
    static volatile int dock;
    public static void measured(int pixels){dock=pixels;}
    static final int GOLD=0xffffb749, BLUE=0xff72d4ff, TEXT=0xffc9ced6, BG=0xff141619;
    final Context c;
    final Object state;
    final String id;
    final Rig rig;
    final Dialog dialog;
    final int duration;
    final java.util.List<Rig.Layer> backup;
    final int oldCameras,oldNulls;
    final boolean oldConfig;
    final Map<Rig.Track,Rig.Track> planes=new LinkedHashMap<>();
    final ArrayList<String> names=new ArrayList<>();
    final ArrayList<Rig.Track> lanes=new ArrayList<>();
    final LinearLayout root,body;
    final TextView clockText,layersTab,moveTab,guideTab,jump;
    final String[] views={"Front","Side","Top"}, axes={"X","Y","Z","Roll","Yaw"};
    final int[] range={1400,1400,3000,180,360};
    final SeekBar slider;
    final ArrayList<Bar> bars=new ArrayList<>();
    final ArrayList<TextView> tabs=new ArrayList<>();
    final int margin;
    int time,selected,view=1,page,axis;
    boolean committed,syncing;
    float[] pose=new float[5];
    Guide guide;
    Bar mini;
    SeekBar value;
    TextView readout;
    ScrollView trackList;
    LinearLayout choices;
    TextView trim,crop,remove;
    CameraPanel(Context context,Object editor){this(context,editor,-1,0);}
    CameraPanel(Context context,Object editor,int target,int add){
        c=context;state=editor;id=Rig.name(editor);rig=Rig.load(id);
        time=Rig.ms(num(editor,"CurrentTimeSecs"));
        duration=Math.max(1,Rig.ms(num(editor,"TotalProjectDuration")));
        time=Math.min(time,duration);
        margin=dp(c,2);
        backup=rig.snapshot();oldCameras=rig.nextCam;oldNulls=rig.nextNull;oldConfig=rig.configured;
        try{state.getClass().getMethod("setPlaying",boolean.class).invoke(state,false);}
        catch(ReflectiveOperationException ignored){}
        if(add!=0){
            if(!rig.configured && rig.tracks[0].isEmpty() && rig.tracks[1].isEmpty())rig.clearLayers();
            rig.addLayer(add==1,time<duration?time:0);
            target=rig.layers.size()-1;
        }
        rebuild();
        selected=Math.max(0,Math.min(target,lanes.size()-1));
        dialog=new Dialog(c,android.R.style.Theme_Material_NoActionBar);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        root=column();root.setPadding(dp(c,7),margin,dp(c,7),margin);root.setBackgroundColor(BG);
        LinearLayout top=row(root,36);
        layersTab=action(top,"Layers",()->showPage(0));
        moveTab=action(top,"Move",()->showPage(1));
        guideTab=action(top,"Side ▾",()->{if(page==2)view=(view+1)%3;showPage(2);});
        action(top,"Cancel",dialog::dismiss);
        action(top,"Apply",()->{
            if(!(Boolean)get(state,"getHasNullLayer")&&!rig.layers.isEmpty())get(state,"toggleNullCameraLayer");
            rig.configured=true;rig.save(id);committed=true;dialog.dismiss();
        });
        body=column();root.addView(body,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout transport=row(root,38);
        clockText=action(transport,"",this::showKeys);
        clockText.setTextSize(11);
        action(transport,"◀",()->seek(-1));
        slider=new SeekBar(c);slider.setMax(duration);slider.setContentDescription("Camera playhead");
        slider.setProgressTintList(android.content.res.ColorStateList.valueOf(GOLD));
        transport.addView(slider,new LinearLayout.LayoutParams(0,-1,3.5f));
        slider.setOnSeekBarChangeListener(new Listener(){
            public void onProgressChanged(SeekBar s,int ms,boolean user){if(user)go(ms);}
        });
        action(transport,"▶",()->seek(1));
        LinearLayout edit=row(root,36);
        action(edit,"+ Key",()->write(false));
        jump=action(edit,"Jump",()->write(!isJump()));
        action(edit,"Delete key",()->{if(current()!=null)synchronized(rig){current().remove(time);}refresh();});
        action(edit,"Reset",()->{pose=new float[5];write(false);refresh();});
        dialog.setOnDismissListener(d->{
            if(!committed){
                synchronized(rig){
                    rig.restore(backup,oldCameras,oldNulls);rig.configured=oldConfig;
                    for(Map.Entry<Rig.Track,Rig.Track> e:planes.entrySet()){
                        e.getKey().clear();e.getKey().putAll(e.getValue());
                    }
                }
            }
            get(state,"astraRefresh");
        });
        showPage(0);
    }
    abstract static class Listener implements SeekBar.OnSeekBarChangeListener{
        public void onStartTrackingTouch(SeekBar b){}
        public void onStopTrackingTouch(SeekBar b){}
    }
    LinearLayout column(){LinearLayout l=new LinearLayout(c);l.setOrientation(1);return l;}
    LinearLayout row(LinearLayout parent,int h){
        LinearLayout r=new LinearLayout(c);r.setGravity(Gravity.CENTER_VERTICAL);parent.addView(r,-1,dp(c,h));return r;
    }
    TextView action(LinearLayout l,String name,Runnable f){
        TextView b=button(c,name);b.setSingleLine(true);b.setTextSize(12);
        b.setMinHeight(0);b.setPadding(0,0,0,0);b.setTextColor(TEXT);
        b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-1,1);
        p.setMargins(margin,margin,margin,margin);l.addView(b,p);b.setOnClickListener(v->f.run());return b;
    }
    void show(){
        dialog.setContentView(root);
        Window w=dialog.getWindow();w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        w.setGravity(Gravity.BOTTOM);w.setDimAmount(0);
        // The available space is measured in pixels by the same onSizeChanged
        // that locks the editor drawer. The controls scroll within that bound.
        int h=dock>0?dock:Math.min(dp(c,264),c.getResources().getDisplayMetrics().heightPixels/3);
        w.setLayout(-1,h);dialog.show();w.setLayout(-1,h);
    }
    void rebuild(){
        names.clear();lanes.clear();
        for(Rig.Layer l:rig.layers){names.add(l.label());lanes.add(l.track);}
        for(String kind:new String[]{"Main","Overlay"}){
            int n=0;
            for(Object clip:(java.util.List<?>)get(state,"get"+kind+"Clips")){
                String name=String.valueOf(get(clip,"getName"));
                names.add((kind.equals("Main")?"Main ":"PIP ")+(++n)+" · "+name);
                Rig.Track tr=rig.plane((String)get(clip,"getId"));
                if(!planes.containsKey(tr)){Rig.Track original=new Rig.Track();original.putAll(tr);planes.put(tr,original);}
                lanes.add(tr);
            }
        }
    }
    Rig.Track current(){return selected<lanes.size()?lanes.get(selected):null;}
    Rig.Layer layer(){return selected<rig.layers.size()?rig.layers.get(selected):null;}
    int color(int i){return i>=rig.layers.size()?0xff91d0b4:rig.layers.get(i).camera?GOLD:BLUE;}
    void add(boolean camera){
        rig.addLayer(camera,time<duration?time:0);
        if(time>=duration)go(0);
        selected=rig.layers.size()-1;rebuild();showPage(0);
    }
    void deleteLayer(){
        if(layer()==null)return;
        new AlertDialog.Builder(c).setTitle("Delete "+names.get(selected)+"?").setMessage("Only this layer and its keys will be removed.")
            .setNegativeButton("Cancel",null).setPositiveButton("Delete layer",(d,k)->{
                synchronized(rig){rig.layers.remove(selected);}
                rebuild();selected=Math.max(0,Math.min(lanes.size()-1,selected));showPage(0);
            }).show();
    }
    void choose(int n){
        selected=n;axis=0;
        Rig.Layer l=layer();
        if(l!=null&&!l.active(time)&&l.start<duration)go(l.start);
        if(page==0)refresh();else showPage(page==3?1:page);
    }
    void showPage(int next){
        if(lanes.isEmpty()||next==3&&(layer()==null||!layer().camera))next=0;
        page=next;body.removeAllViews();bars.clear();tabs.clear();guide=null;
        value=null;readout=null;mini=null;choices=null;trackList=null;
        layersTab.setTextColor(page==0?GOLD:TEXT);moveTab.setTextColor(page==1?GOLD:TEXT);
        guideTab.setText(views[view]+" ▾");guideTab.setTextColor(page==2?GOLD:TEXT);
        if(page==0){
            LinearLayout add=row(body,36);
            action(add,"+ Camera",()->add(true)).setTextColor(GOLD);
            action(add,"+ Null",()->add(false)).setTextColor(BLUE);
            trim=action(add,"Trim",this::trimDialog);
            crop=action(add,"Crop",()->showPage(3));
            remove=action(add,"Delete",this::deleteLayer);
            trackList=new ScrollView(c);trackList.setVerticalScrollBarEnabled(true);
            body.addView(trackList,new LinearLayout.LayoutParams(-1,0,1));
            LinearLayout lines=column();trackList.addView(lines);
            for(int i=0;i<lanes.size();i++){
                final int index=i;
                LinearLayout line=row(lines,40);
                TextView tab=action(line,names.get(i),()->choose(index));
                tab.setLayoutParams(new LinearLayout.LayoutParams(dp(c,85),dp(c,36)));tabs.add(tab);
                Bar bar=new Bar(i);bars.add(bar);
                line.addView(bar,new LinearLayout.LayoutParams(0,-1,1));
            }
            if(lanes.isEmpty()){
                TextView blank=new TextView(c);blank.setText("Add a Camera or Null to begin");blank.setGravity(Gravity.CENTER);
                lines.addView(blank,-1,dp(c,60));
            }
            final ScrollView list=trackList;
            list.post(()->list.scrollTo(0,Math.max(0,(selected+1)*dp(c,40)-list.getHeight())));
        }else{
            HorizontalScrollView h=new HorizontalScrollView(c);body.addView(h,-1,dp(c,36));
            LinearLayout row=new LinearLayout(c);h.addView(row,-2,dp(c,36));
            for(int i=0;i<lanes.size();i++){
                final int k=i;TextView b=action(row,names.get(i),()->choose(k));
                b.setLayoutParams(new LinearLayout.LayoutParams(dp(c,i<rig.layers.size()?86:134),dp(c,34)));tabs.add(b);
            }
            TextView chosen=tabs.get(selected);h.post(()->h.scrollTo(Math.max(0,chosen.getLeft()-dp(c,8)),0));
            if(page==2){
                guide=new Guide(c);body.addView(guide,new LinearLayout.LayoutParams(-1,0,1));
            }else{
                ScrollView scroll=new ScrollView(c);LinearLayout stack=column();scroll.addView(stack);
                body.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
                choices=row(stack,36);
                if(page==1){
                    for(int i=0;i<(layer()!=null?5:4);i++){
                        final int k=i;action(choices,axes[i],()->{axis=k;refresh();});
                    }
                }else{
                    action(choices,"Crop to frame",()->{axis=5;refresh();}).setLayoutParams(new LinearLayout.LayoutParams(0,-1,2));
                    action(choices,"X",()->{axis=0;refresh();});
                    action(choices,"Y",()->{axis=1;refresh();});
                    action(choices,"Full",()->{layer().crop=100;axis=5;refresh();});
                    axis=5;
                }
                LinearLayout adjust=row(stack,43);
                readout=action(adjust,"",()->{
                    if(axis==5)layer().crop=100;
                    else {pose[axis]=0;write(isJump());}refresh();
                });
                value=new SeekBar(c);value.setProgressTintList(android.content.res.ColorStateList.valueOf(GOLD));
                adjust.addView(value,new LinearLayout.LayoutParams(0,-1,3));
                value.setOnSeekBarChangeListener(new Listener(){
                    public void onProgressChanged(SeekBar b,int p,boolean user){
                        if(syncing||!user)return;
                        if(axis==5){layer().crop=100+p;update();}
                        else{pose[axis]=p-range[axis];write(isJump());}
                    }
                });
            }
            mini=new Bar(selected);body.addView(mini,-1,dp(c,29));
        }
        refresh();
    }
    void go(int ms){
        time=Math.max(0,Math.min(duration,ms));
        try{state.getClass().getMethod("setCurrentTimeSecs",float.class).invoke(state,time/1000f);}
        catch(ReflectiveOperationException e){throw new IllegalStateException(e);}
        refresh();
    }
    void seek(int d){
        Integer next=current()==null?null:(d>0?current().higherKey(time):current().lowerKey(time));
        Rig.Layer l=layer();
        if(next!=null && l!=null&&!l.active(next))next=null;
        go(next==null?time+d*100:next);
    }
    String seconds(int ms){return String.format(Locale.US,"%.3f",ms/1000f);}
    void trimDialog(){
        Rig.Layer l=layer();if(l==null)return;
        LinearLayout main=column();main.setPadding(dp(c,18),0,dp(c,18),0);
        EditText[] boxes=new EditText[2];
        for(int i=0;i<2;i++){
            final int k=i;
            LinearLayout row=row(main,54);
            TextView title=new TextView(c);title.setText(i==0?"In (s)":"Out (s)");row.addView(title,dp(c,60),-2);
            EditText box=boxes[i]=new EditText(c);box.setSingleLine(true);box.setSelectAllOnFocus(true);
            box.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
            box.setContentDescription(i==0?"Start seconds":"End seconds");
            box.setText(seconds(i==0?l.start:l.out(duration)));
            row.addView(box,new LinearLayout.LayoutParams(0,-2,1.25f));
            action(row,i==0?"In here":"Out here",()->boxes[k].setText(seconds(time)));
        }
        AlertDialog d=new AlertDialog.Builder(c).setTitle("Trim "+l.label()).setView(main)
            .setNeutralButton("Full length",null).setNegativeButton("Cancel",null).setPositiveButton("Set trim",null).create();
        d.show();
        d.getButton(-3).setOnClickListener(v->{boxes[0].setText("0.000");boxes[1].setText(seconds(duration));});
        d.getButton(-1).setOnClickListener(v->{
            try{
                int a=Math.round(Float.parseFloat(boxes[0].getText().toString().replace(',','.'))*1000);
                int b=Math.round(Float.parseFloat(boxes[1].getText().toString().replace(',','.'))*1000);
                if(l.trim(a,b,duration)){d.dismiss();go(l.active(time)?time:l.start);return;}
            }catch(NumberFormatException ignored){}
            boxes[1].setError("Use a later end, up to "+seconds(duration)+" s");
        });
    }
    boolean isJump(){Rig.Key k=current()==null?null:current().get(time);return k!=null&&k.jump;}
    void write(boolean cut){
        if(current()==null)return;
        Rig.Layer l=layer();
        if(l!=null&&!l.active(time)&&!(time==duration&&l.end==Rig.END)){
            Toast.makeText(c,"Move inside "+l.label()+" or extend the trim",Toast.LENGTH_SHORT).show();
            refresh();return;
        }
        synchronized(rig){current().put(time,new Rig.Key(pose,cut));} update();
    }
    void refresh(){
        pose=current()==null?new float[5]:current().pose(time);
        syncing=true;
        slider.setProgress(time);
        for(int i=0;i<tabs.size();i++){
            TextView tab=tabs.get(i);tab.setTextColor(selected==i?color(i):TEXT);
            tab.setSelected(i==selected);
        }
        if(page==0){
            for(TextView b:new TextView[]{trim,crop,remove}){
                b.setEnabled(layer()!=null&&(b!=crop||layer().camera));b.setAlpha(b.isEnabled()?1:.4f);
            }
        }
        if(value!=null){
            for(int i=0;i<choices.getChildCount();i++){
                TextView child=(TextView)choices.getChildAt(i);
                child.setTextColor((page==1?i==axis:axis==5?i==0:i==axis+1)?GOLD:TEXT);
            }
            value.setContentDescription(axis==5?"Crop zoom":axes[axis]);
            value.setMax(axis==5?300:range[axis]*2);
            value.setProgress(axis==5?layer().crop-100:range[axis]+Math.round(pose[axis]));
        }
        syncing=false;update();
    }
    void update(){
        if(readout!=null)readout.setText(axis==5?layer().crop+"%":axes[axis]+"  "+Math.round(pose[axis]));
        jump.setText(isJump()?"Jump ✓":"Jump");
        clockText.setText(String.format(Locale.US,"%.2fs%s",time/1000f,current()!=null&&current().containsKey(time)?" ◆":""));
        for(Bar b:bars)b.invalidate();
        if(mini!=null)mini.invalidate();
        if(guide!=null)guide.invalidate();
        get(state,"astraRefresh");
    }
    void showKeys(){
        if(current()==null)return;
        StringBuilder s=new StringBuilder();
        for(Map.Entry<Integer,Rig.Key> k:current().entrySet())s.append(seconds(k.getKey())+" s   "+(k.getValue().jump?"Jump":"Key")+"\n");
        new AlertDialog.Builder(c).setTitle(names.get(selected)+" keys").setMessage(s+"Drag either end of a Camera or Null bar to trim. Tap Move to edit its pose.").setPositiveButton("Done",null).show();
    }
    final class Bar extends View {
        final int pos;
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        int edge;
        float downX,downY;
        boolean moved;
        Bar(int index){
            super(CameraPanel.this.c);pos=index;
            setContentDescription(names.get(index)+" timeline");
        }
        float px(int t){return dp(c,9)+(getWidth()-dp(c,18))*(t/(float)duration);}
        int instant(float x){
            return Math.min(duration,Math.max(0,Math.round((x-dp(c,9))*duration/Math.max(1,getWidth()-dp(c,18)))));
        }
        @Override public boolean onTouchEvent(MotionEvent e){
            Rig.Layer l=pos<rig.layers.size()?rig.layers.get(pos):null;
            float x=e.getX(),y=e.getY();
            switch(e.getActionMasked()){
                case MotionEvent.ACTION_DOWN:
                    downX=x;downY=y;edge=0;moved=false;
                    if(l!=null && selected==pos){
                        float d1=Math.abs(x-px(l.start)),d2=Math.abs(x-px(l.out(duration)));
                        if(Math.min(d1,d2)<dp(c,13))edge=d1<d2?1:2;
                    }
                    return true;
                case MotionEvent.ACTION_MOVE:
                case MotionEvent.ACTION_UP:
                    if(!moved&&Math.abs(x-downX)>dp(c,4)&&Math.abs(x-downX)>Math.abs(y-downY)){
                        moved=true;getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    if(!moved&&e.getActionMasked()!=MotionEvent.ACTION_UP)return true;
                    selected=pos;
                    int t=instant(x);
                    if(moved&&l!=null&&edge!=0){
                        int end=l.out(duration);
                        if(edge==1){t=Math.min(t,end-1);l.trim(t,end,duration);}
                        else{int b=Math.max(l.start+1,t);l.trim(l.start,b,duration);t=b-1;}
                    }else if(!moved){
                        for(int k:current().keySet())if(Math.abs(px(k)-x)<=dp(c,8)){t=k;break;}
                    }
                    go(t);
                    if(e.getActionMasked()==MotionEvent.ACTION_UP)performClick();
                    return true;
                default:return true;
            }
        }
        @Override public boolean performClick(){super.performClick();return true;}
        @Override protected void onDraw(Canvas out){
            Rig.Layer l=pos<rig.layers.size()?rig.layers.get(pos):null;
            float a=px(l==null?0:l.start),b=px(l==null?duration:l.out(duration)),y=getHeight()/2f;
            int color=color(pos);
            float r=dp(c,4);
            p.setColor(0xff272c32);out.drawRoundRect(px(0),dp(c,5),px(duration),getHeight()-dp(c,5),r,r,p);
            p.setColor(color);p.setAlpha(selected==pos?72:31);
            if(b>a)out.drawRoundRect(a,dp(c,5),b,getHeight()-dp(c,5),r,r,p);
            p.setColor(color);
            if(l!=null&&b>a){
                float d=dp(c,selected==pos?2:1);
                for(float edge:new float[]{a,b})out.drawRoundRect(edge-d,dp(c,5),edge+d,getHeight()-dp(c,5),d,d,p);
                if(getHeight()>=dp(c,34)){
                    String label=String.format(Locale.US,"%.2f – %.2f s",l.start/1000f,l.out(duration)/1000f);
                    p.setTextSize(dp(c,10));if(b-a>p.measureText(label)+r*4)out.drawText(label,a+r*2,y+r,p);
                }
            }
            for(Integer key:lanes.get(pos).keySet()){
                if(key>duration||l!=null&&!l.active(key))continue;
                float x=px(key);out.save();out.rotate(45,x,y);out.drawRect(x-r,y-r,x+r,y+r,p);out.restore();
            }
            p.setColor(Color.WHITE);p.setStrokeWidth(dp(c,1));out.drawLine(px(time),0,px(time),getHeight(),p);
        }
    }
    final class Guide extends View {
        final Paint pen=new Paint(3);
        Guide(Context c){super(c);setContentDescription("Drag to position the selected object in this view");}
        float x,y;
        @Override public boolean onTouchEvent(MotionEvent e){
            if(e.getAction()==0){getParent().requestDisallowInterceptTouchEvent(true);x=e.getX();y=e.getY();}
            if(e.getAction()==2){
                int u=view==1?2:0,v=view==2?2:1;
                pose[u]=Math.max(-range[u],Math.min(range[u],pose[u]+(e.getX()-x)*4000/getWidth()));
                pose[v]=Math.max(-range[v],Math.min(range[v],pose[v]+(e.getY()-y)*3200/getHeight()));
                x=e.getX();y=e.getY();write(isJump());refresh();
            }
            return true;
        }
        @Override protected void onDraw(Canvas canvas){
            int w=getWidth(),h=getHeight();
            pen.setColor(0xff2d3136);pen.setStrokeWidth(2);
            for(int i=1;i<12;i++)canvas.drawLine(i*w/12f,0,i*w/12f,h,pen);
            for(int i=1;i<6;i++)canvas.drawLine(0,i*h/6f,w,i*h/6f,pen);
            pen.setTextSize(dp(c,11));pen.setColor(0xffb5bdc7);
            canvas.drawText(new String[]{"X / Y","Z / Y","X / Z"}[view],8,dp(c,14),pen);
            int count=rig.layers.size();
            for(int i=lanes.size()-1;i>=0;i--){
                if(i<count&&!rig.layers.get(i).active(time)&&i!=selected)continue;
                boolean cam=i<count&&rig.layers.get(i).camera;
                float[] p=lanes.get(i).pose(time);
                if(cam){
                    float[] n;
                    synchronized(rig){n=rig.parentAt(time).clone();}
                    double r=Math.toRadians(n[3]);float px=p[0];
                    p[0]=(float)(px*Math.cos(r)-p[1]*Math.sin(r))+n[0];
                    p[1]=(float)(px*Math.sin(r)+p[1]*Math.cos(r))+n[1];
                    p[2]+=n[2];
                }
                if(i<count)p[2]-=1000;
                float x=w*(.5f+p[view==1?2:0]/4000),y=h*(.5f+p[view==2?2:1]/3200);
                pen.setColor(color(i));float r=dp(c,4);
                if(i>=count&&view==1)canvas.drawLine(x,y-h*.28f,x,y+h*.28f,pen);
                if(i>=count&&view==2)canvas.drawLine(x-w*.19f,y,x+w*.19f,y,pen);
                if(cam&&view==1)for(int dir:new int[]{-1,1})canvas.drawLine(x,y,x+w*.25f,y+dir*h*.28f,pen);
                canvas.drawCircle(x,y,r,pen);
                if(i==selected){pen.setStyle(Paint.Style.STROKE);canvas.drawCircle(x,y,r*1.65f,pen);pen.setStyle(Paint.Style.FILL);}
                canvas.drawText(names.get(i).split(" · ")[0],x+r*2,y+((i%4)*3-5)*r,pen);
            }
        }
    }
}
