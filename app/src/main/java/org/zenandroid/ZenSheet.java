package org.zenandroid;

import static org.zenandroid.ZenChrome.*;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.ColorDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Floating action sheet using the active Space's backdrop and toolbar position. */
final class ZenSheet extends Dialog {
    private final ZenChrome ui;
    private final int accent;
    private final LinearLayout body;
    private final LinearLayout tiles;
    private final LinearLayout navigation;
    private final ScrollView panel;
    private final boolean top;
    private Runnable onClose = () -> {};

    void onClose(Runnable callback) {
        Runnable previous = onClose;
        onClose = () -> {
            previous.run();
            callback.run();
        };
    }

    ZenSheet(Activity activity, ZenChrome ui, int accent, SpaceBackdrop background,
             boolean top, boolean secure, View icon, String title) {
        super(activity);
        this.ui = ui;
        this.accent = accent;
        this.top = top;
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window window = getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setGravity((top ? Gravity.TOP : Gravity.BOTTOM) | Gravity.CENTER_HORIZONTAL);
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
        window.getDecorView().setPadding(ui.dp(9), ui.dp(9), ui.dp(9), ui.dp(9));

        LinearLayout header = ui.row();
        header.setPadding(ui.dp(8), 0, 0, 0);
        header.addView(icon, ui.dp(23), ui.dp(23));
        TextView heading = ui.title(title, 16);
        heading.setPadding(ui.dp(12), 0, 0, 0);
        heading.setSingleLine();
        heading.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        heading.setTextDirection(View.TEXT_DIRECTION_LTR);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        header.addView(ui.icon(R.drawable.ic_close, MUTED, "Close menu", this::dismiss), ui.dp(48), ui.dp(48));
        body.addView(header);
        tiles = ui.row();
        navigation = ui.row();
        navigation.setBackground(ui.surface(TILE, 17));
    }

    private Runnable choose(Runnable action) {
        return () -> {
            dismiss();
            action.run();
        };
    }

    void tile(int icon, String title, String description, boolean enabled, Runnable action) {
        if (tiles.getParent() == null) {
            tiles.setPadding(0, ui.dp(5), 0, ui.dp(7));
            body.addView(tiles);
        }
        LinearLayout tile = ui.column();
        tile.setGravity(Gravity.CENTER);
        tile.setMinimumHeight(ui.dp(76));
        tile.setPadding(ui.dp(2), ui.dp(10), ui.dp(2), ui.dp(10));
        tile.addView(ui.icon(icon, accent, null, null), ui.dp(28), ui.dp(28));
        TextView label = ui.title(title, 13);
        label.setGravity(Gravity.CENTER);
        label.setPadding(0, ui.dp(5), 0, 0);
        tile.addView(label);
        tile.setContentDescription(description);
        ui.action(tile, TILE, 16, choose(action));
        tile.setEnabled(enabled);
        if (!enabled) tile.setAlpha(.42f);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -1, 1);
        if (tiles.getChildCount() != 0) size.setMarginStart(ui.dp(8));
        tiles.addView(tile, size);
    }

    LinearLayout row(int icon, String title, boolean enabled, Runnable action) {
        LinearLayout row = ui.row();
        row.setMinimumHeight(ui.dp(49));
        row.setPadding(0, ui.dp(6), ui.dp(10), ui.dp(6));
        row.addView(ui.icon(icon, accent, null, null), ui.dp(42), ui.dp(32));
        row.addView(ui.text(title, 16, TEXT), new LinearLayout.LayoutParams(0, -2, 1));
        row.setContentDescription(title);
        ui.action(row, Color.TRANSPARENT, 14, choose(action));
        row.setEnabled(enabled);
        if (!enabled) row.setAlpha(.42f);
        body.addView(row);
        return row;
    }

    void navigation(int icon, String label, boolean enabled, Runnable action) {
        if (navigation.getParent() == null) {
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, ui.dp(52));
            size.topMargin = ui.dp(8);
            body.addView(navigation, size);
        }
        View button = ui.icon(icon, TEXT, label, choose(action));
        button.setEnabled(enabled);
        if (!enabled) button.setAlpha(.33f);
        navigation.addView(button, new LinearLayout.LayoutParams(0, -1, 1));
    }

    @Override public void show() {
        super.show();
        int width = getContext().getResources().getDisplayMetrics().widthPixels;
        getWindow().setLayout(Math.min(width, ui.dp(480)), -2);
        panel.setTranslationY(ui.dp(top ? -16 : 16));
        panel.setAlpha(0f);
        panel.animate().translationY(0).alpha(1).setDuration(155).start();
    }
}
