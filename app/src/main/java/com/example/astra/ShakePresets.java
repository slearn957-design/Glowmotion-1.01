package com.example.astra;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import kotlin.Pair;

/** Timeline-time motion, independent of draw count, selection, player and export FPS. */
public final class ShakePresets {
    private ShakePresets() {}

    // The first string is also the persisted TimelineClip.effectName. Keep it stable.
    // "Shake" and names containing "Blur" have special legacy editor semantics.
    enum Style {
        VERTICAL_GLOW("Vertical Glow", "Up down light glow"),
        ZOOM_BOUNCE("Zoom Bounce", "Fast punch rebound"),
        GLITCH_RIPPLE("Glitch Ripple", "Horizontal ripple"),
        RADIAL_FLASH("Radial Flash", "White flash radial zoom blur"),
        DIAGONAL("Diagonal", "Diagonal slow zoom"),
        SIDE_SWEEP("Side Sweep", "Fast left right motion blur"),
        GLOW_WAVE("Glow Wave", "Wave distortion heavy glow"),
        GHOST_ZOOM("Ghost Zoom", "Double image echo"),
        VERTICAL_ROLL("Vertical Roll", "Vertical rotation"),
        RAPID_GLITCH("Rapid Glitch", "Vibration vertical glitch"),
        LENS("Lens Shake", "Lens blur + shake"),
        SMALL("Small Shake", "Subtle handheld"),
        GLITCH("Glitch Shake", "Glitch + shake"),
        TWITCH("Twitch Shake", "Short twitch"),
        UP("Impact Up", "Vertical shake echo"),
        LEFT("Impact Left", "Left shake echo"),
        RIGHT("Impact Right", "Right shake echo");

        final String name, keywords;
        Style(String name, String keywords) { this.name = name; this.keywords = keywords; }
        boolean impact() { return this == UP || this == LEFT || this == RIGHT; }
    }

    private static final Map<String,Style> styles = new HashMap<>();
    private static final List<Pair<String,String>> choices = new ArrayList<>();
    static {
        for (Style style : Style.values()) {
            styles.put(style.name, style);
            choices.add(new Pair<>(style.name, "Shake " + (style.ordinal()+1) + " " + style.keywords));
        }
    }

    public static List<Pair<String,String>> catalog(List<Pair<String,String>> original) {
        List<Pair<String,String>> all = new ArrayList<>(original.size()+choices.size());
        all.addAll(choices);
        all.addAll(original);
        return all;
    }

    public static boolean known(String name) { return styles.containsKey(name); }

    public static String badge(String name) {
        Style style = styles.get(name);
        if (style == null) return "Ef";
        int number = style.ordinal()+1;
        return number < 10 ? "0"+number : Integer.toString(number);
    }

    /** A selected effect in the UI is never an implicit effect on some other clip. */
    public static String legacyOnly(String name) { return known(name) ? "None" : name; }

    /** Normalize the editor duration for every shake row. The timeline and bottom
     * controls use the same half-second to five-second inclusive range. */
    public static float clampDuration(float seconds) {
        if (!Float.isFinite(seconds)) return 1f;
        return Math.max(0.5f, Math.min(5f, seconds));
    }

    public static float newDuration(String name, float original) {
        Style s = styles.get(name);
        if (s != null && s.impact()) return 1f;
        return clampDuration(original);
    }

    public static float startForDuration(float playhead, float clipStart, float clipEnd,
                                         float requestedDuration) {
        float start = Math.max(clipStart, Math.min(playhead, clipEnd));
        float duration = clampDuration(requestedDuration);
        if (clipEnd <= clipStart) return clipStart;
        return Math.min(start, Math.max(clipStart, clipEnd - duration));
    }

    public static float endForDuration(float start, float clipStart, float clipEnd,
                                       float requestedDuration) {
        float safeStart = Math.max(clipStart, Math.min(start, clipEnd));
        return Math.min(clipEnd, safeStart + clampDuration(requestedDuration));
    }

    // Implemented by both TimelineClip and LayerExportSpec in the editor.
    public interface Item extends FilterLayers.Grade {
        String getEffectName();
        float getEffectIntensity();
    }

    public interface Editor extends FilterLayers.Editor {
        List<Item> getEffectClips();
    }

    static boolean supported(String name){
        if(known(name))return true;
        if(name==null)return false;
        switch(name){
            case "Shake":case "Blur":case "Cold Blue":case "RGB Glitch":
            case "Edge Flash":case "Glow":case "Vignette":case "Retro CRT":
            case "Film Grain":case "Zoom Blur":case "Invert":case "Mirror":return true;
            default:return false;
        }
    }
    /** All timed effects, with their original IDs and explicit targets. */
    public static List<?> exportRows(Editor editor) {
        List<FilterLayers.Clip> adjustments = editor.getAdjustmentClips();
        List<Item> fx = editor.getEffectClips();
        if (fx == null || fx.isEmpty()) return adjustments;
        List<Object> out = new ArrayList<>(adjustments);
        for (Item item : fx) {
            if ("effect".equals(item.getTrackType()) && supported(item.getEffectName())) out.add(item);
        }
        return out;
    }

    private static String id(Item item) {
        return item instanceof FilterLayers.Clip ? ((FilterLayers.Clip)item).getId()
                                                : ((FilterStack.Source)item).getClipId();
    }

    private static boolean hidden(Item item) {
        return item instanceof FilterLayers.Clip ? ((FilterLayers.Clip)item).isHidden()
                                                : ((FilterStack.Source)item).getHidden();
    }

    private static int position(List<String> order, String id, String kind) {
        int i = order.indexOf("clip:"+id);
        if (i < 0) i = order.indexOf("track:"+kind);
        if (i < 0) i = order.indexOf("legacy:"+kind);
        return i;
    }

    public static Frame preview(Shots.State state, String clipId) {
        if (!(state instanceof Editor) || clipId == null) return null;
        Object clip = state.astraVisual("clip:"+clipId);
        if (!(clip instanceof Item)) return null;
        Item owner = (Item)clip;
        Editor editor = (Editor)state;
        List<Item> fx = ShakeEdits.preview(editor,editor.getEffectClips());
        if (fx == null || fx.isEmpty()) {
            if (!supported(owner.getEffectName())) return null;
            return collect(owner, fx, null, editor.getHiddenTracks(), state.getCurrentTimeSecs());
        }
        return collect(owner, fx, editor.getOrderedLayerTokens(), editor.getHiddenTracks(),
                       state.getCurrentTimeSecs());
    }

    static Frame collect(Item owner, List<?> rows, List<String> order, Set<String> hiddenTracks, float time) {
        String kind = owner.getTrackType();
        if (!("main".equals(kind) || "overlay".equals(kind)) || hidden(owner)
                || !Shots.active(time,owner.getStartSecs(),owner.getDurationSecs())
                || hiddenTracks != null && hiddenTracks.contains(kind)) return null;
        Frame frame = sample(null, owner, time);
        if (rows == null || rows.isEmpty() || hiddenTracks != null && hiddenTracks.contains("effect"))
            return frame;
        if (order == null) order = Collections.emptyList();
        String ownerId = id(owner);
        int media = position(order, ownerId, kind);
        for (Object row : rows) {
            if (!(row instanceof Item)) continue;
            Item fx = (Item)row;
            if (!"effect".equals(fx.getTrackType()) || !supported(fx.getEffectName()) || hidden(fx)) continue;
            List<String> targets = fx.getTargetLayerIds();
            if (targets != null && !targets.isEmpty()) {
                if (!targets.contains(ownerId) && !targets.contains(kind)
                        && !targets.contains("clip:"+ownerId)) continue;
            } else if (media >= 0 && position(order, id(fx), "effect") >= media) continue;
            frame = sample(frame, fx, time);
        }
        return frame;
    }

    /** Motion units are fractions of the local media rectangle, before camera projection.
     * Effects sum in a single sampling pass so stacking them never multiplies draw calls. */
    public static final class Frame {
        float x, y, zoom, roll;
        float smearX, smearY, lens, radial, echo, glow, flash;
        float wave, phase, tearX, tearY, tearPhase;
        float cold, rgb, edge, vignette, crt, grain, invert, mirror;
        int seed;
    }

    static float clamp(float x, float low, float high) { return Math.max(low, Math.min(x, high)); }
    private static float sin(float cycles) { return (float)Math.sin(2*Math.PI*cycles); }
    private static float decay(float t, float rate) { return (float)Math.exp(-rate*t); }
    private static float pulse(float t, float center, float width) {
        float q = (t-center)/width;
        return decay(q*q, 1f);
    }
    private static float cycle(float t, float period) {
        return (float)(t - Math.floor(t/period)*period);
    }

    private static Frame sample(Frame frame, Item item, float time) {
        Style style = styles.get(item.getEffectName());
        if (!supported(item.getEffectName()) || !Shots.active(time, item.getStartSecs(), item.getDurationSecs())) return frame;
        float t = time - item.getStartSecs();
        float strength = Math.min(1f,item.getEffectIntensity()/100f);
        if (!(strength > 0) || !Float.isFinite(t)) return frame;
        if(style!=null && style.impact() && t>=1){
            // Old clip-owned impacts have a single kick. A timed strip can
            // repeat the kick over its explicitly chosen duration.
            if(!"effect".equals(item.getTrackType())||item.getTargetLayerIds().isEmpty())return frame;
            t=cycle(t,1);
        }
        if (frame == null) frame = new Frame();
        if(style!=null)apply(frame,style,t,strength);
        else {
            switch(item.getEffectName()){
                case "Shake":frame.x+=.042f*strength*sin(8*t+.15f);frame.y+=.028f*strength*sin(11*t+.28f);break;
                case "Blur":frame.lens+=.036f*strength;break;
                case "Cold Blue":frame.cold+=strength;break;
                case "RGB Glitch":frame.rgb+=strength;break;
                case "Edge Flash":frame.edge+=strength;break;
                case "Glow":frame.glow+=strength;break;
                case "Vignette":frame.vignette+=strength;break;
                case "Retro CRT":frame.crt+=strength;break;
                case "Film Grain":frame.grain+=strength;frame.seed=(int)Math.floor(24*t+.001);break;
                case "Zoom Blur":frame.radial+=.24f*strength;break;
                case "Invert":frame.invert+=strength;break;
                case "Mirror":frame.mirror+=strength;break;
            }
        }
        return frame;
    }

    static void apply(Frame f, Style style, float t, float a) {
        float beat = cycle(t, .8f);
        float kick = decay(beat, 7f);
        float wave = sin(7.5f*t);
        switch (style) {
            case VERTICAL_GLOW:
                f.y += a*(.020f + .046f*kick)*sin(6.25f*t+.18f);
                f.smearY += a*.023f*kick;
                f.glow += a*(.15f + .45f*kick);
                break;
            case ZOOM_BOUNCE:
                f.zoom += a*.31f*decay(beat, 5f)*(.55f+.45f*sin(3.7f*beat+.22f));
                f.y += a*.066f*decay(beat, 6f)*sin(4.8f*beat+.15f);
                f.roll += a*2.1f*kick*sin(5f*beat);
                break;
            case GLITCH_RIPPLE:
                f.x += a*.048f*sin(8.75f*t+.2f);
                f.wave += a*.036f;
                f.phase += t*4.5f;
                f.tearX += a*.075f*kick;
                f.tearPhase += (float)Math.floor(t*18+.001f);
                break;
            case RADIAL_FLASH:
                // One short exposure lift per pulse, never a full-frame strobe.
                f.zoom += a*.21f*kick;
                f.radial += a*.22f*decay(beat, 9f);
                f.flash += a*.48f*decay(beat, 15f);
                f.y += a*.038f*kick*sin(6*beat+.25f);
                break;
            case DIAGONAL:
                float diagonal = .034f*a*sin(5f*t+.14f);
                f.x += diagonal;
                f.y -= diagonal;
                f.zoom += a*.105f*(.5f+.5f*sin(.3125f*t-.25f));
                break;
            case SIDE_SWEEP:
                f.x += a*.064f*wave;
                f.smearX += a*.048f*Math.abs(sin(7.5f*t+.25f));
                break;
            case GLOW_WAVE:
                f.y += a*.037f*sin(3.75f*t+.1f);
                f.wave += a*.043f;
                f.phase += t*2.5f;
                f.glow += a*(.65f+.33f*sin(2.5f*t+.15f));
                break;
            case GHOST_ZOOM:
                f.x += a*.029f*sin(5*t+.25f);
                f.zoom += a*.12f*kick;
                f.echo += a*(.16f+.36f*decay(beat, 3f));
                break;
            case VERTICAL_ROLL:
                f.y += a*.055f*sin(5*t);
                f.roll += a*5.8f*sin(5*t+.25f);
                break;
            case RAPID_GLITCH:
                f.x += a*.016f*sin(11.25f*t+.06f);
                f.y += a*.035f*sin(9.9f*t);
                f.tearY += a*.066f*(.45f+.55f*kick);
                f.tearPhase += (float)Math.floor(t*21+.001f);
                break;
            case LENS:
                f.x += a*.028f*sin(4.8f*t+.13f);
                f.y += a*.032f*sin(6.1f*t);
                f.lens += a*.024f*(.12f+.88f*decay(beat, 5f));
                break;
            case SMALL:
                f.x += a*(.006f*sin(4.5f*t)+.003f*sin(8.7f*t+.14f));
                f.y += a*.008f*sin(5.3f*t+.27f);
                f.roll += a*.34f*sin(3.2f*t);
                break;
            case GLITCH:
                float burst = pulse(beat, .07f, .08f) + .72f*pulse(beat, .34f, .045f);
                f.x += a*.058f*burst*sin(9.6f*t+.22f);
                f.y += a*.019f*burst*sin(7.1f*t);
                f.tearX += a*.105f*burst;
                f.tearPhase += (float)Math.floor(t*24+.001f);
                break;
            case TWITCH:
                float jerk = pulse(beat, .048f, .041f) - .65f*pulse(beat, .14f, .032f)
                           + .55f*pulse(beat, .47f, .040f);
                f.x += a*.065f*jerk;
                f.y -= a*.035f*jerk;
                f.roll += a*4.1f*jerk;
                break;
            case UP:
            case LEFT:
            case RIGHT:
                // A fast kick, smaller opposing rebounds and a longer fading echo.
                float tail = clamp((1f-t)*5f, 0, 1);
                float hit = a * tail * (.45f*decay(t, 11f) + .045f*decay(t, 4f)*sin(4.4f*t+.12f));
                float streak = a*.215f*decay(t, 14f)*tail;
                if (style == Style.UP) {
                    f.y -= hit;
                    f.smearY += streak;
                } else {
                    f.x += style == Style.LEFT ? -hit : hit;
                    f.smearX += streak;
                }
                f.echo += .58f*a*tail*decay(t, 2.8f);
                break;
        }
    }
}
