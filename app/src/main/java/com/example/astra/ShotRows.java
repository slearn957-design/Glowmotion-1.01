package com.example.astra;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.util.*;
import kotlin.Unit;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;

/** Timed Camera and Null rows. Contextual actions live in EditorBottomBar. */
public final class ShotRows implements Function1<Context, View> {
    final CameraKeys.Editor editor;
    final Function0<?> select;
    final Rig rig;
    final float pxPerSec;
    final int duration;
    final float height;
    final List<CameraKeys.Point> manual;
    final String projectId;

    public ShotRows(CameraKeys.Editor editor, Function0<?> select, float tick, float trackHeight) {
        this.editor = editor;
        this.select = select;
        pxPerSec = tick;
        height = Math.max(18f, trackHeight);
        projectId = Rig.name(editor);
        rig = Rig.load(projectId);
        duration = Math.max(1, Rig.ms(Studio.num(editor, "TotalProjectDuration")));
        manual = CameraKeys.keys(editor.getCustomKeyframesList());
    }

    public View invoke(Context c) {
        LinearLayout stack = new LinearLayout(c);
        stack.setOrientation(LinearLayout.VERTICAL);
        stack.setLayoutParams(new ViewGroup.LayoutParams(-2, -2));
        return stack;
    }

    public Function1<View, Unit> updater() {
        return v -> {
            LinearLayout group = (LinearLayout) v;
            // Report exact top Y of the timeline strips so CameraPanel never covers the canvas.
            int[] loc = new int[2];
            group.getLocationOnScreen(loc);
            if (loc[1] > 0) CameraPanel.timelineTop(loc[1]);

            int n=rig.layers.size();
            while(group.getChildCount()>n)group.removeViewAt(group.getChildCount()-1);
            while(group.getChildCount()<n)group.addView(new Strip(group.getContext()),-2,-2);
            for(int i=0;i<n;i++)((Strip)group.getChildAt(i)).bind(this,i);
            return Unit.INSTANCE;
        };
    }

    static final class Strip extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final float d;
        ShotRows model;
        Rig.Layer layer;
        String title;
        int index;
        int edge; // 0 = none, 1 = left trim handle, 2 = right trim handle
        float touchX, downX, downY;
        boolean dragging;
        long lastTapAt;
        int savedStart,savedEnd;
        KeySync.Change beforeTrim;
        // The time origin is also the left clip boundary of the Compose host.
        // A non-interactive drawable can straddle that edge without changing
        // the measured track width, any touch target or the time coordinate.
        final int[] local=new int[2],rootPos=new int[2];
        final Rect visible=new Rect();
        final android.graphics.drawable.Drawable first=new android.graphics.drawable.Drawable(){
            @Override public void draw(Canvas c){
                Rect bounds=getBounds();
                drawKey(c,bounds.exactCenterX(),bounds.exactCenterY(),true);
            }
            @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
            @Override public void setAlpha(int a){}
            @Override public void setColorFilter(ColorFilter f){}
        };
        View host;
        int keyFill,keyEdge;
        final ViewTreeObserver.OnPreDrawListener follow=this::updateFirst;
        boolean updateFirst(){
            boolean show=layer!=null && model!=null && layer.start==0 &&
                    layer.track.containsKey(0) && isShown() && getLocalVisibleRect(visible) &&
                    visible.left<=0 && visible.bottom>=getHeight()-7*d;
            if(!show){clearFirst();return true;}
            View root=getRootView();
            int edge=Shots.background();
            int fill=index==model.rig.selectedIndex && Shots.selected(model.editor) &&
                Rig.ms(model.editor.getCurrentTimeSecs())==0 ? Shots.ink() :
                (layer.camera?Shots.accent():Shots.blue());
            if(host!=root){clearFirst();host=root;host.getOverlay().add(first);}
            getLocationInWindow(local);root.getLocationInWindow(rootPos);
            int cx=local[0]-rootPos[0],cy=local[1]-rootPos[1]+Math.round(getHeight()-9*d);
            int radius=Math.round(8*d);
            if(first.getBounds().centerX()!=cx || first.getBounds().centerY()!=cy ||
                    fill!=keyFill || edge!=keyEdge) {
                keyFill=fill;keyEdge=edge;
                first.setBounds(cx-radius,cy-radius,cx+radius,cy+radius);
                first.invalidateSelf();
            }
            return true;
        };
        void clearFirst(){
            if(host!=null){host.getOverlay().remove(first);host=null;}
        }
        @Override protected void onAttachedToWindow(){
            super.onAttachedToWindow();
            getViewTreeObserver().addOnPreDrawListener(follow);
        }
        @Override protected void onDetachedFromWindow(){
            getViewTreeObserver().removeOnPreDrawListener(follow);
            clearFirst();
            super.onDetachedFromWindow();
        }

        Strip(Context c) {
            super(c);
            d = c.getResources().getDisplayMetrics().density;
            setFocusable(true);
            setClickable(true);
            // Standalone Android compositor tests have no zygote font map.
            // Android's installed app still uses the medium face.
            if (Typeface.DEFAULT != null)
                p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }

        void bind(ShotRows rows, int pos) {
            model = rows;
            index = pos;
            layer = pos < 0 || pos >= rows.rig.layers.size() ? null : rows.rig.layers.get(pos);
            title = layer.label();
            setContentDescription(title + " track");
            requestLayout();
            invalidate();
        }

        @Override protected void onMeasure(int w, int h) {
            int width = (int) Math.ceil(model.pxPerSec * Math.max(5, model.duration / 1000f));
            setMeasuredDimension(resolveSize(Math.min(220000, width), w), resolveSize(Math.round(d * model.height), h));
        }

        float x(int ms) {
            return Math.round(model.pxPerSec * (ms / 1000f));
        }

        int msAt(float px) {
            float raw = px / Math.max(1f, model.pxPerSec);
            return Math.max(0, Math.min(model.duration, Math.round(raw * 1000f)));
        }

        void diamond(Canvas canvas, float cx, float cy) {
            float r = 3.75f * d;
            canvas.save();
            canvas.rotate(45, cx, cy);
            canvas.drawRect(cx - r, cy - r, cx + r, cy + r, p);
            canvas.restore();
        }

        void drawKey(Canvas canvas,float cx,float cy,boolean origin) {
            int colour=origin?keyFill:p.getColor();
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2.5f*d);
            p.setColor(origin?keyEdge:Shots.background());
            diamond(canvas,cx,cy);
            p.setStyle(Paint.Style.FILL);
            p.setColor(colour);
            diamond(canvas,cx,cy);
        }

        @Override protected void onDraw(Canvas canvas) {
            float y = getHeight() * .5f, h = getHeight() - 2 * d;
            boolean isSel = layer != null && index == model.rig.selectedIndex && Shots.selected(model.editor);
            int tint = layer.camera ? Shots.accent() : Shots.blue();

            // The parent is already at project zero. Keep every bar, trim
            // handle and diamond in the same pixel space as media and ruler.
            p.setStyle(Paint.Style.FILL);
            float a = x(layer == null ? 0 : layer.start);
            float b = x(layer == null ? model.duration : layer.out(model.duration));
            if (b <= a) return;

            p.setColor(tint);
            p.setAlpha(layer == null ? 20 : isSel ? 82 : 42);
            canvas.drawRoundRect(a, d, b, h, 5 * d, 5 * d, p);
            p.setAlpha(255);

            {
                // Crisp selection outline + wide draggable trim handles
                if (isSel) {
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(1.4f * d);
                    p.setColor(tint);
                    canvas.drawRoundRect(a, d, b, h, 5 * d, 5 * d, p);
                    p.setStyle(Paint.Style.FILL);
                }
                p.setColor(tint);
                float hw = Math.min((isSel ? 5f : 3f) * d,(b-a)/2f);
                canvas.drawRoundRect(a, d, a + hw, h, 2 * d, 2 * d, p);
                canvas.drawRoundRect(b - hw, d, b, h, 2 * d, 2 * d, p);

                p.setTextSize(10f * d);
                float labelWidth=p.measureText(title)+d*8;
                float left=b-a>labelWidth+hw*2?a+hw+4*d:
                    b+labelWidth<getWidth()?b+4*d:Math.max(0,a-labelWidth);
                canvas.drawText(title,left,y+3*d,p);
                int current = Rig.ms(model.editor.getCurrentTimeSecs());
                for (int t : layer.track.keySet()) {
                    if (!layer.active(t) || t==0) continue;
                    p.setColor(isSel && t == current ? Shots.ink() : tint);
                    drawKey(canvas,x(t),h-7*d,false);
                }
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            float ex = e.getX(), ey = e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = ex;
                    downY = ey;
                    touchX = ex;
                    dragging = false;
                    edge = 0;
                    if (layer != null) {
                        savedStart=layer.start; savedEnd=layer.end;
                        float a = x(layer.start), b = x(layer.out(model.duration));
                        float d1 = Math.abs(ex - a), d2 = Math.abs(ex - b);
                        if (Math.min(d1, d2) <= 14f * d) {
                            edge = d1 < d2 ? 1 : 2;
                            getParent().requestDisallowInterceptTouchEvent(true);
                        }
                    }
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (layer != null && edge != 0) {
                        if (!dragging && Math.abs(ex - downX) > 3f * d) {
                            beforeTrim=KeySync.layout((Shots.State)model.editor,model.rig);
                            dragging=true;
                        }
                        if (dragging) {
                            int t = msAt(ex);
                            int end = layer.out(model.duration);
                            if (edge == 1) {
                                model.rig.trim(layer,Math.min(t, end - Rig.MIN_DURATION_MS), end, model.duration);
                            } else {
                                model.rig.trim(layer,layer.start, Math.max(layer.start + Rig.MIN_DURATION_MS, t), model.duration);
                            }
                            invalidate();
                        }
                        return true;
                    }
                    return super.onTouchEvent(e);
                case MotionEvent.ACTION_UP:
                    touchX = ex;
                    if (dragging && layer != null) {
                        if(beforeTrim!=null && (savedStart!=layer.start||savedEnd!=layer.end))
                            KeySync.record((Shots.State)model.editor,beforeTrim,"Trim "+layer.label());
                        beforeTrim=null;
                        Shots.select(model.editor,model.rig,index);
                        dragging = false;
                        edge = 0;
                        return true;
                    }
                    edge = 0;
                    performClick();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    beforeTrim=null;
                    if(dragging && layer!=null){layer.start=savedStart;layer.end=savedEnd;invalidate();}
                    dragging = false;
                    edge = 0;
                    return false;
            }
            return super.onTouchEvent(e);
        }

        @Override public boolean performClick() {
            super.performClick();
            model.editor.setPlaying(false);
            if (layer==null || !model.rig.layers.contains(layer))return true;
            if(touchX<x(layer.start)-8*d || touchX>x(layer.out(model.duration))+8*d) {
                Shots.select(model.editor,model.rig,-1);
                return true;
            }
            // Select this exact Camera or Null layer directly on the timeline (no forced popup!)
            boolean alreadySelected = model.rig.selectedIndex == index;
            Shots.select(model.editor,model.rig,index);
            float best = 12 * d;
            Integer snapMs = null;
            for (int t : layer.track.keySet()) {
                if (layer.active(t)) {
                    float diff = Math.abs(x(t) - touchX);
                    if (diff < best) {
                        best = diff;
                        snapMs = t;
                    }
                }
            }
            if (snapMs != null) {
                model.editor.setCurrentTimeSecs(snapMs / 1000f);
            } else if (!layer.active(Rig.ms(model.editor.getCurrentTimeSecs()))) {
                model.editor.setCurrentTimeSecs(layer.start / 1000f);
            }
            Studio.get(model.editor, "astraRefresh");

            // Double-tap opens the screenshot-style Move dock directly below the canvas.
            long now = SystemClock.uptimeMillis();
            if (alreadySelected && (now - lastTapAt) < 420) {
                Activity a = Studio.foreground();
                if (a != null && !a.isFinishing()) {
                    new CameraPanel(a, model.editor, index, 0).show();
                }
            }
            lastTapAt = now;
            return true;
        }
    }
}
