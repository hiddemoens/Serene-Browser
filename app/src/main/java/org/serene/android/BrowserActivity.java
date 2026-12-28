package org.serene.android;

import static org.serene.android.SereneChrome.*;
import static org.serene.android.WorkspaceStore.*;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.Keyframe;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.app.KeyguardManager;
import android.app.role.RoleManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.RectF;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.DragEvent;
import static android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD;
import static android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.graphics.drawable.GradientDrawable;
import android.widget.ScrollView;
import android.widget.SeekBar;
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
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions;
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning;

import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSessionSettings;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.WebExtension;
import org.mozilla.geckoview.TranslationsController.Language;
import org.mozilla.geckoview.TranslationsController.RuntimeTranslation;
import org.mozilla.geckoview.TranslationsController.SessionTranslation;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

public final class BrowserActivity extends ComponentActivity {
    private static final String BLANK = "about:blank";
    private static final String VISIBLE_TAB_STATE = "visibleTab";
    private static final String EXTERNAL_TAB_STATE = "externalTab";
    private static final int TABLET_REFRESH_TRAVEL_DP = 44;
    private static final int SEARCH_FIELD_HEIGHT = 46;
    private static GeckoRuntime runtime;
    private ReaderView readerView;

    private enum Screen {
        PAGE, SPACE, SETTINGS, GESTURE_TUTORIALS, APPEARANCE, BROWSING, SEARCH_SHORTCUTS, SEARCH_SHORTCUT, HARDWARE_SHORTCUTS,
        PRIVACY, PAYMENT_CARDS, SITES, SYNC, SPACES, SPACE_SETTINGS, ROUTING, ROUTING_RULE, APP_LINK_CHOICES,
        CONTAINERS, CONTAINER_SETTINGS, LAYOUT_BACKUP, BOOKMARKS, HISTORY, RECENTLY_CLOSED, PASSWORDS, DOWNLOADS,
        INTEGRATIONS, LIVE_FOLDER_SETTINGS
    }

    private record LiveFolderPage(Space space, String folderId, Screen back) {}

    private record MiniBrowser(Space space, Screen previousScreen, SpaceTabs tabs,
                               CustomTabsCallback callback) {
        void notifyClient(int event) {
            if (callback != null) callback.onNavigationEvent(event, null);
        }
    }

    static final class SpaceTabs {
        final ArrayList<Tab> tabs = new ArrayList<>();
        Tab selected;

        Tab essentialTab(Shortcut tile) {
            for (Tab tab : tabs) {
                if (tile.id().equals(tab.id) && tile.containerId().equals(tab.containerId)) return tab;
            }
            return null;
        }

        Tab matchingPage(Shortcut page, List<Shortcut> claimedTiles) {
            Tab attached = essentialTab(page);
            if (attached != null && !attached.hasTile(claimedTiles)) return attached;
            for (Tab tab : tabs) {
                if (page.matches(tab.url, tab.containerId) && !tab.hasTile(claimedTiles)) return tab;
            }
            return null;
        }

        void moveBefore(Tab tab, Tab before) {
            moveRelative(tab, before, false);
        }

        void moveRelative(Tab tab, Tab target, boolean after) {
            if (tab == target || !tabs.contains(tab) || !tabs.contains(target)) return;
            tabs.remove(tab);
            tabs.add(tabs.indexOf(target) + (after ? 1 : 0), tab);
        }
    }

    static final class Tab {
        SessionTranslation.TranslationState translation;
        int documentGeneration;
        final GeckoSession session;
        final String containerId;
        String id = UUID.randomUUID().toString();
        String url;
        String title = "";
        boolean desktop;
        int scrollY;
        boolean hasPainted;
        boolean loadSucceeded;
        boolean loading;
        int loadProgress = 100;
        // Keep the last painted color behind the system bars during navigation.
        Integer siteColor;
        boolean canGoBack;
        boolean canGoForward;
        PointF downloadOrigin;
        boolean userStartedAppLinkNavigation;
        TabOpener opener;
        GeckoSession.SessionState sessionState;
        WebsiteApp installableApp;
        WebsiteApp launchedApp;

        boolean standalone() {
            return launchedApp != null && launchedApp.contains(url);
        }

        Tab(GeckoSession session, String containerId, String url) {
            this.session = session;
            this.containerId = containerId;
            this.url = url;
        }

        boolean hasTile(List<Shortcut> tiles) {
            return tiles.stream().anyMatch(tile -> tile.id().equals(id) && tile.containerId().equals(containerId));
        }
    }

    private record TabOpener(String spaceId, String tabId) {}

    static final class ToolbarScroll {
        private float anchor;
        private boolean holdVisible;

        void startTouch(float offset) {
            holdVisible = false;
            reset(offset);
        }

        void holdVisibleUntilNextTouch() {
            holdVisible = true;
        }

        void reset(float offset) {
            anchor = offset;
        }

        boolean shouldHide(float offset, float zoom, int threshold) {
            if (holdVisible) return false;
            anchor = Math.min(anchor, offset);
            return (offset - anchor) * zoom >= threshold;
        }
    }

    private static final String ROUTING_CHANNEL = "sereneSpaceRouting";
    private WebExtension routingExtension;
    private record RoutingPort(Space space, Tab tab) {}
    private final Map<WebExtension.Port, RoutingPort> routingPorts = new HashMap<>();

    private final HardwareShortcuts hardwareShortcuts = new HardwareShortcuts();
    private int consumedShortcut = KeyEvent.KEYCODE_UNKNOWN;
    private final SpaceLocks spaceLocks = new SpaceLocks();
    private final Runnable idleSpaceLock = this::lockSpacesNow;
    private CancellationSignal spaceAuthentication;

    private final HashMap<String, SpaceTabs> sessions = new HashMap<>();
    private WorkspaceStore store;
    private SereneChrome ui;
    private BrowserPreferences prefs;
    private Space privateSpace;
    private LinearLayout findBar;
    private GeckoSession findSession;
    private Screen screen = Screen.SPACE;
    private ValueAnimator pageMorph;
    private ValueAnimator searchBarMorph;
    private Screen returnFromSettings = Screen.SPACE;
    private String settingsQuery = "";
    private String settingsQueryBeforeReveal;
    private Screen settingsSearchDestination;
    private String settingsSearchTarget;
    private FrameLayout browserFrame;
    private LinearLayout root;
    private PageToolbar toolbar;
    private LinearLayout compactControls;
    private ImageView compactGlobe;
    private TextView compactSite;
    private TextView compactOpen;
    private LinearLayout chromePage;
    private boolean homeSyncRefreshing;
    private FrameLayout updateArea;
    private int updateToolbarClearance;
    private FrameLayout content;
    private FrameLayout workspaceViewport;
    private LinearLayout workspaceRow;
    private LinearLayout workspaceSidebar;
    private FrameLayout sidebarAddress;
    private WorkspaceSidebar.Presentation sidebarPresentation = WorkspaceSidebar.Presentation.DOCKED;
    private static final int FLOATING_SIDEBAR_INSET = 12;
    private static final int FLOATING_SIDEBAR_TOP = 24;
    private static final int SIDEBAR_SWIPE_START = 12;
    private static final int SIDEBAR_SWIPE_COMMIT = 48;
    private static final int SIDEBAR_MORPH_TRAVEL = 68;
    private static final int DOWNLOAD_BUBBLE_SIZE = 46;
    private record SidebarSwipeStart(WorkspaceSidebar.Presentation presentation, int firstId, int secondId,
                                     float firstX, float firstY, float secondX, float secondY) {}
    private SidebarSwipeStart sidebarSwipeStart;
    private WorkspaceSidebar.Swipe sidebarSwipeDirection;
    private boolean sidebarSwipeOwned;
    private boolean sidebarSwipePreview;
    private boolean multiTouchStream;
    private float sidebarSwipeProgress;
    private ValueAnimator sidebarSwipeSettle;
    private android.graphics.PointF sidebarOutsideTap;
    private ScrollView sidebarScroll;
    private String sidebarSpaceId;
    private PageView browser;
    private PageView firstPane, secondPane;
    private SplitPaneLayout panes;
    private SerenePanel sheet;
    private PinPreview pinPreview;
    private PageContextMenu pageContextMenu;
    private LinkPreview linkPreview;
    private ImageView addressIcon;
    private LinearLayout field;
    private boolean barHidden;
    private boolean barDismissed;
    private final ToolbarScroll toolbarScroll = new ToolbarScroll();
    private GeckoSession fullscreenSession;
    private WindowInsetsControllerCompat systemBars;
    private EditText address;
    private ImageView spaceButton;
    private View pageMenu;
    private SiteIcons siteIcons;
    private LiveFolderLoader liveFolders;
    private final Map<String, Runnable> liveFolderViews = new HashMap<>();
    private MozillaSync sync;
    private AppUpdates updates;
    private AccountLogin login;
    private LoginPrompts formPrompts;
    private WebsitePermissions websitePermissions;
    private WebsiteDownloads websiteDownloads;
    private DownloadIndicator downloadIndicator;
    private DownloadIndicator sidebarDownloads;
    private FrameLayout downloadShortcut;
    private WebsiteDownloads.Transfer displayedDownload;
    private ValueAnimator downloadAbsorption;
    private final Runnable hideDownload = this::dismissDownloadBubble;
    private String externalTabId;
    private MiniBrowser miniBrowser;
    private SereneDialog appLinkPrompt;
    private Space settingsSpace;
    private String settingsContainerId;
    private SearchShortcuts.Shortcut settingsSearchShortcut;
    private SpaceRouting.Rule settingsRoutingRule;
    private LiveFolderPage liveFolderPage;
    private Screen libraryBack;
    private Consumer<Boolean> pendingPasswordUnlock;
    private int passwordRevealGeneration;
    private final ActivityResultLauncher<Intent> defaultBrowserRequest =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (screen == Screen.SETTINGS) show(Screen.SETTINGS);
            });
    private final ActivityResultLauncher<String> exportBackup =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("application/json"), uri -> {
                if (uri != null) withBackupAccess(() -> writeBackup(uri));
            });
    private final ActivityResultLauncher<String[]> importBackup =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) readBackup(uri);
            });

    private final ActivityResultLauncher<Intent> passwordUnlock =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                Consumer<Boolean> complete = pendingPasswordUnlock;
                pendingPasswordUnlock = null;
                if (complete != null) root.post(() -> complete.accept(result.getResultCode() == RESULT_OK));
            });
    private SearchLoadOutline searchLoadOutline;
    private SearchLoadOutline homeSyncOutline;
    private SearchLoadOutline hiddenSidebarRefreshOutline;
    private View hiddenSidebarRefresh;
    private Tab outlinedTab;
    private Tab animatedPageLoad;
    private int animatedPageGeneration;
    private boolean foreground;
    private boolean resumed;
    private boolean firstStart = true;
    private boolean changesPending;
    private final Runnable automaticSync = this::runAutomaticSync;
    private final Runnable saveTabState = this::snapshotTabs;
    private final Runnable sampleSiteColor = this::sampleSiteColor;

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
        liveFolders = new LiveFolderLoader(store, getSharedPreferences("liveFolders", MODE_PRIVATE), runtime,
                (space, folder) -> {
                    reconcileLiveFolderTabs(space, folder);
                    Runnable update = liveFolderViews.get(space.id + "/" + folder.id());
                    if (update != null) update.run();
                });
        sync = MozillaSync.get(this);
        websiteDownloads = new WebsiteDownloads(this, this::toast, this::updateDownloads);
        websitePermissions = new WebsitePermissions(this, this::activeWebsiteSession,
                () -> current() == null ? null : current().url, title -> popup(R.drawable.ic_lock, title));
        formPrompts = new LoginPrompts(this, ui, title -> popup(R.drawable.ic_menu, title), sync,
                this::activeWebsiteSession, () -> current().url,
                title -> newSheet(ui.icon(R.drawable.ic_lock, accent(), null, null), title, true),
                this::authenticatePasswordFill,
                (type, saved) -> {
                    if (isDestroyed() || isFinishing()) return;
                    toast(saved ? type + " saved" : "Could not save " + type.toLowerCase(Locale.ROOT));
                    if (saved) scheduleChanges();
                }, () -> prefs.enabled("cardAutofill", false),
                (cancel, done) -> authenticateFormFill(cancel, "Unlock payment card", done));
        configureAutofill();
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
        workspaceSidebar = ui.column();
        workspaceSidebar.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), ui.dp(18));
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
        workspaceRow.addView(content, new LinearLayout.LayoutParams(0, -1, 1));
        root.addView(workspaceViewport, new LinearLayout.LayoutParams(-1, 0, 1));
        content.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (right - left != oldRight - oldLeft) sizePageBar();
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) dismissPageContextMenu();
            if (linkPreview != null) linkPreview.resize(right - left, bottom - top);
            layoutUpdateBubble();
            layoutFindBar();
        });
        firstPane = newPageView();
        secondPane = newPageView();
        View.OnLayoutChangeListener findBarAnchor = (view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> layoutFindBar();
        firstPane.addOnLayoutChangeListener(findBarAnchor);
        secondPane.addOnLayoutChangeListener(findBarAnchor);
        browser = firstPane;
        panes = new SplitPaneLayout(this, ui, firstPane, secondPane, (ratio, finished) -> {
            TabSplit split = splitFor(current());
            if (split == null) return;
            replaceSplit(split, split.resize(ratio));
            if (finished) store.save();
        }, this::setSplitResizeScrollbars);
        content.addView(panes, new FrameLayout.LayoutParams(-1, -1));

        chromePage = ui.column();
        content.addView(chromePage, new FrameLayout.LayoutParams(-1, -1));
        setupToolbar();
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
        downloadShortcut = new FrameLayout(this);
        downloadShortcut.setVisibility(View.GONE);
        downloadShortcut.setElevation(ui.dp(10));
        downloadShortcut.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        downloadShortcut.setClipToOutline(true);
        int downloadSize = ui.dp(DOWNLOAD_BUBBLE_SIZE);
        content.addView(downloadShortcut, new FrameLayout.LayoutParams(downloadSize, downloadSize,
                Gravity.BOTTOM | Gravity.END));
        downloadIndicator = new DownloadIndicator(this, ui, false, this::openDownloads);
        downloadIndicator.setVisibility(View.GONE);
        downloadShortcut.addView(downloadIndicator, new FrameLayout.LayoutParams(-1, -1));
        sidebarDownloads = new DownloadIndicator(this, ui, true, this::openDownloads);
        updateArea = new FrameLayout(this);
        if (BuildConfig.GITHUB_UPDATES) updates = new AppUpdates(this, ui, updateArea);
        browserFrame = new FrameLayout(this);
        browserFrame.addView(root, new FrameLayout.LayoutParams(-1, -1));
        // Keep the bubble aligned with content while giving its elevation shadow the full window.
        browserFrame.addView(updateArea, new FrameLayout.LayoutParams(-1, -1));
        workspaceViewport.addOnLayoutChangeListener((view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> layoutUpdateBubble());
        setContentView(browserFrame);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                navigateBack();
            }
        });
        root.requestFocus();
        root.requestApplyInsets();
        runtime.getWebExtensionController().ensureBuiltIn("resource://android/assets/space-routing/",
                "space-routing@serene.android").accept(extension -> {
            if (isDestroyed()) return;
            routingExtension = extension;
            for (Space space : store.spaces) {
                SpaceTabs owner = sessions.get(space.id);
                if (owner != null) for (Tab tab : owner.tabs) registerRouting(space, tab);
            }
            if (miniBrowser != null) for (Tab tab : miniBrowser.tabs().tabs) registerRouting(miniBrowser.space(), tab);
        }, error -> android.util.Log.w("SereneBrowser", "Could not enable routing for page links", error));
        restoreSpace();
        Tab tab = current();
        if (state != null) externalTabId = state.getString(EXTERNAL_TAB_STATE);
        boolean returnToPage = state != null && tab.id.equals(state.getString(VISIBLE_TAB_STATE));
        show((returnToPage || prefs.choice("startup") == 1) && !BLANK.equals(tab.url)
                ? Screen.PAGE : Screen.SPACE);
        if (state == null) openExternal(getIntent());
    }

    @SuppressWarnings("deprecation") // Explicit transparent bars on Android versions before edge-to-edge enforcement.
    private void configureWindow() {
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

    private void updatePageBackground() {
        Tab tab = current();
        int color = fullscreenSession != null ? Color.BLACK
                : tab != null && tab.siteColor != null ? tab.siteColor : ui.resolve(PANEL);
        boolean tabletPage = screen == Screen.PAGE && workspaceSidebar.getVisibility() == View.VISIBLE
                && sidebarPresentation == WorkspaceSidebar.Presentation.DOCKED;
        if (tabletPage) content.setBackground(ui.surface(color, 12));
        else if (screen == Screen.PAGE) root.setBackgroundColor(color);
        boolean lightBars = screen == Screen.PAGE && !tabletPage
                ? ColorUtils.calculateLuminance(color) > .179 : ui.light;
        systemBars.setAppearanceLightStatusBars(lightBars);
        systemBars.setAppearanceLightNavigationBars(lightBars);
    }

    private void updateWorkspaceFrame(boolean tabletPage) {
        int gutter = tabletPage ? ui.dp(8) : 0;
        var params = (LinearLayout.LayoutParams) content.getLayoutParams();
        if (params.topMargin != gutter) {
            params.setMargins(gutter, gutter, gutter, gutter);
            content.setLayoutParams(params);
        }
        content.setClipToOutline(tabletPage);
        if (tabletPage) root.setBackground(backdrop());
        else content.setBackground(null);
        updatePageBackground();
    }

    private void scheduleSiteColor() {
        browser.removeCallbacks(sampleSiteColor);
        if (screen == Screen.PAGE && fullscreenSession == null && current() != null
                && current().hasPainted && isWebUrl(current().url)) {
            browser.postDelayed(sampleSiteColor, 80);
        }
    }

    private void sampleSiteColor() {
        Tab tab = current();
        if (screen != Screen.PAGE || fullscreenSession != null || tab == null
                || browser.getSession() != tab.session || !tab.hasPainted || !isWebUrl(tab.url)) return;
        Integer color = browser.topEdgeColor();
        if (color != null && !color.equals(tab.siteColor)) {
            tab.siteColor = color;
            updatePageBackground();
        }
    }

    private void updateSearchLoadOutline() {
        Tab tab = screen == Screen.PAGE && fullscreenSession == null ? current() : null;
        int progress = tab == null ? 100 : tab.loadProgress;
        Space space = currentSpace();
        int primary = accent(space);
        int[] stops = space == null ? new int[0] : prefs.gradient(space);
        int secondary = stops.length > 1 ? themeAccent(stops[1], true) : primary;
        int refreshAccent = stops.length > 0 ? stops[Math.min(1, stops.length - 1)]
                : COLORS[space == null ? 2 : prefs.palette(space)];
        searchLoadOutline.update(progress, primary, secondary, tab != null && tab == outlinedTab);
        searchLoadOutline.setRefreshAccent(refreshAccent);
        hiddenSidebarRefreshOutline.setColors(primary, secondary);
        hiddenSidebarRefreshOutline.setRefreshAccent(refreshAccent);
        homeSyncOutline.setColors(primary, secondary);
        if (tab != outlinedTab) {
            animatedPageLoad = null;
            searchLoadOutline.clearPageRefresh();
            hiddenSidebarRefreshOutline.clearPageRefresh();
        }
        outlinedTab = tab;
        if (tab != null && tab.loading && !barHidden && toolbar.isShown()
                && (animatedPageLoad != tab || animatedPageGeneration < tab.documentGeneration)) {
            animatedPageLoad = tab;
            animatedPageGeneration = tab.documentGeneration;
            searchLoadOutline.beginPageRefresh(false);
            searchLoadOutline.setPageRefreshProgress(progress);
        }
    }

    private void setupToolbar() {
        toolbar = new PageToolbar(this, prefs.choice("toolbar") == 1, this::dismissBar);
        searchLoadOutline = new SearchLoadOutline(ui.dp(2));
        homeSyncOutline = new SearchLoadOutline(ui.dp(2));
        int glow = searchLoadOutline.glowOutset();
        sidebarAddress.setPadding(ui.dp(17), glow, ui.dp(17), Math.max(ui.dp(8), glow));

        field = ui.row();
        addressIcon = ui.icon(R.drawable.ic_search, MUTED, null, null);
        field.addView(addressIcon, new LinearLayout.LayoutParams(ui.dp(34), -1));
        address = new EditText(this);
        address.setBackground(null);
        address.setPadding(0, 0, ui.dp(8), 0);
        address.setSingleLine();
        address.setSelectAllOnFocus(true);
        address.setTextColor(ui.resolve(TEXT));
        address.setSaveEnabled(false);
        address.setHintTextColor(ui.resolve(MUTED));
        address.setTextSize(15);
        address.setHint("Search or enter address");
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setImeOptions(EditorInfo.IME_ACTION_GO);
        address.setOnFocusChangeListener((view, focused) -> {
            updateToolbar();
            if (focused) setBarHidden(false, true);
        });
        Runnable openTypedCommand = () -> {
            String value = address.getText().toString();
            if (address.hasFocus() && value.startsWith(">")) openCommandPalette(value.substring(1).trim());
        };
        address.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                address.removeCallbacks(openTypedCommand);
                if (address.hasFocus() && text.length() > 0 && text.charAt(0) == '>')
                    address.postDelayed(openTypedCommand, 250);
            }
            @Override public void afterTextChanged(android.text.Editable value) {}
        });
        address.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_GO) return false;
            String value = address.getText().toString().trim();
            if (value.startsWith(">")) {
                address.removeCallbacks(openTypedCommand);
                openCommandPalette(value.substring(1).trim());
                return true;
            }
            if (!value.isEmpty()) {
                ui.haptics.play(view);
                hideKeyboard();
                String destination = addressUrl(value);
                Space route = routingTarget(destination, false);
                if (route != null && route != currentSpace()) {
                    openRoutedTab(route, destination, routeContainer(route, current().containerId));
                    return true;
                }
                if (screen == Screen.SPACE && !BLANK.equals(current().url)) {
                    openTab(destination, currentSpace().containerId);
                } else {
                    Tab tab = current();
                    boolean loaded = tab.session.isOpen();
                    tab.url = destination;
                    if (loaded) tab.session.loadUri(destination);
                    else {
                        tab.sessionState = null;
                        select(tab);
                    }
                    updateToolbar();
                }
                show(Screen.PAGE);
            }
            return true;
        });
        field.addView(address, new LinearLayout.LayoutParams(0, -1, 1));
        toolbar.addView(field, new LinearLayout.LayoutParams(0, ui.dp(SEARCH_FIELD_HEIGHT), 1));

        spaceButton = ui.icon(R.drawable.ic_house, TEXT, "Open Space", () -> {
            hideKeyboard();
            show(Screen.SPACE, isWebUrl(current().url) ? capturePageReturn(null, current()) : null);
        });
        LinearLayout.LayoutParams spaceSize = new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48));
        spaceSize.setMarginStart(ui.dp(7));
        toolbar.addView(spaceButton, spaceSize);
        pageMenu = ui.icon(R.drawable.ic_menu, TEXT, "Page menu", this::showPageMenu);
        toolbar.addView(pageMenu, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));

        compactControls = ui.row();
        compactControls.setVisibility(View.GONE);
        toolbar.addView(compactControls, new LinearLayout.LayoutParams(0, -1, 1));
        compactControls.addView(ui.icon(R.drawable.ic_close, TEXT, "Close", this::leaveBrowserTask),
                square(48));
        compactGlobe = ui.icon(R.drawable.ic_globe, MUTED, null, null);
        compactControls.addView(compactGlobe, square(25));
        compactSite = ui.title("", 14);
        compactSite.setSingleLine(true);
        compactSite.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        compactSite.setTextDirection(View.TEXT_DIRECTION_LTR);
        compactSite.setPaddingRelative(ui.dp(3), 0, ui.dp(9), 0);
        compactControls.addView(compactSite, new LinearLayout.LayoutParams(0, -2, 1));

        compactOpen = ui.title("Open in Serene", 13);
        compactOpen.setGravity(Gravity.CENTER);
        compactOpen.setSingleLine(true);
        compactOpen.setEllipsize(TextUtils.TruncateAt.END);
        compactOpen.setMaxWidth(ui.dp(152));
        compactOpen.setPaddingRelative(ui.dp(10), 0, ui.dp(14), 0);
        compactOpen.setTooltipText("Open in Serene");
        ui.action(compactOpen, Color.TRANSPARENT, 22, this::expandExternalPage);
        compactControls.addView(compactOpen, new LinearLayout.LayoutParams(-2, ui.dp(44)));
    }

    private boolean compactPage() {
        return screen == Screen.PAGE && miniBrowser != null;
    }

    private void expandExternalPage() {
        if (miniBrowser == null) return;
        Space space = miniBrowser.space();
        Tab tab = current();
        miniBrowser.tabs().tabs.remove(tab);
        discardMiniBrowser();
        if (privateSpace == null) store.active = space;
        restoreRoutingDestination(space).tabs.add(tab);
        select(tab);
        externalTabId = tab.id;
        snapshotTabs();
        scheduleChanges();
        show(Screen.PAGE);
    }

    private Screen discardMiniBrowser() {
        MiniBrowser closed = miniBrowser;
        miniBrowser = null;
        closed.notifyClient(CustomTabsCallback.TAB_HIDDEN);
        dismissPageContextMenu();
        for (Tab tab : closed.tabs().tabs) releaseTab(tab);
        return closed.previousScreen();
    }

    private void dismissMiniBrowser() {
        Screen previous = discardMiniBrowser();
        if (current() == null) restoreSpace();
        show(previous);
    }

    private void positionBar(Screen next) {
        if (downloadAbsorption != null) downloadAbsorption.end();
        toolbar.animate().cancel();
        toolbar.setAlpha(1f);
        toolbar.setTranslationY(0);
        barHidden = false;
        barDismissed = false;
        toolbarScroll.startTouch(current() == null ? 0 : current().scrollY);
        boolean page = next == Screen.PAGE;
        boolean compact = page && miniBrowser != null;
        if (!compact) reserveCompactToolbar(false, 0);
        boolean inSidebar = workspaceSidebarWidth() > 0;
        if ((!inSidebar || toolbar.getParent() != sidebarAddress) && toolbar.getParent() instanceof ViewGroup parent) {
            parent.removeView(toolbar);
        }
        boolean top = prefs.choice("toolbar") == 1;
        boolean standalone = page && current() != null && current().standalone();
        boolean showToolbar = !spaceLocks.requiresUnlock(currentSpace()) && fullscreenSession == null
                && !standalone && (page || next == Screen.SPACE);
        toolbar.setVisibility(!showToolbar ? View.GONE : findBar == null ? View.VISIBLE
                : inSidebar ? View.INVISIBLE : View.GONE);
        field.setVisibility(compact ? View.GONE : View.VISIBLE);
        compactControls.setVisibility(compact ? View.VISIBLE : View.GONE);
        pageMenu.setVisibility(page && !compact ? View.VISIBLE : View.GONE);
        if (compact) {
            compactGlobe.setColorFilter(ui.resolve(MUTED));
            compactSite.setTextColor(ui.resolve(TEXT));
            compactOpen.setTextColor(accent());
        }
        downloadShortcut.setBackground(backdrop());
        placeDownloadIndicator();
        updateArea.setVisibility(fullscreenSession == null && !compact ? View.VISIBLE : View.GONE);
        toolbar.setElevation(page && !inSidebar ? ui.dp(9) : 0);
        toolbar.setClickable(page && !inSidebar);
        toolbar.setSwipeEnabled(page && !inSidebar && !compact);
        searchLoadOutline.setSyncPullProgress(inSidebar && homeSyncRefreshing ? 1 : 0);
        if (inSidebar) {
            toolbar.setPill(null, searchLoadOutline, Color.TRANSPARENT, 0);
            toolbar.setBackgroundColor(ui.resolve(TILE));
            toolbar.setPadding(ui.dp(4), 0, ui.dp(2), 0);
            if (toolbar.getParent() != sidebarAddress) {
                sidebarAddress.addView(toolbar, new FrameLayout.LayoutParams(-1, ui.dp(48)));
            }
            positionUpdateBubble(0);
            positionDownloadShortcut(Gravity.TOP | Gravity.LEFT, ui.dp(12), ui.dp(16));
            return;
        }
        if (page) {
            toolbar.setPill(null, searchLoadOutline, ui.resolve(LINE), ui.dp(1));
            toolbar.setPadding(ui.dp(compact ? 1 : 10), 0, ui.dp(compact ? 6 : 3), 0);
            toolbar.setBackground(backdrop());
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, ui.dp(56),
                    (top ? Gravity.TOP : Gravity.BOTTOM) | Gravity.CENTER_HORIZONTAL);
            content.addView(toolbar, params);
            sizePageBar();
        } else {
            toolbar.setPill(field, homeSyncOutline, ui.tileEdgeColor(), 1);
            toolbar.setBackgroundColor(ui.resolve(TILE));
            int topInset = Math.max(ui.dp(6), homeSyncOutline.glowOutset());
            int bottomInset = Math.max(ui.dp(8), homeSyncOutline.glowOutset());
            toolbar.setPadding(ui.dp(15), topInset, ui.dp(15), bottomInset);
            int height = ui.dp(SEARCH_FIELD_HEIGHT) + topInset + bottomInset;
            root.addView(toolbar, top ? 0 : -1, new LinearLayout.LayoutParams(-1, height));
            positionUpdateBubble(0);
        }
    }

    private void sizePageBar() {
        if (toolbar == null || toolbar.getParent() != content) return;
        var config = getResources().getConfiguration();
        boolean landscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE;
        var params = (FrameLayout.LayoutParams) toolbar.getLayoutParams();
        int margin = ui.dp(landscape ? 8 : 12);
        int height = ui.dp(landscape ? 48 : 56);
        int available = content.getWidth() - 2 * margin;
        int downloadSize = ui.dp(DOWNLOAD_BUBBLE_SIZE);
        int sideGap = ui.dp(8);
        int edgeMargin = ui.dp(16);
        int sideSpace = downloadSize + sideGap + edgeMargin;
        boolean downloadBesidePill = compactPage() && WorkspaceSidebar.isTablet(config.smallestScreenWidthDp)
                && WorkspaceSidebar.isTablet(config.screenWidthDp) && content.getWidth() > 2 * sideSpace;
        int width = -1;
        if (downloadBesidePill) {
            width = Math.min(ui.dp(520), content.getWidth() - 2 * sideSpace);
        } else if (landscape && available > 0) {
            width = Math.min(ui.dp(520), available);
        }
        boolean bottom = (params.gravity & Gravity.VERTICAL_GRAVITY_MASK) == Gravity.BOTTOM;
        reserveCompactToolbar(bottom, compactPage() && toolbar.getVisibility() == View.VISIBLE
                ? height + 2 * margin : 0);
        int downloadMargin = downloadBesidePill
                ? (content.getWidth() - width) / 2 - downloadSize - sideGap : edgeMargin;
        int downloadClearance = downloadBesidePill ? margin + (height - downloadSize) / 2 : height + 2 * margin;
        positionDownloadShortcut((bottom ? Gravity.BOTTOM : Gravity.TOP) | Gravity.END,
                downloadClearance, downloadMargin);
        positionUpdateBubble(bottom ? height + margin : 0);
        if (params.width == width && params.height == height && params.topMargin == margin) return;
        params.width = width;
        params.height = height;
        params.setMargins(margin, margin, margin, margin);
        toolbar.setLayoutParams(params);
    }

    private void reserveCompactToolbar(boolean bottom, int height) {
        var viewport = (FrameLayout.LayoutParams) panes.getLayoutParams();
        int top = bottom ? 0 : height;
        int bottomMargin = bottom ? height : 0;
        if (viewport.topMargin == top && viewport.bottomMargin == bottomMargin) return;
        viewport.topMargin = top;
        viewport.bottomMargin = bottomMargin;
        panes.setLayoutParams(viewport);
    }

    private void positionUpdateBubble(int toolbarClearance) {
        updateToolbarClearance = toolbarClearance;
        layoutUpdateBubble();
    }

    private void layoutUpdateBubble() {
        if (browserFrame == null || content.getWidth() == 0) return;
        var bounds = new Rect(0, 0, content.getWidth(), content.getHeight());
        browserFrame.offsetDescendantRectToMyCoords(content, bounds);
        int left = Math.max(0, bounds.left);
        int right = Math.max(0, browserFrame.getWidth() - bounds.right);
        int bottom = Math.max(0, browserFrame.getHeight() - bounds.bottom)
                + ui.dp(12) + updateToolbarClearance;
        if (updateArea.getPaddingLeft() != left || updateArea.getPaddingRight() != right
                || updateArea.getPaddingBottom() != bottom) {
            updateArea.setPadding(left, 0, right, bottom);
        }
    }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        if (downloadAbsorption != null) downloadAbsorption.end();
        dismissPinPreview();
        clearSidebarSwipe();
        if (workspaceSidebar.getVisibility() == View.VISIBLE || workspaceSidebarWidth() > 0) updateWorkspaceSidebar();
        sizePageBar();
        scheduleSiteColor();
    }

    private void updateBarOnScroll(GeckoSession.ScrollPositionUpdate update) {
        float offset = Math.max(0, update.scrollY);
        if (barHidden) {
            toolbarScroll.reset(offset);
            return;
        }
        if (screen != Screen.PAGE || fullscreenSession != null || findBar != null || address.hasFocus()
                || update.source != GeckoSession.ScrollPositionUpdate.SOURCE_USER_INTERACTION) {
            toolbarScroll.reset(offset);
            return;
        }
        if (toolbarScroll.shouldHide(offset, update.zoom, ui.dp(2 * SEARCH_FIELD_HEIGHT))) {
            setBarHidden(true, true);
        }
    }

    private void dismissBar() {
        if (screen != Screen.PAGE || fullscreenSession != null || findBar != null || barHidden) return;
        hideKeyboard();
        barDismissed = true;
        setBarHidden(true, true);
    }

    private void setBarHidden(boolean hidden, boolean animate) {
        if (screen != Screen.PAGE || compactPage() || toolbar.getParent() == sidebarAddress
                || fullscreenSession != null || findBar != null || current().standalone()
                || hidden == barHidden) return;
        boolean top = prefs.choice("toolbar") == 1;
        float offscreen = ui.dp(top ? -88 : 88);
        PageToolbar bar = toolbar;
        if (hidden && downloadAbsorption != null) downloadAbsorption.end();
        barHidden = hidden;
        bar.animate().cancel();
        if (!hidden) {
            if (barDismissed && bar.getVisibility() == View.INVISIBLE) bar.setTranslationY(offscreen);
            barDismissed = false;
            bar.setVisibility(View.VISIBLE);
            updateSearchLoadOutline();
        }
        float end = hidden ? offscreen : 0;
        if (animate) {
            var animation = bar.animate().translationY(end).setDuration(175);
            if (barDismissed) animation.withEndAction(() -> {
                if (toolbar == bar && barDismissed && bar.getVisibility() == View.VISIBLE) {
                    bar.setVisibility(View.INVISIBLE);
                }
            });
            animation.start();
        } else {
            bar.setTranslationY(end);
        }
    }

    private void setFullscreen(GeckoSession session) {
        boolean fullscreen = session != null;
        if (fullscreenSession == session) return;
        if (downloadAbsorption != null) downloadAbsorption.end();
        clearSidebarSwipe();
        fullscreenSession = session;
        updateSearchLoadOutline();
        firstPane.setFullscreen(fullscreen);
        secondPane.setFullscreen(fullscreen);
        updatePanes(screen == Screen.PAGE || screen == Screen.SPACE);
        if (fullscreen) {
            dismissSheet();
            closeFinder();
            hideKeyboard();
            // Gecko still needs the requesting session to be focused to finish entering fullscreen.
            browser.requestFocus();
            systemBars.hide(WindowInsetsCompat.Type.systemBars());
        } else {
            systemBars.show(WindowInsetsCompat.Type.systemBars());
        }
        toolbar.setVisibility(fullscreen || (screen == Screen.PAGE && current() != null && current().standalone())
                ? View.GONE : barDismissed ? View.INVISIBLE : View.VISIBLE);
        updateArea.setVisibility(fullscreen || compactPage() ? View.GONE : View.VISIBLE);
        placeDownloadIndicator();
        sizePageBar();
        root.requestApplyInsets();
        updateWorkspaceSidebar();
        scheduleSiteColor();
    }

    private void leaveFullscreen() {
        GeckoSession session = fullscreenSession;
        if (session == null) return;
        setFullscreen(null);
        if (session.isOpen()) session.exitFullScreen();
    }

    private Space currentSpace() {
        if (miniBrowser != null) return miniBrowser.space();
        return privateSpace == null ? store.active : privateSpace;
    }

    private void enterPrivate() {
        hideKeyboard();
        snapshotTabs();
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        String id = UUID.randomUUID().toString();
        privateSpace = prefs.privateSpace(id);
        websiteDownloads.beginPrivateSession(id);
        openTab(BLANK, id);
        show(Screen.SPACE);
    }

    private void discardPrivate() {
        if (privateSpace == null) return;
        leaveFullscreen();
        closeFinder();
        releasePanes();
        Space ended = privateSpace;
        privateSpace = null;
        websiteDownloads.endPrivateSession();
        SpaceTabs owner = sessions.remove(ended.id);
        for (Tab tab : owner.tabs) if (tab.session.isOpen()) tab.session.close();
        owner.tabs.clear();
        owner.selected = null;
        runtime.getStorageController().clearDataForSessionContext(ended.containerId);
        address.setText("");
    }

    private void leavePrivate() {
        hideKeyboard();
        discardPrivate();
        restoreSpace();
        show(Screen.SPACE);
        updateSpaceCaptureProtection(screen);
    }

    @Override protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        if (Intent.ACTION_MAIN.equals(intent.getAction())) {
            externalTabId = null;
            if (miniBrowser != null) dismissMiniBrowser();
        }
        openExternal(intent);
    }

    private void openExternal(Intent intent) {
        boolean view = Intent.ACTION_VIEW.equals(intent.getAction());
        String link = view ? intent.getDataString() : sharedWebLink(intent);
        if (link == null || !isWebUrl(link) || Uri.parse(link).getUserInfo() != null) return;
        if (miniBrowser != null) dismissMiniBrowser();
        hideKeyboard();
        CustomTabsSessionToken customTab = view ? CustomTabsSessionToken.getSessionTokenFromIntent(intent) : null;
        WebsiteApp launched = view && customTab == null && privateSpace == null
                ? WebsiteApp.fromShortcut(this, intent) : null;
        Space route = launched == null ? routingTarget(link, true) : null;
        Space destination = route == null ? currentSpace() : route;
        if (spaceLocks.requiresUnlock(destination)) {
            unlockSpace(destination, () -> openExternal(intent));
            return;
        }
        externalTabId = null;
        if (view && launched == null) {
            miniBrowser = new MiniBrowser(destination, screen, new SpaceTabs(),
                    customTab == null ? null : customTab.getCallback());
            miniBrowser.notifyClient(CustomTabsCallback.TAB_SHOWN);
            openTab(link, destination.containerId);
            show(Screen.PAGE);
        } else if (route != null) {
            openRoutedTab(route, link, route.containerId);
        } else {
            openTab(link, destination.containerId);
            current().launchedApp = launched;
            show(Screen.PAGE);
        }
    }

    static String sharedWebLink(Intent intent) {
        if (!Intent.ACTION_SEND.equals(intent.getAction()) || !"text/plain".equals(intent.getType())) return null;
        CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if (text == null) return null;
        String trimmed = text.toString().trim();
        if (!trimmed.chars().anyMatch(Character::isWhitespace) && isWebUrl(trimmed)) {
            return Uri.parse(trimmed).getUserInfo() == null ? trimmed : null;
        }
        var matches = android.util.Patterns.WEB_URL.matcher(trimmed);
        while (matches.find()) {
            String candidate = matches.group();
            if (isWebUrl(candidate) && Uri.parse(candidate).getUserInfo() == null) return candidate;
        }
        return null;
    }

    private void openFinder(GeckoSession session) {
        closeFinder();
        findSession = session;
        var finder = session.getFinder();
        finder.setDisplayFlags(GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL);
        findBar = ui.row();
        findBar.setPaddingRelative(ui.dp(14), 0, ui.dp(4), 0);
        findBar.setBackground(backdrop());
        findBar.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), view.getHeight() / 2f);
            }
        });
        findBar.setClipToOutline(true);
        findBar.setElevation(ui.dp(10));
        EditText query = new EditText(this);
        query.setHint("Find in page");
        query.setSingleLine();
        query.setSaveEnabled(false);
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        query.setTextColor(ui.resolve(TEXT));
        query.setHintTextColor(ui.resolve(MUTED));
        query.setTextSize(15);
        query.setBackground(null);
        query.setPadding(0, 0, 0, 0);
        TextView result = ui.text("", 13, MUTED);
        Consumer<Boolean> search = backwards -> {
            String term = query.getText().toString();
            if (term.isEmpty()) {
                result.setText("");
                finder.clear();
                return;
            }
            finder.find(term, backwards ? GeckoSession.FINDER_FIND_BACKWARDS : GeckoSession.FINDER_FIND_FORWARD)
                    .accept(match -> runOnUiThread(() -> {
                        if (match != null && findSession == session && query.getText().toString().equals(term))
                            result.setText(match.current + "/" + match.total);
                    }), failure -> runOnUiThread(() -> result.setText("")));
        };
        query.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence t, int s, int c, int a) {}
            public void onTextChanged(CharSequence t, int s, int b, int c) {}
            public void afterTextChanged(android.text.Editable t) { search.accept(false); }
        });
        query.setOnEditorActionListener((view, action, event) -> {
            search.accept(false);
            return true;
        });
        findBar.addView(query, new LinearLayout.LayoutParams(0, -1, 1));
        findBar.addView(result);
        findBar.addView(ui.icon(R.drawable.ic_back, TEXT, "Previous match", () -> search.accept(true)), square(44));
        findBar.addView(ui.icon(R.drawable.ic_next, TEXT, "Next match", () -> search.accept(false)), square(44));
        findBar.addView(ui.icon(R.drawable.ic_close, TEXT, "Close find", this::closeFinder), square(44));
        toolbar.setVisibility(toolbar.getParent() == sidebarAddress ? View.INVISIBLE : View.GONE);
        content.addView(findBar, new FrameLayout.LayoutParams(ui.dp(344), ui.dp(44), Gravity.TOP | Gravity.LEFT));
        layoutFindBar();
        query.requestFocus();
        query.post(() -> getSystemService(InputMethodManager.class).showSoftInput(query, 0));
    }

    private void layoutFindBar() {
        if (findBar == null || content.getWidth() == 0) return;
        int inset = ui.dp(10);
        int width = Math.min(ui.dp(344), Math.max(0, content.getWidth() - 2 * inset));
        var params = findBar.getLayoutParams();
        if (params.width != width) {
            params.width = width;
            findBar.setLayoutParams(params);
        }
        int paneCenter = panes.getLeft() + (browser.getLeft() + browser.getRight()) / 2;
        int paneBottom = panes.getTop() + browser.getBottom();
        int right = Math.max(inset, content.getWidth() - width - inset);
        boolean narrowSplitPane = browser.getWidth() < panes.getWidth()
                && browser.getWidth() < width + 2 * inset;
        int left = narrowSplitPane
                ? (paneCenter < content.getWidth() / 2f ? inset : right)
                : Math.max(inset, Math.min(paneCenter - width / 2, right));
        findBar.setTranslationX(left);
        findBar.setTranslationY(Math.max(inset, paneBottom - params.height - inset));
    }

    private void closeFinder() {
        if (findBar == null) return;
        if (findSession.isOpen()) findSession.getFinder().clear();
        content.removeView(findBar);
        findBar = null;
        findSession = null;
        toolbar.setVisibility(barDismissed ? View.INVISIBLE : View.VISIBLE);
        hideKeyboard();
    }

    private SpaceTabs tabs() {
        return miniBrowser == null ? tabsFor(currentSpace()) : miniBrowser.tabs();
    }

    private SpaceTabs tabsFor(Space space) {
        return sessions.computeIfAbsent(space.id, id -> new SpaceTabs());
    }

    private boolean isMiniTab(Tab tab) {
        return miniBrowser != null && miniBrowser.tabs().tabs.contains(tab);
    }

    private SpaceTabs tabOwner(Space space, Tab tab) {
        if (isMiniTab(tab)) return miniBrowser.tabs();
        SpaceTabs owner = sessions.get(space.id);
        return owner != null && owner.tabs.contains(tab) ? owner : null;
    }

    private Tab current() {
        return tabs().selected;
    }

    private GeckoSession activeWebsiteSession() {
        return foreground && screen == Screen.PAGE && !spaceLocks.requiresUnlock(currentSpace()) && current() != null
                ? current().session : null;
    }

    private void openTab(String url, String containerId) {
        Space space = currentSpace();
        Tab tab = createTab(space, url, space == privateSpace ? space.containerId : containerId);
        tabs().tabs.add(tab);
        if (spaceLocks.requiresUnlock(space)) {
            tabs().selected = tab;
            return;
        }
        tab.session.open(runtime);
        select(tab);
        if (!BLANK.equals(url)) tab.session.loadUri(url);
    }

    private Space routingTarget(String url, boolean external) {
        if (privateSpace != null) return null;
        String id = store.routing.destination(url, external, target -> spaceById(target) != null);
        return spaceById(id);
    }

    private Space spaceById(String id) {
        for (Space space : store.spaces) if (space.id.equals(id)) return space;
        return null;
    }

    private String routeContainer(Space target, String inherited) {
        return inherited.equals(currentSpace().containerId) ? target.containerId : inherited;
    }

    private void openRoutedTab(Space space, String url, String container) {
        openRoutedTab(space, url, container, null);
    }

    private void openRoutedTab(Space space, String url, String container, PointF downloadOrigin) {
        if (spaceLocks.requiresUnlock(space)) {
            unlockSpace(space, () -> openRoutedTab(space, url, container, downloadOrigin));
            return;
        }
        boolean switched = space != store.active;
        if (switched) {
            restoreRoutingDestination(space);
            store.active = space;
        }
        openTab(url, container);
        current().downloadOrigin = downloadOrigin;
        snapshotTabs();
        show(Screen.PAGE);
        if (switched) toast("New tab opened in " + space.name);
    }

    private void openWebLink(Tab source, String url) {
        Space target = isMiniTab(source) ? null : routingTarget(url, false);
        if (target != null) openRoutedTab(target, url, routeContainer(target, source.containerId));
        else openTab(url, source.containerId);
    }

    private SpaceTabs restoreRoutingDestination(Space space) {
        SpaceTabs owner = tabsFor(space);
        if (owner.tabs.isEmpty()) for (Shortcut saved : space.pages) restoreTab(space, saved);
        return owner;
    }

    private boolean isSavedPage(Space space, Tab tab) {
        return store.savedTab(space, new Shortcut(tab.id, "", tab.url, tab.containerId)) != null;
    }

    private boolean handlesPageRouting(Space space, Tab tab) {
        return !isMiniTab(tab) && !tab.standalone() && !LiveFolders.generated(tab.id) && !isSavedPage(space, tab);
    }

    private boolean autoGlanceEnabled(Space space, Tab tab) {
        return space != privateSpace && !tab.standalone() && prefs.enabled("automaticGlance", false)
                && isSavedPage(space, tab);
    }

    static boolean externalGlanceLink(String source, String destination) {
        if (!isWebUrl(source) || !isWebUrl(destination)) return false;
        Uri uri = Uri.parse(destination);
        return uri.getUserInfo() == null && !Uri.parse(source).getHost().equalsIgnoreCase(uri.getHost());
    }

    private void registerRouting(Space space, Tab tab) {
        if (routingExtension == null || space == privateSpace) return;
        GeckoSession session = tab.session;
        session.getWebExtensionController().setMessageDelegate(routingExtension, new WebExtension.MessageDelegate() {
            @Override public void onConnect(WebExtension.Port port) {
                if (port.sender.session != session || !port.sender.isTopLevel() || !ROUTING_CHANNEL.equals(port.name)) {
                    port.disconnect();
                    return;
                }
                var connection = new RoutingPort(space, tab);
                routingPorts.put(port, connection);
                port.setDelegate(new WebExtension.PortDelegate() {
                    @Override public void onDisconnect(WebExtension.Port closed) {
                        routingPorts.remove(closed);
                    }

                    @Override public void onPortMessage(Object value, WebExtension.Port sender) {
                        if (!(value instanceof JSONObject message)) return;
                        String url = message.optString("url");
                        boolean active = activeWebsiteSession() == session && currentSpace() == space
                                && linkPreview == null && fullscreenSession == null;
                        boolean glance = active && autoGlanceEnabled(space, tab) && externalGlanceLink(tab.url, url);
                        Space target = active && handlesPageRouting(space, tab) ? routingTarget(url, false) : null;
                        boolean routed = target != null && target != space;
                        try {
                            sender.postMessage(new JSONObject().put("id", message.optInt("id"))
                                    .put("handled", glance || routed));
                        } catch (JSONException failure) {
                            throw new IllegalStateException(failure);
                        }
                        if (glance) showLinkPreview(tab, url);
                        else if (routed) openRoutedTab(target, url, routeContainer(target, tab.containerId),
                                browser.takeRecentTap(session));
                    }
                });
                updateRoutingPort(port, connection);
            }
        }, ROUTING_CHANNEL);
    }

    private void updateRoutingPort(WebExtension.Port port, RoutingPort source) {
        try {
            JSONArray rules = new JSONArray();
            if (handlesPageRouting(source.space(), source.tab())) {
                for (SpaceRouting.Rule rule : store.routing.rules) {
                    Space destination = spaceById(rule.destination());
                    if (destination == null && !SpaceRouting.CURRENT.equals(rule.destination())) continue;
                    rules.put(new JSONObject().put("matchType", rule.match().key).put("reference", rule.reference())
                            .put("route", destination != null && destination != source.space()));
                }
            }
            port.postMessage(new JSONObject().put("rules", rules)
                    .put("autoGlance", autoGlanceEnabled(source.space(), source.tab())));
        } catch (JSONException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private void setSplitResizeScrollbars(boolean resizing) {
        GeckoSession first = firstPane.getSession();
        GeckoSession second = secondPane.getSession();
        try {
            JSONObject message = new JSONObject().put("splitResizing", resizing);
            for (var entry : routingPorts.entrySet()) {
                GeckoSession session = entry.getValue().tab().session;
                if (session == first || session == second) entry.getKey().postMessage(message);
            }
        } catch (JSONException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private void saveRouting() {
        store.saveRouting();
        routingPorts.forEach(this::updateRoutingPort);
        show(Screen.ROUTING);
    }

    private Tab createTab(Space space, String url, String containerId) {
        GeckoSession session = new GeckoSession(new GeckoSessionSettings.Builder()
                .usePrivateMode(space == privateSpace).contextId(containerId).build());
        session.setPromptDelegate(formPrompts);
        session.setPermissionDelegate(websitePermissions);
        Tab tab = new Tab(session, containerId, url);
        session.setTranslationsSessionDelegate(new SessionTranslation.Delegate() {
            @Override public void onTranslationStateChange(GeckoSession session,
                                                            SessionTranslation.TranslationState state) {
                tab.translation = state;
            }
        });
        registerRouting(space, tab);
        tab.desktop = prefs.enabled("desktop", false);
        prefs.applySession(session, tab.desktop);
        session.setScrollDelegate(new GeckoSession.ScrollDelegate() {
            @Override public void onScrollChanged(GeckoSession session, int x, int y) {
                tab.scrollY = Math.max(0, y);
            }
        });
        session.setCompositorScrollDelegate(new GeckoSession.CompositorScrollDelegate() {
            @Override public void onScrollChanged(GeckoSession session, GeckoSession.ScrollPositionUpdate update) {
                if (current() == tab) updateBarOnScroll(update);
            }
        });
        session.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override public GeckoResult<AllowOrDeny> onLoadRequest(
                    GeckoSession session, LoadRequest request) {
                if (!request.isRedirect || request.isDirectNavigation) {
                    tab.userStartedAppLinkNavigation = request.hasUserGesture && !request.isDirectNavigation;
                }
                if (activeWebsiteSession() != session || linkPreview != null || request.isDirectNavigation) return null;
                if (!request.isRedirect) {
                    tab.downloadOrigin = request.hasUserGesture ? browser.takeRecentTap(session) : null;
                }
                if (!request.hasUserGesture && !request.isRedirect) return null;
                ExternalAppLink link = ExternalAppLink.parse(request.uri);
                if (link == null) return null;
                if (link.webLink()) return handleWebAppLink(tab, link, request.isRedirect);
                if (request.hasUserGesture && !request.isRedirect && link.fallback() == null) {
                    if (!startExternalApp(link.intent())) showAppLinkFallback(session, link);
                    return GeckoResult.deny();
                }
                return askToOpenApp(tab, link, link.webApp(BrowserActivity.this));
            }

            @Override public void onLocationChange(GeckoSession session, String url,
                    java.util.List<GeckoSession.PermissionDelegate.ContentPermission> permissions,
                    Boolean hasUserGesture) {
                if (url == null) return;
                if (screen == Screen.PAGE && current() == tab && !url.equals(tab.url)) dismissSheet();
                boolean wasStandalone = tab.standalone();
                tab.url = url;
                if (screen == Screen.PAGE && current() == tab && wasStandalone != tab.standalone()) positionBar(Screen.PAGE);
                if (linkPreview != null && linkPreview.session == session) linkPreview.setAddress(url);
                if (current() == tab && !address.hasFocus()) updateToolbar();
            }

            @Override public void onCanGoBack(GeckoSession session, boolean canGoBack) {
                tab.canGoBack = canGoBack;
            }

            @Override public void onCanGoForward(GeckoSession session, boolean canGoForward) {
                tab.canGoForward = canGoForward;
            }

            @Override public GeckoResult<GeckoSession> onNewSession(GeckoSession session, String uri) {
                SpaceTabs owner = tabOwner(space, tab);
                if (owner == null || uri == null || !prefs.enabled("newWindows", true))
                    return GeckoResult.fromValue(null);
                boolean foregroundTab = foreground && currentSpace() == space && current() == tab
                        && screen == Screen.PAGE && linkPreview == null;
                boolean startsBlank = uri.isEmpty() || BLANK.equals(uri);
                if (startsBlank ? !foregroundTab : !isWebUrl(uri)) return GeckoResult.fromValue(null);
                if (foregroundTab && fullscreenSession == null && autoGlanceEnabled(space, tab)
                        && externalGlanceLink(tab.url, uri)) {
                    Tab preview = createTab(space, uri, containerId);
                    preview.opener = new TabOpener(space.id, tab.id);
                    preview.desktop = tab.desktop;
                    prefs.applySession(preview.session, preview.desktop);
                    hideKeyboard();
                    presentLinkPreview(tab, preview, uri);
                    return GeckoResult.fromValue(preview.session);
                }
                boolean mini = isMiniTab(tab);
                Space route = mini || startsBlank || space == privateSpace || tab.standalone()
                        ? null : routingTarget(uri, false);
                Space destination = route == null ? space : route;
                // Leave Gecko's original request in its source Space when authentication would be needed.
                if (spaceLocks.requiresUnlock(destination)) destination = space;
                String context = containerId.equals(space.containerId) ? destination.containerId : containerId;
                SpaceTabs destinationTabs = mini ? owner : restoreRoutingDestination(destination);
                Tab child = createTab(destination, startsBlank ? BLANK : uri, context);
                child.opener = new TabOpener(space.id, tab.id);
                if (foregroundTab) child.downloadOrigin = browser.takeRecentTap(session);
                destinationTabs.tabs.add(child);
                if (foregroundTab) {
                    closeFinder();
                    hideKeyboard();
                    if (!mini && privateSpace == null) store.active = destination;
                    attachTab(child);
                    if (destination != space) toast("New tab opened in " + destination.name);
                }
                return GeckoResult.fromValue(child.session);
            }
        });
        session.setProgressDelegate(new GeckoSession.ProgressDelegate() {
            @Override public void onSessionStateChange(GeckoSession session, GeckoSession.SessionState state) {
                if (!session.getSettings().getUsePrivateMode() && tabOwner(space, tab) != null && !state.isEmpty()) {
                    tab.sessionState = new GeckoSession.SessionState(state);
                    if (isMiniTab(tab)) return;
                    // History and scroll updates can arrive after the page-load snapshot.
                    root.removeCallbacks(saveTabState);
                    root.postDelayed(saveTabState, 500L);
                }
            }

            @Override public void onPageStart(GeckoSession session, String url) {
                if (isMiniTab(tab) && current() == tab) {
                    miniBrowser.notifyClient(CustomTabsCallback.NAVIGATION_STARTED);
                }
                tab.documentGeneration++;
                tab.translation = null;
                tab.installableApp = null;
                formPrompts.onPageStart(session);
                tab.scrollY = 0;
                tab.hasPainted = false;
                tab.loadSucceeded = false;
                tab.loading = true;
                tab.loadProgress = 0;
                if (screen == Screen.PAGE && current() == tab) {
                    if (browser.getSession() != session) show(Screen.PAGE);
                    leaveFullscreen();
                    dismissSheet();
                    toolbarScroll.reset(0);
                    setBarHidden(false, true);
                    updatePageBackground();
                }
                if (current() == tab) updateSearchLoadOutline();
            }

            @Override public void onProgressChange(GeckoSession session, int value) {
                tab.loadProgress = value;
                if (tab == animatedPageLoad && tab.documentGeneration >= animatedPageGeneration) {
                    searchLoadOutline.setPageRefreshProgress(value);
                    hiddenSidebarRefreshOutline.setPageRefreshProgress(value);
                }
                if (current() == tab) updateSearchLoadOutline();
            }

            @Override public void onPageStop(GeckoSession session, boolean success) {
                if (isMiniTab(tab) && current() == tab) {
                    miniBrowser.notifyClient(success ? CustomTabsCallback.NAVIGATION_FINISHED
                            : CustomTabsCallback.NAVIGATION_FAILED);
                }
                tab.userStartedAppLinkNavigation = false;
                tab.loadSucceeded = success;
                tab.loading = false;
                tab.loadProgress = 100;
                if (tab == animatedPageLoad && tab.documentGeneration >= animatedPageGeneration) {
                    animatedPageLoad = null;
                    searchLoadOutline.finishPageRefresh(success);
                    hiddenSidebarRefreshOutline.finishPageRefresh(success);
                }
                if (current() == tab) updateSearchLoadOutline();
                if (success) {
                    tab.downloadOrigin = null;
                    tab.hasPainted = true;
                    if (current() == tab) scheduleSiteColor();
                }
                if (!success || tabOwner(space, tab) == null || !isWebUrl(tab.url)) return;
                if (session.getSettings().getUsePrivateMode()) return;
                rememberVisit(tab);
                if (screen == Screen.SPACE && space == store.active && !address.hasFocus()) show(screen);
                else if (screen == Screen.PAGE && space == store.active && workspaceSidebar.isShown())
                    updateWorkspaceSidebar();
            }
        });
        session.setContentDelegate(new GeckoSession.ContentDelegate() {
            @Override public void onWebAppManifest(GeckoSession session, org.json.JSONObject manifest) {
                if (space != privateSpace) tab.installableApp = WebsiteApp.fromManifest(manifest, tab.url);
            }

            @Override public void onExternalResponse(GeckoSession session, org.mozilla.geckoview.WebResponse response) {
                if (tabOwner(space, tab) != null) {
                    PointF origin = tab.downloadOrigin;
                    tab.downloadOrigin = null;
                    if (origin == null) origin = browser.takeRecentTap(session);
                    websiteDownloads.save(response, session.getSettings().getUsePrivateMode() ? tab.containerId : null,
                            origin);
                } else WebsiteDownloads.discard(response);
            }

            @Override public void onFirstContentfulPaint(GeckoSession session) {
                tab.hasPainted = true;
                if (current() == tab) scheduleSiteColor();
            }

            @Override public void onCloseRequest(GeckoSession session) {
                if (linkPreview != null && linkPreview.session == session) {
                    dismissLinkPreview();
                } else if (tab.opener != null) {
                    SpaceTabs owner = tabOwner(space, tab);
                    if (owner != null) closeWebsiteTab(space, owner, tab);
                }
            }

            @Override public void onFullScreen(GeckoSession session, boolean fullscreen) {
                if (fullscreen) {
                    if (screen == Screen.PAGE && current() == tab && browser.getSession() == session) {
                        setFullscreen(session);
                    } else if (session.isOpen()) {
                        session.exitFullScreen();
                    }
                } else if (fullscreenSession == session) {
                    setFullscreen(null);
                }
            }

            @Override public void onCrash(GeckoSession session) {
                if (fullscreenSession == session) setFullscreen(null);
            }

            @Override public void onKill(GeckoSession session) {
                if (fullscreenSession == session) setFullscreen(null);
                // A background kill can be reported after the activity resumes.
                if (resumed && current() == tab) root.post(() -> {
                    if (resumed && current() == tab) restoreVisiblePage();
                });
            }

            @Override public void onTitleChange(GeckoSession session, String title) {
                tab.title = title == null ? "" : title;
            }

            @Override public void onContextMenu(GeckoSession session, int x, int y, ContextElement element) {
                if (activeWebsiteSession() == session && linkPreview == null && fullscreenSession == null) {
                    // Gecko reports CSS screen coordinates. Views use physical screen pixels.
                    showPageContextMenu(tab, ui.dp(x), ui.dp(y), element);
                }
            }
        });
        return tab;
    }

    private void rememberVisit(Tab tab) {
        siteIcons.visited(tab.url);
        if (prefs.enabled("history", true)) {
            store.visited(new Shortcut(tabTitle(tab), tab.url, tab.containerId));
            sync.visited(tabTitle(tab), tab.url);
        }
        snapshotTabs();
        scheduleChanges();
    }

    private void showLinkPreview(Tab source, String url) {
        dismissSheet();
        hideKeyboard();
        Tab tab = createTab(currentSpace(), url, source.containerId);
        tab.desktop = source.desktop;
        prefs.applySession(tab.session, tab.desktop);
        tab.session.open(runtime);
        presentLinkPreview(source, tab, url);
        tab.session.loadUri(url);
    }

    private void presentLinkPreview(Tab source, Tab tab, String url) {
        LinkPreview preview = new LinkPreview(this, ui, tab.session, url, () -> {
            tabs().tabs.add(tab);
            select(tab);
            if (tab.loadSucceeded && isWebUrl(tab.url)) rememberVisit(tab);
        }, privateSpace == null && !isMiniTab(source) && canSplit(source) ? () -> {
            tabs().tabs.add(tab);
            createSplit(source, tab, getResources().getConfiguration().orientation
                    == Configuration.ORIENTATION_LANDSCAPE ? "vsep" : "hsep");
            if (tab.loadSucceeded && isWebUrl(tab.url)) rememberVisit(tab);
        } : null);
        if (currentSpace().locked)
            preview.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        linkPreview = preview;
        preview.setOnDismissListener(dialog -> {
            if (linkPreview == preview) linkPreview = null;
        });
        preview.show();
        preview.resize(content.getWidth(), content.getHeight());
    }

    private void dismissLinkPreview() {
        if (linkPreview == null) return;
        linkPreview.dismiss();
        linkPreview = null;
    }

    private void showPageContextMenu(Tab tab, int x, int y, GeckoSession.ContentDelegate.ContextElement element) {
        List<PageContextMenu.Item> actions = new ArrayList<>();
        boolean privateMode = tab.session.getSettings().getUsePrivateMode();
        String link = element.linkUri;
        boolean webLink = link != null && isWebUrl(link);
        if (webLink) {
            ExternalAppLink appLink = ExternalAppLink.parse(link);
            if (appLink != null && appLink.webApp(this) != null) {
                actions.add(new PageContextMenu.Item(R.drawable.ic_open_in_new, "Open in app",
                        () -> openAppFromMenu(tab, appLink)));
            }
            if (!privateMode) {
                actions.add(new PageContextMenu.Item(R.drawable.ic_eye, "Preview link", () -> showLinkPreview(tab, link)));
            }
            actions.add(new PageContextMenu.Item(R.drawable.ic_plus, "Open in new tab", () -> openWebLink(tab, link)));
            if (!privateMode) {
                actions.add(new PageContextMenu.Item(R.drawable.ic_container, "Open in Container",
                        () -> chooseContainerId("Open link in Container", id -> openTab(link, id))));
            }
            actions.add(new PageContextMenu.Item(R.drawable.ic_copy, "Copy link", () -> {
                ClipData clip = ClipData.newPlainText("Link", link);
                if (privateMode) {
                    android.os.PersistableBundle extras = new android.os.PersistableBundle();
                    extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
                    clip.getDescription().setExtras(extras);
                }
                getSystemService(ClipboardManager.class).setPrimaryClip(clip);
                if (Build.VERSION.SDK_INT < 33) toast("Link copied");
            }));
            actions.add(new PageContextMenu.Item(R.drawable.ic_share, "Share link", () -> shareLink(link, "Share link")));
        }
        String image = element.srcUri;
        if (element.type == GeckoSession.ContentDelegate.ContextElement.TYPE_IMAGE && image != null
                && WebsiteDownloads.canSaveImage(image)) {
            actions.add(new PageContextMenu.Item(R.drawable.ic_down, "Save image",
                    () -> websiteDownloads.saveImage(runtime, image, privateMode ? tab.containerId : null)));
        }
        if (actions.isEmpty()) return;
        dismissSheet();
        PageContextMenu menu = new PageContextMenu(content, ui, accent(),
                webLink ? Uri.parse(link).getHost() : null, actions, this::dismissPageContextMenu);
        if (menu.open(ui, x, y)) {
            pageContextMenu = menu;
            ui.haptics.play(menu);
        }
    }

    private void shareLink(String link, String title) {
        Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link);
        startActivity(Intent.createChooser(share, title));
    }

    private void revealBarForTouch() {
        if (!barHidden) return;
        setBarHidden(false, true);
        if (!barHidden) toolbarScroll.holdVisibleUntilNextTouch();
    }

    private boolean showToolbarForRefresh() {
        if (screen != Screen.PAGE || fullscreenSession != null || findBar != null
                || toolbar.getParent() != content || current().standalone()) return true;
        if (current().scrollY <= 0) revealBarForTouch();
        return !barHidden && toolbar.getVisibility() == View.VISIBLE && toolbar.getTranslationY() == 0;
    }

    private SearchLoadOutline pullRefreshOutline() {
        return hiddenSidebarRefresh.getVisibility() == View.VISIBLE
                ? hiddenSidebarRefreshOutline : searchLoadOutline;
    }

    private boolean canRefreshPageFromPull() {
        Tab tab = current();
        return screen == Screen.PAGE && tab != null && tab.scrollY <= 0
                && isWebUrl(tab.url) && animatedPageLoad == null;
    }

    private PageView newPageView() {
        PageView view = new PageView(this, ui,
                progress -> {
                    if (animatedPageLoad != null) return;
                    var outline = pullRefreshOutline();
                    if (outline == hiddenSidebarRefreshOutline && progress > 0) {
                        hiddenSidebarRefresh.setTranslationY(ui.dp(TABLET_REFRESH_TRAVEL_DP) * (float) progress);
                    }
                    outline.setPullProgress((float) progress);
                },
                this::showToolbarForRefresh, this::canRefreshPageFromPull,
                () -> {
                    Tab tab = current();
                    animatedPageLoad = tab;
                    animatedPageGeneration = tab.documentGeneration + 1;
                    hiddenSidebarRefresh.setTranslationY(ui.dp(TABLET_REFRESH_TRAVEL_DP));
                    searchLoadOutline.beginPageRefresh(true);
                    hiddenSidebarRefreshOutline.beginPageRefresh(true);
                    tab.session.reload();
                });
        var revealBar = new PageToolbar.RevealSwipe(this);
        view.setOnTouchListener((target, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                if (view != browser) {
                    for (Tab tab : tabs().tabs) {
                        if (tab.session != view.getSession()) continue;
                        select(tab);
                        snapshotTabs();
                        break;
                    }
                }
                if (view == browser && screen == Screen.PAGE) toolbarScroll.startTouch(current().scrollY);
            }
            if (revealBar.onTouch(event, view.getHeight() / 2f) && view == browser) {
                revealBarForTouch();
            }
            return false;
        });
        view.setActivityContextDelegate(() -> this);
        view.setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW);
        return view;
    }

    private void assignTabId(Tab tab, String id) {
        assignTabId(currentSpace(), tab, id);
    }

    private void assignTabId(Space space, Tab tab, String id) {
        TabSplit split = space.splits.stream().filter(pair -> pair.contains(tab.id)).findFirst().orElse(null);
        if (split != null && !tab.id.equals(id)) {
            space.splits.remove(split);
            String first = split.first().equals(tab.id) ? id : split.first();
            String second = split.second().equals(tab.id) ? id : split.second();
            space.splits.add(new TabSplit(split.id(), first, second, split.grid(), split.ratio()));
        }
        tab.id = id;
    }

    private TabSplit splitFor(Tab tab) {
        if (tab == null || privateSpace != null) return null;
        return store.active.splits.stream().filter(split -> split.contains(tab.id)).findFirst().orElse(null);
    }

    private Tab findTab(String id) {
        return tabs().tabs.stream().filter(tab -> tab.id.equals(id)).findFirst().orElse(null);
    }

    private void loadTab(Tab tab) {
        currentSpace().unloadedTabs.remove(tab.id);
        if (!tab.session.isOpen()) {
            tab.session.open(runtime);
            if (tab.sessionState != null) tab.session.restoreState(tab.sessionState);
            else if (isWebUrl(tab.url)) tab.session.loadUri(tab.url);
        }
    }

    private void select(Tab tab) {
        if (spaceLocks.requiresUnlock(currentSpace())) {
            tabs().selected = tab;
            return;
        }
        loadTab(tab);
        attachTab(tab);
    }

    private void releasePanes() {
        firstPane.releaseSession();
        secondPane.releaseSession();
    }

    private void updatePanes(boolean showSplit) {
        if (spaceLocks.requiresUnlock(currentSpace())) {
            releasePanes();
            browser = firstPane;
            panes.configure(null, accent());
            return;
        }
        Tab active = current();
        TabSplit split = showSplit && fullscreenSession == null && !compactPage() ? splitFor(active) : null;
        Tab first = split == null ? active : findTab(split.first());
        Tab second = split == null ? null : findTab(split.second());
        if (first == null || second == null || !first.session.isOpen() && first == active
                || !second.session.isOpen() && second == active) {
            first = active;
            second = null;
            split = null;
        }
        GeckoSession firstSession = first != null && first.session.isOpen() ? first.session : null;
        if (split != null) {
            loadTab(first);
            loadTab(second);
            firstSession = first.session;
        }
        GeckoSession secondSession = second == null ? null : second.session;
        if (firstPane.getSession() != firstSession) firstPane.releaseSession();
        if (secondPane.getSession() != secondSession) secondPane.releaseSession();
        if (firstSession != null && firstPane.getSession() == null) firstPane.setSession(firstSession);
        if (secondSession != null && secondPane.getSession() == null) secondPane.setSession(secondSession);
        PageView activeView = active == second && second != null ? secondPane : firstPane;
        if (browser != activeView) browser.removeCallbacks(sampleSiteColor);
        browser = activeView;
        panes.configure(split, accent());
    }

    private void attachTab(Tab tab) {
        Tab previous = current();
        boolean wasStandalone = previous != null && previous.standalone();
        dismissLinkPreview();
        dismissSheet();
        browser.resetPull();
        if (previous != tab) {
            closeFinder();
            leaveFullscreen();
        }
        tabs().selected = tab;
        updatePanes(screen == Screen.PAGE || screen == Screen.SPACE);
        if (previous != tab && screen == Screen.PAGE) {
            if (!address.hasFocus()) browser.requestFocus();
            ScrollView rendered = sidebarScroll;
            root.post(() -> {
                if (screen == Screen.PAGE && current() == tab && sidebarScroll == rendered) updateWorkspaceSidebar();
            });
        }
        updateSearchLoadOutline();
        if (screen == Screen.PAGE && wasStandalone != tab.standalone()) positionBar(Screen.PAGE);
        updateToolbar();
        toolbarScroll.startTouch(tab.scrollY);
        setBarHidden(false, false);
        updatePageBackground();
        scheduleSiteColor();
    }

    private boolean canSplit(Tab tab) {
        return splitEligible(tab) && splitFor(tab) == null;
    }

    private boolean splitEligible(Tab tab) {
        return isWebUrl(tab.url) && !tab.standalone() && !LiveFolders.generated(tab.id);
    }

    private void chooseSplit(Tab first) {
        int icon = R.drawable.ic_split_side_by_side;
        SereneSheet menu = newSheet(ui.icon(icon, accent(), null, null), "Split with tab", false);
        addSplitCandidates(menu, first);
        menu.show();
    }

    private void addSplitCandidates(SereneSheet menu, Tab first) {
        Space space = currentSpace();
        for (Tab second : tabs().tabs) {
            if (second == first || !canSplit(second)) continue;
            menu.rowKeepingOpen(R.drawable.ic_split_side_by_side,
                    tabTitle(second) + "\n" + Uri.parse(second.url).getHost(), true,
                    () -> menu.openSubmenu("Split layout", () -> {
                        menu.row(R.drawable.ic_split_side_by_side, "Side by side", true,
                                () -> createChosenSplit(space, first, second, "vsep"));
                        menu.row(R.drawable.ic_split_stacked, "Top and bottom", true,
                                () -> createChosenSplit(space, first, second, "hsep"));
                    }));
        }
    }

    private void createChosenSplit(Space space, Tab first, Tab second, String grid) {
        if (currentSpace() == space && tabs().tabs.contains(first) && tabs().tabs.contains(second)
                && canSplit(first) && canSplit(second)) {
            createSplit(first, second, grid);
        }
    }

    private static int splitIcon(boolean stacked) {
        return stacked ? R.drawable.ic_split_stacked : R.drawable.ic_split_side_by_side;
    }

    private void createSplit(Tab first, Tab second, String grid) {
        createSplit(first, second, grid, second);
    }

    private void createSplit(Tab first, Tab second, String grid, Tab active) {
        TabSplit.pair(currentSpace().splits, first.id, second.id, grid);
        hideKeyboard();
        select(active);
        snapshotTabs();
        scheduleChanges();
        show(Screen.PAGE);
    }

    private WorkspaceStore.SplitEssential savedSplitEssential(Space space, TabSplit split) {
        Tab first = findTab(split.first()), second = findTab(split.second());
        for (var saved : space.splitEssentials) {
            if (saved.split().id().equals(split.id())) return saved;
            if (first != null && second != null
                    && (matchesSplitMember(saved.first(), first) && matchesSplitMember(saved.second(), second)
                    || matchesSplitMember(saved.first(), second) && matchesSplitMember(saved.second(), first))) return saved;
        }
        return null;
    }

    private boolean matchesSplitMember(Shortcut saved, Tab tab) {
        return saved.containerId().equals(tab.containerId)
                && (saved.id().equals(tab.id) || saved.url().equals(tab.url));
    }

    private void saveSplitEssential(TabSplit split) {
        Tab first = findTab(split.first()), second = findTab(split.second());
        if (first == null || second == null) return;
        var saved = new WorkspaceStore.SplitEssential(split,
                new Shortcut(first.id, tabTitle(first), first.url, first.containerId),
                new Shortcut(second.id, tabTitle(second), second.url, second.containerId));
        currentSpace().splitEssentials.removeIf(item -> item.split().id().equals(split.id()));
        currentSpace().splitEssentials.add(saved);
        store.save();
        toast("Split saved to Essentials");
    }

    private void openSplitEssential(WorkspaceStore.SplitEssential saved) {
        select(restoreSplitEssential(saved));
        snapshotTabs();
        scheduleChanges();
        show(Screen.PAGE);
    }

    private Tab restoreSplitEssential(WorkspaceStore.SplitEssential saved) {
        Space space = currentSpace();
        TabSplit existing = space.splits.stream().filter(split -> split.id().equals(saved.split().id()))
                .findFirst().orElse(null);
        if (existing != null && findTab(existing.first()) != null && findTab(existing.second()) != null) {
            return findTab(existing.first());
        } else {
            Tab first = openSplitMember(space, saved.first()), second = openSplitMember(space, saved.second());
            String id = saved.split().id();
            // Reopening a saved pair after separating a published split creates a new group.
            if (id.startsWith("desktop:") || store.desktopOwner(id) != null) id = UUID.randomUUID().toString();
            var split = new TabSplit(id, first.id, second.id, saved.split().grid(), saved.split().ratio());
            space.splits.add(split);
            int index = space.splitEssentials.indexOf(saved);
            space.splitEssentials.set(index, new WorkspaceStore.SplitEssential(split,
                    new Shortcut(first.id, saved.first().title(), saved.first().url(), first.containerId),
                    new Shortcut(second.id, saved.second().title(), saved.second().url(), second.containerId)));
            return first;
        }
    }

    private Tab openSplitMember(Space space, Shortcut page) {
        Tab existing = findTab(page.id());
        if (existing != null && splitFor(existing) == null) return existing;
        if (existing == null && store.spaces.stream().noneMatch(other -> other != space
                && other.pages.stream().anyMatch(item -> item.id().equals(page.id())))) return restoreTab(space, page);
        Tab tab = createTab(space, page.url(), page.containerId());
        tab.title = page.title();
        tabs().tabs.add(tab);
        return tab;
    }

    private void replaceSplit(TabSplit split, TabSplit replacement) {
        List<TabSplit> splits = currentSpace().splits;
        splits.set(splits.indexOf(split), replacement);
        panes.configure(replacement, accent());
    }

    private void updateToolbar() {
        Tab tab = current();
        if (tab == null) return;
        String value = screen == Screen.SPACE || BLANK.equals(tab.url) ? "" : tab.url;
        Uri uri = Uri.parse(value);
        String host = uri.getHost();
        if (compactPage()) {
            String scheme = "http".equalsIgnoreCase(uri.getScheme()) ? "http://" : "";
            String port = uri.getPort() < 0 ? "" : ":" + uri.getPort();
            compactSite.setText(host == null ? compactDownloadStatus() : scheme + host + port);
        }
        address.setText(prefs.enabled("fullUrl", false) || address.hasFocus() || host == null || value.startsWith("http://") ? value : host);
        if (address.hasFocus()) address.selectAll();
    }

    private void restoreSpace() {
        if (miniBrowser != null) return;
        Space space = store.active;
        if (tabs().tabs.isEmpty()) {
            for (Shortcut page : space.pages) {
                restoreTab(space, page);
            }
        }
        if (tabs().tabs.isEmpty()) openTab(BLANK, space.containerId);
        else {
            if (current() == null)
                tabs().selected = tabs().tabs.get(Math.max(0, Math.min(space.selected, tabs().tabs.size() - 1)));
            if (!space.unloadedTabs.contains(current().id)) select(current());
            else {
                releasePanes();
                updateToolbar();
            }
        }
    }

    private Tab restoreTab(Space space, Shortcut page) {
        if (!isWebUrl(page.url())) return null;
        SpaceTabs owner = tabsFor(space);
        Tab tab = createTab(space, page.url(), page.containerId());
        // A saved Essential uses the tile's ID even after navigation changes its URL.
        if (owner.essentialTab(page) == null) tab.id = page.id();
        tab.title = page.title();
        String serialized = space.tabStates.get(page.id());
        if (serialized != null) {
            GeckoSession.SessionState state = GeckoSession.SessionState.fromString(serialized);
            if (state != null && !state.isEmpty()) tab.sessionState = state;
        }
        owner.tabs.add(tab);
        return tab;
    }

    private void snapshotTabs() {
        root.removeCallbacks(saveTabState);
        for (Space space : store.spaces) {
            SpaceTabs owner = sessions.get(space.id);
            if (owner == null) continue;
            var previousPages = new ArrayList<>(space.pages);
            var openIds = new java.util.HashSet<String>();
            for (Tab tab : owner.tabs) openIds.add(tab.id);
            space.splits.removeIf(split -> !openIds.contains(split.first()) || !openIds.contains(split.second()));
            space.pages.clear();
            space.selected = 0;
            for (Tab tab : owner.tabs) {
                Shortcut page;
                if (isWebUrl(tab.url)) {
                    page = new Shortcut(tab.id, tabTitle(tab), tab.url, tab.containerId);
                } else {
                    if (space.splits.stream().noneMatch(split -> split.contains(tab.id))) continue;
                    // Gecko can report an internal URL while a split member is being restored.
                    page = previousPages.stream().filter(saved -> saved.id().equals(tab.id)).findFirst().orElse(null);
                    if (page == null) continue;
                }
                if (tab == owner.selected) space.selected = space.pages.size();
                space.pages.add(page);
                space.recentlyClosed.removeIf(closed -> closed.id().equals(tab.id));
                if (tab.sessionState != null) space.tabStates.put(tab.id, tab.sessionState.toString());
                else space.tabStates.remove(tab.id);
            }
            var retained = new java.util.HashSet<String>();
            for (Shortcut page : space.pages) retained.add(page.id());
            space.unloadedTabs.retainAll(retained);
            for (Shortcut page : space.recentlyClosed) retained.add(page.id());
            space.tabStates.keySet().retainAll(retained);
        }
        store.save();
    }

    private void reconcileSyncedSessions() {
        for (Space space : store.spaces) {
            SpaceTabs owner = sessions.get(space.id);
            if (owner == null) continue;
            ArrayList<Tab> previous = new ArrayList<>(owner.tabs);
            Tab selected = owner.selected;
            owner.tabs.clear();
            for (Shortcut page : space.pages) {
                Tab tab = previous.stream().filter(item -> item.id.equals(page.id())
                        && item.containerId.equals(page.containerId()) && item.url.equals(page.url()))
                        .findFirst().orElse(null);
                if (tab == null) restoreTab(space, page);
                else {
                    owner.tabs.add(tab);
                    previous.remove(tab);
                }
            }
            for (Tab tab : previous) {
                if (BLANK.equals(tab.url) && space.pages.isEmpty()) owner.tabs.add(tab);
                else releaseTab(tab);
            }
            owner.selected = owner.tabs.contains(selected) ? selected
                    : owner.tabs.isEmpty() ? null : owner.tabs.get(Math.min(space.selected, owner.tabs.size() - 1));
        }
        if (privateSpace == null && miniBrowser == null) {
            if (current() == null) restoreSpace();
            else if (screen == Screen.PAGE) select(current());
        }
    }

    private void releaseTab(Tab tab) {
        if (fullscreenSession == tab.session) leaveFullscreen();
        if (firstPane.getSession() == tab.session) firstPane.releaseSession();
        if (secondPane.getSession() == tab.session) secondPane.releaseSession();
        if (tab.session.isOpen()) tab.session.close();
    }

    @Override protected void onStart() {
        super.onStart();
        if (screen == Screen.PRIVACY) show(Screen.PRIVACY);
        else ((SereneApplication) getApplication()).refreshWebsitePush();
        if (updates != null && privateSpace == null) updates.start(prefs.enabled("updateChecks", true));
        foreground = true;
        liveFolders.setActive(privateSpace == null && !spaceLocks.requiresUnlock(store.active));
        if (firstStart || changesPending || System.currentTimeMillis() - sync.getLastSync() >= 300000L)
            scheduleSync(1500L);
        firstStart = false;
    }

    private void scheduleChanges() {
        changesPending = true;
        scheduleSync(Math.max(10000L, Math.min(60000L, sync.getLastSync() + 60000L - System.currentTimeMillis())));
    }

    private void scheduleSync(long delay) {
        root.removeCallbacks(automaticSync);
        if (foreground && sync.getConnected() && sync.getAutomatic() && sync.getLastSync() != 0)
            root.postDelayed(automaticSync, delay);
    }

    private void runAutomaticSync() {
        if (!foreground || !sync.getConnected() || !sync.getAutomatic()) return;
        if (sync.getBusy()) scheduleSync(5000L);
        else syncNow(false, true);
    }

    @Override protected void onPause() {
        resumed = false;
        if (appLinkPrompt != null) appLinkPrompt.dismiss();
        websiteDownloads.pausePicker();
        passwordRevealGeneration++;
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
        Tab tab = tabs().tabs.stream().filter(candidate -> candidate.session == session).findFirst().orElse(null);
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
            Tab tab = tabsFor(store.active).selected;
            if (previous == Screen.PAGE && tab != null && isWebUrl(tab.url)) state.putString(VISIBLE_TAB_STATE, tab.id);
        }
    }

    private void restoreVisiblePage() {
        if (screen != Screen.PAGE || spaceLocks.requiresUnlock(currentSpace())) return;
        Tab tab = current();
        if (tab == null || !isWebUrl(tab.url)) return;
        if (!tab.session.isOpen()) {
            if (firstPane.getSession() == tab.session) firstPane.releaseSession();
            if (secondPane.getSession() == tab.session) secondPane.releaseSession();
            tab.hasPainted = false;
            tab.loadSucceeded = false;
            tab.loading = false;
            loadTab(tab);
        }
        if (browser.getSession() != tab.session) updatePanes(true);
    }

    @Override public void onUserInteraction() {
        super.onUserInteraction();
        armSpaceLock();
    }

    private void armSpaceLock() {
        root.removeCallbacks(idleSpaceLock);
        if (foreground && spaceLocks.hasUnlocked()) root.postDelayed(idleSpaceLock, SpaceLocks.IDLE_TIMEOUT_MS);
    }

    private void updateSpaceCaptureProtection(Screen destination) {
        int flag = android.view.WindowManager.LayoutParams.FLAG_SECURE;
        boolean lockedChoices = destination == Screen.APP_LINK_CHOICES && settingsSpace.locked;
        if (privateSpace != null || currentSpace().locked || lockedChoices) getWindow().addFlags(flag);
        else getWindow().clearFlags(flag);
    }

    private void lockSpacesNow() {
        root.removeCallbacks(idleSpaceLock);
        if (!spaceLocks.lockAll()) return;
        if (!spaceLocks.requiresUnlock(currentSpace())) {
            if (screen == Screen.APP_LINK_CHOICES && spaceLocks.requiresUnlock(settingsSpace)) {
                show(Screen.SPACE_SETTINGS);
            }
            return;
        }
        if (readerView != null) readerView.dismiss();
        hideKeyboard();
        dismissPageContextMenu();
        if (miniBrowser != null) {
            discardMiniBrowser();
            if (current() == null) restoreSpace();
        }
        show(Screen.SPACE);
    }

    private void authenticateSpace(String title, Runnable authenticated) {
        if (spaceAuthentication != null) return;
        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        if (keyguard == null || !keyguard.isDeviceSecure()) {
            toast("Set an Android screen lock to lock Spaces");
            return;
        }
        spaceAuthentication = new CancellationSignal();
        authenticateFormFill(spaceAuthentication, title, success -> {
            spaceAuthentication = null;
            if (success && !isFinishing() && !isDestroyed()) authenticated.run();
        });
    }

    private void unlockSpace(Space space, Runnable afterUnlock) {
        authenticateSpace("Unlock " + space.name, () -> {
            if (!store.spaces.contains(space)) return;
            spaceLocks.unlockAll(store.spaces);
            armSpaceLock();
            afterUnlock.run();
        });
    }

    @Override protected void onStop() {
        foreground = false;
        if (downloadAbsorption != null) downloadAbsorption.end();
        if (readerView != null) readerView.dismiss();
        lockSpacesNow();
        liveFolders.setActive(false);
        if (pageMorph != null) pageMorph.cancel();
        if (searchBarMorph != null) searchBarMorph.cancel();
        dismissLinkPreview();
        dismissSheet();
        root.removeCallbacks(automaticSync);
        snapshotTabs();
        super.onStop();
    }

    private void switchSpace(Space next) {
        if (privateSpace != null) {
            store.active = next;
            leavePrivate();
            store.save();
            return;
        }
        boolean fromSidebar = workspaceSidebar.isShown();
        hideKeyboard();
        store.active = next;
        restoreSpace();
        snapshotTabs();
        show(fromSidebar && !spaceLocks.requiresUnlock(next) && isWebUrl(current().url)
                ? Screen.PAGE : Screen.SPACE);
    }

    private void show(Screen next) {
        show(next, null);
    }

    private record PageReturn(Shortcut shortcut, Tab tab, Bitmap page, Rect start) {}
    private record SearchBarFrame(Bitmap image, Rect bounds, int edgeColor, float edgeWidth) {}

    private void show(Screen next, PageReturn pageReturn) {
        if (next == Screen.PAGE && spaceLocks.requiresUnlock(currentSpace())) {
            show(Screen.SPACE);
            return;
        }
        if ((next == Screen.SPACE_SETTINGS || next == Screen.APP_LINK_CHOICES)
                && !store.spaces.contains(settingsSpace)) {
            show(Screen.SPACES);
            return;
        }
        if (next == Screen.APP_LINK_CHOICES && spaceLocks.requiresUnlock(settingsSpace)) {
            show(Screen.SPACE_SETTINGS);
            return;
        }
        if (next == Screen.CONTAINER_SETTINGS
                && store.containers.stream().noneMatch(container -> container.id().equals(settingsContainerId))) {
            show(Screen.CONTAINERS);
            return;
        }
        if (next == Screen.LIVE_FOLDER_SETTINGS) {
            var folder = liveFolderPage.space().folders.folders.get(liveFolderPage.folderId());
            if (liveFolderPage.space() != currentSpace() || spaceLocks.requiresUnlock(liveFolderPage.space())
                    || folder == null || folder.live() == null) {
                show(Screen.SPACE);
                return;
            }
        }
        if (next == Screen.RECENTLY_CLOSED
                && (privateSpace != null || spaceLocks.requiresUnlock(currentSpace()))) {
            show(Screen.SPACE);
            return;
        }
        updateSpaceCaptureProtection(next);
        if (next == Screen.PAGE && current() != null && !current().session.isOpen()) select(current());
        if ((tabDrag != null || splitEssentialDrag != null) && (next == Screen.SPACE || next == screen)) return;
        clearSidebarSwipe();
        finishSplitEssentialDrag();
        if (tabDrag != null) finishTabDrag(null);
        if (pageMorph != null) pageMorph.cancel();
        if (searchBarMorph != null) searchBarMorph.cancel();
        boolean morphSearchBar = miniBrowser == null && (screen == Screen.PAGE && next == Screen.SPACE
                || screen == Screen.SPACE && next == Screen.PAGE) && workspaceSidebarWidth() == 0
                && ValueAnimator.areAnimatorsEnabled();
        SearchBarFrame searchStart = morphSearchBar ? captureSearchBar() : null;
        if (next != screen && (screen == Screen.PASSWORDS || screen == Screen.SETTINGS
                || chromePage.findFocus() instanceof EditText)) hideKeyboard();
        if (next == Screen.SETTINGS || next == Screen.PAGE || next == Screen.SPACE) settingsSearchDestination = null;
        if (next == Screen.PAGE || next == Screen.SPACE) {
            settingsQuery = "";
            settingsQueryBeforeReveal = null;
        }
        if (next != Screen.PAGE) leaveFullscreen();
        dismissLinkPreview();
        dismissSheet();
        browser.resetPull();
        closeFinder();
        if (next != Screen.PAGE) dismissFloatingSidebar();
        screen = next;
        if (next == Screen.PAGE && current() != null) {
            for (var entry : routingPorts.entrySet()) {
                if (entry.getValue().tab() == current()) updateRoutingPort(entry.getKey(), entry.getValue());
            }
        }
        reconcileLiveFolderOwnership();
        liveFolders.setActive(foreground && privateSpace == null && !spaceLocks.requiresUnlock(store.active));
        int color = accent();
        if (next != Screen.PAGE) {
            root.setBackground(backdrop());
        }
        if (!address.hasFocus()) updateToolbar();
        updatePanes(next == Screen.PAGE || next == Screen.SPACE);
        panes.setVisibility(next == Screen.PAGE ? View.VISIBLE : View.INVISIBLE);
        chromePage.setVisibility(next == Screen.PAGE ? View.GONE : View.VISIBLE);
        if (next != Screen.SPACE) chromePage.removeAllViews();
        updateWorkspaceSidebar(pageReturn);
        positionBar(next);
        updateSearchLoadOutline();
        if (updates != null) updates.theme(color, backdrop());
        addressIcon.setImageResource(privateSpace == null ? R.drawable.ic_search : R.drawable.ic_private);
        addressIcon.setColorFilter(next == Screen.PAGE || privateSpace != null ? color : ui.resolve(MUTED));
        address.setImportantForAutofill(privateSpace == null ? View.IMPORTANT_FOR_AUTOFILL_AUTO : View.IMPORTANT_FOR_AUTOFILL_NO);
        address.setHint(privateSpace == null ? "Search or enter address" : "Private search or address");
        address.setImeOptions(EditorInfo.IME_ACTION_GO |
                (privateSpace != null ? EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING : 0));
        spaceButton.setColorFilter(privateSpace == null ? ui.resolve(TEXT) : color);
        scheduleSiteColor();

        switch (next) {
            case PAGE, SPACE -> { }
            case SETTINGS -> renderSettings();
            case GESTURE_TUTORIALS -> settingsRows(next, null);
            case APPEARANCE, BROWSING, SEARCH_SHORTCUTS, HARDWARE_SHORTCUTS, PRIVACY, SITES,
                    INTEGRATIONS, SYNC, SPACES, ROUTING, CONTAINERS, LAYOUT_BACKUP, PAYMENT_CARDS ->
                    settingsRows(next, null);
            case SPACE_SETTINGS -> renderSpaceDetails(settingsSpace,
                    new SettingsRows(Screen.SPACE_SETTINGS, settingsSpace.name,
                            settingsPage(settingsSpace.name, Screen.SPACES), null));
            case APP_LINK_CHOICES -> renderAppLinkChoices(settingsSpace);
            case CONTAINER_SETTINGS -> {
                Container container = store.container(settingsContainerId);
                renderContainerSettings(container, new SettingsRows(Screen.CONTAINER_SETTINGS, container.name(),
                        settingsPage(container.name(), Screen.CONTAINERS), null));
            }
            case SEARCH_SHORTCUT -> renderSearchShortcut(settingsSearchShortcut);
            case ROUTING_RULE -> renderRoutingRule(settingsRoutingRule);
            case LIVE_FOLDER_SETTINGS -> renderLiveFolderSettings(liveFolderPage);
            case HISTORY, BOOKMARKS -> renderLibrary(screen == Screen.HISTORY);
            case RECENTLY_CLOSED -> renderRecentlyClosed(currentSpace());
            case PASSWORDS -> renderSavedPasswords();
            case DOWNLOADS -> renderDownloads();
        }
        if (searchStart != null) {
            OneShotPreDrawListener.add(root, () -> {
                if (screen == next) morphSearchBar(searchStart);
            });
        }
    }

    private SearchBarFrame captureSearchBar() {
        Rect bounds = toolbar.pillBounds();
        if (!toolbar.isShown() || bounds.isEmpty()) return null;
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

        ValueAnimator morph = ValueAnimator.ofFloat(0f, 1f);
        searchBarMorph = morph;
        morph.setDuration(240);
        morph.setInterpolator(new PathInterpolator(.2f, .72f, .24f, 1f));
        morph.addUpdateListener(animation -> {
            float progress = animation.getAnimatedFraction();
            Rect from = start.bounds();
            Rect to = end.bounds();
            frame.set(
                    from.left + (to.left - from.left) * progress,
                    from.top + (to.top - from.top) * progress,
                    from.right + (to.right - from.right) * progress,
                    from.bottom + (to.bottom - from.bottom) * progress);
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

    private void updateWorkspaceSidebar() {
        if (sidebarSwipePreview) return;
        updateWorkspaceSidebar(null);
        if ((toolbar.getParent() == sidebarAddress) != (workspaceSidebarWidth() > 0)) {
            boolean editing = address.hasFocus();
            positionBar(screen);
            if (editing) address.requestFocus();
        }
    }

    private int workspaceSidebarWidth() {
        if (screen != Screen.SPACE && screen != Screen.PAGE || compactPage() || fullscreenSession != null
                || spaceLocks.requiresUnlock(currentSpace())
                || screen == Screen.PAGE && (current() == null || current().standalone())) return 0;
        Configuration config = getResources().getConfiguration();
        return WorkspaceSidebar.widthDp(config.screenWidthDp, config.smallestScreenWidthDp, prefs.mobileView());
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            multiTouchStream = false;
            sidebarSwipeOwned = false;
            if (!sidebarSwipePreview) sidebarSwipeStart = null;
        } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
            multiTouchStream = true;
        }

        if (sidebarSwipeOwned) {
            if (sidebarSwipePreview && sidebarSwipeSettle == null) {
                if (action == MotionEvent.ACTION_MOVE) moveSidebarSwipe(event);
                else if (action == MotionEvent.ACTION_POINTER_UP || action == MotionEvent.ACTION_UP) {
                    if (moveSidebarSwipe(event)) {
                        float commit = swipeProgress(ui.dp(SIDEBAR_SWIPE_COMMIT));
                        settleSidebarSwipe(sidebarSwipeProgress >= commit);
                    }
                } else if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN) {
                    settleSidebarSwipe(false);
                }
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) sidebarSwipeOwned = false;
            return true;
        }

        if (handleSidebarOutsideTap(event)) return true;
        if (!sidebarSwipePreview && action == MotionEvent.ACTION_POINTER_DOWN) {
            sidebarSwipeStart = event.getPointerCount() == 2 ? startSidebarSwipe(event) : null;
        } else if (!sidebarSwipePreview && action == MotionEvent.ACTION_MOVE && sidebarSwipeStart != null
                && moveSidebarSwipe(event)) {
            sidebarSwipeOwned = true;
            cancelChildTouch(event);
            return true;
        } else if (!sidebarSwipePreview && (action == MotionEvent.ACTION_POINTER_UP
                || action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)) {
            sidebarSwipeStart = null;
        }
        return super.dispatchTouchEvent(event);
    }

    private void cancelChildTouch(MotionEvent event) {
        MotionEvent cancel = MotionEvent.obtain(event);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(cancel);
        cancel.recycle();
    }

    private boolean handleSidebarOutsideTap(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            sidebarOutsideTap = null;
            if (!sidebarSwipePreview && sidebarPresentation == WorkspaceSidebar.Presentation.FLOATING
                    && canChangeSidebar() && !insideView(workspaceSidebar, event.getX(), event.getY(), workspaceSidebar.getWidth())) {
                sidebarOutsideTap = new android.graphics.PointF(event.getX(), event.getY());
            }
        } else if (sidebarOutsideTap != null) {
            int slop = ViewConfiguration.get(this).getScaledTouchSlop();
            if (action == MotionEvent.ACTION_CANCEL || event.getPointerCount() != 1
                    || Math.abs(event.getX() - sidebarOutsideTap.x) > slop
                    || Math.abs(event.getY() - sidebarOutsideTap.y) > slop) {
                sidebarOutsideTap = null;
            } else if (action == MotionEvent.ACTION_UP) {
                sidebarOutsideTap = null;
                cancelChildTouch(event);
                setSidebarPresentation(WorkspaceSidebar.Presentation.HIDDEN);
                return true;
            }
        }
        return false;
    }

    private boolean insideView(View target, float x, float y, int width) {
        int[] location = new int[2];
        target.getLocationInWindow(location);
        return x >= location[0] && x < location[0] + width
                && y >= location[1] && y < location[1] + target.getHeight();
    }

    private SidebarSwipeStart startSidebarSwipe(MotionEvent event) {
        if (!canChangeSidebar() || event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER
                || event.getToolType(1) != MotionEvent.TOOL_TYPE_FINGER) return null;
        boolean hidden = sidebarPresentation == WorkspaceSidebar.Presentation.HIDDEN;
        View target = hidden ? workspaceViewport : workspaceSidebar;
        int width = hidden ? sidebarSlideDistance() : target.getWidth();
        for (int i = 0; i < 2; i++) {
            if (!insideView(target, event.getX(i), event.getY(i), width)) return null;
        }
        return new SidebarSwipeStart(sidebarPresentation, event.getPointerId(0), event.getPointerId(1),
                event.getX(0), event.getY(0), event.getX(1), event.getY(1));
    }

    private boolean moveSidebarSwipe(MotionEvent event) {
        var start = sidebarSwipeStart;
        int first = event.findPointerIndex(start.firstId());
        int second = event.findPointerIndex(start.secondId());
        if (first < 0 || second < 0 || !canChangeSidebar() || start.presentation() != sidebarPresentation) {
            if (sidebarSwipePreview) settleSidebarSwipe(false);
            else sidebarSwipeStart = null;
            return false;
        }
        float firstX = event.getX(first) - start.firstX();
        float firstY = event.getY(first) - start.firstY();
        float secondX = event.getX(second) - start.secondX();
        float secondY = event.getY(second) - start.secondY();
        if (!sidebarSwipePreview) {
            sidebarSwipeDirection = start.presentation().swipe(firstX, firstY, secondX, secondY,
                    ui.dp(SIDEBAR_SWIPE_START));
            if (sidebarSwipeDirection == null) return false;
            sidebarSwipePreview = true;
            if (sidebarSwipeDirection == WorkspaceSidebar.Swipe.RIGHT) {
                updateWorkspaceSidebar(null);
                workspaceSidebar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            } else if (sidebarSwipeDirection == WorkspaceSidebar.Swipe.DOWN) {
                workspaceSidebar.setBackground(backdrop());
                workspaceSidebar.setClipToOutline(true);
                workspaceSidebar.setElevation(ui.dp(12));
            }
        }
        drawSidebarSwipe(swipeProgress(sidebarSwipeDirection.travel(firstX, firstY, secondX, secondY)));
        return true;
    }

    private float swipeProgress(float travel) {
        int slop = ui.dp(SIDEBAR_SWIPE_START);
        int distance = switch (sidebarSwipeDirection) {
            case RIGHT, LEFT -> sidebarSlideDistance();
            case DOWN, UP -> ui.dp(SIDEBAR_MORPH_TRAVEL);
        };
        return Math.max(0, Math.min(1, (travel - slop) / Math.max(1, distance)));
    }

    private int sidebarSlideDistance() {
        return ui.dp(workspaceSidebarWidth() + FLOATING_SIDEBAR_INSET);
    }

    private void drawSidebarSwipe(float progress) {
        sidebarSwipeProgress = progress;
        float inset = ui.dp(FLOATING_SIDEBAR_INSET);
        float top = ui.dp(FLOATING_SIDEBAR_TOP);
        float towardEnd = workspaceViewport.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? -1 : 1;
        switch (sidebarSwipeDirection) {
            case RIGHT -> workspaceSidebar.setTranslationX(-sidebarSlideDistance() * (1 - progress));
            case LEFT -> workspaceSidebar.setTranslationX(-sidebarSlideDistance() * progress);
            case DOWN, UP -> {
                boolean down = sidebarSwipeDirection == WorkspaceSidebar.Swipe.DOWN;
                float height = workspaceViewport.getHeight();
                float floatingHeight = Math.max(1, height - top - inset);
                float fromHeight = down ? Math.max(1, height) : floatingHeight;
                workspaceSidebar.setPivotY(0);
                workspaceSidebar.setTranslationX((down ? 1 : -1) * towardEnd * inset * progress);
                workspaceSidebar.setTranslationY((down ? 1 : -1) * top * progress);
                workspaceSidebar.setScaleY(1 + ((down ? floatingHeight : height) / fromHeight - 1) * progress);
            }
        }
    }

    private void settleSidebarSwipe(boolean commit) {
        var destination = sidebarSwipeDirection.destination;
        if (!ValueAnimator.areAnimatorsEnabled()) {
            finishSidebarSwipe(commit, destination);
            return;
        }
        ValueAnimator settle = ValueAnimator.ofFloat(sidebarSwipeProgress, commit ? 1 : 0);
        sidebarSwipeSettle = settle;
        settle.setDuration(180);
        settle.setInterpolator(new PathInterpolator(.2f, .72f, .24f, 1f));
        settle.addUpdateListener(animation -> drawSidebarSwipe((float) animation.getAnimatedValue()));
        settle.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (sidebarSwipeSettle == settle) finishSidebarSwipe(commit, destination);
            }
        });
        settle.start();
    }

    private void finishSidebarSwipe(boolean commit, WorkspaceSidebar.Presentation destination) {
        sidebarSwipeSettle = null;
        clearSidebarSwipe();
        if (commit && canChangeSidebar()) setSidebarPresentation(destination);
        else updateWorkspaceSidebar();
    }

    private void clearSidebarSwipe() {
        sidebarSwipeStart = null;
        sidebarSwipeDirection = null;
        sidebarOutsideTap = null;
        ValueAnimator settle = sidebarSwipeSettle;
        sidebarSwipeSettle = null;
        if (settle != null) settle.cancel();
        if (!sidebarSwipePreview) return;
        sidebarSwipePreview = false;
        workspaceSidebar.setTranslationX(0);
        workspaceSidebar.setTranslationY(0);
        workspaceSidebar.setScaleY(1);
        workspaceSidebar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    }

    private boolean canChangeSidebar() {
        return screen == Screen.PAGE && workspaceSidebarWidth() > 0 && tabDrag == null && splitEssentialDrag == null;
    }

    private void setSidebarPresentation(WorkspaceSidebar.Presentation presentation) {
        if (!canChangeSidebar() || presentation == sidebarPresentation) return;
        clearSidebarSwipe();
        ui.haptics.play(root);
        hideKeyboard();
        sidebarPresentation = presentation;
        updateWorkspaceSidebar();
    }

    private void dismissFloatingSidebar() {
        if (sidebarPresentation == WorkspaceSidebar.Presentation.FLOATING) {
            sidebarPresentation = WorkspaceSidebar.Presentation.HIDDEN;
        }
    }

    private void updateWorkspaceSidebar(PageReturn pageReturn) {
        if (workspaceSidebar == null || tabDrag != null || splitEssentialDrag != null) return;
        int width = workspaceSidebarWidth();
        if (width == 0) dismissFloatingSidebar();
        var presentation = screen == Screen.SPACE ? WorkspaceSidebar.Presentation.DOCKED : sidebarPresentation;
        if (sidebarSwipePreview && presentation == WorkspaceSidebar.Presentation.HIDDEN) {
            presentation = WorkspaceSidebar.Presentation.FLOATING;
        }
        boolean showRefreshCircle = screen == Screen.PAGE && width > 0
                && presentation == WorkspaceSidebar.Presentation.HIDDEN;
        int refreshVisibility = showRefreshCircle ? View.VISIBLE : View.GONE;
        if (hiddenSidebarRefresh.getVisibility() != refreshVisibility) {
            searchLoadOutline.setPullProgress(0);
            hiddenSidebarRefreshOutline.setPullProgress(0);
            hiddenSidebarRefresh.setVisibility(refreshVisibility);
        }
        boolean docked = presentation == WorkspaceSidebar.Presentation.DOCKED;
        boolean floating = presentation == WorkspaceSidebar.Presentation.FLOATING;
        spaceButton.setVisibility(screen == Screen.PAGE && !compactPage() && width == 0 ? View.VISIBLE : View.GONE);
        liveFolderViews.clear();
        if (screen == Screen.SPACE) chromePage.removeAllViews();
        if (width == 0 || presentation == WorkspaceSidebar.Presentation.HIDDEN) {
            workspaceSidebar.setVisibility(View.GONE);
            if (width == 0) {
                clearWorkspaceSidebar();
                sidebarScroll = null;
                sidebarSpaceId = null;
            }
            updateWorkspaceFrame(false);
            if (screen == Screen.SPACE) renderWorkspace(chromePage, pageReturn);
            placeDownloadIndicator();
            return;
        }
        Space space = currentSpace();
        int offset = sidebarScroll != null && space.id.equals(sidebarSpaceId) ? sidebarScroll.getScrollY() : 0;
        layoutWorkspaceSidebar(ui.dp(width), floating);
        workspaceSidebar.setVisibility(View.VISIBLE);
        updateWorkspaceFrame(screen == Screen.PAGE && docked);
        clearWorkspaceSidebar();
        sidebarScroll = renderWorkspace(workspaceSidebar, null);
        placeDownloadIndicator();
        sidebarSpaceId = space.id;
        ScrollView scroll = sidebarScroll;
        if (offset > 0) scroll.post(() -> scroll.scrollTo(0, offset));
    }

    private void clearWorkspaceSidebar() {
        for (int i = workspaceSidebar.getChildCount() - 1; i >= 0; i--) {
            if (workspaceSidebar.getChildAt(i) != sidebarAddress) workspaceSidebar.removeViewAt(i);
        }
    }

    private void layoutWorkspaceSidebar(int width, boolean floating) {
        ViewGroup host = floating ? workspaceViewport : workspaceRow;
        if (workspaceSidebar.getParent() != host) {
            ((ViewGroup) workspaceSidebar.getParent()).removeView(workspaceSidebar);
            if (floating) host.addView(workspaceSidebar, 1);
            else host.addView(workspaceSidebar, 0);
        }
        if (floating) {
            var params = new FrameLayout.LayoutParams(width, -1, Gravity.TOP | Gravity.START);
            params.setMarginStart(ui.dp(FLOATING_SIDEBAR_INSET));
            params.topMargin = ui.dp(FLOATING_SIDEBAR_TOP);
            params.bottomMargin = ui.dp(FLOATING_SIDEBAR_INSET);
            workspaceSidebar.setLayoutParams(params);
            workspaceSidebar.setBackground(backdrop());
        } else {
            workspaceSidebar.setLayoutParams(new LinearLayout.LayoutParams(width, -1));
            workspaceSidebar.setBackground(null);
        }
        workspaceSidebar.setElevation(floating ? ui.dp(12) : 0);
        workspaceSidebar.setClipToOutline(floating);
    }

    private ScrollView renderWorkspace(LinearLayout host, PageReturn pageReturn) {
        Space space = currentSpace();
        boolean inSidebar = host == workspaceSidebar;
        LinearLayout header = ui.row();
        header.setPadding(ui.dp(20), ui.dp(8), ui.dp(12), ui.dp(6));
        LinearLayout brand = ui.row();
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.serene_mark);
        logo.setContentDescription(getString(R.string.browser_name));
        logo.setColorFilter(ui.light ? ui.resolve(TEXT) : Color.WHITE);
        brand.addView(logo, square(36));
        header.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        if (!spaceLocks.requiresUnlock(space))
            header.addView(ui.icon(R.drawable.ic_search, TEXT, "Search tabs", this::openTabSearch), square(48));
        if (privateSpace == null)
            header.addView(ui.icon(R.drawable.ic_history, TEXT, "History", () -> openLibrary(Screen.HISTORY)), square(48));
        if (inSidebar) {
            if (sidebarDownloads.getParent() instanceof ViewGroup parent) parent.removeView(sidebarDownloads);
            header.addView(sidebarDownloads, square(48));
        } else {
            header.addView(ui.icon(R.drawable.ic_downloads, TEXT, "Downloads", this::openDownloads), square(48));
        }
        header.addView(ui.icon(R.drawable.ic_settings, TEXT, "Settings", this::openSettings), square(48));
        host.addView(header, 0);

        SpaceGestureFrame swipe = new SpaceGestureFrame(inSidebar);
        swipe.content = scrollBody(swipe, 17);
        ScrollView scroll = (ScrollView) swipe.content.getParent();
        scroll.setTag(space.id);
        scroll.setFillViewport(true);
        swipe.outgoing = scroll;
        host.addView(swipe, new LinearLayout.LayoutParams(-1, 0, 1));
        openTabsStart = populateSpace(swipe.content, space, tabs(), privateSpace != null, pageReturn, inSidebar, null);
        addSpaceSwitcher(host, space, swipe);
        return (ScrollView) swipe.content.getParent();
    }

    private View populateSpace(LinearLayout list, Space space, SpaceTabs owner, boolean privateMode,
                               PageReturn pageReturn, boolean inSidebar, Map<Shortcut, View> previewIcons) {
        ArrayList<Shortcut> tiles = privateMode ? new ArrayList<>()
                : store.essentials.getOrDefault(space.containerId, new ArrayList<>());
        LinearLayout heading = ui.row();
        TextView title = ui.title(space.name, 19);
        singleLine(title);
        title.setPadding(ui.dp(5), 0, 0, 0);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        list.addView(heading);
        if (spaceLocks.requiresUnlock(space) || space.locked && space != currentSpace()) {
            View unlock = settingRow(R.drawable.ic_lock, "Unlock Space", "Confirm your Android screen lock",
                    () -> unlockSpace(space, () -> {
                        if (currentSpace() != space) return;
                        restoreSpace();
                        show(Screen.SPACE);
                    }));
            list.addView(unlock);
            return unlock;
        }
        if (!privateMode) {
            ui.bindLongClick(heading, () -> createTabFolder(space, TabFolders.ROOT));
            ui.bindLongClick(list, () -> createTabFolder(space, TabFolders.ROOT));
            dropTarget(heading, drag -> placeDragged(drag, true, null));
        }
        if (!tiles.isEmpty() || !privateMode && !space.splitEssentials.isEmpty()) {
            addEssentials(list, space, tiles, owner, pageReturn, previewIcons);
        }
        addDivider(list, 12);
        boolean hasPinnedTabs = !space.pins.isEmpty() || !space.folders.folders.isEmpty();
        if (!privateMode) {
            if (hasPinnedTabs) {
                ImageView pin = ui.icon(R.drawable.ic_pin, MUTED, null, null);
                pin.setScaleType(ImageView.ScaleType.FIT_CENTER);
                LinearLayout.LayoutParams marker = new LinearLayout.LayoutParams(ui.dp(12), ui.dp(12));
                marker.gravity = Gravity.END;
                marker.setMarginEnd(ui.dp(8));
                list.addView(pin, marker);
            }
            addPinnedTabs(list, space);
        }
        if (hasPinnedTabs) addDivider(list, 8);

        int openTabsIndex = list.getChildCount();
        if (inSidebar) {
            LinearLayout newTab = ui.row();
            newTab.addView(ui.icon(R.drawable.ic_plus, TEXT, null, null), square(42));
            newTab.addView(ui.title("New tab", 16), new LinearLayout.LayoutParams(0, -2, 1));
            ui.action(newTab, TILE, 15, () -> startNewTab(space.containerId));
            if (!privateMode) ui.bindLongClick(newTab, () -> chooseContainerId("New tab in Container", this::startNewTab));
            list.addView(newTab, new LinearLayout.LayoutParams(-1, ui.dp(51)));
        }
        if (owner != null && !owner.tabs.isEmpty()) {
            Map<String, Tab> visible = new LinkedHashMap<>();
            for (Tab tab : owner.tabs) {
                if (isWebUrl(tab.url) && !tab.hasTile(tiles) && !LiveFolders.generated(tab.id))
                    visible.put(tab.id, tab);
            }
            var rendered = new java.util.HashSet<String>();
            for (Tab tab : visible.values()) {
                if (rendered.contains(tab.id)) continue;
                TabSplit split = space.splits.stream().filter(pair -> pair.contains(tab.id)).findFirst().orElse(null);
                Tab first = split == null ? null : visible.get(split.first());
                Tab second = split == null ? null : visible.get(split.second());
                if (first == null || second == null) {
                    addTab(list, tab, space, owner, privateMode, pageReturn, false);
                } else {
                    LinearLayout pair = ui.row();
                    pair.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    addTab(pair, first, space, owner, privateMode, null, true);
                    addTab(pair, second, space, owner, privateMode, null, true);
                    var size = new LinearLayout.LayoutParams(-1, ui.dp(48));
                    size.topMargin = size.bottomMargin = ui.dp(2);
                    list.addView(pair, size);
                    rendered.add(first.id);
                    rendered.add(second.id);
                }
            }
        } else {
            for (Shortcut page : space.pages) {
                if (isWebUrl(page.url()) && !LiveFolders.generated(page.id())
                        && tiles.stream().noneMatch(tile -> tile.id().equals(page.id()))) {
                    list.addView(settingRow(siteIcon(page.url(), page.title(), 22, null), page.title(), null,
                            () -> {}, ui.icon(R.drawable.ic_close, MUTED, null, null)));
                }
            }
        }
        if (list.getChildCount() == openTabsIndex) {
            // Keep a drop target for moving pinned tabs into an empty open-tab list.
            list.addView(new View(this), new LinearLayout.LayoutParams(-1, ui.dp(2)));
        }
        if (privateMode) {
            TextView privateHelp = ui.text("Swipe right to end this session and clear private site data.", 14, MUTED);
            privateHelp.setPadding(ui.dp(7), ui.dp(10), ui.dp(7), ui.dp(10));
            list.addView(privateHelp);
        }
        return list.getChildAt(openTabsIndex);
    }

    private static final int SPACE_SWITCHER_HEIGHT = 24;
    private static final int SPACE_BUTTON_WIDTH = 20;
    private static final int ACTIVE_SPACE_BUTTON_WIDTH = 30;
    private static final int TABLET_SPACE_BUTTON_SIZE = 48;
    private static final String PRIVATE_SPACE_BUTTON = "private";

    private String previousSpaceButton;
    private View spaceSwitcher;

    private void addSpaceSwitcher(LinearLayout host, Space active, SpaceGestureFrame swipe) {
        boolean sidebar = host == workspaceSidebar;
        int buttonWidth = sidebar ? TABLET_SPACE_BUTTON_SIZE : SPACE_BUTTON_WIDTH;
        android.widget.HorizontalScrollView scroll = new android.widget.HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER);
        scroll.addView(row, new android.widget.FrameLayout.LayoutParams(-2, -1));
        String activeId = active == privateSpace ? PRIVATE_SPACE_BUTTON : active.id;
        String oldId = previousSpaceButton;
        previousSpaceButton = activeId;
        for (Space space : store.spaces) {
            boolean current = space == active;
            View icon = spaceImage(space, MUTED);
            SpaceButton button = new SpaceButton(icon, space.icon, space.name, current, accent(space), buttonWidth, () -> {
                if (space != active) switchSpace(space);
            });
            swipe.switcherButtons.put(space.id, button);
            row.addView(button, new LinearLayout.LayoutParams(ui.dp(buttonWidth), -1));
            button.setSelection(current ? 1f : 0f);
        }
        boolean privateActive = active == privateSpace;
        View privateIcon = ui.icon(R.drawable.ic_private, MUTED, null, null);
        SpaceButton privateButton = new SpaceButton(privateIcon, "", "Private", privateActive,
                accent(privateActive ? active : prefs.privateSpace("")), buttonWidth, () -> {
            if (privateSpace == null) enterPrivate();
        });
        swipe.switcherButtons.put(PRIVATE_SPACE_BUTTON, privateButton);
        row.addView(privateButton, new LinearLayout.LayoutParams(ui.dp(buttonWidth), -1));
        privateButton.setSelection(privateActive ? 1f : 0f);
        if (sidebar) {
            LinearLayout footer = ui.column();
            footer.setPadding(ui.dp(13), 0, ui.dp(13), ui.dp(6));
            addDivider(footer, 0);
            footer.addView(scroll, new LinearLayout.LayoutParams(-1, ui.dp(TABLET_SPACE_BUTTON_SIZE)));
            host.addView(footer);
        } else {
            host.addView(scroll, new LinearLayout.LayoutParams(-1, ui.dp(SPACE_SWITCHER_HEIGHT)));
        }
        spaceSwitcher = scroll;
        SpaceButton selected = swipe.switcherButtons.get(activeId);
        SpaceButton previous = swipe.switcherButtons.get(oldId);
        swipe.activeButton = selected;
        if (previous == null || previous == selected) {
            scroll.post(() -> scroll.scrollTo(spaceButtonCenter(scroll, selected), 0));
        } else {
            previous.setSelection(1f);
            selected.setSelection(0f);
            android.animation.ValueAnimator motion = android.animation.ValueAnimator.ofFloat(0f, 1f);
            motion.setDuration(160);
            motion.setInterpolator(new android.view.animation.DecelerateInterpolator());
            motion.addUpdateListener(animator -> {
                float progress = (float) animator.getAnimatedValue();
                previous.setSelection(1f - progress);
                selected.setSelection(progress);
                if (progress == 1f) {
                    scroll.post(() -> scroll.smoothScrollTo(spaceButtonCenter(scroll, selected), 0));
                }
            });
            swipe.switcherMotion = motion;
            swipe.previousButton = previous;
            scroll.post(() -> {
                if (scroll.isAttachedToWindow() && swipe.switcherMotion == motion) {
                    scroll.scrollTo(spaceButtonCenter(scroll, previous), 0);
                    motion.start();
                }
            });
        }
    }

    private int spaceButtonCenter(android.widget.HorizontalScrollView scroll, View button) {
        return button.getLeft() - (scroll.getWidth() - button.getWidth()) / 2;
    }

    private final class SpaceButton extends FrameLayout {
        private final View icon;
        private final int activeColor;
        private final int buttonWidth;
        private final int inactiveColor = ui.resolve(MUTED);
        private final android.graphics.ColorMatrix saturation;
        private float selection = -1f;

        SpaceButton(View icon, String iconValue, String name, boolean selected, int activeColor,
                    int buttonWidth, Runnable action) {
            super(BrowserActivity.this);
            this.icon = icon;
            this.activeColor = activeColor;
            this.buttonWidth = buttonWidth;
            saturation = iconValue.startsWith("data:image/") || SpaceIcons.isEmoji(iconValue)
                    ? new android.graphics.ColorMatrix() : null;
            if (icon instanceof ImageView image) image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            addView(icon, new FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.CENTER));
            setContentDescription(name);
            setSelected(selected);
            ui.action(this, Color.TRANSPARENT, 12, action);
        }

        void setSelection(float amount) {
            if (selection == amount) return;
            selection = amount;
            int width = ui.dp(buttonWidth)
                    + Math.round(ui.dp(ACTIVE_SPACE_BUTTON_WIDTH - SPACE_BUTTON_WIDTH) * amount);
            ViewGroup.LayoutParams params = getLayoutParams();
            if (params.width != width) {
                params.width = width;
                setLayoutParams(params);
            }
            float scale = .60f + .40f * amount;
            icon.setScaleX(scale);
            icon.setScaleY(scale);
            if (icon instanceof ImageView image) {
                if (saturation != null) {
                    saturation.setSaturation(amount);
                    image.setColorFilter(new android.graphics.ColorMatrixColorFilter(saturation));
                } else {
                    image.setColorFilter(ColorUtils.blendARGB(inactiveColor, activeColor, amount));
                }
            } else if (icon instanceof FrameLayout marker) {
                GradientDrawable dot = (GradientDrawable) marker.getChildAt(0).getBackground();
                dot.mutate();
                dot.setColor(ColorUtils.blendARGB(inactiveColor, activeColor, amount));
            }
        }
    }

    private LinearLayout.LayoutParams square(int size) {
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

    private View spaceImage(Space space, int tint) {
        return spaceImage(space.icon, space == privateSpace, tint);
    }

    private View spaceImage(String icon, boolean privateMode, int tint) {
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

    private View siteIcon(String url, String title, int size, String id) {
        return siteIcon(url, title, size, id, "");
    }

    private View siteIcon(String url, String title, int size, String id, String customIcon) {
        return siteIcon(url, title, size, id, customIcon, false);
    }

    private View siteIcon(String url, String title, int size, String id, String customIcon, boolean essential) {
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

    static final class EssentialGrid extends GridLayout {
        EssentialGrid(android.content.Context context, int columns) {
            super(context);
            setColumnCount(columns);
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            if (View.MeasureSpec.getMode(widthSpec) == View.MeasureSpec.EXACTLY) {
                int width = View.MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
                int columns = getColumnCount();
                int gap = getChildCount() > 1
                        ? ((GridLayout.LayoutParams) getChildAt(1).getLayoutParams()).getMarginStart() : 0;
                if (getChildCount() == 1) gap = ((GridLayout.LayoutParams) getChildAt(0).getLayoutParams()).bottomMargin;
                int available = Math.max(0, width - gap * (columns - 1));
                for (int i = 0; i < getChildCount(); i++) {
                    int column = i % columns;
                    getChildAt(i).getLayoutParams().width = available * (column + 1) / columns
                            - available * column / columns;
                }
            }
            super.onMeasure(widthSpec, heightSpec);
        }
    }

    private record EssentialIconHandoff(Space space, Map<Shortcut, View> icons) {}
    private EssentialIconHandoff essentialIconHandoff;

    private void addEssentials(LinearLayout list, Space space, ArrayList<Shortcut> tiles, SpaceTabs owner,
                               PageReturn pageReturn, Map<Shortcut, View> previewIcons) {
        EssentialIconHandoff handoff = essentialIconHandoff;
        Map<Shortcut, View> handoffIcons = handoff != null && handoff.space() == space ? handoff.icons() : null;
        int columns = prefs.columns();
        EssentialGrid grid = new EssentialGrid(this, columns);
        for (int i = 0; i < tiles.size(); i++) {
            Shortcut item = tiles.get(i);
            Tab attached = owner == null ? null : owner.essentialTab(item);
            boolean selected = attached != null && attached == owner.selected;
            ImageView preview = pinPreviewButton(space, item.url(), item.containerId(), () -> openShortcut(item, true));
            FrameLayout tile = new FrameLayout(this) {
                @Override protected void onMeasure(int widthSpec, int heightSpec) {
                    if (preview != null) {
                        int size = Math.min(ui.dp(36), Math.round(View.MeasureSpec.getSize(widthSpec) * .6f));
                        var params = preview.getLayoutParams();
                        params.width = params.height = size;
                        int inset = size / 6;
                        preview.setPadding(inset, inset, inset, inset);
                    }
                    super.onMeasure(widthSpec, heightSpec);
                }
            };
            View icon = handoffIcons == null ? null : handoffIcons.remove(item);
            if (icon == null) {
                icon = siteIcon(item.url(), item.title(), 29, item.id(), item.customIcon(), true);
            } else {
                ((ViewGroup) icon.getParent()).removeView(icon);
            }
            if (previewIcons != null) previewIcons.put(item, icon);
            tile.addView(icon, new FrameLayout.LayoutParams(ui.dp(29), ui.dp(29), Gravity.CENTER));
            tile.setContentDescription(item.title() + (selected ? ", current tab" : ""));
            tile.setTooltipText(item.title());
            ui.action(tile, selected ? SELECTED : TILE, 15,
                    () -> openFromSpace(tile, 15, () -> openShortcut(item, true)));
            draggable(tile, new TabDrag(space, item, attached, true,
                    () -> editShortcut(tiles, item, attached)));
            if (preview != null) {
                preview.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                tile.addView(preview, new FrameLayout.LayoutParams(ui.dp(36), ui.dp(36), Gravity.TOP | Gravity.END));
            }
            grid.addView(tile, essentialTileSize(i, columns));
            if (pageReturn != null && (item.equals(pageReturn.shortcut())
                    || (attached != null && attached == pageReturn.tab()))) {
                OneShotPreDrawListener.add(tile, () -> morphPageIntoSpaceItem(tile, 15, pageReturn));
            }
        }
        for (int index = 0; index < space.splitEssentials.size(); index++) {
            var saved = space.splitEssentials.get(index);
            String label = saved.first().title() + " + " + saved.second().title();
            TabSplit active = owner == null || space != currentSpace() ? null : splitFor(owner.selected);
            boolean selected = active != null && active.id().equals(saved.split().id());
            int icon = splitIcon(saved.split().stacked());
            View tile = ui.icon(icon, TEXT, label, null);
            tile.setTooltipText(label);
            ui.action(tile, selected ? SELECTED : TILE, 15, () -> openSplitEssential(saved));
            Runnable remove = () -> popup(icon, label)
                    .cancelButton("Cancel").confirm("Remove Essential", true, () -> {
                        space.splitEssentials.remove(saved);
                        saveAndRefresh();
                    }).show();
            ui.bindLongClick(tile, () -> {
                var drag = new SplitEssentialDrag(space, saved, tile);
                startSplitEssentialDrag(drag);
            });
            ViewCompat.addAccessibilityAction(tile, "Remove Essential", (view, arguments) -> {
                ui.haptics.play(view);
                remove.run();
                return true;
            });
            grid.addView(tile, essentialTileSize(tiles.size() + index, columns));
        }
        essentialInsertionTarget(grid, tiles.size(), columns);
        list.addView(grid);
    }

    private View essentialGap;

    private GridLayout.LayoutParams essentialTileSize(int index, int columns) {
        return essentialTileSize(index, columns, ui.dp(62), ui.dp(7));
    }

    static GridLayout.LayoutParams essentialTileSize(int index, int columns, int height, int spacing) {
        GridLayout.LayoutParams size = new GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED));
        size.width = 0;
        size.height = height;
        size.setMarginStart(index % columns == 0 ? 0 : spacing);
        size.bottomMargin = spacing;
        return size;
    }

    private record SplitEssentialDrag(Space space, WorkspaceStore.SplitEssential saved, View tile) {}

    private void startSplitEssentialDrag(SplitEssentialDrag drag) {
        if (tabDrag != null || splitEssentialDrag != null || drag.space() != currentSpace()) return;
        splitEssentialDrag = drag;
        installOpenTabsDropTarget(drag, drag.space(), true, () -> {
            finishSplitEssentialDrag();
            content.post(() -> {
                Space space = drag.space();
                if (currentSpace() != space || !space.splitEssentials.contains(drag.saved())) return;
                Tab first = restoreSplitEssential(drag.saved());
                TabSplit split = splitFor(first);
                space.splitEssentials.removeIf(saved -> saved == drag.saved()
                        || split != null && saved.split().id().equals(split.id()));
                select(first);
                snapshotTabs();
                saveAndRefresh();
            });
        }, this::finishSplitEssentialDrag);
        if (drag.tile().startDragAndDrop(ClipData.newPlainText("Split Essential", ""),
                new View.DragShadowBuilder(drag.tile()), drag, 0)) drag.tile().setAlpha(.25f);
        else finishSplitEssentialDrag();
    }

    private void finishSplitEssentialDrag() {
        if (splitEssentialDrag == null) return;
        splitEssentialDrag.tile().setAlpha(1f);
        splitEssentialDrag = null;
        clearEssentialGap();
        highlightOpenTabs(false);
        browserFrame.setOnDragListener(null);
    }

    private SplitEssentialDrag splitEssentialDrag;

    private boolean handleSplitEssentialDrop(EssentialGrid grid, DragEvent event, SplitEssentialDrag drag,
                                             int first, int columns) {
        if (event.getAction() == DragEvent.ACTION_DRAG_ENDED) {
            finishSplitEssentialDrag();
            return true;
        }
        if (drag.space() != currentSpace()) return false;
        var splits = drag.space().splitEssentials;
        int from = splits.indexOf(drag.saved());
        if (from < 0) return false;
        switch (event.getAction()) {
            case DragEvent.ACTION_DRAG_LOCATION -> {
                int index = Math.max(first, essentialInsertionIndex(grid, first + splits.size(), columns,
                        event.getX(), event.getY()));
                showEssentialGap(grid, index, columns);
            }
            case DragEvent.ACTION_DRAG_EXITED -> {
                if (essentialGap != null && essentialGap.getParent() == grid) clearEssentialGap();
            }
            case DragEvent.ACTION_DROP -> {
                int index = Math.max(0, essentialInsertionIndex(grid, first + splits.size(), columns,
                        event.getX(), event.getY()) - first);
                clearEssentialGap();
                splits.remove(from);
                splits.add(index > from ? index - 1 : index, drag.saved());
                store.save();
                content.post(() -> show(screen));
            }
        }
        return true;
    }

    private void essentialInsertionTarget(EssentialGrid grid, int count, int columns) {
        grid.setOnDragListener((view, event) -> {
            if (event.getLocalState() instanceof SplitEssentialDrag drag)
                return handleSplitEssentialDrop(grid, event, drag, count, columns);
            if (!(event.getLocalState() instanceof TabDrag drag) || drag != tabDrag
                    || drag.space() != currentSpace() || drag.essential()
                    || !dragShortcut(drag).containerId().equals(drag.space().containerId)) return false;
            trackTabDrag(view, event);
            switch (event.getAction()) {
                case DragEvent.ACTION_DRAG_ENTERED -> highlightOpenTabs(false);
                case DragEvent.ACTION_DRAG_LOCATION -> showEssentialGap(grid,
                        essentialInsertionIndex(grid, count, columns, event.getX(), event.getY()), columns);
                case DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> {
                    if (essentialGap != null && essentialGap.getParent() == grid) clearEssentialGap();
                }
                case DragEvent.ACTION_DROP -> {
                    int index = essentialInsertionIndex(grid, count, columns, event.getX(), event.getY());
                    finishTabDrag(() -> placeDragged(drag, true, null, index));
                }
            }
            return true;
        });
    }

    private int essentialInsertionIndex(EssentialGrid grid, int count, int columns, float x, float y) {
        float offset = grid.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? grid.getWidth() - x : x;
        return essentialInsertionIndex(count, columns, grid.getWidth(), ui.dp(62) + ui.dp(7), offset, y);
    }

    static int essentialInsertionIndex(int count, int columns, int width, int rowHeight, float x, float y) {
        int column = Math.max(0, Math.min(columns - 1,
                (int) (x * columns / Math.max(1, width))));
        int row = Math.max(0, (int) (y / Math.max(1, rowHeight)));
        return Math.min(count, row * columns + column);
    }

    private void showEssentialGap(EssentialGrid grid, int index, int columns) {
        if (essentialGap != null && essentialGap.getParent() == grid && grid.indexOfChild(essentialGap) == index) return;
        android.transition.TransitionManager.beginDelayedTransition(grid,
                new android.transition.ChangeBounds().setDuration(150));
        if (essentialGap == null) {
            essentialGap = new View(this);
            GradientDrawable outline = new GradientDrawable();
            outline.setColor(ui.resolve(SELECTED));
            outline.setCornerRadius(ui.dp(15));
            outline.setStroke(ui.dp(1), accent());
            essentialGap.setBackground(outline);
            essentialGap.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        } else if (essentialGap.getParent() instanceof ViewGroup parent) parent.removeView(essentialGap);
        grid.addView(essentialGap, index, essentialTileSize(index, columns));
        for (int i = 0; i < grid.getChildCount(); i++)
            grid.getChildAt(i).setLayoutParams(essentialTileSize(i, columns));
    }

    private void clearEssentialGap() {
        if (essentialGap == null) return;
        if (essentialGap.getParent() instanceof EssentialGrid grid) {
            android.transition.TransitionManager.beginDelayedTransition(grid,
                    new android.transition.ChangeBounds().setDuration(150));
            grid.removeView(essentialGap);
            for (int i = 0; i < grid.getChildCount(); i++)
                grid.getChildAt(i).setLayoutParams(essentialTileSize(i, grid.getColumnCount()));
        }
        essentialGap = null;
    }

    private PageReturn capturePageReturn(Shortcut shortcut, Tab tab) {
        if (workspaceSidebar.getVisibility() == View.VISIBLE) return null;
        int width = browser.getWidth();
        int height = browser.getHeight();
        if (width == 0 || height == 0 || splitFor(current()) != null || !ValueAnimator.areAnimatorsEnabled()) return null;
        Rect start = new Rect(0, 0, width, height);
        root.offsetDescendantRectToMyCoords(browser, start);
        float scale = Math.min(1f, 1600f / Math.max(width, height));
        Bitmap page = browser.captureViewport(Math.max(1, Math.round(width * scale)),
                Math.max(1, Math.round(height * scale)));
        return page == null ? null : new PageReturn(shortcut, tab, page, start);
    }

    private void morphPageIntoSpaceItem(View tile, int radius, PageReturn transition) {
        Rect end = new Rect(0, 0, tile.getWidth(), tile.getHeight());
        tile.requestRectangleOnScreen(new Rect(end), true);
        root.offsetDescendantRectToMyCoords(tile, end);

        ImageView page = new ImageView(this);
        page.setImageBitmap(transition.page());
        page.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable outline = new GradientDrawable();
        page.setBackground(outline);
        page.setClipToOutline(true);

        Rect start = transition.start();
        page.layout(start.left, start.top, start.right, start.bottom);
        root.getOverlay().add(page);
        tile.setAlpha(0f);

        var motion = new PathInterpolator(.20f, .75f, .25f, 1f);
        Keyframe lift = Keyframe.ofFloat(.45f, -ui.dp(34));
        lift.setInterpolator(new DecelerateInterpolator());
        Keyframe impact = Keyframe.ofFloat(.76f, ui.dp(6));
        impact.setInterpolator(new AccelerateInterpolator());
        Keyframe rebound = Keyframe.ofFloat(.88f, -ui.dp(3));
        rebound.setInterpolator(new DecelerateInterpolator());
        Keyframe settled = Keyframe.ofFloat(1f, 0f);
        settled.setInterpolator(new AccelerateInterpolator());
        ValueAnimator morph = ValueAnimator.ofPropertyValuesHolder(PropertyValuesHolder.ofKeyframe(
                "drop", Keyframe.ofFloat(0f, 0f), lift, impact, rebound, settled));
        pageMorph = morph;
        morph.setDuration(340);
        morph.setInterpolator(new LinearInterpolator());
        morph.addUpdateListener(animation -> {
            if (!tile.isAttachedToWindow()) {
                animation.cancel();
                return;
            }
            float time = animation.getAnimatedFraction();
            float progress = motion.getInterpolation(time);
            float drop = (float) animation.getAnimatedValue();
            page.layout(
                    Math.round(start.left + (end.left - start.left) * progress),
                    Math.round(start.top + (end.top - start.top) * progress + drop),
                    Math.round(start.right + (end.right - start.right) * progress),
                    Math.round(start.bottom + (end.bottom - start.bottom) * progress + drop));
            outline.setCornerRadius(ui.dp(radius) * progress);
            float reveal = Math.max(0f, Math.min(1f, (time - .69f) / .19f));
            page.setAlpha(1f - reveal);
            tile.setAlpha(reveal);
            tile.setTranslationY(drop);
        });
        morph.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                root.getOverlay().remove(page);
                tile.setAlpha(1f);
                tile.setTranslationY(0f);
                pageMorph = null;
            }
        });
        morph.start();
    }

    private void editShortcut(ArrayList<Shortcut> list, Shortcut item) {
        editShortcut(list, item, null);
    }

    private void editShortcut(ArrayList<Shortcut> list, Shortcut item, Tab attached) {
        editShortcut(list, item, attached, null);
    }

    private void editShortcut(ArrayList<Shortcut> list, Shortcut item, Tab attached, Space space) {
        boolean canMove = space != null && !space.folders.folders.isEmpty();
        boolean essential = list == store.essentials.get(item.containerId());
        String extra = attached != null ? "Close tab" : "Move to folder";
        ArrayList<String> actions = new ArrayList<>(List.of("Rename", "Move to front", "Remove"));
        ArrayList<Integer> icons = new ArrayList<>(essential
                ? List.of(R.drawable.ic_layout_filled, R.drawable.ic_layout_filled, R.drawable.ic_layout_filled)
                : List.of(R.drawable.ic_type, R.drawable.ic_pin, R.drawable.ic_trash));
        if (essential) {
            actions.add("Edit Essential URL");
            icons.add(R.drawable.ic_layout_filled);
            if (attached != null && isWebUrl(attached.url)) {
                actions.add("Save current URL to Essential");
                icons.add(R.drawable.ic_layout_filled);
            }
        }
        if (attached != null || canMove) {
            actions.add(extra);
            icons.add(attached != null ? R.drawable.ic_close : R.drawable.zen_picker_folder);
        }
        if (space != null) {
            actions.add("Tab actions");
            icons.add(R.drawable.ic_menu);
        }
        popup(essential ? R.drawable.ic_layout_filled : R.drawable.ic_bookmark, item.title())
                .icons(icons.stream().mapToInt(Integer::intValue).toArray())
                .setItems(actions.toArray(new String[0]), (dialog, index) -> {
                    String action = actions.get(index);
                    if (action.equals("Edit Essential URL")) {
                        editEssentialUrl(list, item, item.url());
                    } else if (action.equals("Save current URL to Essential")) {
                        updateEssentialUrl(list, item, attached.url);
                    } else if (action.equals("Tab actions")) {
                        if (!store.spaces.contains(space) || !list.contains(item)) {
                            toast("The saved tab is no longer available");
                            return;
                        }
                        if (currentSpace() != space) switchSpace(space);
                        openShortcut(item);
                        showTabSheet(current(), true);
                    } else if (index == 0) askName("Rename", item.title(), name -> {
                        if (!list.contains(item)) return;
                        list.set(list.indexOf(item), new Shortcut(item.id(), name, item.url(), item.containerId(),
                                item.customIcon()));
                        if (list == store.bookmarks) sync.editMobile(item, name, false, this::libraryChanged);
                        saveAndRefresh();
                    });
                    else if (index == 1) {
                        if (!list.remove(item)) return;
                        list.add(0, item);
                        if (space != null) space.folders.moveToFront(item.id());
                        if (list == store.bookmarks) sync.editMobile(item, null, true, this::libraryChanged);
                        saveAndRefresh();
                    } else if (index == 2) {
                        String uid = sync.getDesktopUid();
                        boolean shared = uid != null && DesktopSpaces.linked(store, item.id(), uid);
                        removeShortcut(list, item, list == store.bookmarks && sync.getBookmarksEnabled()
                                ? "Remove bookmark from synced devices?"
                                : shared ? "Remove shortcut from synced devices?" : "Remove shortcut");
                    } else if (attached != null) closeTab(attached);
                    else if (space != null && list.contains(item)) chooseTabFolder(space, item.id());
                }).show();
    }

    private void editEssentialUrl(ArrayList<Shortcut> essentials, Shortcut tile, String initial) {
        popup(R.drawable.ic_layout_filled, "Edit Essential URL")
                .input(initial, true, "Save", url -> {
                    if (!isWebUrl(url)) {
                        toast("Enter a valid HTTP or HTTPS URL");
                        editEssentialUrl(essentials, tile, url);
                    } else updateEssentialUrl(essentials, tile, url);
                }).show();
    }

    private void updateEssentialUrl(ArrayList<Shortcut> essentials, Shortcut tile, String url) {
        int index = essentials.indexOf(tile);
        if (index < 0 || !isWebUrl(url)) return;
        if (tile.url().equals(url)) {
            toast("This URL is already saved to the Essential");
            return;
        }
        if (essentials.stream().anyMatch(other -> other.matches(url, tile.containerId()))) {
            toast("An Essential already uses this URL");
            return;
        }
        essentials.set(index, new Shortcut(tile.id(), tile.title(), url, tile.containerId(), tile.customIcon()));
        saveAndRefresh();
        toast("Essential URL updated");
    }

    private void openFromSpace(View origin, int radius, Runnable open) {
        if (sidebarPresentation == WorkspaceSidebar.Presentation.FLOATING) {
            dismissFloatingSidebar();
            updateWorkspaceSidebar();
            open.run();
            return;
        }
        if (pageMorph != null) pageMorph.cancel();
        if (searchBarMorph != null) searchBarMorph.cancel();
        if (screen != Screen.SPACE || workspaceSidebar.getVisibility() == View.VISIBLE
                || !ValueAnimator.areAnimatorsEnabled() || root.getWidth() == 0
                || root.getHeight() == 0) {
            open.run();
            return;
        }
        Rect start = new Rect();
        if (!origin.getLocalVisibleRect(start)) {
            open.run();
            return;
        }
        root.offsetDescendantRectToMyCoords(origin, start);
        Rect bounds = new Rect(0, 0, root.getWidth(), root.getHeight());
        float scale = Math.min(1f, 1600f / Math.max(bounds.width(), bounds.height()));
        Bitmap space = Bitmap.createBitmap(Math.max(1, Math.round(bounds.width() * scale)),
                Math.max(1, Math.round(bounds.height() * scale)), Bitmap.Config.ARGB_8888);
        Canvas capture = new Canvas(space);
        capture.scale((float) space.getWidth() / bounds.width(), (float) space.getHeight() / bounds.height());
        int visibility = toolbar.getVisibility();
        toolbar.setVisibility(View.INVISIBLE);
        try {
            root.draw(capture);
        } finally {
            toolbar.setVisibility(visibility);
        }
        OneShotPreDrawListener.add(root, () -> {
            if (screen == Screen.PAGE) expandPageFromSpace(space, bounds, start, ui.dp(radius));
        });
        open.run();
    }

    private void expandPageFromSpace(Bitmap space, Rect bounds, Rect start, float radius) {
        if (splitFor(current()) != null) {
            space.recycle();
            return;
        }
        Rect viewport = new Rect(0, 0, browser.getWidth(), browser.getHeight());
        if (viewport.isEmpty()) return;
        root.offsetDescendantRectToMyCoords(browser, viewport);

        RectF frame = new RectF(start);
        Path opening = new Path();
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        var cover = new View(this) {
            private int sourceAlpha = 255;

            void update(float progress) {
                sourceAlpha = Math.round(255 * Math.max(0f, 1f - progress / .30f));
                setAlpha(1f - Math.max(0f, (progress - .85f) / .15f));
                invalidate();
            }

            @Override protected void onDraw(Canvas canvas) {
                int save = canvas.save();
                canvas.clipOutPath(opening);
                paint.setAlpha(255);
                canvas.drawBitmap(space, null, bounds, paint);
                canvas.restoreToCount(save);
                if (sourceAlpha > 0) {
                    canvas.clipPath(opening);
                    paint.setAlpha(sourceAlpha);
                    canvas.drawBitmap(space, null, bounds, paint);
                }
            }
        };
        cover.layout(bounds.left, bounds.top, bounds.right, bounds.bottom);
        root.getOverlay().add(cover);

        ValueAnimator morph = ValueAnimator.ofFloat(0f, 1f);
        pageMorph = morph;
        morph.setDuration(240);
        morph.setInterpolator(new PathInterpolator(.2f, .72f, .24f, 1f));
        morph.addUpdateListener(animation -> {
            float progress = animation.getAnimatedFraction();
            frame.set(
                    start.left + (viewport.left - start.left) * progress,
                    start.top + (viewport.top - start.top) * progress,
                    start.right + (viewport.right - start.right) * progress,
                    start.bottom + (viewport.bottom - start.bottom) * progress);
            float scale = Math.max(frame.width() / viewport.width(), frame.height() / viewport.height());
            browser.setScaleX(scale);
            browser.setScaleY(scale);
            browser.setTranslationX(frame.centerX() - viewport.exactCenterX());
            browser.setTranslationY(frame.centerY() - viewport.exactCenterY());
            float corner = radius * (1f - progress);
            opening.rewind();
            opening.addRoundRect(frame, corner, corner, Path.Direction.CW);
            cover.update(progress);
        });
        morph.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                root.getOverlay().remove(cover);
                browser.setScaleX(1f);
                browser.setScaleY(1f);
                browser.setTranslationX(0f);
                browser.setTranslationY(0f);
                pageMorph = null;
            }
        });
        morph.start();
    }

    private record TabDrag(Space space, Shortcut item, Tab tab, boolean essential, Runnable more) {}
    private TabDrag tabDrag;
    private LinearLayout dragActions;
    private FrameLayout dragActionSlot;
    private View dragSource;
    private Bitmap dragImage;
    private float dragX;
    private float dragY;
    private boolean dragPositionKnown;
    private View openTabsStart;
    private boolean overOpenTabs;

    private void draggable(View view, TabDrag drag) {
        draggable(view, view, drag);
    }

    private void draggable(View view, View card, TabDrag drag) {
        ui.bindLongClick(view, () -> startTabDrag(card, drag));
        ViewCompat.addAccessibilityAction(view, "Tab actions", (pressed, arguments) -> {
            ui.haptics.play(pressed);
            drag.more().run();
            return true;
        });
    }

    private void startTabDrag(View source, TabDrag drag) {
        if (tabDrag != null || drag.space() != currentSpace()) return;
        tabDrag = drag;
        dragSource = source;
        if (source.getWidth() > 0 && source.getHeight() > 0) {
            dragImage = Bitmap.createBitmap(source.getWidth(), source.getHeight(), Bitmap.Config.ARGB_8888);
            source.draw(new Canvas(dragImage));
        }
        dragPositionKnown = false;
        dragActions = ui.row();
        dragActions.setPadding(ui.dp(15), ui.dp(4), ui.dp(15), ui.dp(6));
        if (drag.item() == null || drag.essential())
            dragAction(R.drawable.ic_pin, "Pin", item -> placeDragged(item, false, TabFolders.ROOT));
        dragAction(R.drawable.ic_bookmark, "Bookmark", item -> {
            Shortcut page = dragShortcut(item);
            if (store.bookmarks.stream().noneMatch(saved -> saved.matches(page.url(), page.containerId()))) {
                store.bookmarks.add(0, new Shortcut(page.title(), page.url(), page.containerId()));
                saveAndRefresh();
            }
            toast("Bookmark saved");
        });
        dragAction(R.drawable.ic_menu, "More", item -> {
            if (item.item() == null) showTabSheet(item.tab(), false, true);
            else item.more().run();
        });

        // Match the search bar edge and safe-area padding on phones.
        dragActionSlot = new FrameLayout(this);
        boolean fromSidebar = workspaceSidebar.isShown();
        boolean atTop = !fromSidebar && prefs.choice("toolbar") == 1;
        int extraHeight = atTop ? 0 : ui.dp(10);
        int slotWidth = fromSidebar ? workspaceSidebar.getWidth() : -1;
        int edge = atTop ? Gravity.TOP : Gravity.BOTTOM;
        var slot = new FrameLayout.LayoutParams(slotWidth, toolbar.getHeight() + extraHeight, edge | Gravity.START);
        slot.topMargin = atTop ? root.getPaddingTop() : 0;
        slot.bottomMargin = atTop ? 0 : root.getPaddingBottom();
        slot.leftMargin = root.getPaddingLeft();
        slot.rightMargin = root.getPaddingRight();
        if (fromSidebar && sidebarPresentation == WorkspaceSidebar.Presentation.FLOATING) {
            slot.bottomMargin += ui.dp(FLOATING_SIDEBAR_INSET);
            if (root.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL) slot.rightMargin += ui.dp(FLOATING_SIDEBAR_INSET);
            else slot.leftMargin += ui.dp(FLOATING_SIDEBAR_INSET);
        }
        dragActionSlot.addView(dragActions, new FrameLayout.LayoutParams(-1, -1));
        browserFrame.addView(dragActionSlot, slot);
        dragActions.setTranslationY(atTop ? -slot.height : slot.height);
        dragActions.animate().translationY(0).setDuration(180).start();
        if (fromSidebar) {
            spaceSwitcher.setVisibility(View.INVISIBLE);
        } else if (extraHeight > 0) {
            spaceSwitcher.animate().translationY(-extraHeight).setDuration(180).start();
        }
        toolbar.animate().alpha(0).setDuration(150).start();
        installOpenTabsDropTarget(drag, drag.space(), drag.item() != null, () -> finishTabDrag(() -> {
            if (makeOpenTab(drag) != null) {
                snapshotTabs();
                saveAndRefresh();
            }
        }), () -> finishTabDrag(null));
        if (source.startDragAndDrop(ClipData.newPlainText("Tab", ""), new View.DragShadowBuilder(source), drag, 0)) {
            source.setAlpha(0f);
        } else finishTabDrag(drag.more());
    }

    private void installOpenTabsDropTarget(Object drag, Space space, boolean canMove,
                                           Runnable drop, Runnable end) {
        browserFrame.setOnDragListener((view, event) -> {
            if (event.getLocalState() != drag) return false;
            if (drag instanceof TabDrag) trackTabDrag(view, event);
            switch (event.getAction()) {
                case DragEvent.ACTION_DRAG_LOCATION -> highlightOpenTabs(canMove && space == currentSpace()
                        && isOverOpenTabs(event.getX(), event.getY()));
                case DragEvent.ACTION_DRAG_EXITED -> highlightOpenTabs(false);
                case DragEvent.ACTION_DROP -> {
                    if (canMove && space == currentSpace() && isOverOpenTabs(event.getX(), event.getY())) drop.run();
                }
                case DragEvent.ACTION_DRAG_ENDED -> end.run();
            }
            return true;
        });
    }

    private boolean isOverOpenTabs(float x, float y) {
        if (openTabsStart == null) return false;
        int[] location = new int[2];
        openTabsStart.getLocationInWindow(location);
        int start = location[1] - ui.dp(8);
        int left = location[0], right = left + openTabsStart.getWidth();
        browserFrame.getLocationInWindow(location);
        if (screen == Screen.PAGE && (x + location[0] < left || x + location[0] > right)) return false;
        return y + location[1] >= start;
    }

    private void highlightOpenTabs(boolean active) {
        if (overOpenTabs == active) return;
        overOpenTabs = active;
        openTabsStart.setForeground(active ? ui.surface(0x447f6fbb, 15) : null);
    }

    private void dragAction(int icon, String label, Consumer<TabDrag> action) {
        LinearLayout tile = SereneSheet.actionTile(dragActions, ui, accent(), icon, label, label);
        tile.setMinimumHeight(0);
        tile.setPadding(ui.dp(2), 0, ui.dp(2), 0);
        dropTarget(tile, action);
    }

    private void dropTarget(View target, Consumer<TabDrag> action) {
        dropTarget(target, action, null);
    }

    private void dropTarget(View target, Consumer<TabDrag> action, Runnable expand) {
        Runnable hover = expand == null ? null : () -> {
            if (tabDrag != null) expand.run();
        };
        target.setOnDragListener((view, event) -> {
            if (!(event.getLocalState() instanceof TabDrag drag) || drag != tabDrag
                    || drag.space() != currentSpace()) return false;
            trackTabDrag(view, event);
            switch (event.getAction()) {
                case DragEvent.ACTION_DRAG_ENTERED -> {
                    highlightOpenTabs(false);
                    view.setForeground(ui.surface(0x447f6fbb, 12));
                    if (hover != null) view.postDelayed(hover, 650);
                }
                case DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> {
                    view.setForeground(null);
                    if (hover != null) view.removeCallbacks(hover);
                }
                case DragEvent.ACTION_DROP -> {
                    view.setForeground(null);
                    if (hover != null) view.removeCallbacks(hover);
                    finishTabDrag(() -> action.accept(drag));
                }
            }
            return true;
        });
    }

    private void finishTabDrag(Runnable action) {
        if (tabDrag == null) return;
        tabDrag = null;
        clearEssentialGap();
        highlightOpenTabs(false);
        View source = dragSource;
        dragSource = null;
        if (dragImage != null && dragPositionKnown && ValueAnimator.areAnimatorsEnabled()) {
            ImageView image = new ImageView(this);
            image.setImageBitmap(dragImage);
            int width = dragImage.getWidth();
            int height = dragImage.getHeight();
            image.layout(Math.round(dragX - width / 2f), Math.round(dragY - height / 2f),
                    Math.round(dragX - width / 2f) + width, Math.round(dragY - height / 2f) + height);
            browserFrame.getOverlay().add(image);
            if (action == null && source.isAttachedToWindow()) {
                int[] location = new int[2];
                source.getLocationInWindow(location);
                float x = location[0] + source.getWidth() / 2f;
                float y = location[1] + source.getHeight() / 2f;
                browserFrame.getLocationInWindow(location);
                image.animate().translationX(x - location[0] - dragX)
                        .translationY(y - location[1] - dragY).setDuration(220)
                        .setInterpolator(new DecelerateInterpolator())
                        .withEndAction(() -> {
                            source.setAlpha(1f);
                            browserFrame.getOverlay().remove(image);
                        }).start();
            } else {
                source.animate().alpha(1f).setDuration(180).start();
                image.animate().scaleX(.9f).scaleY(.9f).alpha(0f).setDuration(200)
                        .withEndAction(() -> browserFrame.getOverlay().remove(image)).start();
            }
        } else source.setAlpha(1f);
        dragImage = null;
        LinearLayout actions = dragActions;
        FrameLayout slot = dragActionSlot;
        dragActions = null;
        dragActionSlot = null;
        browserFrame.setOnDragListener(null);
        var slotLayout = (FrameLayout.LayoutParams) slot.getLayoutParams();
        int edge = slotLayout.gravity & Gravity.VERTICAL_GRAVITY_MASK;
        actions.animate().translationY(edge == Gravity.TOP ? -slot.getHeight() : slot.getHeight()).setDuration(140)
                .withEndAction(() -> browserFrame.removeView(slot)).start();
        if (spaceSwitcher.getVisibility() == View.INVISIBLE) {
            spaceSwitcher.setVisibility(View.VISIBLE);
        } else {
            spaceSwitcher.animate().translationY(0).setDuration(140).start();
        }
        toolbar.animate().alpha(1).setDuration(150).start();
        if (action != null) content.post(action);
    }

    private void trackTabDrag(View view, DragEvent event) {
        if (event.getAction() != DragEvent.ACTION_DRAG_LOCATION && event.getAction() != DragEvent.ACTION_DROP) return;
        int[] location = new int[2];
        view.getLocationInWindow(location);
        dragX = location[0] + event.getX();
        dragY = location[1] + event.getY();
        browserFrame.getLocationInWindow(location);
        dragX -= location[0];
        dragY -= location[1];
        dragPositionKnown = true;
    }

    private Shortcut dragShortcut(TabDrag drag) {
        if (drag.item() != null) return drag.item();
        Tab tab = drag.tab();
        return new Shortcut(tab.id, tabTitle(tab), tab.url, tab.containerId);
    }

    private Tab existingDragTab(TabDrag drag) {
        if (drag.tab() != null) return drag.tab();
        if (drag.essential()) return tabs().essentialTab(drag.item());
        return tabs().matchingPage(drag.item(), store.essentialsFor(drag.item().containerId()));
    }

    private void placeDragged(TabDrag drag, boolean essential, String folder) {
        placeDragged(drag, essential, folder, Integer.MAX_VALUE);
    }

    private void placeDragged(TabDrag drag, boolean essential, String folder, int index) {
        if (drag.space() != currentSpace()) return;
        Shortcut item = dragShortcut(drag);
        Space space = drag.space();
        if (essential && !space.containerId.equals(item.containerId())) return;
        if (!essential && !folder.isEmpty() && !space.folders.folders.containsKey(folder)) return;
        if (!essential && !folder.isEmpty() && space.folders.folders.get(folder).live() != null) {
            toast("Live Folder contents are managed by their source");
            return;
        }
        if (drag.essential() && essential) return;
        Tab tab = existingDragTab(drag);
        ArrayList<Shortcut> target = essential ? store.essentialsFor(item.containerId()) : space.pins;
        Shortcut existing = target.stream().filter(saved -> saved.matches(item.url(), item.containerId()))
                .findFirst().orElse(null);
        removeDraggedShortcut(drag);
        // An Essential and a Space pin have different roles in desktop sync.
        boolean newShortcut = drag.item() == null || drag.essential() != essential;
        Shortcut placed = existing != null ? existing : newShortcut
                ? new Shortcut(UUID.randomUUID().toString(), item.title(), item.url(), item.containerId(), item.customIcon())
                : item;
        if (!target.contains(placed)) target.add(Math.min(index, target.size()), placed);
        if (!essential) space.folders.move(placed.id(), folder);
        if (tab != null && tabs().essentialTab(placed) == null) assignTabId(tab, placed.id());
        snapshotTabs();
        saveAndRefresh();
    }

    private Tab makeOpenTab(TabDrag drag) {
        if (drag.space() != currentSpace() || drag.item() == null) return null;
        Tab tab = existingDragTab(drag);
        if (tab == null) {
            Shortcut item = drag.item();
            tab = createTab(drag.space(), item.url(), item.containerId());
            tabs().tabs.add(tab);
        }
        removeDraggedShortcut(drag);
        String oldId = tab.id;
        assignTabId(tab, UUID.randomUUID().toString());
        String state = drag.space().tabStates.remove(oldId);
        if (state != null) drag.space().tabStates.put(tab.id, state);
        if (drag.space().unloadedTabs.remove(oldId)) drag.space().unloadedTabs.add(tab.id);
        return tab;
    }

    private void removeDraggedShortcut(TabDrag drag) {
        Shortcut item = drag.item();
        if (item == null) return;
        if (drag.essential()) store.essentialsFor(item.containerId()).remove(item);
        else {
            drag.space().pins.remove(item);
            drag.space().folders.remove(item.id());
        }
    }

    private record PinnedEntry(String id, int depth) {}

    private void addPinnedTabs(LinearLayout list, Space space) {
        Map<String, Shortcut> pins = new HashMap<>();
        for (Shortcut pin : space.pins) pins.put(pin.id(), pin);
        var children = space.folders.children(space.pins);
        addPinnedChildren(list, space, pins, children, TabFolders.ROOT, 0);
    }

    private void addPinnedChildren(LinearLayout list, Space space, Map<String, Shortcut> pins,
                                   Map<String, List<String>> children, String parent, int depth) {
        var pending = new ArrayDeque<PinnedEntry>();
        pushPinnedEntries(pending, children.getOrDefault(parent, List.of()), depth);
        while (!pending.isEmpty()) {
            PinnedEntry entry = pending.pop();
            TabFolders.Folder folder = space.folders.folders.get(entry.id());
            if (folder == null) addPin(list, space, pins.get(entry.id()), entry.depth());
            else {
                boolean expanded = space.folders.expanded.contains(folder.id());
                addTabFolder(list, space, folder, expanded, entry.depth());
                if (expanded) pushPinnedEntries(pending, children.getOrDefault(folder.id(), List.of()),
                        entry.depth() + 1);
            }
        }
    }

    private void pushPinnedEntries(ArrayDeque<PinnedEntry> pending, List<String> children, int depth) {
        for (int i = children.size() - 1; i >= 0; i--) pending.push(new PinnedEntry(children.get(i), depth));
    }

    private void toggleWorkspaceFolder(LinearLayout list, Space space, TabFolders.Folder folder) {
        if (!space.folders.expanded.remove(folder.id())) space.folders.expanded.add(folder.id());
        store.save();
        int scrollY = ((View) list.getParent()).getScrollY();
        show(screen);
        if (chromePage.findViewWithTag(space.id) instanceof ScrollView scroll) {
            scroll.post(() -> scroll.scrollTo(0, scrollY));
        }
    }

    private void addTabFolder(LinearLayout list, Space space, TabFolders.Folder folder, boolean expanded, int depth) {
        if (folder.live() != null) {
            addLiveFolder(list, space, folder, expanded, depth);
            return;
        }
        View icon = folder.icon().isEmpty() ? ui.icon(R.drawable.zen_picker_folder, accent(), null, null)
                : spaceImage(folder.icon(), false, accent());
        View caret = ui.icon(expanded ? R.drawable.ic_down : R.drawable.ic_next, MUTED, null, null);
        LinearLayout row = settingRow(icon, folder.name(), null,
                () -> toggleWorkspaceFolder(list, space, folder), caret);
        ViewCompat.setStateDescription(row, expanded ? "Expanded" : "Collapsed");
        ui.bindLongClick(row, () -> editTabFolder(space, folder));
        dropTarget(row, drag -> placeDragged(drag, false, folder.id()), () -> {
            if (!space.folders.expanded.add(folder.id())) return;
            Map<String, Shortcut> pins = new HashMap<>();
            for (Shortcut pin : space.pins) pins.put(pin.id(), pin);
            LinearLayout children = ui.column();
            addPinnedChildren(children, space, pins, space.folders.children(space.pins), folder.id(), depth + 1);
            list.addView(children, list.indexOfChild(row) + 1);
            if (caret instanceof ImageView image) image.setImageResource(R.drawable.ic_down);
            ViewCompat.setStateDescription(row, "Expanded");
            store.save();
        });
        addPinnedRow(list, row, depth);
    }

    private void createTabFolder(Space space, String parent) {
        popup(R.drawable.zen_picker_folder, "New folder")
                .icons(R.drawable.zen_picker_folder, R.drawable.zen_picker_logo_rss,
                        R.drawable.zen_picker_logo_github, R.drawable.zen_picker_logo_github)
                .setItems(new String[]{"Tab folder", "RSS Live Folder", "GitHub issues", "GitHub pull requests"},
                        (dialog, index) -> {
                            if (index == 1) promptLiveFeed(space, parent);
                            else nameTabFolder(space, parent, index == 0 ? null : LiveFolders.githubConfig(index == 3),
                                    index == 0 ? "" : index == 2 ? "GitHub issues" : "GitHub pull requests");
                        }).show();
    }

    private void nameTabFolder(Space space, String parent, org.json.JSONObject config, String initial) {
        askName(config == null ? "New tab folder" : "New Live Folder", initial, name -> {
            if (!store.spaces.contains(space) || (!parent.isEmpty() && !space.folders.folders.containsKey(parent))) return;
            if (!parent.isEmpty() && space.folders.folders.get(parent).live() != null) {
                toast("Live Folders cannot contain manually added folders");
                return;
            }
            space.folders.add(name, parent, space.pins, config);
            if (!parent.isEmpty()) space.folders.expanded.add(parent);
            saveAndRefresh();
        });
    }

    private void promptLiveFeed(Space space, String parent) {
        popup(R.drawable.zen_picker_logo_rss, "RSS feed address")
                .input("", true, "Next", address -> {
                    try {
                        var config = LiveFolders.rssConfig(address);
                        nameTabFolder(space, parent, config, LiveFolders.webAddress(address).getHost());
                    } catch (java.io.IOException invalid) {
                        toast(invalid.getMessage());
                    }
                }).show();
    }

    private void editTabFolder(Space space, TabFolders.Folder folder) {
        if (folder.live() != null) {
            editLiveFolder(space, folder);
            return;
        }
        popup(R.drawable.zen_picker_folder, folder.name())
                .icons(R.drawable.ic_type, R.drawable.ic_plus, R.drawable.zen_picker_folder,
                        R.drawable.ic_pin, R.drawable.ic_trash)
                .setItems(new String[]{"Rename", "New subfolder", "Move to folder", "Move to front", "Remove folder"},
                        (dialog, index) -> {
                            if (!space.folders.folders.containsKey(folder.id())) return;
                            switch (index) {
                                case 0 -> askName("Rename folder", folder.name(), name -> {
                                    var current = space.folders.folders.get(folder.id());
                                    if (current == null) return;
                                    space.folders.folders.put(folder.id(),
                                            new TabFolders.Folder(folder.id(), name, current.icon(), current.live()));
                                    saveAndRefresh();
                                });
                                case 1 -> createTabFolder(space, folder.id());
                                case 2 -> chooseTabFolder(space, folder.id());
                                case 3 -> {
                                    space.folders.moveToFront(folder.id());
                                    saveAndRefresh();
                                }
                                case 4 -> popup(R.drawable.ic_trash, "Remove folder?")
                                        .setMessage("Its pinned tabs and subfolders will move up one level.")
                                        .cancelButton("Cancel").confirm("Remove folder", true, () -> {
                                            space.folders.remove(folder.id());
                                            saveAndRefresh();
                                        }).show();
                            }
                        }).show();
    }

    private void chooseTabFolder(Space space, String id) {
        ArrayList<String> destinations = new ArrayList<>();
        ArrayList<String> labels = new ArrayList<>();
        destinations.add(TabFolders.ROOT);
        labels.add("Top level in " + space.name);
        for (TabFolders.Folder folder : space.folders.folders.values()) {
            if (folder.live() == null && !space.folders.contains(id, folder.id())) {
                destinations.add(folder.id());
                var path = new ArrayDeque<String>();
                for (String parent = folder.id(); !parent.isEmpty(); parent = space.folders.parent(parent)) {
                    path.addFirst(space.folders.folders.get(parent).name());
                }
                labels.add(String.join(" / ", path));
            }
        }
        popup(R.drawable.zen_picker_folder, "Move to folder")
                .setSingleChoiceItems(labels.toArray(new String[0]), destinations.indexOf(space.folders.parent(id)),
                        (dialog, index) -> {
                            String parent = destinations.get(index);
                            if (parent.equals(space.folders.parent(id)) || space.folders.contains(id, parent)
                                    || (!parent.isEmpty() && !space.folders.folders.containsKey(parent))) return;
                            if (!parent.isEmpty() && space.folders.folders.get(parent).live() != null) {
                                toast("Live Folder contents are managed by their source");
                                return;
                            }
                            if (!space.folders.folders.containsKey(id)
                                    && space.pins.stream().noneMatch(pin -> pin.id().equals(id))) return;
                            space.folders.move(id, parent);
                            saveAndRefresh();
                        }).show();
    }

    private void addLiveFolder(LinearLayout list, Space space, TabFolders.Folder folder, boolean expanded, int depth) {
        boolean rss = "rss".equals(folder.live().optString("type"));
        View mark = folder.icon().isEmpty()
                ? ui.icon(rss ? R.drawable.zen_picker_logo_rss : R.drawable.zen_picker_logo_github, accent(), null, null)
                : spaceImage(folder.icon(), false, accent());
        View caret = ui.icon(expanded ? R.drawable.ic_down : R.drawable.ic_next, MUTED, null, null);
        LinearLayout row = settingRow(mark, folder.name(), "Live Folder",
                () -> toggleWorkspaceFolder(list, space, folder), caret);
        row.setMinimumHeight(ui.dp(67));
        ViewCompat.setStateDescription(row, expanded ? "Expanded Live Folder" : "Collapsed Live Folder");
        ui.bindLongClick(row, () -> editLiveFolder(space, folder));
        LinearLayout.LayoutParams rowSize = new LinearLayout.LayoutParams(-1, -2);
        rowSize.setMarginStart(ui.dp(14 * Math.min(depth, 5)));
        list.addView(row, rowSize);
        LinearLayout entries = ui.column();
        list.addView(entries);
        TextView status = (TextView) ((LinearLayout) row.getChildAt(1)).getChildAt(1);
        status.setMaxLines(3);
        status.setEllipsize(TextUtils.TruncateAt.END);
        Runnable update = () -> {
            LiveFolderLoader.State state = liveFolders.state(space, folder);
            String description;
            if (state.loading) description = "Refreshing...";
            else if (state.error != null) description = state.error;
            else if (state.successful != 0) description = state.visible().size() + " items · Updated "
                    + android.text.format.DateUtils.getRelativeTimeSpanString(state.successful,
                    System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS);
            else description = "Live Folder · Not refreshed yet";
            status.setText(description);
            row.setContentDescription(folder.name() + ", " + description);
            entries.removeAllViews();
            if (!expanded) return;
            for (var item : state.visible()) {
                LinearLayout entry = settingRow(siteIcon(item.url(), item.title(), 22, null), item.title(),
                        item.subtitle().isEmpty() ? null : item.subtitle(),
                        () -> openLiveFolderItem(space, folder, item, false), null);
                ui.bindLongClick(entry, () -> popup(R.drawable.zen_picker_folder, item.title())
                        .setItems(new String[]{"Open", "Keep as regular tab", "Dismiss"}, (dialog, index) -> {
                            if (index < 2) openLiveFolderItem(space, folder, item, index == 1);
                            else {
                                Tab tab = tabsFor(space).tabs.stream()
                                        .filter(open -> open.id.equals(LiveFolders.itemId(folder.id(), item.id())))
                                        .findFirst().orElse(null);
                                if (tab != null) closeTab(tab);
                                liveFolders.dismiss(space, folder, item.id());
                            }
                        }).show());
                addPinPreviewButton(entry, space, item.url(), space.containerId,
                        () -> openLiveFolderItem(space, folder, item, false));
                addPinnedRow(entries, entry, depth + 1);
            }
            if (state.visible().isEmpty() && !state.loading) {
                TextView empty = ui.text(state.error == null ? "No items to show" : "Previous entries are kept on refresh errors",
                        13, MUTED);
                empty.setPadding(ui.dp(20 + 14 * Math.min(depth, 5)), ui.dp(8), ui.dp(8), ui.dp(8));
                entries.addView(empty);
            }
            entries.addView(settingRow(R.drawable.ic_refresh, "Refresh now", null,
                    () -> liveFolders.refresh(space, folder), null));
            if (state.error != null) entries.addView(settingRow(R.drawable.ic_next,
                    rss ? "Open feed source" : "Open GitHub / sign in", store.containerName(space.containerId),
                    () -> openLiveFolderSource(space, folder)));
        };
        liveFolderViews.put(space.id + "/" + folder.id(), update);
        update.run();
    }

    private void openLiveFolderItem(Space space, TabFolders.Folder folder, LiveFolders.Item item, boolean keep) {
        if (currentSpace() != space || !space.folders.folders.containsKey(folder.id())) {
            toast("The Live Folder is no longer available");
            return;
        }
        String id = LiveFolders.itemId(folder.id(), item.id());
        SpaceTabs owner = tabsFor(space);
        Tab tab = owner.tabs.stream().filter(open -> open.id.equals(id)).findFirst().orElse(null);
        if (tab == null) {
            tab = createTab(space, item.url(), space.containerId);
            tab.id = id;
            tab.title = item.title();
            owner.tabs.add(tab);
        }
        if (keep) {
            tab.id = UUID.randomUUID().toString();
            liveFolders.dismiss(space, folder, item.id());
        }
        select(tab);
        snapshotTabs();
        scheduleChanges();
        dismissFloatingSidebar();
        show(Screen.PAGE);
    }

    private void openLiveFolderSource(Space space, TabFolders.Folder folder) {
        try {
            if (currentSpace() != space) { toast("Switch to this Space to open its source"); return; }
            String address = "github".equals(folder.live().optString("type")) ? "https://github.com/"
                    : LiveFolders.state(folder.live()).optString("url");
            openTab(LiveFolders.webAddress(address).toString(), space.containerId);
            dismissFloatingSidebar();
            show(Screen.PAGE);
        } catch (java.io.IOException invalid) {
            toast(invalid.getMessage());
        }
    }

    private void editLiveFolder(Space space, TabFolders.Folder folder) {
        popup(R.drawable.zen_picker_folder, folder.name())
                .setItems(new String[]{"Live Folder settings", "Refresh now", "Open source / sign in",
                        "Rename", "Move to folder", "Move to front", "Restore dismissed items", "Remove Live Folder"},
                        (dialog, index) -> {
                            if (!space.folders.folders.containsKey(folder.id())) {
                                toast("This Live Folder no longer exists");
                                return;
                            }
                            switch (index) {
                                case 0 -> {
                                    liveFolderPage = new LiveFolderPage(space, folder.id(), screen);
                                    show(Screen.LIVE_FOLDER_SETTINGS);
                                }
                                case 1 -> liveFolders.refresh(space, folder);
                                case 2 -> openLiveFolderSource(space, folder);
                                case 3 -> askName("Rename Live Folder", folder.name(), name -> {
                                    var current = space.folders.folders.get(folder.id());
                                    if (current == null) { toast("This Live Folder no longer exists"); return; }
                                    space.folders.folders.put(folder.id(),
                                            new TabFolders.Folder(folder.id(), name, current.icon(), current.live()));
                                    saveAndRefresh();
                                });
                                case 4 -> chooseTabFolder(space, folder.id());
                                case 5 -> { space.folders.moveToFront(folder.id()); saveAndRefresh(); }
                                case 6 -> liveFolders.restoreDismissed(space, folder);
                                case 7 -> popup(R.drawable.ic_trash, "Remove Live Folder?")
                                        .setMessage("Remove this source and its local cached entries. Opened pages will remain as regular tabs.")
                                        .cancelButton("Cancel").confirm("Remove", true, () -> {
                                            detachLiveFolderTabs(space, folder);
                                            space.folders.remove(folder.id());
                                            snapshotTabs();
                                            saveAndRefresh();
                                        }).show();
                            }
                        }).show();
    }

    private interface LiveFolderEdit { void apply(org.json.JSONObject config) throws org.json.JSONException, java.io.IOException; }

    private void updateLiveFolder(Space space, TabFolders.Folder folder, LiveFolderEdit edit) {
        var current = space.folders.folders.get(folder.id());
        if (current == null || current.live() == null || !current.live().toString().equals(folder.live().toString())) {
            toast("Live Folder settings changed. Reopen its settings.");
            return;
        }
        try {
            var config = new org.json.JSONObject(current.live().toString());
            edit.apply(config);
            space.folders.folders.put(folder.id(), new TabFolders.Folder(folder.id(), current.name(), current.icon(), config));
            saveAndRefresh();
            liveFolders.refresh(space, space.folders.folders.get(folder.id()));
        } catch (org.json.JSONException | java.io.IOException invalid) {
            toast(invalid.getMessage());
        }
    }

    private void renderLiveFolderSettings(LiveFolderPage page) {
        TabFolders.Folder folder = page.space().folders.folders.get(page.folderId());
        LinearLayout body = settingsPage(folder.name(), page.back());
        try {
            JSONObject state = LiveFolders.state(folder.live());
            String type = folder.live().optString("type");
            if (!"rss".equals(type) && !"github".equals(type)) {
                body.addView(section("This Live Folder source is unavailable on Android"));
                return;
            }
            LongSupplier interval = liveFolderPicker(body, R.drawable.ic_refresh, "Refresh interval",
                    new String[]{"15 minutes", "30 minutes", "1 hour", "2 hours", "4 hours", "8 hours"},
                    new long[]{900000, 1800000, 3600000, 7200000, 14400000, 28800000},
                    state.optLong("interval", LiveFolders.DEFAULT_INTERVAL));
            LiveFolderEdit source = "rss".equals(type) ? rssFolderSettings(body, state) : githubFolderSettings(body, state);
            addDivider(body, 8);
            body.addView(settingRow(R.drawable.ic_check, "Save Live Folder settings", null, () -> {
                hideKeyboard();
                updateLiveFolder(page.space(), folder, config -> {
                    LiveFolders.state(config).put("interval", interval.getAsLong());
                    source.apply(config);
                });
            }, null));
        } catch (java.io.IOException invalid) {
            body.addView(section(invalid.getMessage()));
        }
    }

    private LongSupplier liveFolderPicker(LinearLayout body, int icon, String title, String[] labels,
                                          long[] values, long current) {
        int selected = -1;
        for (int i = 0; i < values.length; i++) if (values[i] == current) selected = i;
        IntSupplier choice = settingsPicker(body, icon, title, labels, selected, "Custom");
        return () -> choice.getAsInt() < 0 ? current : values[choice.getAsInt()];
    }

    private LiveFolderEdit rssFolderSettings(LinearLayout body, JSONObject state) {
        EditText feed = settingsField(body, "Feed address", state.optString("url"), InputType.TYPE_TEXT_VARIATION_URI);
        LongSupplier limit = liveFolderPicker(body, R.drawable.ic_tabs, "Item limit",
                new String[]{"5", "10", "25", "50"}, new long[]{5, 10, 25, 50}, state.optInt("maxItems", 10));
        LongSupplier range = liveFolderPicker(body, R.drawable.ic_history, "Time range",
                new String[]{"All time", "1 hour", "6 hours", "12 hours", "24 hours", "3 days"},
                new long[]{0, 3600000, 21600000, 43200000, 86400000, 259200000}, state.optLong("timeRange", 0));
        return config -> LiveFolders.state(config)
                .put("url", LiveFolders.webAddress(feed.getText().toString()).toString())
                .put("maxItems", limit.getAsLong()).put("timeRange", range.getAsLong());
    }

    private LiveFolderEdit githubFolderSettings(LinearLayout body, JSONObject state) {
        JSONObject options = state.optJSONObject("options");
        if (options == null) options = new JSONObject();
        boolean pulls = "pull-requests".equals(state.optString("type"));
        String[] keys = {"authorMe", "assignedMe", "reviewRequested", "includeDrafts"};
        String[] labels = {"Created by me", "Assigned to me", "Review requested from me", "Include drafts"};
        boolean[] selected = {options.optBoolean(keys[0]), options.optBoolean(keys[1], true),
                options.optBoolean(keys[2]), options.optBoolean(keys[3], true)};
        body.addView(section("GitHub filters"));
        for (int i = 0; i < (pulls ? keys.length : 2); i++) {
            int index = i;
            body.addView(settingsSwitch(R.drawable.zen_picker_logo_github, labels[i], null, selected[i],
                    value -> selected[index] = value));
        }

        ArrayList<String> excluded = new ArrayList<>();
        JSONArray saved = options.optJSONArray("repoExcludes");
        for (int i = 0; saved != null && i < saved.length(); i++) {
            String repo = saved.optString(i);
            if (!repo.isBlank()) excluded.add(repo);
        }
        body.addView(section("Excluded repositories"));
        LinearLayout repositories = ui.column();
        body.addView(repositories);
        Runnable renderExclusions = () -> {
            repositories.removeAllViews();
            for (String repo : excluded) {
                repositories.addView(settingRow(R.drawable.zen_picker_logo_github, repo, null, null, null));
            }
            if (!excluded.isEmpty()) {
                repositories.addView(settingRow(R.drawable.ic_close, "Clear exclusions", null, () -> {
                    excluded.clear();
                    repositories.removeAllViews();
                }, null));
            }
        };
        renderExclusions.run();
        EditText repository = settingsField(body, "Exclude repository", "", InputType.TYPE_TEXT_VARIATION_URI);
        repository.setHint("owner/repository");
        body.addView(settingRow(R.drawable.ic_plus, "Add exclusion", null, () -> {
            String repo = repository.getText().toString().trim();
            if (!repo.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) {
                repository.setError("Enter a repository as owner/repository");
                repository.requestFocus();
                return;
            }
            if (!excluded.contains(repo)) excluded.add(repo);
            repository.setText("");
            hideKeyboard();
            renderExclusions.run();
        }, null));
        return config -> {
            if (!selected[0] && !selected[1] && (!pulls || !selected[2]))
                throw new java.io.IOException("Enable at least one GitHub filter");
            JSONObject updated = githubFolderOptions(config);
            for (int i = 0; i < (pulls ? keys.length : 2); i++) updated.put(keys[i], selected[i]);
            updated.put("repoExcludes", new JSONArray(excluded));
        };
    }

    private org.json.JSONObject githubFolderOptions(org.json.JSONObject config)
            throws org.json.JSONException, java.io.IOException {
        var state = LiveFolders.state(config);
        var options = state.optJSONObject("options");
        if (options == null) { options = new org.json.JSONObject(); state.put("options", options); }
        return options;
    }

    private void detachLiveFolderTabs(Space space, TabFolders.Folder folder) {
        String prefix = LiveFolders.itemPrefix(folder.id());
        SpaceTabs owner = sessions.get(space.id);
        Map<String, String> kept = new HashMap<>();
        for (Shortcut page : space.pages) if (page.id().startsWith(prefix)) kept.put(page.id(), UUID.randomUUID().toString());
        if (owner != null) for (Tab tab : owner.tabs) if (tab.id.startsWith(prefix)) {
            String id = tab.id;
            tab.id = kept.computeIfAbsent(id, key -> UUID.randomUUID().toString());
        }
        for (int i = 0; i < space.pages.size(); i++) {
            Shortcut page = space.pages.get(i);
            String id = kept.get(page.id());
            if (id != null) {
                space.pages.set(i, new Shortcut(id, page.title(), page.url(), page.containerId()));
                String state = space.tabStates.remove(page.id());
                if (state != null) space.tabStates.put(id, state);
                if (space.unloadedTabs.remove(page.id())) space.unloadedTabs.add(id);
            }
        }
    }

    private void reconcileLiveFolderTabs(Space space, TabFolders.Folder folder) {
        LiveFolderLoader.State state = liveFolders.state(space, folder);
        if (state.loading || state.error != null || state.successful == 0) return;
        var ids = new java.util.HashSet<String>();
        for (var item : state.visible()) ids.add(LiveFolders.itemId(folder.id(), item.id()));
        String prefix = LiveFolders.itemPrefix(folder.id());
        SpaceTabs owner = sessions.get(space.id);
        if (owner != null) for (Tab tab : new ArrayList<>(owner.tabs)) {
            if (!tab.id.startsWith(prefix) || ids.contains(tab.id)) continue;
            owner.tabs.remove(tab);
            releaseTab(tab);
            if (owner.selected == tab) owner.selected = null;
        }
        space.pages.removeIf(page -> page.id().startsWith(prefix) && !ids.contains(page.id()));
        if (owner != null && owner.selected == null && currentSpace() == space) restoreSpace();
        snapshotTabs();
    }

    private void reconcileLiveFolderOwnership() {
        for (Space space : store.spaces) {
            var prefixes = new ArrayList<String>();
            for (var folder : space.folders.folders.values())
                if (folder.live() != null) prefixes.add(LiveFolders.itemPrefix(folder.id()));
            Map<String, String> kept = new HashMap<>();
            for (Shortcut page : space.pages) {
                if (LiveFolders.generated(page.id()) && (!space.containerId.equals(page.containerId())
                        || prefixes.stream().noneMatch(page.id()::startsWith)))
                    kept.put(page.id(), UUID.randomUUID().toString());
            }
            SpaceTabs owner = sessions.get(space.id);
            if (owner != null) for (Tab tab : owner.tabs) {
                if (LiveFolders.generated(tab.id) && (!space.containerId.equals(tab.containerId)
                        || prefixes.stream().noneMatch(tab.id::startsWith))) {
                    tab.id = kept.computeIfAbsent(tab.id, id -> UUID.randomUUID().toString());
                }
            }
            for (int i = 0; i < space.pages.size(); i++) {
                Shortcut page = space.pages.get(i);
                String id = kept.get(page.id());
                if (id == null) continue;
                space.pages.set(i, new Shortcut(id, page.title(), page.url(), page.containerId()));
                String state = space.tabStates.remove(page.id());
                if (state != null) space.tabStates.put(id, state);
                if (space.unloadedTabs.remove(page.id())) space.unloadedTabs.add(id);
            }
            if (!kept.isEmpty()) store.save();
        }
    }

    private void addPin(LinearLayout list, Space space, Shortcut item, int depth) {
        String subtitle = item.containerId().equals(space.containerId) ? null : store.containerName(item.containerId());
        FrameLayout icon = new FrameLayout(this);
        icon.addView(siteIcon(item.url(), item.title(), 22, item.id(), item.customIcon()),
                new FrameLayout.LayoutParams(ui.dp(22), ui.dp(22), Gravity.CENTER));
        LinearLayout row = settingRow(icon, item.title(), subtitle, () -> openShortcut(item), null);
        addPinPreviewButton(row, space, item.url(), item.containerId(), () -> openShortcut(item));
        addTabStripe(row, space, item.id(), item.containerId());
        ui.bindClick(row, () -> openFromSpace(row, 13, () -> openShortcut(item)));
        draggable(row, new TabDrag(space, item, null, false,
                () -> editShortcut(space.pins, item, null, space)));
        relativeDropTarget(row, null, item, (drag, after) -> {
            if (drag.item() != null && !drag.essential() && space.pins.contains(drag.item())) {
                if (drag.item().equals(item)) return;
                space.folders.moveRelative(drag.item().id(), item.id(), store.sidebarTabs(space), after);
                saveAndRefresh();
            } else placeDragged(drag, false, space.folders.parent(item.id()));
        });
        addPinnedRow(list, row, depth);
    }

    private void addPinnedRow(LinearLayout list, View row, int depth) {
        var size = new LinearLayout.LayoutParams(-1, ui.dp(53));
        size.setMarginStart(ui.dp(14 * Math.min(depth, 5)));
        list.addView(row, size);
    }

    private void addTab(LinearLayout list, Tab tab, Space space, SpaceTabs owner, boolean privateMode,
                        PageReturn pageReturn, boolean compact) {
        LinearLayout row = ui.row();
        LinearLayout open = ui.row();
        LinearLayout.LayoutParams mark = square(22);
        mark.setMargins(ui.dp(10), 0, ui.dp(11), 0);
        View icon = !privateMode ? siteIcon(tab.url, tab.title, 22, null)
                : ui.icon(R.drawable.ic_private, accent(), null, null);
        open.addView(icon, mark);
        String context = tab.containerId.equals(space.containerId) ? null : store.containerName(tab.containerId);
        TabSplit split = space.splits.stream().filter(pair -> pair.contains(tab.id)).findFirst().orElse(null);
        boolean paired = split != null;
        LinearLayout text = rowText(tabTitle(tab), context);
        if (!tab.session.isOpen()) {
            ((TextView) text.getChildAt(0)).setTextColor(ui.resolve(MUTED));
            android.graphics.ColorMatrix grayscale = new android.graphics.ColorMatrix();
            grayscale.setSaturation(0);
            Paint paint = new Paint();
            paint.setColorFilter(new android.graphics.ColorMatrixColorFilter(grayscale));
            icon.setLayerType(View.LAYER_TYPE_HARDWARE, paint);
            icon.setAlpha(.45f);
        }
        open.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        if (paired && !compact) {
            var badge = ui.icon(splitIcon(split.stacked()), accent(space), null, null);
            var size = new LinearLayout.LayoutParams(ui.dp(24), ui.dp(24));
            size.setMarginEnd(ui.dp(8));
            open.addView(badge, size);
        }
        open.setContentDescription(tabTitle(tab) + ", " + store.containerName(tab.containerId)
                + " container" + (tab == owner.selected ? ", current tab" : "")
                + (paired ? ", split pane" : "") + (tab.session.isOpen() ? "" : ", unloaded"));
        ui.action(open, Color.TRANSPARENT, 12, () -> openFromSpace(row, 12, () -> {
            select(tab);
            show(Screen.PAGE);
        }));
        if (!privateMode) {
            draggable(open, row, new TabDrag(space, null, tab, false, () -> showTabSheet(tab, false)));
            tabInsertionTarget(row, tab, space, owner);
        }
        row.addView(open, new LinearLayout.LayoutParams(0, -1, 1));
        row.addView(ui.icon(R.drawable.ic_close, MUTED, "Close " + tabTitle(tab), () -> closeTab(tab)),
                new LinearLayout.LayoutParams(ui.dp(compact ? 36 : 48), -1));
        if (!privateMode) addTabStripe(row, space, tab.id, tab.containerId);
        if (tab == owner.selected || compact)
            row.setBackground(ui.surface(tab == owner.selected ? SELECTED : TILE, 12));
        LinearLayout.LayoutParams size = compact ? new LinearLayout.LayoutParams(0, -1, 1)
                : new LinearLayout.LayoutParams(-1, ui.dp(48));
        if (!compact) size.topMargin = size.bottomMargin = ui.dp(2);
        list.addView(row, size);
        if (pageReturn != null && pageReturn.tab() == tab) {
            OneShotPreDrawListener.add(row, () -> morphPageIntoSpaceItem(row, 12, pageReturn));
        }
    }

    private void addTabStripe(LinearLayout row, Space space, String tabId, String containerId) {
        String account = sync.getDesktopUid();
        boolean imported = account != null && tabId.startsWith(DesktopSpaces.prefix(account));
        if (!imported && containerId.equals(space.containerId)) return;

        int color = switch (store.container(containerId).color()) {
            case "blue" -> 0xff37adff;
            case "cyan" -> 0xff00c79a;
            case "green" -> 0xff51cd00;
            case "yellow" -> 0xffffcb00;
            case "orange" -> 0xffff9f00;
            case "red" -> 0xffff613d;
            case "pink" -> 0xffff4bda;
            case "purple" -> 0xffaf51f5;
            case "violet" -> 0xff764edd;
            case "gray" -> ui.resolve(TEXT);
            default -> imported ? ui.resolve(TEXT) : Color.TRANSPARENT;
        };
        if (color == Color.TRANSPARENT) return;
        View stripe = new View(this);
        stripe.setBackground(ui.surface(color, 2));
        stripe.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        var size = new LinearLayout.LayoutParams(ui.dp(3), ui.dp(24));
        size.gravity = Gravity.CENTER_VERTICAL;
        size.setMarginEnd(ui.dp(6));
        row.addView(stripe, size);
    }

    private void tabInsertionTarget(View target, Tab tab, Space space, SpaceTabs owner) {
        relativeDropTarget(target, tab, null, (drag, after) -> {
            Tab moved = drag.item() == null ? drag.tab() : makeOpenTab(drag);
            if (moved == null || (moved == tab && drag.item() == null)) return;
            if (moved != tab) owner.moveRelative(moved, tab, after);
            snapshotTabs();
            if (moved != tab)
                space.folders.moveRelative(moved.id, tab.id, store.sidebarTabs(space), after);
            saveAndRefresh();
        });
    }

    enum TabDrop {
        BEFORE, AFTER, LEFT, RIGHT;

        static TabDrop at(float x, float y, int width, int height, boolean splitAllowed) {
            if (splitAllowed && y >= height * .15f && y < height * .85f) {
                if (x < width * .33f) return LEFT;
                if (x >= width * .67f) return RIGHT;
            }
            return y >= height / 2f ? AFTER : BEFORE;
        }
    }

    private boolean canDropSplit(TabDrag drag, Tab target, Shortcut shortcut) {
        String sourceId = drag.item() == null ? drag.tab().id : drag.item().id();
        String targetId = shortcut == null ? target.id : shortcut.id();
        if (sourceId.equals(targetId)) return false;
        Tab source = drag.item() == null ? drag.tab() : findTab(sourceId);
        if (target == null) target = findTab(targetId);
        return (source == null ? isWebUrl(drag.item().url()) && !LiveFolders.generated(sourceId) : splitEligible(source))
                && (target == null ? isWebUrl(shortcut.url()) && !LiveFolders.generated(targetId) : splitEligible(target));
    }

    private void dropSplit(TabDrag drag, Tab target, Shortcut shortcut, TabDrop side, boolean rtl) {
        if (drag.space() != currentSpace() || !canDropSplit(drag, target, shortcut)) return;
        Tab source = drag.tab();
        if (source == null) {
            source = findTab(drag.item().id());
            if (source == null) source = restoreTab(drag.space(), drag.item());
        }
        if (target == null) {
            target = findTab(shortcut.id());
            if (target == null) target = restoreTab(drag.space(), shortcut);
        }
        boolean draggedFirst = (side == TabDrop.LEFT) != rtl;
        ui.haptics.play(root);
        createSplit(draggedFirst ? source : target, draggedFirst ? target : source, "vsep", source);
    }

    private void relativeDropTarget(View target, Tab tab, Shortcut shortcut, BiConsumer<TabDrag, Boolean> action) {
        int color = accent();
        var indicator = new android.graphics.drawable.ColorDrawable(color);
        var splitIndicator = new GradientDrawable();
        splitIndicator.setColor(ColorUtils.setAlphaComponent(color, 65));
        splitIndicator.setStroke(ui.dp(2), color);
        splitIndicator.setCornerRadius(ui.dp(10));
        target.setOnDragListener((view, event) -> {
            if (event.getAction() == DragEvent.ACTION_DRAG_ENDED || event.getAction() == DragEvent.ACTION_DRAG_EXITED) {
                view.getOverlay().remove(indicator);
                view.getOverlay().remove(splitIndicator);
            }
            if (!(event.getLocalState() instanceof TabDrag drag) || drag != tabDrag
                    || drag.space() != currentSpace()) return false;
            trackTabDrag(view, event);
            switch (event.getAction()) {
                case DragEvent.ACTION_DRAG_ENTERED -> highlightOpenTabs(false);
                case DragEvent.ACTION_DRAG_LOCATION, DragEvent.ACTION_DROP -> {
                    int width = view.getWidth(), height = view.getHeight();
                    TabDrop drop = TabDrop.at(event.getX(), event.getY(), width, height, canDropSplit(drag, tab, shortcut));
                    boolean side = drop == TabDrop.LEFT || drop == TabDrop.RIGHT;
                    view.getOverlay().remove(indicator);
                    view.getOverlay().remove(splitIndicator);
                    if (event.getAction() == DragEvent.ACTION_DROP) {
                        if (side) {
                            boolean rtl = view.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
                            finishTabDrag(() -> dropSplit(drag, tab, shortcut, drop, rtl));
                        } else finishTabDrag(() -> action.accept(drag, drop == TabDrop.AFTER));
                    } else if (side) {
                        int inset = ui.dp(3);
                        int left = drop == TabDrop.LEFT ? inset : Math.round(width * .67f);
                        int right = drop == TabDrop.LEFT ? Math.round(width * .33f) : width - inset;
                        splitIndicator.setBounds(left, inset, right, height - inset);
                        view.getOverlay().add(splitIndicator);
                    } else {
                        int top = drop == TabDrop.AFTER ? height - ui.dp(2) : 0;
                        indicator.setBounds(ui.dp(8), top, width - ui.dp(8), top + ui.dp(2));
                        view.getOverlay().add(indicator);
                    }
                }
            }
            return true;
        });
    }

    private final class SpaceGestureFrame extends FrameLayout {
        private final boolean inSidebar;
        private final ViewConfiguration touch = ViewConfiguration.get(BrowserActivity.this);
        private final int slop = touch.getScaledTouchSlop();
        private LinearLayout content;
        private View outgoing;
        private LinearLayout preview;
        private Map<Shortcut, View> previewEssentialIcons;
        private Space target;
        private SpaceBackdrop.Morph backdropMorph;
        private android.view.VelocityTracker velocity;
        private android.animation.ValueAnimator settling;
        private final HashMap<String, SpaceButton> switcherButtons = new HashMap<>();
        private android.animation.ValueAnimator switcherMotion;
        private SpaceButton previousButton;
        private SpaceButton activeButton;
        private SpaceButton targetButton;
        private float startX;
        private float startY;
        private float originY;
        private float progress;
        private float release;
        private int direction;
        private boolean verticalDrag;
        private boolean canPullSync;
        private boolean pullingSync;
        private final float syncPullDistance = ui.dp(128);

        SpaceGestureFrame(boolean inSidebar) {
            super(BrowserActivity.this);
            this.inSidebar = inSidebar;
            setClickable(true);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
            setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View host,
                        android.view.accessibility.AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setScrollable(true);
                    info.removeAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
                    if (privateSpace != null || store.spaces.indexOf(store.active) > 0) info.addAction(ACTION_SCROLL_BACKWARD);
                    if (privateSpace == null) info.addAction(ACTION_SCROLL_FORWARD);
                }

                @Override public boolean performAccessibilityAction(View host, int action, Bundle args) {
                    if (action == ACTION_SCROLL_BACKWARD || action == ACTION_SCROLL_FORWARD) {
                        originY = getHeight() / 2f;
                        if (settling != null || !prepare(action == ACTION_SCROLL_FORWARD ? 1 : -1)) return false;
                        settle(true);
                        return true;
                    }
                    return super.performAccessibilityAction(host, action, args);
                }
            });
        }

        private boolean prepare(int step) {
            int current = privateSpace == null ? store.spaces.indexOf(store.active) : store.spaces.size();
            int next = current + step;
            if (next < 0 || next > store.spaces.size()) return false;
            removePreview();
            direction = step;
            target = next == store.spaces.size() ? null : store.spaces.get(next);
            finishSwitcherMotion();
            targetButton = switcherButtons.get(target == null ? PRIVATE_SPACE_BUTTON : target.id);
            preview = scrollBody(this, 17);
            ScrollView overlay = (ScrollView) preview.getParent();
            overlay.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            overlay.setAlpha(0f);
            Space destination = target == null ? prefs.privateSpace("") : target;
            previewEssentialIcons = new HashMap<>();
            populateSpace(preview, destination, target == null ? null : sessions.get(target.id),
                    target == null, null, inSidebar, previewEssentialIcons);
            if (root.getBackground() instanceof SpaceBackdrop source) {
                backdropMorph = new SpaceBackdrop.Morph(source, backdrop(destination));
                root.setBackground(backdropMorph);
            }
            return true;
        }

        private void removePreview() {
            if (preview != null) {
                removeView((View) preview.getParent());
                preview = null;
                previewEssentialIcons = null;
            }
            outgoing.setTranslationX(0f);
            outgoing.setAlpha(1f);
        }

        private void clearBackdropMorph() {
            if (backdropMorph == null) return;
            if (root.getBackground() == backdropMorph) root.setBackground(backdropMorph.source);
            backdropMorph = null;
        }

        private void finishSwitcherMotion() {
            if (switcherMotion == null) return;
            switcherMotion.cancel();
            switcherMotion = null;
            previousButton.setSelection(0f);
            activeButton.setSelection(1f);
        }

        private float travel() {
            return Math.max(1f, getWidth() * .8f);
        }

        @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            super.onLayout(changed, left, top, right, bottom);
            drawProgress();
        }

        private void updateSwitcher(float amount) {
            if (targetButton == null) return;
            activeButton.setSelection(1f - amount);
            targetButton.setSelection(amount);
        }

        private void drawProgress() {
            if (backdropMorph != null) backdropMorph.setProgress(progress);
            if (preview == null || preview.getWidth() == 0) return;
            ScrollView overlay = (ScrollView) preview.getParent();
            overlay.setAlpha(1f);
            outgoing.setTranslationX(-direction * travel() * .5f * progress);
            outgoing.setAlpha(1f - progress);

            float viewportRange = Math.max(1f, getHeight() * .42f);
            drawRows(preview, -overlay.getScrollY(), viewportRange);
        }

        private void drawRows(LinearLayout column, float columnTop, float viewportRange) {
            if (column.getClipChildren()) column.setClipChildren(false);
            for (int i = 0; i < column.getChildCount(); i++) {
                View row = column.getChildAt(i);
                float top = columnTop + row.getTop();
                if (row instanceof LinearLayout group && group.getOrientation() == LinearLayout.VERTICAL) {
                    drawRows(group, top, viewportRange);
                } else if (row instanceof EssentialGrid tiles) {
                    drawEssentialRows(tiles, top, viewportRange);
                } else {
                    drawRow(row, rowProgress(top, row.getHeight(), viewportRange), 0f);
                }
            }
        }

        private void drawEssentialRows(EssentialGrid tiles, float top, float viewportRange) {
            if (tiles.getClipChildren()) tiles.setClipChildren(false);
            float halfWidth = tiles.getWidth() / 2f;
            for (int i = 0; i < tiles.getChildCount(); i++) {
                View tile = tiles.getChildAt(i);
                float rowProgress = rowProgress(top + tile.getTop(), tile.getHeight(), viewportRange);
                // Fan the columns out slightly as they enter, then close the gaps as they settle.
                float spread = ui.dp(8) * (1f - rowProgress);
                float fromCenter = (tile.getLeft() + tile.getWidth() / 2f - halfWidth) / Math.max(1f, halfWidth);
                drawRow(tile, rowProgress, fromCenter * spread);
            }
        }

        private float rowProgress(float top, int height, float viewportRange) {
            float distance = Math.max(0f, Math.max(top - originY, originY - top - height));
            float resistance = clamp(distance / viewportRange);
            float resisted = Math.max(0f, progress - resistance * .48f) * (1f - resistance * .36f);
            return resisted + (progress - resisted) * release;
        }

        private void drawRow(View row, float rowProgress, float spread) {
            row.setTranslationX(direction * getWidth() * .75f * (1f - rowProgress) + spread);
            row.setAlpha(clamp(rowProgress * 5f));
        }

        private float clamp(float value) {
            return Math.max(0f, Math.min(1f, value));
        }

        private void settle(boolean commit) {
            float from = progress;
            float to = commit ? 1f : 0f;
            settling = android.animation.ValueAnimator.ofFloat(0f, 1f);
            settling.setDuration(commit ? 270 : 190);
            settling.setInterpolator(new android.view.animation.DecelerateInterpolator(1.35f));
            settling.addUpdateListener(animator -> {
                float fraction = (float) animator.getAnimatedValue();
                progress = from + (to - from) * fraction;
                release = commit ? fraction : 0f;
                drawProgress();
                updateSwitcher(progress);
            });
            settling.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator animator) {
                    settling = null;
                    if (!isAttachedToWindow()) return;
                    var icons = previewEssentialIcons;
                    removePreview();
                    progress = release = 0f;
                    if (commit) {
                        if (target == null) {
                            ui.haptics.play(SpaceGestureFrame.this);
                            previousSpaceButton = PRIVATE_SPACE_BUTTON;
                            enterPrivate();
                        } else if (store.spaces.contains(target)) {
                            ui.haptics.play(SpaceGestureFrame.this);
                            previousSpaceButton = target.id;
                            essentialIconHandoff = new EssentialIconHandoff(target, icons);
                            try {
                                switchSpace(target);
                            } finally {
                                essentialIconHandoff = null;
                            }
                        }
                    }
                    clearBackdropMorph();
                }
            });
            settling.start();
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent event) {
            if (settling != null) return true;
            if (multiTouchStream) {
                cancelSpaceSwipe();
                cancelSyncPull();
                return false;
            }
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    startX = event.getX();
                    startY = originY = event.getY();
                    verticalDrag = false;
                    canPullSync = privateSpace == null && sync.getConnected() && !sync.getBusy()
                            && tabDrag == null && !outgoing.canScrollVertically(-1);
                    recycleVelocity();
                }
                case MotionEvent.ACTION_MOVE -> {
                    float dx = Math.abs(event.getX() - startX);
                    float dy = Math.abs(event.getY() - startY);
                    if (dy > slop && dy >= dx) {
                        verticalDrag = true;
                        canPullSync &= event.getY() > startY;
                        if (canPullSync && !outgoing.canScrollVertically(-1) && tabDrag == null) {
                            pullingSync = true;
                            setHomeSyncPull(syncPullProgress(event));
                            return true;
                        }
                    }
                    if (!verticalDrag && dx > slop && dx > 1.6f * dy) {
                        drag(event);
                        return true;
                    }
                }
            }
            return super.onInterceptTouchEvent(event);
        }

        private float syncPullProgress(MotionEvent event) {
            return clamp((event.getY() - startY - slop) / syncPullDistance);
        }

        private void cancelSyncPull() {
            if (pullingSync && !homeSyncRefreshing) setHomeSyncPull(0);
            pullingSync = canPullSync = false;
        }

        private void drag(MotionEvent event) {
            float delta = event.getX() - startX;
            if (preview == null && !prepare(delta < 0f ? 1 : -1)) return;
            if (velocity == null) velocity = android.view.VelocityTracker.obtain();
            velocity.addMovement(event);
            originY = event.getY();
            progress = clamp((-delta * direction - slop) / travel());
            drawProgress();
            updateSwitcher(progress);
        }

        private void recycleVelocity() {
            if (velocity == null) return;
            velocity.recycle();
            velocity = null;
        }

        private void cancelSpaceSwipe() {
            if (preview != null) settle(false);
            recycleVelocity();
        }

        private boolean shouldCommit(MotionEvent event) {
            velocity.addMovement(event);
            velocity.computeCurrentVelocity(1000, touch.getScaledMaximumFlingVelocity());
            float speed = -direction * velocity.getXVelocity();
            int position = Math.round(progress * travel());
            if (Math.abs(speed) < touch.getScaledMinimumFlingVelocity()) return position >= travel() * .55f;
            android.widget.OverScroller fling = new android.widget.OverScroller(BrowserActivity.this);
            fling.fling(position, 0, Math.round(speed), 0, 0, Math.round(travel()), 0, 0);
            return fling.getFinalX() >= travel() * .55f;
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (settling != null) return true;
            if (multiTouchStream) {
                cancelSpaceSwipe();
                cancelSyncPull();
                return true;
            }
            if (pullingSync) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_MOVE -> setHomeSyncPull(syncPullProgress(event));
                    case MotionEvent.ACTION_UP -> {
                        boolean refresh = syncPullProgress(event) >= 1 && tabDrag == null
                                && sync.getConnected() && !sync.getBusy();
                        cancelSyncPull();
                        if (refresh) {
                            homeSyncRefreshing = true;
                            setHomeSyncPull(1);
                            ui.haptics.play(this);
                            syncNow();
                        }
                    }
                    case MotionEvent.ACTION_CANCEL -> cancelSyncPull();
                }
                return true;
            }
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_MOVE -> {
                    float dx = Math.abs(event.getX() - startX);
                    float dy = Math.abs(event.getY() - startY);
                    if (preview != null || (!verticalDrag && dx > slop && dx > 1.6f * dy)) drag(event);
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (preview != null) settle(event.getActionMasked() == MotionEvent.ACTION_UP && shouldCommit(event));
                    recycleVelocity();
                }
            }
            return true;
        }

        @Override protected void onDetachedFromWindow() {
            if (switcherMotion != null) {
                switcherMotion.cancel();
                switcherMotion = null;
            }
            if (settling != null) {
                settling.removeAllListeners();
                settling.cancel();
                settling = null;
            }
            cancelSyncPull();
            clearBackdropMorph();
            recycleVelocity();
            super.onDetachedFromWindow();
        }
    }

    private void openTabSearch() {
        Space space = currentSpace();
        if (spaceLocks.requiresUnlock(space)) return;
        var results = new ArrayList<CommandPalette.Action>();
        addTabSearchResults(space, results);
        hideKeyboard();
        popup(R.drawable.ic_search, "Search tabs")
                .searchActions("", results, "Search by title or site", "No matching tabs").show();
    }

    private void addTabSearchResults(Space space, List<CommandPalette.Action> results) {
        for (Tab tab : tabs().tabs) {
            if (!isWebUrl(tab.url)) continue;
            String host = Uri.parse(tab.url).getHost();
            results.add(new CommandPalette.Action(R.drawable.ic_tabs, tabTitle(tab), host == null ? "" : host, () -> {
                if (currentSpace() != space || !tabs().tabs.contains(tab) || spaceLocks.requiresUnlock(space)) return;
                select(tab);
                show(Screen.PAGE);
            }));
        }
    }

    private void openCommandPalette(String query) {
        Space space = currentSpace();
        boolean regular = privateSpace == null;
        boolean unlocked = !spaceLocks.requiresUnlock(space);
        Tab current = current();
        var commands = new ArrayList<CommandPalette.Action>();
        if (unlocked) commands.add(new CommandPalette.Action(R.drawable.ic_plus, "New tab",
                () -> startNewTab(space.containerId)));
        commands.add(new CommandPalette.Action(R.drawable.ic_settings, "Open settings", this::openSettings));
        if (regular) {
            commands.add(new CommandPalette.Action(R.drawable.ic_space, "New Space", this::createSpace));
            commands.add(new CommandPalette.Action(R.drawable.ic_globe, "Open Space Routing", () -> show(Screen.ROUTING)));
            commands.add(new CommandPalette.Action(R.drawable.ic_private, "Open Private Space", this::enterPrivate));
            commands.add(new CommandPalette.Action(R.drawable.ic_bookmark, "Open bookmarks", () -> openLibrary(Screen.BOOKMARKS)));
            commands.add(new CommandPalette.Action(R.drawable.ic_history, "Open history", () -> openLibrary(Screen.HISTORY)));
            for (Space destination : store.spaces) {
                if (destination != space) commands.add(new CommandPalette.Action(R.drawable.ic_space,
                        "Switch to " + destination.name, "Space", () -> switchSpace(destination)));
            }
            if (unlocked) commands.add(new CommandPalette.Action(R.drawable.zen_picker_folder, "New folder",
                    () -> createTabFolder(space, TabFolders.ROOT)));
            if (unlocked && !space.recentlyClosed.isEmpty())
                commands.add(new CommandPalette.Action(R.drawable.ic_history, "Recently closed tabs",
                        () -> openRecentlyClosed(space)));
        }
        if (unlocked && current != null && isWebUrl(current.url)) {
            commands.add(new CommandPalette.Action(R.drawable.ic_refresh, "Reload tab", () -> {
                select(current);
                current.session.reload();
                show(Screen.PAGE);
            }));
            commands.add(new CommandPalette.Action(R.drawable.ic_search, "Find in page", () -> {
                select(current);
                show(Screen.PAGE);
                openFinder(current.session);
            }));
            commands.add(new CommandPalette.Action(R.drawable.ic_close, "Close tab", () -> closeTab(current)));
            if (regular) {
                commands.add(new CommandPalette.Action(R.drawable.ic_pin, "Pin tab", () -> saveShortcut(current, false)));
                commands.add(new CommandPalette.Action(R.drawable.ic_layout, "Add to Essentials",
                        () -> saveShortcut(current, true)));
                if (canSplit(current) && tabs().tabs.stream().anyMatch(tab -> tab != current && canSplit(tab)))
                    commands.add(new CommandPalette.Action(R.drawable.ic_split_side_by_side, "Split with tab", () -> chooseSplit(current)));
            }
        }
        if (unlocked) addTabSearchResults(space, commands);
        hideKeyboard();
        popup(R.drawable.ic_search, "Command palette").commandSearch(query, commands).show();
    }

    private void openSettings() {
        hideKeyboard();
        returnFromSettings = screen;
        show(Screen.SETTINGS);
    }

    private void openSync() {
        returnFromSettings = screen;
        hideKeyboard();
        show(Screen.SYNC);
    }

    private void chooseHaptics() {
        BrowserHaptics haptics = ui.haptics;
        SereneDialog dialog = popup(R.drawable.ic_sliders, "Haptics");
        SeekBar slider = new WaveSlider(this, ui, accent());
        slider.setMax(haptics.steps());
        slider.setProgress(haptics.stepForStrength(prefs.hapticStrength()));
        slider.setContentDescription("Haptic strength");
        if (Build.VERSION.SDK_INT >= 30) slider.setStateDescription(haptics.label(slider.getProgress()));
        dialog.body.addView(slider, new LinearLayout.LayoutParams(-1, ui.dp(42)));

        TextView level = ui.text(haptics.label(slider.getProgress()), 14, accent());
        level.setGravity(Gravity.CENTER);
        level.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        dialog.body.addView(level, new LinearLayout.LayoutParams(-1, -2));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int position, boolean fromUser) {
                String label = haptics.label(position);
                level.setText(label);
                if (Build.VERSION.SDK_INT >= 30) bar.setStateDescription(label);
                if (fromUser) haptics.play(bar, haptics.strengthForStep(position));
            }

            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        dialog.cancelButton("Cancel").confirm("Save", false, () -> {
            prefs.choose("hapticStrength", haptics.strengthForStep(slider.getProgress()));
            show(screen);
        }).show();
    }

    private void renderSettings() {
        LinearLayout body = settingsPage("Settings", returnFromSettings);
        LinearLayout search = ui.row();
        search.setBackground(ui.pillSurface(TILE));
        search.addView(ui.icon(R.drawable.ic_search, MUTED, null, null), square(44));
        EditText query = new EditText(this);
        query.setHint("Search settings");
        query.setSingleLine();
        query.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        query.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        query.setTextColor(ui.resolve(TEXT));
        query.setHintTextColor(ui.resolve(MUTED));
        query.setTextSize(15);
        query.setBackground(null);
        query.setPaddingRelative(0, 0, ui.dp(8), 0);
        query.setText(settingsQuery);
        query.setSelection(query.length());
        search.addView(query, new LinearLayout.LayoutParams(0, ui.dp(48), 1));
        ImageView clear = ui.icon(R.drawable.ic_close, MUTED, "Clear settings search", () -> query.setText(""));
        search.addView(clear, square(48));
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, -2);
        size.setMargins(ui.dp(16), 0, ui.dp(16), ui.dp(8));
        chromePage.addView(search, chromePage.getChildCount() - 1, size);

        LinearLayout normal = ui.column();
        mainSettings(new SettingsRows(Screen.SETTINGS, "Settings", normal, null));
        LinearLayout results = ui.column();
        body.addView(normal);
        body.addView(results);
        List<SettingsSearch.Result> index = new ArrayList<>();
        Runnable filter = () -> {
            clear.setVisibility(settingsQuery.isEmpty() ? View.INVISIBLE : View.VISIBLE);
            boolean searching = !settingsQuery.trim().isEmpty();
            normal.setVisibility(searching ? View.GONE : View.VISIBLE);
            results.setVisibility(searching ? View.VISIBLE : View.GONE);
            results.removeAllViews();
            ((ScrollView) body.getParent()).scrollTo(0, 0);
            if (!searching) return;
            if (index.isEmpty()) {
                mainSettings(new SettingsRows(Screen.SETTINGS, "Settings", null, index));
                for (Screen page : List.of(Screen.GESTURE_TUTORIALS, Screen.APPEARANCE, Screen.BROWSING, Screen.PRIVACY, Screen.SITES,
                        Screen.INTEGRATIONS, Screen.SYNC, Screen.SPACES, Screen.ROUTING, Screen.CONTAINERS,
                        Screen.SEARCH_SHORTCUTS, Screen.HARDWARE_SHORTCUTS, Screen.LAYOUT_BACKUP, Screen.PAYMENT_CARDS)) {
                    settingsRows(page, index);
                }
                for (Space space : store.spaces) {
                    SettingsRows rows = new SettingsRows(Screen.SPACE_SETTINGS, "Spaces › " + space.name, null, index);
                    rows.prepareDestination = () -> settingsSpace = space;
                    renderSpaceDetails(space, rows);
                }
                for (Container container : store.containers) {
                    SettingsRows rows = new SettingsRows(Screen.CONTAINER_SETTINGS,
                            "Containers › " + container.name(), null, index);
                    rows.prepareDestination = () -> settingsContainerId = container.id();
                    renderContainerSettings(container, rows);
                }
            }
            List<SettingsSearch.Result> matches = SettingsSearch.find(index, settingsQuery);
            if (matches.isEmpty()) {
                TextView empty = section("No matching settings");
                empty.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
                results.addView(empty);
            }
            for (SettingsSearch.Result result : matches) {
                results.addView(settingRow(result.icon(), result.title(), result.section(), result.open()));
            }
        };
        query.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            hideKeyboard();
            return true;
        });
        query.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                settingsQueryBeforeReveal = null;
                settingsQuery = value.toString();
                filter.run();
            }
            @Override public void afterTextChanged(android.text.Editable value) {}
        });
        filter.run();
    }

    private void mainSettings(SettingsRows rows) {
        rows.link(R.drawable.ic_sync, "Mozilla Sync", null, () -> show(Screen.SYNC), () -> {
            LinearLayout row = settingRow(R.drawable.ic_sync, "Mozilla Sync",
                    !sync.getConnected() ? "Sign in to sync with desktop Zen" :
                    sync.getLastSync() == 0 ? "Connected · Ready to sync" :
                    (sync.getAutomatic() ? "Automatic" : "Manual") + " · Last synced " +
                            android.text.format.DateUtils.getRelativeTimeSpanString(sync.getLastSync()), () -> show(Screen.SYNC));
            row.setBackground(ui.ripple(TILE, 17));
            return row;
        });
        rows.section("Browser");
        boolean defaultBrowser = isDefaultBrowser();
        rows.row(R.drawable.ic_globe,
                defaultBrowser ? "Default browser" : "Make default browser",
                defaultBrowser ? getString(R.string.browser_short_name) + " is your default browser" : null,
                this::requestDefaultBrowser);
        rows.link(R.drawable.ic_palette, "Look and feel", null, () -> show(Screen.APPEARANCE));
        rows.link(R.drawable.ic_sliders, "Browsing and search", null, () -> show(Screen.BROWSING));
        rows.link(R.drawable.ic_shield, "Privacy and security", null, () -> show(Screen.PRIVACY));
        rows.link(R.drawable.ic_globe, "Site settings", null, () -> show(Screen.SITES));
        rows.link(R.drawable.zen_picker_extension_puzzle, "Integrations", "Previews for supported pinned tabs",
                () -> show(Screen.INTEGRATIONS));
        rows.link(R.drawable.ic_downloads, "Layout and settings backup", null, () -> show(Screen.LAYOUT_BACKUP));
        rows.link(R.drawable.ic_gesture, "Gesture tutorials", null,
                () -> show(Screen.GESTURE_TUTORIALS));
        rows.divider(10);
        rows.section("Workspace");
        rows.link(R.drawable.ic_space, "Spaces", null, () -> show(Screen.SPACES));
        rows.link(R.drawable.ic_container, "Containers", null, () -> show(Screen.CONTAINERS));
        rows.section("Library");
        rows.link(R.drawable.ic_bookmark, "Bookmarks", null, () -> openLibrary(Screen.BOOKMARKS));
        rows.link(R.drawable.ic_history, "History", null, () -> openLibrary(Screen.HISTORY));
        rows.link(R.drawable.ic_downloads, "Downloads", null, this::openDownloads);
        rows.link(R.drawable.ic_lock, "Saved passwords", null, this::openSavedPasswords);
        if (updates != null) {
            rows.section("App updates");
            rows.row(R.drawable.ic_refresh, "Check for updates", "GitHub Releases", updates::check);
            if (!BuildConfig.DEBUG) rows.toggle(R.drawable.ic_history, "Automatic checks",
                    "Check GitHub once a day when you open the browser", "updateChecks", true);
        }
        rows.divider(20);
        rows.add(R.drawable.ic_space, "Licenses and source", "About", this::settingsAbout);
    }

    private View settingsAbout() {
        TextView about = ui.text(getString(R.string.app_name) + " " + BuildConfig.VERSION_NAME + "\n"
                + getString(R.string.app_subtitle), 13, MUTED);
        about.setPadding(ui.dp(5), ui.dp(12), 0, ui.dp(12));
        ui.action(about, Color.TRANSPARENT, 12, () -> {
            try (java.io.InputStream stream = getAssets().open("NOTICE.txt")) {
                String notice = new java.util.Scanner(stream, "UTF-8").useDelimiter("\\A").next();
                popup(R.drawable.ic_space, "Licenses and source")
                        .setLinkedMessage("[" + getString(R.string.browser_name) + " source code]("
                                + BuildConfig.SOURCE_URL + ")\n\n" + notice,
                                url -> {
                                    openTab(url, currentSpace().containerId);
                                    show(Screen.PAGE);
                                })
                        .cancelButton("Close").show();
            } catch (java.io.IOException ignored) {
                toast("Could not load license notices");
            }
        });
        return about;
    }

    private void settingsRows(Screen page, List<SettingsSearch.Result> index) {
        String title = switch (page) {
            case GESTURE_TUTORIALS -> "Gesture tutorials";
            case APPEARANCE -> "Look and feel";
            case BROWSING -> "Browsing and search";
            case PRIVACY -> "Privacy and security";
            case SITES -> "Site settings";
            case INTEGRATIONS -> "Integrations";
            case SYNC -> "Mozilla Sync";
            case SPACES -> "Spaces";
            case ROUTING -> "Space Routing";
            case CONTAINERS -> "Containers";
            case SEARCH_SHORTCUTS -> "Site search shortcuts";
            case HARDWARE_SHORTCUTS -> "Hardware shortcuts";
            case LAYOUT_BACKUP -> "Layout and settings backup";
            case PAYMENT_CARDS -> "Payment cards";
            default -> throw new IllegalArgumentException(page.name());
        };
        Screen parent = switch (page) {
            case ROUTING -> Screen.SPACES;
            case SEARCH_SHORTCUTS, HARDWARE_SHORTCUTS -> Screen.BROWSING;
            case PAYMENT_CARDS -> Screen.PRIVACY;
            default -> Screen.SETTINGS;
        };
        SettingsRows rows = new SettingsRows(page, title, index == null ? settingsPage(title, parent) : null, index);
        switch (page) {
            case GESTURE_TUTORIALS -> renderGestureTutorials(rows);
            case APPEARANCE -> renderAppearance(rows);
            case BROWSING -> renderBrowsing(rows);
            case PRIVACY -> renderPrivacy(rows);
            case SITES -> renderSites(rows);
            case INTEGRATIONS -> renderIntegrations(rows);
            case SYNC -> renderSync(rows);
            case SPACES -> renderSpaceSettings(rows);
            case ROUTING -> renderSpaceRouting(rows);
            case CONTAINERS -> renderContainers(rows);
            case SEARCH_SHORTCUTS -> renderSearchShortcuts(rows);
            case HARDWARE_SHORTCUTS -> renderHardwareShortcuts(rows);
            case LAYOUT_BACKUP -> renderBackupSettings(rows);
            case PAYMENT_CARDS -> renderPaymentCards(rows);
        }
    }

    private void renderGestureTutorials(SettingsRows rows) {
        Configuration config = getResources().getConfiguration();
        boolean tablet = WorkspaceSidebar.widthDp(config.screenWidthDp,
                config.smallestScreenWidthDp, prefs.mobileView()) > 0;
        rows.section(tablet ? "Tablet mode" : "Phone");
        for (GestureTutorial lesson : GestureTutorial.values()) {
            if (lesson.isTabletOnly() && !tablet) continue;
            rows.add(R.drawable.ic_gesture, lesson.title, lesson.instruction, () -> {
                LinearLayout card = ui.column();
                card.setBackground(ui.surface(TILE, 17));
                card.setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(14));
                TextView title = ui.title(lesson.title, 17);
                title.setPadding(0, 0, 0, ui.dp(6));
                card.addView(title);
                card.addView(ui.text(lesson.instruction, 14, TEXT));

                FrameLayout preview = new FrameLayout(this);
                GestureTutorial.Sketch sketch = new GestureTutorial.Sketch(this, lesson, tablet,
                        ui.resolve(MUTED), accent(), ui.resolve(PANEL));
                preview.addView(sketch, new FrameLayout.LayoutParams(-1, -1));
                ImageView play = ui.icon(R.drawable.ic_play, TEXT, "Play " + lesson.title, null);
                ui.action(play, PANEL, 24, () -> {
                    play.setVisibility(View.INVISIBLE);
                    sketch.replay(() -> play.setVisibility(View.VISIBLE));
                });
                preview.addView(play, new FrameLayout.LayoutParams(ui.dp(48), ui.dp(48), Gravity.CENTER));
                card.addView(preview, new LinearLayout.LayoutParams(-1, ui.dp(152)));
                LinearLayout slot = ui.column();
                slot.addView(card);
                slot.setPadding(0, 0, 0, ui.dp(10));
                return slot;
            });
        }
    }

    private void openSetting(Screen page, String title) {
        hideKeyboard();
        if (page == Screen.SETTINGS) {
            settingsQueryBeforeReveal = settingsQuery;
            settingsQuery = "";
        } else {
            settingsSearchDestination = page;
        }
        settingsSearchTarget = title;
        try {
            show(page);
        } finally {
            settingsSearchTarget = null;
        }
    }

    private void settingsBack(Screen parent) {
        if (screen == Screen.SETTINGS && (settingsQueryBeforeReveal != null || !settingsQuery.isEmpty())) {
            hideKeyboard();
            settingsQuery = settingsQueryBeforeReveal == null ? "" : settingsQueryBeforeReveal;
            settingsQueryBeforeReveal = null;
            show(Screen.SETTINGS);
        } else {
            show(screen == settingsSearchDestination ? Screen.SETTINGS : parent);
        }
    }

    private final class SettingsRows {
        final Screen page;
        final LinearLayout body;
        private final List<SettingsSearch.Result> index;
        private Runnable prepareDestination;
        private String section;

        SettingsRows(Screen page, String title, LinearLayout body, List<SettingsSearch.Result> index) {
            this.page = page;
            this.body = body;
            this.index = index;
            section = title;
        }

        void section(String title) {
            if (page == Screen.SETTINGS) section = title;
            if (body != null) body.addView(BrowserActivity.this.section(title));
        }

        void divider(int margin) {
            if (body != null) addDivider(body, margin);
        }

        void row(int icon, String title, String subtitle, Runnable action) {
            add(icon, title, subtitle, () -> settingRow(icon, title, subtitle, action));
        }

        void link(int icon, String title, String subtitle, Runnable action) {
            link(icon, title, subtitle, action, () -> settingRow(icon, title, subtitle, action));
        }

        void link(int icon, String title, String description, Runnable action, Supplier<View> view) {
            if (index != null) index.add(new SettingsSearch.Result(icon, title, section, description, () -> {
                hideKeyboard();
                action.run();
                if (screen != Screen.SETTINGS) settingsSearchDestination = screen;
            }));
            else body.addView(view.get());
        }

        void toggle(int icon, String title, String subtitle, String key, boolean fallback) {
            add(icon, title, subtitle, () -> toggleSetting(icon, title, subtitle, key, fallback));
        }

        void choose(int icon, String title, String key, String... values) {
            chooseWithDescription(icon, title, key, null, values);
        }

        void chooseWithDescription(int icon, String title, String key, String description, String... values) {
            add(icon, title, String.join(" ", values) + (description == null ? "" : " " + description),
                    () -> choiceSetting(icon, title, key, description, values));
        }

        void add(int icon, String title, String description, Supplier<View> view) {
            if (index != null) {
                index.add(new SettingsSearch.Result(icon, title, section, description, () -> {
                    if (prepareDestination != null) prepareDestination.run();
                    openSetting(page, title);
                }));
                return;
            }
            View row = view.get();
            body.addView(row);
            if (title.equals(settingsSearchTarget)) {
                GradientDrawable outline = new GradientDrawable();
                outline.setColor(Color.TRANSPARENT);
                outline.setCornerRadius(ui.dp(13));
                outline.setStroke(ui.dp(1), accent());
                row.setForeground(outline);
                OneShotPreDrawListener.add(row, () -> row.requestRectangleOnScreen(
                        new Rect(0, 0, row.getWidth(), row.getHeight()), true));
            }
        }
    }

    private void refreshPreferences(String key) {
        if (SereneApplication.WEBSITE_PUSH_PREF.equals(key)) {
            ((SereneApplication) getApplication()).refreshWebsitePush();
            show(screen);
            return;
        }
        ui.light = prefs.light(this);
        prefs.applyRuntime(runtime);
        for (SpaceTabs owner : sessions.values()) {
            for (Tab tab : owner.tabs) {
                if (key.equals("desktop")) tab.desktop = prefs.enabled("desktop", false);
                prefs.applySession(tab.session, tab.desktop);
            }
        }
        if (key.equals("theme") || key.equals("toolbar")) {
            root.removeView(toolbar);
            setupToolbar();
        }
        show(screen);
    }

    private View choiceSetting(int icon, String title, String key, String description, String[] values) {
        int selected = prefs.choice(key);
        return settingRow(icon, title, values[selected], () -> {
            SereneDialog dialog = popup(icon, title);
            if (description != null) dialog.setMessage(description);
            dialog.setSingleChoiceItems(values, selected, (window, index) -> {
                prefs.choose(key, index);
                refreshPreferences(key);
            }).show();
        });
    }

    private View toggleSetting(int icon, String title, String subtitle, String key, boolean fallback) {
        LinearLayout row = ui.row();
        row.setMinimumHeight(ui.dp(subtitle == null ? 55 : 70));
        row.setPadding(0, ui.dp(8), ui.dp(8), ui.dp(8));
        row.addView(ui.icon(icon, accent(), null, null), new LinearLayout.LayoutParams(ui.dp(43), ui.dp(44)));
        LinearLayout label = rowText(title, subtitle);
        label.setPadding(0, 0, ui.dp(8), 0);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        boolean value = prefs.enabled(key, fallback);
        row.addView(switchIndicator(value));
        row.setContentDescription(title + (value ? ", on" : ", off") + (subtitle == null ? "" : ", " + subtitle));
        ui.action(row, Color.TRANSPARENT, 12, () -> {
            prefs.enable(key, !value);
            refreshPreferences(key);
        });
        return row;
    }

    private android.widget.Switch switchIndicator(boolean value) {
        android.widget.Switch control = new android.widget.Switch(this);
        control.setChecked(value);
        control.setClickable(false);
        control.setFocusable(false);
        control.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int[][] states = {{android.R.attr.state_checked}, {}};
        control.setThumbTintList(new android.content.res.ColorStateList(states, new int[]{accent(), ui.resolve(MUTED)}));
        control.setTrackTintList(new android.content.res.ColorStateList(states,
                new int[]{(accent() & 0x00ffffff) | 0x77000000, ui.resolve(LINE)}));
        return control;
    }

    private void renderBackupSettings(SettingsRows rows) {
        if (rows.body != null) {
            TextView description = ui.text("Save a JSON copy of your Spaces, pins, folders, Essentials, routing, "
                    + "shortcuts and selected settings. Backups include saved website addresses. Keep them private.", 15, MUTED);
            description.setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(12));
            rows.body.addView(description);
        }
        rows.row(R.drawable.ic_downloads, "Export backup", "Save layout and settings to a JSON file",
                () -> exportBackup.launch("serene-layout.json"));
        rows.row(R.drawable.ic_open_in_new, "Import backup", "Select a JSON backup to restore",
                () -> importBackup.launch(new String[]{"application/json", "text/plain"}));
    }

    private void renderIntegrations(SettingsRows rows) {
        for (var provider : PinIntegrations.Provider.values()) {
            rows.toggle(provider.icon, provider.label, provider.description + " using the pinned tab’s Container",
                    provider.pref, false);
        }
    }

    private void addPinPreviewButton(LinearLayout row, Space space, String url, String container, Runnable open) {
        View preview = pinPreviewButton(space, url, container, open);
        if (preview != null) row.addView(preview, square(44));
    }

    private ImageView pinPreviewButton(Space space, String url, String container, Runnable open) {
        if (space == privateSpace) return null;
        var target = PinIntegrations.match(url);
        if (target == null || !prefs.enabled(target.provider().pref, false)) return null;
        String label = "Preview " + target.provider().label + (target.pull() == null ? "" : " " + target.title());
        ImageView button = ui.icon(R.drawable.ic_eye, TEXT, label, null);
        ui.action(button, Color.TRANSPARENT, 14, () -> {
            showPinPreview(button, space, target, container, open);
        });
        button.setTooltipText(label);
        return button;
    }

    private void showPinPreview(View anchor, Space space, PinIntegrations.Target target, String container, Runnable open) {
        if (privateSpace != null || currentSpace() != space || spaceLocks.requiresUnlock(space)) return;
        var provider = target.provider();
        if (provider == PinIntegrations.Provider.CALENDAR && !prefs.enabled("javascript", true)) {
            toast("Google Calendar previews need JavaScript. Enable it in Site settings or open the pinned tab.");
            return;
        }
        dismissSheet();
        PinPreview preview = new PinPreview(anchor, target, open);
        pinPreview = preview;
        browserFrame.addView(preview, new FrameLayout.LayoutParams(-1, -1));
        preview.place();
        preview.request = LiveFolderRequest.preview(runtime, container, target, (responses, error) -> {
            if (pinPreview != preview) return;
            if (error != null) {
                preview.showMessage(error);
                return;
            }
            new Thread(() -> {
                final PinIntegrations.Panel panel;
                try {
                    panel = PinIntegrations.panel(target, responses.getString(0));
                } catch (org.json.JSONException invalid) {
                    android.util.Log.w("SereneBrowser", "Could not read " + provider.label + " preview");
                    runOnUiThread(() -> {
                        if (pinPreview == preview) {
                            preview.showMessage(provider.label + " did not return a readable preview.");
                        }
                    });
                    return;
                }
                runOnUiThread(() -> {
                    if (pinPreview != preview) return;
                    preview.showPanel(space, panel, container);
                });
            }, "SerenePinPreview").start();
        });
    }

    private final class PinPreview extends FrameLayout implements View.OnAttachStateChangeListener {
        private final View anchor;
        private final ScrollView card;
        private final TextView details;
        private final LinearLayout items;
        private final int previousAccessibility;
        private LiveFolderRequest request;

        PinPreview(View anchor, PinIntegrations.Target target, Runnable open) {
            super(BrowserActivity.this);
            this.anchor = anchor;
            ui.bindClick(this, BrowserActivity.this::dismissPinPreview);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            previousAccessibility = root.getImportantForAccessibility();
            root.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            anchor.addOnAttachStateChangeListener(this);

            card = new ScrollView(BrowserActivity.this);
            card.setBackground(backdrop());
            card.setVerticalScrollBarEnabled(false);
            card.setClickable(true);
            card.setElevation(ui.dp(10));
            card.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View view, android.graphics.Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), ui.dp(16));
                }
            });
            card.setClipToOutline(true);
            androidx.core.view.ViewCompat.setAccessibilityPaneTitle(card, "Pinned tab preview");
            androidx.core.view.ViewCompat.replaceAccessibilityAction(card,
                    androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_DISMISS,
                    "Dismiss preview", (view, arguments) -> {
                        ui.haptics.play(view);
                        dismissPinPreview();
                        return true;
                    });
            LinearLayout body = ui.column();
            body.setPadding(ui.dp(8), ui.dp(3), ui.dp(8), ui.dp(6));
            TextView heading = ui.title(target.title(), 15);
            heading.setPaddingRelative(ui.dp(6), 0, 0, 0);
            androidx.core.view.ViewCompat.setAccessibilityHeading(heading, true);
            LinearLayout header = ui.row();
            header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
            View openPin = ui.icon(R.drawable.ic_open_in_new, TEXT, "Open pinned tab", () -> {
                dismissPinPreview();
                open.run();
            });
            openPin.setTooltipText("Open pinned tab");
            header.addView(openPin, square(48));
            body.addView(header);
            details = ui.text("Loading from " + target.provider().label + "…", 14, MUTED);
            details.setPadding(ui.dp(6), 0, ui.dp(6), ui.dp(5));
            details.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            body.addView(details);
            items = ui.column();
            body.addView(items);
            card.addView(body);
            addView(card, new FrameLayout.LayoutParams(-2, -2));
        }

        void showMessage(String message) {
            details.setText(message);
            place();
        }

        void showPanel(Space space, PinIntegrations.Panel panel, String container) {
            for (var item : panel.items()) addPreviewLink(items, space, item, container);
            if (panel.action() != null) {
                var action = panel.action();
                items.addView(pinPreviewAction(action.title(), accent(),
                        () -> openPreviewLink(space, action, container)), -2, -2);
            }
            showMessage(panel.summary());
        }

        void place() {
            Rect bounds = new Rect(0, 0, anchor.getWidth(), anchor.getHeight());
            browserFrame.offsetDescendantRectToMyCoords(anchor, bounds);
            int gap = ui.dp(4);
            int left = root.getPaddingLeft() + gap;
            int right = browserFrame.getWidth() - root.getPaddingRight() - gap;
            int width = Math.min(ui.dp(280), Math.max(1, right - left));
            int above = bounds.top - root.getPaddingTop() - gap * 2;
            int below = browserFrame.getHeight() - root.getPaddingBottom() - bounds.bottom - gap * 2;
            int maxHeight = Math.max(1, Math.min(ui.dp(320), Math.max(above, below)));
            card.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST));
            int height = card.getMeasuredHeight();
            int desiredLeft = root.getLayoutDirection() == LAYOUT_DIRECTION_RTL
                    ? bounds.left : bounds.right - width;
            var params = new FrameLayout.LayoutParams(width, height, Gravity.TOP | Gravity.LEFT);
            params.leftMargin = Math.max(left, Math.min(desiredLeft, right - width));
            params.topMargin = height <= below || below >= above ? bounds.bottom + gap : bounds.top - gap - height;
            card.setLayoutParams(params);
        }

        void close() {
            anchor.removeOnAttachStateChangeListener(this);
            root.setImportantForAccessibility(previousAccessibility);
            browserFrame.removeView(this);
            if (request != null) request.close();
        }

        @Override public void onViewAttachedToWindow(View view) {}

        @Override public void onViewDetachedFromWindow(View view) {
            if (pinPreview == this) dismissPinPreview();
        }
    }

    private void dismissPinPreview() {
        if (pinPreview == null) return;
        PinPreview previous = pinPreview;
        pinPreview = null;
        previous.close();
    }

    private TextView pinPreviewAction(String label, int color, Runnable action) {
        TextView button = ui.title(label, 14);
        button.setTextColor(ui.resolve(color));
        button.setGravity(Gravity.CENTER);
        button.setMinimumHeight(ui.dp(48));
        button.setPaddingRelative(ui.dp(12), 0, ui.dp(12), 0);
        ui.action(button, Color.TRANSPARENT, 10, action);
        return button;
    }

    private void addPreviewLink(LinearLayout items, Space space, PinIntegrations.Link item, String container) {
        LinearLayout row = ui.row();
        row.setMinimumHeight(ui.dp(48));
        row.setPaddingRelative(ui.dp(6), ui.dp(4), ui.dp(4), ui.dp(4));
        String detail = item.detail().isBlank() ? null : item.detail();
        row.addView(rowText(item.title(), detail), new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(ui.icon(R.drawable.ic_open_in_new, MUTED, null, null), ui.dp(30), ui.dp(30));
        row.setContentDescription(item.title() + (detail == null ? "" : ", " + detail) + ", opens in a new tab");
        ui.action(row, Color.TRANSPARENT, 10, () -> openPreviewLink(space, item, container));
        items.addView(row);
    }

    private void openPreviewLink(Space space, PinIntegrations.Link item, String container) {
        if (currentSpace() != space || spaceLocks.requiresUnlock(space)) return;
        dismissSheet();
        openTab(item.url(), container);
        show(Screen.PAGE);
    }

    private void withBackupAccess(Runnable action) {
        if (privateSpace != null) {
            toast("Leave Private browsing to manage backups");
            return;
        }
        if (store.spaces.stream().anyMatch(spaceLocks::requiresUnlock))
            authenticateSpace("Unlock Spaces to manage backups", action);
        else action.run();
    }

    private void writeBackup(Uri uri) {
        final byte[] data;
        try {
            data = LayoutBackup.export(store, prefs, hardwareShortcuts, !ui.light);
        } catch (java.io.IOException | org.json.JSONException failure) {
            backupError("Could not prepare the backup", failure);
            return;
        }
        new Thread(() -> {
            try (var output = getContentResolver().openOutputStream(uri, "wt")) {
                if (output == null) throw new java.io.IOException("No document output");
                output.write(data);
            } catch (java.io.IOException | SecurityException failure) {
                runOnUiThread(() -> backupError("Could not save the backup", failure));
                return;
            }
            runOnUiThread(() -> {
                if (!isDestroyed() && !isFinishing()) toast("Backup saved");
            });
        }, "SereneBackupExport").start();
    }

    private void readBackup(Uri uri) {
        new Thread(() -> {
            final LayoutBackup.Import backup;
            try (var input = getContentResolver().openInputStream(uri)) {
                if (input == null) throw new java.io.IOException("No document input");
                backup = LayoutBackup.read(input);
            } catch (java.io.IOException | org.json.JSONException | SecurityException failure) {
                runOnUiThread(() -> backupError("Could not read this Zen backup", failure));
                return;
            }
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                popup(R.drawable.ic_downloads, "Replace this phone’s layout?")
                        .setMessage("Restore " + backup.layout().spaces.size() + " saved Space(s). This replaces your "
                                + "current layout and backed-up settings, and closes regular tabs. Cookies, passwords, "
                                + "history and bookmarks stay on this phone. Layout changes may sync to desktop.")
                        .cancelButton("Cancel")
                        .confirm("Replace layout", true, () -> withBackupAccess(() -> restoreBackup(backup))).show();
            });
        }, "SereneBackupImport").start();
    }

    private void restoreBackup(LayoutBackup.Import backup) {
        if (sync.getBusy()) {
            toast("Wait for Mozilla Sync to finish, then import again");
            return;
        }
        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        if (backup.layout().spaces.stream().anyMatch(space -> space.locked)
                && (keyguard == null || !keyguard.isDeviceSecure())) {
            toast("Set an Android screen lock before restoring locked Spaces");
            return;
        }
        try {
            backup.applySettings(prefs);
        } catch (org.json.JSONException invalid) {
            backupError("Could not restore the browser settings", invalid);
            return;
        }
        liveFolders.setActive(false);
        for (var owner : sessions.values()) for (Tab tab : owner.tabs) releaseTab(tab);
        sessions.clear();
        spaceLocks.lockAll();
        store.restoreBackupLayout(backup.layout());
        hardwareShortcuts.reset();
        prefs.loadHardwareShortcuts(hardwareShortcuts);
        ui.light = prefs.light(this);
        configureWindow();
        prefs.applyRuntime(runtime);
        root.removeView(toolbar);
        setupToolbar();
        restoreSpace();
        scheduleChanges();
        show(Screen.SPACE);
        toast("Layout restored");
    }

    private void backupError(String message, Exception failure) {
        android.util.Log.w("SereneBrowser", message + " (" + failure.getClass().getSimpleName() + ")");
        if (!isDestroyed() && !isFinishing()) toast(message);
    }

    private void renderAppearance(SettingsRows rows) {
        rows.section("Browser theme");
        rows.add(R.drawable.ic_palette, "Browser theme", "Dark Light System", this::browserThemeChoices);
        Space space = currentSpace();
        rows.row(R.drawable.ic_palette, "Edit Space theme", space.name, () -> editSpaceTheme(space));
        rows.divider(8);
        rows.section("Layout");
        boolean tablet = WorkspaceSidebar.isTablet(getResources().getConfiguration().smallestScreenWidthDp);
        if (tablet) {
            rows.toggle(R.drawable.ic_layout, "Mobile view", "Use full-screen Home instead of the sidebar",
                    BrowserPreferences.MOBILE_VIEW, prefs.mobileView());
        }
        rows.choose(R.drawable.ic_layout, "Essentials per row", "columns", "4", "3", "5");
        if (!tablet || prefs.mobileView()) {
            rows.choose(R.drawable.ic_toolbar, "Address bar", "toolbar", "Bottom", "Top");
        }
        rows.section("Touch feedback");
        rows.add(R.drawable.ic_sliders, "Haptics", "Vibration and touch feedback",
                () -> settingRow(R.drawable.ic_sliders, "Haptics",
                        ui.haptics.label(ui.haptics.stepForStrength(prefs.hapticStrength())), this::chooseHaptics));
        rows.section("Websites");
        rows.choose(R.drawable.ic_globe, "Website theme", "websiteTheme", "System", "Light", "Dark");
        rows.choose(R.drawable.ic_type, "Text size", "textSize", "System", "85%", "100%", "115%", "130%", "150%");
    }

    private View browserThemeChoices() {
        LinearLayout themes = ui.row();
        themes.setPadding(0, 0, 0, ui.dp(6));
        String[] names = {"Dark", "Light", "System"};
        int[] symbols = {R.drawable.ic_moon, R.drawable.ic_sun, R.drawable.ic_system};
        for (int i = 0; i < names.length; i++) {
            int index = i;
            LinearLayout preview = ui.column();
            preview.setGravity(Gravity.CENTER);
            preview.setMinimumHeight(ui.dp(82));
            boolean selected = prefs.choice("theme") == i;
            int color = selected ? accent() : ui.resolve(MUTED);
            preview.addView(ui.icon(symbols[i], color, null, null), square(36));
            TextView label = ui.text(names[i], 14, color);
            label.setGravity(Gravity.CENTER);
            preview.addView(label);
            ui.action(preview, selected ? SELECTED : TILE, 15, () -> {
                prefs.choose("theme", index);
                refreshPreferences("theme");
            });
            preview.setSelected(selected);
            preview.setContentDescription(names[i] + " theme");
            preview.setPadding(0, ui.dp(8), 0, ui.dp(8));
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            size.setMargins(ui.dp(4), 0, ui.dp(4), 0);
            themes.addView(preview, size);
        }
        return themes;
    }

    private void renderBrowsing(SettingsRows rows) {
        rows.section("General");
        rows.row(R.drawable.ic_search, "Search engine", store.searchEngine, this::chooseSearch);
        rows.link(R.drawable.ic_search, "Site search shortcuts", null, () -> show(Screen.SEARCH_SHORTCUTS));
        rows.link(R.drawable.ic_sliders, "Hardware shortcuts", null, () -> show(Screen.HARDWARE_SHORTCUTS));
        rows.section("Tabs");
        rows.choose(R.drawable.ic_tabs, "On startup", "startup", "Show current Space", "Continue last tab");
        rows.toggle(R.drawable.ic_toolbar, "Show full address", "Keep the complete URL visible on pages", "fullUrl", false);
        rows.toggle(R.drawable.ic_media, "Background audio", "Keep media playing when switching tabs", "backgroundAudio", true);
        rows.section("Accessibility");
        rows.toggle(R.drawable.ic_zoom, "Always allow zoom", "Allow pinch zoom even on sites that restrict it", "zoom", false);
    }

    private boolean isDefaultBrowser() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            RoleManager roles = getSystemService(RoleManager.class);
            if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_BROWSER)) {
                return roles.isRoleHeld(RoleManager.ROLE_BROWSER);
            }
        }
        Intent webLink = new Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
                .addCategory(Intent.CATEGORY_BROWSABLE);
        ResolveInfo browser = getPackageManager().resolveActivity(webLink, PackageManager.MATCH_DEFAULT_ONLY);
        return browser != null && browser.activityInfo != null
                && getPackageName().equals(browser.activityInfo.packageName);
    }

    private boolean startExternalApp(Intent intent) {
        // An intent URL can name this browser as its target.
        if (getPackageName().equals(intent.getPackage())) return false;
        try {
            startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            return false;
        }
    }

    private GeckoResult<AllowOrDeny> handleWebAppLink(Tab tab, ExternalAppLink link, boolean redirect) {
        String host = appLinkChoiceHost(tab, link);
        String choice = host == null ? null : prefs.appLinkChoice(currentSpace().id, host);
        if (BrowserPreferences.APP_LINK_BROWSER.equals(choice)) return null;
        boolean offer = link.offerForWebNavigation(tab.url, redirect);
        if (choice == null && !offer) return null;
        ActivityInfo app = link.webApp(this);
        if (app == null) return null;
        if (appLinkPrompt == null && resumed && app.packageName.equals(choice)
                && tab.userStartedAppLinkNavigation && startExternalApp(link.intent())) {
            return GeckoResult.deny();
        }
        return offer ? askToOpenApp(tab, link, app) : null;
    }

    private String appLinkChoiceHost(Tab tab, ExternalAppLink link) {
        return tab.session.getSettings().getUsePrivateMode() ? null : link.rememberHost();
    }

    private GeckoResult<AllowOrDeny> askToOpenApp(Tab tab, ExternalAppLink link, ActivityInfo app) {
        if (appLinkPrompt != null) return GeckoResult.deny();
        GeckoResult<AllowOrDeny> decision = new GeckoResult<>();
        Uri target = link.intent().getData();
        CharSequence appLabel = app == null ? null : app.applicationInfo.loadLabel(getPackageManager());
        SereneDialog dialog = popup(R.drawable.ic_open_in_new,
                appLabel == null ? "Open external app?" : "Open " + appLabel + "?");
        dialog.setMessage(isWebUrl(target.toString()) ? target.getHost() : target.getScheme() + ":");
        String host = appLinkChoiceHost(tab, link);
        String spaceId = currentSpace().id;
        boolean[] remember = {false};
        if (host != null) dialog.addOptionalCheckbox("Remember in this Space", remember);
        if (link.webLink() || link.fallback() != null) {
            dialog.secondaryButton("Continue in Serene", () -> {
                if (remember[0]) prefs.setAppLinkChoice(spaceId, host, BrowserPreferences.APP_LINK_BROWSER);
            });
        } else {
            dialog.cancelButton("Cancel");
        }
        dialog.submitButton("Open app", () -> {
            if (activeWebsiteSession() == tab.session && linkPreview == null) {
                if (startExternalApp(link.intent())) {
                    if (remember[0]) prefs.setAppLinkChoice(spaceId, host, app.packageName);
                    appLinkPrompt = null;
                    decision.complete(AllowOrDeny.DENY);
                } else {
                    toast("No app can open this link");
                }
            }
            dialog.dismiss();
        });
        dialog.setOnDismissListener(ignored -> {
            if (appLinkPrompt != dialog) return;
            appLinkPrompt = null;
            // Continue the original web request so redirects, form submissions and new tabs retain their context.
            decision.complete(link.webLink() ? AllowOrDeny.ALLOW : AllowOrDeny.DENY);
            if (resumed && link.fallback() != null) showAppLinkFallback(tab.session, link);
        });
        appLinkPrompt = dialog;
        dialog.show();
        return link.webLink() ? decision : GeckoResult.deny();
    }

    private void openAppFromMenu(Tab tab, ExternalAppLink link) {
        ActivityInfo app = link.webApp(this);
        if (app == null) {
            toast("No app can open this link");
            return;
        }
        String host = appLinkChoiceHost(tab, link);
        if (host != null && !app.packageName.equals(prefs.appLinkChoice(currentSpace().id, host))) {
            askToOpenApp(tab, link, app);
        } else if (!startExternalApp(link.intent())) toast("No app can open this link");
    }

    private void showAppLinkFallback(GeckoSession session, ExternalAppLink link) {
        if (link.fallback() == null) {
            toast("No app can open this link");
        } else {
            root.post(() -> {
                if (activeWebsiteSession() == session) session.loadUri(link.fallback().toString());
            });
        }
    }

    private void requestDefaultBrowser() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            RoleManager roles = getSystemService(RoleManager.class);
            if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_BROWSER)
                    && !roles.isRoleHeld(RoleManager.ROLE_BROWSER)) {
                try {
                    defaultBrowserRequest.launch(roles.createRequestRoleIntent(RoleManager.ROLE_BROWSER));
                    return;
                } catch (ActivityNotFoundException unavailable) {
                    // Fall back to the system's default apps settings.
                }
            }
        }
        try {
            defaultBrowserRequest.launch(new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS));
        } catch (ActivityNotFoundException unavailable) {
            toast("Open Android Settings → Apps → Default apps");
        }
    }

    private void renderPrivacy(SettingsRows rows) {
        rows.section("Protection");
        rows.chooseWithDescription(R.drawable.ic_shield, "Tracking protection", "tracking",
                "Standard blocks known trackers while keeping most sites working.\n\n"
                        + "Strict blocks a wider range of trackers. Some site features may stop working.",
                "Standard", "Strict");
        rows.choose(R.drawable.ic_globe, "Cross-site cookies", "cookies", "Isolate by site", "Block third-party cookies");
        rows.toggle(R.drawable.ic_lock, "HTTPS-Only Mode", "Require encrypted connections for websites", "https", false);
        rows.toggle(R.drawable.ic_eye, "Global Privacy Control", "Ask sites not to sell or share your data", "gpc", false);
        SereneApplication application = (SereneApplication) getApplication();
        if (rows.body == null ? application.getWebsitePushAvailable() : application.refreshWebsitePush()) {
            rows.section("Website notifications");
            rows.toggle(R.drawable.zen_picker_bell, "Background Web Push",
                    "Receive notifications from allowed sites via Google Play services",
                    SereneApplication.WEBSITE_PUSH_PREF, false);
        }
        rows.section("On this device");
        rows.toggle(R.drawable.ic_history, "Remember history", sync.getHistoryEnabled()
                ? "Save visited pages here and in Mozilla Sync" : "Save visited pages in the local library", "history", true);
        Runnable openCards = () -> show(Screen.PAYMENT_CARDS);
        rows.link(R.drawable.ic_lock, "Payment cards", "Credit cards and card autofill", openCards,
                () -> settingRow(R.drawable.ic_lock, "Payment cards", prefs.enabled("cardAutofill", false) ? "On" : "Off",
                        openCards));
        rows.row(R.drawable.ic_trash, "Delete browsing data", "Choose history, cache or site data", this::clearData);
        rows.row(R.drawable.ic_shield, "Privacy policy", null, () -> {
            openTab("https://github.com/hiddemoens/Serene-Browser/blob/main/PRIVACY.md", currentSpace().containerId);
            show(Screen.PAGE);
        });
    }

    private void renderPaymentCards(SettingsRows rows) {
        String title = "Card autofill";
        String description = "Save cards on this device and confirm your Android screen lock each time you fill one.";
        rows.add(R.drawable.ic_lock, title, "Credit cards and saved payment methods",
                () -> settingsSwitch(R.drawable.ic_lock, title, description,
                        prefs.enabled("cardAutofill", false), enabled -> {
                            prefs.enable("cardAutofill", enabled);
                            configureAutofill();
                        }));
        LinearLayout body = rows.body;
        if (body == null) return;
        body.addView(section("Saved cards"));
        LinearLayout entries = ui.column();
        entries.addView(section("Loading cards…"));
        body.addView(entries);
        sync.cardCandidates(cards -> {
            if (isDestroyed() || isFinishing() || screen != Screen.PAYMENT_CARDS || !entries.isAttachedToWindow()) return;
            entries.removeAllViews();
            if (cards.length == 0) {
                entries.addView(section("No saved cards"));
                return;
            }
            for (var card : cards) {
                String number = card.number;
                String label = number == null || number.length() < 4 ? "Saved card"
                        : "Card ending in " + number.substring(number.length() - 4);
                var remove = ui.icon(R.drawable.ic_trash, MUTED, "Remove " + label, () ->
                        popup(R.drawable.ic_trash, "Remove saved card?").setMessage(label)
                                .cancelButton("Cancel").confirm("Remove", true, () ->
                                        sync.removeCard(card.guid, ok -> {
                                            if (isFinishing() || isDestroyed()) return;
                                            if (ok && screen == Screen.PAYMENT_CARDS) show(Screen.PAYMENT_CARDS);
                                            toast(ok ? "Card removed" : "Could not remove card");
                                        })).show());
                entries.addView(settingRow(R.drawable.ic_lock, label, null, null, remove));
            }
        });
    }

    private void clearData() {
        boolean[] selected = new boolean[3];
        popup(R.drawable.ic_trash, "Delete browsing data?")
                .setMultiChoiceItems(new String[]{"Local browsing history (keeps synced copies)", "Cached web content",
                        "Cookies and site data in all Containers (signs you out of sites)"}, selected)
                .cancelButton("Cancel").confirm("Delete", true, () -> {
                    if (selected[0]) {
                        store.history.clear();
                        store.clearRecentlyClosed();
                        store.save();
                    }
                    long flags = selected[1] ? org.mozilla.geckoview.StorageController.ClearFlags.ALL_CACHES : 0;
                    if (selected[2]) flags |= org.mozilla.geckoview.StorageController.ClearFlags.SITE_DATA;
                    if (flags != 0) runtime.getStorageController().clearData(flags)
                            .accept(ignored -> {
                                if (selected[2]) ((SereneApplication) getApplication()).clearWebsitePushSubscriptions()
                                        .accept(done -> toast("Browsing data deleted"),
                                                error -> toast("Browsing data deleted. Could not clear push subscriptions."));
                                else toast("Browsing data deleted");
                            }, error -> toast("Could not clear site data"));
                    else if (selected[0]) toast("Local history cleared");
                }).show();
    }

    private void renderSites(SettingsRows rows) {
        rows.section("Page behavior");
        rows.toggle(R.drawable.ic_laptop, "Desktop site", "Request the desktop layout by default", "desktop", false);
        rows.toggle(R.drawable.ic_sliders, "JavaScript", "Allow sites to run scripts", "javascript", true);
        rows.toggle(R.drawable.ic_type, "Web fonts", "Use fonts supplied by websites", "fonts", true);
        rows.toggle(R.drawable.ic_tabs, "Allow new windows", "Let sites open tabs in response to your actions", "newWindows", true);
        rows.toggle(R.drawable.ic_eye, "Automatic Glance",
                "Preview links to other sites from pins and Essentials", "automaticGlance", false);
        if (rows.body == null) return;
        TextView note = ui.text("Reload open pages after changing these settings. Mozilla sign-in uses a separate session.", 14, MUTED);
        note.setPadding(ui.dp(8), ui.dp(14), ui.dp(8), 0);
        rows.body.addView(note);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_UP && event.getKeyCode() == consumedShortcut) {
            consumedShortcut = KeyEvent.KEYCODE_UNKNOWN;
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN && !compactPage() && (screen == Screen.PAGE || screen == Screen.SPACE)
                && foreground && fullscreenSession == null && linkPreview == null && sheet == null) {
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
        if (spaceLocks.requiresUnlock(space)) return false;
        Tab tab = current();
        switch (action) {
            case ADDRESS -> {
                if (screen == Screen.PAGE && workspaceSidebarWidth() > 0
                        && sidebarPresentation == WorkspaceSidebar.Presentation.HIDDEN) {
                    setSidebarPresentation(WorkspaceSidebar.Presentation.FLOATING);
                }
                address.requestFocus();
                address.selectAll();
                getSystemService(InputMethodManager.class).showSoftInput(address, 0);
            }
            case NEW_TAB -> {
                ui.haptics.play(root);
                startNewTab(space.containerId);
            }
            case CLOSE_TAB -> {
                if (tab == null) return false;
                ui.haptics.play(root);
                closeTab(tab);
            }
            case RELOAD, FIND -> {
                if (tab == null || !isWebUrl(tab.url)) return false;
                select(tab);
                show(Screen.PAGE);
                if (action == HardwareShortcuts.Action.RELOAD) tab.session.reload();
                else openFinder(tab.session);
            }
            case COMMANDS -> openCommandPalette("");
            case HOME -> {
                hideKeyboard();
                show(Screen.SPACE);
            }
            case NEXT_TAB, PREVIOUS_TAB -> {
                var openTabs = tabs().tabs;
                if (openTabs.size() < 2) return false;
                int step = action == HardwareShortcuts.Action.NEXT_TAB ? 1 : -1;
                int index = Math.floorMod(openTabs.indexOf(tab) + step, openTabs.size());
                hideKeyboard();
                select(openTabs.get(index));
                show(Screen.PAGE);
            }
            default -> { return false; }
        }
        return true;
    }

    private void renderHardwareShortcuts(SettingsRows rows) {
        for (var action : HardwareShortcuts.Action.values()) {
            HardwareShortcuts.Chord binding = hardwareShortcuts.chord(action);
            rows.row(R.drawable.ic_sliders, action.label,
                    binding == null ? "Unassigned" : binding.label(), () -> editHardwareShortcut(action));
        }
        rows.row(R.drawable.ic_refresh, "Reset shortcuts", null,
                () -> popup(R.drawable.ic_refresh, "Reset hardware shortcuts?")
                        .cancelButton("Cancel").confirm("Reset", false, () -> {
                            hardwareShortcuts.reset();
                            saveHardwareShortcuts();
                        }).show());
    }

    private void editHardwareShortcut(HardwareShortcuts.Action action) {
        SereneDialog dialog = popup(R.drawable.ic_sliders, action.label)
                .setMessage("Press a key combination on your hardware keyboard.")
                .cancelButton("Cancel")
                .secondaryButton("Clear shortcut", () -> {
                    hardwareShortcuts.assign(action, null);
                    saveHardwareShortcuts();
                });
        dialog.setOnKeyListener((window, keyCode, event) -> {
            var chord = HardwareShortcuts.Chord.from(event);
            if (chord == null) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                dialog.dismiss();
                var existing = hardwareShortcuts.action(chord);
                if (existing != null && existing != action) {
                    popup(R.drawable.ic_sliders, chord.label() + " is assigned to " + existing.label)
                            .cancelButton("Cancel").confirm("Reassign", false, () -> {
                                hardwareShortcuts.assign(action, chord);
                                saveHardwareShortcuts();
                            }).show();
                } else {
                    hardwareShortcuts.assign(action, chord);
                    saveHardwareShortcuts();
                }
            }
            return true;
        });
        dialog.show();
    }

    private void saveHardwareShortcuts() {
        prefs.saveHardwareShortcuts(hardwareShortcuts);
        show(Screen.HARDWARE_SHORTCUTS);
    }

    private void renderSearchShortcuts(SettingsRows rows) {
        if (rows.body != null) populateSearchShortcuts(rows.body);
        rows.link(R.drawable.ic_plus, "Add shortcut", null, () -> openSearchShortcut(null));
    }

    private void populateSearchShortcuts(LinearLayout body) {
        TextView help = ui.text("Type a keyword followed by your search in the address bar.", 14, MUTED);
        help.setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(10));
        body.addView(help);
        for (SearchShortcuts.Shortcut site : store.searchShortcuts.entries) {
            body.addView(settingRow(R.drawable.ic_search, site.keyword(), site.host(),
                    () -> openSearchShortcut(site)));
        }
    }

    private void openSearchShortcut(SearchShortcuts.Shortcut shortcut) {
        settingsSearchShortcut = shortcut;
        show(Screen.SEARCH_SHORTCUT);
    }

    private void renderSearchShortcut(SearchShortcuts.Shortcut existing) {
        LinearLayout body = settingsPage(existing == null ? "Add shortcut" : "Edit shortcut", Screen.SEARCH_SHORTCUTS);
        EditText keyword = settingsField(body, "Search keyword", existing == null ? "" : existing.keyword(),
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        EditText template = settingsField(body, "Search URL", existing == null ? "" : existing.template(),
                InputType.TYPE_TEXT_VARIATION_URI);
        TextView help = ui.text("Replace the search terms in the URL with %s.", 14, MUTED);
        help.setPadding(ui.dp(6), ui.dp(8), ui.dp(6), 0);
        body.addView(help);
        body.addView(settingRow(R.drawable.ic_check, "Save shortcut", null, () -> {
            if (existing != null && !store.searchShortcuts.entries.contains(existing)) {
                toast("This shortcut is no longer available");
                show(Screen.SEARCH_SHORTCUTS);
                return;
            }
            String key = keyword.getText().toString();
            String url = template.getText().toString();
            if (!store.searchShortcuts.available(key, existing)) {
                keyword.setError(SearchShortcuts.validKeyword(key) ? "Keyword already in use"
                        : "Use letters, numbers, hyphens, or underscores");
                keyword.requestFocus();
                return;
            }
            if (!SearchShortcuts.validTemplate(url)) {
                template.setError("Enter an HTTP or HTTPS search URL containing %s");
                template.requestFocus();
                return;
            }
            store.searchShortcuts.put(existing, key, url);
            store.saveSearchShortcuts();
            show(Screen.SEARCH_SHORTCUTS);
        }, null));
        if (existing != null) {
            addDivider(body, 8);
            body.addView(settingRow(R.drawable.ic_trash, "Remove shortcut", null, () -> {
                if (store.searchShortcuts.entries.remove(existing)) store.saveSearchShortcuts();
                show(Screen.SEARCH_SHORTCUTS);
            }, null));
        }
    }

    private void chooseSearch() {
        String[] engines = {"DuckDuckGo", "Google", "Bing", "Brave"};
        popup(R.drawable.ic_search, "Search engine")
                .setSingleChoiceItems(engines, java.util.Arrays.asList(engines).indexOf(store.searchEngine),
                        (dialog, index) -> {
                            store.searchEngine = engines[index];
                            saveAndRefresh();
                        }).show();
    }

    private void openLibrary(Screen destination) {
        libraryBack = screen;
        show(destination);
        sync.loadLibrary(destination == Screen.HISTORY, success -> {
            if (isDestroyed() || isFinishing() || screen != destination) return;
            if (success) show(destination);
            else toast("Could not load synced items");
        });
    }

    private final HashMap<String, TextView> downloadStatuses = new HashMap<>();

    private void openDownloads() {
        if (miniBrowser == null) libraryBack = screen;
        show(Screen.DOWNLOADS);
    }

    private Screen downloadsBack() {
        return miniBrowser == null ? libraryBack : Screen.PAGE;
    }

    private void renderDownloads() {
        LinearLayout body = settingsPage("Downloads", downloadsBack());
        downloadStatuses.clear();
        List<WebsiteDownloads.Entry> entries = websiteDownloads.entries();
        if (entries.isEmpty()) body.addView(section("No downloads"));
        for (WebsiteDownloads.Entry entry : entries) {
            LinearLayout row = ui.row();
            row.setMinimumHeight(ui.dp(67));
            row.addView(ui.icon(R.drawable.ic_downloads, accent(), null, null),
                    new LinearLayout.LayoutParams(ui.dp(43), ui.dp(44)));
            LinearLayout text = rowText(entry.name(), entry.status());
            row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
            if (entry.complete()) {
                ui.action(row, Color.TRANSPARENT, 13, () -> websiteDownloads.open(entry));
                row.addView(ui.icon(R.drawable.ic_menu, MUTED, "Options for " + entry.name(),
                        () -> showDownloadOptions(entry)), square(48));
                ui.bindLongClick(row, () -> showDownloadOptions(entry));
            }
            body.addView(row);
            downloadStatuses.put(entry.id(), (TextView) text.getChildAt(1));
        }
    }

    private void showDownloadOptions(WebsiteDownloads.Entry entry) {
        popup(R.drawable.ic_downloads, entry.name())
                .setItems(new String[]{"View in Files", "Delete file"}, (dialog, index) -> {
                    if (index == 0) websiteDownloads.viewInFiles(entry);
                    else popup(R.drawable.ic_trash, "Delete downloaded file?")
                            .setMessage(entry.name())
                            .cancelButton("Cancel")
                            .confirm("Delete", true, () -> websiteDownloads.delete(entry))
                            .show();
                }).cancelButton("Cancel").show();
    }

    private void updateDownloads(boolean rebuild, boolean downloadStarted, PointF origin) {
        updateDownloadIndicator(downloadStarted, origin);
        if (screen != Screen.DOWNLOADS || isDestroyed()) return;
        if (rebuild) show(Screen.DOWNLOADS);
        else for (WebsiteDownloads.Entry entry : websiteDownloads.entries()) {
            TextView status = downloadStatuses.get(entry.id());
            if (status != null) status.setText(entry.status());
        }
    }

    private CharSequence compactDownloadStatus() {
        if (displayedDownload == null || downloadIndicator.getVisibility() != View.VISIBLE) return "";
        return switch (displayedDownload.state()) {
            case ACTIVE -> "Downloading";
            case SAVED -> "Download saved";
            case FAILED -> "Download failed";
        };
    }

    private void updateDownloadIndicator(boolean started, PointF origin) {
        if (downloadIndicator == null || isDestroyed()) return;
        var transfer = websiteDownloads.transfer();
        if (java.util.Objects.equals(transfer, displayedDownload)) return;
        cancelDownloadAbsorption();
        displayedDownload = transfer;
        root.removeCallbacks(hideDownload);
        if (transfer == null) {
            setDownloadVisible(false, false);
            return;
        }
        downloadIndicator.showTransfer(transfer);
        setDownloadVisible(true, started);
        if (started && foreground && screen == Screen.PAGE && ValueAnimator.areAnimatorsEnabled()) {
            OneShotPreDrawListener.add(content, () -> animateDownloadToIndicator(origin));
        }
        if (transfer.state() != WebsiteDownloads.TransferState.ACTIVE) root.postDelayed(hideDownload, 3200);
    }

    private void setDownloadVisible(boolean visible, boolean animate) {
        boolean changed = (downloadIndicator.getVisibility() == View.VISIBLE) != visible;
        downloadIndicator.setVisibility(visible ? View.VISIBLE : View.GONE);
        placeDownloadIndicator();
        if (changed && visible && animate && foreground && downloadShortcut.isShown()
                && ValueAnimator.areAnimatorsEnabled()) {
            downloadShortcut.setScaleX(.7f);
            downloadShortcut.setScaleY(.7f);
            downloadShortcut.setAlpha(.5f);
            downloadShortcut.animate().scaleX(1).scaleY(1).alpha(1).setDuration(240)
                    .setInterpolator(new DecelerateInterpolator()).start();
        }
        if (compactPage()) updateToolbar();
    }

    private void dismissDownloadBubble() {
        if (!foreground || displayedDownload == null
                || displayedDownload.state() != WebsiteDownloads.TransferState.SAVED || !downloadShortcut.isShown()
                || !ValueAnimator.areAnimatorsEnabled()) {
            setDownloadVisible(false, false);
            return;
        }
        downloadShortcut.animate().cancel();
        var absorption = toolbar.getParent() == content && toolbar.isShown() && !barHidden
                && !toolbar.pillBounds().isEmpty()
                ? DownloadMotion.slideBehind(toolbar, downloadShortcut)
                : DownloadMotion.collapse(downloadShortcut);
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

    private void cancelDownloadAbsorption() {
        var absorption = downloadAbsorption;
        downloadAbsorption = null;
        if (absorption != null) absorption.cancel();
    }

    private void placeDownloadIndicator() {
        boolean visible = downloadIndicator.getVisibility() == View.VISIBLE;
        boolean inSidebar = workspaceSidebar.getVisibility() == View.VISIBLE && sidebarDownloads.getParent() != null;
        int color = accent();
        sidebarDownloads.showTransfer(visible ? displayedDownload : null);
        sidebarDownloads.theme(visible ? color : ui.resolve(TEXT));
        downloadIndicator.theme(color);
        downloadShortcut.setVisibility(screen == Screen.PAGE && fullscreenSession == null && visible && !inSidebar
                ? View.VISIBLE : View.GONE);
    }

    private void positionDownloadShortcut(int gravity, int clearance, int sideMargin) {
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
        if (!foreground || screen != Screen.PAGE || downloadIndicator.getVisibility() != View.VISIBLE) return;
        boolean inSidebar = sidebarDownloads.isShown();
        View destination = inSidebar ? sidebarDownloads : downloadShortcut;
        if (!destination.isShown()) return;
        var paper = ui.icon(R.drawable.ic_downloads, accent(), null, null);
        paper.setBackground(backdrop());
        paper.setOutlineProvider(downloadShortcut.getOutlineProvider());
        paper.setClipToOutline(true);
        paper.setElevation(ui.dp(inSidebar ? 16 : 12));
        DownloadMotion.fly(inSidebar ? workspaceViewport : content, toolbar, destination, paper,
                ui.dp(inSidebar ? 32 : 42), tap, ui, this::landDownloadIcon);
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

    private void openRecentlyClosed(Space space) {
        if (privateSpace != null || currentSpace() != space || spaceLocks.requiresUnlock(space)) return;
        if (screen != Screen.HISTORY) libraryBack = screen;
        show(Screen.RECENTLY_CLOSED);
    }

    private void renderRecentlyClosed(Space space) {
        LinearLayout body = settingsPage("Recently closed tabs", Screen.HISTORY);
        if (space.recentlyClosed.isEmpty()) {
            body.addView(section("No recently closed tabs"));
            return;
        }
        for (Shortcut page : space.recentlyClosed) {
            String host = Uri.parse(page.url()).getHost();
            body.addView(settingRow(R.drawable.ic_history, page.title(),
                    host == null ? store.containerName(page.containerId())
                            : host + " · " + store.containerName(page.containerId()), () -> {
                if (currentSpace() != space || spaceLocks.requiresUnlock(space)
                        || !space.recentlyClosed.contains(page)) return;
                Tab tab = restoreTab(space, page);
                if (tab == null) return;
                space.recentlyClosed.remove(page);
                select(tab);
                show(Screen.PAGE);
                snapshotTabs();
                scheduleChanges();
            }));
        }
    }

    private void openSavedPasswords() {
        libraryBack = screen;
        hideKeyboard();
        show(Screen.PASSWORDS);
    }

    private void renderSavedPasswords() {
        LinearLayout body = settingsPage("Saved passwords", libraryBack);
        if (!sync.getPasswordsEnabled()) {
            body.addView(settingRow(R.drawable.ic_sync, "Set up password sync", null, () -> show(Screen.SYNC)));
            return;
        }
        body.addView(section("Loading saved passwords…"));
        sync.listSavedLogins(entries -> {
            if (isFinishing() || !body.isAttachedToWindow()) return;
            body.removeAllViews();
            addPasswordAction(body);
            if (entries == null) {
                body.addView(settingRow(R.drawable.ic_refresh, "Could not load saved passwords",
                        "Try again", () -> show(Screen.PASSWORDS)));
            } else if (entries.isEmpty()) {
                body.addView(section("No saved passwords yet"));
            } else {
                addSavedPasswordSearch(body, entries);
            }
        });
    }

    private void addSavedPasswordSearch(LinearLayout body, List<MozillaSync.SavedLogin> entries) {
        LinearLayout search = ui.row();
        search.setBackground(ui.pillSurface(TILE));
        search.addView(ui.icon(R.drawable.ic_search, MUTED, null, null),
                new LinearLayout.LayoutParams(ui.dp(42), ui.dp(48)));
        EditText query = new EditText(this);
        query.setHint("Search sites or usernames");
        query.setSingleLine();
        query.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        query.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        if (Build.VERSION.SDK_INT >= 29) query.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO);
        query.setSaveEnabled(false);
        query.setTextColor(ui.resolve(TEXT));
        query.setHintTextColor(ui.resolve(MUTED));
        query.setTextSize(15);
        query.setBackground(null);
        query.setPaddingRelative(0, 0, ui.dp(12), 0);
        search.addView(query, new LinearLayout.LayoutParams(0, ui.dp(48), 1));
        LinearLayout.LayoutParams row = new LinearLayout.LayoutParams(-1, -2);
        row.setMargins(ui.dp(16), 0, ui.dp(16), ui.dp(8));
        chromePage.addView(search, chromePage.getChildCount() - 1, row);
        query.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            hideKeyboard();
            return true;
        });
        query.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                String term = value.toString().trim().toLowerCase(Locale.ROOT);
                List<MozillaSync.SavedLogin> matches = term.isEmpty() ? entries : entries.stream()
                        .filter(entry -> entry.getOrigin().toLowerCase(Locale.ROOT).contains(term)
                                || entry.getUsername().toLowerCase(Locale.ROOT).contains(term))
                        .collect(java.util.stream.Collectors.toList());
                body.removeAllViews();
                ((ScrollView) body.getParent()).scrollTo(0, 0);
                addPasswordAction(body);
                if (matches.isEmpty()) body.addView(section("No matching passwords"));
                else appendSavedPasswords(body, matches, 0);
            }
            @Override public void afterTextChanged(android.text.Editable value) {}
        });
        appendSavedPasswords(body, entries, 0);
    }

    private void addPasswordAction(LinearLayout body) {
        body.addView(settingRow(R.drawable.ic_plus, "Add password", null, () -> {
            hideKeyboard();
            editSavedPassword(body, null, null);
        }));
    }

    private void appendSavedPasswords(LinearLayout body, List<MozillaSync.SavedLogin> entries, int offset) {
        int end = Math.min(offset + 40, entries.size());
        for (var entry : entries.subList(offset, end)) {
            String username = entry.getUsername().isEmpty() ? "No username" : entry.getUsername();
            String detail = entry.getRealm() == null ? username : username + " · " + entry.getRealm();
            body.addView(settingRow(R.drawable.ic_lock, entry.getOrigin(), detail,
                    () -> unlockSavedPassword(body, entry), ui.icon(R.drawable.ic_eye, MUTED, null, null)));
        }
        if (end < entries.size()) body.addView(settingRow(R.drawable.ic_next, "Show more", null, () -> {
            body.removeViewAt(body.getChildCount() - 1);
            appendSavedPasswords(body, entries, end);
        }));
    }

    private void unlockSavedPassword(LinearLayout body, MozillaSync.SavedLogin entry) {
        if (pendingPasswordUnlock != null || !sync.getPasswordsEnabled()) return;
        hideKeyboard();
        passwordRevealGeneration++;
        confirmPasswordDeviceCredential("Show saved password", "Confirm your screen lock to view this password.",
                verified -> { if (verified) revealSavedPassword(body, entry); });
    }

    @SuppressWarnings("deprecation") // Device credential confirmation also supports older Android releases.
    private void confirmPasswordDeviceCredential(String title, String description, Consumer<Boolean> done) {
        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        Intent unlock = keyguard == null ? null : keyguard.createConfirmDeviceCredentialIntent(title, description);
        if (unlock == null) {
            toast("Set an Android screen lock to use saved passwords");
            done.accept(false);
            return;
        }
        pendingPasswordUnlock = done;
        try {
            passwordUnlock.launch(unlock);
        } catch (ActivityNotFoundException unavailable) {
            pendingPasswordUnlock = null;
            toast("Could not open Android screen lock confirmation");
            done.accept(false);
        }
    }

    private void authenticatePasswordFill(CancellationSignal cancel, Consumer<Boolean> done) {
        authenticateFormFill(cancel, "Unlock password autofill", done);
    }

    private void authenticateFormFill(CancellationSignal cancel, String title, Consumer<Boolean> done) {
        if (pendingPasswordUnlock != null) {
            done.accept(false);
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            int allowed = BiometricManager.Authenticators.BIOMETRIC_STRONG
                    | BiometricManager.Authenticators.DEVICE_CREDENTIAL;
            BiometricManager biometrics = getSystemService(BiometricManager.class);
            if (biometrics != null && biometrics.canAuthenticate(allowed) == BiometricManager.BIOMETRIC_SUCCESS) {
                new BiometricPrompt.Builder(this).setTitle(title).setAllowedAuthenticators(allowed).build()
                        .authenticate(cancel, getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
                            @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                                done.accept(true);
                            }
                            @Override public void onAuthenticationError(int code, CharSequence message) {
                                done.accept(false);
                            }
                        });
                return;
            }
        }
        confirmPasswordDeviceCredential(title, "Confirm your Android screen lock to continue.", done);
    }

    private void revealSavedPassword(LinearLayout body, MozillaSync.SavedLogin entry) {
        if (!body.isAttachedToWindow() || isFinishing()) return;
        int generation = passwordRevealGeneration;
        sync.readSavedPassword(entry.getId(), password -> {
            if (!foreground || isFinishing() || !body.isAttachedToWindow()
                    || generation != passwordRevealGeneration) return;
            if (password == null) {
                toast("Could not load this password");
                return;
            }
            SereneDialog dialog = trackPanel(new SereneDialog(this, ui, accent(), backdrop(),
                    true, R.drawable.ic_lock, entry.getOrigin()));
            excludePasswordContent(dialog);
            if (!entry.getUsername().isEmpty()) dialog.setMessage("Username\n" + entry.getUsername());
            dialog.body.addView(section("Password"));
            TextView secret = ui.text(password, 17, TEXT);
            secret.setTypeface(android.graphics.Typeface.MONOSPACE);
            secret.setTextDirection(View.TEXT_DIRECTION_LTR);
            secret.setSaveEnabled(false);
            secret.setPadding(ui.dp(5), 0, ui.dp(5), ui.dp(5));
            dialog.body.addView(secret);
            dialog.onClose(() -> secret.setText(null));
            dialog.cancelButton("Done")
                    .secondaryButton("Copy", () -> {
                        copySavedPassword(this, password);
                        if (Build.VERSION.SDK_INT < 33) toast("Password copied");
                    })
                    .confirm("Edit", false, () -> editSavedPassword(body, entry, password)).show();
        });
    }

    static void copySavedPassword(Context context, String password) {
        ClipData clip = ClipData.newPlainText("Password", password);
        android.os.PersistableBundle extras = new android.os.PersistableBundle();
        extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
        clip.getDescription().setExtras(extras);
        context.getSystemService(ClipboardManager.class).setPrimaryClip(clip);
    }

    private void editSavedPassword(LinearLayout body, MozillaSync.SavedLogin entry, String previousPassword) {
        if (!foreground || isFinishing() || !body.isAttachedToWindow() || !sync.getPasswordsEnabled()) return;
        boolean adding = entry == null;
        SereneDialog dialog = trackPanel(new SereneDialog(this, ui, accent(), backdrop(),
                true, R.drawable.ic_lock, adding ? "Add password" : "Edit password"));
        excludePasswordContent(dialog);
        EditText website = adding ? passwordEditorField(dialog, "Website", "", InputType.TYPE_TEXT_VARIATION_URI) : null;
        if (adding) website.setHint("https://example.com");
        else dialog.setMessage(entry.getOrigin());
        EditText username = passwordEditorField(dialog, "Username", adding ? "" : entry.getUsername(),
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        EditText password = passwordEditorField(dialog, "Password", adding ? "" : previousPassword,
                InputType.TYPE_TEXT_VARIATION_PASSWORD);
        dialog.onClose(() -> password.setText(null));
        dialog.cancelButton("Cancel");
        dialog.submitButton("Save", () -> {
            String origin = adding ? LoginPrompts.httpsOrigin(website.getText().toString().trim()) : entry.getOrigin();
            if (origin == null) {
                website.setError("Enter an HTTPS website");
                website.requestFocus();
                return;
            }
            String user = username.getText().toString();
            String secret = password.getText().toString();
            if (secret.isEmpty()) {
                password.setError("Enter a password");
                password.requestFocus();
                return;
            }
            if (!adding && user.equals(entry.getUsername()) && secret.equals(previousPassword)) {
                dialog.dismiss();
                return;
            }
            dialog.setSubmitEnabled(false);
            Consumer<String> saved = error -> {
                if (isDestroyed() || isFinishing()) return;
                if (error == null) {
                    if (sheet == dialog) dismissSheet();
                    scheduleChanges();
                    if (body.isAttachedToWindow() && sheet == null) show(Screen.PASSWORDS);
                    toast("Password saved");
                } else if (dialog.isShowing()) {
                    dialog.setSubmitEnabled(true);
                    toast(error);
                }
            };
            if (adding) sync.addSavedLogin(origin, user, secret, saved);
            else sync.updateSavedLogin(entry, previousPassword, user, secret, saved);
        });
        dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        dialog.show();
    }

    private void excludePasswordContent(SereneDialog dialog) {
        dialog.body.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        if (Build.VERSION.SDK_INT >= 29) {
            dialog.body.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
        }
    }

    private EditText passwordEditorField(SereneDialog dialog, String label, String value, int inputType) {
        TextView heading = section(label);
        EditText field = new EditText(dialog.getContext());
        field.setId(View.generateViewId());
        heading.setLabelFor(field.getId());
        field.setSingleLine();
        field.setInputType(InputType.TYPE_CLASS_TEXT | inputType);
        field.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        field.setSaveEnabled(false);
        field.setTextSize(16);
        field.setTextColor(ui.resolve(TEXT));
        field.setHintTextColor(ui.resolve(MUTED));
        field.setBackground(ui.surface(TILE, 12));
        field.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        field.setText(value);
        dialog.body.addView(heading);
        dialog.body.addView(field);
        return field;
    }

    private void renderLibrary(boolean history) {
        LinearLayout body = settingsPage(history ? "History" : "Bookmarks", libraryBack);
        Space active = currentSpace();
        if (history && privateSpace == null && !spaceLocks.requiresUnlock(active)) {
            body.addView(settingRow(R.drawable.ic_tabs, "Recently closed tabs", null,
                    () -> openRecentlyClosed(active)));
        }
        ArrayList<Shortcut> items = history ? store.history : store.bookmarks;
        var remote = history ? sync.getHistory() : sync.getBookmarks();
        if (history && (!items.isEmpty() || !remote.isEmpty()
                || store.spaces.stream().anyMatch(space -> !space.recentlyClosed.isEmpty()))) {
            body.addView(settingRow(R.drawable.ic_close, "Clear history", null, () ->
                    popup(R.drawable.ic_history, "Clear browsing history?")
                            .setMessage(sync.getHistoryEnabled() ? "Also clear synced history. This may remove visits on other devices." : "Clear local history on this phone.")
                            .cancelButton("Cancel").confirm("Clear", true, () -> {
                                items.clear();
                                store.clearRecentlyClosed();
                                sync.forget(null, this::libraryChanged);
                                saveAndRefresh();
                            }).show()));
        }
        if (items.isEmpty() && remote.isEmpty()) body.addView(section(history ? "No recent pages" : "No saved bookmarks"));
        if (!remote.isEmpty()) {
            var localIds = new java.util.HashSet<String>();
            for (Shortcut item : items) localIds.add(history ? item.url() : item.id());
            var entries = new ArrayList<MozillaSync.LibraryItem>();
            for (var item : remote) {
                if (!localIds.contains(history ? item.getUrl() : item.getMobileId())) entries.add(item);
            }
            if (!entries.isEmpty()) {
                body.addView(section(history ? "Other devices" : "Synced bookmarks"));
                LinearLayout results = ui.column();
                body.addView(results);
                appendSyncedItems(results, history, entries, 0);
                if (!items.isEmpty()) body.addView(section("On this phone"));
            }
        }
        for (Shortcut item : items) {
            LinearLayout row = settingRow(history ? R.drawable.ic_history : R.drawable.ic_bookmark,
                    item.title(), Uri.parse(item.url()).getHost() + "  ·  " + store.containerName(item.containerId()),
                    () -> openShortcut(item));
            ui.bindLongClick(row, () -> {
                if (history) removeShortcut(items, item, sync.getHistoryEnabled()
                        ? "Remove this URL from synced history?" : "Remove from history");
                else editShortcut(items, item);
            });
            body.addView(row);
        }
    }

    private void appendSyncedItems(LinearLayout body, boolean history,
                                   java.util.List<MozillaSync.LibraryItem> entries, int offset) {
        int end = Math.min(offset + 40, entries.size());
        for (var item : entries.subList(offset, end)) {
            String host = Uri.parse(item.getUrl()).getHost();
            LinearLayout row = settingRow(history ? R.drawable.ic_history : R.drawable.ic_bookmark,
                    item.getTitle(), history ? host : host + "  ·  " + item.getFolder(),
                    () -> openShortcut(new Shortcut(item.getTitle(), item.getUrl(), store.active.containerId)));
            ui.bindLongClick(row, () -> {
                var dialog = popup(history ? R.drawable.ic_history : R.drawable.ic_bookmark, item.getTitle()).cancelButton("Cancel");
                if (history) dialog.setMessage("Remove this URL from synced history?")
                        .confirm("Remove", true, () -> sync.forget(item.getUrl(), this::libraryChanged));
                else dialog.setItems(new String[]{"Rename", "Remove from synced devices"}, (d, which) -> {
                    if (which == 0) askName("Rename bookmark", item.getTitle(),
                            name -> sync.editBookmark(item.getGuid(), name, this::libraryChanged));
                    else popup(R.drawable.ic_trash, "Remove bookmark from synced devices?")
                            .setMessage(item.getUrl()).cancelButton("Cancel")
                            .confirm("Remove", true, () ->
                                    sync.editBookmark(item.getGuid(), null, this::libraryChanged)).show();
                });
                dialog.show();
            });
            body.addView(row);
        }
        if (end < entries.size()) body.addView(settingRow(R.drawable.ic_next, "Show more", null, () -> {
            body.removeViewAt(body.getChildCount() - 1);
            appendSyncedItems(body, history, entries, end);
        }));
    }

    private void libraryChanged(boolean success) {
        if (isDestroyed() || isFinishing()) return;
        if (success) scheduleChanges();
        else toast("Could not update synced library");
        if (screen == Screen.HISTORY || screen == Screen.BOOKMARKS) show(screen);
    }

    private void toggleLibrary(boolean history) {
        if (sync.getBusy()) { toast("Wait for sync to finish"); return; }
        boolean enable = !(history ? sync.getHistoryEnabled() : sync.getBookmarksEnabled());
        String type = history ? "history" : "bookmarks";
        String message = history
                ? "Share new visits from regular Spaces while Remember history is on. Show recent visits from other devices. Earlier local history stays on this phone."
                : "Copy this phone’s bookmarks to Mobile Bookmarks and show bookmarks from other devices. Renames and removals sync across devices.";
        popup(R.drawable.ic_sync, enable ? "Sync " + type + " with Mozilla?" : "Pause " + type + " sync?")
                .setMessage(enable ? message : "Hide synced items and stop sharing changes. Synced data stays on this phone until sign-out.")
                .cancelButton("Cancel")
                .confirm(enable ? "Enable and sync" : "Pause", false, () ->
                        sync.setLibrary(history, enable, error -> {
                            if (isDestroyed() || isFinishing()) return;
                            if (error == null && enable) syncNow();
                            else syncFinished(error);
                        })).show();
    }

    private void configureAutofill() {
        runtime.getSettings().setLoginAutofillEnabled(false);
        runtime.getSettings().setCreditCardSecurityCodeEnabled(false);
        runtime.setAutocompleteStorageDelegate(sync.getPasswordsEnabled() || sync.getAddressesEnabled()
                || prefs.enabled("cardAutofill", false) ? formPrompts : null);
    }

    private void toggleAddresses() {
        if (sync.getBusy()) { toast("Wait for sync to finish"); return; }
        boolean enable = !sync.getAddressesEnabled();
        popup(R.drawable.ic_home, enable ? "Sync addresses with Mozilla?" : "Turn off address sync?")
                .setMessage(enable
                        ? "Store contact and shipping details on this phone. Choose an address to fill on supported HTTPS forms or confirm saving one to Mozilla Sync."
                        : "Remove saved addresses from this phone, including unsynced changes. Other devices keep their addresses.")
                .cancelButton("Cancel")
                .confirm(enable ? "Enable and sync" : "Turn off", !enable, () ->
                        sync.setAddresses(enable, error -> autofillChanged(enable, error))).show();
    }

    private void autofillChanged(boolean enable, String error) {
        if (isDestroyed() || isFinishing()) return;
        configureAutofill();
        if (error == null && enable) syncNow();
        else syncFinished(error);
    }

    private void togglePasswords() {
        if (sync.getBusy()) { toast("Wait for sync to finish"); return; }
        boolean enable = !sync.getPasswordsEnabled();
        popup(R.drawable.ic_lock, enable ? "Sync passwords with Mozilla?" : "Turn off password sync?")
                .setMessage(enable
                        ? "Save an encrypted copy on this phone. Choose a login on matching HTTPS pages in regular Spaces. Passwords you choose to save also sync to your other devices."
                        : "Remove saved passwords from this phone, including any unsynced changes. Passwords on other devices stay intact.")
                .cancelButton("Cancel")
                .confirm(enable ? "Enable and sync" : "Turn off", !enable, () ->
                        sync.setPasswords(enable, error -> autofillChanged(enable, error))).show();
    }

    private void renderSync(SettingsRows rows) {
        LinearLayout body = rows.body;
        boolean connected = sync.getConnected();
        rows.section("Mozilla account");
        if (!connected) {
            if (body != null) {
                TextView detail = ui.text("Use the same Mozilla account as desktop Zen. Sign-in uses Firefox "
                        + "for Android’s public client, so Mozilla may show that name. This is an unofficial build. "
                        + "Sign-in enables sync for tabs, Spaces, bookmarks, history, passwords, and addresses.", 15, MUTED);
                detail.setLineSpacing(ui.dp(4), 1f);
                detail.setPadding(ui.dp(6), ui.dp(5), ui.dp(6), ui.dp(20));
                body.addView(detail);
            }
            rows.add(R.drawable.ic_sync, "Sign in with Mozilla", "Mozilla account", () -> {
                TextView signIn = ui.title(sync.getBusy() ? "Connecting…" : "Sign in with Mozilla", 16);
                signIn.setTextColor(ui.resolve(PANEL));
                signIn.setGravity(Gravity.CENTER);
                ui.action(signIn, accent(), 16, this::startSignIn);
                signIn.setEnabled(!sync.getBusy());
                signIn.setLayoutParams(new LinearLayout.LayoutParams(-1, ui.dp(54)));
                return signIn;
            });
            rows.row(R.drawable.ic_laptop, "Pair with desktop Zen",
                    "Open firefox.com/pair on desktop and scan its QR code", this::scanCode);
        } else {
            String last = sync.getLastSync() == 0 ? "Ready to sync" :
                    "Last synced " + android.text.format.DateUtils.getRelativeTimeSpanString(sync.getLastSync());
            rows.add(R.drawable.ic_sync, "Sync now", null,
                    () -> settingRow(R.drawable.ic_sync, sync.getBusy() ? "Syncing…" : "Sync now", last, this::syncNow));
            rows.add(R.drawable.ic_sync, "Automatic sync", null, () -> {
                android.widget.Switch auto = new android.widget.Switch(this);
                auto.setText("Automatic sync");
                auto.setTextColor(ui.resolve(TEXT));
                auto.setTextSize(15);
                auto.setPadding(ui.dp(10), 0, ui.dp(8), 0);
                auto.setChecked(sync.getAutomatic());
                auto.setOnCheckedChangeListener((button, on) -> {
                    ui.haptics.play(button);
                    sync.setAutomatic(on);
                    scheduleSync(1000L);
                });
                auto.setLayoutParams(new LinearLayout.LayoutParams(-1, ui.dp(50)));
                return auto;
            });
            rows.row(R.drawable.ic_close, "Sign out", null, () ->
                    popup(R.drawable.ic_sync, "Disconnect this device?")
                            .setMessage("Remove synced data and encrypted passwords from this phone, including unsynced changes. Local bookmarks, history and Spaces stay here.")
                            .cancelButton("Cancel").confirm("Sign out", true, () ->
                                    sync.disconnect(error -> {
                                        if (!isDestroyed()) configureAutofill();
                                        syncFinished(error);
                                    })).show());
        }
        if (connected) {
            rows.section("Sync data");
            rows.add(R.drawable.ic_lock, "Passwords", null,
                    () -> settingRow(R.drawable.ic_lock, "Passwords", sync.getPasswordsStatus(),
                            this::togglePasswords, switchIndicator(sync.getPasswordsEnabled())));
            rows.add(R.drawable.ic_home, "Addresses", null,
                    () -> settingRow(R.drawable.ic_home, "Addresses", sync.getAddressesStatus(),
                            this::toggleAddresses, switchIndicator(sync.getAddressesEnabled())));
            rows.add(R.drawable.ic_bookmark, "Bookmarks", null,
                    () -> settingRow(R.drawable.ic_bookmark, "Bookmarks", sync.libraryStatus(false),
                            () -> toggleLibrary(false), switchIndicator(sync.getBookmarksEnabled())));
            rows.add(R.drawable.ic_history, "History", null,
                    () -> settingRow(R.drawable.ic_history, "History", sync.libraryStatus(true),
                            () -> toggleLibrary(true), switchIndicator(sync.getHistoryEnabled())));
        }
        rows.section("Zen Spaces");
        String tabs = "Keep open tabs in their original Spaces across devices.";
        rows.add(R.drawable.ic_tabs, "Include ordinary tabs", tabs,
                () -> settingRow(R.drawable.ic_tabs, "Include ordinary tabs", tabs, () -> {
                    if (sync.getBusy()) { toast("Wait for sync to finish"); return; }
                    boolean enabled = store.syncSpaceTabs();
                    popup(R.drawable.ic_tabs, enabled ? "Pause tab layout sync?" : "Sync tabs in their Spaces?")
                            .setMessage(enabled
                                    ? "Stop importing and publishing ordinary tabs through Space layouts. Existing tabs stay on both devices."
                                    : "Opening, moving, reordering and closing ordinary tabs will sync across devices. Private tabs are never included.")
                            .cancelButton("Cancel").confirm(enabled ? "Pause" : "Enable", false, () -> {
                                store.syncSpaceTabs(!enabled);
                                scheduleChanges();
                                show(Screen.SYNC);
                            }).show();
                }, switchIndicator(store.syncSpaceTabs())));
        if (body == null) return;
        if (connected) {
            String desktopUid = sync.getDesktopUid();
            for (Space space : store.spaces) {
                if (desktopUid == null || !DesktopSpaces.linked(store, space.id, desktopUid)) continue;
                body.addView(settingRow(spaceImage(space, accent()), space.name,
                        store.essentialsFor(space.containerId).size() + " Essentials  ·  " + space.pins.size() + " pinned",
                        () -> switchSpace(space), ui.icon(R.drawable.ic_next, MUTED, null, null)));
            }
        }
        if (!sync.getReceived().isEmpty()) rows.section("Sent to this device");
        for (MozillaSync.Page page : sync.getReceived()) {
            if (isWebUrl(page.getUrl())) body.addView(settingRow(R.drawable.ic_laptop, page.getTitle(), page.getDevice(),
                    () -> {
                        sync.dismiss(page);
                        openShortcut(new Shortcut(page.getTitle(), page.getUrl(), store.active.containerId));
                    }));
        }

    }

    private void startSignIn() {
        startSignIn(null);
    }

    private void scanCode() {
        if (sync.getBusy() || sync.getConnected()) return;
        var options = new GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build();
        GmsBarcodeScanning.getClient(this, options).startScan()
                .addOnSuccessListener(this, result -> {
                    if (screen != Screen.SYNC || sync.getConnected()) return;
                    String url = result.getRawValue();
                    if (AccountLogin.pairingLink(url)) startSignIn(url);
                    else toast("Scan a Mozilla pairing code from firefox.com/pair");
                })
                .addOnFailureListener(this, error -> toast("Scanner unavailable. Try signing in with email."));
    }

    private void startSignIn(String pairing) {
        if (sync.getBusy() || sync.getConnected()) return;
        Consumer<String> open = url -> {
            if (screen != Screen.SYNC || isDestroyed() || isFinishing()) return;
            login = new AccountLogin(this, runtime, sync, pairing != null, () -> {
                if (isDestroyed() || isFinishing()) return;
                show(Screen.SYNC);
                if (sync.getConnected()) {
                    configureAutofill();
                    syncNow();
                }
            },
                    pairing == null ? this::startSignIn : this::scanCode);
            login.open(url);
        };
        if (pairing != null && Uri.parse("https://accounts.firefox.com/?" +
                Uri.parse(pairing).getEncodedFragment()).getQueryParameter("v") != null) {
            open.accept(Uri.parse(pairing).buildUpon().appendQueryParameter("embed", "customtab").build().toString());
            return;
        }
        sync.begin(pairing, open, this::syncFinished);
        show(Screen.SYNC);
    }

    private void syncNow() {
        syncNow(false);
    }

    private void syncNow(boolean spacesOnly) {
        syncNow(spacesOnly, false);
    }

    private void syncNow(boolean spacesOnly, boolean automatic) {
        if (sync.getBusy()) return;
        if (!spacesOnly) {
            root.removeCallbacks(automaticSync);
            changesPending = false;
        }
        snapshotTabs();
        ArrayList<MozillaSync.Page> pages = new ArrayList<>();
        for (Space space : store.spaces) {
            for (Shortcut page : space.pages) {
                if (SyncLibrary.Companion.webUrl(page.url())) pages.add(new MozillaSync.Page(page.title(), page.url(), ""));
            }
        }
        try {
            String uid = sync.getDesktopUid();
            var sentLayout = uid == null ? null : DesktopLayoutSync.capture(store, uid);
            String baseline = uid == null ? "[]" : store.desktopBaseline(uid);
            var mobile = new ArrayList<>(store.bookmarks);
            sync.sync(pages, mobile, sentLayout, baseline, spacesOnly, automatic, error -> {
                if (isDestroyed() || isFinishing()) return;
                if (!spacesOnly && sync.getBookmarksEnabled() && sync.getBookmarksRefreshed()) {
                    if (SyncedBookmarks.merge(store.bookmarks, mobile, sync.getBookmarks(), sync.getRemovedBookmarks()))
                        store.save();
                }
                if (screen == Screen.HISTORY || screen == Screen.BOOKMARKS) show(screen);
                if (sync.getDesktopRecords() != null && sync.getDesktopAccount() != null) {
                    try {
                        snapshotTabs();
                        String account = sync.getDesktopAccount();
                        String records = sync.getDesktopRecords();
                        var currentLayout = DesktopLayoutSync.capture(store, account);
                        boolean sameAccount = sentLayout != null && account.equals(sentLayout.account());
                        var aliases = DesktopLayoutSync.syncedIds(currentLayout, records);
                        if (sameAccount && !sentLayout.matches(currentLayout)) {
                            var acknowledged = new org.json.JSONArray(sync.getDesktopAcknowledged());
                            store.acknowledgeDesktop(account, acknowledged,
                                    DesktopLayoutSync.syncedIds(sentLayout, records).values());
                            scheduleChanges();
                            syncFinished(automatic ? null : error);
                            return;
                        }
                        Space previous = store.active;
                        int count = DesktopSpaces.merge(store, records, account, aliases);
                        reconcileLiveFolderOwnership();
                        liveFolders.reconcile();
                        var imported = DesktopLayoutSync.capture(store, account);
                        store.acknowledgeDesktop(account, DesktopLayoutSync.baseline(imported, records), aliases.values());
                        if (!sameAccount) scheduleChanges();
                        siteIcons.importIcons(records, account, aliases);
                        reconcileSyncedSessions();
                        routingPorts.forEach(this::updateRoutingPort);
                        if (previous != store.active && privateSpace == null) restoreSpace();
                        for (String id : new ArrayList<>(sessions.keySet())) {
                            if ((privateSpace != null && id.equals(privateSpace.id)) || store.spaces.stream().anyMatch(s -> s.id.equals(id))) continue;
                            SpaceTabs owner = sessions.remove(id);
                            for (Tab tab : owner.tabs) releaseTab(tab);
                            owner.tabs.clear();
                        }
                        sync.merged(count);
                        if (screen == Screen.SPACE && !address.hasFocus()) show(screen);
                        if (screen == Screen.PAGE && privateSpace == null) {
                            updateWorkspaceSidebar();
                            if (toolbar.getParent() == content) toolbar.setBackground(backdrop());
                            addressIcon.setColorFilter(accent());
                        }
                        if (!automatic && error == null) toast("Synced " + count + (count == 1 ? " Space" : " Spaces"));
                    } catch (org.json.JSONException invalid) {
                        sync.merged(0);
                        if (!automatic) toast("Could not read desktop Spaces");
                    }
                }
                if (error != null) changesPending = true;
                syncFinished(automatic ? null : error);
            });
        } catch (org.json.JSONException invalid) {
            syncFinished("Could not prepare Spaces");
            return;
        }
        if (screen == Screen.SYNC) show(screen);
    }

    private void setHomeSyncPull(float progress) {
        homeSyncOutline.setSyncPullProgress(progress);
        searchLoadOutline.setSyncPullProgress(toolbar.getParent() == sidebarAddress ? progress : 0);
    }

    private void syncFinished(String error) {
        if (isDestroyed() || isFinishing()) return;
        if (homeSyncRefreshing) {
            homeSyncRefreshing = false;
            setHomeSyncPull(0);
            homeSyncOutline.pulseRefresh();
            if (toolbar.getParent() == sidebarAddress) searchLoadOutline.pulseRefresh();
        }
        if (error != null) toast(error);
        if (screen == Screen.SYNC) show(screen);
    }

    private void addSendTargets(SereneSheet menu, Tab tab) {
        var devices = sync.getTargets();
        if (devices.isEmpty()) {
            menu.message(sync.getConnected() ? "No synced devices found." : "Connect Mozilla Sync to send tabs.");
            menu.row(R.drawable.ic_sync, "Open Sync settings", true, this::openSync);
            return;
        }
        for (var device : devices) {
            menu.row(R.drawable.ic_send, device.getName(), true, () -> sync.send(device.getId(),
                    tabTitle(tab), tab.url, error -> toast(error == null ? "Tab sent" : error)));
        }
    }

    private void toast(String message) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show();
    }

    private void renderSpaceRouting(SettingsRows rows) {
        rows.row(R.drawable.ic_globe, "Unmatched external links", routingName(store.routing.external),
                () -> chooseRoutingSpace("Unmatched external links", id -> {
                    store.routing.external = id;
                    saveRouting();
                }));
        if (rows.body != null) {
            TextView description = ui.text("First matching rule wins.", 14, MUTED);
            description.setPadding(ui.dp(6), ui.dp(14), ui.dp(6), ui.dp(8));
            rows.body.addView(description);
            for (int i = 0; i < store.routing.rules.size(); i++) {
                SpaceRouting.Rule rule = store.routing.rules.get(i);
                var row = settingRow(R.drawable.ic_space, rule.reference(),
                        rule.match().label + " · " + routingName(rule.destination()), () -> openRoutingRule(rule), null);
                if (i > 0) {
                    var up = ui.icon(R.drawable.ic_down, MUTED, "Move " + rule.reference() + " up",
                            () -> moveRoutingRule(rule, -1));
                    up.setRotation(180);
                    row.addView(up, square(48));
                }
                if (i + 1 < store.routing.rules.size()) {
                    row.addView(ui.icon(R.drawable.ic_down, MUTED, "Move " + rule.reference() + " down",
                            () -> moveRoutingRule(rule, 1)), square(48));
                }
                rows.body.addView(row);
            }
        }
        rows.link(R.drawable.ic_plus, "Add rule", null, () -> openRoutingRule(null));
    }

    private String routingName(String id) {
        Space space = spaceById(id);
        return space == null ? "Current Space" : space.name;
    }

    private void chooseRoutingSpace(String title, Consumer<String> choice) {
        List<Space> spaces = new ArrayList<>(store.spaces);
        ArrayList<String> names = new ArrayList<>();
        names.add("Current Space");
        for (Space space : spaces) names.add(space.name);
        popup(R.drawable.ic_space, title).setItems(names.toArray(String[]::new), (dialog, index) -> {
            if (index == 0) choice.accept(SpaceRouting.CURRENT);
            else if (store.spaces.contains(spaces.get(index - 1))) choice.accept(spaces.get(index - 1).id);
        }).show();
    }

    private void moveRoutingRule(SpaceRouting.Rule rule, int direction) {
        int index = store.routing.rules.indexOf(rule);
        int next = index + direction;
        if (index < 0 || next < 0 || next >= store.routing.rules.size()) return;
        java.util.Collections.swap(store.routing.rules, index, next);
        saveRouting();
    }

    private void openRoutingRule(SpaceRouting.Rule rule) {
        settingsRoutingRule = rule;
        show(Screen.ROUTING_RULE);
    }

    private void renderRoutingRule(SpaceRouting.Rule rule) {
        LinearLayout body = settingsPage(rule == null ? "Add rule" : "Edit rule", Screen.ROUTING);
        var matches = SpaceRouting.Match.values();
        String[] matchLabels = java.util.Arrays.stream(matches).map(match -> match.label).toArray(String[]::new);
        IntSupplier match = settingsPicker(body, R.drawable.ic_globe, "Match URL", matchLabels,
                rule == null ? SpaceRouting.Match.CONTAINS.ordinal() : rule.match().ordinal(), "");
        EditText reference = settingsField(body, "Match value", rule == null ? "" : rule.reference(),
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        List<String> destinations = new ArrayList<>();
        destinations.add(SpaceRouting.CURRENT);
        for (Space space : store.spaces) destinations.add(space.id);
        String[] names = destinations.stream().map(this::routingName).toArray(String[]::new);
        int selected = rule == null ? 0 : Math.max(0, destinations.indexOf(rule.destination()));
        IntSupplier destination = settingsPicker(body, R.drawable.ic_space, "Open in Space", names, selected, "");
        body.addView(settingRow(R.drawable.ic_check, "Save rule", null, () -> {
            if (rule != null && !store.routing.rules.contains(rule)) {
                toast("This rule is no longer available");
                show(Screen.ROUTING);
                return;
            }
            String value = reference.getText().toString().trim();
            if (value.isEmpty()) {
                reference.setError("Enter a match value");
                reference.requestFocus();
                return;
            }
            String target = destinations.get(destination.getAsInt());
            if (!SpaceRouting.CURRENT.equals(target) && spaceById(target) == null) {
                toast("The selected Space is no longer available");
                return;
            }
            try {
                store.routing.put(rule, value, matches[match.getAsInt()], target);
                saveRouting();
            } catch (java.util.regex.PatternSyntaxException invalid) {
                reference.setError("Enter a valid regular expression");
                reference.requestFocus();
            }
        }, null));
        if (rule != null) {
            addDivider(body, 8);
            body.addView(settingRow(R.drawable.ic_trash, "Remove rule", null, () -> {
                store.routing.rules.remove(rule);
                saveRouting();
            }, null));
        }
    }

    private void renderSpaceSettings(SettingsRows rows) {
        rows.link(R.drawable.ic_globe, "Space Routing", null, () -> show(Screen.ROUTING));
        for (Space space : store.spaces) {
            String detail = store.containerName(space.containerId) + " container";
            if (space.locked) detail += " · Screen lock";
            String subtitle = detail;
            rows.link(R.drawable.ic_space, space.name, subtitle, () -> openSpaceSettings(space),
                    () -> settingRow(spaceImage(space, accent()), space.name, subtitle,
                            () -> openSpaceSettings(space), ui.icon(R.drawable.ic_next, MUTED, null, null)));
        }
        if (spaceLocks.hasUnlocked())
            rows.row(R.drawable.ic_lock, "Lock Spaces now", null, () -> {
                lockSpacesNow();
                if (screen == Screen.SPACES) show(screen);
            });
        rows.row(R.drawable.ic_plus, "New Space", null, this::createSpace);
    }

    private void openSpaceSettings(Space space) {
        settingsSpace = space;
        show(Screen.SPACE_SETTINGS);
    }

    private void renderSpaceDetails(Space space, SettingsRows rows) {
        rows.row(R.drawable.ic_type, "Rename Space", null,
                () -> askName("Rename Space", space.name, name -> {
                    if (!store.spaces.contains(space)) return;
                    space.name = name;
                    saveAndRefresh();
                }));
        rows.row(R.drawable.ic_space, "Change icon", null,
                () -> chooseSpaceIcon(space.icon, icon -> {
                    if (!store.spaces.contains(space)) return;
                    space.icon = icon;
                    saveAndRefresh();
                }, () -> {}));
        if (rows.body != null || space != currentSpace()) {
            rows.row(R.drawable.ic_palette, "Edit Space theme", null, () -> editSpaceTheme(space));
        }
        rows.row(R.drawable.ic_container, "Default Container", store.containerName(space.containerId),
                () -> chooseDefault(space));
        rows.row(R.drawable.ic_open_in_new, "App link choices", null, () -> {
            if (spaceLocks.requiresUnlock(space)) unlockSpace(space, () -> show(Screen.APP_LINK_CHOICES));
            else show(Screen.APP_LINK_CHOICES);
        });
        rows.row(R.drawable.ic_lock, "Screen lock", space.locked ? "On" : "Off",
                () -> changeSpaceLock(space));
        rows.divider(8);
        rows.row(R.drawable.ic_close, "Unload Space", null, () -> confirmUnload(space, null));
        rows.row(R.drawable.ic_trash, "Delete Space", null, () -> confirmDeleteSpace(space));
    }

    private void renderAppLinkChoices(Space space) {
        LinearLayout body = settingsPage("App link choices", Screen.SPACE_SETTINGS);
        body.addView(section(space.name));
        var choices = prefs.appLinkChoices(space.id);
        if (choices.isEmpty()) {
            TextView empty = ui.text("No saved app link choices", 15, MUTED);
            empty.setPadding(ui.dp(5), ui.dp(8), ui.dp(5), 0);
            body.addView(empty);
        }
        choices.forEach((host, choice) -> {
            boolean browser = BrowserPreferences.APP_LINK_BROWSER.equals(choice);
            ImageView forget = ui.icon(R.drawable.ic_close, MUTED, "Forget choice for " + host, () -> {
                prefs.setAppLinkChoice(space.id, host, null);
                show(Screen.APP_LINK_CHOICES);
            });
            body.addView(settingRow(browser ? R.drawable.ic_globe : R.drawable.ic_open_in_new, host,
                    browser ? "Continue in Serene" : "Open app", null, forget));
        });
    }

    private void renderContainers(SettingsRows rows) {
        if (rows.body != null) {
            TextView description = ui.text("Tabs in each Container keep their own cookies and site logins. "
                    + "Assign a default Container to each Space.", 15, MUTED);
            description.setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(15));
            description.setLineSpacing(ui.dp(3), 1f);
            rows.body.addView(description);
        }
        for (Container container : store.containers) {
            rows.link(container.drawable(), container.name(), null, () -> openContainerSettings(container.id()));
        }
        rows.row(R.drawable.ic_plus, "New Container", null, () -> createContainer(id -> show(Screen.CONTAINERS)));
    }

    private LinearLayout settingsPage(String title, Screen back) {
        LinearLayout header = ui.row();
        header.setPadding(ui.dp(6), ui.dp(8), ui.dp(16), ui.dp(10));
        header.addView(ui.icon(R.drawable.ic_back, TEXT, "Back", () -> settingsBack(back)),
                new LinearLayout.LayoutParams(ui.dp(48), ui.dp(52)));
        header.addView(ui.title(title, 26));
        chromePage.addView(header);
        FrameLayout frame = new FrameLayout(this);
        chromePage.addView(frame, new LinearLayout.LayoutParams(-1, 0, 1));
        return scrollBody(frame, 16);
    }

    private LinearLayout scrollBody(FrameLayout frame, int sidePadding) {
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        LinearLayout body = ui.column();
        body.setPadding(ui.dp(sidePadding), ui.dp(3), ui.dp(sidePadding), ui.dp(16));
        scroll.addView(body, new FrameLayout.LayoutParams(-1, -2));
        frame.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        return body;
    }

    private LinearLayout settingRow(int icon, String title, String subtitle, Runnable action) {
        return settingRow(icon, title, subtitle, action, ui.icon(R.drawable.ic_next, MUTED, null, null));
    }

    private LinearLayout settingRow(int icon, String title, String subtitle, Runnable action, View trailing) {
        return settingRow(ui.icon(icon, accent(), null, null), title, subtitle, action, trailing);
    }

    private LinearLayout settingRow(View icon, String title, String subtitle, Runnable action, View trailing) {
        LinearLayout row = ui.row();
        row.setMinimumHeight(ui.dp(subtitle == null ? 54 : 67));
        row.addView(icon, new LinearLayout.LayoutParams(ui.dp(43), ui.dp(44)));
        row.addView(rowText(title, subtitle), new LinearLayout.LayoutParams(0, -2, 1));
        if (trailing != null) row.addView(trailing, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(44)));
        row.setContentDescription(subtitle == null ? title : title + ", " + subtitle);
        if (action != null) ui.action(row, Color.TRANSPARENT, 13, action);
        return row;
    }

    private LinearLayout rowText(String title, String subtitle) {
        LinearLayout text = ui.column();
        TextView primary = ui.title(title, 15);
        singleLine(primary);
        text.addView(primary);
        if (subtitle != null) {
            TextView detail = ui.text(subtitle, 13, MUTED);
            detail.setPadding(0, ui.dp(5), 0, 0);
            text.addView(detail);
        }
        return text;
    }

    private EditText settingsField(LinearLayout body, String label, String value, int inputType) {
        TextView heading = section(label);
        EditText field = new EditText(this);
        field.setId(View.generateViewId());
        heading.setLabelFor(field.getId());
        field.setSingleLine();
        field.setSaveEnabled(false);
        field.setInputType(InputType.TYPE_CLASS_TEXT | inputType);
        field.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        field.setTextSize(16);
        field.setTextColor(ui.resolve(TEXT));
        field.setHintTextColor(ui.resolve(MUTED));
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        field.setBackground(ui.surface(TILE, 12));
        field.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        field.setMinimumHeight(ui.dp(48));
        field.setText(value);
        body.addView(heading);
        body.addView(field);
        return field;
    }

    private IntSupplier settingsPicker(LinearLayout body, int icon, String title, String[] labels,
                                       int selected, String fallback) {
        int[] choice = {selected};
        String initial = selected < 0 ? fallback : labels[selected];
        LinearLayout row = settingRow(icon, title, initial, null);
        TextView detail = (TextView) ((LinearLayout) row.getChildAt(1)).getChildAt(1);
        ui.action(row, Color.TRANSPARENT, 13, () -> {
            hideKeyboard();
            popup(icon, title).setSingleChoiceItems(labels, choice[0], (window, index) -> {
                choice[0] = index;
                detail.setText(labels[index]);
                row.setContentDescription(title + ", " + labels[index]);
            }).show();
        });
        body.addView(row);
        return () -> choice[0];
    }

    private LinearLayout settingsSwitch(int icon, String title, String subtitle, boolean checked,
                                        Consumer<Boolean> change) {
        var indicator = switchIndicator(checked);
        LinearLayout row = settingRow(icon, title, subtitle, null, indicator);
        ViewCompat.setStateDescription(row, checked ? "On" : "Off");
        ui.action(row, Color.TRANSPARENT, 13, () -> {
            boolean enabled = !indicator.isChecked();
            indicator.setChecked(enabled);
            ViewCompat.setStateDescription(row, enabled ? "On" : "Off");
            change.accept(enabled);
        });
        return row;
    }

    private TextView section(String label) {
        TextView text = ui.title(label, 14);
        text.setTextColor(accent());
        text.setPadding(ui.dp(5), ui.dp(16), 0, ui.dp(8));
        return text;
    }

    private void addDivider(LinearLayout list, int margin) {
        View divider = new View(this);
        divider.setBackgroundColor(ui.resolve(LINE));
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, ui.dp(1));
        size.setMargins(ui.dp(4), ui.dp(margin), ui.dp(4), ui.dp(3));
        list.addView(divider, size);
    }

    private void createSpace() {
        createSpace("", "");
    }

    private void createSpace(String draftName, String icon) {
        SereneDialog form = popup(R.drawable.ic_space, "New Space");
        form.input(draftName, false, "Next", name -> chooseContainerId("Default Container for " + name, id -> {
            Space created = new Space(name, id, store.spaces.size() % COLORS.length);
            created.icon = icon;
            store.spaces.add(created);
            switchSpace(created);
            scheduleChanges();
        }), icon.isEmpty() ? ui.icon(R.drawable.ic_space, accent(), null, null)
                : spaceImage(icon, false, accent()), icon.isEmpty() ? "Choose icon (optional)" : "Change icon", name ->
                        chooseSpaceIcon(icon, selected -> createSpace(name, selected), () -> createSpace(name, icon)));
        form.show();
    }

    private void changeSpaceLock(Space space) {
        if (space.locked) {
            authenticateSpace("Turn off Space lock", () -> {
                if (!store.spaces.contains(space)) return;
                space.locked = false;
                spaceLocks.forget(space);
                store.save();
                openSpaceSettings(space);
            });
        } else {
            KeyguardManager keyguard = getSystemService(KeyguardManager.class);
            if (keyguard == null || !keyguard.isDeviceSecure()) {
                toast("Set an Android screen lock to lock Spaces");
                return;
            }
            popup(R.drawable.ic_lock, "Protect " + space.name + "?")
                    .setMessage("Hide this Space’s tabs until you confirm your Android screen lock. "
                            + "Spaces relock when you leave Zen or after five minutes of inactivity.")
                    .cancelButton("Cancel").confirm("Protect Space", false, () -> {
                        if (!store.spaces.contains(space)) return;
                        space.locked = true;
                        spaceLocks.markUnlocked(space);
                        armSpaceLock();
                        store.save();
                        openSpaceSettings(space);
                    }).show();
        }
    }

    private void confirmDeleteSpace(Space space) {
        if (!store.spaces.contains(space) || store.spaces.size() <= 1) {
            toast("Keep at least one Space");
            return;
        }
        popup(R.drawable.ic_trash, "Delete Space?")
                .setMessage("Permanently remove this Space and its tabs, pins, folders, and theme. "
                        + "If synced, this deletion will sync to desktop.")
                .cancelButton("Cancel").confirm("Delete", true, () -> {
                    if (!store.spaces.contains(space) || store.spaces.size() <= 1) {
                        toast("The Space is no longer available");
                        return;
                    }
                    snapshotTabs();
                    boolean deletingActive = store.active == space;
                    SpaceTabs owner = sessions.remove(space.id);
                    if (owner != null) {
                        for (Tab tab : owner.tabs) releaseTab(tab);
                        owner.tabs.clear();
                    }
                    if (!store.removeSpace(space)) {
                        toast("Keep at least one Space");
                        return;
                    }
                    spaceLocks.forget(space);
                    prefs.removeSpaceOverrides(space);
                    liveFolders.reconcile();
                    if (privateSpace == null && deletingActive) restoreSpace();
                    snapshotTabs();
                    scheduleChanges();
                    show(screen);
                }).show();
    }

    private void chooseSpaceIcon(String current, Consumer<String> choose, Runnable cancel) {
        SereneDialog picker = popup(R.drawable.ic_space, "Space icon");
        picker.icons(R.drawable.ic_close, R.drawable.ic_ctx_chill)
                .setSingleChoiceItems(new String[]{"No custom icon", "Enter emoji"},
                        current.isEmpty() ? 0 : SpaceIcons.isEmoji(current) ? 1 : -1, (dialog, index) -> {
                    if (index == 0) choose.accept("");
                    else {
                        SereneDialog emoji = popup(R.drawable.ic_ctx_chill, "Space emoji");
                        emoji.emojiInput(SpaceIcons.isEmoji(current) ? current : "", choose);
                        emoji.setOnCancelListener(ignored -> chooseSpaceIcon(current, choose, cancel));
                        emoji.show();
                    }
                });
        picker.iconGrid(SpaceIcons.NAMES, current, choose);
        picker.setOnCancelListener(ignored -> cancel.run());
        picker.show();
    }

    private void chooseDefault(Space space) {
        chooseContainerId("Default Container for " + space.name, id -> {
            space.containerId = id;
            if (space == store.active && BLANK.equals(current().url) && !current().containerId.equals(id)) {
                closeTab(current());
            }
            saveAndRefresh();
        });
    }

    private void editSpaceTheme(Space space) {
        int palette = prefs.palette(space);
        int[] colors = prefs.gradient(space);
        SpaceTexture texture = prefs.texture(space);
        String paletteKey = "palette." + space.id, textureKey = "texture." + space.id;
        boolean hasOverrides = prefs.choice(paletteKey) != 0 || prefs.choice(textureKey) != 0;
        SereneSheet panel = trackPanel(new SereneSheet(this, ui, accent(),
                new SpaceBackdrop(palette, colors, space.theme, ui.light, texture.paint(getResources())),
                false, privateSpace != null, ui.icon(R.drawable.ic_palette, accent(), null, null), space.name + " theme"));
        new SpaceThemeEditor(panel, palette, colors, texture, space, hasOverrides, edits -> {
            boolean editingPrivate = space == privateSpace;
            if (!editingPrivate && !store.spaces.contains(space)) return;
            if (edits.colors() != null || edits.texture() != null) {
                SpaceTheme.apply(space, edits.colors(), edits.texture());
            }
            if (edits.clearOverrides() || edits.colors() != null) prefs.choose(paletteKey, 0);
            if (edits.clearOverrides() || edits.texture() != null) prefs.choose(textureKey, 0);
            if (editingPrivate) {
                prefs.savePrivateTheme(space);
                show(screen);
            } else saveAndRefresh();
        });
        panel.show();
    }

    private void chooseContainerId(String title, Consumer<String> choose) {
        ArrayList<String> names = new ArrayList<>();
        for (Container container : store.containers) names.add(container.name());
        names.add("New Container");
        int[] icons = new int[names.size()];
        for (int i = 0; i < store.containers.size(); i++) icons[i] = store.containers.get(i).drawable();
        icons[icons.length - 1] = R.drawable.ic_plus;
        popup(R.drawable.ic_container, title).icons(icons)
                .setItems(names.toArray(new String[0]), (dialog, index) -> {
                    if (index == store.containers.size()) createContainer(choose);
                    else choose.accept(store.containers.get(index).id());
                }).show();
    }

    private void openContainerSettings(String id) {
        settingsContainerId = id;
        show(Screen.CONTAINER_SETTINGS);
    }

    private void renderContainerSettings(Container container, SettingsRows rows) {
        rows.row(R.drawable.ic_type, "Rename Container", null,
                () -> askName("Rename Container", container.name(), name -> updateContainer(container.id(), name, null)));
        rows.row(container.drawable(), "Change icon", null,
                () -> chooseContainerIcon(container.icon(), icon -> updateContainer(container.id(), null, icon)));
        if (!WorkspaceStore.DEFAULT_CONTAINER_ID.equals(container.id()) && store.containers.size() > 1) {
            rows.divider(8);
            rows.row(R.drawable.ic_trash, "Delete Container", null, () -> confirmDeleteContainer(container));
        }
    }

    private void confirmDeleteContainer(Container container) {
        String id = container.id();
        if (!store.containers.stream().anyMatch(item -> item.id().equals(id))
                || WorkspaceStore.DEFAULT_CONTAINER_ID.equals(id) || store.containers.size() <= 1) {
            toast("This Container cannot be deleted");
            return;
        }
        snapshotTabs();
        if (store.usesContainer(id) || hasOpenContainerTabs(id)) {
            toast("Move its Spaces and tabs, or remove its saved items first");
            return;
        }
        popup(R.drawable.ic_trash, "Delete Container?")
                .setMessage("Permanently remove " + container.name()
                        + " and its cookies and site data. If synced, this deletion will sync to desktop.")
                .cancelButton("Cancel").confirm("Delete", true, () -> {
                    snapshotTabs();
                    if (store.usesContainer(id) || hasOpenContainerTabs(id) || !store.removeContainer(id)) {
                        toast("Move its Spaces and tabs, or remove its saved items first");
                        return;
                    }
                    runtime.getStorageController().clearDataForSessionContext(id);
                    saveAndRefresh();
                }).show();
    }

    private boolean hasOpenContainerTabs(String id) {
        for (SpaceTabs owner : sessions.values())
            for (Tab tab : owner.tabs) if (tab.containerId.equals(id)) return true;
        return false;
    }

    private void updateContainer(String id, String name, String icon) {
        for (int i = 0; i < store.containers.size(); i++) {
            Container container = store.containers.get(i);
            if (!container.id().equals(id)) continue;
            store.containers.set(i, new Container(id, name == null ? container.name() : name,
                    icon == null ? container.icon() : icon, container.color()));
            saveAndRefresh();
            return;
        }
    }

    private void chooseContainerIcon(String current, Consumer<String> choose) {
        String[] names = {"Default", "Home", "Briefcase", "Cart", "Chill", "Circle", "Dollar", "Fence",
                "Food", "Fruit", "Gift", "Pet", "Robot", "Tree", "Vacation"};
        String[] keys = {"", "fingerprint", "briefcase", "cart", "chill", "circle", "dollar", "fence",
                "food", "fruit", "gift", "pet", "robot", "tree", "vacation"};
        int[] icons = java.util.Arrays.stream(keys).mapToInt(Container::drawableForIcon).toArray();
        chooseWorkspaceIcon("Container icon", R.drawable.ic_container, names, keys, icons, current, choose);
    }

    private void chooseWorkspaceIcon(String title, int mark, String[] names, String[] keys, int[] icons,
                                     String current, Consumer<String> choose) {
        int selected = java.util.Arrays.asList(keys).indexOf(current);
        popup(mark, title).icons(icons)
                .setSingleChoiceItems(names, selected, (dialog, index) -> choose.accept(keys[index])).show();
    }

    private void createContainer(Consumer<String> created) {
        popup(R.drawable.ic_container, "New Container").input("", false, "Next", name ->
                chooseContainerIcon("circle", icon -> {
                    Container container = new Container(UUID.randomUUID().toString(), name, icon, "blue");
                    store.containers.add(container);
                    store.save();
                    scheduleChanges();
                    created.accept(container.id());
                })).show();
    }

    private void askName(String title, String initial, Consumer<String> save) {
        popup(R.drawable.ic_type, title).input(initial, false, save).show();
    }

    private void dismissSheet() {
        dismissPinPreview();
        dismissPageContextMenu();
        if (sheet != null) sheet.dismiss();
        sheet = null;
    }

    private void dismissPageContextMenu() {
        if (pageContextMenu == null) return;
        content.removeView(pageContextMenu);
        pageContextMenu = null;
    }

    private <T extends SerenePanel> T trackPanel(T panel) {
        if (currentSpace().locked) panel.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        dismissSheet();
        panel.onClose(() -> { if (sheet == panel) sheet = null; });
        sheet = panel;
        return panel;
    }

    SereneDialog popup(int icon, String title) {
        return trackPanel(new SereneDialog(this, ui, accent(), backdrop(), privateSpace != null, icon, title));
    }

    private SereneSheet newSheet(View icon, String title, boolean secure) {
        return trackPanel(new SereneSheet(this, ui, accent(), backdrop(),
                prefs.choice("toolbar") == 1, secure, icon, title));
    }

    private void showSitePermissions(SereneSheet menu, Tab tab) {
        View origin = menu.currentPage();
        String url = tab.url;
        var storage = runtime.getStorageController();
        storage.getPermissions(url, tab.containerId, tab.session.getSettings().getUsePrivateMode()).accept(permissions -> {
            if (!menu.isShowing() || menu.currentPage() != origin
                    || activeWebsiteSession() != tab.session || !url.equals(tab.url)) return;
            menu.openSubmenu("Site permissions", () -> {
                boolean hasPermissions = false;
                if (permissions != null) {
                    for (var permission : permissions) {
                        String label = WebsitePermissions.label(permission);
                        if (label == null) continue;
                        hasPermissions = true;
                        String value = switch (permission.value) {
                            case GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW -> "Allowed";
                            case GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY -> "Blocked";
                            default -> "Ask";
                        };
                        menu.rowKeepingOpen(R.drawable.ic_lock, label + "\n" + value, true,
                                () -> menu.openSubmenu(label, () -> {
                                    addPermissionChoice(menu, tab, url, permission, "Ask",
                                            GeckoSession.PermissionDelegate.ContentPermission.VALUE_PROMPT);
                                    addPermissionChoice(menu, tab, url, permission, "Allow",
                                            GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW);
                                    addPermissionChoice(menu, tab, url, permission, "Block",
                                            GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY);
                                }));
                    }
                }
                if (!hasPermissions) menu.message("No saved permissions for this site.");
            });
        }, ignored -> {
            if (menu.isShowing() && menu.currentPage() == origin) {
                menu.openSubmenu("Site permissions", () -> menu.message("Could not read site permissions."));
            }
        });
    }

    private void addPermissionChoice(SereneSheet menu, Tab tab, String url,
                                     GeckoSession.PermissionDelegate.ContentPermission permission,
                                     String label, int value) {
        var row = menu.row(R.drawable.ic_lock, label, true, () -> {
            if (activeWebsiteSession() == tab.session && url.equals(tab.url)) {
                runtime.getStorageController().setPermission(permission, value);
            }
        });
        row.setSelected(permission.value == value);
        if (row.isSelected()) {
            row.setContentDescription(label + ", current");
            row.addView(ui.icon(R.drawable.ic_check, accent(), null, null), square(32));
        }
    }

    private void showPageMenu() {
        hideKeyboard();
        showTabSheet(current(), true);
    }

    private boolean showingPage(Tab tab, String url) {
        return foreground && screen == Screen.PAGE && current() == tab && tab.url.equals(url)
                && tab.session.isOpen() && !spaceLocks.requiresUnlock(currentSpace());
    }

    private void openReader(Tab tab) {
        String url = tab.url;
        int generation = tab.documentGeneration;
        if (!showingPage(tab, url)) return;
        var extractor = tab.session.getSessionPageExtractor();
        extractor.getPageMetadata().accept(metadata -> {
            if (!showingDocument(tab, url, generation)) return;
            if (metadata == null || !metadata.isReaderable || metadata.isGated) {
                toast("Reader View is not available for this page");
                return;
            }
            extractor.getPageContent(new org.mozilla.geckoview.PageExtractionController.ContentParams(true, true))
                    .accept(text -> {
                        if (!showingDocument(tab, url, generation)) return;
                        if (text == null || text.isBlank()) {
                            toast("Reader View could not find article text");
                            return;
                        }
                        if (readerView != null) readerView.dismiss();
                        readerView = new ReaderView(this, ui, prefs, tabTitle(tab), text.strip(),
                                privateSpace != null || currentSpace().locked);
                        readerView.setOnDismissListener(dialog -> {
                            if (readerView == dialog) readerView = null;
                        });
                        readerView.show();
                    }, failure -> readerFailure(tab, url, failure));
        }, failure -> readerFailure(tab, url, failure));
    }

    private void readerFailure(Tab tab, String url, Throwable failure) {
        android.util.Log.w("SereneBrowser", "Reader extraction failed", failure);
        if (showingPage(tab, url)) toast("Could not open Reader View");
    }

    private boolean showingDocument(Tab tab, String url, int generation) {
        return showingPage(tab, url) && tab.documentGeneration == generation;
    }

    private void translatePage(SereneSheet menu, Tab tab) {
        View origin = menu.currentPage();
        String url = tab.url;
        int generation = tab.documentGeneration;
        var state = tab.translation;
        var detected = state == null ? null : state.detectedLanguages;
        RuntimeTranslation.listSupportedLanguages().accept(support -> {
            if (!menu.isShowing() || menu.currentPage() != origin || !showingDocument(tab, url, generation)) return;
            if (support == null || support.fromLanguages == null || support.toLanguages == null) {
                menu.openSubmenu("Translate page", () -> menu.message("Page translation is not available on this device."));
                return;
            }
            Language source = detected == null ? null : support.fromLanguages.stream()
                    .filter(lang -> lang.code.equalsIgnoreCase(detected.docLangTag)).findFirst().orElse(null);
            Consumer<Language> selectTarget = from -> {
                if (!showingDocument(tab, url, generation)) return;
                var targets = new ArrayList<>(support.toLanguages);
                targets.removeIf(lang -> lang.code.equals(from.code));
                String preferred = detected != null && detected.userLangTag != null ? detected.userLangTag
                        : Locale.getDefault().getLanguage();
                targets.sort(java.util.Comparator.comparing((Language lang) -> !lang.code.equalsIgnoreCase(preferred))
                        .thenComparing(lang -> lang.localizedDisplayName));
                chooseTranslationLanguage(menu, "Translate page to", targets, false, to -> {
                    if (!showingDocument(tab, url, generation)) return;
                    toast("Translating… Language models may need to download.");
                    tab.session.getSessionTranslation().translate(from.code, to.code,
                            new SessionTranslation.TranslationOptions.Builder().downloadModel(true).build())
                            .accept(ignored -> {}, failure -> translationFailure(tab, url, generation, failure));
                });
            };
            if (source != null) selectTarget.accept(source);
            else chooseTranslationLanguage(menu, "Translate page from", support.fromLanguages.stream().sorted().toList(),
                    true, selectTarget);
        }, failure -> translationFailure(tab, url, generation, failure));
    }

    private void chooseTranslationLanguage(SereneSheet menu, String title, List<Language> languages,
                                           boolean hasNextStep, Consumer<Language> select) {
        menu.openSubmenu(title, () -> {
            if (languages.isEmpty()) menu.message("No supported translation languages.");
            for (Language language : languages) {
                if (hasNextStep) {
                    menu.rowKeepingOpen(R.drawable.ic_globe, language.localizedDisplayName, true,
                            () -> select.accept(language));
                } else menu.row(R.drawable.ic_globe, language.localizedDisplayName, true,
                        () -> select.accept(language));
            }
        });
    }

    private void translationFailure(Tab tab, String url, int generation, Throwable failure) {
        android.util.Log.w("SereneBrowser", "Page translation failed", failure);
        if (showingDocument(tab, url, generation)) toast("Could not translate or restore this page");
    }

    private void showTabSheet(Tab tab, boolean page) {
        showTabSheet(tab, page, false);
    }

    private void showTabSheet(Tab tab, boolean page, boolean fromDrag) {
        boolean web = isWebUrl(tab.url);
        boolean regular = privateSpace == null;
        View icon = regular ? siteIcon(tab.url, tab.title, 23, null) : ui.icon(R.drawable.ic_private, accent(), null, null);
        String host = Uri.parse(tab.url).getHost();
        SereneSheet menu = newSheet(icon, host == null ? "New tab" : host, !regular);
        if (regular) {
            TabSplit split = splitFor(tab);
            if (!fromDrag) {
                boolean saved = store.bookmarks.stream().anyMatch(item -> item.matches(tab.url, tab.containerId));
                menu.tile(saved ? R.drawable.ic_bookmark_filled : R.drawable.ic_bookmark, saved ? "Remove bookmark" : "Bookmark",
                        saved ? "Remove bookmark" : "Bookmark page", web, () -> {
                    if (saved) {
                        var item = store.bookmarks.stream().filter(b -> b.matches(tab.url, tab.containerId)).findFirst();
                        if (!item.isPresent()) return;
                        if (sync.getBookmarksEnabled()) {
                            removeShortcut(store.bookmarks, item.get(), "Remove bookmark from synced devices?");
                            return;
                        }
                        store.bookmarks.remove(item.get());
                    } else store.bookmarks.add(0, new Shortcut(tabTitle(tab), tab.url, tab.containerId));
                    scheduleChanges();
                    store.save();
                    toast(saved ? "Bookmark removed" : "Bookmark saved");
                });
                var pins = store.active.pins;
                Shortcut pin = shortcutForTab(pins, tab);
                if (pin == null) {
                    menu.tile(R.drawable.ic_pin, "Pin tab", "Pin tab", web, () -> saveShortcut(tab, false));
                } else {
                    menu.tile(R.drawable.ic_pin_filled, "Unpin tab", "Unpin tab", true,
                            () -> removeShortcut(pins, pin, shortcutRemovalTitle(pin, "Unpin tab")));
                }
            }
            Space space = store.active;
            var essentials = store.essentialsFor(tab.containerId);
            Shortcut savedEssential = page && web ? shortcutForTab(essentials, tab) : null;
            var savedSplit = split == null ? null : savedSplitEssential(space, split);
            if (savedEssential != null || savedSplit != null) {
                menu.submenuTile(R.drawable.ic_layout_filled, "Essentials", "Essential actions",
                        () -> addEssentialActions(menu, tab, space, essentials, savedEssential, split, savedSplit));
            } else if (split != null) {
                menu.tile(R.drawable.ic_layout, "Essentials", "Save split to Essentials", true,
                        () -> saveSplitEssential(split));
            } else if (page && web) {
                menu.tile(R.drawable.ic_layout, "Essentials", "Add to Essentials", true,
                        () -> saveShortcut(tab, true));
            }
            if (savedEssential == null) {
                Shortcut savedTab = store.savedTab(space,
                        new Shortcut(tab.id, tabTitle(tab), tab.url, tab.containerId));
                if (savedTab != null) {
                    menu.row(R.drawable.ic_refresh, "Reset to saved URL", true,
                            () -> resetToSavedUrl(space, tab, savedTab));
                }
            }
            if (split == null && canSplit(tab) && tabs().tabs.stream().anyMatch(other -> other != tab && canSplit(other))) {
                menu.submenuRow(R.drawable.ic_split_side_by_side, "Split with tab", true,
                        () -> addSplitCandidates(menu, tab));
            } else if (split != null) {
                menu.row(splitIcon(split.stacked()),
                        split.stacked() ? "Show side by side" : "Show top and bottom", true, 90f, () -> {
                            TabSplit activeSplit = splitFor(tab);
                            if (activeSplit == null || !activeSplit.id().equals(split.id())) return;
                            replaceSplit(activeSplit, activeSplit.orient(activeSplit.stacked() ? "vsep" : "hsep"));
                            select(tab);
                            saveAndRefresh();
                        });
                menu.row(R.drawable.ic_close, "Separate tabs", true, () -> {
                    currentSpace().splits.remove(split);
                    select(tab);
                    saveAndRefresh();
                });
            }
            if (!tab.hasTile(store.essentialsFor(tab.containerId))) {
                menu.submenuRow(R.drawable.ic_space, "Move to Space", web && store.spaces.size() > 1,
                        () -> addMoveDestinations(menu, tab));
            }
            menu.row(R.drawable.ic_close, "Unload tab", web && tab.session.isOpen(),
                    () -> confirmUnload(store.active, tab));
        }
        if (page) {
            if (web) {
                ExternalAppLink appLink = ExternalAppLink.parse(tab.url);
                if (appLink != null && appLink.webApp(this) != null) {
                    menu.row(R.drawable.ic_open_in_new, "Open in app", true, () -> openAppFromMenu(tab, appLink));
                }
                menu.row(R.drawable.ic_type, "Reader View", true, () -> openReader(tab));
                var state = tab.translation;
                if (state != null && Boolean.TRUE.equals(state.hasVisibleChange)) {
                    menu.row(R.drawable.ic_globe, "Restore original", true, () -> {
                        String url = tab.url;
                        int generation = tab.documentGeneration;
                        tab.session.getSessionTranslation().restoreOriginalPage()
                                .accept(ignored -> {}, failure -> translationFailure(tab, url, generation, failure));
                    });
                } else menu.rowKeepingOpen(R.drawable.ic_globe, "Translate page", true, () -> translatePage(menu, tab));
            }
            menu.row(R.drawable.ic_search, "Find in page", true, () -> openFinder(tab.session));
            menu.rowKeepingOpen(R.drawable.ic_lock, "Site permissions", web,
                    () -> showSitePermissions(menu, tab));
            WebsiteApp installable = tab.installableApp;
            if (regular && installable != null && installable.contains(tab.url)) {
                menu.row(R.drawable.ic_plus, "Install web app", true, () -> {
                    if (!installable.pin(this)) toast("Home screen installation is unavailable");
                });
            }
            LinearLayout desktop = menu.row(R.drawable.ic_laptop, "Desktop site", true, () -> {
                tab.desktop = !tab.desktop;
                prefs.applySession(tab.session, tab.desktop);
                tab.session.reload();
            });
            desktop.addView(switchIndicator(tab.desktop));
            desktop.setContentDescription("Desktop site, " + (tab.desktop ? "on" : "off"));
            if (regular) {
                menu.submenuRow(R.drawable.ic_container, "Open page in Container", web,
                        () -> addContainerDestinations(menu, tab.url));
                menu.submenuRow(R.drawable.ic_send, "Send to device", web, () -> addSendTargets(menu, tab));
            }
            menu.navigation(R.drawable.ic_back, "Back", tab.canGoBack, tab.session::goBack);
            menu.navigation(R.drawable.ic_forward, "Forward", tab.canGoForward, tab.session::goForward);
            menu.navigation(R.drawable.ic_refresh, "Reload", web, tab.session::reload);
            if (regular) menu.navigation(R.drawable.ic_share, "Share", web,
                    () -> shareLink(tab.url, "Share page"));
        }
        menu.show();
    }

    private void addEssentialActions(SereneSheet menu, Tab tab, Space space, ArrayList<Shortcut> essentials,
                                     Shortcut savedEssential, TabSplit split, WorkspaceStore.SplitEssential savedSplit) {
        int icon = R.drawable.ic_layout_filled;
        if (savedEssential != null) {
            menu.row(icon, "Edit Essential URL", true,
                    () -> editEssentialUrl(essentials, savedEssential, savedEssential.url()));
            menu.row(icon, "Save current URL to Essential", isWebUrl(tab.url),
                    () -> updateEssentialUrl(essentials, savedEssential, tab.url));
            menu.row(icon, "Reset to saved Essential URL", true,
                    () -> resetToSavedUrl(space, tab, savedEssential));
            String remove = savedSplit == null ? "Remove Essential" : "Remove pane from Essentials";
            menu.row(icon, remove, true,
                    () -> removeShortcut(essentials, savedEssential, shortcutRemovalTitle(savedEssential, remove)));
        }
        if (savedSplit != null) {
            String remove = savedEssential == null ? "Remove Essential" : "Remove split from Essentials";
            menu.row(icon, remove, true, () -> popup(icon, "Remove split from Essentials?")
                    .cancelButton("Cancel").confirm("Remove", true, () -> {
                        space.splitEssentials.remove(savedSplit);
                        saveAndRefresh();
                    }).show());
        } else if (split != null) {
            menu.row(R.drawable.ic_layout, "Save split to Essentials", true,
                    () -> saveSplitEssential(split));
        }
    }

    private void resetToSavedUrl(Space space, Tab tab, Shortcut saved) {
        tab.url = saved.url();
        tab.title = saved.title();
        tab.sessionState = null;
        space.tabStates.remove(tab.id);
        boolean loaded = tab.session.isOpen();
        select(tab);
        if (loaded) tab.session.loadUri(saved.url());
        snapshotTabs();
        show(Screen.PAGE);
    }

    private Shortcut shortcutForTab(List<Shortcut> shortcuts, Tab tab) {
        for (Shortcut item : shortcuts) {
            if (item.id().equals(tab.id) && item.containerId().equals(tab.containerId)) return item;
        }
        for (Shortcut item : shortcuts) {
            if (item.matches(tab.url, tab.containerId)) return item;
        }
        return null;
    }

    private String shortcutRemovalTitle(Shortcut item, String action) {
        String uid = sync.getDesktopUid();
        return action + (uid != null && DesktopSpaces.linked(store, item.id(), uid) ? " on synced devices?" : "?");
    }

    private void saveShortcut(Tab tab, boolean essential) {
        if (!isWebUrl(tab.url)) return;
        ArrayList<Shortcut> list = essential ? store.essentialsFor(tab.containerId) : store.active.pins;
        Shortcut item = list.stream().filter(shortcut -> shortcut.matches(tab.url, tab.containerId))
                .findFirst().orElse(null);
        boolean added = item == null;
        if (added) {
            item = new Shortcut(tabTitle(tab), tab.url, tab.containerId);
            list.add(item);
            store.save();
            scheduleChanges();
        }
        if (tabs().essentialTab(item) == null && !tab.hasTile(list)) {
            assignTabId(tab, item.id());
            snapshotTabs();
        }
        PageReturn transition = essential && added && item.containerId().equals(store.active.containerId)
                ? capturePageReturn(item, null) : null;
        show(Screen.SPACE, transition);
    }

    private void removeShortcut(ArrayList<Shortcut> list, Shortcut item, String title) {
        popup(R.drawable.ic_trash, title).setMessage(item.title())
                .cancelButton("Cancel")
                .confirm("Remove", true, () -> {
                    if (!list.remove(item)) return;
                    for (Space space : store.spaces) {
                        if (list == space.pins) space.folders.remove(item.id());
                    }
                    for (Space space : store.spaces) {
                        SpaceTabs owner = sessions.get(space.id);
                        Tab tab = owner == null ? null : owner.essentialTab(item);
                        if (tab != null) assignTabId(space, tab, UUID.randomUUID().toString());
                    }
                    if (list == store.bookmarks) sync.editMobile(item, null, false, this::libraryChanged);
                    if (list == store.history) sync.forget(item.url(), this::libraryChanged);
                    snapshotTabs();
                    saveAndRefresh();
                }).show();
    }

    private void openShortcut(Shortcut item) {
        openShortcut(item, false);
    }

    private void openShortcut(Shortcut item, boolean essential) {
        if (spaceLocks.requiresUnlock(currentSpace())) {
            Space space = currentSpace();
            unlockSpace(space, () -> {
                if (currentSpace() == space) openShortcut(item, essential);
            });
            return;
        }
        SpaceTabs owner = tabs();
        Tab tab = owner.essentialTab(item);
        if (tab == null) {
            tab = owner.matchingPage(item, essential ? store.essentialsFor(item.containerId()) : List.of());
        }
        if (tab == null && BLANK.equals(current().url) && current().containerId.equals(item.containerId())) {
            tab = current();
            tab.url = item.url();
            if (tab.session.isOpen()) tab.session.loadUri(item.url());
        }
        if (tab == null) {
            tab = createTab(currentSpace(), item.url(), item.containerId());
            owner.tabs.add(tab);
        }
        assignTabId(tab, item.id());
        select(tab);
        snapshotTabs();
        show(Screen.PAGE);
    }

    private void addContainerDestinations(SereneSheet menu, String url) {
        Consumer<String> open = id -> {
            openTab(url, id);
            show(Screen.PAGE);
        };
        for (Container container : store.containers) {
            menu.row(container.drawable(), container.name(), true, () -> open.accept(container.id()));
        }
        menu.row(R.drawable.ic_plus, "New Container", true, () -> createContainer(open));
    }

    private void addMoveDestinations(SereneSheet menu, Tab tab) {
        Space source = store.active;
        for (Space target : store.spaces) {
            if (target != source) {
                menu.row(R.drawable.ic_space, target.name, true, () -> moveTabToSpace(tab, source, target));
            }
        }
    }

    private void moveTabToSpace(Tab tab, Space source, Space target) {
        if (currentSpace() != source || !tabs().tabs.contains(tab) || !store.spaces.contains(target)) {
            toast("The tab or destination is no longer available");
            return;
        }
        snapshotTabs();
        Shortcut page = source.pages.stream().filter(item -> item.id().equals(tab.id)).findFirst().orElse(null);
        if (page == null) { toast("This tab cannot be moved"); return; }
        store.moveTab(source, target, page);
        SpaceTabs owner = tabsFor(source);
        owner.tabs.remove(tab);
        releaseTab(tab);
        if (owner.selected == tab) owner.selected = null;
        if (sessions.containsKey(target.id)) {
            Tab moved = restoreTab(target, page);
            tabsFor(target).selected = moved;
        }
        restoreSpace();
        snapshotTabs();
        scheduleChanges();
        show(Screen.SPACE);
        toast("Moved to " + target.name);
    }

    private void confirmUnload(Space space, Tab tab) {
        popup(R.drawable.ic_close, tab == null ? "Unload Space?" : "Unload tab?")
                .setMessage("Release loaded pages from memory. Tabs and navigation history stay available. "
                        + "Media will stop and unsaved page edits may be lost.")
                .cancelButton("Cancel").confirm("Unload", false, () -> {
                    SpaceTabs owner = sessions.get(space.id);
                    if (owner == null) { toast("Space is already unloaded"); return; }
                    if (!store.spaces.contains(space) || (tab != null && !owner.tabs.contains(tab))) {
                        toast("The tab or Space is no longer available");
                        return;
                    }
                    snapshotTabs();
                    ArrayList<Tab> previous = new ArrayList<>(owner.tabs);
                    for (Tab loaded : previous) {
                        if (tab != null && loaded != tab) continue;
                        int index = owner.tabs.indexOf(loaded);
                        Shortcut page = space.pages.stream().filter(item -> item.id().equals(loaded.id))
                                .findFirst().orElse(null);
                        owner.tabs.remove(loaded);
                        releaseTab(loaded);
                        Tab unloaded = page == null ? createTab(space, BLANK, loaded.containerId) : restoreTab(space, page);
                        if (page == null) owner.tabs.add(unloaded);
                        owner.tabs.remove(unloaded);
                        owner.tabs.add(index, unloaded);
                        if (owner.selected == loaded) owner.selected = unloaded;
                        if (page != null) space.unloadedTabs.add(unloaded.id);
                    }
                    snapshotTabs();
                    show(tab != null && currentSpace() == space ? Screen.SPACE : screen);
                }).show();
    }

    private void startNewTab(String containerId) {
        Tab current = current();
        if (BLANK.equals(current.url) && !current.containerId.equals(containerId)) {
            browser.releaseSession();
            if (current.session.isOpen()) current.session.close();
            tabs().tabs.remove(current);
        }
        if (!BLANK.equals(current.url) || !current.containerId.equals(containerId)) {
            openTab(BLANK, containerId);
        }
        show(Screen.SPACE);
        address.requestFocus();
        ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE))
                .showSoftInput(address, InputMethodManager.SHOW_IMPLICIT);
    }

    private void closeTab(Tab tab) {
        if (fullscreenSession == tab.session) leaveFullscreen();
        if (firstPane.getSession() == tab.session) firstPane.releaseSession();
        if (secondPane.getSession() == tab.session) secondPane.releaseSession();
        SpaceTabs owner = tabs();
        owner.tabs.remove(tab);
        TabSplit split = splitFor(tab);
        currentSpace().splits.remove(split);
        if (privateSpace == null && LiveFolders.generated(tab.id)) {
            for (var folder : currentSpace().folders.folders.values()) {
                if (folder.live() == null) continue;
                for (var item : liveFolders.state(currentSpace(), folder).items) {
                    if (tab.id.equals(LiveFolders.itemId(folder.id(), item.id()))) {
                        liveFolders.dismiss(currentSpace(), folder, item.id());
                        break;
                    }
                }
            }
        }
        if (privateSpace == null && isWebUrl(tab.url) && !LiveFolders.generated(tab.id)) {
            Space space = currentSpace();
            space.recentlyClosed.removeIf(page -> page.id().equals(tab.id));
            space.recentlyClosed.add(0, new Shortcut(tab.id, tabTitle(tab), tab.url, tab.containerId));
            if (tab.sessionState != null) space.tabStates.put(tab.id, tab.sessionState.toString());
            if (space.recentlyClosed.size() > 20) space.recentlyClosed.remove(20);
        }
        if (tab.session.isOpen()) tab.session.close();
        if (owner.tabs.isEmpty() && privateSpace != null) { leavePrivate(); return; }
        if (owner.tabs.isEmpty()) openTab(BLANK, store.active.containerId);
        else if (owner.selected == tab) {
            Tab other = split == null ? null : findTab(split.first().equals(tab.id) ? split.second() : split.first());
            select(other == null ? owner.tabs.get(owner.tabs.size() - 1) : other);
        }
        snapshotTabs();
        scheduleChanges();
        updateToolbar();
        show(screen);
    }

    private void closeWebsiteTab(Space space, SpaceTabs owner, Tab tab) {
        boolean activeSpace = currentSpace() == space && tabs() == owner;
        boolean selected = owner.selected == tab;
        releaseTab(tab);
        owner.tabs.remove(tab);
        space.splits.removeIf(split -> split.contains(tab.id));
        boolean returned = selected && activeSpace && screen == Screen.PAGE && returnToTabOpener(tab);
        Tab fallback = owner.tabs.isEmpty() ? null : owner.tabs.get(owner.tabs.size() - 1);
        if (returned && currentSpace() != space) owner.selected = fallback;
        if (selected && !returned) {
            if (fallback != null) {
                if (activeSpace) select(fallback);
                else owner.selected = fallback;
            } else if (activeSpace) {
                if (space == privateSpace) {
                    leavePrivate();
                    return;
                }
                openTab(BLANK, space.containerId);
            } else {
                owner.selected = null;
            }
        }
        if (activeSpace && currentSpace() == space) show(screen);
        snapshotTabs();
        scheduleChanges();
    }

    private void saveAndRefresh() {
        store.save();
        scheduleChanges();
        show(screen);
    }

    private SpaceBackdrop backdrop() {
        return backdrop(currentSpace());
    }

    private SpaceBackdrop backdrop(Space space) {
        return new SpaceBackdrop(prefs.palette(space), prefs.gradient(space), space.theme, ui.light,
                prefs.texture(space).paint(getResources()));
    }

    private int accent() {
        return accent(currentSpace());
    }

    private int accent(Space space) {
        int[] stops = space == null ? new int[0] : prefs.gradient(space);
        int color = stops.length > 0 ? stops[0] : COLORS[space == null ? 2 : prefs.palette(space)];
        return themeAccent(color, stops.length > 0);
    }

    private int themeAccent(int color, boolean fromGradient) {
        if (ui.light) return tint(color, 0xff161124, .62f);
        return fromGradient ? tint(color, Color.WHITE, .52f) : color;
    }

    private String tabTitle(Tab tab) {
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

    private static void singleLine(TextView text) {
        text.setSingleLine();
        text.setEllipsize(TextUtils.TruncateAt.END);
    }

    private String addressUrl(String value) {
        if ("about:license".equals(value)) return value;
        if (isWebUrl(value)) return value;
        String shortcut = store.searchShortcuts.resolve(value);
        if (shortcut != null) return shortcut;
        if (!value.contains(" ") && isWebUrl("https://" + value)
                && (value.contains(".") || value.startsWith("localhost"))) {
            return "https://" + value;
        }
        String base = switch (store.searchEngine) {
            case "Google" -> "https://www.google.com/search?q=";
            case "Bing" -> "https://www.bing.com/search?q=";
            case "Brave" -> "https://search.brave.com/search?q=";
            default -> "https://duckduckgo.com/?q=";
        };
        return base + Uri.encode(value);
    }

    private static boolean isWebUrl(String value) {
        Uri uri = Uri.parse(value);
        return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                && uri.getHost() != null && !uri.getHost().isEmpty();
    }

    private void hideKeyboard() {
        ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(address.getWindowToken(), 0);
        address.clearFocus();
        root.requestFocus();
    }

    private boolean returnToTabOpener(Tab tab) {
        TabOpener opener = tab.opener;
        if (opener == null) return false;
        Space currentSpace = currentSpace();
        Space space = currentSpace.id.equals(opener.spaceId()) ? currentSpace
                : privateSpace == null ? spaceById(opener.spaceId()) : null;
        if (space == null || spaceLocks.requiresUnlock(space)) return false;
        SpaceTabs owner = space == currentSpace ? tabs() : sessions.get(space.id);
        if (owner == null) return false;
        Tab parent = owner.tabs.stream().filter(item -> item.id.equals(opener.tabId())).findFirst().orElse(null);
        if (parent == null || parent == tab) return false;
        if (space != currentSpace) store.active = space;
        select(parent);
        if (space != currentSpace) show(Screen.PAGE);
        snapshotTabs();
        return true;
    }

    private void navigateBack() {
        if (pinPreview != null) {
            dismissPinPreview();
            return;
        }
        if (pageContextMenu != null) {
            dismissPageContextMenu();
            return;
        }
        if (fullscreenSession != null) {
            leaveFullscreen();
            return;
        }
        if (sidebarPresentation == WorkspaceSidebar.Presentation.FLOATING) {
            dismissFloatingSidebar();
            updateWorkspaceSidebar();
            return;
        }
        if (findBar != null) { closeFinder(); return; }
        if (address.hasFocus()) { hideKeyboard(); return; }
        if (screen == settingsSearchDestination) {
            show(Screen.SETTINGS);
            return;
        }
        switch (screen) {
            case GESTURE_TUTORIALS, SYNC, SPACES, CONTAINERS, APPEARANCE, BROWSING, PRIVACY, SITES, INTEGRATIONS,
                    LAYOUT_BACKUP -> show(Screen.SETTINGS);
            case ROUTING, SPACE_SETTINGS -> show(Screen.SPACES);
            case APP_LINK_CHOICES -> show(Screen.SPACE_SETTINGS);
            case ROUTING_RULE -> show(Screen.ROUTING);
            case CONTAINER_SETTINGS -> show(Screen.CONTAINERS);
            case PAYMENT_CARDS -> show(Screen.PRIVACY);
            case SEARCH_SHORTCUTS, HARDWARE_SHORTCUTS -> show(Screen.BROWSING);
            case SEARCH_SHORTCUT -> show(Screen.SEARCH_SHORTCUTS);
            case SETTINGS -> settingsBack(returnFromSettings);
            case RECENTLY_CLOSED -> show(Screen.HISTORY);
            case HISTORY, BOOKMARKS, PASSWORDS -> show(libraryBack);
            case DOWNLOADS -> show(downloadsBack());
            case LIVE_FOLDER_SETTINGS -> show(liveFolderPage.back());
            case SPACE -> {
                if (privateSpace != null) {
                    ui.haptics.play(root);
                    leavePrivate();
                } else leaveBrowserTask();
            }
            case PAGE -> {
                Tab tab = current();
                if (compactPage()) leaveBrowserTask();
                else if (tab.canGoBack) tab.session.goBack();
                else if (tab.id.equals(externalTabId)) leaveBrowserTask();
                else if (tab.opener != null) closeWebsiteTab(currentSpace(), tabs(), tab);
                else show(Screen.SPACE);
            }
        }
    }

    private void leaveBrowserTask() {
        if (miniBrowser != null) dismissMiniBrowser();
        externalTabId = null;
        if (!moveTaskToBack(false)) finish();
    }

    @Override protected void onDestroy() {
        clearSidebarSwipe();
        root.removeCallbacks(idleSpaceLock);
        if (spaceAuthentication != null) spaceAuthentication.cancel();
        liveFolders.close();
        for (WebExtension.Port port : new ArrayList<>(routingPorts.keySet())) port.disconnect();
        routingPorts.clear();
        root.removeCallbacks(saveTabState);
        root.removeCallbacks(hideDownload);
        cancelDownloadAbsorption();
        downloadShortcut.animate().cancel();
        browser.removeCallbacks(sampleSiteColor);
        if (updates != null) updates.close();
        dismissLinkPreview();
        dismissSheet();
        if (miniBrowser != null) discardMiniBrowser();
        if (websiteDownloads != null) websiteDownloads.close();
        if (runtime.getAutocompleteStorageDelegate() == formPrompts) runtime.setAutocompleteStorageDelegate(null);
        discardPrivate();
        if (login != null) login.close();
        siteIcons.close();
        releasePanes();
        for (SpaceTabs owner : sessions.values()) {
            for (Tab tab : owner.tabs) if (tab.session.isOpen()) tab.session.close();
        }
        super.onDestroy();
    }
}
