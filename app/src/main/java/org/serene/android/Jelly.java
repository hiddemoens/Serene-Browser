package org.serene.android;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;
import android.widget.LinearLayout;

/** Shared motion and contours for surfaces that split or flow together. */
final class Jelly {
    private Jelly() {}

    // One spring controls the aperture, the bar width and the contents of the drop.
    static ValueAnimator spring(float from, float to) {
        var animation = ValueAnimator.ofFloat(from, to);
        if (from == to) return animation.setDuration(0);
        animation.setDuration(540);
        animation.setInterpolator(input -> {
            float position = from;
            float velocity = 0f;
            int steps = Math.round(input * 130f);
            for (int i = 0; i < steps; i++) {
                velocity += (520f * (to - position) - 39f * velocity) / 240f;
                if (position < .8f) velocity = Math.max(-4f, Math.min(4f, velocity));
                position += velocity / 240f;
            }
            return input == 1f ? 1f : Math.max(0f, Math.min(1f, (position - from) / (to - from)));
        });
        return animation;
    }

    static float smooth(float t) {
        t = Math.max(0f, Math.min(1f, t));
        return t * t * (3f - 2f * t);
    }

    static float union(float a, float b, float softness) {
        float overlap = Math.max(0f, softness - Math.abs(a - b));
        return Math.min(a, b) - overlap * overlap / (4f * softness);
    }

    // A damped release for surfaces stretched directly by a gesture.
    static float settle(float t) {
        return t == 1f ? 1f : 1f - (float) (Math.exp(-6 * t) * (Math.cos(10 * t) + .6 * Math.sin(10 * t)));
    }

    /** The first group is a single field. Each subsequent child separates at its own seam. */
    static final class Row extends LinearLayout {
        private final Path silhouette = new Path();
        private final RectF piece = new RectF();
        private final int grouped;
        private final float gap;
        private float progress;
        private float sourceWidth;
        private float sourceHeight;
        private boolean bottomOrigin;

        void popFromBottom() {
            bottomOrigin = true;
            setScaleX(.24f);
            setScaleY(.24f);
        }

        void morphFrom(View source) {
            sourceWidth = source.getWidth();
            sourceHeight = source.getHeight();
        }

        private ValueAnimator motion;

        Row(Context context, int grouped, float gap) {
            super(context);
            this.grouped = grouped;
            this.gap = gap;
            setGravity(android.view.Gravity.CENTER_VERTICAL);
        }

        void split(boolean open, Runnable finished) {
            if (motion != null) {
                motion.removeAllListeners();
                motion.cancel();
            }
            motion = spring(progress, open ? 1f : 0f);
            motion.addUpdateListener(frame -> {
                progress = (float) frame.getAnimatedValue();
                float reveal = smooth(progress / .65f);
                if (bottomOrigin) {
                    setPivotY(getHeight());
                    float rise = smooth(progress / .56f);
                    setScaleX(.24f + .76f * rise);
                    setScaleY(.24f + .76f * rise);
                    setTranslationY(getHeight() * .24f * (1f - rise));
                    reveal = smooth((progress - .35f) / .55f);
                } else if (sourceWidth > 0 && getWidth() > 0 && getHeight() > 0) {
                    setScaleX(1f + (sourceWidth / getWidth() - 1f) * (1f - reveal));
                    setScaleY(1f + (sourceHeight / getHeight() - 1f) * (1f - reveal));
                }
                if (!open) setAlpha(smooth(progress / .65f));
                for (int i = 0; i < getChildCount(); i++) {
                    View child = getChildAt(i);
                    child.setAlpha(open ? reveal : smooth((progress - .38f) / .55f));
                    child.setScaleX(.78f + .22f * reveal);
                    child.setScaleY(.78f + .22f * reveal);
                }
                invalidate();
            });
            motion.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) {
                    motion = null;
                    if (finished != null) finished.run();
                }
            });
            motion.start();
        }

        @Override public void draw(Canvas canvas) {
            if (getChildCount() < grouped) return;
            float separation = bottomOrigin ? smooth((progress - .42f) / .58f) : progress;
            float top = getPaddingTop(), bottom = getHeight() - getPaddingBottom();
            float radius = (bottom - top) / 2f;
            if (radius <= 0f) return;
            boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            int save = canvas.save();
            silhouette.rewind();
            float left = grouped == 1 ? getPaddingStart() : 0;
            float right = getWidth() - (grouped == 1 ? getPaddingEnd() : 0);
            float start = left;
            for (int i = grouped; i <= getChildCount(); i++) {
                float seam = right;
                if (i < getChildCount()) {
                    View before = getChildAt(i - 1), after = getChildAt(i);
                    seam = rtl ? getWidth() - (before.getLeft() + after.getRight()) / 2f
                            : (before.getRight() + after.getLeft()) / 2f;
                }
                float halfGap = gap * separation * .5f;
                float end = i == getChildCount() ? right : seam - halfGap;
                piece.set(start, top, end, bottom);
                float corner = Math.min(radius, piece.width() / 2f);
                silhouette.addRoundRect(piece, corner, corner, Path.Direction.CW);
                if (i < getChildCount() && separation < .98f) {
                    float waist = radius * (1f - smooth(separation / .98f));
                    float mid = top + radius;
                    float reach = Math.min(radius, (end - start) * .5f) + halfGap;
                    float shoulder = mid - radius;
                    silhouette.moveTo(seam - reach, shoulder);
                    silhouette.cubicTo(seam - halfGap, shoulder, seam - halfGap, mid - waist, seam, mid - waist);
                    silhouette.cubicTo(seam + halfGap, mid - waist, seam + halfGap, shoulder, seam + reach, shoulder);
                    silhouette.lineTo(seam + reach, bottom);
                    silhouette.cubicTo(seam + halfGap, bottom, seam + halfGap, mid + waist, seam, mid + waist);
                    silhouette.cubicTo(seam - halfGap, mid + waist, seam - halfGap, bottom, seam - reach, bottom);
                    silhouette.close();
                }
                start = seam + halfGap;
            }
            if (rtl) canvas.scale(-1, 1, getWidth() * .5f, 0);
            canvas.clipPath(silhouette);
            if (rtl) canvas.scale(-1, 1, getWidth() * .5f, 0);
            super.draw(canvas);
            canvas.restoreToCount(save);
        }
    }
}
