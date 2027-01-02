package com.example.astra;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.RadialGradient;
import android.graphics.LinearGradient;
import android.graphics.BitmapShader;

import static com.example.astra.ShakePresets.*;

/** Common local-space painter. Compose supplies drawContent and the encoder supplies
 * drawBitmap. Both are already inside the clip transform, so the camera, keyframes,
 * handles and timeline never become part of the shake. */
public final class ShakeRender {
    private ShakeRender() {}
    private static final ThreadLocal<Frame> pending = new ThreadLocal<>();

    public static void prepare(FilterStack.Config config, float time, FilterStack.Source clip) {
        Frame f = clip instanceof Item ? collect((Item)clip, config.getLayers(), config.getLayerOrder(),
                                                  config.getHiddenTracks(), time) : null;
        if (f == null) pending.remove(); else pending.set(f);
    }

    public static void clear() { pending.remove(); }

    public static void bitmap(Canvas target, Bitmap picture, Matrix fit, Paint paint, float w, float h) {
        Frame f = pending.get();
        if (f == null) {
            target.drawBitmap(picture, fit, paint);
            return;
        }
        pending.remove();
        draw(target, w, h, f, () -> target.drawBitmap(picture, fit, paint));
    }

    private static final PorterDuffXfermode ADD = new PorterDuffXfermode(PorterDuff.Mode.ADD);
    private static final PorterDuffXfermode ATOP = new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP);
    // Use luminance for the halo's alpha, otherwise even a black sample would
    // cover the original image when the light pass is composited with SRC_ATOP.
    private static final ColorMatrixColorFilter HIGHLIGHTS = new ColorMatrixColorFilter(new float[]{
        1.4f,0,0,0,0, 0,1.4f,0,0,0, 0,0,1.4f,0,0, .42f,1.44f,.14f,0,-228
    });

    public static void draw(Canvas c, float w, float h, Frame f, Runnable content) {
        if (f == null || !(w > 0 && h > 0)) { content.run(); return; }
        int outer = c.save();
        try {
            if (!c.clipRect(0,0,w,h)) return;
            float shortSide = Math.min(w,h);
            float dx = clamp(f.x,-.52f,.52f)*w, dy = clamp(f.y,-.52f,.52f)*h;
            float zoom = 1 + clamp(f.zoom,0,.65f);
            float sx = Math.min(f.smearX,.24f)*w, sy = Math.min(f.smearY,.24f)*h;
            float radius = Math.min(f.lens,.05f)*shortSide;
            float radial = Math.min(f.radial,.32f);
            int n = samples(f);
            boolean soft = n > 1;
            boolean glow = f.glow > .008f;
            boolean echo = f.echo > .008f;
            boolean flash = f.flash > .006f;
            boolean warp = (Math.abs(f.wave)+f.tearX+f.tearY) > .0005f;

            // Keep accumulation and light passes off the underlying tracks.
            boolean finish=f.cold+f.rgb+f.edge+f.vignette+f.crt+f.grain+f.invert+f.mirror>0;
            if (soft || glow || echo || flash || finish) c.saveLayer(0,0,w,h,null);
            if(f.invert>0){
                float a=Math.min(1,f.invert),k=1-2*a,b=a*255;
                Paint p=new Paint();p.setColorFilter(new ColorMatrixColorFilter(new float[]{
                    k,0,0,0,b,0,k,0,0,b,0,0,k,0,b,0,0,0,1,0}));
                c.saveLayer(0,0,w,h,p);
            }
            Rect bounds = new Rect();
            Paint blend = null;
            if (soft || glow || echo) blend = new Paint();
            if (soft) {
                // Average premultiplied samples. Integer weights sum to 255 even for
                // transparent PIP. A frame needs no history or additional video decode.
                blend.setXfermode(ADD);
                for (int i=0; i<n; i++) {
                    float t = (2f*i)/(n-1)-1;
                    double angle = 2.39996323*i;
                    float r = radius*(float)Math.sqrt((i+.5f)/n);
                    float x = dx + t*sx + r*(float)Math.cos(angle);
                    float y = dy + t*sy + r*(float)Math.sin(angle);
                    blend.setAlpha(((i+1)*255)/n - (i*255)/n);
                    int mark = c.saveLayer(0,0,w,h,blend);
                    try {
                        sample(c,w,h,x,y,zoom+radial*(.5f+.5f*t),f.roll,bounds,content);
                    } finally { c.restoreToCount(mark); }
                }
            } else if (!warp) {
                sample(c,w,h,dx,dy,zoom,f.roll,bounds,content);
            }
            if (warp) {
                // Split the moving image into disjoint strips for a travelling
                // wave or short, deterministic horizontal/vertical glitches.
                int saved = c.save();
                try {
                    if (soft) c.saveLayerAlpha(0,0,w,h,155);
                    bands(c,w,h,dx,dy,zoom,f,bounds,content);
                } finally { c.restoreToCount(saved); }
            }
            if (echo) {
                blend.setXfermode(ATOP);
                blend.setAlpha(Math.round(255*clamp(f.echo,0,.6f)));
                int mark = c.saveLayer(0,0,w,h,blend);
                try {
                    sample(c,w,h,dx*.58f,dy*.58f-h*.08f,zoom*1.36f,f.roll*.6f,bounds,content);
                } finally { c.restoreToCount(mark); }
            }
            if (glow) {
                // Add only bright detail. The source alpha is retained by SRC_ATOP.
                blend.setXfermode(ATOP);
                blend.setAlpha(Math.round(255*clamp(f.glow,0,1)));
                int halo = c.saveLayer(0,0,w,h,blend);
                try {
                    blend.setColorFilter(HIGHLIGHTS);
                    blend.setXfermode(ADD);
                    blend.setAlpha(64);
                    for (int i=0;i<4;i++) {
                        int mark = c.saveLayer(0,0,w,h,blend);
                        try {
                            float spread = shortSide*.013f;
                            sample(c,w,h,dx+(i==0?-spread:i==1?spread:0),
                                   dy+(i==2?-spread:i==3?spread:0),zoom*1.018f,f.roll,bounds,content);
                        } finally { c.restoreToCount(mark); }
                    }
                } finally { c.restoreToCount(halo); }
            }
            if(finish)finish(c,w,h,f,content);
            if (flash) {
                int white = (Math.round(255*clamp(f.flash,0,.55f))<<24) | 0x00ffffff;
                c.drawColor(white,PorterDuff.Mode.SRC_ATOP);
            }
        } finally { c.restoreToCount(outer); }
    }

    // A small tiled texture avoids thousands of per-frame draw calls.
    private static final ThreadLocal<BitmapShader> grainTexture=new ThreadLocal<>();
    private static int tint(float a,int rgb){return (Math.round(255*clamp(a,0,1))<<24)|rgb;}
    private static void finish(Canvas c,float w,float h,Frame f,Runnable content){
        Paint p=new Paint();p.setXfermode(ATOP);
        if(f.mirror>0){
            int mark=c.save();
            try{
                c.clipRect(w/2,0,w,h);
                p.setAlpha(Math.round(255*clamp(f.mirror,0,1)));
                c.saveLayer(0,0,w,h,p);
                c.scale(-1,1,w/2,h/2);content.run();
            }finally{c.restoreToCount(mark);}
            p.setAlpha(255);
        }
        if(f.cold>0)c.drawColor(tint(.28f*f.cold,0x06b6d4),PorterDuff.Mode.SRC_ATOP);
        if(f.rgb>0)c.drawColor(tint(.17f*f.rgb,0xff0080),PorterDuff.Mode.SRC_ATOP);
        if(f.edge>0){
            int bright=tint(.43f*f.edge,0xffffff);
            p.setShader(new LinearGradient(0,0,w,0,new int[]{bright,0xffffff,bright},null,Shader.TileMode.CLAMP));
            c.drawRect(0,0,w,h,p);
        }
        if(f.vignette>0){
            p.setShader(new RadialGradient(w/2,h/2,(float)Math.hypot(w,h)*.5f,
                new int[]{0,0,tint(f.vignette,0)},new float[]{0,.35f,1},Shader.TileMode.CLAMP));
            c.drawRect(0,0,w,h,p);
        }
        if(f.crt>0){
            p.setShader(null);
            p.setColor(tint(.42f*f.crt,0x041714));
            float step=Math.max(3,h/180f);
            for(float y=0;y<h;y+=step)c.drawRect(0,y,w,y+step*.45f,p);
            c.drawColor(tint(.13f*f.crt,0x23ffcf),PorterDuff.Mode.SRC_ATOP);
        }
        if(f.grain>0){
            BitmapShader texture=grainTexture.get();
            if(texture==null){
                int[] dots=new int[64*64];java.util.Random rng=new java.util.Random(431);
                for(int i=0;i<dots.length;i++)dots[i]=0xff000000|rng.nextInt(256)*0x010101;
                texture=new BitmapShader(Bitmap.createBitmap(dots,64,64,Bitmap.Config.ARGB_8888),
                        Shader.TileMode.REPEAT,Shader.TileMode.REPEAT);
                grainTexture.set(texture);
            }
            Matrix phase=new Matrix();phase.setTranslate(f.seed*17,f.seed*7);
            texture.setLocalMatrix(phase);
            p.setShader(texture);p.setAlpha(Math.round(255*clamp(.3f*f.grain,0,1)));
            c.drawRect(0,0,w,h,p);
        }
    }

    private static int samples(Frame f) {
        // Normalised thresholds keep the same shutter in a small preview and at 4K.
        if (f.lens > .001f) return 9;
        float amount = Math.max(f.radial,Math.max(f.lens,Math.max(f.smearX,f.smearY)));
        return amount > .020f ? 7 : amount > .005f ? 5 : amount > .0006f ? 3 : 1;
    }

    private static void bands(Canvas c, float w, float h, float x, float y, float zoom,
                              Frame f, Rect bounds, Runnable content) {
        boolean columns = f.tearY > f.tearX && f.wave == 0;
        int count = f.wave != 0 ? 24 : 9;
        for (int i=0;i<count;i++) {
            float lo = (float)i/count, hi = (float)(i+1)/count;
            float rip = f.wave*(float)Math.sin(6*Math.PI*(lo+hi)*.5 + 2*Math.PI*f.phase);
            float glitch = (float)Math.sin(i*37.13 + f.tearPhase*17.7);
            glitch = Math.abs(glitch) < .62f ? 0 : glitch;
            int mark = c.save();
            try {
                boolean visible = columns ? c.clipRect(w*lo,0,w*hi,h) : c.clipRect(0,h*lo,w,h*hi);
                if (visible) sample(c,w,h,x+w*clamp(rip+f.tearX*glitch,-.24f,.24f),
                    y+h*clamp(f.tearY*glitch,-.24f,.24f),zoom,f.roll,bounds,content);
            } finally { c.restoreToCount(mark); }
        }
    }

    private static void sample(Canvas c, float w, float h, float x, float y, float zoom,
                               float roll, Rect bounds, Runnable content) {
        int mark = c.save();
        try {
            c.translate(x,y);
            if (roll != 0) c.rotate(clamp(roll,-12,12),w/2,h/2);
            if (zoom != 1) c.scale(zoom,zoom,w/2,h/2);
            if (!c.getClipBounds(bounds)) return;
            // Reflect only the exposed strips. Never animate the user's crop or
            // zoom just to cover black edges when the frame moves.
            int left = bounds.left < 0 ? -1 : 0, right = bounds.right > Math.ceil(w) ? 1 : 0;
            int top = bounds.top < 0 ? -1 : 0, bottom = bounds.bottom > Math.ceil(h) ? 1 : 0;
            for (int i=left;i<=right;i++) for (int j=top;j<=bottom;j++) {
                int tile = c.save();
                try {
                    if (i != 0 || j != 0)
                        c.scale(i==0?1:-1,j==0?1:-1,i>0?w:0,j>0?h:0);
                    if (c.clipRect(0,0,w,h)) content.run();
                } finally { c.restoreToCount(tile); }
            }
        } finally { c.restoreToCount(mark); }
    }
}
