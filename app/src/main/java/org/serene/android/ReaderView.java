package org.serene.android;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

final class ReaderView extends Dialog {
    private final BrowserPreferences prefs;
    private final SereneChrome ui;
    private final LinearLayout layout;
    private final TextView heading;
    private final TextView article;
    private final Button appearance;
    private final Button smaller;
    private final Button larger;

    ReaderView(Context context, SereneChrome ui, BrowserPreferences prefs, String title, String text, boolean secure) {
        super(context, android.R.style.Theme_Material_Light_NoActionBar);
        this.ui = ui;
        this.prefs = prefs;
        if (secure) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        layout = ui.column();
        ViewCompat.setOnApplyWindowInsetsListener(layout, (view, insets) -> {
            var safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            layout.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return insets;
        });
        LinearLayout tools = ui.row();
        tools.setGravity(Gravity.CENTER_HORIZONTAL);
        smaller = button(tools, "A−", "Decrease reader text size", () -> resize(-1));
        larger = button(tools, "A+", "Increase reader text size", () -> resize(1));
        appearance = button(tools, "Dark", "Switch reader appearance", () -> {
            prefs.enable("readerDark", !dark());
            updateAppearance();
        });
        button(tools, "Close", "Close Reader View", this::dismiss);
        layout.addView(tools);
        ScrollView scroll = new ScrollView(context);
        LinearLayout reading = new LinearLayout(context) {
            @Override protected void onMeasure(int width, int height) {
                super.onMeasure(MeasureSpec.makeMeasureSpec(
                        Math.min(MeasureSpec.getSize(width), ui.dp(720)), MeasureSpec.EXACTLY), height);
            }
        };
        reading.setOrientation(LinearLayout.VERTICAL);
        reading.setPadding(ui.dp(24), ui.dp(16), ui.dp(24), ui.dp(40));
        heading = new TextView(context);
        heading.setText(title);
        heading.setTypeface(Typeface.SERIF, Typeface.BOLD);
        heading.setAccessibilityHeading(true);
        reading.addView(heading);
        article = new TextView(context);
        article.setTypeface(Typeface.SERIF);
        article.setText(text);
        article.setTextIsSelectable(true);
        article.setLineSpacing(ui.dp(3), 1.2f);
        article.setPadding(0, ui.dp(20), 0, 0);
        reading.addView(article);
        scroll.addView(reading, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        layout.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(layout);
        resize(0);
        updateAppearance();
    }

    private Button button(LinearLayout row, String label, String description, Runnable action) {
        Button button = new Button(getContext());
        button.setText(label);
        button.setContentDescription(description);
        button.setOnClickListener(v -> action.run());
        row.addView(button, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return button;
    }

    private boolean dark() {
        return prefs.enabled("readerDark", !ui.light);
    }

    private void updateAppearance() {
        boolean dark = dark();
        layout.setBackgroundColor(dark ? 0xff19191b : 0xfffffdf7);
        var bars = WindowCompat.getInsetsController(getWindow(), layout);
        bars.setAppearanceLightStatusBars(!dark);
        bars.setAppearanceLightNavigationBars(!dark);
        heading.setTextColor(dark ? 0xfff0eee8 : Color.BLACK);
        article.setTextColor(heading.getCurrentTextColor());
        appearance.setText(dark ? "Light" : "Dark");
        appearance.setContentDescription(dark ? "Use light reader appearance" : "Use dark reader appearance");
    }

    private void resize(int delta) {
        int step = Math.max(0, Math.min(6, prefs.choice("readerSize") + delta + 2));
        if (delta != 0) prefs.choose("readerSize", step - 2);
        int size = 14 + step * 2;
        article.setTextSize(size);
        heading.setTextSize(size + 10);
        smaller.setEnabled(step > 0);
        larger.setEnabled(step < 6);
    }
}
