package org.serene.android;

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
import android.os.SystemClock;
import android.view.animation.LinearInterpolator;

final class SearchLoadOutline extends Drawable {
    private static final int REFRESH_PERCENT_PER_SECOND = 120;
    private static final int REFRESH_START_MS = 100;
    private static final int REFRESH_COMPLETE_HOLD_MS = 200;
    private static final int REFRESH_FADE_MS = 300;
    private static final int STROKE_FADE_MS = 120;
    private static final int[] GLOW_OPACITIES = {4, 6, 9, 14, 21, 29};

    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint core = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint refreshStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint light = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] tip = new float[2];
    private final Path outline = new Path();
    private final Path filled = new Path();
    private final PathMeasure measure = new PathMeasure();
    private final ValueAnimator animation = new ValueAnimator();
    private final ValueAnimator refreshSweepAnimation = ValueAnimator.ofFloat(0, 1);
    private final ValueAnimator refreshPulse = ValueAnimator.ofInt(0, REFRESH_FADE_MS);
    private float refreshProgress = -1;
    private int refreshTarget;
    private int refreshSweepStart;
    private long refreshStartedAt;
    private boolean refreshComplete;
    private boolean refreshFading;
    private boolean showRefreshBaseRing;
    private int fadeElapsed;
    private int pulseStrokeAlpha;
    private int pulseGlowAlpha;
    private int targetProgress = 100;
    private float displayedProgress = 100;
    private float pullProgress;
    private float syncPullProgress;
    private int accent;
    private int secondaryAccent;
    private int refreshAccent;
    private int refreshSweepColor;
    private int alpha = 255;
    private float renderedProgress = -1;
    private int renderedColor;

    SearchLoadOutline(float width) {
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(width);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        core.setStyle(Paint.Style.STROKE);
        core.setStrokeCap(Paint.Cap.ROUND);
        core.setStrokeWidth(width * .42f);
        refreshStroke.setStyle(Paint.Style.STROKE);
        refreshStroke.setStrokeCap(Paint.Cap.ROUND);
        light.setStyle(Paint.Style.STROKE);
        light.setStrokeCap(Paint.Cap.ROUND);
        refreshPulse.setDuration(REFRESH_FADE_MS);
        refreshPulse.setInterpolator(new LinearInterpolator());
        refreshSweepAnimation.setDuration(1_000);
        refreshSweepAnimation.setRepeatCount(ValueAnimator.INFINITE);
        refreshSweepAnimation.addUpdateListener(animator -> {
            long pacedProgress = refreshSweepStart
                    + animator.getCurrentPlayTime() * REFRESH_PERCENT_PER_SECOND / 1_000;
            // A late frame may advance only one point so every percentage can be drawn.
            if (pacedProgress > refreshProgress) displayRefreshProgress(refreshProgress + 1);
            if (refreshProgress == refreshTarget) {
                animator.cancel();
                if (refreshComplete && refreshProgress == 100) fadePageRefresh();
            }
        });
        refreshPulse.addUpdateListener(animator -> {
            fadeElapsed = (int) animator.getAnimatedValue();
            if (refreshFading) {
                if (fadeElapsed == REFRESH_FADE_MS) {
                    refreshProgress = -1;
                    refreshFading = false;
                }
            } else {
                pulseStrokeAlpha = 210 * fadeAlpha(STROKE_FADE_MS) / 255;
                pulseGlowAlpha = 128 * fadeAlpha(REFRESH_FADE_MS) / 255;
            }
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

    void setRefreshAccent(int color) {
        if (refreshAccent == color) return;
        refreshAccent = color;
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[1] = Math.max(.72f, hsv[1]);
        hsv[2] = Math.max(.9f, hsv[2]);
        refreshSweepColor = Color.HSVToColor(hsv);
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
        if (refreshProgress >= 0 || !ValueAnimator.areAnimatorsEnabled()) return;
        refreshPulse.setStartDelay(0);
        refreshPulse.start();
    }

    void beginPageRefresh(boolean showBaseRing) {
        refreshSweepAnimation.cancel();
        refreshPulse.cancel();
        refreshFading = false;
        refreshComplete = false;
        showRefreshBaseRing = showBaseRing;
        pulseStrokeAlpha = pulseGlowAlpha = 0;
        refreshTarget = 0;
        refreshStartedAt = SystemClock.uptimeMillis();
        displayRefreshProgress(0);
    }

    void setPageRefreshProgress(int progress) {
        if (refreshProgress < 0 || refreshFading || progress <= refreshTarget) return;
        refreshTarget = progress;
        if (!ValueAnimator.areAnimatorsEnabled()) {
            refreshSweepAnimation.cancel();
            displayRefreshProgress(progress);
            return;
        }
        if (refreshSweepAnimation.isStarted()) return;
        refreshSweepStart = (int) refreshProgress;
        // Give the unfilled outline a frame even when Gecko reports progress immediately.
        refreshSweepAnimation.setStartDelay(showRefreshBaseRing
                ? Math.max(0, refreshStartedAt + REFRESH_START_MS - SystemClock.uptimeMillis()) : 0);
        refreshSweepAnimation.start();
    }

    private void displayRefreshProgress(float progress) {
        refreshProgress = progress;
        invalidateSelf();
    }

    void finishPageRefresh(boolean success) {
        if (refreshProgress < 0) return;
        if (!ValueAnimator.areAnimatorsEnabled()) {
            clearPageRefresh();
            return;
        }
        if (success) {
            refreshComplete = true;
            setPageRefreshProgress(100);
            if (refreshProgress < 100 || refreshFading) return;
        } else {
            refreshSweepAnimation.cancel();
        }
        fadePageRefresh();
    }

    private void fadePageRefresh() {
        fadeElapsed = 0;
        refreshFading = true;
        refreshPulse.setStartDelay(refreshComplete ? REFRESH_COMPLETE_HOLD_MS : 0);
        refreshPulse.start();
    }

    void clearPageRefresh() {
        if (refreshProgress < 0) return;
        refreshSweepAnimation.cancel();
        refreshPulse.cancel();
        refreshProgress = -1;
        refreshFading = false;
        refreshComplete = false;
        invalidateSelf();
    }

    private int fadeAlpha(int duration) {
        return 255 * Math.max(0, duration - fadeElapsed) / duration;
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
        int primary = SereneChrome.tint(accent, Color.WHITE, .58f);
        int secondary = SereneChrome.tint(SereneChrome.tint(accent, secondaryAccent, .60f), Color.WHITE, .40f);
        core.setShader(new LinearGradient(bounds.left, bounds.top, bounds.right, bounds.bottom,
                primary, secondary, Shader.TileMode.CLAMP));
    }

    private boolean prepare(float progress, int color) {
        if (progress <= 0) return false;
        if (progress == renderedProgress && color == renderedColor) return true;

        float distance = measure.getLength() * progress;
        filled.rewind();
        if (!measure.getPosTan(distance, tip, null)) return false;
        if (progress == 1) filled.set(outline);
        else if (!measure.getSegment(0, distance, filled, true)) return false;

        float width = stroke.getStrokeWidth();
        int highlight = SereneChrome.tint(color, Color.WHITE, .16f);
        int tail = (color & 0x00ffffff) | (Math.round(Color.alpha(color) * .74f) << 24);
        stroke.setShader(new RadialGradient(tip[0], tip[1], width * 19f,
                new int[] {highlight, color, tail}, new float[] {0, .38f, 1},
                Shader.TileMode.CLAMP));
        renderedProgress = progress;
        renderedColor = color;
        return true;
    }

    private void drawGlow(Canvas canvas, Path path, int color, int opacity) {
        light.setColor(color);
        int strength = opacity * Color.alpha(color) / 255;
        float width = stroke.getStrokeWidth();
        // Overlap progressively narrower strokes for a soft falloff around the whole path.
        for (int i = 0; i < GLOW_OPACITIES.length; i++) {
            light.setStrokeWidth(width * (1 + GLOW_OPACITIES.length - i));
            light.setAlpha(GLOW_OPACITIES[i] * strength / 255);
            canvas.drawPath(path, light);
        }
    }

    private boolean drawLighting(Canvas canvas, int opacity) {
        int glowColor = SereneChrome.tint(accent, Color.WHITE, .18f);
        if (pulseGlowAlpha > 0) drawGlow(canvas, outline, glowColor, pulseGlowAlpha * opacity / 255);
        float pull = activePullProgress();
        float progress = pull > 0 ? Math.min(1, pull) : displayedProgress / 100f;
        if ((pull <= 0 && progress >= 1) || !prepare(progress, accent)) return false;
        int strength = pull > 0 ? Math.round(160 + 95 * pull) : 255;
        drawGlow(canvas, filled, glowColor, strength * opacity / 255);
        return true;
    }

    private void drawRefreshGlow(Canvas canvas, int opacity) {
        int strength = refreshFading ? fadeAlpha(REFRESH_FADE_MS) : 255;
        int glowOpacity = strength * opacity / 255;
        if (showRefreshBaseRing) {
            drawGlow(canvas, outline, SereneChrome.tint(accent, Color.WHITE, .18f), glowOpacity);
        }
        if (prepare(refreshProgress / 100f, refreshSweepColor)) {
            drawGlow(canvas, filled, refreshSweepColor, glowOpacity);
        }
    }

    private void drawRefreshStroke(Canvas canvas, Path path, int color, float coreHighlight, int opacity) {
        refreshStroke.setStrokeWidth(stroke.getStrokeWidth());
        refreshStroke.setColor(color);
        refreshStroke.setAlpha(opacity);
        canvas.drawPath(path, refreshStroke);

        refreshStroke.setStrokeWidth(core.getStrokeWidth());
        refreshStroke.setColor(SereneChrome.tint(color, Color.WHITE, coreHighlight));
        refreshStroke.setAlpha(opacity);
        canvas.drawPath(path, refreshStroke);
    }

    @Override public void draw(Canvas canvas) {
        if (refreshProgress >= 0) {
            drawRefreshGlow(canvas, alpha);
            int opacity = refreshFading ? fadeAlpha(STROKE_FADE_MS) * alpha / 255 : alpha;
            if (showRefreshBaseRing && opacity > 0 && refreshProgress < 100) {
                int paleAccent = SereneChrome.tint(accent, Color.WHITE, .48f);
                drawRefreshStroke(canvas, outline, paleAccent, .45f, opacity);
            }
            if (opacity > 0 && prepare(refreshProgress / 100f, refreshSweepColor)) {
                stroke.setAlpha(opacity);
                canvas.drawPath(filled, stroke);
                refreshStroke.setStrokeWidth(core.getStrokeWidth());
                refreshStroke.setColor(SereneChrome.tint(refreshSweepColor, Color.WHITE, .16f));
                refreshStroke.setAlpha(opacity);
                canvas.drawPath(filled, refreshStroke);
            }
            return;
        }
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
        int opacity = alpha * 4 / 5;
        if (refreshProgress >= 0) drawRefreshGlow(canvas, opacity);
        else drawLighting(canvas, opacity);
    }

    @Override public void setAlpha(int alpha) {
        this.alpha = alpha;
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter filter) {
        stroke.setColorFilter(filter);
        core.setColorFilter(filter);
        refreshStroke.setColorFilter(filter);
        light.setColorFilter(filter);
        invalidateSelf();
    }

    @Override public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
