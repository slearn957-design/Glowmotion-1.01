package com.example.astra;

/**
 * Pixel-local contrast on graded pixels. No low-resolution colour buffer
 * is ever blended back onto the source. Three rows always contain original luma.
 */
public final class DetailPass {
    private DetailPass() {}

    static int channel(int c, int delta) {
        return Math.min(255, Math.max(0, c + delta));
    }

    static void read(int[] luma, int[] data, int start, int width) {
        for (int x = 0; x < width; x++) {
            int v = data[start + x];
            luma[x] = ((v >>> 16 & 255) * 54 + (v >>> 8 & 255) * 183 + (v & 255) * 19 + 128) >>> 8;
        }
    }

    public static void apply(int[] pixels, int w, int h, float hdr, float sharp, float clarity, float metal) {
        if (w < 3 || h < 3 || hdr + sharp + Math.abs(clarity) + metal < .001f) return;
        int[] top = new int[w], mid = new int[w], bottom = new int[w];
        read(top, pixels, 0, w);
        read(mid, pixels, w, w);
        float strength = sharp * .34f + hdr * .18f + clarity * .28f + metal * .10f;
        for (int y = 1; y < h - 1; y++) {
            read(bottom, pixels, (y + 1) * w, w);
            for (int x = 1, i = y * w + 1; x < w - 1; x++, i++) {
                int a = top[x], b = bottom[x], d = mid[x - 1], e = mid[x + 1], l = mid[x];
                int lo = Math.min(l, Math.min(Math.min(a, b), Math.min(d, e)));
                int hi = Math.max(l, Math.max(Math.max(a, b), Math.max(d, e)));
                int span = hi - lo;
                // Skip flat noise and high-contrast text/silhouette edges to prevent halo ringing.
                if (span < 4 || span >= 104) continue;
                float delta = (l - .25f * (a + b + d + e)) * strength * Math.min(1f, (104 - span) / 56f);
                // Strictly clamp inside local neighbourhood and +/-8 luma units so zero halo appears.
                int inc = Math.round(Math.min(Math.min(8, hi - l), Math.max(Math.max(-8, lo - l), delta)));
                if (inc == 0) continue;
                int v = pixels[i];
                pixels[i] = (v & 0xff000000)
                        | (channel(v >>> 16 & 255, inc) << 16)
                        | (channel(v >>> 8 & 255, inc) << 8)
                        | channel(v & 255, inc);
            }
            int[] swap = top;
            top = mid;
            mid = bottom;
            bottom = swap;
        }
    }

    /**
     * Don't halve a still just because it is a little larger than the
     * requested size. A 1920 px photo at a 1600 px target used to become 960.
     */
    public static int decodeCeiling(int target) {
        return target >= 1080 ? Math.min(5120, 2 * target - 1) : Math.round(target * 1.15f);
    }
}
