package org.serene.android;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PointF;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.TextureView;
import android.view.ViewConfiguration;

import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.PanZoomController;

import java.util.Arrays;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleConsumer;
import java.util.function.DoublePredicate;

/** Ask Gecko which scroller owns each gesture before allowing a page refresh. */
final class PageView extends GeckoView {
    private final int slop;
    private final float threshold;
    private final BrowserHaptics haptics;
    private final DoubleConsumer pullProgress;
    private final DoublePredicate showToolbarForRefresh;
    private final BooleanSupplier canRefresh;
    private final Runnable refresh;
    private float startX, startY, refreshStartY;
    private int gesture;
    private boolean eligible, pulling, waitingForToolbar, refreshTickPlayed;
    private boolean fullscreen;
    private boolean trackingTap;
    private float tapX, tapY;
    private long pressTime;
    private PointF lastTap;
    private long lastTapTime;
    private GeckoSession lastTapSession;

    PageView(Context context, SereneChrome ui, DoubleConsumer pullProgress,
             DoublePredicate showToolbarForRefresh, BooleanSupplier canRefresh, Runnable refresh) {
        super(context);
        haptics = ui.haptics;
        this.pullProgress = pullProgress;
        this.showToolbarForRefresh = showToolbarForRefresh;
        this.canRefresh = canRefresh;
        this.refresh = refresh;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        threshold = Math.max(1, ui.dp(108) - slop * 2);
    }

    static boolean canPull(int handled, int scrollable, int overscroll) {
        return handled != PanZoomController.INPUT_RESULT_HANDLED_CONTENT
                && handled != PanZoomController.INPUT_RESULT_IGNORED
                && (scrollable & PanZoomController.SCROLLABLE_FLAG_TOP) == 0
                && (overscroll & PanZoomController.OVERSCROLL_FLAG_VERTICAL) != 0;
    }

    void resetPull() {
        gesture++;
        if (pulling) pullProgress.accept(0);
        pulling = eligible = waitingForToolbar = refreshTickPlayed = false;
    }

    void setFullscreen(boolean fullscreen) {
        this.fullscreen = fullscreen;
        resetPull();
    }

    Integer topEdgeColor() {
        Bitmap sample = captureViewport(15, 32);
        if (sample == null) return null;
        try {
            return topEdgeColor(sample);
        } finally {
            sample.recycle();
        }
    }

    Bitmap captureViewport(int width, int height) {
        for (int i = 0; i < getChildCount(); i++) {
            if (getChildAt(i) instanceof TextureView texture && texture.isAvailable()) {
                return texture.getBitmap(width, height);
            }
        }
        return null;
    }

    void invalidateSurface() {
        postInvalidateOnAnimation();
        for (int i = 0; i < getChildCount(); i++) {
            if (getChildAt(i) instanceof TextureView texture) texture.postInvalidateOnAnimation();
        }
    }

    boolean hasBlankSurface() {
        Bitmap sample = captureViewport(32, 48);
        if (sample == null) return true;
        try {
            for (int y = 0; y < sample.getHeight(); y++) {
                for (int x = 0; x < sample.getWidth(); x++) {
                    if ((sample.getPixel(x, y) & 0x00ffffff) != 0) return false;
                }
            }
            return true;
        } finally {
            sample.recycle();
        }
    }

    static Integer topEdgeColor(Bitmap sample) {
        // A median suppresses small highlights like text and icons in the page header.
        int width = sample.getWidth();
        int[] red = new int[width];
        int[] green = new int[width];
        int[] blue = new int[width];
        int count = 0;
        for (int x = 0; x < width; x++) {
            int pixel = sample.getPixel(x, 0);
            if (Color.alpha(pixel) != 255) continue;
            red[count] = Color.red(pixel);
            green[count] = Color.green(pixel);
            blue[count++] = Color.blue(pixel);
        }
        if (count < (width + 1) / 2) return null;
        Arrays.sort(red, 0, count);
        Arrays.sort(green, 0, count);
        Arrays.sort(blue, 0, count);
        return Color.rgb(red[count / 2], green[count / 2], blue[count / 2]);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        trackTap(event);
        if (fullscreen) return super.onTouchEvent(event);
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            resetPull();
            final int id = gesture;
            startX = event.getX();
            startY = event.getY();
            onTouchEventForDetailResult(event).accept(detail -> {
                if (id == gesture && detail != null) eligible = canPull(detail.handledResult(),
                        detail.scrollableDirections(), detail.overscrollDirections());
            }, ignored -> {});
            return true;
        }
        float dy = event.getY() - startY;
        float dx = Math.abs(event.getX() - startX);
        if (!pulling && (event.getPointerCount() > 1 || dy < -slop || (dx > slop && dx > dy))) {
            resetPull();
        }
        if (action == MotionEvent.ACTION_MOVE && eligible && !pulling && dy > slop * 2 && dy > 1.5f * dx) {
            MotionEvent cancel = MotionEvent.obtain(event);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.onTouchEvent(cancel);
            cancel.recycle();
            pulling = true;
            waitingForToolbar = !showToolbarForRefresh.test(dy);
            refreshStartY = startY + slop * 2;
        }
        if (pulling) {
            if (event.getPointerCount() > 1 || action == MotionEvent.ACTION_CANCEL) {
                resetPull();
            } else if (action == MotionEvent.ACTION_UP) {
                boolean charged = !waitingForToolbar && event.getY() - refreshStartY >= threshold;
                resetPull();
                if (charged && canRefresh.getAsBoolean()) refresh.run();
            } else if (waitingForToolbar) {
                if (showToolbarForRefresh.test(dy)) {
                    waitingForToolbar = false;
                    refreshStartY = event.getY();
                }
            } else {
                float distance = event.getY() - refreshStartY;
                pullProgress.accept(Math.max(0, Math.min(1, distance / threshold)));
                if (action == MotionEvent.ACTION_MOVE && distance >= threshold
                        && !refreshTickPlayed && canRefresh.getAsBoolean()) {
                    refreshTickPlayed = true;
                    haptics.play(this);
                }
            }
            return true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) resetPull();
        return super.onTouchEvent(event);
    }

    private void trackTap(MotionEvent event) {
        float x = event.getRawX();
        float y = event.getRawY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                trackingTap = true;
                lastTap = null;
                pressTime = event.getEventTime();
                tapX = x;
                tapY = y;
            }
            case MotionEvent.ACTION_MOVE -> {
                if (Math.hypot(x - tapX, y - tapY) > slop) trackingTap = false;
            }
            case MotionEvent.ACTION_UP -> {
                if (trackingTap && Math.hypot(x - tapX, y - tapY) <= slop
                        && event.getEventTime() - event.getDownTime() < ViewConfiguration.getLongPressTimeout()) {
                    lastTap = new PointF(x, y);
                    lastTapTime = event.getEventTime();
                    lastTapSession = getSession();
                }
                trackingTap = false;
            }
            default -> trackingTap = false;
        }
    }

    PointF previewOrigin() {
        // Long presses can stay in the context menu before Preview link is chosen.
        return pressTime > 0 && SystemClock.uptimeMillis() - pressTime < 15000 ? new PointF(tapX, tapY) : null;
    }

    PointF takeRecentTap(GeckoSession session) {
        if (lastTapSession != session) return null;
        PointF tap = SystemClock.uptimeMillis() - lastTapTime <= 1000 ? lastTap : null;
        lastTap = null;
        lastTapSession = null;
        return tap;
    }
}
