package com.example.astra;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.util.*;
import static com.example.astra.Studio.*;

/**
 * Screenshot-style compact scrollable Move / Camera dock pinned strictly below
 * the unobstructed video canvas. Zero Crop controls on Camera/Null layers.
 * Allows editing any independent Camera, Null, Main, or PIP layer separately.
 */
public final class CameraPanel {
    static volatile int dock;
    static volatile int timelineTopY;

    public static void measured(int pixels) {
        dock = pixels;
    }

    public static void timelineTop(int screenY) {
        if (screenY > 0) timelineTopY = screenY;
    }

    static final int GOLD = 0xffffb749;
    static final int BLUE = 0xff72d4ff;
    static final int MINT = 0xff91d0b4;
    static final int TEXT = 0xffe6e7eb;
    static final int SUBTEXT = 0xffc9ced6;
    static final int BG = 0xff141619;
    static final int SURFACE = 0xff23262a;
    static final int SURFACE_ACTIVE = 0xff2f343b;

    final Context c;
    final Object state;
    final String id;
    final Rig rig;
    final Dialog dialog;
    final int duration;
    final List<Rig.Layer> backup;
    final int oldCameras, oldNulls, oldSelected;
    final boolean oldConfig;
    final Map<Rig.Track, Rig.Track> planes = new LinkedHashMap<>();
    final ArrayList<String> names = new ArrayList<>();
    final ArrayList<Rig.Track> lanes = new ArrayList<>();

    final LinearLayout root;
    final ScrollView bodyScroll;
    final LinearLayout bodyContent;
    final LinearLayout lanesBox;
    final LinearLayout chipsRow;
    final HorizontalScrollView chipsScroll;
    final TextView clockText, viewBtn, jumpBtn;
    final TextView splitBtn, trimBtn, deleteBtn;
    final SeekBar scrubber;
    final Guide guide;
    final ArrayList<Bar> laneBars = new ArrayList<>();
    final ArrayList<TextView> chipViews = new ArrayList<>();

    final String[] views = {"Front", "Side", "Top"};
    final String[] axes = {"X", "Y", "Z", "Roll", "Yaw"};
    final int[] range = {1400, 1400, 3000, 180, 360};
    final SeekBar[] axisSliders = new SeekBar[5];
    final TextView[] axisValues = new TextView[5];

    int time, selected, view = 1; // default Side (Z / Y) matching reference screenshot
    boolean committed, syncing;
    float[] pose = new float[5];
    ViewTreeObserver.OnGlobalLayoutListener layoutWatcher;

    CameraPanel(Context context, Object editor) {
        this(context, editor, -1, 0);
    }

    CameraPanel(Context context, Object editor, int target, int add) {
        c = context;
        state = editor;
        id = Rig.name(editor);
        rig = Rig.load(id);
        time = Rig.ms(num(editor, "CurrentTimeSecs"));
        duration = Math.max(1, Rig.ms(num(editor, "TotalProjectDuration")));
        time = Math.min(time, duration);

        backup = rig.snapshot();
        oldCameras = rig.nextCam;
        oldNulls = rig.nextNull;
        oldConfig = rig.configured;
        oldSelected = rig.selectedIndex;

        try {
            state.getClass().getMethod("setPlaying", boolean.class).invoke(state, false);
        } catch (ReflectiveOperationException ignored) {}

        if (add != 0) {
            if (!rig.configured && rig.tracks[0].isEmpty() && rig.tracks[1].isEmpty()) {
                rig.clearLayers();
            }
            target = rig.addLayerAt(add == 1, time < duration ? time : 0, duration);
        }

        rebuild();
        if (target < 0) target = rig.selectedIndex;
        selected = Math.max(0, Math.min(target, Math.max(0, lanes.size() - 1)));
        rig.selectedIndex = Math.min(selected, Math.max(0, rig.layers.size() - 1));

        dialog = new Dialog(c, android.R.style.Theme_Material_NoActionBar);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        root = column();
        root.setBackgroundColor(BG);
        root.setPadding(dp(c, 8), dp(c, 4), dp(c, 8), dp(c, 4));
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets nav = insets.getInsets(WindowInsets.Type.navigationBars());
                v.setPadding(dp(c, 8), dp(c, 4), dp(c, 8), Math.max(dp(c, 4), nav.bottom));
                return insets;
            });
        }

        // Pinned top header: Side ▾ | 0.76s ◇ | Cancel | Apply
        LinearLayout top = row(root, 44);
        viewBtn = chipButton(top, views[view] + " ▾", TEXT, this::cycleView);
        clockText = chipButton(top, "", TEXT, this::showKeys);
        clockText.setTextSize(12);
        chipButton(top, "Cancel", TEXT, dialog::dismiss);
        TextView applyBtn = chipButton(top, "Apply", GOLD, () -> {
            if (!(Boolean) get(state, "getHasNullLayer") && !rig.layers.isEmpty()) {
                get(state, "toggleNullCameraLayer");
            }
            rig.configured = true;
            rig.selectedIndex = Math.max(0, Math.min(selected, Math.max(0, rig.layers.size() - 1)));
            rig.save(id);
            committed = true;
            dialog.dismiss();
        });
        applyBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));

        // Compact scrollable middle section so ALL controls stay reachable without ever hiding canvas.
        bodyScroll = new ScrollView(c);
        bodyScroll.setVerticalScrollBarEnabled(true);
        bodyScroll.setFillViewport(false);
        root.addView(bodyScroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        bodyContent = column();
        bodyContent.setPadding(0, dp(c, 2), 0, dp(c, 4));
        bodyScroll.addView(bodyContent, new ViewGroup.LayoutParams(-1, -2));

        // 1. Schematic Z/Y (or X/Y, X/Z) graph
        guide = new Guide(c);
        LinearLayout.LayoutParams guideLp = new LinearLayout.LayoutParams(-1, dp(c, 104));
        guideLp.topMargin = dp(c, 2);
        guideLp.bottomMargin = dp(c, 4);
        bodyContent.addView(guide, guideLp);

        // 2. Mini Camera / Null keyframe lanes with playhead + inline edge trim
        lanesBox = column();
        bodyContent.addView(lanesBox, new LinearLayout.LayoutParams(-1, -2));

        // 3. Playhead scrubber row: ◀ | cyan SeekBar | ▶
        LinearLayout transport = row(bodyContent, 42);
        TextView prevBtn = chipButton(transport, "◀", TEXT, () -> seek(-1));
        prevBtn.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 48), dp(c, 38)));
        scrubber = new SeekBar(c);
        scrubber.setMax(duration);
        scrubber.setContentDescription("Camera playhead");
        scrubber.setProgressTintList(ColorStateList.valueOf(BLUE));
        scrubber.setThumbTintList(ColorStateList.valueOf(BLUE));
        scrubber.setOnSeekBarChangeListener(new Listener() {
            public void onProgressChanged(SeekBar s, int ms, boolean user) {
                if (user) go(ms);
            }
        });
        transport.addView(scrubber, new LinearLayout.LayoutParams(0, -1, 1f));
        TextView nextBtn = chipButton(transport, "▶", TEXT, () -> seek(1));
        nextBtn.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 48), dp(c, 38)));

        // 4. Horizontal layer chips (Camera, Camera 2, Null, Null 2, Main, PIP...)
        chipsScroll = new HorizontalScrollView(c);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout.LayoutParams chipScrollLp = new LinearLayout.LayoutParams(-1, dp(c, 42));
        chipScrollLp.topMargin = dp(c, 2);
        bodyContent.addView(chipsScroll, chipScrollLp);
        chipsRow = new LinearLayout(c);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsRow.setGravity(Gravity.CENTER_VERTICAL);
        chipsScroll.addView(chipsRow, new ViewGroup.LayoutParams(-2, dp(c, 42)));

        // 5. Compact separate layer action row (NO Crop button on Camera/Null!)
        LinearLayout layerOps = row(bodyContent, 40);
        TextView addCam = chipButton(layerOps, "+ Cam", GOLD, () -> addLayer(true));
        addCam.setTextSize(12);
        TextView addNull = chipButton(layerOps, "+ Null", BLUE, () -> addLayer(false));
        addNull.setTextSize(12);
        splitBtn = chipButton(layerOps, "Split", TEXT, this::splitSelected);
        splitBtn.setTextSize(12);
        trimBtn = chipButton(layerOps, "Trim", TEXT, this::trimDialog);
        trimBtn.setTextSize(12);
        deleteBtn = chipButton(layerOps, "Delete", TEXT, this::deleteLayer);
        deleteBtn.setTextSize(12);

        // 6. All 5 simultaneous X, Y, Z, Roll, Yaw sliders matching reference screenshot
        for (int i = 0; i < 5; i++) {
            final int ax = i;
            LinearLayout sliderRow = new LinearLayout(c);
            sliderRow.setOrientation(LinearLayout.HORIZONTAL);
            sliderRow.setGravity(Gravity.CENTER_VERTICAL);
            sliderRow.setMinimumHeight(dp(c, 40));

            TextView label = new TextView(c);
            label.setText(axes[i] + "  0");
            label.setTextColor(GOLD);
            label.setTextSize(13);
            label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            label.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            label.setPadding(dp(c, 6), 0, dp(c, 4), 0);
            label.setMinHeight(dp(c, 40));
            label.setContentDescription("Reset " + axes[i]);
            label.setOnClickListener(v -> {
                if (current() == null) return;
                pose[ax] = 0f;
                write(isJump());
            });
            axisValues[i] = label;
            sliderRow.addView(label, new LinearLayout.LayoutParams(dp(c, 82), -1));

            SeekBar sb = new SeekBar(c);
            sb.setMax(range[i] * 2);
            sb.setProgress(range[i]);
            sb.setContentDescription(axes[i]);
            sb.setProgressTintList(ColorStateList.valueOf(GOLD));
            sb.setThumbTintList(ColorStateList.valueOf(GOLD));
            sb.setOnSeekBarChangeListener(new Listener() {
                public void onProgressChanged(SeekBar bar, int p, boolean user) {
                    if (syncing || !user) return;
                    pose[ax] = p - range[ax];
                    write(isJump());
                }
            });
            axisSliders[i] = sb;
            sliderRow.addView(sb, new LinearLayout.LayoutParams(0, -1, 1f));
            bodyContent.addView(sliderRow, new LinearLayout.LayoutParams(-1, dp(c, 40)));
        }

        // Pinned bottom action bar: + Key | Jump | Delete key | Reset
        LinearLayout footer = row(root, 44);
        chipButton(footer, "+ Key", TEXT, () -> write(false));
        jumpBtn = chipButton(footer, "Jump", TEXT, () -> write(!isJump()));
        chipButton(footer, "Delete key", TEXT, () -> {
            if (current() != null) synchronized (rig) { current().remove(time); }
            refresh();
        });
        chipButton(footer, "Reset", TEXT, () -> {
            pose = new float[5];
            write(false);
            refresh();
        });

        dialog.setOnDismissListener(d -> {
            Activity a = foreground();
            if (a != null && layoutWatcher != null && a.getWindow() != null) {
                a.getWindow().getDecorView().getViewTreeObserver().removeOnGlobalLayoutListener(layoutWatcher);
                layoutWatcher = null;
            }
            if (!committed) {
                synchronized (rig) {
                    rig.restore(backup, oldCameras, oldNulls);
                    rig.configured = oldConfig;
                    rig.selectedIndex = oldSelected;
                    for (Map.Entry<Rig.Track, Rig.Track> e : planes.entrySet()) {
                        e.getKey().clear();
                        e.getKey().putAll(e.getValue());
                    }
                }
            }
            get(state, "astraRefresh");
        });

        rebuildUiLists();
        refresh();
    }

    /** Finds the strict bottom pixel of the unobstructed video canvas in screen space. */
    int computeDockHeight() {
        int screenH = c.getResources().getDisplayMetrics().heightPixels;
        Rect visible = new Rect();
        int visibleBottom = screenH;
        int canvasBottom = 0;

        Activity a = foreground();
        if (a != null && a.getWindow() != null) {
            View decor = a.getWindow().getDecorView();
            decor.getWindowVisibleDisplayFrame(visible);
            if (visible.bottom > 0) visibleBottom = visible.bottom;
            // Measure any visible TextureView inside the editor canvas preview.
            int texBottom = findCanvasTextureBottom(decor);
            if (texBottom > 0) canvasBottom = texBottom;
        }

        // Cross-check with ShotRows timeline top position (always below the canvas).
        if (timelineTopY > 0) {
            // Leave headroom above the timeline strips if TextureView wasn't found (e.g. still photo).
            if (canvasBottom == 0) {
                canvasBottom = Math.max(0, timelineTopY - dp(c, 12));
            }
        }

        int maxAllowed;
        if (canvasBottom > 0 && visibleBottom > canvasBottom) {
            maxAllowed = visibleBottom - canvasBottom - dp(c, 8);
        } else {
            // Conservative fallback so the canvas preview always dominates the top half of the screen.
            maxAllowed = Math.round(screenH * 0.46f);
        }

        int desired = dock > 0 ? Math.min(dock, maxAllowed) : maxAllowed;
        // Clamp hard ceiling so dock can NEVER rise above 54% of visible display height even on tiny screens.
        int hardCap = Math.round(visibleBottom * 0.54f);
        int minFloor = Math.min(dp(c, 180), maxAllowed);
        return Math.max(minFloor, Math.min(desired, hardCap));
    }

    int findCanvasTextureBottom(View v) {
        if (v == null || v.getVisibility() != View.VISIBLE) return 0;
        if (v instanceof TextureView) {
            if (v.getWidth() > dp(c, 80) && v.getHeight() > dp(c, 80)) {
                int[] loc = new int[2];
                v.getLocationOnScreen(loc);
                return loc[1] + v.getHeight();
            }
            return 0;
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            int best = 0;
            for (int i = 0; i < vg.getChildCount(); i++) {
                int b = findCanvasTextureBottom(vg.getChildAt(i));
                if (b > best) best = b;
            }
            return best;
        }
        return 0;
    }

    void applyWindowBounds() {
        Window w = dialog.getWindow();
        if (w == null) return;
        int h = computeDockHeight();
        w.setGravity(Gravity.BOTTOM);
        w.setDimAmount(0f);
        w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(BG));
        w.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL);
        w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, h);
    }

    void show() {
        dialog.setContentView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, computeDockHeight()));
        applyWindowBounds();
        dialog.show();
        applyWindowBounds();

        Activity a = foreground();
        if (a != null && a.getWindow() != null) {
            View decor = a.getWindow().getDecorView();
            layoutWatcher = () -> {
                if (dialog.isShowing()) applyWindowBounds();
            };
            decor.getViewTreeObserver().addOnGlobalLayoutListener(layoutWatcher);
        }
    }

    void rebuild() {
        names.clear();
        lanes.clear();
        for (Rig.Layer l : rig.layers) {
            names.add(l.label());
            lanes.add(l.track);
        }
        for (String kind : new String[]{"Main", "Overlay"}) {
            int n = 0;
            for (Object clip : (List<?>) get(state, "get" + kind + "Clips")) {
                String name = String.valueOf(get(clip, "getName"));
                names.add((kind.equals("Main") ? "Main " : "PIP ") + (++n) + " · " + name);
                Rig.Track tr = rig.plane((String) get(clip, "getId"));
                if (!planes.containsKey(tr)) {
                    Rig.Track original = new Rig.Track();
                    original.putAll(tr);
                    planes.put(tr, original);
                }
                lanes.add(tr);
            }
        }
    }

    void rebuildUiLists() {
        // Mini keyframe lanes: show active Camera + active Null (plus selected if different)
        lanesBox.removeAllViews();
        laneBars.clear();
        ArrayList<Integer> showLanes = new ArrayList<>();
        if (selected < rig.layers.size()) {
            showLanes.add(selected);
            boolean selCam = rig.layers.get(selected).camera;
            for (int i = rig.layers.size() - 1; i >= 0; i--) {
                if (rig.layers.get(i).camera != selCam && rig.layers.get(i).active(time)) {
                    showLanes.add(i);
                    break;
                }
            }
        } else {
            Rig.Layer cam = rig.cameraAt(time);
            if (cam != null) showLanes.add(rig.layers.indexOf(cam));
            for (int i = rig.layers.size() - 1; i >= 0; i--) {
                if (!rig.layers.get(i).camera && rig.layers.get(i).active(time)) {
                    showLanes.add(i);
                    break;
                }
            }
            if (selected < lanes.size()) showLanes.add(selected);
        }
        for (int idx : showLanes) {
            if (idx < 0 || idx >= lanes.size()) continue;
            LinearLayout line = new LinearLayout(c);
            line.setOrientation(LinearLayout.HORIZONTAL);
            line.setGravity(Gravity.CENTER_VERTICAL);
            TextView lbl = new TextView(c);
            String full = names.get(idx);
            lbl.setText(full.split(" · ")[0]);
            lbl.setTextColor(color(idx));
            lbl.setTextSize(11);
            lbl.setSingleLine(true);
            lbl.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            lbl.setOnClickListener(v -> choose(idx));
            line.addView(lbl, new LinearLayout.LayoutParams(dp(c, 58), -2));
            Bar bar = new Bar(idx);
            laneBars.add(bar);
            line.addView(bar, new LinearLayout.LayoutParams(0, dp(c, 26), 1f));
            lanesBox.addView(line, new LinearLayout.LayoutParams(-1, dp(c, 26)));
        }

        // Horizontal layer chips
        chipsRow.removeAllViews();
        chipViews.clear();
        for (int i = 0; i < lanes.size(); i++) {
            final int k = i;
            TextView chip = new TextView(c);
            chip.setText(names.get(i));
            chip.setTextSize(12);
            chip.setSingleLine(true);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(c, 12), 0, dp(c, 12), 0);
            chip.setMinHeight(dp(c, 36));
            chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            chip.setOnClickListener(v -> choose(k));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(c, 36));
            lp.setMargins(dp(c, 2), 0, dp(c, 2), 0);
            chipsRow.addView(chip, lp);
            chipViews.add(chip);
        }
        if (selected >= 0 && selected < chipViews.size()) {
            TextView chosen = chipViews.get(selected);
            chipsScroll.post(() -> chipsScroll.scrollTo(Math.max(0, chosen.getLeft() - dp(c, 12)), 0));
        }
    }

    Rig.Track current() {
        return selected >= 0 && selected < lanes.size() ? lanes.get(selected) : null;
    }

    Rig.Layer layer() {
        return selected >= 0 && selected < rig.layers.size() ? rig.layers.get(selected) : null;
    }

    int color(int i) {
        if (i < 0 || i >= rig.layers.size()) return MINT;
        return rig.layers.get(i).camera ? GOLD : BLUE;
    }

    void addLayer(boolean camera) {
        int idx = rig.addLayerAt(camera, time < duration ? time : 0, duration);
        if (time >= duration) go(0);
        selected = idx;
        rebuild();
        rebuildUiLists();
        refresh();
    }

    void splitSelected() {
        Rig.Layer l = layer();
        if (l == null) {
            Toast.makeText(c, "Select a Camera or Null layer to split", Toast.LENGTH_SHORT).show();
            return;
        }
        int newIdx = rig.splitLayer(selected, time, duration);
        if (newIdx < 0) {
            Toast.makeText(c, "Move playhead inside " + l.label() + " to split", Toast.LENGTH_SHORT).show();
            return;
        }
        selected = newIdx;
        rebuild();
        rebuildUiLists();
        refresh();
        Toast.makeText(c, "Split into " + l.label() + " & " + rig.layers.get(newIdx).label(), Toast.LENGTH_SHORT).show();
    }

    void deleteLayer() {
        if (layer() == null) return;
        new AlertDialog.Builder(c)
                .setTitle("Delete " + names.get(selected) + "?")
                .setMessage("Only this layer and its keys will be removed.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete layer", (d, k) -> {
                    synchronized (rig) {
                        rig.deleteLayer(selected);
                    }
                    rebuild();
                    selected = Math.max(0, Math.min(lanes.size() - 1, selected));
                    rebuildUiLists();
                    refresh();
                })
                .show();
    }

    void choose(int n) {
        if (n < 0 || n >= lanes.size()) return;
        selected = n;
        if (n < rig.layers.size()) rig.selectedIndex = n;
        Rig.Layer l = layer();
        if (l != null && !l.active(time) && l.start < duration) {
            go(l.start);
        }
        rebuildUiLists();
        refresh();
    }

    void go(int ms) {
        time = Math.max(0, Math.min(duration, ms));
        try {
            state.getClass().getMethod("setCurrentTimeSecs", float.class).invoke(state, time / 1000f);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        refresh();
    }

    void seek(int d) {
        Integer next = current() == null ? null : (d > 0 ? current().higherKey(time) : current().lowerKey(time));
        Rig.Layer l = layer();
        if (next != null && l != null && !l.active(next)) next = null;
        go(next == null ? time + d * 100 : next);
    }

    String seconds(int ms) {
        return String.format(Locale.US, "%.3f", ms / 1000f);
    }

    void trimDialog() {
        Rig.Layer l = layer();
        if (l == null) return;
        LinearLayout main = column();
        main.setPadding(dp(c, 18), 0, dp(c, 18), 0);
        EditText[] boxes = new EditText[2];
        for (int i = 0; i < 2; i++) {
            final int k = i;
            LinearLayout r = row(main, 54);
            TextView title = new TextView(c);
            title.setText(i == 0 ? "In (s)" : "Out (s)");
            r.addView(title, dp(c, 60), -2);
            EditText box = boxes[i] = new EditText(c);
            box.setSingleLine(true);
            box.setSelectAllOnFocus(true);
            box.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
            box.setContentDescription(i == 0 ? "Start seconds" : "End seconds");
            box.setText(seconds(i == 0 ? l.start : l.out(duration)));
            r.addView(box, new LinearLayout.LayoutParams(0, -2, 1.25f));
            chipButton(r, i == 0 ? "In here" : "Out here", TEXT, () -> boxes[k].setText(seconds(time)));
        }
        AlertDialog d = new AlertDialog.Builder(c)
                .setTitle("Trim " + l.label())
                .setView(main)
                .setNeutralButton("Full length", null)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Set trim", null)
                .create();
        d.show();
        d.getButton(-3).setOnClickListener(v -> {
            boxes[0].setText("0.000");
            boxes[1].setText(seconds(duration));
        });
        d.getButton(-1).setOnClickListener(v -> {
            try {
                int a = Math.round(Float.parseFloat(boxes[0].getText().toString().replace(',', '.')) * 1000);
                int b = Math.round(Float.parseFloat(boxes[1].getText().toString().replace(',', '.')) * 1000);
                if (l.trim(a, b, duration)) {
                    d.dismiss();
                    go(l.active(time) ? time : l.start);
                    return;
                }
            } catch (NumberFormatException ignored) {}
            boxes[1].setError("Use a later end, up to " + seconds(duration) + " s");
        });
    }

    boolean isJump() {
        Rig.Key k = current() == null ? null : current().get(time);
        return k != null && k.jump;
    }

    void write(boolean cut) {
        if (current() == null) return;
        Rig.Layer l = layer();
        if (l != null && !l.active(time) && !(time == duration && l.end == Rig.END)) {
            Toast.makeText(c, "Move inside " + l.label() + " or extend the trim", Toast.LENGTH_SHORT).show();
            refresh();
            return;
        }
        synchronized (rig) {
            current().put(time, new Rig.Key(pose, cut));
        }
        update();
    }

    void refresh() {
        pose = current() == null ? new float[5] : current().pose(time);
        syncing = true;
        scrubber.setProgress(time);
        for (int i = 0; i < chipViews.size(); i++) {
            TextView chip = chipViews.get(i);
            boolean active = i == selected;
            chip.setTextColor(active ? color(i) : SUBTEXT);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(active ? SURFACE_ACTIVE : SURFACE);
            bg.setCornerRadius(dp(c, 9));
            if (active) bg.setStroke(dp(c, 1), color(i));
            chip.setBackground(bg);
        }
        boolean isLayer = layer() != null;
        for (TextView b : new TextView[]{splitBtn, trimBtn, deleteBtn}) {
            b.setEnabled(isLayer);
            b.setAlpha(isLayer ? 1f : 0.4f);
        }
        for (int i = 0; i < 5; i++) {
            int val = Math.round(pose[i]);
            axisValues[i].setText(axes[i] + "  " + val);
            axisValues[i].setTextColor(color(selected));
            axisSliders[i].setMax(range[i] * 2);
            axisSliders[i].setProgress(range[i] + val);
            axisSliders[i].setProgressTintList(ColorStateList.valueOf(color(selected)));
            axisSliders[i].setThumbTintList(ColorStateList.valueOf(color(selected)));
        }
        syncing = false;
        update();
    }

    void cycleView() {
        view = (view + 1) % 3;
        viewBtn.setText(views[view] + " ▾");
        guide.invalidate();
    }

    void update() {
        if (current() != null) {
            for (int i = 0; i < 5; i++) {
                axisValues[i].setText(axes[i] + "  " + Math.round(pose[i]));
            }
        }
        jumpBtn.setText(isJump() ? "Jump ✓" : "Jump");
        clockText.setText(String.format(Locale.US, "%.2fs%s", time / 1000f,
                current() != null && current().containsKey(time) ? " ◇" : ""));
        for (Bar b : laneBars) b.invalidate();
        guide.invalidate();
        get(state, "astraRefresh");
    }

    void showKeys() {
        if (current() == null) return;
        StringBuilder s = new StringBuilder();
        for (Map.Entry<Integer, Rig.Key> k : current().entrySet()) {
            s.append(seconds(k.getKey())).append(" s   ").append(k.getValue().jump ? "Jump" : "Key").append("\n");
        }
        if (s.length() == 0) s.append("No keyframes yet.\n");
        new AlertDialog.Builder(c)
                .setTitle(names.get(selected) + " keys")
                .setMessage(s + "Drag ends of any Camera or Null bar to trim. Use Split to cut at playhead.")
                .setPositiveButton("Done", null)
                .show();
    }

    LinearLayout column() {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    LinearLayout row(LinearLayout parent, int h) {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(r, new LinearLayout.LayoutParams(-1, dp(c, h)));
        return r;
    }

    TextView chipButton(LinearLayout parent, String text, int textColor, Runnable click) {
        TextView b = button(c, text);
        b.setTextColor(textColor);
        b.setTextSize(13);
        b.setSingleLine(true);
        b.setMinHeight(dp(c, 36));
        b.setPadding(dp(c, 6), 0, dp(c, 6), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
        lp.setMargins(dp(c, 2), dp(c, 2), dp(c, 2), dp(c, 2));
        b.setOnClickListener(v -> click.run());
        parent.addView(b, lp);
        return b;
    }

    static abstract class Listener implements SeekBar.OnSeekBarChangeListener {
        public void onStartTrackingTouch(SeekBar b) {}
        public void onStopTrackingTouch(SeekBar b) {}
    }

    final class Bar extends View {
        final int pos;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        int edge;
        float downX, downY;
        boolean moved;

        Bar(int index) {
            super(CameraPanel.this.c);
            pos = index;
            setContentDescription(names.get(index) + " timeline");
        }

        float px(int t) {
            return dp(c, 8) + (getWidth() - dp(c, 16)) * (t / (float) duration);
        }

        int instant(float x) {
            return Math.min(duration, Math.max(0,
                    Math.round((x - dp(c, 8)) * duration / Math.max(1, getWidth() - dp(c, 16)))));
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            Rig.Layer l = pos < rig.layers.size() ? rig.layers.get(pos) : null;
            float x = e.getX(), y = e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = x;
                    downY = y;
                    edge = 0;
                    moved = false;
                    if (l != null) {
                        float d1 = Math.abs(x - px(l.start));
                        float d2 = Math.abs(x - px(l.out(duration)));
                        if (Math.min(d1, d2) < dp(c, 14)) edge = d1 < d2 ? 1 : 2;
                    }
                    return true;
                case MotionEvent.ACTION_MOVE:
                case MotionEvent.ACTION_UP:
                    if (!moved && Math.abs(x - downX) > dp(c, 4) && Math.abs(x - downX) > Math.abs(y - downY)) {
                        moved = true;
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    if (!moved && e.getActionMasked() != MotionEvent.ACTION_UP) return true;
                    selected = pos;
                    int t = instant(x);
                    if (moved && l != null && edge != 0) {
                        int end = l.out(duration);
                        if (edge == 1) {
                            t = Math.min(t, end - Rig.MIN_DURATION_MS);
                            l.trim(Math.max(0, t), end, duration);
                        } else {
                            int b = Math.max(l.start + Rig.MIN_DURATION_MS, t);
                            l.trim(l.start, Math.min(duration, b), duration);
                            t = Math.min(duration, b) - 1;
                        }
                    } else if (!moved && current() != null) {
                        for (int k : current().keySet()) {
                            if (Math.abs(px(k) - x) <= dp(c, 10)) {
                                t = k;
                                break;
                            }
                        }
                    }
                    go(t);
                    if (e.getActionMasked() == MotionEvent.ACTION_UP) performClick();
                    return true;
                default:
                    return true;
            }
        }

        @Override public boolean performClick() {
            super.performClick();
            return true;
        }

        @Override protected void onDraw(Canvas out) {
            Rig.Layer l = pos < rig.layers.size() ? rig.layers.get(pos) : null;
            float a = px(l == null ? 0 : l.start);
            float b = px(l == null ? duration : l.out(duration));
            float y = getHeight() / 2f;
            int col = color(pos);
            float r = dp(c, 4);
            // Track rail
            p.setColor(0xff272c32);
            out.drawRect(px(0), y - dp(c, 1), px(duration), y + dp(c, 1), p);
            if (b > a) {
                p.setColor(col);
                p.setAlpha(selected == pos ? 90 : 40);
                out.drawRoundRect(a, dp(c, 5), b, getHeight() - dp(c, 5), r, r, p);
                p.setAlpha(255);
                if (l != null) {
                    float d = dp(c, selected == pos ? 2 : 1);
                    out.drawRect(a - d, dp(c, 5), a + d, getHeight() - dp(c, 5), p);
                    out.drawRect(b - d, dp(c, 5), b + d, getHeight() - dp(c, 5), p);
                }
            }
            p.setColor(col);
            p.setAlpha(255);
            for (Integer key : lanes.get(pos).keySet()) {
                if (key > duration || (l != null && !l.active(key))) continue;
                float kx = px(key);
                out.save();
                out.rotate(45, kx, y);
                out.drawRect(kx - r, y - r, kx + r, y + r, p);
                out.restore();
            }
            // Playhead line
            p.setColor(Color.WHITE);
            p.setStrokeWidth(dp(c, 1));
            out.drawLine(px(time), 0, px(time), getHeight(), p);
        }
    }

    final class Guide extends View {
        final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        float lastX, lastY;

        Guide(Context c) {
            super(c);
            setContentDescription("Drag to position the selected object in this view");
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                getParent().requestDisallowInterceptTouchEvent(true);
                lastX = e.getX();
                lastY = e.getY();
            }
            if (e.getAction() == MotionEvent.ACTION_MOVE) {
                int u = view == 1 ? 2 : 0, v = view == 2 ? 2 : 1;
                pose[u] = Math.max(-range[u], Math.min(range[u], pose[u] + (e.getX() - lastX) * 4000 / Math.max(1, getWidth())));
                pose[v] = Math.max(-range[v], Math.min(range[v], pose[v] + (e.getY() - lastY) * 3200 / Math.max(1, getHeight())));
                lastX = e.getX();
                lastY = e.getY();
                write(isJump());
                refresh();
            }
            return true;
        }

        @Override protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            canvas.drawColor(0xff101215);
            pen.setColor(0xff262b31);
            pen.setStrokeWidth(1.5f);
            for (int i = 1; i < 12; i++) canvas.drawLine(i * w / 12f, 0, i * w / 12f, h, pen);
            for (int i = 1; i < 6; i++) canvas.drawLine(0, i * h / 6f, w, i * h / 6f, pen);
            pen.setTextSize(dp(c, 11));
            pen.setColor(0xffb5bdc7);
            canvas.drawText(new String[]{"X / Y", "Z / Y", "X / Z"}[view], dp(c, 6), dp(c, 14), pen);

            int count = rig.layers.size();
            for (int i = lanes.size() - 1; i >= 0; i--) {
                if (i < count && !rig.layers.get(i).active(time) && i != selected) continue;
                boolean cam = i < count && rig.layers.get(i).camera;
                float[] p = lanes.get(i).pose(time);
                if (cam) {
                    float[] n;
                    synchronized (rig) { n = rig.parentAt(time).clone(); }
                    double rad = Math.toRadians(n[3]);
                    float px0 = p[0];
                    p[0] = (float) (px0 * Math.cos(rad) - p[1] * Math.sin(rad)) + n[0];
                    p[1] = (float) (px0 * Math.sin(rad) + p[1] * Math.cos(rad)) + n[1];
                    p[2] += n[2];
                }
                if (i < count) p[2] -= 1000;
                float gx = w * (.5f + p[view == 1 ? 2 : 0] / 4000f);
                float gy = h * (.5f + p[view == 2 ? 2 : 1] / 3200f);
                pen.setColor(color(i));
                float r = dp(c, 4);
                if (i >= count && view == 1) canvas.drawLine(gx, gy - h * .28f, gx, gy + h * .28f, pen);
                if (i >= count && view == 2) canvas.drawLine(gx - w * .19f, gy, gx + w * .19f, gy, pen);
                if (cam && view == 1) {
                    for (int dir : new int[]{-1, 1}) {
                        canvas.drawLine(gx, gy, gx + w * .25f, gy + dir * h * .28f, pen);
                    }
                }
                pen.setStyle(Paint.Style.FILL);
                canvas.drawCircle(gx, gy, r, pen);
                if (i == selected) {
                    pen.setStyle(Paint.Style.STROKE);
                    pen.setStrokeWidth(dp(c, 2));
                    canvas.drawCircle(gx, gy, r * 1.7f, pen);
                    pen.setStyle(Paint.Style.FILL);
                }
                canvas.drawText(names.get(i).split(" · ")[0], gx + r * 2, gy + ((i % 4) * 3 - 4) * r, pen);
            }
        }
    }
}
