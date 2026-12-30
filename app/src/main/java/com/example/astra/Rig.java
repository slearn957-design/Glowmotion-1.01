package com.example.astra;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.*;
import org.json.*;

/**
 * Per-project perspective rig for planes, in editor pixels. Z increases toward the scene.
 * Supports unlimited independent Camera and Null layers with trim, split/cut, duplicate and keyframes.
 * Half-open camera shots and exclusive per-object parenting. All times are project times.
 */
public final class Rig {
    // Older projects supply six components. Missing orbit and pivot values are zero.
    // Lens stored in stops. Old projects default to zero stops (1x).
    static final int LENS=11, AXES=12;
    static final class Key {
        final float[] p;
        final boolean jump;
        Key(float[] position, boolean cut) {
            p = Arrays.copyOf(position, AXES);
            jump = cut;
        }
    }

    static class Track extends TreeMap<Integer, Key> {
        /** Restore a single edit instant, including the absence of a key. */
        Runnable restorePoint(Rig owner,int ms) {
            final Key previous;
            synchronized(owner){previous=get(ms);}
            return ()->{
                synchronized(owner){
                    if(previous==null)remove(ms);
                    else put(ms,previous);
                }
            };
        }
        float at(int ms, int axis) {
            if (isEmpty()) return 0;
            Map.Entry<Integer, Key> a = floorEntry(ms), b = ceilingEntry(ms);
            if (a == null) return b.getValue().p[axis];
            float start = a.getValue().p[axis];
            if (b == null || a.getKey().equals(b.getKey()) || b.getValue().jump) return start;
            return start + (b.getValue().p[axis] - start) * (ms - a.getKey()) / (b.getKey() - a.getKey());
        }

        float[] pose(int ms) {
            float[] value=new float[AXES];
            if(isEmpty())return value;
            Map.Entry<Integer,Key> a=floorEntry(ms),b=ceilingEntry(ms);
            if(a==null)return b.getValue().p.clone();
            float[] start=a.getValue().p;
            if(b==null || b.getValue().jump || a.getKey().equals(b.getKey()))return start.clone();
            float fraction=(ms-a.getKey())/(float)(b.getKey()-a.getKey());
            for(int i=0;i<AXES;i++)value[i]=start[i]+(b.getValue().p[i]-start[i])*fraction;
            return value;
        }
    }

    final Track[] tracks = {new Track(), new Track(), new Track(), new Track()};

    // Half-open trim ranges retain original key times so extending a trimmed clip restores animation.
    static final int END = Integer.MAX_VALUE;
    private static final String CAMERA_MEMBER = "astra.camera:";
    static final int MIN_DURATION_MS = 100;

    static final class Layer {
        final boolean camera;
        final int number;
        final Track track;
        int start = 0, end = END, crop = 100;
        final Set<String> members = new LinkedHashSet<>();

        Layer(boolean camera, int number, Track track) {
            this.camera = camera;
            this.number = number;
            this.track = track;
        }

        String label() {
            return (camera ? "Camera" : "Null") + (number == 1 ? "" : " " + number);
        }

        String cameraMember() {
            return CAMERA_MEMBER + number;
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
            l.members.addAll(members);
            return l;
        }
    }

    final List<Layer> layers = new ArrayList<>();
    int nextCam = 1, nextNull = 1;
    int selectedIndex = 0;
    boolean configured;
    ScenePose editView;
    boolean orthographicEditView;

    Rig() {}

    synchronized Layer addLayer(boolean camera,int start) {
        int idx=addLayerAt(camera,start,END);
        return idx<0?null:layers.get(idx);
    }

    synchronized int addLayerAt(boolean camera, int start, int duration) {
        if(start<0 || duration-start<MIN_DURATION_MS) return -1;
        int stop=duration;
        if(camera) for(Layer other:layers) if(other.camera) {
            if(other.active(start)) return -1;
            if(other.start>start) stop=Math.min(stop,other.start);
        }
        if(stop-start<MIN_DURATION_MS) return -1;
        int index = camera ? nextCam++ : nextNull++;
        Track t = index == 1 ? tracks[camera ? 0 : 1] : new Track();
        Layer l = new Layer(camera,index,t);
        l.start=start; l.end=stop;
        layers.add(l);
        configured=true;
        return selectedIndex=layers.size()-1;
    }

    synchronized boolean fits(Layer l,int a,int b) {
        if(a<0 || b-a<MIN_DURATION_MS)return false;
        for(Layer other:layers) {
            if(other==l || other.end<=a || b<=other.start)continue;
            if((l.camera && other.camera) || !Collections.disjoint(l.members,other.members))return false;
        }
        return true;
    }

    synchronized boolean trim(Layer l,int a,int b,int duration) {
        if(!layers.contains(l)||b>duration||!fits(l,a,b))return false;
        l.start=a; l.end=b; return true;
    }

    synchronized Layer owner(Layer except,String clip) {
        for(Layer l:layers) if(!l.camera && l!=except && l.start<except.end &&
             except.start<l.end && l.members.contains(clip))return l;
        return null;
    }

    synchronized boolean assign(Layer layer,String id,boolean enabled) {
        if(layer.camera||!layers.contains(layer))return false;
        if(!enabled)return layer.members.remove(id);
        if(owner(layer,id)!=null)return false;
        layer.members.add(id); return true;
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
        if (splitMs-left.start < MIN_DURATION_MS || oldEnd-splitMs < MIN_DURATION_MS) return -1;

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
        right.members.addAll(left.members);
        right.start = splitMs;
        right.end = left.end;
        right.crop = 100; // Camera/Null layers never carry crop edits going forward.

        left.end = splitMs;

        int insertAt = index + 1;
        layers.add(insertAt, right);
        if (left.camera) copyCameraParents(left, right);
        selectedIndex = insertAt;
        configured = true;
        return insertAt;
    }

    synchronized int duplicateLayer(int index,int duration) {
        if(index<0 || index>=layers.size())return -1;
        Layer src=layers.get(index);
        int a=src.out(duration), len=a-src.start;
        if(len<MIN_DURATION_MS || (long)a+len>=END)return -1;
        int b=a+len;
        for(Layer l:layers) if(l.start>a && (l.camera && src.camera ||
           !Collections.disjoint(l.members,src.members))) b=Math.min(b,l.start);
        if(!fits(src,a,b))return -1;
        Layer dup=new Layer(src.camera,src.camera?nextCam++:nextNull++,new Track());
        dup.start=a; dup.end=b;
        dup.members.addAll(src.members);
        for(Map.Entry<Integer,Key> e:src.track.entrySet()) {
            long shifted=(long)e.getKey()+len;
            if(shifted<END)dup.track.put((int)shifted,new Key(e.getValue().p,e.getValue().jump));
        }
        // A legacy open-ended source follows project duration. Freeze it
        // before the copy extends that duration, only after fits succeeds.
        src.end=a;
        layers.add(index+1,dup);
        if (src.camera) copyCameraParents(src, dup);
        configured=true;
        return selectedIndex=index+1;
    }

    private void copyCameraParents(Layer source, Layer target) {
        for (Layer parent : layers) {
            if (!parent.camera && parent.start < target.end && target.start < parent.end
                    && parent.members.contains(source.cameraMember())) {
                parent.members.add(target.cameraMember());
            }
        }
    }

    public static float duration(CameraKeys.Editor editor,float base) {
        if(!editor.getHasNullLayer())return base;
        Rig rig=load(name(editor));
        synchronized(rig) {
            for(Layer l:rig.layers)if(l.end!=END)base=Math.max(base,l.end/1000f);
        }
        return base;
    }

    synchronized boolean deleteLayer(int index) {
        if (index < 0 || index >= layers.size()) return false;
        Layer removed = layers.remove(index);
        if (layers.isEmpty()) editView(null,0,false);
        if (removed.camera) {
            for (Layer layer : layers) layer.members.remove(removed.cameraMember());
        }
        selectedIndex = Math.max(0, Math.min(layers.size() - 1, index));
        configured = true;
        return true;
    }

    synchronized void clearLayers() {
        layers.clear();
        editView(null,0,false);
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

    /** A cut belongs to the incoming shot. */
    synchronized Layer cameraAt(int time) {
        for (int i = layers.size() - 1; i >= 0; i--) {
            Layer l = layers.get(i);
            if (l.camera && l.active(time)) return l;
        }
        return null;
    }

    synchronized Track parentAt(int t,String id) {
        for(Layer l:layers)if(!l.camera && l.active(t) && l.members.contains(id))return l.track;
        return identity;
    }

    private final Track identity = new Track();
    final Map<String, Track> planes = new LinkedHashMap<>();

    synchronized Runnable restorePlanePoint(String id,int ms) {
        Track original=planes.get(id);
        if(original!=null)return original.restorePoint(this,ms);
        // A cancelled first drag must not create a plane or alter depth ties.
        return ()->{
            synchronized(this) {
                Track added=planes.get(id);
                if(added==null)return;
                added.remove(ms);
                if(added.isEmpty())planes.remove(id);
            }
        };
    }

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
        boolean hasLayerBlock=false;
        for (int i = 0; i < all.length(); i++) {
            JSONArray v = all.getJSONArray(i);
            if (v.opt(0) instanceof Boolean) {
                hasLayerBlock=true;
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
                    JSONArray ids=a.optJSONArray(6);
                    if(ids!=null && !camera) for(int m=0;m<ids.length();m++)
                        if(owner(l,ids.getString(m))==null)l.members.add(ids.getString(m));
                    if(camera && !fits(l,l.start,l.end))continue;
                    JSONArray keys = a.getJSONArray(5);
                    for (int k = 0; k < keys.length(); k++) readKey(keys.getJSONArray(k), tr, 0);
                    if (camera) nextCam = Math.max(nextCam, n + 1);
                    else nextNull = Math.max(nextNull, n + 1);
                    layers.add(l);
                }
            } else {
                Track tr = v.get(0) instanceof String ? plane(v.getString(0)) : tracks[v.getInt(0)];
                readKey(v, tr, 1);
            }
        }
        // The original flat JSON used indices 0 and 1 for Camera and Null.
        // Marking it configured without restoring the layers hides its keys
        // and drops them on the next save. Never add empty companion rows.
        if(!hasLayerBlock && layers.isEmpty()) {
            if(!tracks[0].isEmpty())addLayer(true,0);
            if(!tracks[1].isEmpty())addLayer(false,0);
        }
    }

    static void readKey(JSONArray v, Track track, int offset) throws JSONException {
        float[] p = new float[AXES];
        for (int j = 0; j < p.length; j++) p[j] = (float) v.optDouble(j + offset + 2, 0);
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
                block.put(new JSONArray().put(l.camera).put(l.number).put(l.start).put(l.end).put(l.crop).put(keys).put(new JSONArray(l.members)));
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
        return project(id, time, type, axis, base, cameraEnabled, false, false);
    }

    public static float projectEdit(String id, float time, String type, int axis, float base, boolean cameraEnabled) {
        return project(id, time, type, axis, base, cameraEnabled, true, false);
    }

    public static float projectPreview(String id, float time, String type, int axis, float base, boolean cameraEnabled) {
        return project(id, time, type, axis, base, cameraEnabled, true, true);
    }

    public static float projectLayer(String id,float time,String type,int axis,float base,boolean enabled) {
        return project(id,time,type,axis,base,enabled,false,true);
    }

    PlaneProjection surface(int t,String type,boolean enabled,boolean editing) {
        ScenePose view=editing ? editView : null;
        ScenePose camera=view!=null ? view : enabled ? cameraPose(t,cameraAt(t)) : ScenePose.from(KeySync.DEFAULT_CAMERA);
        Track track=planes.get(type);
        ScenePose object=ScenePose.from((track==null?tracks[2]:track).pose(t));
        Track parent=parentAt(t,type);
        if((enabled || view!=null) && !parent.isEmpty()) object=ScenePose.from(parent.pose(t)).child(object);
        Layer shot=enabled && view==null?cameraAt(t):null;
        double stops=shot==null?0:shot.track.at(t,LENS);
        return new PlaneProjection(object,camera,Math.pow(2,Math.max(-4,Math.min(4,stops))));
    }

    private static float project(String id, float time, String type, int axis, float base,
                                 boolean cameraEnabled, boolean editing, boolean paint) {
        if (id == null) return base;
        Rig r = load(id);
        synchronized (r) {
            int t = ms(time);
            Track plane = r.planes.get(type);
            ScenePose viewpoint = editing ? r.editView : null;
            if (!cameraEnabled && viewpoint == null) {
                if(paint && plane!=null && PlaneRender.needed(r.surface(t,type,false,false),false))
                    return axis==2?1:0;
                if (plane != null && axis >= 0 && axis <= 2) {
                    double depth = Math.max(1, 1000 + 200*plane.at(t, 2));
                    float scale = (float) Math.min(10, Math.max(.1, 1000 / depth));
                    // The native preview and compositor both calculate (offset + pan) * zoom.
                    // Supplying screen-space pan here used to divide X and Y by depth twice.
                    return axis == 2 ? scale : plane.at(t,axis);
                }
                return axis == 2 ? 1f : 0f;
            }
            if (plane == null) plane = r.tracks[2];
            Layer shot = r.cameraAt(t);
            // Manual pan, zoom and roll belong to the first camera.
            if (viewpoint != null || (!r.layers.isEmpty() && (shot == null || shot.number != 1))) {
                base = axis == 2 ? 1 : 0;
            }
            if (viewpoint == null && shot != null && axis == 2) base *= shot.crop * .01f;
            PlaneProjection projection = r.surface(t,type,cameraEnabled,editing);
            // The canvas matrix includes the complete rig. Keep local keyframes
            // and manual camera offsets, avoiding a second pan, zoom or roll.
            if(paint && PlaneRender.needed(projection,viewpoint!=null && r.orthographicEditView))return base;
            if (axis == 3) return base + projection.roll();
            ScenePose.Point center = projection.center;
            if (viewpoint != null && r.orthographicEditView) {
                if (axis == 2) return 1;
                return (float) (axis == 0 ? center.x : center.y);
            }
            if (center.z < ScenePose.NEAR) return axis == 0 ? 1000000f : axis == 2 ? .1f : 0;
            if (axis == 2) return (float) Math.min(10, Math.max(.1, base * projection.focal / center.z));
            return base + (float) (axis == 0 ? center.x : center.y);
        }
    }

    synchronized void editView(Float pitch, float yaw, boolean orthographic) {
        orthographicEditView = orthographic;
        if (pitch == null) {
            editView = null;
            return;
        }
        ScenePose orbit = ScenePose.from(new float[]{0, 0, 0, pitch, yaw, 0});
        editView = orbit.child(ScenePose.from(KeySync.DEFAULT_CAMERA));
    }

    ScenePose cameraPose(int time, Layer camera) {
        ScenePose p = ScenePose.camera(camera == null ? KeySync.DEFAULT_CAMERA : KeySync.pose(camera, time));
        if (camera == null) return p;
        Track parent = parentAt(time, camera.cameraMember());
        return parent.isEmpty() ? p : ScenePose.from(parent.pose(time)).child(p);
    }
}
