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

    static void animateEntrance(View surface, float offsetY, float initialScale) {
        surface.animate().cancel();
        boolean animate = ValueAnimator.areAnimatorsEnabled();
        surface.setTranslationY(animate ? offsetY : 0f);
        surface.setScaleX(animate ? initialScale : 1f);
        surface.setScaleY(animate ? initialScale : 1f);
        surface.setAlpha(animate ? 0f : 1f);
        if (animate) {
            surface.animate().translationY(0f).scaleX(1f).scaleY(1f).alpha(1f)
                    .setDuration(155).setInterpolator(OPEN_EASING).start();
        }
    }

    @Override public void show() {
        boolean alreadyShowing = isShowing();
        super.show();
        if (alreadyShowing) return;
        int width = getContext().getResources().getDisplayMetrics().widthPixels;
        getWindow().setLayout(Math.min(width, ui.dp(gravity == Gravity.CENTER ? 452 : 480)), -2);
        animateEntrance(panel, ui.dp(gravity == Gravity.TOP ? -16 : gravity == Gravity.CENTER ? 6 : 16), 1f);
    }

    @Override protected void onStop() {
        panel.animate().cancel();
        super.onStop();
    }
}
