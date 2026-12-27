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

/**
 * First-class separate Camera and Null timeline strips sharing the editor's ruler.
 * Includes direct "+ Camera" and "+ Null" buttons, inline select, Split, Trim,
 * Duplicate, Delete, Move (opens screenshot-style dock strictly below the canvas),
 * and draggable left/right trim handles directly on every strip. Zero Crop on Camera/Null.
 */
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
        height = Math.max(32f, trackHeight);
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

            int stripCount = rig.layers.size() + 1;
            int needed = 1 + stripCount; // child 0 = inline action toolbar, children 1..n = strips
            if (group.getChildCount() > 0 && !(group.getChildAt(0) instanceof ActionRow)) {
                group.removeAllViews();
            }
            if (group.getChildCount() == 0) {
                group.addView(new ActionRow(group.getContext()), -2, -2);
            }
            ((ActionRow) group.getChildAt(0)).bind(this);

            while (group.getChildCount() > needed) group.removeViewAt(group.getChildCount() - 1);
            while (group.getChildCount() < needed) group.addView(new Strip(group.getContext()), -2, -2);
            for (int i = 0; i < stripCount; i++) {
                ((Strip) group.getChildAt(i + 1)).bind(this, i - 1);
            }
            return Unit.INSTANCE;
        };
    }

    /** Compact inline timeline bar: + Camera | + Null | Move | Split | Trim | Dup | Delete (no Crop!) */
    static final class ActionRow extends LinearLayout {
        final float d;
        ShotRows model;
        final TextView moveBtn, splitBtn, trimBtn, dupBtn, delBtn;

        ActionRow(Context c) {
            super(c);
            d = c.getResources().getDisplayMetrics().density;
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(px(2), px(2), px(2), px(2));

            addPill(c, "+ Camera", CameraPanel.GOLD, true, () -> add(true));
            addPill(c, "+ Null", CameraPanel.BLUE, true, () -> add(false));
            moveBtn = addPill(c, "Move", 0xffe6e7eb, false, this::openMove);
            splitBtn = addPill(c, "Split", 0xffe6e7eb, false, this::split);
            trimBtn = addPill(c, "Trim", 0xffe6e7eb, false, this::trim);
            dupBtn = addPill(c, "Dup", 0xffe6e7eb, false, this::duplicate);
            delBtn = addPill(c, "Del", 0xffff8d8d, false, this::delete);
        }

        int px(int dp) { return Math.round(dp * d); }

        TextView addPill(Context c, String label, int color, boolean outlined, Runnable onClick) {
            TextView tv = new TextView(c);
            tv.setText(label);
            tv.setTextColor(color);
            tv.setTextSize(10.5f);
            tv.setSingleLine(true);
            tv.setGravity(Gravity.CENTER);
            tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            tv.setPadding(px(7), px(3), px(7), px(3));
            tv.setMinimumHeight(px(28));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xff1e2228);
            bg.setCornerRadius(px(6));
            if (outlined) bg.setStroke(px(1), color);
            tv.setBackground(bg);
            tv.setOnClickListener(v -> onClick.run());
            LayoutParams lp = new LayoutParams(-2, px(28));
            lp.setMargins(px(2), 0, px(2), 0);
            addView(tv, lp);
            return tv;
        }

        void bind(ShotRows rows) {
            model = rows;
            boolean hasLayer = !rows.rig.layers.isEmpty();
            for (TextView b : new TextView[]{moveBtn, splitBtn, trimBtn, dupBtn, delBtn}) {
                b.setEnabled(hasLayer);
                b.setAlpha(hasLayer ? 1f : 0.35f);
            }
        }

        int nowMs() {
            return Math.min(model.duration, Rig.ms(model.editor.getCurrentTimeSecs()));
        }

        void ensureNullEnabled() {
            if (!(Boolean) Studio.get(model.editor, "getHasNullLayer")) {
                Studio.get(model.editor, "toggleNullCameraLayer");
            }
        }

        void add(boolean camera) {
            if (model == null) return;
            model.editor.setPlaying(false);
            int idx = model.rig.addLayerAt(camera, nowMs() < model.duration ? nowMs() : 0, model.duration);
            model.rig.selectedIndex = idx;
            model.rig.save(model.projectId);
            ensureNullEnabled();
            Studio.get(model.editor, "astraRefresh");
            Toast.makeText(getContext(), "Added " + model.rig.layers.get(idx).label(), Toast.LENGTH_SHORT).show();
        }

        void openMove() {
            if (model == null || model.rig.layers.isEmpty()) return;
            Activity a = Studio.foreground();
            if (a == null || a.isFinishing()) return;
            model.editor.setPlaying(false);
            int idx = Math.max(0, Math.min(model.rig.selectedIndex, model.rig.layers.size() - 1));
            Rig.Layer l = model.rig.layers.get(idx);
            if (!l.active(nowMs())) model.editor.setCurrentTimeSecs(l.start / 1000f);
            new CameraPanel(a, model.editor, idx, 0).show();
        }

        void split() {
            if (model == null || model.rig.layers.isEmpty()) return;
            model.editor.setPlaying(false);
            int idx = Math.max(0, Math.min(model.rig.selectedIndex, model.rig.layers.size() - 1));
            Rig.Layer l = model.rig.layers.get(idx);
            int newIdx = model.rig.splitLayer(idx, nowMs(), model.duration);
            if (newIdx < 0) {
                Toast.makeText(getContext(), "Place playhead inside " + l.label() + " to split", Toast.LENGTH_SHORT).show();
                return;
            }
            model.rig.save(model.projectId);
            Studio.get(model.editor, "astraRefresh");
            Toast.makeText(getContext(), "Split into " + l.label() + " & " + model.rig.layers.get(newIdx).label(), Toast.LENGTH_SHORT).show();
        }

        void duplicate() {
            if (model == null || model.rig.layers.isEmpty()) return;
            int idx = Math.max(0, Math.min(model.rig.selectedIndex, model.rig.layers.size() - 1));
            int newIdx = model.rig.duplicateLayer(idx);
            if (newIdx >= 0) {
                model.rig.save(model.projectId);
                ensureNullEnabled();
                Studio.get(model.editor, "astraRefresh");
            }
        }

        void delete() {
            if (model == null || model.rig.layers.isEmpty()) return;
            int idx = Math.max(0, Math.min(model.rig.selectedIndex, model.rig.layers.size() - 1));
            Rig.Layer l = model.rig.layers.get(idx);
            new AlertDialog.Builder(getContext())
                    .setTitle("Delete " + l.label() + "?")
                    .setMessage("Only this layer and its keys will be removed.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete", (d, w) -> {
                        model.rig.deleteLayer(idx);
                        model.rig.save(model.projectId);
                        Studio.get(model.editor, "astraRefresh");
                    }).show();
        }

        void trim() {
            if (model == null || model.rig.layers.isEmpty()) return;
            int idx = Math.max(0, Math.min(model.rig.selectedIndex, model.rig.layers.size() - 1));
            Rig.Layer l = model.rig.layers.get(idx);
            Context ctx = getContext();
            LinearLayout main = new LinearLayout(ctx);
            main.setOrientation(VERTICAL);
            main.setPadding(px(18), px(6), px(18), 0);
            EditText[] boxes = new EditText[2];
            for (int i = 0; i < 2; i++) {
                final int k = i;
                LinearLayout r = new LinearLayout(ctx);
                r.setGravity(Gravity.CENTER_VERTICAL);
                TextView title = new TextView(ctx);
                title.setText(i == 0 ? "In (s)" : "Out (s)");
                r.addView(title, px(58), -2);
                EditText box = boxes[i] = new EditText(ctx);
                box.setSingleLine(true);
                box.setSelectAllOnFocus(true);
                box.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
                box.setText(String.format(Locale.US, "%.3f", (i == 0 ? l.start : l.out(model.duration)) / 1000f));
                r.addView(box, new LayoutParams(0, -2, 1f));
                TextView setNow = Studio.button(ctx, i == 0 ? "In here" : "Out here");
                setNow.setTextSize(12);
                setNow.setOnClickListener(v -> box.setText(String.format(Locale.US, "%.3f", nowMs() / 1000f)));
                r.addView(setNow, new LayoutParams(-2, px(40)));
                main.addView(r, new LayoutParams(-1, px(48)));
            }
            AlertDialog dlg = new AlertDialog.Builder(ctx)
                    .setTitle("Trim " + l.label())
                    .setView(main)
                    .setNeutralButton("Full", null)
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Apply", null)
                    .create();
            dlg.show();
            dlg.getButton(-3).setOnClickListener(v -> {
                boxes[0].setText("0.000");
                boxes[1].setText(String.format(Locale.US, "%.3f", model.duration / 1000f));
            });
            dlg.getButton(-1).setOnClickListener(v -> {
                try {
                    int a = Math.round(Float.parseFloat(boxes[0].getText().toString().replace(',', '.')) * 1000);
                    int b = Math.round(Float.parseFloat(boxes[1].getText().toString().replace(',', '.')) * 1000);
                    if (l.trim(a, b, model.duration)) {
                        model.rig.save(model.projectId);
                        Studio.get(model.editor, "astraRefresh");
                        dlg.dismiss();
                        return;
                    }
                } catch (NumberFormatException ignored) {}
                boxes[1].setError("Invalid range (0 - " + String.format(Locale.US, "%.2f", model.duration / 1000f) + " s)");
            });
        }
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

        Strip(Context c) {
            super(c);
            d = c.getResources().getDisplayMetrics().density;
            setFocusable(true);
            setClickable(true);
            p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }

        void bind(ShotRows rows, int pos) {
            model = rows;
            index = pos;
            layer = pos < 0 || pos >= rows.rig.layers.size() ? null : rows.rig.layers.get(pos);
            title = layer == null ? "BASE CAM" : layer.label();
            setContentDescription(title + " track");
            requestLayout();
            invalidate();
        }

        @Override protected void onMeasure(int w, int h) {
            int width = (int) Math.ceil(56 * d + model.pxPerSec * Math.max(5, model.duration / 1000f));
            setMeasuredDimension(resolveSize(Math.min(220000, width), w), resolveSize(Math.round(d * model.height), h));
        }

        float x(int ms) {
            return d * 56 + model.pxPerSec * (ms / 1000f);
        }

        int msAt(float px) {
            float raw = (px - d * 56) / Math.max(1f, model.pxPerSec);
            return Math.max(0, Math.min(model.duration, Math.round(raw * 1000f)));
        }

        void diamond(Canvas canvas, float cx, float cy) {
            float r = 3.2f * d;
            canvas.save();
            canvas.rotate(45, cx, cy);
            canvas.drawRect(cx - r, cy - r, cx + r, cy + r, p);
            canvas.restore();
        }

        @Override protected void onDraw(Canvas canvas) {
            float y = getHeight() * .5f, h = getHeight() - 2 * d;
            boolean isSel = layer != null && index == model.rig.selectedIndex;
            int tint = layer == null ? 0xffb8bec8 : layer.camera ? CameraPanel.GOLD : CameraPanel.BLUE;

            // Left track header label
            p.setStyle(Paint.Style.FILL);
            p.setColor(isSel ? 0xff282e38 : 0xff1b2027);
            canvas.drawRoundRect(d, d, 54 * d, h, 5 * d, 5 * d, p);
            if (isSel) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(1.2f * d);
                p.setColor(tint);
                canvas.drawRoundRect(d, d, 54 * d, h, 5 * d, 5 * d, p);
                p.setStyle(Paint.Style.FILL);
            }
            p.setTextSize(8.8f * d);
            p.setColor(tint);
            canvas.drawText(title, 4 * d, y + 3 * d, p);

            float a = x(layer == null ? 0 : layer.start);
            float b = x(layer == null ? model.duration : layer.out(model.duration));
            if (b <= a) return;

            p.setColor(tint);
            p.setAlpha(layer == null ? 20 : isSel ? 82 : 42);
            canvas.drawRoundRect(a, d, b, h, 5 * d, 5 * d, p);
            p.setAlpha(255);

            if (layer == null) {
                if (b - a > d * 90) {
                    p.setColor(0xff9aa3ae);
                    canvas.drawText("Base Pan / Zoom / Roll", a + 7 * d, y + 2.5f * d, p);
                }
                p.setColor(CameraPanel.GOLD);
                for (CameraKeys.Point point : model.manual) {
                    diamond(canvas, x(Rig.ms(point.getTimeSecs())), h - 5 * d);
                }
            } else {
                // Crisp selection outline + wide draggable trim handles
                if (isSel) {
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(1.4f * d);
                    p.setColor(tint);
                    canvas.drawRoundRect(a, d, b, h, 5 * d, 5 * d, p);
                    p.setStyle(Paint.Style.FILL);
                }
                p.setColor(tint);
                float hw = (isSel ? 5f : 3f) * d;
                canvas.drawRoundRect(a, d, a + hw, h, 2 * d, 2 * d, p);
                canvas.drawRoundRect(b - hw, d, b, h, 2 * d, 2 * d, p);

                if (b - a > d * 58) {
                    p.setTextSize(9f * d);
                    canvas.drawText(title, a + hw + 5 * d, y + 2.5f * d, p);
                }
                for (int t : layer.track.keySet()) {
                    if (layer.active(t)) diamond(canvas, x(t), h - 5.5f * d);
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
                        if (!dragging && Math.abs(ex - downX) > 3f * d) dragging = true;
                        if (dragging) {
                            int t = msAt(ex);
                            int end = layer.out(model.duration);
                            if (edge == 1) {
                                layer.trim(Math.min(t, end - Rig.MIN_DURATION_MS), end, model.duration);
                            } else {
                                layer.trim(layer.start, Math.max(layer.start + Rig.MIN_DURATION_MS, t), model.duration);
                            }
                            invalidate();
                        }
                        return true;
                    }
                    return super.onTouchEvent(e);
                case MotionEvent.ACTION_UP:
                    touchX = ex;
                    if (dragging && layer != null) {
                        model.rig.selectedIndex = index;
                        model.rig.save(model.projectId);
                        Studio.get(model.editor, "astraRefresh");
                        dragging = false;
                        edge = 0;
                        return true;
                    }
                    edge = 0;
                    performClick();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    edge = 0;
                    return false;
            }
            return super.onTouchEvent(e);
        }

        @Override public boolean performClick() {
            super.performClick();
            model.editor.setPlaying(false);
            if (layer == null) {
                float best = 12 * d;
                Float at = null;
                for (CameraKeys.Point pt : model.manual) {
                    float diff = Math.abs(x(Rig.ms(pt.getTimeSecs())) - touchX);
                    if (diff < best) {
                        best = diff;
                        at = pt.getTimeSecs();
                    }
                }
                model.select.invoke();
                if (at != null) model.editor.setCurrentTimeSecs(at);
                return true;
            }

            // Select this exact Camera or Null layer directly on the timeline (no forced popup!)
            boolean alreadySelected = model.rig.selectedIndex == index;
            model.rig.selectedIndex = index;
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
