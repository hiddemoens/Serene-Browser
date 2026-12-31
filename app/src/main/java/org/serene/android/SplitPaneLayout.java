package org.serene.android;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;

import org.mozilla.geckoview.CompositorController;

import java.util.function.Consumer;

final class SplitPaneLayout extends LinearLayout {
    interface Resize {
        void apply(float fraction, boolean finished);
    }

    private final PageView first;
    private final PageView second;
    private final View handle;
    private Drawable grip;
    private int gripAccent;
    private final int lineThickness;
    private final int gripThickness;
    private final int gripLength;
    private final int touchRadius;
    private final SereneChrome ui;
    private final Resize resize;
    private final Consumer<Boolean> resizeGesture;
    private TabSplit split;
    private float dragOffset;
    private float pendingRatio;
    private boolean resizePosted;
    private record ClearColor(CompositorController compositor, int original) {
        void restore() {
            compositor.setClearColor(original);
        }
    }

    private ClearColor firstClearColor;
    private ClearColor secondClearColor;
    private final Runnable restoreClearColors = this::restoreClearColors;
    private final Runnable applyPendingResize = () -> {
        resizePosted = false;
        applyResize(pendingRatio, false);
    };

    SplitPaneLayout(Context context, SereneChrome ui, PageView first, PageView second, Resize resize,
                    Consumer<Boolean> resizeGesture) {
        super(context);
        this.ui = ui;
        this.first = first;
        this.second = second;
        this.resize = resize;
        this.resizeGesture = resizeGesture;
        lineThickness = ui.dp(2);
        gripThickness = ui.dp(5);
        gripLength = ui.dp(36);
        touchRadius = ui.dp(24);
        handle = new View(context);
        handle.setBackgroundColor(ui.resolve(SereneChrome.PANEL));
        handle.setContentDescription("Resize split");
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

    private boolean previewingSplit;

    // Reserve the incoming pane's space without attaching its session until handoff.
    void previewSplit(boolean sideBySide, float progress, boolean resize, boolean settle) {
        if (split != null || progress <= 0) return;
        if (!previewingSplit) {
            restoreClearColors();
            firstClearColor = matchCompositorClearColor(first);
            previewingSplit = true;
        }
        int extent = sideBySide ? getWidth() : getHeight();
        int total = extent - (extent - lineThickness) / 2;
        int reserved = Math.round(total * progress);
        LayoutParams params = (LayoutParams) first.getLayoutParams();
        int committed = sideBySide ? params.getMarginEnd() : params.bottomMargin;
        int target = settle ? total : reserved;
        if (resize && committed != target) {
            committed = target;
            params.setMarginEnd(sideBySide ? committed : 0);
            params.bottomMargin = sideBySide ? 0 : committed;
            first.setLayoutParams(params);
        }
        // Keep the outside edge anchored while scaling around the default center pivot.
        float scale = (extent - reserved) / (float) Math.max(1, extent - committed);
        float shift = (committed - reserved) / 2f;
        first.setScaleX(sideBySide ? scale : 1);
        first.setScaleY(sideBySide ? 1 : scale);
        first.setTranslationX(sideBySide ? (getLayoutDirection() == LAYOUT_DIRECTION_RTL ? -shift : shift) : 0);
        first.setTranslationY(sideBySide ? 0 : shift);
    }

    void finishSplitPreview() {
        if (!previewingSplit) return;
        previewingSplit = false;
        first.setScaleX(1);
        first.setScaleY(1);
        first.setTranslationX(0);
        first.setTranslationY(0);
        first.setLayoutParams(pane(false, 1f));
        restoreClearColors();
    }

    void configure(TabSplit value, int accent) {
        if (value != null) finishSplitPreview();
        if (value == null && split == null && handle.getVisibility() == GONE) return;
        boolean stacked = value != null && value.stacked();
        boolean wasStacked = split != null && split.stacked();
        boolean modeChanged = stacked != wasStacked || (value == null) != (split == null)
                || grip == null;
        if (value == null || split == null || !value.id().equals(split.id()) || stacked != wasStacked) {
            cancelPendingResize();
            restoreClearColors();
        }
        split = value;
        if (modeChanged) {
            setOrientation(stacked ? VERTICAL : HORIZONTAL);
            handle.setVisibility(value == null ? GONE : VISIBLE);
            second.setVisibility(value == null ? GONE : VISIBLE);
            handle.setLayoutParams(new LayoutParams(stacked ? -1 : lineThickness, stacked ? lineThickness : -1));
        }
        if (grip == null || gripAccent != accent) {
            gripAccent = accent;
            grip = ui.surface(accent, 3);
            invalidate();
        }
        first.setLayoutParams(pane(stacked, value == null ? 1f : value.ratio()));
        second.setLayoutParams(pane(stacked, value == null ? 0f : 1f - value.ratio()));
    }

    private LayoutParams pane(boolean stacked, float weight) {
        return new LayoutParams(stacked ? -1 : 0, stacked ? 0 : -1, weight);
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (split == null) return;
        boolean stacked = split.stacked();
        int width = stacked ? gripLength : gripThickness;
        int height = stacked ? gripThickness : gripLength;
        float left = (handle.getLeft() + handle.getRight() - width) / 2f;
        float top = (handle.getTop() + handle.getBottom() - height) / 2f;
        int saved = canvas.save();
        canvas.translate(left, top);
        grip.setBounds(0, 0, width, height);
        grip.draw(canvas);
        canvas.restoreToCount(saved);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        if (split != null && event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            float centerX = (handle.getLeft() + handle.getRight()) / 2f;
            float centerY = (handle.getTop() + handle.getBottom()) / 2f;
            if (Math.abs(event.getX() - centerX) <= touchRadius
                    && Math.abs(event.getY() - centerY) <= touchRadius) return true;
        }
        return super.onInterceptTouchEvent(event);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (split == null) return false;
        int[] location = new int[2];
        getLocationOnScreen(location);
        boolean stacked = split.stacked();
        float axis = stacked ? event.getRawY() - location[1] : event.getRawX() - location[0];
        if (!stacked && getLayoutDirection() == LAYOUT_DIRECTION_RTL) axis = getWidth() - axis;
        float available = (stacked ? getHeight() : getWidth()) - lineThickness;
        if (available <= 0) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                cancelPendingResize();
                restoreClearColors();
                dragOffset = axis - split.ratio() * available;
                resizeGesture.accept(true);
                firstClearColor = matchCompositorClearColor(first);
                secondClearColor = matchCompositorClearColor(second);
            }
            case MotionEvent.ACTION_MOVE -> {
                pendingRatio = (axis - dragOffset) / available;
                if (!resizePosted) {
                    resizePosted = true;
                    postOnAnimation(applyPendingResize);
                }
            }
            case MotionEvent.ACTION_UP -> {
                cancelPendingResize();
                applyResize((axis - dragOffset) / available, true);
                postDelayed(restoreClearColors, 180);
                resizeGesture.accept(false);
            }
            case MotionEvent.ACTION_CANCEL -> {
                cancelPendingResize();
                applyResize(split.ratio(), true);
                postDelayed(restoreClearColors, 180);
                resizeGesture.accept(false);
            }
        }
        return true;
    }

    private void applyResize(float fraction, boolean finished) {
        if (split == null) return;
        float ratio = split.resize(fraction).ratio();
        if (finished || ratio != split.ratio()) resize.apply(ratio, finished);
    }

    private void cancelPendingResize() {
        removeCallbacks(applyPendingResize);
        resizePosted = false;
    }

    private ClearColor matchCompositorClearColor(PageView pane) {
        var session = pane.getSession();
        if (session == null) return null;
        Integer color = pane.topEdgeColor();
        if (color == null) return null;
        var compositor = session.getCompositorController();
        var previous = new ClearColor(compositor, compositor.getClearColor());
        compositor.setClearColor(color);
        return previous;
    }

    private void restoreClearColors() {
        removeCallbacks(restoreClearColors);
        if (firstClearColor != null) firstClearColor.restore();
        if (secondClearColor != null) secondClearColor.restore();
        firstClearColor = secondClearColor = null;
    }
}
