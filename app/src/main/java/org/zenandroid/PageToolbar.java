package org.zenandroid;

import android.content.Context;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.LinearLayout;

final class PageToolbar extends LinearLayout {
    private final VerticalSwipe swipe;
    private final Runnable dismiss;
    private boolean swipeEnabled;
    private boolean dismissed;

    PageToolbar(Context context, boolean atTop, Runnable dismiss) {
        super(context);
        setGravity(Gravity.CENTER_VERTICAL);
        swipe = new VerticalSwipe(context, atTop);
        this.dismiss = dismiss;
    }

    void setSwipeEnabled(boolean enabled) {
        swipeEnabled = enabled;
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) dismissed = false;
        if (dismissed) return true;
        if (!swipeEnabled || !swipe.onTouch(event)) return super.dispatchTouchEvent(event);

        // Cancel the address field or button press before moving the toolbar.
        MotionEvent cancel = MotionEvent.obtain(event);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(cancel);
        cancel.recycle();
        dismissed = true;
        dismiss.run();
        return true;
    }

    static final class VerticalSwipe {
        private final int slop;
        private final float distance;
        private final int direction;
        private float startX, startY;
        private boolean tracking;

        VerticalSwipe(Context context, boolean upward) {
            slop = ViewConfiguration.get(context).getScaledTouchSlop();
            distance = Math.max(2 * slop, 24 * context.getResources().getDisplayMetrics().density);
            direction = upward ? -1 : 1;
        }

        boolean onTouch(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    startX = event.getRawX();
                    startY = event.getRawY();
                    tracking = true;
                }
                case MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    if (!tracking) return false;
                    float dx = Math.abs(event.getRawX() - startX);
                    float dy = (event.getRawY() - startY) * direction;
                    if (dy >= distance && dy > 1.5f * dx) {
                        tracking = false;
                        return true;
                    }
                    if (event.getActionMasked() == MotionEvent.ACTION_UP || dy < -slop || (dx > slop && dx > dy)) {
                        tracking = false;
                    }
                }
                default -> tracking = false;
            }
            return false;
        }
    }
}
