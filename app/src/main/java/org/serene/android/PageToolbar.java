package org.serene.android;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Path;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewOutlineProvider;
import android.widget.LinearLayout;

final class PageToolbar extends LinearLayout {
    private final VerticalSwipe swipe;
    private final Runnable dismiss;
    private boolean swipeEnabled;
    private boolean dismissed;
    private final Path pillClip = new Path();
    private SearchLoadOutline searchOutline;

    PageToolbar(Context context, boolean atTop, Runnable dismiss) {
        super(context);
        setGravity(Gravity.CENTER_VERTICAL);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), view.getHeight() / 2f);
            }
        });
        swipe = new VerticalSwipe(context, atTop);
        this.dismiss = dismiss;
    }

    void setSearchOutline(SearchLoadOutline outline) {
        this.searchOutline = outline;
        invalidate();
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        pillClip.rewind();
        pillClip.addRoundRect(0, 0, width, height, height / 2f, height / 2f, Path.Direction.CW);
    }

    @Override public void draw(Canvas canvas) {
        int save = canvas.save();
        canvas.clipPath(pillClip);
        super.draw(canvas);
        canvas.restoreToCount(save);

        if (searchOutline != null) {
            save = canvas.save();
            canvas.clipOutPath(pillClip);
            searchOutline.drawSpill(canvas);
            canvas.restoreToCount(save);
        }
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
    static final class RevealSwipe {
        private static final long MAX_DURATION_MS = 1_000;

        private final int slop;
        private boolean tracking;
        private float minX, maxX;
        private float turnY, tipY, completedDistance;
        private int direction;

        RevealSwipe(Context context) {
            slop = ViewConfiguration.get(context).getScaledTouchSlop();
        }

        boolean onTouch(MotionEvent event, float requiredDistance) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    tracking = event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER;
                    minX = maxX = event.getX();
                    turnY = tipY = event.getY();
                    completedDistance = 0;
                    direction = 0;
                }
                case MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    if (!tracking || event.getEventTime() - event.getDownTime() > MAX_DURATION_MS) {
                        tracking = false;
                        return false;
                    }
                    for (int i = 0; i < event.getHistorySize(); i++) {
                        addSample(event.getHistoricalX(i), event.getHistoricalY(i));
                    }
                    addSample(event.getX(), event.getY());
                    float distance = completedDistance + Math.abs(tipY - turnY);
                    boolean reveal = distance > requiredDistance
                            && distance > 1.5f * (maxX - minX);
                    if (reveal || event.getActionMasked() == MotionEvent.ACTION_UP) tracking = false;
                    return reveal;
                }
                default -> tracking = false;
            }
            return false;
        }

        private void addSample(float x, float y) {
            minX = Math.min(minX, x);
            maxX = Math.max(maxX, x);
            float delta = y - tipY;
            if (direction == 0) {
                if (Math.abs(delta) < slop) return;
                direction = delta > 0 ? 1 : -1;
            } else if (delta * direction < 0) {
                // Commit a reversal only after it moves past touch slop.
                if (Math.abs(delta) < slop) return;
                completedDistance += Math.abs(tipY - turnY);
                turnY = tipY;
                direction = -direction;
            }
            tipY = y;
        }
    }

}
