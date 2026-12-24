package org.serene.android;

import android.content.Context;
import android.content.res.ColorStateList;
import android.widget.ImageView;
import android.graphics.Color;
import android.graphics.Rect;

import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.RoundRectShape;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

final class SereneChrome {
    static final int TEXT = 0xfff8f6fa;
    static final int MUTED = 0xffc7c4d2;
    static final int PANEL = 0xff17171d;
    static final int LINE = 0x22ffffff;
    static final int TILE = 0x17ffffff;
    static final int SELECTED = 0x25ffffff;
    static final int[] COLORS = {0xffffc5ab, 0xff9de4d1, 0xffd0baff, 0xffefcf85, 0xffb2d8ff};

    private final Context context;
    final BrowserHaptics haptics;
    boolean light;

    int resolve(int color) {
        if (!light) return color;
        return switch (color) {
            case TEXT -> 0xff201e26;
            case MUTED -> 0xff514956;
            case PANEL -> 0xfffaf9fc;
            case TILE -> 0x75ffffff;
            case SELECTED -> 0xcaffffff;
            case LINE -> 0x27000000;
            default -> color;
        };
    }

    SereneChrome(Context context) {
        this.context = context;
        haptics = new BrowserHaptics(context);
    }

    int dp(float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    LinearLayout column() {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    LinearLayout row() {
        LinearLayout layout = new LinearLayout(context);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    TextView text(String value, int size, int color) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextColor(resolve(color));
        view.setTextSize(size);
        view.setIncludeFontPadding(false);
        return view;
    }

    TextView title(String value, int size) {
        TextView view = text(value, size, TEXT);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    Drawable surface(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        styleSurface(background, color);
        background.setCornerRadius(dp(radius));
        return background;
    }

    Drawable pillSurface(int color) {
        GradientDrawable background = new GradientDrawable() {
            @Override protected void onBoundsChange(Rect bounds) {
                super.onBoundsChange(bounds);
                setCornerRadius(PillShape.radius(bounds.width(), bounds.height()));
            }
        };
        styleSurface(background, color);
        return background;
    }

    private void styleSurface(GradientDrawable background, int color) {
        background.setColor(resolve(color));
        if (color == TILE || color == SELECTED) background.setStroke(1, tileEdgeColor());
    }

    int tileEdgeColor() {
        return light ? 0x16000000 : 0x21ffffff;
    }

    Drawable ripple(int color, int radius) {
        float r = dp(radius);
        ShapeDrawable mask = new ShapeDrawable(new RoundRectShape(
                new float[]{r, r, r, r, r, r, r, r}, null, null));
        return new RippleDrawable(ColorStateList.valueOf(0x24ffffff), surface(color, radius), mask);
    }

    void action(View view, int color, int radius, Runnable click) {
        view.setBackground(ripple(color, radius));
        bindClick(view, click);
        view.setFocusable(true);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    void bindClick(View view, Runnable click) {
        view.setOnClickListener(clicked -> {
            if (!clicked.isEnabled()) return;
            haptics.play(clicked);
            click.run();
        });
    }

    void bindLongClick(View view, Runnable action) {
        view.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View pressed) {
                if (!pressed.isEnabled()) return false;
                haptics.play(pressed);
                if (Build.VERSION.SDK_INT < 34 && pressed.isHapticFeedbackEnabled()) {
                    // Before API 34, suppress the framework's long-press pulse for this dispatch.
                    pressed.setHapticFeedbackEnabled(false);
                    pressed.post(() -> pressed.setHapticFeedbackEnabled(true));
                }
                action.run();
                return true;
            }

            @Override public boolean onLongClickUseDefaultHapticFeedback(View pressed) {
                return false;
            }
        });
    }

    ImageView icon(int resource, int color, String description, Runnable click) {
        ImageView view = new ImageView(context);
        view.setScaleType(ImageView.ScaleType.CENTER);
        view.setImageResource(resource);
        view.setColorFilter(resolve(color));
        if (description != null) view.setContentDescription(description);
        if (click != null) action(view, Color.TRANSPARENT, 14, click);
        else view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }

    static int tint(int from, int to, float amount) {
        return Color.rgb(
                Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * amount),
                Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * amount),
                Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * amount));
    }

}
