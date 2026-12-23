package org.zenandroid;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

final class SearchLoadOutline extends Drawable {
    private static final int REFRESH_FADE_MS = 300;
    private static final int STROKE_FADE_MS = 120;
    private static final int[] GLOW_OPACITIES = {4, 6, 9, 14, 21, 29};

    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint core = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint light = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] tip = new float[2];
    private final Path outline = new Path();
    private final Path filled = new Path();
    private final PathMeasure measure = new PathMeasure();
    private final ValueAnimator animation = new ValueAnimator();
    private final ValueAnimator refreshPulse = ValueAnimator.ofInt(0, REFRESH_FADE_MS);
    private int pulseStrokeAlpha;
    private int pulseGlowAlpha;
    private int targetProgress = 100;
    private float displayedProgress = 100;
    private float pullProgress;
    private float syncPullProgress;
    private int accent;
    private int secondaryAccent;
    private int alpha = 255;
    private float renderedProgress = -1;

    SearchLoadOutline(float width) {
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(width);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        core.setStyle(Paint.Style.STROKE);
        core.setStrokeCap(Paint.Cap.ROUND);
        core.setStrokeWidth(width * .42f);
        light.setStyle(Paint.Style.STROKE);
        light.setStrokeCap(Paint.Cap.ROUND);
        refreshPulse.setDuration(REFRESH_FADE_MS);
        refreshPulse.setInterpolator(new android.view.animation.LinearInterpolator());
        refreshPulse.addUpdateListener(animator -> {
            int elapsed = (int) animator.getAnimatedValue();
            pulseStrokeAlpha = 210 * Math.max(0, STROKE_FADE_MS - elapsed) / STROKE_FADE_MS;
            pulseGlowAlpha = 128 * (REFRESH_FADE_MS - elapsed) / REFRESH_FADE_MS;
            invalidateSelf();
        });
        animation.addUpdateListener(animator -> {
            displayedProgress = (float) animator.getAnimatedValue();
            invalidateSelf();
        });
    }

    void update(int progress, int accent, int secondaryAccent, boolean sameTab) {
        setColors(accent, secondaryAccent);
        invalidateSelf();
        if (sameTab && progress == targetProgress) return;

        animation.cancel();
        boolean animateForward = sameTab && progress > displayedProgress
                && !(progress == 100 && displayedProgress == 0)
                && ValueAnimator.areAnimatorsEnabled();
        targetProgress = progress;
        if (animateForward) {
            animation.setFloatValues(displayedProgress, progress);
            animation.setDuration(progress == 100 ? 120 : 180);
            animation.start();
        } else {
            displayedProgress = progress;
        }
    }

    void setColors(int accent, int secondaryAccent) {
        if (this.accent == accent && this.secondaryAccent == secondaryAccent) return;
        this.accent = accent;
        this.secondaryAccent = secondaryAccent;
        renderedProgress = -1;
        updateCoreShader(getBounds());
        invalidateSelf();
    }

    void setPullProgress(float progress) {
        pullProgress = progress;
        invalidateSelf();
    }

    void setSyncPullProgress(float progress) {
        syncPullProgress = progress;
        invalidateSelf();
    }

    private float activePullProgress() {
        return pullProgress > 0 ? pullProgress : syncPullProgress;
    }

    void pulseRefresh() {
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        refreshPulse.start();
    }

    @Override protected void onBoundsChange(Rect bounds) {
        renderedProgress = -1;
        outline.rewind();
        float inset = stroke.getStrokeWidth() / 2f;
        float left = bounds.left + inset;
        float right = bounds.right - inset;
        float top = bounds.top + inset;
        float bottom = bounds.bottom - inset;
        if (right > left && bottom > top) {
            float diameter = Math.min(right - left, bottom - top);
            outline.moveTo(bounds.exactCenterX(), top);
            outline.arcTo(right - diameter, top, right, bottom, 270, 180, false);
            outline.arcTo(left, top, left + diameter, bottom, 90, 180, false);
            outline.close();
        }
        measure.setPath(outline, false);
        updateCoreShader(bounds);
    }

    private void updateCoreShader(Rect bounds) {
        if (bounds.isEmpty()) return;
        int primary = ZenChrome.tint(accent, Color.WHITE, .58f);
        int secondary = ZenChrome.tint(ZenChrome.tint(accent, secondaryAccent, .60f), Color.WHITE, .40f);
        core.setShader(new LinearGradient(bounds.left, bounds.top, bounds.right, bounds.bottom,
                primary, secondary, Shader.TileMode.CLAMP));
    }

    private boolean prepare() {
        float pull = activePullProgress();
        boolean pulling = pull > 0;
        float progress = Math.min(1, pulling ? pull : displayedProgress / 100f);
        if (progress <= 0 || (!pulling && progress >= 1)) return false;
        if (progress == renderedProgress) return true;

        float distance = measure.getLength() * progress;
        filled.rewind();
        if (!measure.getPosTan(distance, tip, null)) return false;
        if (progress == 1) filled.set(outline);
        else if (!measure.getSegment(0, distance, filled, true)) return false;

        float width = stroke.getStrokeWidth();
        int highlight = ZenChrome.tint(accent, Color.WHITE, .16f);
        int tail = (accent & 0x00ffffff) | (Math.round(Color.alpha(accent) * .74f) << 24);
        stroke.setShader(new RadialGradient(tip[0], tip[1], width * 19f,
                new int[] {highlight, accent, tail}, new float[] {0, .38f, 1},
                Shader.TileMode.CLAMP));
        renderedProgress = progress;
        return true;
    }

    private void drawGlow(Canvas canvas, Path path, int opacity) {
        light.setColor(ZenChrome.tint(accent, Color.WHITE, .18f));
        int strength = opacity * Color.alpha(accent) / 255;
        float width = stroke.getStrokeWidth();
        // Overlap progressively narrower strokes for a soft falloff around the whole path.
        for (int i = 0; i < GLOW_OPACITIES.length; i++) {
            light.setStrokeWidth(width * (1 + GLOW_OPACITIES.length - i));
            light.setAlpha(GLOW_OPACITIES[i] * strength / 255);
            canvas.drawPath(path, light);
        }
    }

    private boolean drawLighting(Canvas canvas, int opacity) {
        if (pulseGlowAlpha > 0) drawGlow(canvas, outline, pulseGlowAlpha * opacity / 255);
        if (!prepare()) return false;
        float pull = activePullProgress();
        int strength = pull > 0 ? Math.round(160 + 95 * pull) : 255;
        drawGlow(canvas, filled, strength * opacity / 255);
        return true;
    }

    @Override public void draw(Canvas canvas) {
        if (drawLighting(canvas, alpha)) {
            stroke.setAlpha(alpha);
            canvas.drawPath(filled, stroke);
            core.setAlpha(alpha);
            canvas.drawPath(filled, core);
        }
        if (pulseStrokeAlpha > 0) {
            core.setAlpha(pulseStrokeAlpha * alpha / 255);
            canvas.drawPath(outline, core);
        }
    }

    void drawSpill(Canvas canvas) {
        drawLighting(canvas, alpha * 4 / 5);
    }

    @Override public void setAlpha(int alpha) {
        this.alpha = alpha;
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter filter) {
        stroke.setColorFilter(filter);
        core.setColorFilter(filter);
        light.setColorFilter(filter);
        invalidateSelf();
    }

    @Override public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
