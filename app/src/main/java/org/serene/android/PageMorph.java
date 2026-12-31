package org.serene.android;

import android.graphics.Rect;
import android.graphics.RectF;

/** One contour for lifting a Space item into a page and dropping it back. */
final class PageMorph {
    static final int DURATION_MS = 500;
    final RectF frame = new RectF();
    float corner, pageAlpha;

    private static float pulse(float t) {
        return t <= 0 || t >= 1 ? 0 : (float) Math.sin(Math.PI * t);
    }

    void update(Rect tile, Rect page, float radius, float density, float time, boolean returning) {
        float p = returning ? 1 - time : time;
        float travel = Jelly.smooth((p - .12f) / .77f);
        float stretch = pulse(travel);
        float phase = (p - .22f) / .105f;
        float pop = (float) Math.exp(-phase * phase) * pulse(p) * 1.5f;
        float width = tile.width() + (page.width() - tile.width()) * Jelly.smooth((p - .13f) / .59f);
        float height = tile.height() + (page.height() - tile.height()) * Jelly.smooth((p - .23f) / .65f);
        width = width * (1 - .075f * stretch) + tile.width() * .07f * pop;
        height += tile.height() * .34f * pop;
        float lift = 17 * pop + 13 * stretch;
        if (returning) {
            float impact = pulse((time - .79f) / .105f);
            float bounce = pulse((time - .895f) / .105f);
            width += tile.width() * (.047f * impact - .018f * bounce);
            height += tile.height() * (-.19f * impact + .085f * bounce);
            lift += -6 * impact + 3 * bounce;
        } else {
            width -= density * 7 * pulse((p - .73f) / .26f);
            height -= density * 5 * pulse((p - .89f) / .11f);
        }
        float x = tile.exactCenterX() + (page.exactCenterX() - tile.exactCenterX()) * travel;
        float y = tile.exactCenterY() + (page.exactCenterY() - tile.exactCenterY()) * travel - density * lift;
        frame.set(x - width / 2, y - height / 2, x + width / 2, y + height / 2);
        corner = radius * (1 - travel) + density * 38 * stretch;
        pageAlpha = Jelly.smooth((p - .23f) / .32f);
    }
}
