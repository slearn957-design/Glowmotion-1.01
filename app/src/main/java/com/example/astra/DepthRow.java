package com.example.astra;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import java.util.Locale;
import kotlin.Unit;
import kotlin.jvm.functions.Function1;

/** The Z control uses the same per-layer track as the Camera panel. */
public final class DepthRow implements Function1<Context, View> {
    private static final int MIN_Z = -900;
    private static final int MAX_Z = 3000;
    private final Object editor;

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
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(Studio.dp(context, 6), 0, Studio.dp(context, 6), 0);
            TextView label = new TextView(context);
            label.setText("Z Position");
            label.setTextSize(12);
            label.setTextColor(0xffe3e5e8);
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
            value.setTextColor(0xffffbe5d);
            value.setTextSize(12);
            addView(value, new LayoutParams(Studio.dp(context, 44), -2));

            slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onStartTrackingTouch(SeekBar bar) {
                    dragging = true;
                }
                @Override public void onStopTrackingTouch(SeekBar bar) {
                    dragging = false;
                    if (rig != null) rig.save(projectId);
                }
                @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                    if (!fromUser || rig == null || clipId == null) return;
                    int depth = progress + MIN_Z;
                    synchronized (rig) {
                        Rig.Track track = rig.plane(clipId);
                        float[] pose = track.pose(time);
                        Rig.Key key = track.get(time);
                        pose[2] = depth;
                        track.put(time, new Rig.Key(pose, key != null && key.jump));
                    }
                    display(depth);
                    Studio.get(editor, "astraRefresh");
                    if (!dragging) rig.save(projectId);
                }
            });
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
                depth = depthTrack == null ? 0 : Math.round(depthTrack.at(time, 2));
            }
            slider.setProgress(depth - MIN_Z);
            display(depth);
        }

        private void display(int depth) {
            value.setText(String.format(Locale.ROOT, "%d", depth));
        }
    }
}
