package com.example.astra;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import kotlin.Unit;
import kotlin.jvm.functions.Function1;

/** The Z control uses the same per-layer track as the Camera panel. */
public final class DepthRow implements Function1<Context, View> {
    private static final int MIN_Z = -450;
    private static final int MAX_Z = 2000;
    // The editor calls the same transaction hooks for every way of closing Move.
    private static final Map<Object, Draft> drafts = new WeakHashMap<>();
    private final Object editor;

    private static final class Draft {
        final String projectId;
        final Rig rig;
        final Map<String, Map<Integer, Rig.Key>> before = new HashMap<>();

        Draft(String projectId, Rig rig) {
            this.projectId = projectId;
            this.rig = rig;
        }

        void remember(String clipId, int time, Rig.Key key) {
            Map<Integer, Rig.Key> keys = before.computeIfAbsent(clipId, ignored -> new HashMap<>());
            if (!keys.containsKey(time)) keys.put(time, key);
        }
    }

    public static void commit(Object editor, KeySync.Entry entry) {
        Draft draft = drafts.remove(editor);
        if (draft == null) return;
        KeySync.Change change=new KeySync.Change(draft.rig,entry==null);
        synchronized(draft.rig) {
            draft.before.forEach((id,keys)->{
                Rig.Track track=draft.rig.planes.get(id);
                if(track==null)return;
                keys.forEach((ms,key)->{
                    if(!KeySync.unchanged(key,track.get(ms)))change.recall(track,ms,key);
                });
            });
        }
        if(change.values.isEmpty())return;
        if (entry!=null) change.attach(entry);
        else KeySync.record((Shots.State)editor,change,"Move");
        draft.rig.save(draft.projectId);
    }

    public static void discard(Object editor) {
        Draft draft = drafts.remove(editor);
        if (draft == null) return;
        synchronized (draft.rig) {
            draft.before.forEach((clipId, keys) -> {
                Rig.Track track = draft.rig.planes.get(clipId);
                if(track==null)return;
                keys.forEach((time, key) -> {
                    if (key == null) track.remove(time);
                    else track.put(time, key);
                });
            });
        }
        Studio.get(editor, "astraRefresh");
    }

    public DepthRow(Object editor) {
        this.editor = editor;
    }

    @Override
    public View invoke(Context context) {
        return new Controls(context);
    }

    public Function1<View, Unit> updater() {
        return view -> {
            ((Controls) view).bind(editor);
            return Unit.INSTANCE;
        };
    }

    private static final class Controls extends LinearLayout {
        private final TextView value;
        private final ArcDial slider;
        private final TextView rotation;
        private Object editor;
        private Rig rig;
        private String projectId;
        private String clipId;
        private int time;
        private boolean active;
        private boolean dragging;

        Controls(Context context) {
            super(context);
            setMotionEventSplittingEnabled(false);
            // A wrap-content AndroidView measures a weighted SeekBar at its
            // intrinsic width, which leaves almost no travel after padding.
            setLayoutParams(new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(Studio.dp(context, 6), 0, Studio.dp(context, 6), 0);
            TextView label = new TextView(context);
            label.setText("Z Position");
            label.setTextSize(12);
            label.setTextColor(Shots.ink());
            addView(label, new LayoutParams(Studio.dp(context, 72), -2));

            slider = new ArcDial(context);
            slider.onGestureStart(()->{
                final Runnable restore=pointUndo();
                return ()->{
                    restore.run();
                    display(slider.getProgress()+MIN_Z);
                };
            });
            slider.setContentDescription("Z Position");
            slider.setMax(MAX_Z - MIN_Z);
            ColorStateList accent = ColorStateList.valueOf(Shots.CYAN);
            slider.setThumbTintList(accent);
            slider.setProgressTintList(accent);
            addView(slider, new LayoutParams(0, Studio.dp(context, 36), 1));

            value = new TextView(context);
            value.setGravity(Gravity.END);
            value.setTextColor(Shots.accent());
            value.setTextSize(12);
            addView(value, new LayoutParams(Studio.dp(context, 44), -2));

            rotation = new TextView(context);
            rotation.setText("3D Move");
            rotation.setTextSize(12);
            rotation.setTextColor(Shots.accent());
            rotation.setGravity(Gravity.CENTER);
            rotation.setOnClickListener(v -> rotationDialog());
            addView(rotation, new LayoutParams(Studio.dp(context, 78), Studio.dp(context, 44)));

            slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onStartTrackingTouch(SeekBar bar) {
                    dragging = true;
                }
                @Override public void onStopTrackingTouch(SeekBar bar) {
                    dragging = false;
                }
                @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                    if (!fromUser || !active) return;
                    setDepth(progress+MIN_Z);
                }
            });
            label.setOnLongClickListener(v -> {
                if(!active)return false;
                slider.setProgress(-MIN_Z);
                setDepth(0);
                return true;
            });
            value.setOnClickListener(v -> {
                android.app.Activity a=Studio.foreground();
                if(a==null || !active)return;
                android.widget.EditText field=new android.widget.EditText(a);
                field.setInputType(0x3002);
                field.setTextColor(Shots.ink());
                field.setText(value.getText());field.selectAll();
                Shots.dialog(a).setTitle("Z Position").setView(field)
                    .setNegativeButton("Cancel",null).setPositiveButton("Apply",(d,w)->{
                        try {
                            float z=Float.parseFloat(field.getText().toString().replace(',','.'));
                            int depth=Math.round(z*100);
                            if(!Float.isFinite(z)||depth<MIN_Z||depth>MAX_Z)throw new NumberFormatException();
                            slider.setProgress(depth-MIN_Z);setDepth(depth);
                        } catch(NumberFormatException invalid){Shots.warn("Enter Z from −4.5 to 20");}
                    }).show();
            });
        }

        private Runnable pointUndo() {
            final Object target=editor;
            Runnable restore=rig.restorePlanePoint(clipId,time);
            return ()->{restore.run();Studio.get(target,"astraRefresh");};
        }

        private void setDepth(int depth) {
            float[] pose = getPose();
            pose[2] = depth / 100f;
            setPose(pose);
            display(depth);
        }

        private float[] getPose() {
            synchronized (rig) {
                Rig.Track track = rig.planes.get(clipId);
                return track == null ? new float[6] : track.pose(time);
            }
        }

        private void setPose(float[] pose) {
            if (!active) return;
            synchronized (rig) {
                Rig.Track track = rig.plane(clipId);
                Rig.Key previous = track.get(time);
                drafts.computeIfAbsent(editor, ignored -> new Draft(projectId, rig))
                      .remember(clipId, time, previous);
                track.put(time, new Rig.Key(pose, previous != null && previous.jump));
            }
            Studio.get(editor, "astraRefresh");
        }

        private void rotationDialog() {
            android.app.Activity a=Studio.foreground();
            if (a==null || !active) return;
            final String selected=clipId;
            final int ms=time;
            final Rig scene=rig;
            final Runnable undoDialog=scene.restorePlanePoint(selected,ms);
            final float[] pose=getPose();
            final float[] initial=pose.clone();
            final String[] names={"X","Y","Z","Pitch","Yaw","Roll"};
            final int[] low={-6000,-6000,MIN_Z,-3600,-3600,-3600};
            final int[] high={6000,6000,MAX_Z,3600,3600,3600};
            final int[] unit={1,1,100,10,10,10};
            boolean[] committed={false},changed={false};
            LinearLayout fields=new LinearLayout(a);
            fields.setMotionEventSplittingEnabled(false);
            fields.setOrientation(VERTICAL);
            fields.setPadding(Studio.dp(a,12),0,Studio.dp(a,12),Studio.dp(a,4));
            android.widget.ScrollView scroll=new android.widget.ScrollView(a);
            scroll.addView(fields);
            android.widget.EditText[] input=new android.widget.EditText[6];
            TextView tabs=new TextView(a);
            tabs.setGravity(Gravity.CENTER);tabs.setTextColor(Shots.accent());
            tabs.setText("Position    •    Rotation");
            fields.addView(tabs,new LayoutParams(-1,Studio.dp(a,42)));
            for(int i=0;i<6;i++) {
                final int axis=i;
                LinearLayout row=new LinearLayout(a);
                row.setGravity(Gravity.CENTER_VERTICAL);
                fields.addView(row,new LayoutParams(-1,Studio.dp(a,52)));
                if(i>=3)row.setVisibility(GONE);
                TextView label=new TextView(a);
                label.setText(names[i]);
                label.setTextColor(Shots.ink());
                label.setTextSize(13);label.setGravity(Gravity.CENTER_VERTICAL);
                row.addView(label,new LayoutParams(Studio.dp(a,48),-1));
                ArcDial dial=new ArcDial(a);dial.setContentDescription("3D "+names[i]);
                dial.setMax(high[i]-low[i]);dial.setProgress(Math.round(pose[i]*unit[i])-low[i]);
                row.addView(dial,new LayoutParams(0,-1,1));
                android.widget.EditText number=input[i]=new android.widget.EditText(a);
                number.setTextSize(13);number.setTextColor(Shots.ink());number.setSingleLine(true);
                number.setSelectAllOnFocus(true);number.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
                number.setInputType(0x3002);number.setText(Float.toString(pose[i]));
                number.setContentDescription(names[i]);
                row.addView(number,new LayoutParams(Studio.dp(a,78),-1));
                // Keep the scrub origin and the live plane in sync while typing.
                // Empty fields, an unfinished minus, and invalid values aren't keys.
                number.addTextChangedListener(new android.text.TextWatcher(){
                    public void beforeTextChanged(CharSequence s,int start,int count,int after){}
                    public void onTextChanged(CharSequence s,int start,int before,int count){}
                    public void afterTextChanged(android.text.Editable text){
                        if(!active||time!=ms||!selected.equals(clipId)||scene!=rig)return;
                        try {
                            float n=Float.parseFloat(text.toString().replace(',','.'));
                            if(!Float.isFinite(n)||n*unit[axis]<low[axis]||n*unit[axis]>high[axis]||n==pose[axis])return;
                            dial.setProgress(Math.round(n*unit[axis])-low[axis]);
                            pose[axis]=n;
                            changed[0]=true;
                            setPose(pose);
                        }catch(NumberFormatException incomplete){ /* Keep the last valid pose. */ }
                    }
                });
                Runnable update=()->{
                    if(!active||time!=ms||!selected.equals(clipId)||scene!=rig)return;
                    pose[axis]=(dial.getProgress()+low[axis])/(float)unit[axis];
                    number.setText(Float.toString(pose[axis]));
                    changed[0]=true;setPose(pose);
                };
                label.setOnLongClickListener(v->{dial.setProgress(-low[axis]);update.run();return true;});
                dial.onGestureStart(()->{
                    Runnable restore=pointUndo();
                    float previous=pose[axis];
                    String text=number.getText().toString();
                    boolean wasChanged=changed[0];
                    return ()->{
                        pose[axis]=previous;
                        number.setText(text);
                        changed[0]=wasChanged;
                        restore.run();
                    };
                });
                dial.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
                    public void onProgressChanged(SeekBar bar,int progress,boolean user){if(user)update.run();}
                    public void onStartTrackingTouch(SeekBar bar){}
                    public void onStopTrackingTouch(SeekBar bar){}
                });
            }
            tabs.setOnClickListener(v->{
                // Leaving numerical input must not leave the keyboard pushing
                // the rotation dials over the selected object on the canvas.
                android.view.inputmethod.InputMethodManager keyboard=
                    a.getSystemService(android.view.inputmethod.InputMethodManager.class);
                if(keyboard!=null)keyboard.hideSoftInputFromWindow(tabs.getWindowToken(),0);
                boolean rotations=fields.getChildAt(1).getVisibility()==VISIBLE;
                for(int i=0;i<6;i++)fields.getChildAt(i+1).setVisibility((i>=3)==rotations?VISIBLE:GONE);
                tabs.setText(rotations?"Rotation    •    Position":"Position    •    Rotation");
            });
            android.app.AlertDialog popup=Shots.dialog(a).setView(scroll)
                .setNegativeButton("Cancel",null).setPositiveButton("Apply",null).create();
            popup.setOnDismissListener(d->{
                if(committed[0]||!changed[0])return;
                undoDialog.run();
                Studio.get(editor,"astraRefresh");
            });
            popup.show();
            android.view.Window window=popup.getWindow();
            if(window!=null) {
                window.setGravity(Gravity.BOTTOM);
                window.setDimAmount(.10f);
                window.setLayout(-1,-2);
            }
            popup.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
                if(!active||time!=ms||!selected.equals(clipId)||scene!=rig){popup.dismiss();return;}
                float[] update=pose.clone();
                for(int i=0;i<6;i++)try{
                    float n=Float.parseFloat(input[i].getText().toString().replace(',','.'));
                    if(!Float.isFinite(n)||n*unit[i]<low[i]||n*unit[i]>high[i])throw new NumberFormatException();
                    update[i]=n;
                }catch(NumberFormatException bad){
                    if(((View)input[i].getParent()).getVisibility()!=VISIBLE)tabs.performClick();
                    input[i].setError("Range "+low[i]/(float)unit[i]+" to "+high[i]/(float)unit[i]);
                    input[i].requestFocus();return;
                }
                if(!java.util.Arrays.equals(initial,update)){
                    committed[0]=true;
                    setPose(update);
                }
                popup.dismiss();
            });
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            // Compose can remeasure interoperating views with an upper bound.
            // Keep the rail full width even in that pass, respecting the drawer.
            if (MeasureSpec.getMode(widthSpec) == MeasureSpec.AT_MOST) {
                widthSpec = MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthSpec), MeasureSpec.EXACTLY);
            }
            super.onMeasure(widthSpec, heightSpec);
        }

        void bind(Object state) {
            if (dragging) return;
            editor = state;
            Object clip = Studio.get(state, "getSelectedClip");
            if (clip == null) {
                String track = (String) Studio.get(state, "getSelectedTrackType");
                if (track == null || track.equals("main")) clip = Studio.get(state, "getActiveMainClip");
            }
            String track = clip == null ? "" : (String) Studio.get(clip, "getTrackType");
            boolean visual = "main".equals(track) || "overlay".equals(track) || "text".equals(track);
            setVisibility(visual ? VISIBLE : GONE);
            active = false;
            if (!visual) {
                clipId = null;
                return;
            }
            projectId = Rig.name(state);
            clipId = (String) Studio.get(clip, "getId");
            time = Rig.ms(Studio.num(state, "CurrentTimeSecs"));
            Shots.Timed timed = (Shots.Timed)clip;
            active = time >= Rig.ms(timed.getStartSecs())
                && time <= Rig.ms(timed.getStartSecs()+timed.getDurationSecs());
            slider.setEnabled(active);
            value.setEnabled(active);
            rotation.setEnabled(active);
            rig = Rig.load(projectId);
            int depth;
            synchronized (rig) {
                Rig.Track depthTrack = rig.planes.get(clipId);
                depth = depthTrack == null ? 0 : Math.round(100*depthTrack.at(time, 2));
            }
            slider.setProgress(depth - MIN_Z);
            display(depth);
        }

        private void display(int depth) {
            value.setText(String.format(Locale.ROOT, "%.2f", depth/100f));
        }
    }
}
