package org.zenandroid;

import android.content.Context;
import android.content.res.ColorStateList;
import android.widget.ImageView;
import android.graphics.Color;

import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.RoundRectShape;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

final class ZenChrome {
    static final int TEXT = 0xfff8f6fa;
    static final int MUTED = 0xffc7c4d2;
    static final int PANEL = 0xff17171d;
    static final int LINE = 0x22ffffff;
    static final int TILE = 0x17ffffff;
    static final int SELECTED = 0x25ffffff;
    static final int[] COLORS = {0xffffc5ab, 0xff9de4d1, 0xffd0baff, 0xffefcf85, 0xffb2d8ff};
    static final String[] COLOR_NAMES = {"Clay", "Sage", "Iris", "Ochre", "Slate"};

    private final Context context;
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

    ZenChrome(Context context) {
        this.context = context;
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
        background.setColor(resolve(color));
        if (color == TILE || color == SELECTED) background.setStroke(1, light ? 0x16000000 : 0x21ffffff);
        background.setCornerRadius(dp(radius));
        return background;
    }

    Drawable ripple(int color, int radius) {
        float r = dp(radius);
        ShapeDrawable mask = new ShapeDrawable(new RoundRectShape(
                new float[]{r, r, r, r, r, r, r, r}, null, null));
        return new RippleDrawable(ColorStateList.valueOf(0x24ffffff), surface(color, radius), mask);
    }

    void action(View view, int color, int radius, Runnable click) {
        view.setBackground(ripple(color, radius));
        view.setOnClickListener(clicked -> click.run());
        view.setFocusable(true);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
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
