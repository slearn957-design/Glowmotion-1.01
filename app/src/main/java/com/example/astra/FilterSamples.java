package com.example.astra;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.InputStream;
import java.io.IOException;
import java.util.Locale;

public final class FilterSamples {
    private FilterSamples() {}
    private static Bitmap portrait;

    // Keep the same reference each time a filter is displayed. "None" stays landscape.
    public static boolean usePortrait(String key) {
        if (key==null) return false;
        switch (key.toLowerCase(Locale.ROOT).replace(" ","")) {
            case "cc:cc2": case "cc:cc4": case "cc:cc5": case "cc:cc8":
            case "lut:tokyoneon": case "lut:cyberpunkvapor": case "lut:b&wmonochrome":
            case "lut:dramaticnoir": case "lut:cinemagold": return true;
            default: return false;
        }
    }

    public static synchronized Bitmap pick(Bitmap nature,Context context,String key) {
        if (!usePortrait(key)) return nature;
        if (portrait!=null && !portrait.isRecycled()) return portrait;
        try (InputStream stream=context.getAssets().open("astra_portrait.jpg")) {
            Bitmap decoded=BitmapFactory.decodeStream(stream);
            if (decoded==null) return nature;
            int size=nature!=null ? nature.getWidth() : 160;
            portrait=Bitmap.createScaledBitmap(decoded,size,size,true);
            if (portrait!=decoded) decoded.recycle();
            return portrait;
        } catch (IOException | RuntimeException error) { return nature; }
    }
}
