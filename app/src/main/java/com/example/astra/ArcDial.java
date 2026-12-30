package com.example.astra;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.SeekBar;
import java.util.function.Supplier;

/** A curved continuous control. Tap for an absolute position, drag to
 * scrub from the current value, slide above the arc for fine control. */
final class ArcDial extends SeekBar {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;
    private final int slop;
    private float down, last, progress;
    private boolean scrub;
    private OnSeekBarChangeListener listener;
    private int initial;
    private int finger=-1;
    private Supplier<Runnable> snapshot;
    private Runnable rollback;

    // A drag can create an interpolated key. Restoring only the progress
    // would leave that key behind and could round the value of an old one.
    void onGestureStart(Supplier<Runnable> state) { snapshot=state; }

    ArcDial(Context context) {
        super(context);
        dp=getResources().getDisplayMetrics().density;
        slop=ViewConfiguration.get(context).getScaledTouchSlop();
        setPadding(0,0,0,0);
        setBackground(null);
        setFocusable(true);
        setClickable(true);
        paint.setStrokeCap(Paint.Cap.ROUND);
    }

    @Override public void setOnSeekBarChangeListener(OnSeekBarChangeListener value) {
        listener=value;
        super.setOnSeekBarChangeListener(value);
    }

    @Override protected void onDraw(Canvas c) {
        float width=getWidth(), height=getHeight();
        if(width<=8*dp || height<=0)return;
        float cx=width*.5f, ry=height*.33f;
        float radius=Math.max(width*.61f,1);
        float halfAngle=(float)Math.asin((width*.5f-4*dp)/radius);
        float pitch=Math.max(.01f,8*dp/radius);
        float value=(float)getProgress()/Math.max(getMax(),1);
        float steps=2*halfAngle/pitch;
        float offset=value*steps;
        int side=(int)Math.ceil(steps/2f)+1;
        paint.setStrokeWidth(Math.max(1,dp));
        int base=Shots.ink();
        for(int i=(int)offset-side;i<=offset+side;i++) {
            float a=(i-offset)*pitch;
            if(Math.abs(a)>halfAngle) continue;
            float s=(float)Math.sin(a), cos=(float)Math.cos(a);
            float x=cx+s*radius,y=height*.22f+ry*(1-cos)/Math.max(.001f,1-(float)Math.cos(halfAngle));
            float len=dp*(i%5==0?12:6);
            paint.setColor(base);
            paint.setAlpha((int)((isEnabled()?210:70)*(1-.72f*Math.abs(a)/halfAngle)));
            c.drawLine(x,y,x-s*len,y+cos*len,paint);
        }
        paint.setColor(Shots.accent());
        paint.setAlpha(isEnabled()?255:90);
        paint.setStrokeWidth(3*dp);
        c.drawLine(cx,3*dp,cx,height*.65f,paint);
        paint.setStrokeWidth(2*dp);
        c.drawLine(4*dp,height-3*dp,4*dp+value*Math.max(0,width-8*dp),height-3*dp,paint);
    }

    private void userValue(int n) {
        int clamped=Math.min(getMax(),Math.max(0,n));
        if(clamped==getProgress()) return;
        setProgress(clamped);
        if(listener!=null) listener.onProgressChanged(this,clamped,true);
        invalidate();
    }

    private void finish(boolean cancel) {
        if(finger<0)return;
        finger=-1;
        Runnable restore=rollback;
        rollback=null;
        setPressed(false);
        if(getParent()!=null)getParent().requestDisallowInterceptTouchEvent(false);
        if(cancel){
            setProgress(initial);
            if(restore!=null)restore.run();
        }
        if(listener!=null)listener.onStopTrackingTouch(this);
    }

    @Override protected void onDetachedFromWindow(){
        finish(true);
        super.onDetachedFromWindow();
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if(!isEnabled()){finish(true);return false;}
        int action=event.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){
            finish(true);
            finger=event.getPointerId(0);
            initial=getProgress();
            progress=initial; last=down=event.getX(); scrub=false;
            rollback=snapshot==null?null:snapshot.get();
            setPressed(true);
            if(getParent()!=null)getParent().requestDisallowInterceptTouchEvent(true);
            if(listener!=null)listener.onStartTrackingTouch(this);
            return true;
        }
        if(finger<0)return true;
        int index=event.findPointerIndex(finger);
        if(action==MotionEvent.ACTION_CANCEL || index<0) {
            finish(true);
            return true;
        }
        // Another finger must never take over a zoom/rotation drag.
        boolean lifted=action==MotionEvent.ACTION_POINTER_UP && event.getActionIndex()==index;
        boolean end=lifted||action==MotionEvent.ACTION_UP;
        if(action!=MotionEvent.ACTION_MOVE && !end)return true;
        float x=event.getX(index),w=Math.max(1,getWidth()-8*dp);
        if(!scrub && Math.abs(x-down)>slop)scrub=true;
        if(scrub) {
            float precision=1+Math.max(0,-event.getY(index))/(10*dp);
            // Android can resample the last MOVE slightly past the UP.
            // Clamping the accumulator itself discarded all overshoot, so
            // a sub-pixel correction on release could undo a full sweep.
            // Retain at most 1 dp beyond an endpoint. A deliberate reversal
            // still takes effect even when the finger is outside the dial.
            float units=getMax()/w/precision;
            float margin=dp*units;
            progress=Math.max(-margin,Math.min(getMax()+margin,progress+(x-last)*units));
            last=x;
            userValue(Math.round(progress));
        }else if(end && !lifted){
            userValue(Math.round((x-4*dp)*getMax()/w));
            performClick();
        }
        if(end)finish((scrub&&getProgress()==initial)||(lifted&&!scrub));
        return true;
    }
}
