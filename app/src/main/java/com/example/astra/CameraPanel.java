package com.example.astra;

import android.app.Dialog;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.ColorDrawable;
import android.view.*;
import android.widget.*;
import java.util.*;
import static com.example.astra.Studio.*;

/** Orthographic plan/elevation on the phone. The guide is never part of the export. */
final class CameraPanel {
    final Context c;
    final Object state;
    final String id;
    final Rig rig;
    final Dialog dialog;
    int time; int duration; SeekBar clock; Keys keys;
    final LinearLayout root;
    String[] names; Rig.Track[] lanes; Rig.Track[] backup;
    final String[] views={"Front","Side","Top"};
    final String[] axis={"X","Y","Z","Roll","Yaw"};
    final int[] range={1400,1400,3000,180,360};
    final TextView[] labels=new TextView[5],tabs;
    final SeekBar[] controls=new SeekBar[5];
    final Map<Integer,Rig.Key> original=new HashMap<>();
    final Guide guide;
    final TextView mode,jump,info;
    int selected,view=1;
    boolean syncing,committed;
    float[] pose;

    CameraPanel(Context c,Object editor){
        this.c=c;state=editor;id=Rig.name(editor);rig=Rig.load(id);
        time=Rig.ms(num(editor,"CurrentTimeSecs"));
        duration=Math.max(1,Rig.ms(num(editor,"TotalProjectDuration")));
        ArrayList<String> titles=new ArrayList<>(Arrays.asList("Camera","Null"));
        ArrayList<Rig.Track> all=new ArrayList<>(Arrays.asList(rig.tracks[0],rig.tracks[1]));
        for(String kind:new String[]{"Main","Overlay"}){
            int n=0;
            for(Object clip:(List<?>)get(editor,"get"+kind+"Clips")){
                String name=String.valueOf(get(clip,"getName"));
                titles.add((kind.equals("Main")?"Main ":"PIP ")+(++n)+" · "+name);
                all.add(rig.plane((String)get(clip,"getId")));
            }
        }
        names=titles.toArray(new String[0]);lanes=all.toArray(new Rig.Track[0]);
        tabs=new TextView[lanes.length];backup=new Rig.Track[lanes.length];
        for(int i=0;i<lanes.length;i++){backup[i]=new Rig.Track();backup[i].putAll(lanes[i]);}
        try{state.getClass().getMethod("setPlaying",boolean.class).invoke(state,false);}catch(Exception ignored){}
        dialog=new Dialog(c,android.R.style.Theme_Material_NoActionBar);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        root=new LinearLayout(c);root.setOrientation(1);
        root.setPadding(dp(c,12),dp(c,5),dp(c,12),dp(c,10));root.setBackgroundColor(0xff141619);
        LinearLayout top=row();
        mode=action(top,"Side ▾",()->{view=(view+1)%3;refresh();});
        info=action(top,"",this::showKeys);
        action(top,"Cancel",dialog::dismiss);
        action(top,"Apply",()->{rig.save(id);committed=true;dialog.dismiss();});
        guide=new Guide(c);root.addView(guide,-1,dp(c,78));
        keys=new Keys(c);root.addView(keys,-1,dp(c,44));
        LinearLayout transport=row();
        action(transport,"◀",()->seek(-1));
        clock=new SeekBar(c);clock.setMax(duration);clock.setContentDescription("Camera playhead");
        transport.addView(clock,new LinearLayout.LayoutParams(0,dp(c,36),4));
        clock.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){}
            public void onProgressChanged(SeekBar s,int ms,boolean user){if(user)go(ms);}
        });
        action(transport,"▶",()->seek(1));
        HorizontalScrollView list=new HorizontalScrollView(c);root.addView(list,-1,-2);
        LinearLayout group=new LinearLayout(c);list.addView(group);
        for(int i=0;i<lanes.length;i++){final int k=i;tabs[i]=action(group,names[i],()->{selected=k;refresh();});
            tabs[i].setLayoutParams(new LinearLayout.LayoutParams(dp(c,i<2?80:132),dp(c,42)));tabs[i].setEllipsize(android.text.TextUtils.TruncateAt.END);}
        for(int i=0;i<5;i++){
            final int axisIndex=i;
            LinearLayout line=row();
            TextView name=button(c,"");labels[i]=name;name.setBackgroundColor(0);
            name.setOnClickListener(v->controls[axisIndex].setProgress(range[axisIndex]));
            line.addView(name,dp(c,98),dp(c,38));
            SeekBar bar=new SeekBar(c);controls[i]=bar;
            bar.setMax(2*range[i]);bar.setContentDescription(axis[i]);
            bar.setProgressTintList(android.content.res.ColorStateList.valueOf(0xffffb749));
            bar.setThumbTintList(android.content.res.ColorStateList.valueOf(0xffffb749));
            line.addView(bar,new LinearLayout.LayoutParams(0,dp(c,38),1f));
            bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
                public void onStartTrackingTouch(SeekBar b){}
                public void onStopTrackingTouch(SeekBar b){}
                public void onProgressChanged(SeekBar b,int v,boolean user){
                    if(syncing)return;
                    pose[axisIndex]=v-range[axisIndex];
                    write(isJump());
                }
            });
        }
        LinearLayout edit=row();
        action(edit,"+ Key",()->write(false));
        jump=action(edit,"Jump",()->write(!isJump()));
        action(edit,"Delete key",()->{synchronized(rig){lanes[selected].remove(time);}refresh();});
        action(edit,"Reset",()->{pose=new float[5];write(false);refresh();});
        dialog.setOnDismissListener(d->{
            if(!committed){
                synchronized(rig){for(int i=0;i<lanes.length;i++){
                    lanes[i].clear();lanes[i].putAll(backup[i]);
                }}
            }
            get(state,"astraRefresh");
        });
        refresh();
    }
    void go(int ms){
        time=Math.max(0,Math.min(duration,ms));
        try{state.getClass().getMethod("setCurrentTimeSecs",float.class).invoke(state,time/1000f);}
        catch(Exception e){throw new IllegalStateException(e);}
        refresh();
    }
    void seek(int d){
        Integer next=d>0?lanes[selected].higherKey(time):lanes[selected].lowerKey(time);
        go(next==null?time+d*100:next);
    }
    final class Keys extends View{
        Paint p=new Paint(3);
        Keys(Context c){super(c);}
        public boolean onTouchEvent(MotionEvent e){
            int i=e.getY()<getHeight()/2f?0:1;
            selected=i;int ms=Math.round((e.getX()-dp(c,60))*duration/Math.max(1,getWidth()-dp(c,68)));
            for(int k:lanes[i].keySet())if(Math.abs(ms-k)<duration*.025f){ms=k;break;}
            go(ms);return true;
        }
        protected void onDraw(Canvas canvas){
            float start=dp(c,60),span=getWidth()-start-dp(c,8);
            p.setTextSize(dp(c,11));p.setStrokeWidth(2);
            for(int i=0;i<2;i++){
                float y=getHeight()*(i==0?.25f:.75f);
                p.setColor(0xff44494f);canvas.drawLine(start,y,start+span,y,p);
                p.setColor(i==0?0xffffb749:0xff73d4fa);canvas.drawText(names[i],3,y+dp(c,4),p);
                for(int k:lanes[i].keySet()){
                    float x=start+span*k/duration,r=dp(c,4);
                    canvas.save();canvas.rotate(45,x,y);canvas.drawRect(x-r,y-r,x+r,y+r,p);canvas.restore();
                }
            }
            p.setColor(Color.WHITE);float x=start+span*time/duration;canvas.drawLine(x,0,x,getHeight(),p);
        }
    }
    void show(){
        ScrollView scroll=new ScrollView(c);scroll.addView(root);
        dialog.setContentView(scroll);
        Window w=dialog.getWindow();w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        w.setGravity(Gravity.BOTTOM);w.setDimAmount(0);
        dialog.show();w.setLayout(-1,-2);
        if(!(Boolean)get(state,"getHasNullLayer"))Toast.makeText(c,"Turn on the Camera switch to see these keys",Toast.LENGTH_SHORT).show();
    }
    void showKeys(){
        StringBuilder s=new StringBuilder();
        for(Map.Entry<Integer,Rig.Key> item:lanes[selected].entrySet())
            s.append(String.format(Locale.US,"%.3f s   %s   Z %.0f%n",item.getKey()/1000f,item.getValue().jump?"Jump":"Key",item.getValue().p[2]));
        new android.app.AlertDialog.Builder(c).setTitle(names[selected]+" keys")
            .setMessage((s.length()==0?"":s.toString()+"\n")+"Move the playhead, then add a key. Jump holds the previous pose until this instant. Null moves the camera. Tap an axis value to zero it.")
            .setPositiveButton("Done",null).show();
    }
    LinearLayout row(){LinearLayout l=new LinearLayout(c);l.setGravity(Gravity.CENTER_VERTICAL);root.addView(l,-1,-2);return l;}
    TextView action(LinearLayout l,String name,Runnable f){
        TextView b=button(c,name);b.setSingleLine(true);b.setTextSize(12);b.setPadding(0,0,0,0);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,dp(c,44),1);
        p.setMargins(3,4,3,4);l.addView(b,p);b.setOnClickListener(v->f.run());return b;
    }
    boolean isJump(){Rig.Key k=lanes[selected].get(time);return k!=null&&k.jump;}
    void write(boolean cut){
        synchronized(rig){lanes[selected].put(time,new Rig.Key(pose,cut));}
        update();
    }
    void refresh(){
        pose=lanes[selected].pose(time);syncing=true;
        clock.setProgress(time);
        for(int i=0;i<lanes.length;i++)tabs[i].setTextColor(selected==i?0xffffb749:0xffbac0c7);
        ((View)controls[4].getParent()).setVisibility(selected<2?View.VISIBLE:View.GONE);
        for(int i=0;i<5;i++){
            controls[i].setProgress(range[i]+Math.round(pose[i]));

        }
        syncing=false;update();
    }
    void update(){
        mode.setText(views[view]+" ▾");
        for(int i=0;i<5;i++)labels[i].setText(axis[i]+"  "+Math.round(pose[i]));
        jump.setText(isJump()?"Jump ✓":"Jump");
        info.setText(String.format(Locale.US,"%.2fs  %s",time/1000f,lanes[selected].containsKey(time)?"◆":"◇"));
        keys.invalidate();guide.invalidate();get(state,"astraRefresh");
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
            for(int i=lanes.length-1;i>=0;i--){
                float[] p=lanes[i].pose(time);
                if(i==0){
                    float[] n=lanes[1].pose(time);
                    double r=Math.toRadians(n[3]);float px=p[0];
                    p[0]=(float)(px*Math.cos(r)-p[1]*Math.sin(r))+n[0];
                    p[1]=(float)(px*Math.sin(r)+p[1]*Math.cos(r))+n[1];
                    p[2]+=n[2];
                }
                if(i<2)p[2]-=1000;
                float x=w*(.5f+p[view==1?2:0]/4000),y=h*(.5f+p[view==2?2:1]/3200);
                pen.setColor(i==selected?0xffffb749:new int[]{0xff68bfff,0xffeddbbf,0xff84c5aa,0xffc1a9ff}[Math.min(i,3)]);
                float r=dp(c,4);
                if(i>=2&&view==1)canvas.drawLine(x,y-h*.28f,x,y+h*.28f,pen);
                if(i>=2&&view==2)canvas.drawLine(x-w*.19f,y,x+w*.19f,y,pen);
                if(i==0&&view==1)for(int dir:new int[]{-1,1})canvas.drawLine(x,y,x+w*.25f,y+dir*h*.28f,pen);
                canvas.drawCircle(x,y,r,pen);
                canvas.drawText(names[i].split(" · ")[0],x+r*1.5f,y+(i%2==1?4:-2)*r,pen);
            }
        }
    }
}
