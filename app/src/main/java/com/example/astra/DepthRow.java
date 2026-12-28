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
    private static final int MAX_Z = 1500;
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
        draft.before.forEach((id,keys)->keys.forEach((ms,key)->
            change.recall(draft.rig.plane(id),ms,key)));
        if (entry!=null) change.attach(entry);
        else KeySync.record((Shots.State)editor,change,"Move");
        draft.rig.save(draft.projectId);
    }

    public static void discard(Object editor) {
        Draft draft = drafts.remove(editor);
        if (draft == null) return;
        synchronized (draft.rig) {
            draft.before.forEach((clipId, keys) -> {
                Rig.Track track = draft.rig.plane(clipId);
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
        private final SeekBar slider;
        private Object editor;
        private Rig rig;
        private String projectId;
        private String clipId;
        private int time;
        private boolean dragging;

        Controls(Context context) {
            super(context);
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

            slider = new SeekBar(context);
            slider.setContentDescription("Z Position");
            slider.setMax(MAX_Z - MIN_Z);
            ColorStateList accent = ColorStateList.valueOf(0xffffbe5d);
            slider.setThumbTintList(accent);
            slider.setProgressTintList(accent);
            addView(slider, new LayoutParams(0, Studio.dp(context, 36), 1));

            value = new TextView(context);
            value.setGravity(Gravity.END);
            value.setTextColor(Shots.accent());
            value.setTextSize(12);
            addView(value, new LayoutParams(Studio.dp(context, 44), -2));

            slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onStartTrackingTouch(SeekBar bar) {
                    dragging = true;
                }
                @Override public void onStopTrackingTouch(SeekBar bar) {
                    dragging = false;
                }
                @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                    if (!fromUser || rig == null || clipId == null) return;
                    setDepth(progress+MIN_Z);
                }
            });
            value.setOnClickListener(v -> {
                android.app.Activity a=Studio.foreground();
                if(a==null||rig==null||clipId==null)return;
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
                        } catch(NumberFormatException invalid){Shots.warn("Enter Z from −4.5 to 15");}
                    }).show();
            });
        }

        private void setDepth(int depth){
            synchronized (rig) {
                Rig.Track track = rig.plane(clipId);
                float[] pose = track.pose(time);
                Rig.Key key = track.get(time);
                drafts.computeIfAbsent(editor, ignored -> new Draft(projectId, rig))
                      .remember(clipId, time, key);
                pose[2] = depth / 100f;
                track.put(time, new Rig.Key(pose, key != null && key.jump));
            }
            display(depth);
            Studio.get(editor, "astraRefresh");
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
            boolean visual = "main".equals(track) || "overlay".equals(track);
            setVisibility(visual ? VISIBLE : GONE);
            if (!visual) {
                clipId = null;
                return;
            }
            projectId = Rig.name(state);
            clipId = (String) Studio.get(clip, "getId");
            time = Rig.ms(Studio.num(state, "CurrentTimeSecs"));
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
