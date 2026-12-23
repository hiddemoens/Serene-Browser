package org.zenandroid;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

final class SearchLoadOutline extends Drawable {
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path outline = new Path();
    private final Path filled = new Path();
    private final PathMeasure measure = new PathMeasure();
    private final ValueAnimator animation = new ValueAnimator();
    private int targetProgress = 100;
    private float displayedProgress = 100;
    private float pullProgress;
    private int loadColor;
    private int pullColor;
    private int alpha = 255;

    SearchLoadOutline(float width) {
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(width);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        animation.addUpdateListener(animator -> {
            displayedProgress = (float) animator.getAnimatedValue();
            invalidateSelf();
        });
    }

    void update(int progress, int color, boolean sameTab) {
        loadColor = color;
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

    void setPullProgress(float progress, int color) {
        pullProgress = progress;
        pullColor = color;
        invalidateSelf();
    }

    @Override protected void onBoundsChange(Rect bounds) {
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
    }

    @Override public void draw(Canvas canvas) {
        float progress = pullProgress > 0 ? pullProgress : displayedProgress / 100f;
        if (pullProgress == 0 && progress >= 1) return;
        int color = pullProgress > 0 ? pullColor : loadColor;
        stroke.setColor(color);
        stroke.setAlpha(Color.alpha(color) * alpha / 255);

        if (progress >= 1) {
            canvas.drawPath(outline, stroke);
        } else {
            filled.rewind();
            if (measure.getSegment(0, measure.getLength() * progress, filled, true)) {
                canvas.drawPath(filled, stroke);
            }
        }
    }

    @Override public void setAlpha(int alpha) {
        this.alpha = alpha;
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter filter) {
        stroke.setColorFilter(filter);
        invalidateSelf();
    }

    @Override public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
