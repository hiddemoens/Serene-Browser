package org.serene.android;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

import org.json.JSONObject;

/** Layered light behind the active Space. */
final class SpaceBackdrop extends Drawable {
    /** Blends complete backdrops at the same coordinates, including their texture layers. */
    static final class Morph extends Drawable {
        final SpaceBackdrop source;
        private final SpaceBackdrop destination;
        private int alpha;

        Morph(SpaceBackdrop source, SpaceBackdrop destination) {
            this.source = source;
            this.destination = destination;
        }

        void setProgress(float progress) {
            setAlpha(Math.round(progress * 255));
        }

        @Override protected void onBoundsChange(Rect bounds) {
            source.setBounds(bounds);
            destination.setBounds(bounds);
        }

        @Override public void draw(Canvas canvas) {
            if (alpha < 255) source.draw(canvas);
            if (alpha == 0) return;
            if (alpha == 255) {
                destination.draw(canvas);
                return;
            }
            Rect bounds = getBounds();
            int layer = canvas.saveLayerAlpha(bounds.left, bounds.top, bounds.right, bounds.bottom, alpha);
            destination.draw(canvas);
            canvas.restoreToCount(layer);
        }

        @Override public void setAlpha(int alpha) {
            if (this.alpha == alpha) return;
            this.alpha = alpha;
            invalidateSelf();
        }

        @Override public void setColorFilter(ColorFilter filter) {}
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    private static final int[][] PALETTES = {
        {0xff42333e, 0xff24212c, 0xff29202a, 0xffbc654a, 0xff7c73b7},
        {0xff244044, 0xff142329, 0xff13272c, 0xff3d9580, 0xff385d98},
        {0xff423657, 0xff242039, 0xff282039, 0xff715bb0, 0xffbb648e},
        {0xff47362b, 0xff292325, 0xff352529, 0xffb47331, 0xff89435c},
        {0xff293951, 0xff181f30, 0xff1a2336, 0xff3b73ba, 0xff7460af}
    };

    private final Paint texture;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final int[] colors;
    private final SpaceGradient gradient;
    private Shader base, sun, haze;

    SpaceBackdrop(int palette, int[] stops, boolean light, Paint texture) {
        this(palette, stops, null, light, texture);
    }

    SpaceBackdrop(int palette, int[] stops, JSONObject theme, boolean light, Paint texture) {
        this(palette, stops, theme, true, light, texture);
    }

    SpaceBackdrop(int palette, int[] stops, JSONObject theme, boolean useSavedColors,
                  boolean light, Paint texture) {
        this.texture = texture;
        gradient = stops.length == 0 ? null : new SpaceGradient(stops, theme, useSavedColors, light);
        if (gradient != null) {
            colors = null;
            return;
        }
        int[] dark = PALETTES[Math.floorMod(palette, PALETTES.length)];
        colors = light ? new int[]{
                SereneChrome.tint(Color.WHITE, dark[3], .16f),
                0xfff9f8fb, SereneChrome.tint(Color.WHITE, dark[4], .12f),
                SereneChrome.tint(Color.WHITE, dark[3], .48f), SereneChrome.tint(Color.WHITE, dark[4], .45f)
        } : dark;
    }

    @Override protected void onBoundsChange(Rect bounds) {
        float w = bounds.width(), h = bounds.height();
        if (w == 0 || h == 0) return;
        if (gradient != null) {
            gradient.resize(bounds);
            return;
        }
        base = new LinearGradient(0, 0, w * .46f, h, new int[]{colors[0], colors[1], colors[2]},
                null, Shader.TileMode.CLAMP);
        sun = glow(w * .92f, h * .04f, w * 1.05f, colors[3]);
        haze = glow(w * .14f, h * .84f, w * .94f, colors[4]);
    }

    private Shader glow(float x, float y, float radius, int color) {
        return new RadialGradient(x, y, radius, color, color & 0x00ffffff, Shader.TileMode.CLAMP);
    }

    @Override public void draw(Canvas canvas) {
        if (gradient != null) {
            gradient.draw(canvas, getBounds(), paint);
        } else {
            drawPalette(canvas);
        }
        if (texture != null) canvas.drawRect(getBounds(), texture);
    }

    private void drawPalette(Canvas canvas) {
        paint.setShader(base);
        paint.setAlpha(255);
        canvas.drawRect(getBounds(), paint);
        paint.setShader(sun);
        paint.setAlpha(72);
        canvas.drawRect(getBounds(), paint);
        paint.setShader(haze);
        paint.setAlpha(42);
        canvas.drawRect(getBounds(), paint);
    }

    @Override public void setAlpha(int alpha) {}
    @Override public void setColorFilter(ColorFilter filter) {}
    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}
