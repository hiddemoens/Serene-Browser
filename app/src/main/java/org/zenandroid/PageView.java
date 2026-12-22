package org.zenandroid;

import android.content.Context;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.ImageView;

import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.PanZoomController;

/** Ask Gecko which scroller owns each gesture before allowing a page refresh. */
final class PageView extends GeckoView {
    private final int slop;
    private final float threshold;
    private final ImageView indicator;
    private final Runnable refresh;
    private float startX, startY;
    private int gesture;
    private boolean eligible, pulling;

    PageView(Context context, ZenChrome ui, ImageView indicator, Runnable refresh) {
        super(context);
        this.indicator = indicator;
        this.refresh = refresh;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        threshold = ui.dp(108);
    }

    static boolean canPull(int handled, int scrollable, int overscroll) {
        return handled != PanZoomController.INPUT_RESULT_HANDLED_CONTENT
                && handled != PanZoomController.INPUT_RESULT_IGNORED
                && (scrollable & PanZoomController.SCROLLABLE_FLAG_TOP) == 0
                && (overscroll & PanZoomController.OVERSCROLL_FLAG_VERTICAL) != 0;
    }

    void resetPull() {
        gesture++;
        pulling = eligible = false;
        indicator.setVisibility(GONE);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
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
        }
        if (pulling) {
            if (event.getPointerCount() > 1 || action == MotionEvent.ACTION_CANCEL) {
                resetPull();
            } else if (action == MotionEvent.ACTION_UP) {
                resetPull();
                if (dy >= threshold) refresh.run();
            } else {
                float amount = Math.max(0, Math.min(1, dy / threshold));
                indicator.setVisibility(VISIBLE);
                indicator.setTranslationY(threshold * (amount * .65f - .43f));
                indicator.setRotation(270 * (amount - 1));
                indicator.setAlpha(.4f + .6f * amount);
            }
            return true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) resetPull();
        return super.onTouchEvent(event);
    }
}
