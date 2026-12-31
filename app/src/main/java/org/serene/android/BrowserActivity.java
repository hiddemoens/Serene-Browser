package org.serene.android;

import static org.serene.android.SereneChrome.*;
import static org.serene.android.WebLinks.*;
import static org.serene.android.WorkspaceStore.*;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.browser.customtabs.CustomTabsCallback;
import androidx.browser.customtabs.CustomTabsSessionToken;
import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.graphics.ColorUtils;
import androidx.core.view.OneShotPreDrawListener;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoSession;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public final class BrowserActivity extends ComponentActivity {
    final BrowserSettings browserSettings = new BrowserSettings(this);
    final LayoutTransfer layoutTransfer = new LayoutTransfer(this);
    final PasswordScreen passwordScreen = new PasswordScreen(this);
    final DownloadControls downloadControls = new DownloadControls(this);
    final LibraryScreen libraryScreen = new LibraryScreen(this);
    final SyncScreen syncScreen = new SyncScreen(this);
    final AppLinks appLinks = new AppLinks(this);
    final PinPreviews pinPreviews = new PinPreviews(this);
    final WorkspaceView workspaceView = new WorkspaceView(this);
    final WorkspaceFolders workspaceFolders = new WorkspaceFolders(this);
    final WorkspaceDrag workspaceDrag = new WorkspaceDrag(this);
    final EssentialTiles essentialTiles = new EssentialTiles(this);
    final TabMenu tabMenu = new TabMenu(this);
    final PageActions pageActions = new PageActions(this);
    final SpaceEditor spaceEditor = new SpaceEditor(this);
    final PageControls pageControls = new PageControls(this);
    final SidebarController sidebarController = new SidebarController(this);
    final SessionController sessionController = new SessionController(this);
    final TabNavigation tabNavigation = new TabNavigation(this);
    final RoutingBridge routingBridge = new RoutingBridge(this);
    final SplitController splitController = new SplitController(this);
    final SpaceAccess spaceAccess = new SpaceAccess(this);

    static final String BLANK = "about:blank";
    private static final String VISIBLE_TAB_STATE = "visibleTab";
    private static final String EXTERNAL_TAB_STATE = "externalTab";
    private static final int TABLET_REFRESH_TRAVEL_DP = 44;
    static final int SEARCH_FIELD_HEIGHT = 46;
    static GeckoRuntime runtime;
    ReaderView readerView;

    Runnable screenBackAction;

    enum Screen {
        PAGE, SPACE, SETTINGS, GESTURES, GESTURE_TUTORIALS, APPEARANCE, BROWSING, SEARCH_SHORTCUTS, SEARCH_SHORTCUT, HARDWARE_SHORTCUTS,
        PRIVACY, AD_BLOCKING, PAYMENT_CARDS, SITES, SYNC, SPACES, SPACE_SETTINGS, ROUTING, ROUTING_RULE, APP_LINK_CHOICES,
        CONTAINERS, CONTAINER_SETTINGS, LAYOUT_BACKUP, BOOKMARKS, HISTORY, RECENTLY_CLOSED, PASSWORDS, DOWNLOADS,
        INTEGRATIONS, LIVE_FOLDER_SETTINGS
    }

    record LiveFolderPage(Space space, String folderId, Screen back) {}

    record MiniBrowser(Space space, Screen previousScreen, SpaceTabs tabs,
                               CustomTabsCallback callback) {
        void notifyClient(int event) {
            if (callback != null) callback.onNavigationEvent(event, null);
        }
    }

    final HardwareShortcuts hardwareShortcuts = new HardwareShortcuts();
    private int consumedShortcut = KeyEvent.KEYCODE_UNKNOWN;

    WorkspaceStore store;
    SereneChrome ui;
    BrowserPreferences prefs;
    Space privateSpace;
    Screen screen = Screen.SPACE;
    ValueAnimator pageMorph;
    ValueAnimator searchBarMorph;
    FrameLayout browserFrame;
    LinearLayout root;
    PageToolbar toolbar;
    LinearLayout chromePage;
    FrameLayout updateArea;
    int updateToolbarClearance;
    FrameLayout content;
    FrameLayout workspaceViewport;
    LinearLayout workspaceRow;
    LinearLayout workspaceSidebar;
    FrameLayout sidebarAddress;
    PageView browser;
    PageView firstPane, secondPane;
    SplitPaneLayout panes;
    SerenePanel sheet;
    ImageView addressIcon;
    LinearLayout field;
    GeckoSession fullscreenSession;
    WindowInsetsControllerCompat systemBars;
    EditText address;
    ImageView spaceButton;
    View pageMenu;
    SiteIcons siteIcons;
    MozillaSync sync;
    AppUpdates updates;
    AccountLogin login;
    LoginPrompts formPrompts;
    WebsitePermissions websitePermissions;
    WebsiteDownloads websiteDownloads;
    String externalTabId;
    MiniBrowser miniBrowser;
    final ActivityResultLauncher<Intent> defaultBrowserRequest =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (screen == Screen.SETTINGS) show(Screen.SETTINGS);
            });
    final ActivityResultLauncher<String> exportBackup =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("application/json"), uri -> {
                if (uri != null) layoutTransfer.withBackupAccess(() -> layoutTransfer.writeBackup(uri));
            });
    final ActivityResultLauncher<String[]> importBackup =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) layoutTransfer.readBackup(uri);
            });

    final ActivityResultLauncher<Intent> passwordUnlock =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                    result -> passwordScreen.completeUnlock(result.getResultCode() == RESULT_OK));
    SearchLoadOutline searchLoadOutline;
    SearchLoadOutline homeSyncOutline;
    SearchLoadOutline hiddenSidebarRefreshOutline;
    View hiddenSidebarRefresh;
    boolean foreground;
    boolean resumed;
    private boolean firstStart = true;
    boolean changesPending;
    final Runnable automaticSync = this::runAutomaticSync;
    final Runnable saveTabState = sessionController::snapshotTabs;
    final Runnable sampleSiteColor = pageControls::sampleSiteColor;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new SereneChrome(this);
        prefs = new BrowserPreferences(this);
        prefs.loadHardwareShortcuts(hardwareShortcuts);
        ui.light = prefs.light(this);
        configureWindow();
        store = new WorkspaceStore(getSharedPreferences("spaces", MODE_PRIVATE));
        runtime = ((SereneApplication) getApplication()).getRuntime();
        prefs.applyRuntime(runtime);
        siteIcons = new SiteIcons(this, runtime);
        workspaceFolders.liveFolders = new LiveFolderLoader(store, getSharedPreferences("liveFolders", MODE_PRIVATE), runtime,
                (space, folder) -> {
                    workspaceFolders.reconcileLiveFolderTabs(space, folder);
                    Runnable update = workspaceFolders.liveFolderViews.get(space.id + "/" + folder.id());
                    if (update != null) update.run();
                });
        sync = MozillaSync.get(this);
        websiteDownloads = new WebsiteDownloads(this, this::toast, downloadControls::updateDownloads);
        websitePermissions = new WebsitePermissions(this, sessionController::activeWebsiteSession,
                () -> sessionController.current() == null ? null : sessionController.current().url, title -> popup(R.drawable.ic_lock, title));
        formPrompts = new LoginPrompts(this, ui, title -> popup(R.drawable.ic_menu, title), sync,
                sessionController::activeWebsiteSession, () -> sessionController.current().url,
                title -> newSheet(ui.icon(R.drawable.ic_lock, accent(), null, null), title, true),
                passwordScreen::authenticatePasswordFill,
                (type, saved) -> {
                    if (isDestroyed() || isFinishing()) return;
                    toast(saved ? type + " saved" : "Could not save " + type.toLowerCase(Locale.ROOT));
                    if (saved) scheduleChanges();
                }, () -> prefs.enabled("cardAutofill", false),
                (cancel, done) -> passwordScreen.authenticateFormFill(cancel, "Unlock payment card", done));
        browserSettings.configureAutofill();
        root = ui.column();
        root.setFocusableInTouchMode(true);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            int types = fullscreenSession == null ? WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime()
                    : WindowInsetsCompat.Type.captionBar();
            var safe = insets.getInsets(types);
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return insets;
        });

        workspaceViewport = new FrameLayout(this);
        workspaceRow = ui.row();
        workspaceRow.setGravity(Gravity.TOP);
        workspaceViewport.addView(workspaceRow, new FrameLayout.LayoutParams(-1, -1));
        workspaceSidebar = new LinearLayout(this) {
            @Override public void draw(android.graphics.Canvas canvas) {
                int save = canvas.save();
                if (sidebarController.drawLiquidSidebar(canvas, this)) dispatchDraw(canvas);
                else super.draw(canvas);
                canvas.restoreToCount(save);
            }
        };
        workspaceSidebar.setOrientation(LinearLayout.VERTICAL);
        workspaceSidebar.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline outline) {
                sidebarController.sidebarOutline(view, outline);
            }
        });
        workspaceSidebar.setVisibility(View.GONE);
        sidebarAddress = new FrameLayout(this);
        sidebarAddress.setClipChildren(false);
        sidebarAddress.setClipToPadding(false);
        workspaceSidebar.addView(sidebarAddress, new LinearLayout.LayoutParams(-1, -2));
        workspaceRow.addView(workspaceSidebar, new LinearLayout.LayoutParams(0, -1));
        content = new FrameLayout(this);
        content.setClipChildren(false);
        // Let the floating page pill's elevation reach the transparent system inset.
        workspaceRow.setClipChildren(false);
        workspaceViewport.setClipChildren(false);
        root.setClipChildren(false);
        root.setClipToPadding(false);
        workspaceRow.addView(content, new LinearLayout.LayoutParams(0, -1, 1));
        root.addView(workspaceViewport, new LinearLayout.LayoutParams(-1, 0, 1));
        content.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (right - left != oldRight - oldLeft) pageControls.sizePageBar();
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) pageActions.dismissPageContextMenu();
            pageControls.layoutUpdateBubble();
            pageActions.layoutFindBar();
        });
        firstPane = newPageView();
        secondPane = newPageView();
        View.OnLayoutChangeListener findBarAnchor = (view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> pageActions.layoutFindBar();
        firstPane.addOnLayoutChangeListener(findBarAnchor);
        secondPane.addOnLayoutChangeListener(findBarAnchor);
        browser = firstPane;
        panes = new SplitPaneLayout(this, ui, firstPane, secondPane, (ratio, finished) -> {
            TabSplit split = sessionController.splitFor(sessionController.current());
            if (split == null) return;
            splitController.replaceSplit(split, split.resize(ratio));
            if (finished) store.save();
        }, routingBridge::setSplitResizeScrollbars);
        content.addView(panes, new FrameLayout.LayoutParams(-1, -1));

        chromePage = ui.column();
        content.addView(chromePage, new FrameLayout.LayoutParams(-1, -1));
        pageControls.setupToolbar();
        hiddenSidebarRefreshOutline = new SearchLoadOutline(ui.dp(2));
        hiddenSidebarRefresh = new View(this);
        hiddenSidebarRefresh.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        hiddenSidebarRefresh.setBackground(new android.graphics.drawable.InsetDrawable(
                hiddenSidebarRefreshOutline, ui.dp(8)));
        hiddenSidebarRefresh.setVisibility(View.GONE);
        var refreshParams = new FrameLayout.LayoutParams(ui.dp(48), ui.dp(48),
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        refreshParams.topMargin = ui.dp(4);
        content.addView(hiddenSidebarRefresh, refreshParams);
        downloadControls.downloadShortcut = new FrameLayout(this);
        downloadControls.downloadShortcut.setVisibility(View.GONE);
        downloadControls.downloadShortcut.setElevation(ui.dp(10));
        downloadControls.downloadShortcut.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        downloadControls.downloadShortcut.setClipToOutline(true);
        // The progress ring stretches beyond the bubble as it joins the toolbar.
        downloadControls.downloadShortcut.setClipChildren(false);
        int downloadSize = ui.dp(DownloadControls.DOWNLOAD_BUBBLE_SIZE);
        content.addView(downloadControls.downloadShortcut, new FrameLayout.LayoutParams(downloadSize, downloadSize,
                Gravity.BOTTOM | Gravity.END));
        downloadControls.downloadIndicator = new DownloadIndicator(this, ui, false, downloadControls::openDownloads);
        downloadControls.downloadIndicator.setVisibility(View.GONE);
        downloadControls.downloadShortcut.addView(downloadControls.downloadIndicator, new FrameLayout.LayoutParams(-1, -1));
        downloadControls.sidebarDownloads = new DownloadIndicator(this, ui, true, downloadControls::openDownloads);
        updateArea = new FrameLayout(this);
        updates = new AppUpdates(this, ui, updateArea);
        browserFrame = new FrameLayout(this);
        browserFrame.addView(root, new FrameLayout.LayoutParams(-1, -1));
        // Keep the bubble aligned with content while giving its elevation shadow the full window.
        browserFrame.addView(updateArea, new FrameLayout.LayoutParams(-1, -1));
        workspaceViewport.addOnLayoutChangeListener((view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> pageControls.layoutUpdateBubble());
        setContentView(browserFrame);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                tabNavigation.navigateBack();
            }
        });
        root.requestFocus();
        root.requestApplyInsets();
        routingBridge.initialize();
        sessionController.restoreSpace();
        Tab tab = sessionController.current();
        if (state != null) externalTabId = state.getString(EXTERNAL_TAB_STATE);
        boolean returnToPage = state != null && tab.id.equals(state.getString(VISIBLE_TAB_STATE));
        show((returnToPage || prefs.choice("startup") == 1) && !BLANK.equals(tab.url)
                ? Screen.PAGE : Screen.SPACE);
        if (state == null) openExternal(getIntent());
    }

    @SuppressWarnings("deprecation") // Explicit transparent bars on Android versions before edge-to-edge enforcement.
    void configureWindow() {
        var window = getWindow();
        WindowCompat.setDecorFitsSystemWindows(window, false);
        if (Build.VERSION.SDK_INT < 35) window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            window.setStatusBarContrastEnforced(false);
            window.setNavigationBarContrastEnforced(false);
        }
        var attrs = window.getAttributes();
        attrs.preferredRefreshRate = 120f;
        if (Build.VERSION.SDK_INT >= 28) {
            attrs.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30
                    ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        window.setAttributes(attrs);
        systemBars = WindowCompat.getInsetsController(window, window.getDecorView());
        systemBars.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
    }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        workspaceView.invalidateHeader();
        essentialTiles.clearWorkspaceTiles();
        if (downloadControls.downloadAbsorption != null) downloadControls.downloadAbsorption.end();
        pinPreviews.dismissPinPreview();
        sidebarController.clearSidebarSwipe();
        if (workspaceSidebar.getVisibility() == View.VISIBLE || sidebarController.workspaceSidebarWidth() > 0) sidebarController.updateWorkspaceSidebar();
        pageControls.sizePageBar();
        pageControls.scheduleSiteColor();
    }

    AdBlocking adBlocking() {
        return ((SereneApplication) getApplication()).adBlocking();
    }

    Space currentSpace() {
        if (miniBrowser != null) return miniBrowser.space();
        return privateSpace == null ? store.active : privateSpace;
    }

    void enterPrivate() {
        hideKeyboard();
        sessionController.snapshotTabs();
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        String id = UUID.randomUUID().toString();
        privateSpace = prefs.privateSpace(id);
        websiteDownloads.beginPrivateSession(id);
        tabNavigation.openTab(BLANK, id);
        show(Screen.SPACE);
    }

    private void discardPrivate() {
        if (privateSpace == null) return;
        pageControls.leaveFullscreen();
        pageActions.closeFinder();
        splitController.releasePanes();
        Space ended = privateSpace;
        privateSpace = null;
        websiteDownloads.endPrivateSession();
        SpaceTabs owner = sessionController.sessions.remove(ended.id);
        for (Tab tab : owner.tabs) if (tab.session.isOpen()) tab.session.close();
        owner.tabs.clear();
        owner.selected = null;
        runtime.getStorageController().clearDataForSessionContext(ended.containerId);
        address.setText("");
    }

    void leavePrivate() {
        hideKeyboard();
        discardPrivate();
        if (foreground && updates != null) updates.start();
        sessionController.restoreSpace();
        show(Screen.SPACE);
        spaceAccess.updateSpaceCaptureProtection(screen);
    }

    @Override protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        if (Intent.ACTION_MAIN.equals(intent.getAction())) {
            externalTabId = null;
            if (miniBrowser != null) pageControls.dismissMiniBrowser();
        }
        openExternal(intent);
    }

    private void openExternal(Intent intent) {
        boolean view = Intent.ACTION_VIEW.equals(intent.getAction());
        String link = view ? intent.getDataString() : sharedWebLink(intent);
        if (link == null || !isWebUrl(link) || Uri.parse(link).getUserInfo() != null) return;
        if (miniBrowser != null) pageControls.dismissMiniBrowser();
        hideKeyboard();
        CustomTabsSessionToken customTab = view ? CustomTabsSessionToken.getSessionTokenFromIntent(intent) : null;
        WebsiteApp launched = view && customTab == null && privateSpace == null
                ? WebsiteApp.fromShortcut(this, intent) : null;
        Space route = launched == null ? tabNavigation.routingTarget(link, true) : null;
        Space destination = route == null ? currentSpace() : route;
        if (spaceAccess.spaceLocks.requiresUnlock(destination)) {
            spaceAccess.unlockSpace(destination, () -> openExternal(intent));
            return;
        }
        externalTabId = null;
        if (view && launched == null) {
            miniBrowser = new MiniBrowser(destination, screen, new SpaceTabs(),
                    customTab == null ? null : customTab.getCallback());
            miniBrowser.notifyClient(CustomTabsCallback.TAB_SHOWN);
            tabNavigation.openTab(link, destination.containerId);
            show(Screen.PAGE);
        } else if (route != null) {
            tabNavigation.openRoutedTab(route, link, route.containerId);
        } else {
            tabNavigation.openTab(link, destination.containerId);
            sessionController.current().launchedApp = launched;
            show(Screen.PAGE);
        }
    }

    private PageView newPageView() {
        PageView view = new PageView(this, ui,
                progress -> {
                    if (pageControls.animatedPageLoad != null) return;
                    var outline = pageControls.pullRefreshOutline();
                    if (outline == hiddenSidebarRefreshOutline && progress > 0) {
                        hiddenSidebarRefresh.setTranslationY(ui.dp(TABLET_REFRESH_TRAVEL_DP) * (float) progress);
                    }
                    if (outline == searchLoadOutline && toolbar.getParent() == content
                            && android.animation.ValueAnimator.areAnimatorsEnabled()) {
                        pageControls.pullToolbar((float) progress);
                    }
                    outline.setPullProgress((float) progress);
                },
                pageControls::showToolbarForRefresh, pageControls::canRefreshPageFromPull,
                () -> {
                    Tab tab = sessionController.current();
                    pageControls.animatedPageLoad = tab;
                    pageControls.animatedPageGeneration = tab.documentGeneration + 1;
                    hiddenSidebarRefresh.setTranslationY(ui.dp(TABLET_REFRESH_TRAVEL_DP));
                    searchLoadOutline.beginPageRefresh(true);
                    hiddenSidebarRefreshOutline.beginPageRefresh(true);
                    tab.session.reload();
                });
        var revealBar = new PageToolbar.RevealSwipe(this);
        view.setOnTouchListener((target, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                if (view != browser) {
                    for (Tab tab : sessionController.tabs().tabs) {
                        if (tab.session != view.getSession()) continue;
                        tabNavigation.select(tab);
                        sessionController.snapshotTabs();
                        break;
                    }
                }
            }
            if (view != browser || screen != Screen.PAGE) return false;
            if (revealBar.onTouch(event, view.getHeight(), pageControls.barHidden)) {
                pageControls.revealBarForTouch();
            }
            return false;
        });
        view.setActivityContextDelegate(() -> this);
        GeckoTexture.configure(view);
        return view;
    }

    @Override protected void onStart() {
        super.onStart();
        if (screen == Screen.PRIVACY) show(Screen.PRIVACY);
        else ((SereneApplication) getApplication()).refreshWebsitePush();
        if (updates != null && privateSpace == null) updates.start();
        foreground = true;
        workspaceFolders.liveFolders.setActive(privateSpace == null && !spaceAccess.spaceLocks.requiresUnlock(store.active));
        scheduleSync(syncDelay(firstStart || changesPending, System.currentTimeMillis() - sync.getLastSync()));
        firstStart = false;
    }

    static final long SYNC_INTERVAL = 300_000L;

    static long syncDelay(boolean urgent, long elapsed) {
        return urgent ? 1500L : Math.max(1500L, SYNC_INTERVAL - Math.max(0L, elapsed));
    }

    void scheduleChanges() {
        changesPending = true;
        scheduleSync(Math.max(10000L, Math.min(60000L, sync.getLastSync() + 60000L - System.currentTimeMillis())));
    }

    void scheduleSync(long delay) {
        root.removeCallbacks(automaticSync);
        if (foreground && sync.getConnected() && sync.getAutomatic() && sync.getLastSync() != 0)
            root.postDelayed(automaticSync, delay);
    }

    private void runAutomaticSync() {
        if (!foreground || !sync.getConnected() || !sync.getAutomatic()) return;
        if (sync.getBusy()) scheduleSync(5000L);
        else syncScreen.syncNow(false, true);
    }

    @Override protected void onPause() {
        resumed = false;
        if (appLinks.appLinkPrompt != null) appLinks.appLinkPrompt.dismiss();
        websiteDownloads.pausePicker();
        passwordScreen.cancelReveal();
        if (screen == Screen.PASSWORDS) dismissSheet();
        super.onPause();
    }

    @Override protected void onPostResume() {
        super.onPostResume();
        resumed = true;
        websiteDownloads.resumePicker();
        restoreVisiblePage();
        checkResumedSurface(firstPane);
        checkResumedSurface(secondPane);
    }

    private void checkResumedSurface(PageView pane) {
        if (screen != Screen.PAGE || !pane.isShown()) return;
        GeckoSession session = pane.getSession();
        if (session == null || !session.isOpen()) return;
        pane.invalidateSurface();
        Tab tab = sessionController.tabs().tabs.stream().filter(candidate -> candidate.session == session).findFirst().orElse(null);
        if (tab == null || !tab.hasPainted || tab.loading) return;
        int generation = tab.documentGeneration;
        pane.postDelayed(() -> {
            if (!resumed || screen != Screen.PAGE || !pane.isShown() || pane.getSession() != session
                    || !session.isOpen() || tab.documentGeneration != generation || !pane.hasBlankSurface()) return;
            // Reattach the display while keeping the live document and its state.
            pane.releaseSession();
            pane.setSession(session);
        }, 250L);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (privateSpace == null) {
            state.putString(EXTERNAL_TAB_STATE, externalTabId);
            Screen previous = miniBrowser == null ? screen : miniBrowser.previousScreen();
            Tab tab = sessionController.tabsFor(store.active).selected;
            if (previous == Screen.PAGE && tab != null && isWebUrl(tab.url)) state.putString(VISIBLE_TAB_STATE, tab.id);
        }
    }

    void restoreVisiblePage() {
        if (screen != Screen.PAGE || spaceAccess.spaceLocks.requiresUnlock(currentSpace())) return;
        Tab tab = sessionController.current();
        if (tab == null || !isWebUrl(tab.url)) return;
        if (!tab.session.isOpen()) {
            if (firstPane.getSession() == tab.session) firstPane.releaseSession();
            if (secondPane.getSession() == tab.session) secondPane.releaseSession();
            tab.hasPainted = false;
            tab.loadSucceeded = false;
            tab.loading = false;
            sessionController.loadTab(tab);
        }
        if (browser.getSession() != tab.session) splitController.updatePanes(true);
    }

    @Override public void onUserInteraction() {
        super.onUserInteraction();
        spaceAccess.armSpaceLock();
    }

    @Override protected void onStop() {
        foreground = false;
        if (updates != null) updates.stop();
        essentialTiles.clearWorkspaceTiles();
        if (downloadControls.downloadAbsorption != null) downloadControls.downloadAbsorption.end();
        if (readerView != null) readerView.dismiss();
        spaceAccess.lockSpacesNow();
        workspaceFolders.liveFolders.setActive(false);
        if (pageMorph != null) pageMorph.cancel();
        if (searchBarMorph != null) searchBarMorph.cancel();
        pageActions.dismissLinkPreview();
        dismissSheet();
        root.removeCallbacks(automaticSync);
        sessionController.snapshotTabs();
        super.onStop();
    }

    void switchSpace(Space next) {
        if (privateSpace != null) {
            store.active = next;
            leavePrivate();
            store.save();
            return;
        }
        boolean fromSidebar = workspaceSidebar.isShown();
        hideKeyboard();
        store.active = next;
        sessionController.restoreSpace();
        sessionController.snapshotAfterSwitch();
        show(fromSidebar && !spaceAccess.spaceLocks.requiresUnlock(next) && isWebUrl(sessionController.current().url)
                ? Screen.PAGE : Screen.SPACE);
    }

    void show(Screen next) {
        show(next, null);
    }

    record PageReturn(Shortcut shortcut, Tab tab, Bitmap page, Rect start) {}
    private record SearchBarFrame(Bitmap image, Rect bounds, int edgeColor, float edgeWidth) {}

    void show(Screen next, PageReturn pageReturn) {
        if (next == Screen.PAGE && spaceAccess.spaceLocks.requiresUnlock(currentSpace())) {
            show(Screen.SPACE);
            return;
        }
        if ((next == Screen.SPACE_SETTINGS || next == Screen.APP_LINK_CHOICES)
                && !store.spaces.contains(browserSettings.settingsSpace)) {
            show(Screen.SPACES);
            return;
        }
        if (next == Screen.APP_LINK_CHOICES && spaceAccess.spaceLocks.requiresUnlock(browserSettings.settingsSpace)) {
            show(Screen.SPACE_SETTINGS);
            return;
        }
        if (next == Screen.CONTAINER_SETTINGS
                && store.containers.stream().noneMatch(container -> container.id().equals(browserSettings.settingsContainerId))) {
            show(Screen.CONTAINERS);
            return;
        }
        if (next == Screen.LIVE_FOLDER_SETTINGS) {
            var folder = workspaceFolders.liveFolderPage.space().folders.folders.get(workspaceFolders.liveFolderPage.folderId());
            if (workspaceFolders.liveFolderPage.space() != currentSpace() || spaceAccess.spaceLocks.requiresUnlock(workspaceFolders.liveFolderPage.space())
                    || folder == null || folder.live() == null) {
                show(Screen.SPACE);
                return;
            }
        }
        if (next == Screen.RECENTLY_CLOSED
                && (privateSpace != null || spaceAccess.spaceLocks.requiresUnlock(currentSpace()))) {
            show(Screen.SPACE);
            return;
        }
        spaceAccess.updateSpaceCaptureProtection(next);
        if (next == Screen.PAGE && sessionController.current() != null && !sessionController.current().session.isOpen()) tabNavigation.select(sessionController.current());
        if ((workspaceDrag.tabDrag != null || workspaceDrag.splitEssentialDrag != null) && (next == Screen.SPACE || next == screen)) return;
        sidebarController.clearSidebarSwipe();
        workspaceDrag.finishSplitEssentialDrag();
        if (workspaceDrag.tabDrag != null) workspaceDrag.finishTabDrag(null);
        if (pageMorph != null) pageMorph.cancel();
        if (searchBarMorph != null) searchBarMorph.cancel();
        boolean morphSearchBar = miniBrowser == null && (screen == Screen.PAGE && next == Screen.SPACE
                || screen == Screen.SPACE && next == Screen.PAGE) && sidebarController.workspaceSidebarWidth() == 0
                && ValueAnimator.areAnimatorsEnabled();
        SearchBarFrame searchStart = morphSearchBar ? captureSearchBar() : null;
        if (next != screen && (screen == Screen.PASSWORDS || screen == Screen.SETTINGS
                || chromePage.findFocus() instanceof EditText)) hideKeyboard();
        if (next == Screen.SETTINGS || next == Screen.PAGE || next == Screen.SPACE) browserSettings.settingsSearchDestination = null;
        if (next == Screen.PAGE || next == Screen.SPACE) {
            browserSettings.settingsQuery = "";
            browserSettings.settingsQueryBeforeReveal = null;
        }
        if (next != Screen.PAGE) pageControls.leaveFullscreen();
        pageActions.dismissPreviewUnlessSource(next == Screen.PAGE ? sessionController.current() : null);
        dismissSheet();
        browser.resetPull();
        pageActions.closeFinder();
        if (next != Screen.PAGE) sidebarController.dismissFloatingSidebar();
        if (screen == Screen.SPACE) essentialTiles.leaveWorkspace(next);
        else if (next != Screen.SPACE || screen != Screen.PAGE) essentialTiles.clearWorkspaceTiles();
        screen = next;
        screenBackAction = null;
        if (next == Screen.PAGE && sessionController.current() != null) {
            routingBridge.refresh(sessionController.current());
        }
        workspaceFolders.reconcileLiveFolderOwnership();
        workspaceFolders.liveFolders.setActive(foreground && privateSpace == null && !spaceAccess.spaceLocks.requiresUnlock(store.active));
        int color = accent();
        if (next != Screen.PAGE) {
            root.setBackground(backdrop());
        }
        if (!address.hasFocus()) pageControls.updateToolbar();
        splitController.updatePanes(next == Screen.PAGE || next == Screen.SPACE);
        panes.setVisibility(next == Screen.PAGE ? View.VISIBLE : View.INVISIBLE);
        chromePage.setVisibility(next == Screen.PAGE ? View.GONE : View.VISIBLE);
        if (next != Screen.SPACE) {
            workspaceView.homeSearch = null;
            chromePage.removeAllViews();
        }
        sidebarController.updateWorkspaceSidebar(pageReturn);
        pageControls.positionBar(next);
        pageControls.updateSearchLoadOutline();
        if (updates != null) updates.theme(color, backdrop());
        addressIcon.setImageResource(privateSpace == null ? R.drawable.ic_search : R.drawable.ic_private);
        addressIcon.setColorFilter(next == Screen.PAGE || privateSpace != null ? color : ui.resolve(MUTED));
        address.setImportantForAutofill(privateSpace == null ? View.IMPORTANT_FOR_AUTOFILL_AUTO : View.IMPORTANT_FOR_AUTOFILL_NO);
        address.setHint(privateSpace == null ? "Search or enter address" : "Private search or address");
        address.setImeOptions(EditorInfo.IME_ACTION_GO |
                (privateSpace != null ? EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING : 0));
        spaceButton.setColorFilter(privateSpace == null ? ui.resolve(TEXT) : color);
        pageControls.scheduleSiteColor();

        switch (next) {
            case PAGE, SPACE -> { }
            case SETTINGS -> browserSettings.renderSettings();
            case GESTURES, GESTURE_TUTORIALS -> browserSettings.settingsRows(next, null);
            case APPEARANCE, BROWSING, SEARCH_SHORTCUTS, HARDWARE_SHORTCUTS, PRIVACY, AD_BLOCKING, SITES,
                    INTEGRATIONS, SYNC, SPACES, ROUTING, CONTAINERS, LAYOUT_BACKUP, PAYMENT_CARDS ->
                    browserSettings.settingsRows(next, null);
            case SPACE_SETTINGS -> browserSettings.renderSpaceDetails(browserSettings.settingsSpace,
                    browserSettings.new SettingsRows(Screen.SPACE_SETTINGS, browserSettings.settingsSpace.name,
                            browserSettings.settingsPage(browserSettings.settingsSpace.name, Screen.SPACES), null));
            case APP_LINK_CHOICES -> browserSettings.renderAppLinkChoices(browserSettings.settingsSpace);
            case CONTAINER_SETTINGS -> {
                Container container = store.container(browserSettings.settingsContainerId);
                browserSettings.renderContainerSettings(container, browserSettings.new SettingsRows(Screen.CONTAINER_SETTINGS, container.name(),
                        browserSettings.settingsPage(container.name(), Screen.CONTAINERS), null));
            }
            case SEARCH_SHORTCUT -> browserSettings.renderSearchShortcut(browserSettings.settingsSearchShortcut);
            case ROUTING_RULE -> browserSettings.renderRoutingRule(browserSettings.settingsRoutingRule);
            case LIVE_FOLDER_SETTINGS -> workspaceFolders.renderLiveFolderSettings(workspaceFolders.liveFolderPage);
            case HISTORY, BOOKMARKS -> libraryScreen.renderLibrary(screen == Screen.HISTORY);
            case RECENTLY_CLOSED -> libraryScreen.renderRecentlyClosed(currentSpace());
            case PASSWORDS -> passwordScreen.renderSavedPasswords();
            case DOWNLOADS -> downloadControls.renderDownloads();
        }
        if (searchStart != null) {
            OneShotPreDrawListener.add(root, () -> {
                if (screen == next) morphSearchBar(searchStart);
            });
        }
    }

    private SearchBarFrame captureSearchBar() {
        Rect bounds = toolbar.pillBounds();
        Rect visible = new Rect();
        if (!toolbar.isShown() || bounds.isEmpty() || !toolbar.getLocalVisibleRect(visible)
                || !visible.contains(bounds)) return null;
        Bitmap image = Bitmap.createBitmap(bounds.width(), bounds.height(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(image);
        canvas.translate(-bounds.left, -bounds.top);
        toolbar.drawUnclippedContent(canvas);
        root.offsetDescendantRectToMyCoords(toolbar, bounds);
        return new SearchBarFrame(image, bounds, toolbar.edgeColor(), toolbar.edgeWidth());
    }

    private void morphSearchBar(SearchBarFrame start) {
        SearchBarFrame end = captureSearchBar();
        if (end == null) return;
        RectF frame = new RectF(start.bounds());
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        Path clip = new Path();
        Path edgePath = new Path();
        Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        edge.setStyle(Paint.Style.STROKE);
        var bar = new View(this) {
            float blend;

            @Override protected void onDraw(Canvas canvas) {
                PillShape.setPath(clip, frame, 0);
                int save = canvas.save();
                canvas.clipPath(clip);
                paint.setAlpha(Math.round(255 * (1f - blend)));
                canvas.drawBitmap(start.image(), null, frame, paint);
                paint.setAlpha(Math.round(255 * blend));
                canvas.drawBitmap(end.image(), null, frame, paint);
                canvas.restoreToCount(save);

                edge.setStrokeWidth(start.edgeWidth() + (end.edgeWidth() - start.edgeWidth()) * blend);
                PillShape.setPath(edgePath, frame, edge.getStrokeWidth() / 2f);
                edge.setColor(ColorUtils.blendARGB(start.edgeColor(), end.edgeColor(), blend));
                canvas.drawPath(edgePath, edge);
            }
        };
        bar.layout(0, 0, root.getWidth(), root.getHeight());
        root.getOverlay().add(bar);
        toolbar.setAlpha(0f);

        boolean top = prefs.choice("toolbar") == 1;
        ValueAnimator morph = top ? Jelly.spring(0f, 1f) : ValueAnimator.ofFloat(0f, 1f);
        searchBarMorph = morph;
        if (!top) {
            morph.setDuration(240);
            morph.setInterpolator(new PathInterpolator(.2f, .72f, .24f, 1f));
        }
        morph.addUpdateListener(animation -> {
            float progress = animation.getAnimatedFraction();
            Rect from = start.bounds();
            Rect to = end.bounds();
            frame.set(
                    from.left + (to.left - from.left) * progress,
                    from.top + (to.top - from.top) * progress,
                    from.right + (to.right - from.right) * progress,
                    from.bottom + (to.bottom - from.bottom) * progress);
            if (top) {
                // Stretch along the direction of travel, settling exactly on both measured pills.
                float stretch = Math.min(ui.dp(3), Math.abs(to.top - from.top) * .05f)
                        * 4f * progress * (1f - progress);
                frame.inset(stretch, -stretch);
            }
            bar.blend = progress;
            bar.invalidate();
        });
        morph.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                root.getOverlay().remove(bar);
                toolbar.setAlpha(1f);
                searchBarMorph = null;
            }
        });
        morph.start();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            sidebarController.multiTouchStream = false;
            sidebarController.sidebarSwipeOwned = false;
            if (!sidebarController.sidebarSwipePreview) sidebarController.sidebarSwipeStart = null;
        } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
            sidebarController.multiTouchStream = true;
        }

        if (sidebarController.sidebarSwipeOwned) {
            if (sidebarController.sidebarSwipePreview && sidebarController.sidebarSwipeSettle == null) {
                if (action == MotionEvent.ACTION_MOVE) sidebarController.moveSidebarSwipe(event);
                else if (action == MotionEvent.ACTION_POINTER_UP || action == MotionEvent.ACTION_UP) {
                    if (sidebarController.moveSidebarSwipe(event)) {
                        float commit = sidebarController.swipeProgress(ui.dp(SidebarController.SIDEBAR_SWIPE_COMMIT));
                        sidebarController.settleSidebarSwipe(sidebarController.sidebarSwipeProgress >= commit);
                    }
                } else if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN) {
                    sidebarController.settleSidebarSwipe(false);
                }
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) sidebarController.sidebarSwipeOwned = false;
            return true;
        }

        if (sidebarController.handleResize(event)) return true;
        if (sidebarController.handleSidebarOutsideTap(event)) return true;
        if (!sidebarController.sidebarSwipePreview && action == MotionEvent.ACTION_POINTER_DOWN) {
            sidebarController.sidebarSwipeStart = event.getPointerCount() == 2 ? sidebarController.startSidebarSwipe(event) : null;
        } else if (!sidebarController.sidebarSwipePreview && action == MotionEvent.ACTION_MOVE && sidebarController.sidebarSwipeStart != null
                && sidebarController.moveSidebarSwipe(event)) {
            sidebarController.sidebarSwipeOwned = true;
            cancelChildTouch(event);
            return true;
        } else if (!sidebarController.sidebarSwipePreview && (action == MotionEvent.ACTION_POINTER_UP
                || action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)) {
            sidebarController.sidebarSwipeStart = null;
        }
        return super.dispatchTouchEvent(event);
    }

    void cancelChildTouch(MotionEvent event) {
        MotionEvent cancel = MotionEvent.obtain(event);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(cancel);
        cancel.recycle();
    }

    LinearLayout.LayoutParams square(int size) {
        return new LinearLayout.LayoutParams(ui.dp(size), ui.dp(size));
    }

    private int spaceIcon(String icon, boolean privateMode) {
        if (privateMode) return R.drawable.ic_private;
        int pickerIcon = SiteIcons.pickerDrawable(this, icon);
        if (pickerIcon != 0) return pickerIcon;
        if (icon.endsWith("/briefcase.svg")) return R.drawable.ic_work;
        if (icon.endsWith("/home.svg")) return R.drawable.ic_home;
        return R.drawable.ic_space;
    }

    View spaceImage(Space space, int tint) {
        return spaceImage(space.icon, space == privateSpace, tint);
    }

    View spaceImage(String icon, boolean privateMode, int tint) {
        if (icon.isEmpty() && !privateMode) {
            FrameLayout marker = new FrameLayout(this);
            View dot = new View(this);
            dot.setBackground(ui.surface(tint, 4));
            marker.addView(dot, new FrameLayout.LayoutParams(ui.dp(7), ui.dp(7), Gravity.CENTER));
            marker.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            return marker;
        }
        ImageView image = ui.icon(spaceIcon(icon, privateMode), tint, null, null);
        if (!privateMode) siteIcons.bindSpace(image, icon, ui.resolve(tint));
        return image;
    }

    View siteIcon(String url, String title, int size, String id) {
        return siteIcon(url, title, size, id, "");
    }

    View siteIcon(String url, String title, int size, String id, String customIcon) {
        return siteIcon(url, title, size, id, customIcon, false);
    }

    View siteIcon(String url, String title, int size, String id, String customIcon, boolean essential) {
        FrameLayout icon = new FrameLayout(this);
        ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setBackground(ui.surface(Color.TRANSPARENT, 6));
        image.setClipToOutline(true);
        if (!siteIcons.bindCustom(image, customIcon, ui.resolve(TEXT))) siteIcons.bind(image, url, id, essential);
        if (image.getDrawable() == null) {
            TextView label = ui.title(monogram(url, title), size * 2 / 3);
            label.setGravity(Gravity.CENTER);
            label.setBackground(ui.surface(tint(ui.resolve(PANEL),
                    COLORS[Math.floorMod(url.hashCode(), COLORS.length)], .35f), 8));
            icon.addView(label, new FrameLayout.LayoutParams(-1, -1));
            image.setTag(label);
        }
        icon.addView(image, new FrameLayout.LayoutParams(-1, -1));
        return icon;
    }

    void openTabSearch() {
        Space space = currentSpace();
        if (spaceAccess.spaceLocks.requiresUnlock(space)) return;
        var results = new ArrayList<CommandPalette.Action>();
        addTabSearchResults(space, results);
        hideKeyboard();
        popup(R.drawable.ic_search, "Search tabs")
                .searchActions("", results, "Search by title or site", "No matching tabs").show();
    }

    private void addTabSearchResults(Space space, List<CommandPalette.Action> results) {
        for (Tab tab : sessionController.tabs().tabs) {
            if (!isWebUrl(tab.url)) continue;
            String host = Uri.parse(tab.url).getHost();
            results.add(new CommandPalette.Action(R.drawable.ic_tabs, tabTitle(tab), host == null ? "" : host, () -> {
                if (currentSpace() != space || !sessionController.tabs().tabs.contains(tab) || spaceAccess.spaceLocks.requiresUnlock(space)) return;
                tabNavigation.select(tab);
                show(Screen.PAGE);
            }));
        }
    }

    void openCommandPalette(String query) {
        Space space = currentSpace();
        boolean regular = privateSpace == null;
        boolean unlocked = !spaceAccess.spaceLocks.requiresUnlock(space);
        Tab current = sessionController.current();
        var commands = new ArrayList<CommandPalette.Action>();
        if (unlocked) commands.add(new CommandPalette.Action(R.drawable.ic_plus, "New tab",
                () -> tabNavigation.startNewTab(space.containerId)));
        commands.add(new CommandPalette.Action(R.drawable.ic_settings, "Open settings", browserSettings::openSettings));
        if (regular) {
            commands.add(new CommandPalette.Action(R.drawable.ic_space, "New Space", spaceEditor::createSpace));
            commands.add(new CommandPalette.Action(R.drawable.ic_globe, "Open Space Routing", () -> show(Screen.ROUTING)));
            commands.add(new CommandPalette.Action(R.drawable.ic_private, "Open Private Space", this::enterPrivate));
            commands.add(new CommandPalette.Action(R.drawable.ic_bookmark, "Open bookmarks", () -> libraryScreen.openLibrary(Screen.BOOKMARKS)));
            commands.add(new CommandPalette.Action(R.drawable.ic_history, "Open history", () -> libraryScreen.openLibrary(Screen.HISTORY)));
            for (Space destination : store.spaces) {
                if (destination != space) commands.add(new CommandPalette.Action(R.drawable.ic_space,
                        "Switch to " + destination.name, "Space", () -> switchSpace(destination)));
            }
            if (unlocked) commands.add(new CommandPalette.Action(R.drawable.zen_picker_folder, "New folder",
                    () -> workspaceFolders.createTabFolder(space, TabFolders.ROOT)));
            if (unlocked && !space.recentlyClosed.isEmpty())
                commands.add(new CommandPalette.Action(R.drawable.ic_history, "Recently closed tabs",
                        () -> libraryScreen.openRecentlyClosed(space)));
        }
        if (unlocked && current != null && isWebUrl(current.url)) {
            commands.add(new CommandPalette.Action(R.drawable.ic_refresh, "Reload tab", () -> {
                tabNavigation.select(current);
                current.session.reload();
                show(Screen.PAGE);
            }));
            commands.add(new CommandPalette.Action(R.drawable.ic_search, "Find in page", () -> {
                tabNavigation.select(current);
                show(Screen.PAGE);
                pageActions.openFinder(current.session);
            }));
            commands.add(new CommandPalette.Action(R.drawable.ic_close, "Close tab", () -> tabNavigation.closeTab(current)));
            if (regular) {
                commands.add(new CommandPalette.Action(R.drawable.ic_pin, "Pin tab", () -> tabMenu.saveShortcut(current, false)));
                commands.add(new CommandPalette.Action(R.drawable.ic_layout, "Add to Essentials",
                        () -> tabMenu.saveShortcut(current, true)));
                if (splitController.canSplit(current) && sessionController.tabs().tabs.stream().anyMatch(tab -> tab != current && splitController.canSplit(tab)))
                    commands.add(new CommandPalette.Action(R.drawable.ic_split_side_by_side, "Split with tab", () -> splitController.chooseSplit(current)));
            }
        }
        if (unlocked) addTabSearchResults(space, commands);
        hideKeyboard();
        popup(R.drawable.ic_search, "Command palette").commandSearch(query, commands).show();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_UP && event.getKeyCode() == consumedShortcut) {
            consumedShortcut = KeyEvent.KEYCODE_UNKNOWN;
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN && !pageControls.compactPage() && (screen == Screen.PAGE || screen == Screen.SPACE)
                && foreground && fullscreenSession == null && pageActions.linkPreview == null && sheet == null) {
            var action = hardwareShortcuts.action(HardwareShortcuts.Chord.from(event));
            if (action != null && (event.getRepeatCount() == 0 ? runHardwareShortcut(action)
                    : consumedShortcut == event.getKeyCode())) {
                consumedShortcut = event.getKeyCode();
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private boolean runHardwareShortcut(HardwareShortcuts.Action action) {
        Space space = currentSpace();
        if (action == HardwareShortcuts.Action.NEXT_SPACE || action == HardwareShortcuts.Action.PREVIOUS_SPACE) {
            int index = store.spaces.indexOf(space) + (action == HardwareShortcuts.Action.NEXT_SPACE ? 1 : -1);
            if (privateSpace != null || index < 0 || index >= store.spaces.size()) return false;
            ui.haptics.play(root);
            switchSpace(store.spaces.get(index));
            return true;
        }
        if (spaceAccess.spaceLocks.requiresUnlock(space)) return false;
        Tab tab = sessionController.current();
        switch (action) {
            case ADDRESS -> {
                if (screen == Screen.PAGE && sidebarController.workspaceSidebarWidth() > 0
                        && sidebarController.sidebarPresentation == WorkspaceSidebar.Presentation.HIDDEN) {
                    sidebarController.setSidebarPresentation(WorkspaceSidebar.Presentation.FLOATING);
                }
                pageControls.revealBarForTouch();
                address.requestFocus();
                address.selectAll();
                getSystemService(InputMethodManager.class).showSoftInput(address, 0);
            }
            case NEW_TAB -> {
                ui.haptics.play(root);
                tabNavigation.startNewTab(space.containerId);
            }
            case CLOSE_TAB -> {
                if (tab == null) return false;
                ui.haptics.play(root);
                tabNavigation.closeTab(tab);
            }
            case RELOAD, FIND -> {
                if (tab == null || !isWebUrl(tab.url)) return false;
                tabNavigation.select(tab);
                show(Screen.PAGE);
                if (action == HardwareShortcuts.Action.RELOAD) tab.session.reload();
                else pageActions.openFinder(tab.session);
            }
            case COMMANDS -> openCommandPalette("");
            case HOME -> {
                hideKeyboard();
                show(Screen.SPACE);
            }
            case NEXT_TAB, PREVIOUS_TAB -> {
                var openTabs = sessionController.tabs().tabs;
                if (openTabs.size() < 2) return false;
                int step = action == HardwareShortcuts.Action.NEXT_TAB ? 1 : -1;
                int index = Math.floorMod(openTabs.indexOf(tab) + step, openTabs.size());
                hideKeyboard();
                tabNavigation.select(openTabs.get(index));
                show(Screen.PAGE);
            }
            default -> { return false; }
        }
        return true;
    }

    void toast(String message) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show();
    }

    void dismissSheet() {
        pinPreviews.dismissPinPreview();
        pageActions.dismissPageContextMenu();
        if (sheet != null) sheet.dismiss();
        sheet = null;
    }

    <T extends SerenePanel> T trackPanel(T panel) {
        if (currentSpace().locked) panel.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        dismissSheet();
        panel.onClose(() -> { if (sheet == panel) sheet = null; });
        sheet = panel;
        return panel;
    }

    SereneDialog popup(int icon, String title) {
        return trackPanel(new SereneDialog(this, ui, accent(), backdrop(), privateSpace != null, icon, title));
    }

    SereneSheet newSheet(View icon, String title, boolean secure) {
        return trackPanel(new SereneSheet(this, ui, accent(), backdrop(),
                prefs.choice("toolbar") == 1, secure, icon, title));
    }

    void saveAndRefresh() {
        store.save();
        scheduleChanges();
        show(screen);
    }

    SpaceBackdrop backdrop() {
        return backdrop(currentSpace());
    }

    SpaceBackdrop backdrop(Space space) {
        return new SpaceBackdrop(prefs.palette(space), prefs.gradient(space), space.theme, ui.light,
                prefs.texture(space).paint(getResources()));
    }

    int accent() {
        return accent(currentSpace());
    }

    int accent(Space space) {
        int[] stops = space == null ? new int[0] : prefs.gradient(space);
        int color = stops.length > 0 ? stops[0] : COLORS[space == null ? 2 : prefs.palette(space)];
        return themeAccent(color, stops.length > 0);
    }

    int themeAccent(int color, boolean fromGradient) {
        if (ui.light) return tint(color, 0xff161124, .62f);
        return fromGradient ? tint(color, Color.WHITE, .52f) : color;
    }

    String tabTitle(Tab tab) {
        if (!tab.title.trim().isEmpty()) return tab.title;
        String host = Uri.parse(tab.url).getHost();
        return host == null ? "New tab" : host;
    }

    private String monogram(String url, String fallback) {
        String label = Uri.parse(url).getHost();
        if (label == null || label.isEmpty()) label = fallback;
        if (label.startsWith("www.")) label = label.substring(4);
        if (label.isEmpty()) return "•";
        return new String(Character.toChars(label.codePointAt(0))).toUpperCase(Locale.ROOT);
    }

    static void singleLine(TextView text) {
        text.setSingleLine();
        text.setEllipsize(TextUtils.TruncateAt.END);
    }

    void hideKeyboard() {
        ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(address.getWindowToken(), 0);
        address.clearFocus();
        root.requestFocus();
    }

    @Override protected void onDestroy() {
        sidebarController.clearSidebarSwipe();
        root.removeCallbacks(spaceAccess.idleSpaceLock);
        if (spaceAccess.spaceAuthentication != null) spaceAccess.spaceAuthentication.cancel();
        workspaceFolders.liveFolders.close();
        routingBridge.disconnect();
        root.removeCallbacks(saveTabState);
        root.removeCallbacks(downloadControls.hideDownload);
        downloadControls.cancelDownloadAbsorption();
        pageControls.stopDownloadResize();
        downloadControls.downloadShortcut.animate().cancel();
        browser.removeCallbacks(sampleSiteColor);
        if (updates != null) updates.close();
        pageActions.dismissLinkPreview();
        dismissSheet();
        if (miniBrowser != null) pageControls.discardMiniBrowser();
        if (websiteDownloads != null) websiteDownloads.close();
        if (runtime.getAutocompleteStorageDelegate() == formPrompts) runtime.setAutocompleteStorageDelegate(null);
        discardPrivate();
        if (login != null) login.close();
        siteIcons.close();
        splitController.releasePanes();
        for (SpaceTabs owner : sessionController.sessions.values()) {
            for (Tab tab : owner.tabs) if (tab.session.isOpen()) tab.session.close();
        }
        super.onDestroy();
    }
}
