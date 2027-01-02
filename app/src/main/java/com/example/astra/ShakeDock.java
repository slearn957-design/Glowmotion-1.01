package com.example.astra;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.Build;
import android.text.TextUtils;
import android.util.Size;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;
import static com.example.astra.ShakeEdits.*;
import static com.example.astra.Studio.dp;

/** A non-dimming editor pinned below the canvas. The header never scrolls away.
 * The same live draft drives Time, Trim, Layers and the media draw modifier. */
final class ShakeDock {
    static final ExecutorService images=Executors.newSingleThreadExecutor();
    final Activity a;
    final boolean wide;
    final Host e;
    final Row fx;
    final Row owner;
    final Dialog dialog;
    final String mode;
    final float original;
    final ShakeTimeline span;
    final LinkedHashSet<String> ids;
    final ArrayList<TextView> options=new ArrayList<>();
    final LinkedHashMap<String,TextView> tiles=new LinkedHashMap<>();
    final LinearLayout body;
    final TextView title,apply,summary,play;
    TextView all,amount,readout;
    Range range;
    boolean applied,running;
    int active;
    static final int[] lengths={500,1000,2000,5000};
    static String time(int t){return String.format(Locale.US,"%.3f s",t/1000d);}
    static void open(Host e,Row fx,String mode){
        Activity a=Studio.foreground();
        if(a==null||a.isFinishing()||a.isDestroyed())return;
        ShakeTimeline range=range(e,fx);
        if(range==null){Shots.warn("Choose a clip at least 0.5 s long");return;}
        new ShakeDock(a,e,fx,mode,range).show();
    }
    ShakeDock(Activity activity,Host editor,Row row,String action,ShakeTimeline r){
        a=activity;e=editor;fx=row;mode=action;span=r;
        android.content.res.Configuration cfg=a.getResources().getConfiguration();
        wide=cfg.screenWidthDp>cfg.screenHeightDp && cfg.screenWidthDp>=568;
        original=e.getCurrentTimeSecs();e.setPlaying(false);
        owner=parent(e,fx);ids=new LinkedHashSet<>(targets(e,fx));
        dialog=new Dialog(a,Shots.dark()?android.R.style.Theme_Material_Dialog_NoActionBar:
                android.R.style.Theme_Material_Light_Dialog_NoActionBar);
        LinearLayout root=column();
        root.setBackgroundColor(Shots.background());
        root.setPadding(px(8),px(3),px(8),px(4));
        root.setMotionEventSplittingEnabled(false);
        LinearLayout top=line(root,44);
        button(top,"Cancel",1,dialog::dismiss);
        title=button(top,action.equals("Layers")?"Layers":fx.getEffectName(),2.3f,null);
        title.setTextSize(14);
        title.setTextColor(Shots.accent());
        apply=button(top,"Apply",1,this::save);
        style(apply,true);
        ScrollView scroll=new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(true);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        body=column();scroll.addView(body,-1,-2);
        LinearLayout left=body,right=body;
        if(wide&&!mode.equals("Layers")){
            LinearLayout sides=new LinearLayout(a);body.addView(sides,-1,-2);
            left=column();right=column();
            sides.addView(left,new LinearLayout.LayoutParams(0,-2,1f));
            sides.addView(right,new LinearLayout.LayoutParams(0,-2,1f));
        }
        LinearLayout info=line(left,wide?38:42);
        summary=button(info,"",3,null);
        summary.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        play=button(info,"▶ Play",1,this::toggle);
        if(mode.equals("Layers"))layers();
        else timing(left,right);
        dialog.setContentView(root);
        dialog.setCanceledOnTouchOutside(true);
        dialog.setOnDismissListener(d->{
            stop();
            ShakeEdits.preview(e,(Row)null);
            if(!applied){
                e.setCurrentTimeSecs(original);
                if(mode.equals("Add")&&!a.isFinishing()&&!a.isDestroyed()){
                    e.beginToolSession("Effects");e.setActiveToolSetting("Effects");
                }
            }
        });
    }
    int px(int value){return dp(a,value);}
    LinearLayout column(){
        LinearLayout layout=new LinearLayout(a);layout.setOrientation(LinearLayout.VERTICAL);return layout;
    }
    LinearLayout line(LinearLayout parent,int h){
        LinearLayout layout=new LinearLayout(a);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(layout,-1,px(h));return layout;
    }
    TextView button(LinearLayout parent,String name,float weight,Runnable run){
        TextView t=new TextView(a);
        t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        t.setTextSize(12);t.setText(name);t.setTextColor(Shots.ink());
        t.setGravity(Gravity.CENTER);t.setSingleLine();t.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-1,weight);
        lp.setMargins(px(2),px(2),px(2),px(2));
        parent.addView(t,lp);
        if(run!=null){
            t.setFocusable(true);
            t.setOnClickListener(v->run.run());
            style(t,false);
        }
        return t;
    }
    void style(TextView t,boolean on){
        if(t.getBackground()!=null && t.isSelected()==on)return;
        GradientDrawable g=new GradientDrawable();
        g.setCornerRadius(px(10));g.setColor(on?Shots.CYAN:(Shots.dark()?0xff1b1d20:0xffedf0f3));
        t.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x4020e0fe),g,null));
        t.setTextColor(on?0xff001e24:Shots.ink());t.setSelected(on);
    }
    void timing(LinearLayout left,LinearLayout right){
        readout=button(line(left,24),"",1,null);readout.setTextSize(11);if(Build.VERSION.SDK_INT>=26)readout.setAutoSizeTextTypeUniformWithConfiguration(9,12,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        readout.setTypeface(Typeface.MONOSPACE);readout.setTextColor(Shots.accent());
        range=new Range();left.addView(range,-1,px(wide?44:50));
        LinearLayout quick=line(right,44);
        for(int n:lengths){
            TextView v=button(quick,n==500?"0.5 s":(n/1000)+" s",1,()->{
                span.duration(n);changed(span.start);
            });
            if(n>span.high-span.low){v.setEnabled(false);v.setAlpha(.38f);}
            options.add(v);
        }
        LinearLayout fine=line(right,46);
        button(fine,"−",.7f,()->adjust(-1)).setContentDescription("Decrease");
        amount=button(fine,"",2.7f,()->{active=(active+1)%3;refresh();});
        amount.setContentDescription("Fine adjustment");
        button(fine,"+",.7f,()->adjust(1)).setContentDescription("Increase");
        button(fine,"At cursor",1.5f,()->{span.move(ms(original));changed(span.start);});
        LinearLayout tabs=line(right,44);
        for(int i=0;i<3;i++){
            final int k=i;
            button(tabs,new String[]{"Start","End","Intensity"}[i],1,()->{active=k;refresh();});
        }
        if(mode.equals("Edit")){
            HorizontalScrollView list=new HorizontalScrollView(a);
            LinearLayout choices=new LinearLayout(a);
            list.addView(choices,-2,-1);body.addView(list,-1,px(48));
            for(kotlin.Pair<String,String> preset:ShakePresets.catalog(Collections.emptyList())){
                String name=preset.getFirst();
                TextView chip=button(choices,name,0,()->{
                    fx.setEffectName(name);fx.setName("FX · "+name);title.setText(name);changed(span.start);
                });
                chip.getLayoutParams().width=px(118);
            }
        }
    }
    void adjust(int n){
        if(active==0)span.left(span.start+10*n);
        if(active==1)span.right(span.end+10*n);
        if(active==2)fx.setEffectIntensity(Math.max(0,Math.min(100,fx.getEffectIntensity()+n)));
        changed(active==1?span.end-1:span.start);
    }
    void layers(){
        LinearLayout line=line(body,46);
        all=button(line,"All visible",2,()->{
            ids.clear();ids.addAll(visible(e));changed(span.start);
        });
        button(line,"Clear",1,()->{ids.clear();changed(span.start);});
        int i=0;
        for(Row media:visuals(e,false)){
            String id=token(media);
            LinearLayout cell=line(body,54);
            ImageView pic=new ImageView(a);pic.setScaleType(ImageView.ScaleType.CENTER_CROP);
            pic.setImageResource(android.R.drawable.ic_menu_gallery);
            cell.addView(pic,px(44),px(44));
            if(Build.VERSION.SDK_INT>=29&&media.getUri()!=null)images.execute(()->{
                try{
                    Bitmap b=a.getContentResolver().loadThumbnail(media.getUri(),new Size(112,112),null);
                    pic.post(()->{if(pic.isAttachedToWindow())pic.setImageBitmap(b);});
                }catch(Exception unavailable){/* name and layer number remain available */}
            });
            boolean hidden=media.isHidden()||e.getHiddenTracks().contains(media.getTrackType());
            TextView t=button(cell,(++i)+"   "+media.getName()+(hidden?"  ·  Hidden":""),1,()->{
                if(!ids.remove(id))ids.add(id);
                changed(Math.max(span.start,Math.min(start(media),span.end-1)));
            });
            t.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);t.setPadding(px(10),0,px(8),0);
            t.setContentDescription("Target "+i+" "+media.getName());
            pic.setOnClickListener(v->t.performClick());
            tiles.put(id,t);
        }
    }
    final class Mark extends Drawable{
        final boolean on;
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        Mark(boolean on){this.on=on;}
        public int getIntrinsicWidth(){return px(20);}
        public int getIntrinsicHeight(){return px(20);}
        public int getOpacity(){return PixelFormat.TRANSLUCENT;}
        public void setColorFilter(ColorFilter f){p.setColorFilter(f);}
        public void setAlpha(int a){p.setAlpha(a);}
        public void draw(Canvas c){
            int mark=c.save();c.translate(getBounds().left,getBounds().top);
            p.setColor(on?0xff002026:Shots.accent());
            p.setStrokeWidth(px(2));p.setStrokeCap(Paint.Cap.ROUND);
            p.setStyle(on?Paint.Style.FILL:Paint.Style.STROKE);
            c.drawCircle(px(10),px(10),px(8),p);
            if(on){
                p.setColor(Shots.CYAN);
                c.drawLine(px(6),px(10),px(9),px(13),p);
                c.drawLine(px(9),px(13),px(14),px(7),p);
            }
            c.restoreToCount(mark);
        }
    }
    void refresh(){
        List<String> visible=visible(e);
        boolean every=!visible.isEmpty() && ids.size()==visible.size() && ids.containsAll(visible);
        String label=every?"All visible · "+ids.size():ids.size()+" layers";
        if(ids.size()==1&&(!every||owner!=null)){
            for(Row r:visuals(e,false))if(ids.contains(token(r)))label=r.getName();
        }
        summary.setText((mode.equals("Layers")?fx.getEffectName():"Time  "+time(span.length()))+"   /   "+label);
        apply.setEnabled(!ids.isEmpty());apply.setAlpha(ids.isEmpty()?.4f:1f);
        if(range!=null){
            readout.setText("Start "+time(span.start)+"   End "+time(span.end));
            range.setContentDescription("Shake range "+span.start+" "+span.end+" of "+span.low+" "+span.high);
            range.invalidate();
            for(int i=0;i<lengths.length;i++)style(options.get(i),lengths[i]==span.length());
            amount.setText(active==0?"Start  "+time(span.start):active==1?"End  "+time(span.end):
                    "Intensity  "+Math.round(fx.getEffectIntensity())+"%");
        }else{
            style(all,every);
            for(Map.Entry<String,TextView> t:tiles.entrySet()){
                boolean on=ids.contains(t.getKey());
                style(t.getValue(),on);
                t.getValue().setCompoundDrawablesWithIntrinsicBounds(null,null,new Mark(on),null);
            }
        }
    }
    void changed(int cursor){
        stop();
        target(fx,ids);place(fx,span);
        e.setCurrentTimeSecs(cursor/1000f);
        ShakeEdits.preview(e,fx);
        refresh();
    }
    void save(){
        if(ids.isEmpty())return;
        stop();
        bind(fx,owner!=null && ids.size()==1 && ids.contains(token(owner))?owner:null);
        e.setCurrentTimeSecs(span.start/1000f);
        commit(e,fx,mode,false);applied=true;dialog.dismiss();
    }
    void stop(){
        if(!running)return;
        running=false;e.setPlaying(false);play.removeCallbacks(tick);play.removeCallbacks(guard);play.setText("▶ Play");
    }
    final Runnable tick=new Runnable(){
        public void run(){
            if(!running)return;
            if(ms(e.getCurrentTimeSecs())>=span.end-15||!dialog.isShowing()){
                stop();e.setCurrentTimeSecs(span.start/1000f);
            }else play.postDelayed(this,32);
            if(range!=null)range.invalidate();
        }
    };
    void toggle(){
        if(running){stop();return;}
        e.setCurrentTimeSecs(span.start/1000f);running=true;e.setPlaying(true);
        play.setText("Ⅱ Pause");play.post(tick);
        play.postDelayed(guard,span.length()+800L);
    }
    final Runnable guard=()->stop();
    void show(){
        Window win=dialog.getWindow();
        win.setGravity(Gravity.BOTTOM);
        win.setBackgroundDrawable(new ColorDrawable(Shots.background()));
        win.setDimAmount(0);win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        dialog.show();
        Rect visible=new Rect();
        a.getWindow().getDecorView().getWindowVisibleDisplayFrame(visible);
        win.setLayout(-1,Math.min(px(mode.equals("Layers")?292:310),Math.round(visible.height()*(wide?.47f:.42f))));
        changed(span.start);
    }
    final class Range extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        float down;
        int edge,from,to;
        Range(){super(a);setFocusable(true);setClickable(true);}
        float scale(){return Math.max(1,getWidth()-px(48))/(float)(span.high-span.low);}
        float x(int t){return px(24)+(t-span.low)*scale();}
        @Override protected void onDraw(Canvas c){
            float mid=getHeight()/2f,l=x(span.start),r=x(span.end),h=px(15);
            p.setColor(Shots.dark()?0xff202226:0xffedf1f3);
            c.drawRoundRect(x(span.low),mid-h,x(span.high),mid+h,px(6),px(6),p);
            p.setColor(0x4220e0fe);
            c.drawRect(l,mid-h,r,mid+h,p);
            p.setColor(Shots.accent());
            for(float i=x(span.low);i<=x(span.high);i+=px(8)){
                p.setAlpha(i>=l&&i<=r?200:70);
                c.drawRect(i,mid-h,i+px(1),mid-h+px(5),p);
            }
            p.setColor(Shots.CYAN);
            c.drawRoundRect(l-px(17),mid-h,l,mid+h,px(5),px(5),p);
            c.drawRoundRect(r,mid-h,r+px(17),mid+h,px(5),px(5),p);
            p.setColor(0xff002d34);
            for(float at:new float[]{l-px(9),r+px(9)})c.drawRect(at-px(1),mid-px(7),at+px(1),mid+px(7),p);
            if(r-l>px(56)){
                p.setTextSize(px(10));p.setColor(Shots.ink());
                String duration=time(span.length());
                c.drawText(duration,(l+r-p.measureText(duration))/2,mid+px(5),p);
            }
            float playhead=x(ms(e.getCurrentTimeSecs()));
            p.setColor(Shots.ink());c.drawRect(playhead-1,mid-h-px(3),playhead+1,mid+h+px(3),p);
        }
        @Override public boolean onTouchEvent(MotionEvent ev){
            float pos=ev.getX();
            switch(ev.getActionMasked()){
                case MotionEvent.ACTION_DOWN:
                    stop();down=pos;from=span.start;to=span.end;
                    float l=x(from),r=x(to),hit=Math.min(px(6),(r-l)/4);
                    edge=pos>=l-px(24)&&pos<l+hit?1:pos<=r+px(24)&&pos>r-hit?2:0;
                    if(edge!=0)active=edge-1;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    span.start=from;span.end=to;changed(from);return true;
                case MotionEvent.ACTION_MOVE:case MotionEvent.ACTION_UP:
                    int delta=Math.round((pos-down)/scale());
                    if(edge==1)span.left(from+delta);
                    else if(edge==2)span.right(to+delta);
                    else if(down<x(from)||down>x(to))span.move(span.low+Math.round((pos-px(24))/scale()));
                    else span.move(from+delta);
                    changed(edge==2?span.end-1:span.start);
                    if(ev.getActionMasked()==MotionEvent.ACTION_UP)performClick();
                    return true;
            }
            return true;
        }
        public boolean performClick(){super.performClick();return true;}
    }
}
