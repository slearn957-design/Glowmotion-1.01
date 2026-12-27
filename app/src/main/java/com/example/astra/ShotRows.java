package com.example.astra;

import android.app.Activity;
import android.content.Context;
import android.graphics.*;
import android.view.*;
import android.widget.LinearLayout;
import java.util.*;
import kotlin.Unit;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;

/** Timed camera strips share the editor's ruler and its scroll gestures. */
public final class ShotRows implements Function1<Context,View> {
    final CameraKeys.Editor editor;
    final Function0<?> select;
    final Rig rig;
    final float pxPerSec;
    final int duration;
    final float height;
    final List<CameraKeys.Point> manual;
    public ShotRows(CameraKeys.Editor editor,Function0<?> select,float tick,float trackHeight){
        this.editor=editor;this.select=select;pxPerSec=tick;this.height=Math.max(30f,trackHeight);
        rig=Rig.load(Rig.name(editor));
        duration=Math.max(1,Rig.ms(Studio.num(editor,"TotalProjectDuration")));
        manual=CameraKeys.keys(editor.getCustomKeyframesList());
    }
    public View invoke(Context c){
        LinearLayout stack=new LinearLayout(c);stack.setOrientation(LinearLayout.VERTICAL);
        stack.setLayoutParams(new ViewGroup.LayoutParams(-2,-2));return stack;
    }
    public Function1<View,Unit> updater(){
        return v->{
            LinearLayout group=(LinearLayout)v;
            int n=rig.layers.size()+1;
            while(group.getChildCount()>n)group.removeViewAt(group.getChildCount()-1);
            while(group.getChildCount()<n)group.addView(new Strip(group.getContext()),-2,-2);
            for(int i=0;i<n;i++)((Strip)group.getChildAt(i)).bind(this,i-1);
            return Unit.INSTANCE;
        };
    }
    static final class Strip extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        final float d;
        ShotRows model;Rig.Layer layer;
        String title; int index; float touchX;
        Strip(Context c){
            super(c);d=c.getResources().getDisplayMetrics().density;
            setFocusable(true);setClickable(true);
            p.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        }
        void bind(ShotRows rows,int pos){
            model=rows;index=pos;layer=pos<0?null:rows.rig.layers.get(pos);
            title=layer==null?"3D CAM":layer.label();
            setContentDescription(title+" track");
            requestLayout();invalidate();
        }
        @Override protected void onMeasure(int w,int h){
            int width=(int)Math.ceil(56*d+model.pxPerSec*Math.max(5,model.duration/1000f));
            setMeasuredDimension(resolveSize(Math.min(220000,width),w),resolveSize(Math.round(d*model.height),h));
        }
        float x(int ms){return d*56+model.pxPerSec*(ms/1000f);}
        void diamond(Canvas canvas,float cx,float cy){
            float r=3*d;canvas.save();canvas.rotate(45,cx,cy);canvas.drawRect(cx-r,cy-r,cx+r,cy+r,p);canvas.restore();
        }
        @Override protected void onDraw(Canvas canvas){
            float y=getHeight()*.5f,h=getHeight()-2*d;
            int tint=layer==null?0xffe6e7eb:layer.camera?CameraPanel.GOLD:CameraPanel.BLUE;
            p.setColor(0xff1b2027);canvas.drawRoundRect(d,d,54*d,h,5*d,5*d,p);
            p.setTextSize(9*d);p.setColor(tint);
            canvas.drawText(title,4*d,y+3*d,p);
            float a=x(layer==null?0:layer.start),b=x(layer==null?model.duration:layer.out(model.duration));
            if(b<=a)return;
            p.setAlpha(layer==null?27:50);canvas.drawRoundRect(a,d,b,h,5*d,5*d,p);
            p.setColor(tint);
            if(layer==null){
                if(b-a>d*90)canvas.drawText("Pan  /  Zoom  /  Roll",a+7*d,y+2*d,p);
                p.setColor(CameraPanel.GOLD);
                for(CameraKeys.Point point:model.manual)diamond(canvas,x(Rig.ms(point.getTimeSecs())),h-5*d);
            }else{
                canvas.drawRect(a,d,a+2*d,h,p);canvas.drawRect(b-2*d,d,b,h,p);
                if(b-a>d*58)canvas.drawText(title,a+7*d,y+2*d,p);
                for(int t:layer.track.keySet())if(layer.active(t))diamond(canvas,x(t),h-5*d);
            }
        }
        @Override public boolean onTouchEvent(MotionEvent e){
            if(e.getActionMasked()==MotionEvent.ACTION_UP)touchX=e.getX();
            return super.onTouchEvent(e);
        }
        @Override public boolean performClick(){
            super.performClick();
            model.editor.setPlaying(false);
            if(layer==null){
                float best=12*d;Float at=null;
                for(CameraKeys.Point pt:model.manual){
                    float diff=Math.abs(x(Rig.ms(pt.getTimeSecs()))-touchX);
                    if(diff<best){best=diff;at=pt.getTimeSecs();}
                }
                model.select.invoke();
                if(at!=null)model.editor.setCurrentTimeSecs(at);
            }else{
                Activity a=Studio.foreground();
                if(a==null||a.isFinishing())return false;
                if(!layer.active(Rig.ms(model.editor.getCurrentTimeSecs())))model.editor.setCurrentTimeSecs(layer.start/1000f);
                new CameraPanel(a,model.editor,index,0).show();
            }
            return true;
        }
    }
}
