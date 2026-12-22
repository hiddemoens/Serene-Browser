package org.zenandroid;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/** Layered light behind the active Space, with contours in the unused lower area. */
final class SpaceBackdrop extends Drawable {
    private static final int[][] PALETTES = {
        {0xff42333e, 0xff24212c, 0xff29202a, 0xffbc654a, 0xff7c73b7},
        {0xff244044, 0xff142329, 0xff13272c, 0xff3d9580, 0xff385d98},
        {0xff423657, 0xff242039, 0xff282039, 0xff715bb0, 0xffbb648e},
        {0xff47362b, 0xff292325, 0xff352529, 0xffb47331, 0xff89435c},
        {0xff293951, 0xff181f30, 0xff1a2336, 0xff3b73ba, 0xff7460af}
    };

    private final Paint texture;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path contours = new Path();
    private final int[] colors;
    private final boolean landscapeArt;
    private Shader base, sun, haze, lines;

    SpaceBackdrop(int palette, int[] stops, boolean light, boolean landscapeArt, Paint texture) {
        this.texture = texture;
        int[] dark = stops.length == 0 ? PALETTES[Math.floorMod(palette, PALETTES.length)] :
                new int[]{ZenChrome.tint(ZenChrome.PANEL, stops[0], .25f),
                        ZenChrome.tint(ZenChrome.PANEL, stops[0], .08f),
                        ZenChrome.tint(ZenChrome.PANEL, stops[stops.length - 1], .14f),
                        stops[1 % stops.length], stops[stops.length - 1]};
        colors = light ? new int[]{
                ZenChrome.tint(0xffffffff, stops.length == 0 ? dark[3] : stops[0], .16f),
                0xfff9f8fb, ZenChrome.tint(0xffffffff, dark[4], .12f),
                ZenChrome.tint(0xffffffff, dark[3], .48f), ZenChrome.tint(0xffffffff, dark[4], .45f)
        } : dark;
        this.landscapeArt = landscapeArt;
    }

    @Override protected void onBoundsChange(Rect bounds) {
        float w = bounds.width(), h = bounds.height();
        if (w == 0 || h == 0) return;
        base = new LinearGradient(0, 0, w * .46f, h, new int[]{colors[0], colors[1], colors[2]},
                null, Shader.TileMode.CLAMP);
        sun = glow(w * .92f, h * .04f, w * 1.05f, colors[3]);
        haze = glow(w * .14f, h * .84f, w * .94f, colors[4]);
        lines = new LinearGradient(0, .51f * h, 0, .94f * h,
                new int[]{0x00fff2ee, 0x39ffeadd, 0x00ffefe3}, null, Shader.TileMode.CLAMP);
        contours.reset();
        for (int i = 0; i < 38; i++) {
            float t = i / 37f;
            contours.moveTo(-.05f * w, (.65f + .27f * t) * h);
            contours.cubicTo(.35f * w, (.46f + .59f * t) * h,
                    .47f * w, (1.04f - .32f * t) * h, w * 1.05f, (.61f + .29f * t) * h);
        }
    }

    private Shader glow(float x, float y, float radius, int color) {
        return new RadialGradient(x, y, radius, color, color & 0x00ffffff, Shader.TileMode.CLAMP);
    }

    @Override public void draw(Canvas canvas) {
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(base);
        paint.setAlpha(255);
        canvas.drawRect(getBounds(), paint);
        paint.setShader(sun);
        paint.setAlpha(landscapeArt ? 132 : 72);
        canvas.drawRect(getBounds(), paint);
        paint.setShader(haze);
        paint.setAlpha(landscapeArt ? 100 : 42);
        canvas.drawRect(getBounds(), paint);
        if (texture != null) canvas.drawRect(getBounds(), texture);
        if (landscapeArt) {
            paint.setShader(lines);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, getBounds().width() / 1000f));
            paint.setAlpha(195);
            canvas.drawPath(contours, paint);
        }
    }

    @Override public void setAlpha(int alpha) {}
    @Override public void setColorFilter(ColorFilter filter) {}
    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}
