package com.example.astra;

/** Integer millisecond edit range shared by the dock, timeline and the owner projection.
 * Source offsets do not change when a whole clip moves. Trim changes both its in point
 * and its source offset, so the shake stays with the same source frames. */
public final class ShakeTimeline {
    public static final int MIN = 500, MAX = 5000, DEFAULT = 1000;
    public final int low, high;
    public int start, end;
    static int clamp(int x, int a, int b) { return Math.max(a, Math.min(b, x)); }

    public ShakeTimeline(int low, int high, int at, int duration) {
        if (low < 0 || high - low < MIN) throw new IllegalArgumentException("Need 0.5 s of media");
        this.low = low;
        this.high = high;
        start = clamp(at, low, high - MIN);
        duration(duration);
    }
    public static ShakeTimeline place(int low, int high, int playhead) {
        return new ShakeTimeline(low, high, playhead, Math.min(DEFAULT, high - Math.max(low, playhead)));
    }
    public int length() { return end - start; }
    public void duration(int value) {
        int size = clamp(value, MIN, Math.min(MAX, high - low));
        start = Math.min(start, high - size);
        end = start + size;
    }
    public void move(int value) {
        int size = length();
        start = clamp(value, low, high - size);
        end = start + size;
    }
    public void left(int value) { start = clamp(value, Math.max(low, end - MAX), end - MIN); }
    public void right(int value) { end = clamp(value, start + MIN, Math.min(high, start + MAX)); }

    // Intersect a saved source interval with the trimmed owner, preserving a valid handle span.
    static ShakeTimeline follow(int low, int high, int from, int size) {
        if (high - low < MIN) return null;
        int a = clamp(from, low, high - MIN);
        return new ShakeTimeline(low, high, a, clamp(from + size, a + MIN, high) - a);
    }
}
