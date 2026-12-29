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
        this.ui = ui;
        this.accent = accent;
        this.gravity = gravity;
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window window = getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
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
        ValueAnimator motion = ValueAnimator.ofFloat(0f, 1f);
        motion.setDuration(360);
        motion.setInterpolator(new android.view.animation.LinearInterpolator());
        motion.addUpdateListener(frame -> {
            float t = (float) frame.getAnimatedValue();
            float spring = Jelly.settle(t);
            float stretch = (float) Math.sin(t * Math.PI * 3f) * (1f - t);
            float size = initialScale + (1f - initialScale) * spring;
            surface.setTranslationY(offsetY * (1f - spring));
            surface.setScaleX(size - .055f * stretch);
            surface.setScaleY(size + .035f * stretch);
            surface.setAlpha(Jelly.smooth(t / .24f));
        });
        motion.start();
        return motion;
    }

    @Override public void show() {
        boolean alreadyShowing = isShowing();
        super.show();
        if (alreadyShowing) return;
        int width = getContext().getResources().getDisplayMetrics().widthPixels;
        getWindow().setLayout(Math.min(width, ui.dp(gravity == Gravity.CENTER ? 452 : 480)), -2);
        entrance = animateEntrance(panel, ui.dp(gravity == Gravity.TOP ? -16 : gravity == Gravity.CENTER ? 6 : 16),
                gravity == Gravity.CENTER ? .95f : .78f);
    }

    @Override protected void onStop() {
        if (entrance != null) entrance.end();
        super.onStop();
    }
}
