package org.zenandroid;

import android.content.Context;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;

final class SplitPaneLayout extends LinearLayout {
    interface Resize {
        void apply(float fraction, boolean finished);
    }

    private final PageView first;
    private final PageView second;
    private final LinearLayout handle;
    private final View grip;
    private final ZenChrome ui;
    private final Resize resize;
    private TabSplit split;
    private float dragOffset;

    SplitPaneLayout(Context context, ZenChrome ui, PageView first, PageView second, Resize resize) {
        super(context);
        this.ui = ui;
        this.first = first;
        this.second = second;
        this.resize = resize;
        handle = new LinearLayout(context);
        handle.setGravity(Gravity.CENTER);
        handle.setBackgroundColor(ui.resolve(ZenChrome.PANEL));
        handle.setContentDescription("Resize split");
        grip = new View(context);
        handle.addView(grip);
        handle.setOnTouchListener((view, event) -> drag(event));
        handle.setFocusable(true);
        handle.setAccessibilityDelegate(new AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,
                    android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.addAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
                info.addAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
            }

            @Override public boolean performAccessibilityAction(View host, int action, android.os.Bundle args) {
                if (split != null && (action == android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                        || action == android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) {
                    resize.apply(split.ratio() + (action == android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                            ? .05f : -.05f), true);
                    return true;
                }
                return super.performAccessibilityAction(host, action, args);
            }
        });
        addView(first);
        addView(handle);
        addView(second);
        configure(null, 0);
    }

    void configure(TabSplit value, int accent) {
        if (value == null && split == null && handle.getVisibility() == GONE) return;
        split = value;
        boolean stacked = value != null && value.stacked();
        setOrientation(stacked ? VERTICAL : HORIZONTAL);
        handle.setVisibility(value == null ? GONE : VISIBLE);
        second.setVisibility(value == null ? GONE : VISIBLE);
        grip.setBackground(ui.surface(accent, 2));
        grip.setLayoutParams(new LayoutParams(ui.dp(stacked ? 36 : 3), ui.dp(stacked ? 3 : 36)));
        handle.setLayoutParams(new LayoutParams(stacked ? -1 : ui.dp(22), stacked ? ui.dp(22) : -1));
        first.setLayoutParams(pane(stacked, value == null ? 1f : value.ratio()));
        second.setLayoutParams(pane(stacked, value == null ? 0f : 1f - value.ratio()));
    }

    private LayoutParams pane(boolean stacked, float weight) {
        return new LayoutParams(stacked ? -1 : 0, stacked ? 0 : -1, weight);
    }

    private boolean drag(MotionEvent event) {
        if (split == null) return false;
        int[] location = new int[2];
        getLocationOnScreen(location);
        boolean stacked = split.stacked();
        float axis = stacked ? event.getRawY() - location[1] : event.getRawX() - location[0];
        if (!stacked && getLayoutDirection() == LAYOUT_DIRECTION_RTL) axis = getWidth() - axis;
        float available = (stacked ? getHeight() : getWidth()) - ui.dp(22);
        if (available <= 0) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> dragOffset = axis - split.ratio() * available;
            case MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP ->
                    resize.apply((axis - dragOffset) / available, event.getActionMasked() == MotionEvent.ACTION_UP);
            case MotionEvent.ACTION_CANCEL -> resize.apply(split.ratio(), true);
        }
        return true;
    }
}
