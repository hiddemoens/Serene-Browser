package org.serene.android;

import static org.serene.android.SereneChrome.*;

import org.serene.android.BrowserActivity.Screen;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Color;
import android.graphics.PointF;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.view.OneShotPreDrawListener;

import java.util.HashMap;
import java.util.List;

final class DownloadControls {
    private final BrowserActivity activity;

    DownloadControls(BrowserActivity activity) {
        this.activity = activity;
    }

    static final int DOWNLOAD_BUBBLE_SIZE = 46;
    DownloadIndicator downloadIndicator;
    DownloadIndicator sidebarDownloads;
    FrameLayout downloadShortcut;
    private WebsiteDownloads.Transfer displayedDownload;
    ValueAnimator downloadAbsorption;
    final Runnable hideDownload = this::dismissDownloadBubble;
    private final HashMap<String, TextView> downloadStatuses = new HashMap<>();

    void openDownloads() {
        if (activity.miniBrowser == null) activity.libraryScreen.libraryBack = activity.screen;
        activity.show(Screen.DOWNLOADS);
    }

    Screen downloadsBack() {
        return activity.miniBrowser == null ? activity.libraryScreen.libraryBack : Screen.PAGE;
    }

    void renderDownloads() {
        LinearLayout body = activity.browserSettings.settingsPage("Downloads", downloadsBack());
        downloadStatuses.clear();
        List<WebsiteDownloads.Entry> entries = activity.websiteDownloads.entries();
        if (entries.isEmpty()) body.addView(activity.browserSettings.section("No downloads"));
        for (WebsiteDownloads.Entry entry : entries) {
            LinearLayout row = activity.ui.row();
            row.setMinimumHeight(activity.ui.dp(67));
            row.addView(activity.ui.icon(R.drawable.ic_downloads, activity.accent(), null, null),
                    new LinearLayout.LayoutParams(activity.ui.dp(43), activity.ui.dp(44)));
            LinearLayout text = activity.browserSettings.rowText(entry.name(), entry.status());
            row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
            if (entry.complete()) {
                activity.ui.action(row, Color.TRANSPARENT, 13, () -> activity.websiteDownloads.open(entry));
                row.addView(activity.ui.icon(R.drawable.ic_menu, MUTED, "Options for " + entry.name(),
                        () -> showDownloadOptions(entry)), activity.square(48));
                activity.ui.bindLongClick(row, () -> showDownloadOptions(entry));
            }
            body.addView(row);
            downloadStatuses.put(entry.id(), (TextView) text.getChildAt(1));
        }
    }

    private void showDownloadOptions(WebsiteDownloads.Entry entry) {
        activity.popup(R.drawable.ic_downloads, entry.name())
                .setItems(new String[]{"View in Files", "Delete file"}, (dialog, index) -> {
                    if (index == 0) activity.websiteDownloads.viewInFiles(entry);
                    else activity.popup(R.drawable.ic_trash, "Delete downloaded file?")
                            .setMessage(entry.name())
                            .cancelButton("Cancel")
                            .confirm("Delete", true, () -> activity.websiteDownloads.delete(entry))
                            .show();
                }).cancelButton("Cancel").show();
    }

    void updateDownloads(boolean rebuild, boolean downloadStarted, PointF origin) {
        updateDownloadIndicator(downloadStarted, origin);
        if (activity.screen != Screen.DOWNLOADS || activity.isDestroyed()) return;
        if (rebuild) activity.show(Screen.DOWNLOADS);
        else for (WebsiteDownloads.Entry entry : activity.websiteDownloads.entries()) {
            TextView status = downloadStatuses.get(entry.id());
            if (status != null) status.setText(entry.status());
        }
    }

    CharSequence compactDownloadStatus() {
        if (displayedDownload == null || downloadIndicator.getVisibility() != View.VISIBLE) return "";
        return switch (displayedDownload.state()) {
            case ACTIVE -> "Downloading";
            case SAVED -> "Download saved";
            case FAILED -> "Download failed";
        };
    }

    private void updateDownloadIndicator(boolean started, PointF origin) {
        if (downloadIndicator == null || activity.isDestroyed()) return;
        var transfer = activity.websiteDownloads.transfer();
        if (java.util.Objects.equals(transfer, displayedDownload)) return;
        cancelDownloadAbsorption();
        displayedDownload = transfer;
        activity.root.removeCallbacks(hideDownload);
        if (transfer == null) {
            setDownloadVisible(false, false);
            return;
        }
        downloadIndicator.showTransfer(transfer);
        setDownloadVisible(true, started);
        if (started && activity.foreground && activity.screen == Screen.PAGE && ValueAnimator.areAnimatorsEnabled()) {
            OneShotPreDrawListener.add(activity.content, () -> animateDownloadToIndicator(origin));
        }
        if (transfer.state() != WebsiteDownloads.TransferState.ACTIVE) activity.root.postDelayed(hideDownload, 3200);
    }

    private void setDownloadVisible(boolean visible, boolean animate) {
        boolean changed = (downloadIndicator.getVisibility() == View.VISIBLE) != visible;
        downloadIndicator.setVisibility(visible ? View.VISIBLE : View.GONE);
        placeDownloadIndicator(changed && activity.foreground && (!visible || animate));
        if (activity.pageControls.compactPage()) activity.pageControls.updateToolbar();
    }

    private void dismissDownloadBubble() {
        if (!activity.foreground || displayedDownload == null
                || displayedDownload.state() != WebsiteDownloads.TransferState.SAVED || !downloadShortcut.isShown()
                || !ValueAnimator.areAnimatorsEnabled()) {
            setDownloadVisible(false, false);
            return;
        }
        downloadShortcut.animate().cancel();
        var absorption = activity.toolbar.getParent() == activity.content && activity.toolbar.isShown() && !activity.pageControls.barHidden
                && !activity.toolbar.pillBounds().isEmpty()
                ? activity.pageControls.dockAnimation(0f) : null;
        if (absorption == null) absorption = DownloadMotion.collapse(downloadShortcut);
        downloadAbsorption = absorption;
        absorption.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (downloadAbsorption != animation) return;
                downloadAbsorption = null;
                setDownloadVisible(false, false);
            }
        });
        absorption.start();
    }

    void cancelDownloadAbsorption() {
        var absorption = downloadAbsorption;
        downloadAbsorption = null;
        if (absorption != null) absorption.cancel();
    }

    void placeDownloadIndicator() {
        placeDownloadIndicator(false);
    }

    private void placeDownloadIndicator(boolean animate) {
        int previous = downloadShortcut.getVisibility();
        boolean visible = downloadIndicator.getVisibility() == View.VISIBLE;
        boolean inSidebar = activity.workspaceSidebar.getVisibility() == View.VISIBLE && sidebarDownloads.getParent() != null;
        int color = activity.accent();
        sidebarDownloads.showTransfer(visible ? displayedDownload : null);
        sidebarDownloads.theme(visible ? color : activity.ui.resolve(TEXT));
        downloadIndicator.theme(color);
        downloadShortcut.setVisibility(activity.screen == Screen.PAGE && activity.fullscreenSession == null && visible && !inSidebar
                ? View.VISIBLE : View.GONE);
        if (previous != downloadShortcut.getVisibility()) activity.pageControls.resizeForDownload(animate);
    }

    void positionDownloadShortcut(int gravity, int clearance, int sideMargin) {
        var params = (FrameLayout.LayoutParams) downloadShortcut.getLayoutParams();
        boolean bottom = (gravity & Gravity.VERTICAL_GRAVITY_MASK) == Gravity.BOTTOM;
        int top = bottom ? 0 : clearance;
        int bottomMargin = bottom ? clearance : 0;
        if (params.gravity == gravity && params.topMargin == top && params.bottomMargin == bottomMargin
                && params.getMarginEnd() == sideMargin && params.getMarginStart() == sideMargin) return;
        params.gravity = gravity;
        params.topMargin = top;
        params.bottomMargin = bottomMargin;
        params.setMarginStart(sideMargin);
        params.setMarginEnd(sideMargin);
        downloadShortcut.setLayoutParams(params);
    }

    private void animateDownloadToIndicator(PointF tap) {
        if (!activity.foreground || activity.screen != Screen.PAGE || downloadIndicator.getVisibility() != View.VISIBLE) return;
        boolean inSidebar = sidebarDownloads.isShown();
        View destination = inSidebar ? sidebarDownloads : downloadShortcut;
        if (!destination.isShown()) return;
        var paper = activity.ui.icon(R.drawable.ic_downloads, activity.accent(), null, null);
        paper.setBackground(activity.backdrop());
        paper.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        paper.setClipToOutline(true);
        paper.setElevation(activity.ui.dp(inSidebar ? 16 : 12));
        DownloadMotion.fly(inSidebar ? activity.workspaceViewport : activity.content, activity.toolbar, destination, paper,
                activity.ui.dp(inSidebar ? 32 : 42), tap, activity.ui, this::landDownloadIcon);
    }

    private void landDownloadIcon() {
        if (downloadAbsorption != null || !downloadShortcut.isShown()) return;
        downloadShortcut.animate().cancel();
        downloadShortcut.animate().scaleX(1.13f).scaleY(.88f).setDuration(90)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> downloadShortcut.animate().scaleX(1).scaleY(1).setDuration(180)
                        .setInterpolator(new OvershootInterpolator(.8f)).start())
                .start();
    }
}
