package com.example.astra;

import java.util.*;

/** Project-time key operations shared by Move and the canvas diamond. */
public final class KeySync {
    private KeySync() {}
    static final float[] DEFAULT_CAMERA = {0, 0, -5, 0, 0, 0, 0, 0, 0, 0, 0, 0};

    // Rounding a single frame to ms and adding it repeatedly drifts by
    // 40 ms/s at 120 fps. Round the destination, never a frame duration.
    // Keep exact off-grid seeks reversible and recover the project grid
    // when a user closes and reopens Move between two steps.
    static final class FrameSteps {
        private int last=-1, rate, origin;
        private long number;
        int next(int ms,int start,int fps,int direction) {
            if(fps<=0 || fps>120)fps=60;
            if(ms!=last || fps!=rate) {
                rate=fps;
                origin=0;
                number=Math.round((long)ms*rate/1000d);
                if(position()!=ms) {
                    origin=start;
                    number=Math.round((ms-(long)start)*rate/1000d);
                    if(position()!=ms){origin=ms;number=0;}
                }
            }
            number+=direction;
            last=position();
            return last;
        }
        private int position(){
            return (int)Math.min(Integer.MAX_VALUE,origin+Math.round(number*1000d/rate));
        }
    }

    static Rig.Layer selected(Rig r, String type) {
        int i=r.selectedIndex;
        if (i<0 || i>=r.layers.size()) return null;
        Rig.Layer l=r.layers.get(i);
        return (l.camera ? Shots.CAM : Shots.NIL).equals(type) ? l : null;
    }

    static boolean has(Rig.Layer l,int ms) {
        return l!=null && l.active(ms) && l.track.containsKey(ms);
    }

    static float[] pose(Rig.Layer l,int ms) {
        return l.camera && l.track.isEmpty() ? DEFAULT_CAMERA.clone() : l.track.pose(ms);
    }

    static void toggle(Rig.Layer l,int ms) {
        if (l==null || !l.active(ms)) return;
        if (has(l,ms)) l.track.remove(ms);
        else l.track.put(ms,new Rig.Key(pose(l,ms),false));
    }

    // -1 means the original media / legacy camera lookup must handle the request.
    public static int shot(Shots.State e,String target,float seconds) {
        if (!Shots.CAM.equals(target) && !Shots.NIL.equals(target)) return -1;
        if (!target.equals(e.getSelectedTrackType())) return 0;
        Rig r=Rig.load(e.getProjectId());
        synchronized(r) {return has(selected(r,target),Rig.ms(seconds)) ? 1 : 0;}
    }

    static boolean move(Rig.Layer layer, int from, int to) {
        if (!has(layer, from) || !layer.active(to) || layer.track.containsKey(to)) return false;
        layer.track.put(to, layer.track.remove(from));
        return true;
    }

    public static boolean sameTime(float a, float b) {
        return Rig.ms(a) == Rig.ms(b);
    }

    private static NavigableMap<Integer, Float> selectedTimes(Shots.State editor) {
        NavigableMap<Integer, Float> times = new TreeMap<>();
        String kind = editor.getSelectedTrackType();
        Rig rig = Rig.load(editor.getProjectId());
        if (Shots.selected(editor)) {
            synchronized (rig) {
                Rig.Layer layer = selected(rig, kind);
                if (layer != null) {
                    for (int ms : layer.track.subMap(layer.start, true, layer.end, false).keySet()) {
                        times.put(ms, ms / 1000f);
                    }
                }
            }
            return times;
        }
        String id = editor.getSelectedClipId();
        if (id == null) return times;
        Shots.Timed clip = editor.astraSelectedClip();
        if (clip == null) return times;
        int start = Rig.ms(clip.getStartSecs());
        int end = Rig.ms(clip.getStartSecs() + clip.getDurationSecs());
        synchronized (rig) {
            Rig.Track track = rig.planes.get(id);
            if (track != null && start < end) {
                for (int ms : track.subMap(start, true, end, true).keySet()) {
                    times.put(ms, ms / 1000f);
                }
            }
        }
        for (CameraKeys.Point key : editor.getCustomKeyframesList()) {
            float seconds = key.getTimeSecs();
            int ms = Rig.ms(seconds);
            if (ms >= start && ms <= end && editor.astraBelongs(key, kind == null ? "main" : kind, id)) {
                times.put(ms, seconds);
            }
        }
        return times;
    }

    public static boolean jump(Shots.State editor, boolean next) {
        if (!Shots.selected(editor) && editor.getSelectedClipId() == null) return false;
        NavigableMap<Integer, Float> times = selectedTimes(editor);
        int current = Rig.ms(editor.getCurrentTimeSecs());
        Map.Entry<Integer, Float> key = next ? times.higherEntry(current) : times.lowerEntry(current);
        if (key == null) {
            editor.notify(next ? "No next keyframe" : "No previous keyframe");
        } else {
            editor.setPlaying(false);
            editor.setCurrentTimeSecs(key.getValue());
        }
        return true;
    }

    // Scroll positions are integral pixels. Preserve a key's saved time when
    // its rounded ruler position is the pixel the user scrubbed to.
    public static float scrub(Shots.State editor, float seconds, float pixelsPerSecond) {
        int pixel = Math.round(seconds * pixelsPerSecond);
        float nearest = seconds;
        float distance = Float.POSITIVE_INFINITY;
        for (float saved : selectedTimes(editor).values()) {
            if (Math.round(saved * pixelsPerSecond) != pixel) continue;
            float difference = Math.abs(saved - seconds);
            if (difference < distance) {
                distance = difference;
                nearest = saved;
            }
        }
        return nearest;
    }

    /** Adds depth/rotation diamonds to the ruler only. Native transforms
     * and project serialization continue to see the original media list. */
    public static List<CameraKeys.Point> timelineKeys(Shots.State editor, List<?> clips, String track) {
        List<CameraKeys.Point> stored = editor.getCustomKeyframesList();
        Rig rig = Rig.load(editor.getProjectId());
        synchronized (rig) {
            if (rig.planes.isEmpty()) return stored;
            List<CameraKeys.Point> markers = new ArrayList<>(stored);
            for (Object media : clips) {
                String id = (String)Studio.get(media, "getId");
                Rig.Track plane = rig.planes.get(id);
                if (plane == null || plane.isEmpty()) continue;
                Shots.Timed clip = (Shots.Timed)media;
                int start = Rig.ms(clip.getStartSecs());
                int end = Rig.ms(clip.getStartSecs() + clip.getDurationSecs());
                if (start >= end) continue;
                Set<Integer> marked = new HashSet<>();
                for (CameraKeys.Point key : stored) {
                    if (editor.astraBelongs(key, track, id)) marked.add(Rig.ms(key.getTimeSecs()));
                }
                for (int ms : plane.subMap(start, true, end, true).keySet()) {
                    if (!marked.contains(ms)) markers.add(editor.astraMarker(ms/1000f, track, id));
                }
            }
            return markers;
        }
    }

    private static boolean visual(Shots.State e,String id) {
        String kind=e.getSelectedTrackType();
        return id!=null && id.equals(e.getSelectedClipId()) &&
            ("main".equals(kind) || "overlay".equals(kind) || "text".equals(kind) || kind==null);
    }

    public static boolean depth(Shots.State e,String id,float seconds) {
        if (!visual(e,id)) return false;
        Rig r=Rig.load(e.getProjectId());
        synchronized(r) {
            Rig.Track t=r.planes.get(id);
            return t!=null && t.containsKey(Rig.ms(seconds));
        }
    }

    // If both XY and Z exist at this time, attach Z to the existing media
    // history entry. A Z-only key must never fall through to "Add Keyframe".
    public static boolean removeDepth(Shots.State e,String id,boolean withMedia) {
        float seconds=e.getCurrentTimeSecs();
        if (!depth(e,id,seconds)) return false;
        Rig r=Rig.load(e.getProjectId());
        int ms=Rig.ms(seconds);
        Change undo=new Change(r,!withMedia);
        synchronized(r) {
            Rig.Track t=r.planes.get(id);
            undo.recall(t,ms,t.remove(ms));
        }
        if (withMedia) attachLast(e,undo);
        else record(e,undo,"Remove Keyframe");
        r.save(e.getProjectId());
        e.astraRefresh();
        return true;
    }

    /** Attached only to the corresponding native undo entry, never persisted.
     * Track identity prevents edits landing on a replacement layer or clip. */
    public interface Entry {
        Change keyChange();
        void setKeyChange(Change change);
    }
    // Keep the original objects on undo. A key change further back in the
    // native history still refers to that exact Track. Recreating layers from
    // JSON here would detach it and could target a newly numbered camera.
    private static final class Layout {
        final List<Rig.Layer> live, saved;
        final int selected, nextCamera, nextNull;
        final boolean configured, enabled;
        Layout(Shots.State e,Rig r) {
            live=new ArrayList<>(r.layers);
            saved=r.snapshot();
            selected=KeySync.selected(r,e.getSelectedTrackType())==null?-1:r.selectedIndex;
            nextCamera=r.nextCam;nextNull=r.nextNull;
            configured=r.configured;enabled=e.getHasNullLayer();
        }
        void restore(Shots.State e,Rig r) {
            r.layers.clear();r.layers.addAll(live);
            if(live.isEmpty())r.editView(null,0,false);
            r.nextCam=nextCamera;r.nextNull=nextNull;r.configured=configured;
            for(int i=0;i<live.size();i++) {
                Rig.Layer target=live.get(i), old=saved.get(i);
                target.start=old.start;target.end=old.end;target.crop=old.crop;
                target.members.clear();target.members.addAll(old.members);
                target.track.clear();target.track.putAll(old.track);
                if(target.number==1)r.tracks[target.camera?0:1]=target.track;
            }
            r.selectedIndex=selected;
            e.setHasNullLayer(enabled);
            // Never deselect an unrelated media clip the user just switched to.
            if(Shots.selected(e) || e.getSelectedTrackType()==null && e.getSelectedClipId()==null) {
                Rig.Layer target=selected<0?null:live.get(selected);
                e.setSelectedTrackType(target==null?null:target.camera?Shots.CAM:Shots.NIL);
                if(target!=null&&!target.active(Rig.ms(e.getCurrentTimeSecs())))
                    e.setCurrentTimeSecs(target.start/1000f);
            }
        }
    }
    static Change layout(Shots.State e,Rig r) {
        Change c=new Change(r,true);
        synchronized(r){c.layout=new Layout(e,r);}
        return c;
    }
    public static final class Change {
        private Layout layout;
        final Rig rig;
        final boolean keysOnly;
        final Map<Rig.Track,Map<Integer,Rig.Key>> values=new IdentityHashMap<>();
        Change(Rig r,boolean only){rig=r;keysOnly=only;}
        void recall(Rig.Track t,int ms,Rig.Key key) {
            values.computeIfAbsent(t,ignored->new HashMap<>()).put(ms,key);
        }
        void attach(Entry entry) {
            if (entry!=null && (layout!=null || !values.isEmpty())) entry.setKeyChange(this);
        }
        Change reverse() {
            Change back=new Change(rig,keysOnly);
            synchronized(rig) {
                values.forEach((track,keys)->{
                    boolean live=false;
                    for (Rig.Layer layer:rig.layers) if (layer.track==track) live=true;
                    for (Rig.Track plane:rig.planes.values()) if (plane==track) live=true;
                    if (!live) return;
                    keys.forEach((ms,old)->{
                        back.recall(track,ms,track.get(ms));
                        if (old==null) track.remove(ms); else track.put(ms,old);
                    });
                });
            }
            return back;
        }
    }
    static void attachLast(Shots.State e,Change change) {
        List<Entry> stack=e.getUndoStack();
        if (!stack.isEmpty()) change.attach(stack.get(stack.size()-1));
    }
    static void record(Shots.State e,Change change,String action) {
        if (change.layout==null && change.values.isEmpty()) return;
        List<Entry> prior=e.getUndoStack();
        e.saveHistorySnapshot(action);
        if (prior!=e.getUndoStack()) attachLast(e,change);
    }
    static boolean unchanged(Rig.Key a,Rig.Key b) {
        return a==b || (a!=null && b!=null && a.jump==b.jump && Arrays.equals(a.p,b.p));
    }
    static void apply(Shots.State e,Rig r,Rig.Layer l,Rig.Track before) {
        Change change=new Change(r,true);
        synchronized(r) {
            Set<Integer> times=new HashSet<>(before.keySet());
            times.addAll(l.track.keySet());
            for (int t:times) {
                Rig.Key a=before.get(t), b=l.track.get(t);
                if (unchanged(a,b)) continue;
                change.recall(l.track,t,a);
            }
        }
        record(e,change,l.label()+" Move");
        r.save(e.getProjectId());
        e.astraRefresh();
    }
    static void quick(Shots.State e,Rig r,int ms) {
        Change change=new Change(r,true);
        boolean remove;
        synchronized(r) {
            Rig.Layer l=selected(r,e.getSelectedTrackType());
            if (l==null || !l.active(ms)) return;
            remove=has(l,ms);
            change.recall(l.track,ms,l.track.get(ms));
            toggle(l,ms);
        }
        record(e,change,remove?"Remove Keyframe":"Add Keyframe");
        r.save(e.getProjectId());
        e.astraRefresh();
    }

    public static boolean restore(Shots.State e,Entry target,Entry opposite) {
        Change change=target.keyChange();
        if (change==null) return false;
        if (change.rig==Rig.load(e.getProjectId())) {
            if(change.layout==null)opposite.setKeyChange(change.reverse());
            else synchronized(change.rig) {
                opposite.setKeyChange(layout(e,change.rig));
                change.layout.restore(e,change.rig);
            }
            change.rig.save(e.getProjectId());
            e.astraRefresh();
        }
        // A shot-only change must not restore stale media, selection or time.
        return change.keysOnly;
    }
}
