package org.serene.android;

import android.animation.ValueAnimator;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.Animation;
import android.view.animation.Transformation;

import androidx.core.view.OneShotPreDrawListener;

import java.util.HashMap;
import java.util.Map;

/** Move the painted rows while keeping Android's drag hit rectangles stationary. */
final class TabGap {
    private View anchor;
    private boolean after;

    private static final class Shift extends Animation {
        float offset, scale;

        Shift(View row, float from, float size, float to, float squeeze, long duration) {
            offset = from;
            scale = size;
            setDuration(duration);
            setFillAfter(to != 0f);
            setInterpolator(Jelly::settle);
            row.startAnimation(this);
            this.from = from;
            this.size = size;
            this.to = to;
            this.squeeze = squeeze;
            center = row.getHeight() / 2f;
        }

        private final float from, size, to, squeeze, center;

        @Override protected void applyTransformation(float t, Transformation out) {
            offset = from + (to - from) * t;
            scale = size + (squeeze - size) * t;
            out.getMatrix().setScale(1f, scale, 0, center);
            out.getMatrix().postTranslate(0, offset);
        }
    }

    void lift(View source) {
        if (!(source.getParent() instanceof android.widget.LinearLayout list)
                || list.getOrientation() != android.widget.LinearLayout.VERTICAL) return;
        // Android has already captured its drag shadow. Remove only the layout slot,
        // keeping the measured card available for the eventual landing animation.
        settle(list, source);
        source.setVisibility(View.GONE);
    }

    void show(View row, boolean below) {
        if (!ValueAnimator.areAnimatorsEnabled() || (anchor == row && after == below)) return;
        if (anchor != null && anchor.getParent() != row.getParent()) clear(anchor);
        anchor = row;
        after = below;
        spread((ViewGroup) row.getParent(), row.getTop() + (below ? row.getHeight() : 0));
    }

    void clear(View row) {
        if (row != anchor || row == null) return;
        anchor = null;
        if (row.getParent() instanceof ViewGroup parent) spread(parent, 0);
    }

    private void spread(ViewGroup parent, int seam) {
        for (int i = 0; i < parent.getChildCount(); i++) {
            View row = parent.getChildAt(i);
            if (row.getVisibility() == View.GONE) continue;
            if (!(row.getTag() instanceof Tab || row.getTag() instanceof WorkspaceStore.Shortcut)) continue;
            int h = row.getHeight();
            if (h == 0) continue;
            float distance = row.getTop() + h / 2f - seam;
            float weight = anchor == null ? 0f : Math.max(0f, 1.25f - Math.abs(distance) / (2f * h));
            Shift old = row.getAnimation() instanceof Shift shift ? shift : null;
            if (weight == 0 && old == null) continue;
            new Shift(row, old == null ? 0 : old.offset, old == null ? 1 : old.scale,
                    Math.signum(distance) * h * .16f * weight, 1f - .16f * weight, 290);
        }
    }

    private record Position(float y, float scale) {}

    void settle(ViewGroup host, View source) {
        if (!ValueAnimator.areAnimatorsEnabled()) {
            clear(anchor);
            return;
        }
        Map<Object, Position> rows = new HashMap<>();
        capture(host, source, rows);
        clear(anchor);
        OneShotPreDrawListener.add(host, () -> {
            int[] location = new int[2];
            rows.forEach((key, before) -> {
                View row = host.findViewWithTag(key);
                if (row == null || !row.isShown()) return;
                row.getLocationInWindow(location);
                float delta = before.y - location[1];
                if (delta == 0 && before.scale == 1f) return;
                new Shift(row, delta, before.scale, 0, 1, 430);
            });
        });
    }

    private void capture(View view, View source, Map<Object, Position> rows) {
        if (view == source || view.getVisibility() != View.VISIBLE) return;
        if (view.getTag() instanceof Tab || view.getTag() instanceof WorkspaceStore.Shortcut) {
            if (view.getParent() instanceof EssentialGrid || !view.getGlobalVisibleRect(new android.graphics.Rect())) return;
            int[] position = new int[2];
            view.getLocationInWindow(position);
            Shift shift = view.getAnimation() instanceof Shift s ? s : null;
            rows.put(view.getTag(), new Position(position[1] + (shift == null ? 0 : shift.offset),
                    shift == null ? 1 : shift.scale));
        } else if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) capture(group.getChildAt(i), source, rows);
        }
    }
}
