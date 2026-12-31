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

    static float sidebarOffset(float t, float inset, float diameter) {
        float emerge = smooth(t / .28f);
        float dock = 1f - smooth((t - .89f) / .11f);
        return -inset * dock - diameter * (1f - emerge);
    }

    static float sidebarContentAlpha(float t) {
        return smooth((t - .69f) / .29f);
    }

    static float sidebarBounds(RectF panel, float w, float h, float fingerY, float t, float d, float corner) {
        float expand = Jelly.smooth((t - .16f) / .77f);
        float tall = Jelly.smooth((t - .3f) / .7f);
        float center = Math.max(d, Math.min(h - d, fingerY));
        float pull = 4f * expand * (1f - expand);
        float left = d * .24f * pull * (1f - expand);
        panel.set(left, (center - d/2) * (1f - tall),
                left + d + (w - d) * expand, h - (h - center - d/2) * (1f - tall));
        // Stay almost circular while the bead grows, relaxing only as the panel docks.
        float round = 1f - Jelly.smooth((t - .52f) / .46f);
        float cap = .5f * Math.min(panel.width(), panel.height());
        float resting = Math.min(cap, corner);
        return resting + (cap - resting) * round;
    }

    static void traceSidebar(Path liquid, RectF panel, float r, float center, float d, float edge, float t) {
        float left = panel.left, top = panel.top, bottom = panel.bottom;
        liquid.rewind();
        liquid.addRoundRect(panel, r, r, Path.Direction.CW);

        // Add the tether with the same winding. Its shoulders overlap the surface
        // inside the straight edge, leaving all four corner arcs independent.
        float neck = 1f - Jelly.smooth((t - .72f) / .27f);
        if (neck > 0f && edge < left) {
            float shoulder = Math.min(d * 1.15f, (bottom - top) * .32f) * neck;
            float anchor = Math.max(top + shoulder, Math.min(bottom - shoulder, center));
            float waist = shoulder * .5f;
            float join = (edge + left) * .5f;
            float inside = left + r;
            liquid.moveTo(inside, anchor + shoulder);
            liquid.cubicTo(left, anchor + shoulder, left, anchor + waist, join, anchor + waist);
            liquid.cubicTo(edge, anchor + waist, edge, anchor + shoulder, edge, anchor + shoulder);
            liquid.lineTo(edge, anchor - shoulder);
            liquid.cubicTo(edge, anchor - shoulder, edge, anchor - waist, join, anchor - waist);
            liquid.cubicTo(left, anchor - waist, left, anchor - shoulder, inside, anchor - shoulder);
            liquid.close();
        }
    }

    static float union(float a, float b, float softness) {
        float overlap = Math.max(0f, softness - Math.abs(a - b));
        return Math.min(a, b) - overlap * overlap / (4f * softness);
    }

    // Sample the same smooth distance union as the toolbar dock along either axis.
    // A zero source radius represents a straight panel edge.
    static void bridge(Path path, float x, float y, float endX, float endY,
                       float startRadius, float endRadius, float progress) {
        float length = (float) Math.hypot(endX - x, endY - y);
        if (length < 1 || endRadius < 1) return;
        float dx = (endX - x) / length, dy = (endY - y) / length;
        float reach = Math.max(startRadius, endRadius);
        float neck = smooth(progress / .52f);
        float blend = Math.max(.01f, reach * .57f * neck);
        int steps = (int) Math.ceil(length / 1.5f);
        for (int side = -1; side <= 1; side += 2) {
            for (int i = 0; i <= steps; i++) {
                float u = length * (side < 0 ? i : steps - i) / steps;
                float low = 0, high = reach * 1.45f;
                for (int j = 0; j < 9; j++) {
                    float v = (low + high) / 2;
                    float a = startRadius == 0 ? u : (float) Math.sqrt(u*u + v*v) - startRadius;
                    float b = (float) Math.sqrt((length-u)*(length-u) + v*v) - endRadius;
                    float field = union(a, b, blend);
                    if (union(field, v - endRadius * .72f * neck, blend) < 0) low = v;
                    else high = v;
                }
                float px = x + dx * u - dy * side * low;
                float py = y + dy * u + dx * side * low;
                if (side == -1 && i == 0) path.moveTo(px, py);
                else path.lineTo(px, py);
            }
        }
        path.close();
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
                if (sourceWidth > 0 && getWidth() > 0 && getHeight() > 0) {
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
                float halfGap = gap * progress * .5f;
                float end = i == getChildCount() ? right : seam - halfGap;
                piece.set(start, top, end, bottom);
                float corner = Math.min(radius, piece.width() / 2f);
                silhouette.addRoundRect(piece, corner, corner, Path.Direction.CW);
                if (i < getChildCount() && progress < .98f) {
                    float waist = radius * (1f - smooth(progress / .98f));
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
