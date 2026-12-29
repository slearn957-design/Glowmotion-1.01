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
            rotation.setText("3D Rotation");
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
                        } catch(NumberFormatException invalid){Shots.warn("Enter Z from −4.5 to 15");}
                    }).show();
            });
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
            android.app.Activity activity=Studio.foreground();
            if (activity == null || !active) return;
            String selected = clipId;
            int savedTime = time;
            LinearLayout fields = new LinearLayout(activity);
            fields.setOrientation(VERTICAL);
            int padding = Studio.dp(activity, 18);
            fields.setPadding(padding, 0, padding, 0);
            android.widget.EditText[] values = new android.widget.EditText[3];
            float[] pose = getPose();
            String[] names = {"Pitch", "Yaw", "Roll"};
            for (int i=0; i<values.length; i++) {
                TextView label = new TextView(activity);
                label.setText(names[i]);
                label.setTextColor(Shots.ink());
                fields.addView(label);
                android.widget.EditText field = new android.widget.EditText(activity);
                field.setInputType(0x3002);
                field.setTextColor(Shots.ink());
                field.setText(Float.toString(pose[i+3]));
                field.setContentDescription(names[i]);
                values[i] = field;
                fields.addView(field);
            }
            android.app.AlertDialog dialog = Shots.dialog(activity).setTitle("3D Rotation")
                .setView(fields).setNegativeButton("Cancel", null).setPositiveButton("Apply", null).show();
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                if (!active || savedTime != time || !selected.equals(clipId)) {
                    dialog.dismiss();
                    return;
                }
                float[] update = getPose();
                for (int i=0; i<values.length; i++) {
                    try {
                        float degrees=Float.parseFloat(values[i].getText().toString().replace(',','.'));
                        if (!Float.isFinite(degrees) || Math.abs(degrees)>360) throw new NumberFormatException();
                        update[i+3] = degrees;
                    } catch (NumberFormatException invalid) {
                        values[i].setError("Enter degrees from −360 to 360");
                        return;
                    }
                }
                setPose(update);
                dialog.dismiss();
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
