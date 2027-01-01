package com.example.astra;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Pure timeline state for an independent shake row.
 *
 * The APK patch uses this class as the single source of truth for duration,
 * target ownership and row actions. It deliberately contains no Android or
 * Compose types, so editor and export can share the exact same rules.
 */
public final class ShakeTimeline {
    public enum Action { EDIT, TRIM, DUPLICATE, DELETE, LAYERS }

    private final String id;
    private final String preset;
    private float start;
    private float duration;
    private final LinkedHashSet<String> targets = new LinkedHashSet<>();

    public ShakeTimeline(String id, String preset, float start, float duration,
                         Iterable<String> targetIds) {
        this.id = id == null ? "" : id;
        this.preset = preset == null ? "" : preset;
        this.start = Math.max(0f, start);
        this.duration = ShakePresets.clampDuration(duration);
        if (targetIds != null) {
            for (String target : targetIds) {
                if (target != null && !target.isEmpty()) targets.add(target);
            }
        }
    }

    public String getId() { return id; }
    public String getPreset() { return preset; }
    public float getStart() { return start; }
    public float getDuration() { return duration; }
    public float getEnd() { return start + duration; }

    public void setStart(float value) { start = Math.max(0f, value); }
    public void setDuration(float value) { duration = ShakePresets.clampDuration(value); }

    public List<String> getTargets() {
        return Collections.unmodifiableList(new ArrayList<>(targets));
    }

    public void setTargets(Iterable<String> targetIds) {
        targets.clear();
        if (targetIds != null) {
            for (String target : targetIds) {
                if (target != null && !target.isEmpty()) targets.add(target);
            }
        }
    }

    public void addTarget(String target) {
        if (target != null && !target.isEmpty()) targets.add(target);
    }

    public void removeTarget(String target) { targets.remove(target); }

    public ShakeTimeline duplicate(String duplicateId) {
        return new ShakeTimeline(duplicateId, preset, start, duration, targets);
    }

    public boolean appliesTo(String targetId) {
        return targets.isEmpty() || targets.contains(targetId);
    }
}
