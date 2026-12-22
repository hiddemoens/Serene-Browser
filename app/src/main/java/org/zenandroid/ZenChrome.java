package org.zenandroid;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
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
    static final int TEXT = 0xfff6f1ec;
    static final int MUTED = 0xffbfb3af;
    static final int PANEL = 0xff1e1b1b;
    static final int LINE = 0x22ffffff;
    static final int TILE = 0x13ffffff;
    static final int SELECTED = 0x25ffffff;
    static final int[] COLORS = {0xffe6a58e, 0xff9ecdbf, 0xffc7b2e3, 0xffe2c184, 0xff9bbfe5};
    static final String[] COLOR_NAMES = {"Clay", "Sage", "Iris", "Ochre", "Slate"};

    private final Context context;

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
        view.setTextColor(color);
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
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        return background;
    }

    Drawable gradient(int accent, int radius) {
        GradientDrawable background = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{tint(PANEL, accent, .24f), tint(PANEL, accent, .07f), PANEL});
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

    View icon(String kind, int color, String description, Runnable click) {
        View view = new Icon(context, kind, color);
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

    private static final class Icon extends View {
        private final String kind;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Icon(Context context, String kind, int color) {
            super(context);
            this.kind = kind;
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.65f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override protected void onDraw(Canvas canvas) {
            float size = Math.min(Math.min(getWidth(), getHeight()),
                    22 * getResources().getDisplayMetrics().density);
            canvas.save();
            canvas.translate((getWidth() - size) / 2, (getHeight() - size) / 2);
            canvas.scale(size / 24, size / 24);
            switch (kind) {
                case "settings" -> {
                    canvas.drawCircle(12, 12, 6, paint);
                    canvas.drawCircle(12, 12, 2.4f, paint);
                    for (int i = 0; i < 8; i++) {
                        canvas.drawLine(12, 6, 12, 3.3f, paint);
                        canvas.rotate(45, 12, 12);
                    }
                }
                case "plus" -> {
                    canvas.drawLine(12, 5, 12, 19, paint);
                    canvas.drawLine(5, 12, 19, 12, paint);
                }
                case "close" -> {
                    canvas.drawLine(7, 7, 17, 17, paint);
                    canvas.drawLine(17, 7, 7, 17, paint);
                }
                case "back" -> arrow(canvas, false);
                case "next" -> arrow(canvas, true);
                case "down" -> {
                    canvas.drawLine(7, 10, 12, 15, paint);
                    canvas.drawLine(12, 15, 17, 10, paint);
                }
                case "search" -> {
                    canvas.drawCircle(10.5f, 10.5f, 5.3f, paint);
                    canvas.drawLine(14.4f, 14.4f, 19, 19, paint);
                }
                case "sync" -> {
                    canvas.drawArc(4, 4, 20, 20, 197, 149, false, paint);
                    canvas.drawArc(4, 4, 20, 20, 17, 149, false, paint);
                    canvas.drawLine(20, 10, 20, 5, paint);
                    canvas.drawLine(20, 10, 15, 10, paint);
                    canvas.drawLine(4, 14, 4, 19, paint);
                    canvas.drawLine(4, 14, 9, 14, paint);
                }
                case "space" -> {
                    canvas.drawRoundRect(4, 4, 20, 20, 4, 4, paint);
                    canvas.drawLine(9, 4, 9, 20, paint);
                }
                case "container" -> {
                    canvas.drawRoundRect(4, 8, 20, 20, 3, 3, paint);
                    canvas.drawArc(8, 3.5f, 16, 11, 180, 180, false, paint);
                    canvas.drawLine(4, 13, 20, 13, paint);
                }
                case "menu" -> {
                    canvas.drawCircle(5, 12, .8f, paint);
                    canvas.drawCircle(12, 12, .8f, paint);
                    canvas.drawCircle(19, 12, .8f, paint);
                }
                case "pin" -> {
                    canvas.drawLine(6, 18, 12, 12, paint);
                    canvas.drawLine(8, 8, 16, 16, paint);
                    canvas.drawLine(9, 9, 15, 5, paint);
                    canvas.drawLine(15, 5, 19, 9, paint);
                    canvas.drawLine(19, 9, 15, 15, paint);
                }
            }
            canvas.restore();
        }

        private void arrow(Canvas canvas, boolean right) {
            float tip = right ? 15 : 9;
            float tail = right ? 9 : 15;
            canvas.drawLine(tail, 6, tip, 12, paint);
            canvas.drawLine(tip, 12, tail, 18, paint);
        }
    }
}
