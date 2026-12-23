package org.zenandroid;

import static org.zenandroid.ZenChrome.*;

import android.app.Activity;
import android.graphics.Color;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Floating action sheet using the active Space's backdrop and toolbar position. */
final class ZenSheet extends ZenPanel {
    private final LinearLayout tiles;
    private final LinearLayout navigation;

    ZenSheet(Activity activity, ZenChrome ui, int accent, SpaceBackdrop background,
             boolean top, boolean secure, View icon, String title) {
        super(activity, ui, accent, background, top ? Gravity.TOP : Gravity.BOTTOM, secure);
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
        LinearLayout tile = actionTile(tiles, ui, accent, icon, title, description);
        ui.action(tile, TILE, 16, choose(action));
        tile.setEnabled(enabled);
        if (!enabled) tile.setAlpha(.42f);
    }

    static LinearLayout actionTile(LinearLayout row, ZenChrome ui, int accent, int icon,
                                   String title, String description) {
        LinearLayout tile = ui.column();
        tile.setGravity(Gravity.CENTER);
        tile.setMinimumHeight(ui.dp(76));
        tile.setPadding(ui.dp(2), ui.dp(10), ui.dp(2), ui.dp(10));
        tile.setBackground(ui.surface(TILE, 16));
        tile.addView(ui.icon(icon, accent, null, null), ui.dp(28), ui.dp(28));
        TextView label = ui.title(title, 13);
        label.setGravity(Gravity.CENTER);
        label.setPadding(0, ui.dp(5), 0, 0);
        tile.addView(label);
        tile.setContentDescription(description);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -1, 1);
        if (row.getChildCount() != 0) size.setMarginStart(ui.dp(8));
        row.addView(tile, size);
        return tile;
    }

    LinearLayout row(int icon, String title, boolean enabled, Runnable action) {
        return row(icon, title, enabled, 0f, action);
    }

    LinearLayout row(int icon, String title, boolean enabled, float iconRotation, Runnable action) {
        LinearLayout row = ui.row();
        row.setMinimumHeight(ui.dp(49));
        row.setPadding(0, ui.dp(6), ui.dp(10), ui.dp(6));
        View rowIcon = ui.icon(icon, accent, null, null);
        row.addView(rowIcon, ui.dp(42), ui.dp(32));
        row.addView(ui.text(title, 16, TEXT), new LinearLayout.LayoutParams(0, -2, 1));
        row.setContentDescription(title);
        Runnable select = choose(action);
        ui.action(row, Color.TRANSPARENT, 14, iconRotation == 0f ? select : () -> {
            row.setClickable(false);
            rowIcon.animate().rotationBy(iconRotation).setDuration(180).withEndAction(() -> {
                if (isShowing()) select.run();
            }).start();
        });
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
}
