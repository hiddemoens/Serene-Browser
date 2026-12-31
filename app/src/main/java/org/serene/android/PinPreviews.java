package org.serene.android;

import static org.serene.android.SereneChrome.*;
import static org.serene.android.WorkspaceStore.*;

import org.serene.android.BrowserActivity.Screen;

import android.animation.ValueAnimator;
import android.graphics.Color;
import android.graphics.Rect;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.core.view.ViewCompat;

import org.json.JSONException;

final class PinPreviews {
    private final BrowserActivity activity;

    PinPreviews(BrowserActivity activity) {
        this.activity = activity;
    }

    PinPreview pinPreview;

    void renderIntegrations(BrowserSettings.SettingsRows rows) {
        for (var provider : PinIntegrations.Provider.values()) {
            rows.toggle(provider.icon, provider.label, provider.description + " using the pinned tab’s Container",
                    provider.pref, false);
        }
    }

    void addPinPreviewButton(LinearLayout row, Space space, String url, String container, Runnable open) {
        View preview = pinPreviewButton(space, url, container, open);
        if (preview != null) row.addView(preview, activity.square(44));
    }

    ImageView pinPreviewButton(Space space, String url, String container, Runnable open) {
        if (space == activity.privateSpace) return null;
        var target = PinIntegrations.match(url);
        if (target == null || !activity.prefs.enabled(target.provider().pref, false)) return null;
        String label = "Preview " + target.provider().label + (target.pull() == null ? "" : " " + target.title());
        ImageView button = activity.ui.icon(R.drawable.ic_eye, TEXT, label, null);
        activity.ui.action(button, Color.TRANSPARENT, 14, () -> {
            showPinPreview(button, space, target, container, open);
        });
        button.setTooltipText(label);
        return button;
    }

    private void showPinPreview(View anchor, Space space, PinIntegrations.Target target, String container, Runnable open) {
        if (activity.privateSpace != null || activity.currentSpace() != space || activity.spaceAccess.spaceLocks.requiresUnlock(space)) return;
        var provider = target.provider();
        if (provider == PinIntegrations.Provider.CALENDAR && !activity.prefs.enabled("javascript", true)) {
            activity.toast("Google Calendar previews need JavaScript. Enable it in Site settings.");
            return;
        }
        activity.dismissSheet();
        PinPreview preview = new PinPreview(anchor, target, open);
        pinPreview = preview;
        activity.browserFrame.addView(preview, new FrameLayout.LayoutParams(-1, -1));
        preview.place();
        preview.entrance = SerenePanel.animateEntrance(preview.card, 0f, .48f);
        loadPreview(preview, space, target, container, false);
    }

    private void loadPreview(PinPreview preview, Space space, PinIntegrations.Target target, String container,
                             boolean retry) {
        var provider = target.provider();
        java.util.function.Consumer<String> recover = message -> {
            if (pinPreview != preview) return;
            if (!retry && activity.prefs.enabled("javascript", true)) {
                loadPreview(preview, space, target, container, true);
            } else {
                preview.showMessage(message);
            }
        };
        preview.request = LiveFolderRequest.preview(BrowserActivity.runtime, container, target, retry, (responses, error) -> {
            if (pinPreview != preview) return;
            if (error != null) {
                recover.accept(error);
                return;
            }
            new Thread(() -> {
                final PinIntegrations.Panel panel;
                try {
                    panel = PinIntegrations.panel(target, responses.getString(0));
                } catch (org.json.JSONException invalid) {
                    android.util.Log.w("SereneBrowser", "Could not read " + provider.label + " preview");
                    activity.runOnUiThread(() -> recover.accept(provider.label + " did not return a readable preview."));
                    return;
                }
                activity.runOnUiThread(() -> {
                    if (pinPreview != preview) return;
                    preview.showPanel(space, panel, container);
                });
            }, "SerenePinPreview").start();
        });
    }

    private final class PinPreview extends FrameLayout implements View.OnAttachStateChangeListener {
        private final View anchor;
        private final ScrollView card;
        private final TextView details;
        private final LinearLayout items;
        private final int previousAccessibility;
        private ValueAnimator entrance, resize;
        private boolean opensBelow;
        private LiveFolderRequest request;

        PinPreview(View anchor, PinIntegrations.Target target, Runnable open) {
            super(activity);
            this.anchor = anchor;
            activity.ui.bindClick(this, PinPreviews.this::dismissPinPreview);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            previousAccessibility = activity.root.getImportantForAccessibility();
            activity.root.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            anchor.addOnAttachStateChangeListener(this);

            card = new ScrollView(activity);
            card.setBackground(activity.backdrop());
            card.setVerticalScrollBarEnabled(false);
            card.setClickable(true);
            card.setElevation(activity.ui.dp(10));
            card.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View view, android.graphics.Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), activity.ui.dp(16));
                }
            });
            card.setClipToOutline(true);
            androidx.core.view.ViewCompat.setAccessibilityPaneTitle(card, "Pinned tab preview");
            androidx.core.view.ViewCompat.replaceAccessibilityAction(card,
                    androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_DISMISS,
                    "Dismiss preview", (view, arguments) -> {
                        activity.ui.haptics.play(view);
                        dismissPinPreview();
                        return true;
                    });
            LinearLayout body = activity.ui.column();
            body.setPadding(activity.ui.dp(8), activity.ui.dp(3), activity.ui.dp(8), activity.ui.dp(6));
            TextView heading = activity.ui.title(target.title(), 15);
            heading.setPaddingRelative(activity.ui.dp(6), 0, 0, 0);
            androidx.core.view.ViewCompat.setAccessibilityHeading(heading, true);
            LinearLayout header = activity.ui.row();
            header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
            View openPin = activity.ui.icon(R.drawable.ic_open_in_new, TEXT, "Open pinned tab", () -> {
                dismissPinPreview();
                open.run();
            });
            openPin.setTooltipText("Open pinned tab");
            header.addView(openPin, activity.square(48));
            body.addView(header);
            details = activity.ui.text("Loading from " + target.provider().label + "…", 14, MUTED);
            details.setPadding(activity.ui.dp(6), 0, activity.ui.dp(6), activity.ui.dp(5));
            details.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            body.addView(details);
            items = activity.ui.column();
            body.addView(items);
            card.addView(body);
            addView(card, new FrameLayout.LayoutParams(-2, -2));
        }

        void showMessage(String message) {
            details.setText(message);
            place();
        }

        void showPanel(Space space, PinIntegrations.Panel panel, String container) {
            for (var item : panel.items()) addPreviewLink(items, space, item, container);
            if (panel.action() != null) {
                var action = panel.action();
                items.addView(pinPreviewAction(action.title(), activity.accent(),
                        () -> openPreviewLink(space, action, container)), -2, -2);
            }
            showMessage(panel.summary());
        }

        void place() {
            Rect bounds = new Rect(0, 0, anchor.getWidth(), anchor.getHeight());
            activity.browserFrame.offsetDescendantRectToMyCoords(anchor, bounds);
            int gap = activity.ui.dp(4);
            int left = activity.root.getPaddingLeft() + gap;
            int right = activity.browserFrame.getWidth() - activity.root.getPaddingRight() - gap;
            int width = Math.min(activity.ui.dp(280), Math.max(1, right - left));
            int above = bounds.top - activity.root.getPaddingTop() - gap * 2;
            int below = activity.browserFrame.getHeight() - activity.root.getPaddingBottom() - bounds.bottom - gap * 2;
            boolean initial = card.getLayoutParams().height < 0;
            int available = initial ? Math.max(above, below) : opensBelow ? below : above;
            int maxHeight = Math.max(1, Math.min(activity.ui.dp(320), available));
            card.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST));
            int height = card.getMeasuredHeight();
            int desiredLeft = activity.root.getLayoutDirection() == LAYOUT_DIRECTION_RTL
                    ? bounds.left : bounds.right - width;
            var params = new FrameLayout.LayoutParams(width, height, Gravity.TOP | Gravity.LEFT);
            params.leftMargin = Math.max(left, Math.min(desiredLeft, right - width));
            if (initial) opensBelow = below >= above || below >= activity.ui.dp(320);
            int edge = opensBelow ? bounds.bottom + gap : bounds.top - gap;
            card.setPivotX(bounds.centerX() - params.leftMargin);
            if (resize != null) resize.cancel();
            int from = card.getLayoutParams().height;
            if (initial || from == height || !ValueAnimator.areAnimatorsEnabled()) {
                sizeCard(params, edge, height);
                return;
            }
            resize = ValueAnimator.ofFloat(0, 1);
            resize.setDuration(height > from ? 390 : 245);
            resize.setInterpolator(Jelly::settle);
            resize.addUpdateListener(frame -> sizeCard(params, edge, Math.max(1, Math.min(maxHeight,
                    from + Math.round((height - from) * (float) frame.getAnimatedValue())))));
            resize.start();
        }

        private void sizeCard(FrameLayout.LayoutParams params, int edge, int height) {
            params.height = height;
            params.topMargin = opensBelow ? edge : edge - height;
            card.setPivotY(opensBelow ? 0 : height);
            card.setLayoutParams(params);
        }

        void close() {
            if (resize != null) resize.cancel();
            if (activity.foreground && anchor.isAttachedToWindow()) SerenePanel.retreat(activity.browserFrame, card, entrance);
            else if (entrance != null) entrance.cancel();
            anchor.removeOnAttachStateChangeListener(this);
            activity.root.setImportantForAccessibility(previousAccessibility);
            activity.browserFrame.removeView(this);
            if (request != null) request.close();
        }

        @Override public void onViewAttachedToWindow(View view) {}

        @Override public void onViewDetachedFromWindow(View view) {
            if (pinPreview == this) dismissPinPreview();
        }
    }

    void dismissPinPreview() {
        if (pinPreview == null) return;
        PinPreview previous = pinPreview;
        pinPreview = null;
        previous.close();
    }

    private TextView pinPreviewAction(String label, int color, Runnable action) {
        TextView button = activity.ui.title(label, 14);
        button.setTextColor(activity.ui.resolve(color));
        button.setGravity(Gravity.CENTER);
        button.setMinimumHeight(activity.ui.dp(48));
        button.setPaddingRelative(activity.ui.dp(12), 0, activity.ui.dp(12), 0);
        activity.ui.action(button, Color.TRANSPARENT, 10, action);
        return button;
    }

    private void addPreviewLink(LinearLayout items, Space space, PinIntegrations.Link item, String container) {
        LinearLayout row = activity.ui.row();
        row.setMinimumHeight(activity.ui.dp(48));
        row.setPaddingRelative(activity.ui.dp(6), activity.ui.dp(4), activity.ui.dp(4), activity.ui.dp(4));
        String detail = item.detail().isBlank() ? null : item.detail();
        row.addView(activity.browserSettings.rowText(item.title(), detail), new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(activity.ui.icon(R.drawable.ic_open_in_new, MUTED, null, null), activity.ui.dp(30), activity.ui.dp(30));
        row.setContentDescription(item.title() + (detail == null ? "" : ", " + detail) + ", opens in a new tab");
        activity.ui.action(row, Color.TRANSPARENT, 10, () -> openPreviewLink(space, item, container));
        items.addView(row);
    }

    private void openPreviewLink(Space space, PinIntegrations.Link item, String container) {
        if (activity.currentSpace() != space || activity.spaceAccess.spaceLocks.requiresUnlock(space)) return;
        activity.dismissSheet();
        activity.tabNavigation.openTab(item.url(), container);
        activity.show(Screen.PAGE);
    }
}
