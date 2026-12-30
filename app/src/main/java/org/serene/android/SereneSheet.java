package org.serene.android;

import static org.serene.android.SereneChrome.*;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Color;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayDeque;

/** Floating action sheet using the active Space's backdrop and toolbar position. */
final class SereneSheet extends SerenePanel {
    private LinearLayout tiles;
    private LinearLayout navigation;
    private final LinearLayout mainMenu;
    private final FrameLayout menuPages;
    private final int pageGravity;
    private record MenuPage(LinearLayout view, int scroll) {}
    private final ArrayDeque<MenuPage> parents = new ArrayDeque<>();
    private LinearLayout currentMenu;
    private ValueAnimator menuAnimation;

    SereneSheet(Activity activity, SereneChrome ui, int accent, SpaceBackdrop background,
             boolean top, boolean secure, View icon, String title) {
        super(activity, ui, accent, background, top ? Gravity.TOP : Gravity.BOTTOM, secure);
        mainMenu = ui.column();
        currentMenu = mainMenu;
        mainMenu.addView(header(icon, title, false));
        pageGravity = top ? Gravity.TOP : Gravity.BOTTOM;
        menuPages = new FrameLayout(getContext());
        menuPages.addView(mainMenu, new FrameLayout.LayoutParams(-1, -2, pageGravity));
        body.addView(menuPages, new LinearLayout.LayoutParams(-1, -2));
    }

    private LinearLayout header(View icon, String title, boolean back) {
        LinearLayout header = ui.row();
        if (back) {
            header.addView(ui.icon(R.drawable.ic_back, TEXT,
                            parents.size() == 1 ? "Back to site menu" : "Back", this::closeSubmenu),
                    ui.dp(48), ui.dp(48));
        } else {
            header.setPadding(ui.dp(8), 0, 0, 0);
            header.addView(icon, ui.dp(23), ui.dp(23));
        }
        TextView heading = ui.title(title, 16);
        if (!back) heading.setPadding(ui.dp(12), 0, 0, 0);
        heading.setSingleLine();
        heading.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        heading.setTextDirection(View.TEXT_DIRECTION_LTR);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        if (!back) {
            header.addView(ui.icon(R.drawable.ic_close, MUTED, "Close menu", this::dismiss), ui.dp(48), ui.dp(48));
        }
        return header;
    }

    private void animateMenuChange(LinearLayout nextMenu, int scrollPosition) {
        if (menuAnimation != null) {
            menuAnimation.removeAllListeners();
            menuAnimation.cancel();
        }
        LinearLayout previousMenu = currentMenu;
        currentMenu = nextMenu;
        previousMenu.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        nextMenu.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        int width = menuPages.getWidth();
        if (width == 0 || !ValueAnimator.areAnimatorsEnabled()) {
            finishMenuChange(nextMenu, scrollPosition);
            return;
        }
        if (nextMenu.getVisibility() != View.VISIBLE) {
            nextMenu.setAlpha(0f);
            nextMenu.setVisibility(View.VISIBLE);
        }
        nextMenu.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        ScrollView scroll = (ScrollView) body.getParent();
        View decor = getWindow().getDecorView();
        int bodyPadding = body.getPaddingTop() + body.getPaddingBottom();
        int maximumHeight = ui.dp(getContext().getResources().getConfiguration().screenHeightDp)
                - decor.getPaddingTop() - decor.getPaddingBottom() - bodyPadding;
        int startHeight = Math.min(menuPages.getHeight(), scroll.getHeight() - bodyPadding);
        int endHeight = Math.min(nextMenu.getMeasuredHeight(), Math.max(startHeight, maximumHeight));
        float previousAlpha = previousMenu.getAlpha();
        float nextAlpha = nextMenu.getAlpha();
        menuAnimation = ValueAnimator.ofFloat(0f, 1f);
        menuAnimation.setDuration(260);
        menuAnimation.setInterpolator(OPEN_EASING);
        menuAnimation.addUpdateListener(animation -> {
            float t = (float) animation.getAnimatedValue();
            setMenuHeight(Math.round(startHeight + (endHeight - startHeight) * t));
            previousMenu.setAlpha(previousAlpha * (1f - t));
            nextMenu.setAlpha(nextAlpha + (1f - nextAlpha) * t);
        });
        menuAnimation.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                menuAnimation = null;
                finishMenuChange(nextMenu, scrollPosition);
            }
        });
        menuAnimation.start();
    }

    private void finishMenuChange(LinearLayout nextMenu, int scrollPosition) {
        for (int i = menuPages.getChildCount() - 1; i >= 0; i--) {
            View child = menuPages.getChildAt(i);
            if (child == nextMenu) continue;
            if (parents.stream().anyMatch(parent -> parent.view() == child)) {
                child.setVisibility(View.GONE);
                child.setAlpha(1f);
            } else menuPages.removeViewAt(i);
        }
        nextMenu.setVisibility(View.VISIBLE);
        nextMenu.setAlpha(1f);
        setMenuHeight(-2);
        ScrollView scroll = (ScrollView) body.getParent();
        scroll.post(() -> {
            if (currentMenu == nextMenu) scroll.scrollTo(0, scrollPosition);
        });
    }

    private void setMenuHeight(int height) {
        var params = menuPages.getLayoutParams();
        if (params.height != height) {
            params.height = height;
            menuPages.setLayoutParams(params);
        }
    }

    void openSubmenu(String title, Runnable populate) {
        ScrollView scroll = (ScrollView) body.getParent();
        LinearLayout previousMenu = currentMenu;
        parents.push(new MenuPage(previousMenu, scroll.getScrollY()));
        LinearLayout submenu = ui.column();
        submenu.addView(header(null, title, true));
        currentMenu = submenu;
        populate.run();
        currentMenu = previousMenu;
        submenu.setVisibility(View.GONE);
        menuPages.addView(submenu, new FrameLayout.LayoutParams(-1, -2, pageGravity));
        animateMenuChange(submenu, 0);
        scroll.scrollTo(0, 0);
    }

    private void closeSubmenu() {
        if (parents.isEmpty()) return;
        MenuPage parent = parents.pop();
        animateMenuChange(parent.view(), parent.scroll());
    }

    @Override protected void onStop() {
        if (menuAnimation != null) menuAnimation.end();
        super.onStop();
    }

    @Override public void onBackPressed() {
        if (!parents.isEmpty()) closeSubmenu();
        else super.onBackPressed();
    }

    private Runnable choose(Runnable action) {
        return () -> {
            if (menuAnimation != null) return;
            dismiss();
            action.run();
        };
    }

    void tile(int icon, String title, String description, boolean enabled, Runnable action) {
        addTile(icon, title, description, enabled, choose(action));
    }

    void submenuTile(int icon, String title, String description, Runnable populate) {
        addTile(icon, title, description, true, () -> {
            if (menuAnimation == null) openSubmenu(title, populate);
        });
    }

    View currentPage() {
        return currentMenu;
    }

    void section(String text) {
        TextView heading = ui.title(text, 14);
        heading.setTextColor(accent);
        heading.setPadding(ui.dp(10), ui.dp(12), 0, ui.dp(3));
        androidx.core.view.ViewCompat.setAccessibilityHeading(heading, true);
        currentMenu.addView(heading);
    }

    void submenuWithSummary(int icon, String title, String summary, Runnable populate) {
        addRow(icon, title, true, 0f, () -> {
            if (menuAnimation == null) openSubmenu(title, populate);
        }, summary);
    }

    void message(String text) {
        TextView message = ui.text(text, 15, MUTED);
        message.setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(12));
        currentMenu.addView(message);
    }

    void submenuRow(int icon, String title, boolean enabled, Runnable populate) {
        rowKeepingOpen(icon, title, enabled, () -> openSubmenu(title, populate));
    }

    void rowKeepingOpen(int icon, String title, boolean enabled, Runnable action) {
        addRow(icon, title, enabled, 0f, () -> {
            if (menuAnimation == null) action.run();
        });
    }

    private void addTile(int icon, String title, String description, boolean enabled, Runnable action) {
        if (tiles == null) {
            tiles = ui.row();
            tiles.setPadding(0, ui.dp(5), 0, ui.dp(7));
            mainMenu.addView(tiles);
        }
        LinearLayout tile = actionTile(tiles, ui, accent, icon, title, description);
        ui.action(tile, TILE, 16, action);
        tile.setEnabled(enabled);
        if (!enabled) tile.setAlpha(.42f);
    }

    static LinearLayout actionTile(LinearLayout row, SereneChrome ui, int accent, int icon,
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
        return addRow(icon, title, enabled, iconRotation, choose(action));
    }

    private LinearLayout addRow(int icon, String title, boolean enabled, float iconRotation, Runnable select) {
        return addRow(icon, title, enabled, iconRotation, select, null);
    }

    private LinearLayout addRow(int icon, String title, boolean enabled, float iconRotation,
                                Runnable select, String summary) {
        LinearLayout row = ui.row();
        row.setMinimumHeight(ui.dp(49));
        row.setPadding(0, ui.dp(6), ui.dp(10), ui.dp(6));
        View rowIcon = ui.icon(icon, accent, null, null);
        row.addView(rowIcon, ui.dp(42), ui.dp(32));
        TextView label = ui.text(title, 16, TEXT);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -2, 1);
        if (summary == null) {
            row.addView(label, size);
            row.setContentDescription(title);
        } else {
            LinearLayout labels = ui.column();
            labels.addView(label);
            labels.addView(ui.text(summary, 13, MUTED));
            row.addView(labels, size);
            row.addView(ui.icon(R.drawable.ic_next, MUTED, null, null), ui.dp(20), ui.dp(20));
            row.setContentDescription(title + ", " + summary);
        }
        ui.action(row, Color.TRANSPARENT, 14, iconRotation == 0f ? select : () -> {
            row.setClickable(false);
            rowIcon.animate().rotationBy(iconRotation).setDuration(180).withEndAction(() -> {
                if (isShowing()) select.run();
            }).start();
        });
        row.setEnabled(enabled);
        if (!enabled) row.setAlpha(.42f);
        currentMenu.addView(row);
        return row;
    }

    void navigation(int icon, String label, boolean enabled, Runnable action) {
        if (navigation == null) {
            navigation = ui.row();
            navigation.setBackground(ui.surface(TILE, 17));
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, ui.dp(52));
            size.topMargin = ui.dp(8);
            mainMenu.addView(navigation, size);
        }
        View button = ui.icon(icon, TEXT, label, choose(action));
        button.setEnabled(enabled);
        if (!enabled) button.setAlpha(.33f);
        navigation.addView(button, new LinearLayout.LayoutParams(0, -1, 1));
    }
}
