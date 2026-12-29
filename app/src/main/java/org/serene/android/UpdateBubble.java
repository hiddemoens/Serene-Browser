package org.serene.android;

import static org.serene.android.SereneChrome.*;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Path;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.accessibility.AccessibilityManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;

/** Non-modal update status above the browser content. */
final class UpdateBubble extends LinearLayout {
    private static final int ACTION_RADIUS = 24;
    private final SereneChrome ui;
    private final GradientDrawable edge = new GradientDrawable();
    private final ImageView close;
    private final TextView title;
    private final TextView detail;
    private final TextView action;
    private final ProgressBar progress;
    private ValueAnimator motion;
    private float expansion;
    private boolean closing;
    private final Path neck = new Path();
    private final Runnable expire = this::hide;

    UpdateBubble(FrameLayout host, SereneChrome ui, Runnable dismiss) {
        super(host.getContext());
        this.ui = ui;
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setPaddingRelative(ui.dp(20), ui.dp(8), ui.dp(7), ui.dp(8));
        setElevation(ui.dp(12));
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), pillRadius());
            }
        });
        setClipToOutline(true);
        edge.setColor(Color.TRANSPARENT);
        setForeground(edge);
        setVisibility(GONE);
        // Consume taps inside the bubble so they cannot activate the page underneath.
        setClickable(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);

        LinearLayout copy = ui.column();
        copy.setPadding(0, ui.dp(4), 0, ui.dp(4));
        copy.setGravity(Gravity.CENTER_VERTICAL);
        title = ui.title("", 16);
        title.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        copy.addView(title);
        detail = ui.text("", 13, MUTED);
        detail.setPadding(0, ui.dp(3), 0, 0);
        copy.addView(detail);
        progress = new ProgressBar(getContext(), null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        progress.setVisibility(GONE);
        LinearLayout.LayoutParams track = new LinearLayout.LayoutParams(-1, ui.dp(4));
        track.topMargin = ui.dp(5);
        track.setMarginEnd(ui.dp(6));
        copy.addView(progress, track);
        addView(copy, new LinearLayout.LayoutParams(0, -2, 1));

        action = ui.title("", 14);
        action.setGravity(Gravity.CENTER);
        action.setMinHeight(ui.dp(48));
        action.setFocusable(true);
        action.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        action.setVisibility(GONE);
        LinearLayout.LayoutParams button = new LinearLayout.LayoutParams(-2, -2);
        button.setMarginStart(ui.dp(10));
        addView(action, button);

        close = ui.icon(R.drawable.ic_close, MUTED, "Dismiss or cancel update", dismiss);
        close.setBackground(ui.ripple(Color.TRANSPARENT, ACTION_RADIUS));
        addView(close, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));

        FrameLayout.LayoutParams position = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        position.setMargins(ui.dp(16), 0, ui.dp(16), 0);
        host.setClipChildren(false);
        host.setClipToPadding(false);
        host.addView(this, position);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = Math.min(MeasureSpec.getSize(widthSpec), ui.dp(400));
        super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightSpec);
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        edge.setCornerRadius(pillRadius());
        applyExpansion();
    }

    private float pillRadius() {
        return Math.min(getWidth(), getHeight()) / 2f;
    }

    void theme(int accent, SpaceBackdrop background) {
        setBackground(background);
        edge.setStroke(ui.dp(1), ui.resolve(LINE));
        title.setTextColor(ui.resolve(TEXT));
        detail.setTextColor(ui.resolve(MUTED));
        close.setColorFilter(ui.resolve(MUTED));
        progress.setProgressTintList(ColorStateList.valueOf(accent));
        progress.setIndeterminateTintList(ColorStateList.valueOf(accent));
        progress.setProgressBackgroundTintList(ColorStateList.valueOf(ui.resolve(LINE)));
        action.setTextColor(ColorUtils.calculateLuminance(accent) > .179 ? PANEL : Color.WHITE);
        int inset = ui.dp(8);
        action.setBackground(new InsetDrawable(ui.ripple(accent, ACTION_RADIUS), 0, inset, 0, inset));
        action.setPadding(ui.dp(11), inset, ui.dp(11), inset);
    }

    void show(String heading, String subtitle, String button, Runnable click) {
        removeCallbacks(expire);
        title.setText(heading);
        setDetail(subtitle);
        progress.setVisibility(GONE);
        action.setVisibility(click == null ? GONE : VISIBLE);
        if (click != null) {
            action.setText(button);
            ui.bindClick(action, click);
        }
        if (getVisibility() == VISIBLE && !closing) return;
        setVisibility(VISIBLE);
        animateBubble(true);
    }

    private void animateBubble(boolean opening) {
        if (motion != null) {
            motion.removeAllListeners();
            motion.cancel();
        }
        closing = !opening;
        close.setEnabled(opening);
        action.setEnabled(opening);
        motion = Jelly.spring(expansion, opening ? 1f : 0f);
        motion.addUpdateListener(frame -> {
            expansion = (float) frame.getAnimatedValue();
            applyExpansion();
        });
        motion.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                motion = null;
                if (closing) setVisibility(GONE);
            }
        });
        motion.start();
    }

    private void applyExpansion() {
        float open = Jelly.smooth(expansion / .85f);
        float stretch = (float) Math.sin(Math.PI * expansion);
        boolean attached = aboveToolbar();
        setPivotY(getHeight());
        setPivotX(getWidth() / 2f);
        setTranslationY((attached ? ui.dp(18) : ui.dp(8)) * (1f - open));
        setScaleY(.3f + .7f * open + .07f * stretch);
        setScaleX(.78f + .22f * open);
        setAlpha(Jelly.smooth(expansion / .45f));
        setClipToOutline(!attached || motion == null || expansion >= .91f);
        invalidate();
    }

    private boolean aboveToolbar() {
        return getContext() instanceof BrowserActivity activity && activity.updateToolbarClearance > 0
                && activity.toolbar.isShown() && !activity.pageControls.barHidden;
    }

    @Override public void draw(Canvas canvas) {
        if (getClipToOutline()) {
            super.draw(canvas);
            return;
        }
        float width = getWidth(), height = getHeight(), mid = width / 2f;
        float half = width * .32f * (1f - Jelly.smooth(expansion / .93f));
        // The bottom pivot moves with the bubble. Draw right up to the pill in window space.
        float reach = Math.max(0f, ui.dp(12) - getTranslationY() + 1f) / getScaleY();
        neck.rewind();
        neck.addRoundRect(0, 0, width, height, pillRadius(), pillRadius(), Path.Direction.CW);
        neck.moveTo(mid - half, height - 1f);
        neck.lineTo(mid + half, height - 1f);
        neck.cubicTo(mid + half * .4f, height, mid + half * .4f, height + reach, mid + half, height + reach);
        neck.lineTo(mid - half, height + reach);
        neck.cubicTo(mid - half * .4f, height + reach, mid - half * .4f, height, mid - half, height - 1f);
        neck.close();
        int save = canvas.save();
        canvas.clipPath(neck);
        if (getBackground() != null && height > 0) {
            int fill = canvas.save();
            canvas.scale(1f, 1f + reach / height);
            getBackground().setBounds(0, 0, getWidth(), getHeight());
            getBackground().draw(canvas);
            canvas.restoreToCount(fill);
        }
        dispatchDraw(canvas);
        canvas.restoreToCount(save);
    }

    void setDetail(String subtitle) {
        detail.setText(subtitle);
        detail.setVisibility(subtitle == null ? GONE : VISIBLE);
    }

    void setProgress(int percent) {
        boolean indeterminate = percent < 0;
        progress.setIndeterminate(indeterminate);
        if (!indeterminate) progress.setProgress(percent);
        progress.setVisibility(VISIBLE);
    }

    void showBriefly(String heading, String subtitle) {
        show(heading, subtitle, null, null);
        int timeout = 4500;
        if (Build.VERSION.SDK_INT >= 29) {
            AccessibilityManager accessibility = getContext().getSystemService(AccessibilityManager.class);
            timeout = accessibility.getRecommendedTimeoutMillis(timeout,
                    AccessibilityManager.FLAG_CONTENT_TEXT | AccessibilityManager.FLAG_CONTENT_CONTROLS);
        }
        postDelayed(expire, timeout);
    }

    void hide() {
        removeCallbacks(expire);
        if (getVisibility() == VISIBLE && !closing) animateBubble(false);
    }
}
