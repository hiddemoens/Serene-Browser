package org.serene.android;

import static org.serene.android.SereneChrome.*;

import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.view.ViewCompat;

import java.util.LinkedHashMap;
import java.util.List;

final class PageContextMenu extends FrameLayout {
    record Item(int icon, String label, Runnable action) {}

    private final FrameLayout host;
    private final ScrollView panel;
    private final LinkedHashMap<View, Integer> accessibility = new LinkedHashMap<>();

    PageContextMenu(FrameLayout host, SereneChrome ui, int accent, String destination, List<Item> items,
                    Runnable dismiss) {
        super(host.getContext());
        this.host = host;
        setElevation(ui.dp(24));
        setOnClickListener(ignored -> dismiss.run());
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);

        panel = new ScrollView(getContext());
        panel.setElevation(ui.dp(8));
        panel.setClipToOutline(true);
        panel.setClickable(true);
        panel.setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);
        var surface = (GradientDrawable) ui.surface(PANEL, 16);
        surface.setStroke(ui.dp(1), ui.resolve(LINE));
        panel.setBackground(surface);
        ViewCompat.setAccessibilityPaneTitle(panel, "Page actions");

        LinearLayout rows = ui.column();
        rows.setPadding(ui.dp(5), ui.dp(5), ui.dp(5), ui.dp(5));
        if (destination != null && !destination.isEmpty()) {
            TextView target = ui.text(destination, 12, MUTED);
            target.setSingleLine(true);
            target.setEllipsize(TextUtils.TruncateAt.END);
            target.setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(7));
            rows.addView(target, new LinearLayout.LayoutParams(-1, -2));
            View divider = new View(getContext());
            divider.setBackgroundColor(ui.resolve(LINE));
            rows.addView(divider, new LinearLayout.LayoutParams(-1, ui.dp(1)));
        }
        for (Item item : items) {
            LinearLayout row = ui.row();
            row.setMinimumHeight(ui.dp(48));
            row.setPaddingRelative(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4));
            row.addView(ui.icon(item.icon(), accent, null, null),
                    new LinearLayout.LayoutParams(ui.dp(22), ui.dp(26)));
            TextView label = ui.title(item.label(), 14);
            label.setPaddingRelative(ui.dp(11), 0, 0, 0);
            row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
            ui.action(row, Color.TRANSPARENT, 10, () -> {
                dismiss.run();
                item.action().run();
            });
            rows.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        panel.addView(rows);
    }

    boolean open(SereneChrome ui, int screenX, int screenY) {
        int margin = ui.dp(12);
        int gap = ui.dp(10);
        int width = Math.min(ui.dp(224), host.getWidth() - 2 * margin);
        int availableHeight = host.getHeight() - 2 * margin;
        if (width <= 0 || availableHeight <= 0) return false;

        int[] origin = new int[2];
        host.getLocationOnScreen(origin);
        int x = screenX - origin[0];
        int y = screenY - origin[1];
        panel.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(availableHeight, MeasureSpec.AT_MOST));
        Rect bounds = placement(host.getWidth(), host.getHeight(), width, panel.getMeasuredHeight(),
                x, y, margin, gap);
        LayoutParams params = new LayoutParams(bounds.width(), bounds.height(), Gravity.TOP | Gravity.LEFT);
        params.leftMargin = bounds.left;
        params.topMargin = bounds.top;
        addView(panel, params);
        for (int i = 0; i < host.getChildCount(); i++) {
            View sibling = host.getChildAt(i);
            accessibility.put(sibling, sibling.getImportantForAccessibility());
            sibling.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }
        host.addView(this, new LayoutParams(-1, -1));
        panel.setPivotX(Math.max(0, Math.min(bounds.width(), x - bounds.left)));
        panel.setPivotY(bounds.bottom <= y ? bounds.height() : 0);
        panel.setAlpha(0f);
        panel.setScaleX(.94f);
        panel.setScaleY(.94f);
        panel.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(155)
                .setInterpolator(new DecelerateInterpolator()).start();
        panel.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
        return true;
    }

    @Override protected void onDetachedFromWindow() {
        panel.animate().cancel();
        accessibility.forEach(View::setImportantForAccessibility);
        accessibility.clear();
        super.onDetachedFromWindow();
    }

    static Rect placement(int hostWidth, int hostHeight, int width, int desiredHeight,
                          int touchX, int touchY, int margin, int gap) {
        int y = Math.max(margin, Math.min(hostHeight - margin, touchY));
        int above = Math.max(0, y - gap - margin);
        int below = Math.max(0, hostHeight - margin - y - gap);
        boolean openBelow = below >= desiredHeight || below >= above;
        int height = Math.min(desiredHeight, openBelow ? below : above);
        int top = openBelow ? y + gap : y - gap - height;
        int left = Math.max(margin, Math.min(hostWidth - margin - width, touchX - width / 2));
        return new Rect(left, top, left + width, top + height);
    }
}
