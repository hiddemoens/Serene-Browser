package org.serene.android;

import static org.serene.android.SereneChrome.*;
import static org.serene.android.WebLinks.*;
import static org.serene.android.WorkspaceStore.*;

import org.serene.android.BrowserActivity.Screen;

import android.animation.ValueAnimator;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Rect;
import android.net.Uri;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.browser.customtabs.CustomTabsCallback;
import androidx.core.graphics.ColorUtils;
import androidx.core.view.WindowInsetsCompat;

import org.mozilla.geckoview.GeckoSession;

final class PageControls {
    private final BrowserActivity activity;

    PageControls(BrowserActivity activity) {
        this.activity = activity;
    }

    private LinearLayout compactControls;
    private ImageView compactGlobe;
    private TextView compactSite;
    private TextView compactOpen;
    boolean barHidden;
    boolean barDismissed;
    final ToolbarScroll toolbarScroll = new ToolbarScroll();
    private Tab outlinedTab;
    Tab animatedPageLoad;
    int animatedPageGeneration;

    void updatePageBackground() {
        Tab tab = activity.sessionController.current();
        int color = activity.fullscreenSession != null ? Color.BLACK
                : tab != null && tab.siteColor != null ? tab.siteColor : activity.ui.resolve(PANEL);
        boolean tabletPage = activity.screen == Screen.PAGE && activity.workspaceSidebar.getVisibility() == View.VISIBLE
                && activity.sidebarController.sidebarPresentation == WorkspaceSidebar.Presentation.DOCKED;
        if (tabletPage) activity.content.setBackground(activity.ui.surface(color, 12));
        else if (activity.screen == Screen.PAGE) activity.root.setBackgroundColor(color);
        boolean lightBars = activity.screen == Screen.PAGE && !tabletPage
                ? ColorUtils.calculateLuminance(color) > .179 : activity.ui.light;
        activity.systemBars.setAppearanceLightStatusBars(lightBars);
        activity.systemBars.setAppearanceLightNavigationBars(lightBars);
    }

    void updateWorkspaceFrame(boolean tabletPage) {
        int gutter = tabletPage ? activity.ui.dp(3) : 0;
        var params = (LinearLayout.LayoutParams) activity.content.getLayoutParams();
        int outer = tabletPage ? activity.ui.dp(6) : 0;
        if (params.getMarginStart() != gutter || params.getMarginEnd() != outer) {
            params.setMarginStart(gutter);
            params.setMarginEnd(outer);
            activity.content.setLayoutParams(params);
        }
        activity.content.setClipToOutline(tabletPage);
        if (tabletPage) activity.root.setBackground(activity.backdrop());
        else activity.content.setBackground(null);
        updatePageBackground();
    }

    void scheduleSiteColor() {
        activity.browser.removeCallbacks(activity.sampleSiteColor);
        if (activity.screen == Screen.PAGE && activity.fullscreenSession == null && activity.sessionController.current() != null
                && activity.sessionController.current().hasPainted && isWebUrl(activity.sessionController.current().url)) {
            activity.browser.postDelayed(activity.sampleSiteColor, 80);
        }
    }

    void sampleSiteColor() {
        Tab tab = activity.sessionController.current();
        if (activity.screen != Screen.PAGE || activity.fullscreenSession != null || tab == null
                || activity.browser.getSession() != tab.session || !tab.hasPainted || !isWebUrl(tab.url)) return;
        Integer color = activity.browser.topEdgeColor();
        if (color != null && !color.equals(tab.siteColor)) {
            tab.siteColor = color;
            updatePageBackground();
        }
    }

    void updateSearchLoadOutline() {
        Tab tab = activity.screen == Screen.PAGE && activity.fullscreenSession == null ? activity.sessionController.current() : null;
        int progress = tab == null ? 100 : tab.loadProgress;
        Space space = activity.currentSpace();
        int primary = activity.accent(space);
        int[] stops = space == null ? new int[0] : activity.prefs.gradient(space);
        int secondary = stops.length > 1 ? activity.themeAccent(stops[1], true) : primary;
        int refreshAccent = stops.length > 0 ? stops[Math.min(1, stops.length - 1)]
                : COLORS[space == null ? 2 : activity.prefs.palette(space)];
        activity.searchLoadOutline.update(progress, primary, secondary, tab != null && tab == outlinedTab);
        activity.searchLoadOutline.setRefreshAccent(refreshAccent);
        activity.hiddenSidebarRefreshOutline.setColors(primary, secondary);
        activity.hiddenSidebarRefreshOutline.setRefreshAccent(refreshAccent);
        activity.homeSyncOutline.setColors(primary, secondary);
        if (tab != outlinedTab) {
            animatedPageLoad = null;
            activity.searchLoadOutline.clearPageRefresh();
            activity.hiddenSidebarRefreshOutline.clearPageRefresh();
        }
        outlinedTab = tab;
        if (tab != null && tab.loading && !barHidden && activity.toolbar.isShown()
                && (animatedPageLoad != tab || animatedPageGeneration < tab.documentGeneration)) {
            animatedPageLoad = tab;
            animatedPageGeneration = tab.documentGeneration;
            activity.searchLoadOutline.beginPageRefresh(false);
            activity.searchLoadOutline.setPageRefreshProgress(progress);
        }
    }

    void setupToolbar() {
        activity.toolbar = new PageToolbar(activity, activity.prefs.choice("toolbar") == 1, this::dismissBar);
        activity.searchLoadOutline = new SearchLoadOutline(activity.ui.dp(2));
        activity.homeSyncOutline = new SearchLoadOutline(activity.ui.dp(2));
        int glow = activity.searchLoadOutline.glowOutset();
        activity.sidebarAddress.setPadding(activity.ui.dp(17), glow, activity.ui.dp(17), Math.max(activity.ui.dp(8), glow));

        activity.field = activity.ui.row();
        activity.addressIcon = activity.ui.icon(R.drawable.ic_search, MUTED, null, null);
        activity.field.addView(activity.addressIcon, new LinearLayout.LayoutParams(activity.ui.dp(34), -1));
        activity.address = new EditText(activity);
        activity.address.setBackground(null);
        activity.address.setPadding(0, 0, activity.ui.dp(8), 0);
        activity.address.setSingleLine();
        activity.address.setSelectAllOnFocus(true);
        activity.address.setTextColor(activity.ui.resolve(TEXT));
        activity.address.setSaveEnabled(false);
        activity.address.setHintTextColor(activity.ui.resolve(MUTED));
        activity.address.setTextSize(15);
        activity.address.setHint("Search or enter address");
        activity.address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        activity.address.setImeOptions(EditorInfo.IME_ACTION_GO);
        activity.address.setOnFocusChangeListener((view, focused) -> {
            updateToolbar();
            if (focused) setBarHidden(false, true);
            if (activity.toolbar.getParent() == activity.content && activity.screen == Screen.PAGE && !compactPage()) {
                animateAddressFocus(focused);
            }
        });
        Runnable openTypedCommand = () -> {
            String value = activity.address.getText().toString();
            if (activity.address.hasFocus() && value.startsWith(">")) activity.openCommandPalette(value.substring(1).trim());
        };
        activity.address.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                activity.address.removeCallbacks(openTypedCommand);
                if (activity.address.hasFocus() && text.length() > 0 && text.charAt(0) == '>')
                    activity.address.postDelayed(openTypedCommand, 250);
            }
            @Override public void afterTextChanged(android.text.Editable value) {}
        });
        activity.address.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_GO) return false;
            String value = activity.address.getText().toString().trim();
            if (value.startsWith(">")) {
                activity.address.removeCallbacks(openTypedCommand);
                activity.openCommandPalette(value.substring(1).trim());
                return true;
            }
            if (!value.isEmpty()) {
                activity.ui.haptics.play(view);
                activity.hideKeyboard();
                String destination = addressUrl(value, activity.store.searchShortcuts, activity.store.searchEngine);
                Space route = activity.tabNavigation.routingTarget(destination, false);
                if (route != null && route != activity.currentSpace()) {
                    activity.tabNavigation.openRoutedTab(route, destination, activity.tabNavigation.routeContainer(route, activity.sessionController.current().containerId));
                    return true;
                }
                if (activity.screen == Screen.SPACE && !BrowserActivity.BLANK.equals(activity.sessionController.current().url)) {
                    activity.tabNavigation.openTab(destination, activity.currentSpace().containerId);
                } else {
                    Tab tab = activity.sessionController.current();
                    boolean loaded = tab.session.isOpen();
                    tab.url = destination;
                    if (loaded) tab.session.loadUri(destination);
                    else {
                        tab.sessionState = null;
                        activity.tabNavigation.select(tab);
                    }
                    updateToolbar();
                }
                activity.show(Screen.PAGE);
            }
            return true;
        });
        activity.field.addView(activity.address, new LinearLayout.LayoutParams(0, -1, 1));
        activity.toolbar.addView(activity.field, new LinearLayout.LayoutParams(0, activity.ui.dp(BrowserActivity.SEARCH_FIELD_HEIGHT), 1));

        activity.spaceButton = activity.ui.icon(R.drawable.ic_house, TEXT, "Open Space", () -> {
            activity.hideKeyboard();
            activity.show(Screen.SPACE, isWebUrl(activity.sessionController.current().url) ? activity.essentialTiles.capturePageReturn(null, activity.sessionController.current()) : null);
        });
        LinearLayout.LayoutParams spaceSize = new LinearLayout.LayoutParams(activity.ui.dp(48), activity.ui.dp(48));
        spaceSize.setMarginStart(activity.ui.dp(7));
        activity.toolbar.addView(activity.spaceButton, spaceSize);
        activity.pageMenu = activity.ui.icon(R.drawable.ic_menu, TEXT, "Page menu", activity.pageActions::showPageMenu);
        activity.toolbar.addView(activity.pageMenu, new LinearLayout.LayoutParams(activity.ui.dp(48), activity.ui.dp(48)));

        compactControls = activity.ui.row();
        compactControls.setVisibility(View.GONE);
        activity.toolbar.addView(compactControls, new LinearLayout.LayoutParams(0, -1, 1));
        compactControls.addView(activity.ui.icon(R.drawable.ic_close, TEXT, "Close", activity.tabNavigation::leaveBrowserTask),
                activity.square(48));
        compactGlobe = activity.ui.icon(R.drawable.ic_globe, MUTED, null, null);
        compactControls.addView(compactGlobe, activity.square(25));
        compactSite = activity.ui.title("", 14);
        compactSite.setSingleLine(true);
        compactSite.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        compactSite.setTextDirection(View.TEXT_DIRECTION_LTR);
        compactSite.setPaddingRelative(activity.ui.dp(3), 0, activity.ui.dp(9), 0);
        compactControls.addView(compactSite, new LinearLayout.LayoutParams(0, -2, 1));

        compactOpen = activity.ui.title("Open in Serene", 13);
        compactOpen.setGravity(Gravity.CENTER);
        compactOpen.setSingleLine(true);
        compactOpen.setEllipsize(TextUtils.TruncateAt.END);
        compactOpen.setMaxWidth(activity.ui.dp(152));
        compactOpen.setPaddingRelative(activity.ui.dp(10), 0, activity.ui.dp(14), 0);
        compactOpen.setTooltipText("Open in Serene");
        activity.ui.action(compactOpen, Color.TRANSPARENT, 22, this::expandExternalPage);
        compactControls.addView(compactOpen, new LinearLayout.LayoutParams(-2, activity.ui.dp(44)));
    }

    boolean compactPage() {
        return activity.screen == Screen.PAGE && activity.miniBrowser != null;
    }

    private void expandExternalPage() {
        if (activity.miniBrowser == null) return;
        Space space = activity.miniBrowser.space();
        Tab tab = activity.sessionController.current();
        activity.miniBrowser.tabs().tabs.remove(tab);
        discardMiniBrowser();
        if (activity.privateSpace == null) activity.store.active = space;
        activity.tabNavigation.restoreRoutingDestination(space).tabs.add(tab);
        activity.tabNavigation.select(tab);
        activity.externalTabId = tab.id;
        activity.sessionController.snapshotTabs();
        activity.scheduleChanges();
        activity.show(Screen.PAGE);
    }

    Screen discardMiniBrowser() {
        BrowserActivity.MiniBrowser closed = activity.miniBrowser;
        activity.miniBrowser = null;
        closed.notifyClient(CustomTabsCallback.TAB_HIDDEN);
        activity.pageActions.dismissPageContextMenu();
        for (Tab tab : closed.tabs().tabs) activity.sessionController.releaseTab(tab);
        return closed.previousScreen();
    }

    void dismissMiniBrowser() {
        Screen previous = discardMiniBrowser();
        if (activity.sessionController.current() == null) activity.sessionController.restoreSpace();
        activity.show(previous);
    }

    private ValueAnimator focusMotion;
    private float editing;

    private void animateAddressFocus(boolean focused) {
        if (focusMotion != null) focusMotion.cancel();
        focusMotion = Jelly.spring(editing, focused ? 1f : 0f);
        focusMotion.addUpdateListener(frame -> setEditing((float) frame.getAnimatedValue()));
        focusMotion.start();
    }

    private void setEditing(float progress) {
        editing = progress;
        // Keep the menu accessible, collapse Home into the field while typing.
        View home = activity.spaceButton;
        var params = (LinearLayout.LayoutParams) home.getLayoutParams();
        params.width = Math.round(activity.ui.dp(48) * (1f - progress));
        params.setMarginStart(Math.round(activity.ui.dp(7) * (1f - progress)));
        home.setLayoutParams(params);
        home.setAlpha(1f - Jelly.smooth(progress * 2f));
        home.setScaleY(1f - .35f * progress);
        home.setEnabled(progress == 0f);
        home.setImportantForAccessibility(progress == 0f ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO : View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        activity.pageMenu.setScaleX(1f + .12f * (float) Math.sin(progress * Math.PI));
    }

    private ValueAnimator release;
    private float tension;
    private ValueAnimator reveal;

    private void resetReveal() {
        if (reveal == null) return;
        reveal.cancel();
        reveal = null;
        activity.toolbar.setReveal(1f, 1f, 1f, 0f);
    }

    private void animateReveal(PageToolbar bar, float offscreen, boolean hiding) {
        float from = reveal != null ? (float) reveal.getAnimatedValue() : hiding ? 1f : 0f;
        // Skip the arrival bounce on departure. Both points have the full pill contour.
        if (hiding && from == 1f) from = .73f;
        if (reveal != null) reveal.cancel();
        float to = hiding ? 0f : 1f;
        reveal = ValueAnimator.ofFloat(from, to);
        reveal.setDuration(Math.round((hiding ? 440 : 470) * Math.abs(to - from)));
        reveal.setInterpolator(new android.view.animation.LinearInterpolator());
        reveal.addUpdateListener(frame -> {
            float t = (float) frame.getAnimatedValue();
            // Run one contour in both directions, including mid-gesture reversals.
            float lift = Jelly.smooth(t / .49f);
            float neck = Math.signum(offscreen) * (1f - Jelly.smooth((t - .27f) / .23f));
            float open = Jelly.smooth((t - .16f) / .57f);
            float rebound = (float) Math.sin(Math.max(0f, t - .73f) * Math.PI / .27f);
            float height = .78f + .22f * lift - .12f * (float) Math.sin(open * Math.PI) + .05f * rebound;
            bar.setTranslationY(offscreen * (1f - lift));
            bar.setReveal(open * (1f - .025f * rebound), height, Jelly.smooth((t - .56f) / .18f), neck);
            if (t == 0f && barDismissed && activity.toolbar == bar) bar.setVisibility(View.INVISIBLE);
        });
        reveal.start();
    }

    void pullToolbar(float amount) {
        if (release != null) {
            release.cancel();
            release = null;
        }
        if (amount <= 0f && tension > 0f) {
            release = ValueAnimator.ofFloat(tension, 0f);
            release.setDuration(380);
            release.setInterpolator(Jelly::settle);
            release.addUpdateListener(frame -> stretchToolbar((float) frame.getAnimatedValue()));
            release.start();
        } else {
            stretchToolbar(amount);
        }
    }

    private void stretchToolbar(float amount) {
        tension = amount;
        activity.toolbar.setScaleY(1f + .11f * amount);
        activity.toolbar.setScaleX(1f - .018f * amount);
    }

    void positionBar(Screen next) {
        if (release != null) release.cancel();
        resetReveal();
        stretchToolbar(0f);
        if (focusMotion != null) focusMotion.cancel();
        setEditing(next == Screen.PAGE && activity.address.hasFocus() && activity.miniBrowser == null
                && activity.sidebarController.workspaceSidebarWidth() == 0 ? 1f : 0f);
        if (activity.downloadControls.downloadAbsorption != null) activity.downloadControls.downloadAbsorption.end();
        stopDownloadResize();
        activity.toolbar.animate().cancel();
        activity.toolbar.setAlpha(1f);
        activity.toolbar.setTranslationY(0);
        barHidden = false;
        barDismissed = false;
        toolbarScroll.startTouch(activity.sessionController.current() == null ? 0 : activity.sessionController.current().scrollY);
        boolean page = next == Screen.PAGE;
        boolean compact = page && activity.miniBrowser != null;
        if (!compact) reserveCompactToolbar(false, 0);
        boolean inSidebar = activity.sidebarController.workspaceSidebarWidth() > 0;
        if ((!inSidebar || activity.toolbar.getParent() != activity.sidebarAddress) && activity.toolbar.getParent() instanceof ViewGroup parent) {
            parent.removeView(activity.toolbar);
        }
        boolean top = activity.prefs.choice("toolbar") == 1;
        boolean standalone = page && activity.sessionController.current() != null && activity.sessionController.current().standalone();
        boolean showToolbar = !activity.spaceAccess.spaceLocks.requiresUnlock(activity.currentSpace()) && activity.fullscreenSession == null
                && !standalone && (page || next == Screen.SPACE);
        activity.toolbar.setVisibility(!showToolbar ? View.GONE : activity.pageActions.findBar == null ? View.VISIBLE
                : inSidebar ? View.INVISIBLE : View.GONE);
        activity.field.setVisibility(compact ? View.GONE : View.VISIBLE);
        compactControls.setVisibility(compact ? View.VISIBLE : View.GONE);
        activity.pageMenu.setVisibility(page && !compact ? View.VISIBLE : View.GONE);
        if (compact) {
            compactGlobe.setColorFilter(activity.ui.resolve(MUTED));
            compactSite.setTextColor(activity.ui.resolve(TEXT));
            compactOpen.setTextColor(activity.accent());
        }
        activity.downloadControls.downloadShortcut.setBackground(activity.backdrop());
        activity.downloadControls.placeDownloadIndicator();
        activity.updateArea.setVisibility(activity.fullscreenSession == null && !compact ? View.VISIBLE : View.GONE);
        activity.toolbar.setElevation(page && !inSidebar ? activity.ui.dp(9) : 0);
        activity.toolbar.setClickable(page && !inSidebar);
        activity.toolbar.setSwipeEnabled(page && !inSidebar);
        activity.searchLoadOutline.setSyncPullProgress(inSidebar && activity.syncScreen.homeSyncRefreshing ? 1 : 0);
        if (inSidebar) {
            activity.toolbar.setPill(null, activity.searchLoadOutline, Color.TRANSPARENT, 0);
            activity.toolbar.setBackgroundColor(activity.ui.resolve(TILE));
            activity.toolbar.setPadding(activity.ui.dp(4), 0, activity.ui.dp(2), 0);
            if (activity.toolbar.getParent() != activity.sidebarAddress) {
                activity.sidebarAddress.addView(activity.toolbar, new FrameLayout.LayoutParams(-1, activity.ui.dp(48)));
            }
            positionUpdateBubble(0);
            activity.downloadControls.positionDownloadShortcut(Gravity.TOP | Gravity.LEFT, activity.ui.dp(12), activity.ui.dp(16));
            return;
        }
        if (page) {
            activity.toolbar.setPill(null, activity.searchLoadOutline, activity.ui.resolve(LINE), activity.ui.dp(1));
            activity.toolbar.setPadding(activity.ui.dp(compact ? 1 : 10), 0, activity.ui.dp(compact ? 6 : 3), 0);
            activity.toolbar.setBackground(activity.backdrop());
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, activity.ui.dp(56),
                    (top ? Gravity.TOP : Gravity.BOTTOM) | Gravity.CENTER_HORIZONTAL);
            activity.content.addView(activity.toolbar, params);
            sizePageBar();
        } else {
            activity.toolbar.setPill(activity.field, activity.homeSyncOutline, activity.ui.tileEdgeColor(), 1);
            activity.toolbar.setBackgroundColor(activity.ui.resolve(TILE));
            int topInset = Math.max(activity.ui.dp(6), activity.homeSyncOutline.glowOutset());
            int bottomInset = Math.max(activity.ui.dp(8), activity.homeSyncOutline.glowOutset());
            activity.toolbar.setPadding(activity.ui.dp(15), topInset, activity.ui.dp(15), bottomInset);
            int height = activity.ui.dp(BrowserActivity.SEARCH_FIELD_HEIGHT) + topInset + bottomInset;
            activity.root.addView(activity.toolbar, top ? 0 : -1, new LinearLayout.LayoutParams(-1, height));
            positionUpdateBubble(0);
        }
    }

    private ValueAnimator downloadResize;
    private float downloadSpace;

    void stopDownloadResize() {
        if (downloadResize != null) downloadResize.cancel();
        downloadResize = null;
    }

    void resizeForDownload(boolean animate) {
        stopDownloadResize();
        if (activity.toolbar == null || activity.toolbar.getParent() != activity.content) return;
        float target = activity.downloadControls.downloadShortcut.getVisibility() == View.VISIBLE ? 1f : 0f;
        if (!animate || !activity.toolbar.isLaidOut() || !ValueAnimator.areAnimatorsEnabled()
                || downloadSpace == target) {
            sizePageBar();
            return;
        }
        downloadResize = dockAnimation(target);
        if (downloadResize != null) downloadResize.start();
        else sizePageBar();
    }

    private boolean sideDock;

    ValueAnimator dockAnimation(float target) {
        if (!sideDock || downloadSpace == target) return null;
        var bubble = activity.downloadControls.downloadShortcut;
        var indicator = activity.downloadControls.downloadIndicator;
        var toolbar = activity.toolbar;
        var background = bubble.getBackground();
        var outline = bubble.getOutlineProvider();
        var animation = Jelly.spring(downloadSpace, target);
        animation.addUpdateListener(frame -> {
            float p = (float) frame.getAnimatedValue();
            float room = p < .8f ? .97f * (float) Math.pow(p / .8f, .85f) : .97f + .15f * (p - .8f);
            layoutPageBar(room);
            boolean joined = p < .985f;
            bubble.setBackground(joined ? null : background);
            bubble.setOutlineProvider(joined ? null : outline);
            indicator.setDockProgress(p);
            toolbar.setDock(bubble, p);
        });
        animation.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animator) {
                toolbar.setDock(null, 1f);
                bubble.setBackground(background);
                bubble.setOutlineProvider(outline);
                indicator.setDockProgress(1f);
                if (downloadResize == animator) downloadResize = null;
            }
        });
        return animation;
    }

    void sizePageBar() {
        stopDownloadResize();
        layoutPageBar(activity.downloadControls.downloadShortcut.getVisibility() == View.VISIBLE ? 1f : 0f);
    }

    private void layoutPageBar(float fraction) {
        downloadSpace = fraction;
        if (activity.toolbar == null || activity.toolbar.getParent() != activity.content) return;
        var config = activity.getResources().getConfiguration();
        boolean landscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE;
        var params = (FrameLayout.LayoutParams) activity.toolbar.getLayoutParams();
        int margin = activity.ui.dp(landscape ? 8 : 12);
        int height = activity.ui.dp(landscape ? 48 : 56);
        int available = activity.content.getWidth() - 2 * margin;
        int downloadSize = activity.ui.dp(DownloadControls.DOWNLOAD_BUBBLE_SIZE);
        int sideGap = activity.ui.dp(8);
        int edgeMargin = activity.ui.dp(16);
        int sideSpace = downloadSize + sideGap + edgeMargin;
        boolean downloadBesidePill = compactPage() && WorkspaceSidebar.isTablet(config.smallestScreenWidthDp)
                && WorkspaceSidebar.isTablet(config.screenWidthDp) && activity.content.getWidth() > 2 * sideSpace;
        int normalWidth = landscape ? Math.min(activity.ui.dp(520), available) : available;
        // Leave enough room for both 48 dp actions and an editable address.
        boolean phoneRow = !downloadBesidePill && normalWidth - downloadSize - sideGap >= activity.ui.dp(220)
                && activity.toolbar.getVisibility() == View.VISIBLE;
        sideDock = phoneRow || downloadBesidePill;
        int inset = margin;
        int gravity = (params.gravity & Gravity.VERTICAL_GRAVITY_MASK) | Gravity.CENTER_HORIZONTAL;
        int width = -1;
        if (downloadBesidePill) {
            int tabletWidth = Math.min(activity.ui.dp(520), activity.content.getWidth() - 2 * sideSpace);
            inset = (activity.content.getWidth() - tabletWidth) / 2;
            gravity = (params.gravity & Gravity.VERTICAL_GRAVITY_MASK) | Gravity.START;
            width = tabletWidth - Math.round(fraction * (downloadSize + sideGap));
        } else if (phoneRow) {
            inset = (activity.content.getWidth() - normalWidth) / 2;
            gravity = (params.gravity & Gravity.VERTICAL_GRAVITY_MASK) | Gravity.START;
            width = normalWidth - Math.round(fraction * (downloadSize + sideGap));
        } else if (landscape && available > 0) {
            width = Math.min(activity.ui.dp(520), available);
        }
        boolean bottom = (params.gravity & Gravity.VERTICAL_GRAVITY_MASK) == Gravity.BOTTOM;
        reserveCompactToolbar(bottom, compactPage() && !barHidden && activity.toolbar.getVisibility() == View.VISIBLE
                ? height + 2 * margin : 0);
        int downloadMargin = sideDock ? inset : edgeMargin;
        int downloadClearance = downloadBesidePill || phoneRow ? margin + (height - downloadSize) / 2 : height + 2 * margin;
        activity.downloadControls.positionDownloadShortcut((bottom ? Gravity.BOTTOM : Gravity.TOP) | Gravity.END,
                downloadClearance, downloadMargin);
        positionUpdateBubble(bottom ? height + margin : 0);
        if (params.width == width && params.height == height && params.topMargin == margin
                && params.gravity == gravity && params.leftMargin == inset) return;
        params.gravity = gravity;
        params.width = width;
        params.height = height;
        params.setMargins(inset, margin, inset, margin);
        activity.toolbar.setLayoutParams(params);
    }

    private void reserveCompactToolbar(boolean bottom, int height) {
        var viewport = (FrameLayout.LayoutParams) activity.panes.getLayoutParams();
        int top = bottom ? 0 : height;
        int bottomMargin = bottom ? height : 0;
        if (viewport.topMargin == top && viewport.bottomMargin == bottomMargin) return;
        viewport.topMargin = top;
        viewport.bottomMargin = bottomMargin;
        activity.panes.setLayoutParams(viewport);
    }

    private void positionUpdateBubble(int toolbarClearance) {
        activity.updateToolbarClearance = toolbarClearance;
        layoutUpdateBubble();
    }

    void layoutUpdateBubble() {
        if (activity.browserFrame == null || activity.content.getWidth() == 0) return;
        var bounds = new Rect(0, 0, activity.content.getWidth(), activity.content.getHeight());
        activity.browserFrame.offsetDescendantRectToMyCoords(activity.content, bounds);
        int left = Math.max(0, bounds.left);
        int right = Math.max(0, activity.browserFrame.getWidth() - bounds.right);
        int bottom = Math.max(0, activity.browserFrame.getHeight() - bounds.bottom)
                + activity.ui.dp(12) + activity.updateToolbarClearance;
        if (activity.updateArea.getPaddingLeft() != left || activity.updateArea.getPaddingRight() != right
                || activity.updateArea.getPaddingBottom() != bottom) {
            activity.updateArea.setPadding(left, 0, right, bottom);
        }
    }

    void updateBarOnScroll(GeckoSession.ScrollPositionUpdate update) {
        float offset = Math.max(0, update.scrollY);
        if (barHidden) {
            toolbarScroll.reset(offset);
            return;
        }
        if (activity.screen != Screen.PAGE || activity.fullscreenSession != null || activity.pageActions.findBar != null || activity.address.hasFocus()
                || update.source != GeckoSession.ScrollPositionUpdate.SOURCE_USER_INTERACTION) {
            toolbarScroll.reset(offset);
            return;
        }
        if (toolbarScroll.shouldHide(offset, update.zoom, activity.ui.dp(2 * BrowserActivity.SEARCH_FIELD_HEIGHT))) {
            setBarHidden(true, true);
        }
    }

    private void dismissBar() {
        if (activity.screen != Screen.PAGE || activity.fullscreenSession != null || activity.pageActions.findBar != null || barHidden) return;
        activity.hideKeyboard();
        barDismissed = true;
        setBarHidden(true, true);
    }

    void setBarHidden(boolean hidden, boolean animate) {
        if (activity.screen != Screen.PAGE || activity.toolbar.getParent() == activity.sidebarAddress
                || activity.fullscreenSession != null || activity.pageActions.findBar != null || activity.sessionController.current().standalone()
                || hidden == barHidden) return;
        boolean top = activity.prefs.choice("toolbar") == 1;
        float offscreen = activity.ui.dp(top ? -88 : 88);
        PageToolbar bar = activity.toolbar;
        if (hidden && activity.downloadControls.downloadAbsorption != null) activity.downloadControls.downloadAbsorption.end();
        barHidden = hidden;
        bar.animate().cancel();
        if (!hidden) {
            if (barDismissed && bar.getVisibility() == View.INVISIBLE) bar.setTranslationY(offscreen);
            barDismissed = false;
            bar.setVisibility(View.VISIBLE);
            updateSearchLoadOutline();
        }
        if (compactPage()) layoutPageBar(downloadSpace);
        if (animate && ValueAnimator.areAnimatorsEnabled()) {
            animateReveal(bar, offscreen, hidden);
        } else {
            resetReveal();
            bar.setTranslationY(hidden ? offscreen : 0f);
            if (barDismissed) bar.setVisibility(View.INVISIBLE);
        }
    }

    void setFullscreen(GeckoSession session) {
        boolean fullscreen = session != null;
        if (activity.fullscreenSession == session) return;
        if (activity.downloadControls.downloadAbsorption != null) activity.downloadControls.downloadAbsorption.end();
        activity.sidebarController.clearSidebarSwipe();
        activity.fullscreenSession = session;
        updateSearchLoadOutline();
        activity.firstPane.setFullscreen(fullscreen);
        activity.secondPane.setFullscreen(fullscreen);
        activity.splitController.updatePanes(activity.screen == Screen.PAGE || activity.screen == Screen.SPACE);
        if (fullscreen) {
            activity.dismissSheet();
            activity.pageActions.closeFinder();
            activity.hideKeyboard();
            // Gecko still needs the requesting session to be focused to finish entering fullscreen.
            activity.browser.requestFocus();
            activity.systemBars.hide(WindowInsetsCompat.Type.systemBars());
        } else {
            activity.systemBars.show(WindowInsetsCompat.Type.systemBars());
        }
        activity.toolbar.setVisibility(fullscreen || (activity.screen == Screen.PAGE && activity.sessionController.current() != null && activity.sessionController.current().standalone())
                ? View.GONE : barDismissed ? View.INVISIBLE : View.VISIBLE);
        activity.updateArea.setVisibility(fullscreen || compactPage() ? View.GONE : View.VISIBLE);
        activity.downloadControls.placeDownloadIndicator();
        sizePageBar();
        activity.root.requestApplyInsets();
        activity.sidebarController.updateWorkspaceSidebar();
        scheduleSiteColor();
    }

    void leaveFullscreen() {
        GeckoSession session = activity.fullscreenSession;
        if (session == null) return;
        setFullscreen(null);
        if (session.isOpen()) session.exitFullScreen();
    }

    void revealBarForTouch() {
        if (!barHidden) return;
        setBarHidden(false, true);
        if (!barHidden) toolbarScroll.holdVisibleUntilNextTouch();
    }

    boolean showToolbarForRefresh() {
        if (activity.screen != Screen.PAGE || activity.fullscreenSession != null || activity.pageActions.findBar != null
                || activity.toolbar.getParent() != activity.content || activity.sessionController.current().standalone()) return true;
        if (activity.sessionController.current().scrollY <= 0) revealBarForTouch();
        return !barHidden && activity.toolbar.getVisibility() == View.VISIBLE && activity.toolbar.getTranslationY() == 0;
    }

    SearchLoadOutline pullRefreshOutline() {
        return activity.hiddenSidebarRefresh.getVisibility() == View.VISIBLE
                ? activity.hiddenSidebarRefreshOutline : activity.searchLoadOutline;
    }

    boolean canRefreshPageFromPull() {
        Tab tab = activity.sessionController.current();
        return activity.screen == Screen.PAGE && tab != null && tab.scrollY <= 0
                && isWebUrl(tab.url) && animatedPageLoad == null;
    }

    void updateToolbar() {
        Tab tab = activity.sessionController.current();
        if (tab == null) return;
        String value = activity.screen == Screen.SPACE || BrowserActivity.BLANK.equals(tab.url) ? "" : tab.url;
        Uri uri = Uri.parse(value);
        String host = uri.getHost();
        if (compactPage()) {
            String scheme = "http".equalsIgnoreCase(uri.getScheme()) ? "http://" : "";
            String port = uri.getPort() < 0 ? "" : ":" + uri.getPort();
            compactSite.setText(host == null ? activity.downloadControls.compactDownloadStatus() : scheme + host + port);
        }
        activity.address.setText(activity.prefs.enabled("fullUrl", false) || activity.address.hasFocus() || host == null || value.startsWith("http://") ? value : host);
        if (activity.address.hasFocus()) activity.address.selectAll();
    }
}
