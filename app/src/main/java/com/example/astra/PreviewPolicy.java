package com.example.astra;

/** Pure, independently testable limits. Sizes are physical pixels, not dp. */
public final class PreviewPolicy {
    private PreviewPolicy() {}
    public static final int DETAIL=0, BALANCED=1, SMOOTH=2;

    public static int level(int requested, boolean constrained) {
        int sane = requested >= DETAIL && requested <= SMOOTH ? requested : BALANCED;
        return constrained ? Math.max(BALANCED, sane) : sane;
    }

    public static int longSide(int mode) {
        return mode == DETAIL ? 2560 : mode == BALANCED ? 1920 : 1280;
    }
    public static int shortSide(int mode) { return longSide(mode) * 9 / 16; }
    public static int photoSide(int mode) { return mode == DETAIL ? 2560 : mode == BALANCED ? 1600 : 1080; }

    public static int cacheKiB(long heapBytes) {
        return (int)Math.max(8192L, Math.min(49152L, heapBytes / 1024L / 12L));
    }

    public static long sampleTime(long timeUs, long periodUs) {
        long step = Math.max(1L, periodUs);
        long time = Math.max(0L, timeUs);
        return time - time % step;
    }

    /** Leave space for the ruler, the half-screen spacers and Compose constraint encoding. */
    public static float zoom(float requested,float duration,float density) {
        if(!Float.isFinite(requested) || requested<=0) requested=1;
        if(!Float.isFinite(duration) || duration<0) duration=0;
        float max=220000f / (110f*Math.max(1f,density)*(Math.max(duration,30f)+30f));
        return Math.min(requested,max);
    }

    public static float sourceDuration(float duration, float speed) {
        return duration * (Float.isFinite(speed) ? Math.min(8f, Math.max(.1f,speed)) : 1f);
    }

    public static int[] fit(int width, int height, int maxWidth, int maxHeight) {
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("Missing frame size");
        double scale = Math.min(1d, Math.min((double)maxWidth / width, (double)maxHeight / height));
        return new int[]{Math.max(1,(int)Math.round(width*scale)),Math.max(1,(int)Math.round(height*scale))};
    }
}
