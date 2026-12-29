package com.example.astra;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import java.util.List;
import kotlin.Unit;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;

/** A child of the existing camera track. Its parent keeps all scroll gestures. */
public final class CameraMarkers implements Function1<Context, View> {
    private final CameraKeys.Editor editor;
    private final Function0<?> select;
    private final float pixelsPerSecond;

    public CameraMarkers(CameraKeys.Editor editor, Function0<?> select, float tickWidthPx) {
        this.editor=editor;
        this.select=select;
        pixelsPerSecond=tickWidthPx;
    }
    @Override public View invoke(Context context) { return new Strip(context); }
    public Function1<View, Unit> updater() {
        return view -> {
            Strip strip=(Strip)view;
            strip.binding=this;
            strip.points=CameraKeys.keys(editor.getCustomKeyframesList());
            strip.invalidate();
            return Unit.INSTANCE;
        };
    }
    private static final class Strip extends View {
        final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
        final int slop;
        final float dp;
        CameraMarkers binding;
        List<CameraKeys.Point> points;
        CameraKeys.Point hit;
        float startX,startY;
        Strip(Context c) {
            super(c);
            dp=c.getResources().getDisplayMetrics().density;
            slop=ViewConfiguration.get(c).getScaledTouchSlop();
            pen.setColor(Shots.accent());
        }
        private float at(CameraKeys.Point point) {
            // Account for the existing 1dp border inset and 8dp label padding.
            return Math.min(getWidth()-5*dp,Math.max(5*dp,point.getTimeSecs()*binding.pixelsPerSecond-9*dp));
        }
        @Override protected void onDraw(Canvas canvas) {
            if(points==null) return;
            float r=3.5f*dp,y=Math.max(5*dp,getHeight()-5*dp);
            for(CameraKeys.Point key:points) {
                float x=at(key);
                canvas.save();
                canvas.rotate(45,x,y);
                canvas.drawRect(x-r,y-r,x+r,y+r,pen);
                canvas.restore();
            }
        }
        @Override public boolean onTouchEvent(MotionEvent event) {
            switch(event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    hit=null; startX=event.getX(); startY=event.getY();
                    if(points==null) return false;
                    float best=12*dp;
                    for(CameraKeys.Point p:points) {
                        float d=Math.abs(startX-at(p));
                        if(d<=best){hit=p;best=d;}
                    }
                    return hit!=null;
                case MotionEvent.ACTION_MOVE:
                    if(Math.abs(event.getX()-startX)>slop || Math.abs(event.getY()-startY)>slop) hit=null;
                    break;
                case MotionEvent.ACTION_UP:
                    if(hit!=null) performClick();
                    hit=null;
                    break;
                case MotionEvent.ACTION_CANCEL: hit=null; break;
            }
            return true;
        }
        @Override public boolean performClick() {
            super.performClick();
            if(hit==null || !points.contains(hit)) return false;
            float time=hit.getTimeSecs();
            binding.editor.setPlaying(false);
            binding.select.invoke();
            binding.editor.setCurrentTimeSecs(time);
            return true;
        }
    }
}
