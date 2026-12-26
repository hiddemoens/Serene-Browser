package org.serene.android;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.PointF;
import android.view.Gravity;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;

final class DownloadMotion {
    private DownloadMotion() {}

    static void fly(FrameLayout page, PageToolbar toolbar, View target, View icon, int size,
                    PointF tap, SereneChrome ui, Runnable onLanding) {
        int[] pagePosition = new int[2];
        int[] destination = new int[2];
        page.getLocationOnScreen(pagePosition);
        toolbar.getLocationOnScreen(destination);
        float startX = (tap == null ? destination[0] + toolbar.getWidth() * .72f : tap.x)
                - pagePosition[0] - size / 2f;
        float startY = (tap == null ? destination[1] + toolbar.getHeight() * .5f : tap.y)
                - pagePosition[1] - size / 2f;
        target.getLocationOnScreen(destination);
        float targetX = destination[0] - pagePosition[0] + (target.getWidth() - size) / 2f;
        float direction = targetX < startX ? -1f : 1f;
        float lift = startY < ui.dp(92) ? 1f : -1f;
        float firstX = clamp(startX - direction * ui.dp(32), 0, page.getWidth() - size);
        float firstY = clamp(startY + lift * ui.dp(128), 0, page.getHeight() - size);

        page.addView(icon, new FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.LEFT));
        icon.setTranslationX(startX);
        icon.setTranslationY(startY);
        icon.setScaleX(.76f);
        icon.setScaleY(.76f);
        var flight = ValueAnimator.ofFloat(0f, 1f);
        flight.setDuration(690);
        flight.setInterpolator(new PathInterpolator(.42f, .02f, .33f, 1f));
        flight.addUpdateListener(animation -> {
            if (!target.isShown() || target.getWindowVisibility() != View.VISIBLE) {
                animation.cancel();
                return;
            }
            float t = (float) animation.getAnimatedValue();
            page.getLocationOnScreen(pagePosition);
            target.getLocationOnScreen(destination);
            float endX = destination[0] - pagePosition[0] + (target.getWidth() - size) / 2f;
            float endY = destination[1] - pagePosition[1] + (target.getHeight() - size) / 2f;
            float secondX = clamp(endX + direction * ui.dp(78), 0, page.getWidth() - size);
            float secondY = clamp(endY + (endY >= startY ? -1f : 1f) * ui.dp(144),
                    0, page.getHeight() - size);
            float swing = (float) Math.sin(Math.PI * t);
            float bounce = (float) Math.sin(2 * Math.PI * t);
            float scale = .76f + .43f * swing - .18f * t;
            icon.setTranslationX(cubic(startX, firstX, secondX, endX, t));
            icon.setTranslationY(cubic(startY, firstY, secondY, endY, t));
            icon.setRotation(direction * (-40f * swing + 20f * bounce));
            icon.setScaleX(scale);
            icon.setScaleY(scale);
            icon.setAlpha(clamp((1f - t) / .12f, 0, 1));
        });
        flight.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                page.removeView(icon);
                if (flight.getAnimatedFraction() == 1f) onLanding.run();
            }
        });
        flight.start();
    }

    static ValueAnimator slideBehind(PageToolbar toolbar, View bubble) {
        var pill = toolbar.pillBounds();
        float startX = bubble.getTranslationX();
        float startY = bubble.getTranslationY();
        float startZ = bubble.getTranslationZ();
        float bubbleX = bubble.getX() + bubble.getWidth() / 2f;
        float bubbleY = bubble.getY() + bubble.getHeight() / 2f;
        float radius = PillShape.radius(pill.width(), pill.height());
        float sinkX = toolbar.getX() + clamp(bubbleX - toolbar.getX(), pill.left + radius, pill.right - radius);
        float sinkY = toolbar.getY() + pill.exactCenterY();
        float distanceX = sinkX - bubbleX;
        float distanceY = sinkY - bubbleY;
        float bounce = bubble.getHeight() * .14f / Math.max(1f, (float) Math.hypot(distanceX, distanceY));
        float bounceEnd = .28f;
        var glide = new PathInterpolator(.32f, 0f, .22f, 1f);

        var slide = ValueAnimator.ofFloat(0f, 1f);
        slide.setDuration(420);
        slide.setInterpolator(new LinearInterpolator());
        slide.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationStart(Animator animation) {
                bubble.setZ(toolbar.getZ() - 1f);
            }

            @Override public void onAnimationEnd(Animator animation) {
                reset(bubble);
                bubble.setTranslationZ(startZ);
            }
        });
        slide.addUpdateListener(animation -> {
            float time = (float) animation.getAnimatedValue();
            float rise = Math.min(1f, time / bounceEnd);
            float travel = glide.getInterpolation(Math.max(0f, (time - bounceEnd) / (1f - bounceEnd)));
            float lift = (.5f - .5f * (float) Math.cos(Math.PI * rise)) * (1f - travel);
            float scale = 1f + .05f * lift - .22f * travel;
            bubble.setTranslationX(startX + distanceX * (travel - bounce * lift));
            bubble.setTranslationY(startY + distanceY * (travel - bounce * lift));
            bubble.setScaleX(scale);
            bubble.setScaleY(scale);
        });
        return slide;
    }

    static ValueAnimator collapse(View bubble) {
        var collapse = ValueAnimator.ofFloat(1f, 0f);
        collapse.setDuration(220);
        collapse.addUpdateListener(animation -> {
            float fraction = (float) animation.getAnimatedValue();
            bubble.setScaleX(.65f + .35f * fraction);
            bubble.setScaleY(.65f + .35f * fraction);
            bubble.setAlpha(fraction);
        });
        collapse.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                reset(bubble);
            }
        });
        return collapse;
    }

    private static void reset(View bubble) {
        bubble.setTranslationX(0);
        bubble.setTranslationY(0);
        bubble.setScaleX(1);
        bubble.setScaleY(1);
        bubble.setAlpha(1);
    }

    private static float cubic(float start, float first, float second, float end, float t) {
        float rest = 1 - t;
        return rest * rest * rest * start + 3 * rest * rest * t * first
                + 3 * rest * t * t * second + t * t * t * end;
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
