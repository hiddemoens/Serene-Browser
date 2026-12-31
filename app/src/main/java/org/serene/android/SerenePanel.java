package org.serene.android;

import static org.serene.android.SereneChrome.*;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.LinearLayout;
import android.widget.ScrollView;

/** Shared window, clipping and animation for browser-owned dialogs and action sheets. */
abstract class SerenePanel extends Dialog {
    final SereneChrome ui;
    final int accent;
    final LinearLayout body;
    private final ScrollView panel;
    private ValueAnimator entrance;
    private boolean closing;
    private final Activity owner;
    private final int gravity;
    private Runnable onClose = () -> {};

    void onClose(Runnable callback) {
        Runnable previous = onClose;
        onClose = () -> {
            previous.run();
            callback.run();
        };
    }

    SerenePanel(Activity activity, SereneChrome ui, int accent, SpaceBackdrop background,
             int gravity, boolean secure) {
        super(activity);
        owner = activity;
        this.ui = ui;
        this.accent = accent;
        this.gravity = gravity;
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window window = getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setWindowAnimations(0);
        window.setGravity(gravity | Gravity.CENTER_HORIZONTAL);
        window.setDimAmount(.42f);
        if (secure) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        setCanceledOnTouchOutside(true);
        setOnDismissListener(ignored -> onClose.run());
        panel = new ScrollView(activity);
        panel.setVerticalScrollBarEnabled(false);
        if (gravity != Gravity.CENTER) {
            panel.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                v.setPivotX((r - l) / 2f);
                v.setPivotY(gravity == Gravity.TOP ? 0f : b - t);
            });
        }
        panel.setBackground(background);
        panel.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), ui.dp(26));
            }
        });
        panel.setClipToOutline(true);
        body = ui.column();
        body.setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(14));
        panel.addView(body);
        setContentView(panel);
        int inset = ui.dp(gravity == Gravity.CENTER ? 21 : 9);
        window.getDecorView().setPadding(inset, ui.dp(9), inset, ui.dp(9));
    }

    static final PathInterpolator OPEN_EASING = new PathInterpolator(.2f, .72f, .24f, 1f);

    static ValueAnimator animateEntrance(View surface, float offsetY, float initialScale) {
        if (!ValueAnimator.areAnimatorsEnabled()) return null;
        return animateSurface(surface, offsetY, initialScale, 0f, 1f, null);
    }

    private static ValueAnimator animateSurface(View surface, float offsetY, float initialScale,
                                                float from, float to, Runnable done) {
        ValueAnimator motion = ValueAnimator.ofFloat(from, to);
        motion.setDuration(Math.round(330 * Math.abs(to - from)));
        motion.setInterpolator(new android.view.animation.LinearInterpolator());
        motion.addUpdateListener(frame -> {
            float t = (float) frame.getAnimatedValue();
            float open = Jelly.smooth(t / .84f);
            float stretch = (float) Math.sin(2 * Math.PI * open) * (1 - open);
            float settle = (float) Math.sin(Math.PI * Jelly.smooth((t - .62f) / .38f));
            float size = initialScale + (1 - initialScale) * open;
            surface.setTranslationY(offsetY * (1 - open));
            surface.setScaleX(size + .065f * stretch - .013f * settle);
            surface.setScaleY(size - .055f * stretch + .023f * settle);
            surface.setAlpha(Jelly.smooth(t / .48f));
        });
        if (done != null) motion.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) { done.run(); }
        });
        motion.start();
        return motion;
    }

    private static float stopEntrance(ValueAnimator entrance) {
        if (entrance == null) return 1f;
        float progress = (float) entrance.getAnimatedValue();
        entrance.cancel();
        return progress;
    }

    private static boolean canAnimate(View surface) {
        return surface.isShown() && surface.isLaidOut() && surface.getAlpha() > 0
                && ValueAnimator.areAnimatorsEnabled();
    }

    // Move only the painted surface into the overlay. Its old controls and
    // accessibility tree stop receiving input immediately on dismissal.
    static void retreat(android.view.ViewGroup host, View surface, ValueAnimator entrance) {
        float from = stopEntrance(entrance);
        if (!canAnimate(surface)) return;
        host.getOverlay().add(surface);
        animateSurface(surface, 0f, .48f, from, 0f, () -> host.getOverlay().remove(surface));
    }

    private float panelOffset() {
        return ui.dp(gravity == Gravity.TOP ? -16 : gravity == Gravity.CENTER ? 6 : 16);
    }

    private float panelScale() {
        return gravity == Gravity.CENTER ? .88f : .78f;
    }

    @Override public boolean isShowing() {
        return !closing && super.isShowing();
    }

    @Override public void dismiss() {
        if (closing) return;
        if (!isShowing() || !canAnimate(panel) || owner.isFinishing() || owner.isDestroyed()
                || owner instanceof BrowserActivity browser && !browser.foreground) {
            super.dismiss();
            return;
        }
        closing = true;
        float from = stopEntrance(entrance);
        entrance = null;
        panel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        getWindow().setDimAmount(0);
        animateSurface(panel, panelOffset(), panelScale(), from, 0f, () -> {
            super.dismiss();
            closing = false;
        });
    }

    @Override public void show() {
        if (closing) return;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        getWindow().setDimAmount(.42f);
        panel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        boolean alreadyShowing = isShowing();
        super.show();
        if (alreadyShowing) return;
        int width = getContext().getResources().getDisplayMetrics().widthPixels;
        getWindow().setLayout(Math.min(width, ui.dp(gravity == Gravity.CENTER ? 452 : 480)), -2);
        entrance = animateEntrance(panel, panelOffset(), panelScale());
    }

    @Override protected void onStop() {
        if (entrance != null) entrance.end();
        super.onStop();
    }
}
