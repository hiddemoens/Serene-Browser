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
            if (bottomOrigin) {
                // Use elapsed time for each phase. A spring front-loads the whole split.
                motion = ValueAnimator.ofFloat(progress, open ? 1f : 0f);
                motion.setDuration(open ? 460 : Math.round(280 * progress));
                motion.setInterpolator(new android.view.animation.LinearInterpolator());
            } else motion = spring(progress, open ? 1f : 0f);
            motion.addUpdateListener(frame -> {
                progress = (float) frame.getAnimatedValue();
                float reveal = smooth(progress / .65f);
                if (bottomOrigin) {
                    reveal = smooth((progress - .44f) / .34f);
                } else if (sourceWidth > 0 && getWidth() > 0 && getHeight() > 0) {
                    setScaleX(1f + (sourceWidth / getWidth() - 1f) * (1f - reveal));
                    setScaleY(1f + (sourceHeight / getHeight() - 1f) * (1f - reveal));
                }
                if (!open && !bottomOrigin) setAlpha(smooth(progress / .65f));
                for (int i = 0; i < getChildCount(); i++) {
                    View child = getChildAt(i);
                    child.setAlpha(bottomOrigin || open ? reveal : smooth((progress - .38f) / .55f));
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
            float separation = bottomOrigin ? smooth((progress - .52f) / .36f) : progress;
            float top = getPaddingTop(), bottom = getHeight() - getPaddingBottom();
            float radius = (bottom - top) / 2f;
            if (radius <= 0f) return;
            boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            int save = canvas.save();
            silhouette.rewind();
            float left = grouped == 1 ? getPaddingStart() : 0;
            float right = getWidth() - (grouped == 1 ? getPaddingEnd() : 0);
            if (bottomOrigin) {
                // Animate the drawing only so the drop targets stay in place.
                float rise = smooth(progress / .32f);
                float spread = smooth((progress - .16f) / .40f);
                float bounce = (float) Math.sin(Math.PI * smooth((progress - .66f) / .34f));
                float center = getWidth() * .5f;
                float inset = (right - left) * .5f;
                float half = radius * (.42f + .58f * rise);
                float mid = getHeight() + radius * .42f - (getPaddingBottom() + radius * 1.42f) * rise;
                float width = half + (inset - half) * spread;
                half *= 1f + .10f * bounce;
                top = mid - half;
                bottom = mid + half;
                radius = half;
                left = center - width;
                right = center + width;
                if (separation == 0f) {
                    silhouette.addRoundRect(left, top, right, bottom, radius, radius, Path.Direction.CW);
                    canvas.clipPath(silhouette);
                    super.draw(canvas);
                    canvas.restoreToCount(save);
                    return;
                }
            }
            float start = left;
            for (int i = grouped; i <= getChildCount(); i++) {
                float seam = right;
                if (i < getChildCount()) {
                    View before = getChildAt(i - 1), after = getChildAt(i);
                    seam = rtl ? getWidth() - (before.getLeft() + after.getRight()) / 2f
                            : (before.getRight() + after.getLeft()) / 2f;
                }
                float halfGap = gap * separation * .5f * (bottomOrigin ? 1f + .6f * (1f - smooth((progress - .88f) / .12f)) : 1f);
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
