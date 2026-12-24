package org.serene.android;

import android.graphics.Path;
import android.graphics.RectF;

final class PillShape {
    private PillShape() {}

    static float radius(float width, float height) {
        return Math.min(width, height) / 2f;
    }

    static void setPath(Path path, RectF bounds, float inset) {
        path.rewind();
        float left = bounds.left + inset;
        float top = bounds.top + inset;
        float right = bounds.right - inset;
        float bottom = bounds.bottom - inset;
        if (right <= left || bottom <= top) return;

        float diameter = 2 * radius(right - left, bottom - top);
        // Start at the top center so progress can sweep clockwise from the middle.
        path.moveTo(bounds.centerX(), top);
        path.arcTo(right - diameter, top, right, top + diameter, 270, 90, false);
        path.arcTo(right - diameter, bottom - diameter, right, bottom, 0, 90, false);
        path.arcTo(left, bottom - diameter, left + diameter, bottom, 90, 90, false);
        path.arcTo(left, top, left + diameter, top + diameter, 180, 90, false);
        path.close();
    }
}
