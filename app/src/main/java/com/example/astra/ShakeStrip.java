package com.example.astra;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import java.util.List;
import kotlin.Unit;
import kotlin.jvm.functions.Function1;
import static com.example.astra.ShakeEdits.*;

/** An AndroidView inside the same scrolling Compose column as the source tracks.
 * Coordinates use the real ruler tick and its start padding, including timeline zoom. */
public final class ShakeStrip implements Function1<Context,View> {
    final Row fx;
    final Host editor;
    final float tick,height,pad;
    final boolean selected;
    public ShakeStrip(List<?> items,float tick,float height,Host e,float pad){
        this.fx=(Row)items.get(0);this.editor=e;this.tick=tick;
        this.height=height;this.pad=pad;
        selected=fx.getId().equals(e.getSelectedClipId())&&"effect".equals(e.getSelectedTrackType());
    }
    public View invoke(Context c){return new Lane(c);}
    public Function1<View,Unit> updater(){
        return v->{((Lane)v).bind(this);return Unit.INSTANCE;};
    }
    static final class Lane extends View {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        final float d;
        ShakeStrip model;
        ShakeTimeline edit;
        Row pending;
        int mode,from,to;
        float x0,y0;
        boolean dragging;
        Lane(Context c){
            super(c);d=getResources().getDisplayMetrics().density;
            setClickable(true);setFocusable(true);
            paint.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        }
        void bind(ShakeStrip next){
            if(model!=null && !model.fx.getId().equals(next.fx.getId()))cancel();
            model=next;
            Row r=model.fx;
            setContentDescription("Shake strip "+r.getEffectName()+" "+start(r)+" "+end(r));
            setSelected(next.selected);
            requestLayout();invalidate();
        }
        @Override protected void onMeasure(int w,int h){
            int width=MeasureSpec.getMode(w)==MeasureSpec.UNSPECIFIED?
                Math.round(model.pad*d+model.tick*model.editor.getTotalProjectDuration()):MeasureSpec.getSize(w);
            setMeasuredDimension(width,resolveSize(Math.round(d*Math.max(model.height,model.selected?36:28)),h));
        }
        float x(int ms){return d*model.pad+ms*.001f*model.tick;}
        @Override protected void onDraw(Canvas c){
            Row r=model.fx;
            int begin=dragging?edit.start:start(r),end=dragging?edit.end:end(r);
            float a=x(begin),b=x(end),mid=getHeight()/2f,rad=5*d;
            boolean active=model.selected||dragging;
            paint.setColor(Shots.dark()?0x16ffffff:0x0b000000);
            c.drawRoundRect(d*model.pad,d,getWidth(),getHeight()-d,rad,rad,paint);
            paint.setColor(active?Shots.CYAN:(Shots.dark()?0xff12454e:0xffb6f6ff));
            c.drawRoundRect(a,d,b,getHeight()-d,rad,rad,paint);
            float handle=Math.min((b-a)*.15f,7*d);
            paint.setColor(active?0xff002c34:Shots.accent());
            for(float pos:new float[]{a+handle,b-handle})
                c.drawRoundRect(pos-d,mid-6*d,pos+d,mid+6*d,d,d,paint);
            String title=r.getEffectName()+"  ·  "+ShakeDock.time(end-begin);
            paint.setTextSize(11*d);
            float textSize=paint.measureText(title);
            boolean fits=textSize+30*d<b-a;
            float at=fits?a+14*d:b+6*d;
            if(!fits){
                paint.setColor(Shots.accent());
                if(at+textSize>getWidth())at=Math.max(0,a-textSize-5*d);
            }
            c.drawText(title,at,mid+4*d,paint);
        }
        @Override public boolean performClick(){
            super.performClick();
            select(model.editor,model.fx);
            return true;
        }
        void cancel(){
            if(dragging)ShakeEdits.preview(model.editor,(Row)null);
            dragging=false;pending=null;edit=null;invalidate();
        }
        @Override protected void onDetachedFromWindow(){cancel();super.onDetachedFromWindow();}
        @Override public boolean onTouchEvent(MotionEvent event){
            Host e=model.editor;
            float x=event.getX();
            switch(event.getActionMasked()){
                case MotionEvent.ACTION_DOWN:
                    edit=range(e,model.fx);
                    if(edit==null||model.tick<=0)return false;
                    from=edit.start;to=edit.end;
                    float a=x(from),b=x(to);
                    if(x<a-10*d||x>b+10*d)return false;
                    x0=x;y0=event.getY();
                    float hit=Math.min((b-a)/3f,16*d);
                    mode=x<=a+hit?1:x>=b-hit?2:0;
                    dragging=false;e.setPlaying(false);
                    getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if(edit==null)return false;
                    if(!dragging){
                        if(Math.abs(x-x0)<3*d){
                            if(Math.abs(event.getY()-y0)>6*d)getParent().requestDisallowInterceptTouchEvent(false);
                            return true;
                        }
                        pending=copy(model.fx);dragging=true;
                    }
                    int delta=Math.round(1000f*(x-x0)/model.tick);
                    if(mode==1)edit.left(from+delta);
                    else if(mode==2)edit.right(to+delta);
                    else edit.move(from+delta);
                    place(pending,edit);
                    ShakeEdits.preview(e,pending);
                    invalidate();return true;
                case MotionEvent.ACTION_UP:
                    if(dragging && (from!=edit.start||to!=edit.end)){
                        ShakeEdits.bind(pending,parent(e,model.fx));
                        dragging=false;
                        commit(e,pending,mode==0?"Move":"Trim",false);
                    }else if(!dragging)performClick();
                    cancel();return true;
                case MotionEvent.ACTION_CANCEL:cancel();return true;
            }
            return true;
        }
    }
}
