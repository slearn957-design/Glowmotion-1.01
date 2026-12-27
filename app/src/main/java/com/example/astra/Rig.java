package com.example.astra;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.*;
import org.json.*;

/**
 * Per-project perspective rig for planes, in editor pixels. Z increases toward the scene.
 * Supports unlimited independent Camera and Null layers with trim, split/cut, duplicate and keyframes.
 * Overlap policy: topmost active Camera wins (clean cut); all active Nulls combine additively.
 */
public final class Rig {
    static final class Key {
        final float[] p;
        final boolean jump;
        Key(float[] position, boolean cut) {
            p = Arrays.copyOf(position, 5);
            jump = cut;
        }
    }

    static class Track extends TreeMap<Integer, Key> {
        float at(int ms, int axis) {
            if (isEmpty()) return 0;
            Map.Entry<Integer, Key> a = floorEntry(ms), b = ceilingEntry(ms);
            if (a == null) return b.getValue().p[axis];
            float start = a.getValue().p[axis];
            if (b == null || a.getKey().equals(b.getKey()) || b.getValue().jump) return start;
            return start + (b.getValue().p[axis] - start) * (ms - a.getKey()) / (b.getKey() - a.getKey());
        }

        float[] pose(int ms) {
            return new float[]{at(ms, 0), at(ms, 1), at(ms, 2), at(ms, 3), at(ms, 4)};
        }
    }

    final Track[] tracks = {new Track(), new Track(), new Track(), new Track()};

    // Half-open trim ranges retain original key times so extending a trimmed clip restores animation.
    static final int END = Integer.MAX_VALUE;
    static final int MIN_DURATION_MS = 100;

    static final class Layer {
        final boolean camera;
        final int number;
        final Track track;
        int start = 0, end = END, crop = 100;

        Layer(boolean camera, int number, Track track) {
            this.camera = camera;
            this.number = number;
            this.track = track;
        }

        String label() {
            return (camera ? "Camera" : "Null") + (number == 1 ? "" : " " + number);
        }

        String shortLabel() {
            return (camera ? "CAM " : "NULL ") + number;
        }

        boolean active(int t) {
            return start <= t && t < end;
        }

        int out(int duration) {
            return Math.min(end, duration);
        }

        boolean trim(int a, int b, int duration) {
            if (a < 0 || b > duration || b <= a) return false;
            start = a;
            end = b == duration ? END : b;
            return true;
        }

        Layer copy() {
            Layer l = new Layer(camera, number, new Track());
            l.start = start;
            l.end = end;
            l.crop = crop;
            l.track.putAll(track);
            return l;
        }
    }

    final List<Layer> layers = new ArrayList<>();
    int nextCam = 1, nextNull = 1;
    int selectedIndex = 0;
    boolean configured;

    Rig() {
        addLayer(true, 0);
        addLayer(false, 0);
    }

    synchronized Layer addLayer(boolean camera, int start) {
        int index = camera ? nextCam++ : nextNull++;
        Track t = index == 1 ? tracks[camera ? 0 : 1] : new Track();
        Layer l = new Layer(camera, index, t);
        l.start = Math.max(0, start);
        layers.add(l);
        selectedIndex = layers.size() - 1;
        return l;
    }

    synchronized int addLayerAt(boolean camera, int start, int duration) {
        int safeStart = Math.max(0, Math.min(Math.max(0, duration - MIN_DURATION_MS), start));
        addLayer(camera, safeStart);
        configured = true;
        return layers.size() - 1;
    }

    /**
     * Splits the layer at index cleanly at splitMs into two independent layers.
     * Preserves interpolated pose at the cut boundary so animation has zero jump.
     * Returns index of the newly created right segment, or -1 if playhead is not inside bounds.
     */
    synchronized int splitLayer(int index, int splitMs, int duration) {
        if (index < 0 || index >= layers.size()) return -1;
        Layer left = layers.get(index);
        int oldEnd = left.out(duration);
        if (splitMs <= left.start || splitMs >= oldEnd) return -1;

        boolean hadKeys = !left.track.isEmpty();
        float[] cutPose = left.track.pose(splitMs);
        Rig.Key exactAtCut = left.track.get(splitMs);
        boolean cutJump = exactAtCut != null && exactAtCut.jump;

        Track rightTrack = new Track();
        ArrayList<Integer> moveKeys = new ArrayList<>();
        for (Map.Entry<Integer, Key> entry : left.track.entrySet()) {
            if (entry.getKey() > splitMs) {
                rightTrack.put(entry.getKey(), entry.getValue());
                moveKeys.add(entry.getKey());
            }
        }
        for (Integer k : moveKeys) left.track.remove(k);

        if (hadKeys) {
            left.track.put(splitMs, new Key(cutPose, cutJump));
            rightTrack.put(splitMs, new Key(cutPose, cutJump));
        }

        int newNum = left.camera ? nextCam++ : nextNull++;
        Layer right = new Layer(left.camera, newNum, rightTrack);
        right.start = splitMs;
        right.end = left.end;
        right.crop = 100; // Camera/Null layers never carry crop edits going forward.

        left.end = splitMs;

        int insertAt = index + 1;
        layers.add(insertAt, right);
        selectedIndex = insertAt;
        configured = true;
        return insertAt;
    }

    synchronized int duplicateLayer(int index) {
        if (index < 0 || index >= layers.size()) return -1;
        Layer src = layers.get(index);
        int newNum = src.camera ? nextCam++ : nextNull++;
        Track copyTrack = new Track();
        for (Map.Entry<Integer, Key> e : src.track.entrySet()) {
            copyTrack.put(e.getKey(), new Key(e.getValue().p, e.getValue().jump));
        }
        Layer dup = new Layer(src.camera, newNum, copyTrack);
        dup.start = src.start;
        dup.end = src.end;
        dup.crop = 100;
        int insertAt = index + 1;
        layers.add(insertAt, dup);
        selectedIndex = insertAt;
        configured = true;
        return insertAt;
    }

    synchronized boolean deleteLayer(int index) {
        if (index < 0 || index >= layers.size()) return false;
        layers.remove(index);
        selectedIndex = Math.max(0, Math.min(layers.size() - 1, index));
        configured = true;
        return true;
    }

    synchronized void clearLayers() {
        layers.clear();
        tracks[0].clear();
        tracks[1].clear();
        nextCam = nextNull = 1;
        selectedIndex = 0;
    }

    synchronized List<Layer> snapshot() {
        ArrayList<Layer> result = new ArrayList<>();
        for (Layer l : layers) result.add(l.copy());
        return result;
    }

    synchronized void restore(List<Layer> original, int cameras, int nulls) {
        clearLayers();
        nextCam = cameras;
        nextNull = nulls;
        layers.addAll(original);
        for (Layer l : layers) if (l.number == 1) tracks[l.camera ? 0 : 1] = l.track;
        selectedIndex = Math.max(0, Math.min(layers.size() - 1, selectedIndex));
    }

    /** Topmost active Camera layer wins (clean hard cut with no blend/bleed). */
    synchronized Layer cameraAt(int time) {
        for (int i = layers.size() - 1; i >= 0; i--) {
            Layer l = layers.get(i);
            if (l.camera && l.active(time)) return l;
        }
        return null;
    }

    /** All active Null layers combine additively in stacking order. */
    private final float[] combined = new float[5];

    synchronized float[] parentAt(int t) {
        Arrays.fill(combined, 0f);
        for (int i = 0; i < layers.size(); i++) {
            Layer l = layers.get(i);
            if (l.camera || !l.active(t) || l.track.isEmpty()) continue;
            double a = Math.toRadians(combined[3]);
            float dx = l.track.at(t, 0), dy = l.track.at(t, 1);
            combined[0] += dx * Math.cos(a) - dy * Math.sin(a);
            combined[1] += dx * Math.sin(a) + dy * Math.cos(a);
            for (int k = 2; k < 5; k++) combined[k] += l.track.at(t, k);
        }
        return combined;
    }

    private final Track identity = new Track();
    final Map<String, Track> planes = new LinkedHashMap<>();

    synchronized Track plane(String key) {
        return planes.computeIfAbsent(key, k -> new Track());
    }

    private static SharedPreferences prefs;
    private static final Map<String, Rig> cache = new HashMap<>();

    static void init(Context c) {
        prefs = c.getSharedPreferences("astra.camera.v1", 0);
    }

    static String name(Object editor) {
        return String.valueOf(Studio.get(editor, "getProjectId"));
    }

    static synchronized Rig load(String id) {
        Rig r = cache.get(id);
        if (r != null) return r;
        r = new Rig();
        if (prefs != null && id != null) {
            try {
                r.read(new JSONArray(prefs.getString(id, "[]")));
            } catch (JSONException | IndexOutOfBoundsException corrupt) {
                r = new Rig();
            }
        }
        cache.put(id, r);
        return r;
    }

    synchronized void read(JSONArray all) throws JSONException {
        for (int i = 0; i < all.length(); i++) {
            JSONArray v = all.getJSONArray(i);
            if (v.opt(0) instanceof Boolean) {
                clearLayers();
                configured = true;
                for (int j = 1; j < v.length(); j++) {
                    JSONArray a = v.getJSONArray(j);
                    boolean camera = a.getBoolean(0);
                    int n = a.getInt(1);
                    Track tr = n == 1 ? tracks[camera ? 0 : 1] : new Track();
                    Layer l = new Layer(camera, n, tr);
                    l.start = a.getInt(2);
                    l.end = a.getInt(3);
                    l.crop = a.optInt(4, 100);
                    JSONArray keys = a.getJSONArray(5);
                    for (int k = 0; k < keys.length(); k++) readKey(keys.getJSONArray(k), tr, 0);
                    if (camera) nextCam = Math.max(nextCam, n + 1);
                    else nextNull = Math.max(nextNull, n + 1);
                    layers.add(l);
                }
            } else {
                Track tr = v.get(0) instanceof String ? plane(v.getString(0)) : tracks[v.getInt(0)];
                readKey(v, tr, 1);
                if (tr == tracks[0] || tr == tracks[1]) configured = true;
            }
        }
    }

    static void readKey(JSONArray v, Track track, int offset) throws JSONException {
        float[] p = new float[5];
        for (int j = 0; j < 5; j++) p[j] = (float) v.optDouble(j + offset + 2, 0);
        track.put(v.getInt(offset), new Key(p, v.getBoolean(offset + 1)));
    }

    static void storeKeys(JSONArray all, Object id, Track tr) {
        for (Map.Entry<Integer, Key> k : tr.entrySet()) {
            JSONArray v = new JSONArray();
            if (id != null) v.put(id);
            v.put(k.getKey()).put(k.getValue().jump);
            for (float f : k.getValue().p) v.put(Float.valueOf(f));
            all.put(v);
        }
    }

    synchronized JSONArray encode() {
        JSONArray all = new JSONArray();
        if (configured) {
            JSONArray block = new JSONArray().put(true);
            for (Layer l : layers) {
                JSONArray keys = new JSONArray();
                storeKeys(keys, null, l.track);
                block.put(new JSONArray().put(l.camera).put(l.number).put(l.start).put(l.end).put(l.crop).put(keys));
            }
            all.put(block);
        }
        for (int i = configured ? 2 : 0; i < 4; i++) storeKeys(all, i, tracks[i]);
        for (Map.Entry<String, Track> e : planes.entrySet()) storeKeys(all, e.getKey(), e.getValue());
        return all;
    }

    synchronized void save(String id) {
        if (prefs != null) prefs.edit().putString(id, encode().toString()).apply();
    }

    static int ms(float seconds) {
        return Math.max(0, Math.round(seconds * 1000));
    }

    public static boolean hasPlane(String id, String clipId) {
        if (id == null || clipId == null) return false;
        Rig rig = load(id);
        synchronized (rig) {
            Track track = rig.planes.get(clipId);
            return track != null && !track.isEmpty();
        }
    }

    public static float project(String id, float time, String type, int axis, float base) {
        return project(id, time, type, axis, base, true);
    }

    public static float project(String id, float time, String type, int axis, float base, boolean cameraEnabled) {
        if (id == null) return base;
        Rig r = load(id);
        synchronized (r) {
            int t = ms(time);
            Track plane = r.planes.get(type);
            if (!cameraEnabled) {
                if (axis == 2 && plane != null) {
                    double depth = Math.max(1, 1000 + plane.at(t, 2));
                    return (float) Math.min(10, Math.max(.1, 1000 / depth));
                }
                return axis == 2 ? 1f : 0f;
            }
            if (plane == null) plane = r.tracks[2];
            Layer shot = r.cameraAt(t);
            Track cam = shot == null ? r.identity : shot.track;
            // Manual pan, zoom and roll belong to the first camera.
            if (shot == null || shot.number != 1) base = axis == 2 ? 1 : 0;
            if (shot != null && axis == 2) base *= shot.crop * .01f;
            float[] parent = r.parentAt(t);
            float roll = parent[3];
            if (axis == 3) return base - roll - cam.at(t, 3) + plane.at(t, 3);
            double a = Math.toRadians(roll), yaw = Math.toRadians(cam.at(t, 4) + parent[4]);
            double x = plane.at(t, 0) - parent[0] - cam.at(t, 0) * Math.cos(a) + cam.at(t, 1) * Math.sin(a);
            double y = plane.at(t, 1) - parent[1] - cam.at(t, 0) * Math.sin(a) - cam.at(t, 1) * Math.cos(a);
            double z = 1000 + plane.at(t, 2) - cam.at(t, 2) - parent[2];
            double depth = z * Math.cos(yaw) + x * Math.sin(yaw);
            if (depth <= 1) return axis == 0 ? 1000000f : axis == 2 ? .1f : 0;
            if (axis == 2) return (float) Math.min(10, Math.max(.1, base * 1000 / depth));
            return base + (float) (axis == 0 ? x * Math.cos(yaw) - z * Math.sin(yaw) : y);
        }
    }
}
