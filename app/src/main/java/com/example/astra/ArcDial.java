package com.example.astra;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.SeekBar;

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

    @Override public boolean onTouchEvent(MotionEvent event) {
        if(!isEnabled())return false;
        float x=event.getX(), w=Math.max(1,getWidth()-8*dp);
        switch(event.getActionMasked()){
            case MotionEvent.ACTION_DOWN:
                initial=getProgress();
                progress=initial; last=down=x; scrub=false;
                setPressed(true);
                getParent().requestDisallowInterceptTouchEvent(true);
                if(listener!=null)listener.onStartTrackingTouch(this);
                return true;
            case MotionEvent.ACTION_MOVE:
                if(!scrub && Math.abs(x-down)<=slop)return true;
                scrub=true;
                float precision=1+Math.max(0,-event.getY())/(10*dp);
                progress=Math.max(0,Math.min(getMax(),progress+(x-last)*getMax()/w/precision));
                last=x;
                userValue(Math.round(progress));
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if(event.getActionMasked()==MotionEvent.ACTION_CANCEL) userValue(initial);
                else if(!scrub){userValue(Math.round((x-4*dp)*getMax()/w));performClick();}
                setPressed(false);
                getParent().requestDisallowInterceptTouchEvent(false);
                if(listener!=null)listener.onStopTrackingTouch(this);
                return true;
            default:return true;
        }
    }
}
