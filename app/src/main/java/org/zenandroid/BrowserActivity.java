package org.zenandroid;

import static org.zenandroid.ZenChrome.*;
import static org.zenandroid.WorkspaceStore.*;

import android.content.Context;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import static android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD;
import static android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.LinearLayout;
import android.graphics.drawable.GradientDrawable;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions;
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning;

import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSessionSettings;
import org.mozilla.geckoview.GeckoView;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;

public final class BrowserActivity extends ComponentActivity {
    private static final String BLANK = "about:blank";
    private static GeckoRuntime runtime;

    private enum Screen { PAGE, SPACE, SETTINGS, APPEARANCE, BROWSING, PRIVACY, SITES, SYNC, SPACES, CONTAINERS, BOOKMARKS, HISTORY }

    private static final class SpaceTabs {
        final ArrayList<Tab> tabs = new ArrayList<>();
        Tab selected;
    }

    private static final class Tab {
        final GeckoSession session;
        final String containerId;
        String url;
        String title = "";
        boolean desktop;
        int scrollY;
        boolean canGoBack;
        boolean canGoForward;

        Tab(GeckoSession session, String containerId, String url) {
            this.session = session;
            this.containerId = containerId;
            this.url = url;
        }
    }

    private final HashMap<String, SpaceTabs> sessions = new HashMap<>();
    private WorkspaceStore store;
    private ZenChrome ui;
    private BrowserPreferences prefs;
    private Space privateSpace;
    private LinearLayout findBar;
    private GeckoSession findSession;
    private Screen screen = Screen.SPACE;
    private Screen returnFromSettings = Screen.SPACE;
    private LinearLayout root;
    private LinearLayout toolbar;
    private LinearLayout chromePage;
    private FrameLayout content;
    private PageView browser;
    private ZenPanel sheet;
    private ImageView addressIcon;
    private LinearLayout field;
    private boolean barHidden;
    private EditText address;
    private FrameLayout tabsButton;
    private TextView tabCount;
    private View pageMenu;
    private SiteIcons siteIcons;
    private MozillaSync sync;
    private AppUpdates updates;
    private AccountLogin login;
    private LoginPrompts formPrompts;
    private Screen libraryBack;
    private ProgressBar progress;
    private boolean foreground;
    private boolean firstStart = true;
    private boolean changesPending;
    private final Runnable automaticSync = this::runAutomaticSync;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new ZenChrome(this);
        prefs = new BrowserPreferences(this);
        updateColors();
        store = new WorkspaceStore(getSharedPreferences("spaces", MODE_PRIVATE));
        if (runtime == null) runtime = GeckoRuntime.create(getApplicationContext());

        prefs.applyRuntime(runtime);
        siteIcons = new SiteIcons(this, runtime);
        sync = MozillaSync.get(this);
        formPrompts = new LoginPrompts(sync, () -> foreground && screen == Screen.PAGE && privateSpace == null
                && current() != null ? current().session : null, () -> current().url,
                title -> newSheet(ui.icon(R.drawable.ic_lock, accent(), null, null), title, true),
                (type, saved) -> {
                    if (isDestroyed() || isFinishing()) return;
                    toast(saved ? type + " saved" : "Could not save " + type.toLowerCase(Locale.ROOT));
                    if (saved) scheduleChanges();
                });
        configureAutofill();
        root = ui.column();
        root.setFocusableInTouchMode(true);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                var safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            } else {
                view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });

        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        ImageView pull = ui.icon(R.drawable.ic_refresh, TEXT, "Pull to refresh", null);
        pull.setBackground(ui.surface(PANEL, 22));
        pull.setElevation(ui.dp(6));
        pull.setVisibility(View.GONE);
        browser = new PageView(this, ui, pull, () -> {
            if (screen == Screen.PAGE && current().scrollY <= 0 && isWebUrl(current().url)) {
                current().session.reload();
            }
        });
        browser.setActivityContextDelegate(() -> this);
        browser.setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW);
        content.addView(browser, new FrameLayout.LayoutParams(-1, -1));
        content.addView(pull, new FrameLayout.LayoutParams(ui.dp(44), ui.dp(44), Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        chromePage = ui.column();
        content.addView(chromePage, new FrameLayout.LayoutParams(-1, -1));
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setVisibility(View.GONE);
        content.addView(progress, new FrameLayout.LayoutParams(-1, ui.dp(3), Gravity.TOP));
        setupToolbar();
        updates = new AppUpdates(this, ui, root);
        setContentView(root);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                navigateBack();
            }
        });
        root.requestFocus();
        root.requestApplyInsets();
        restoreSpace();
        show(prefs.choice("startup") == 1 && !BLANK.equals(current().url) ? Screen.PAGE : Screen.SPACE);
        if (state == null) openExternal(getIntent());
    }

    private void setupToolbar() {
        toolbar = ui.row();
        toolbar.setPadding(ui.dp(13), ui.dp(4), ui.dp(8), ui.dp(4));

        field = ui.row();
        field.setBackground(ui.surface(TILE, 16));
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
            updateBar(true);
        });
        address.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_GO) return false;
            String value = address.getText().toString().trim();
            if (!value.isEmpty()) {
                hideKeyboard();
                String destination = addressUrl(value);
                if (screen == Screen.SPACE && !BLANK.equals(current().url)) {
                    openTab(destination, currentSpace().containerId);
                } else {
                    current().url = destination;
                    current().session.loadUri(destination);
                    updateToolbar();
                }
                show(Screen.PAGE);
            }
            return true;
        });
        field.addView(address, new LinearLayout.LayoutParams(0, -1, 1));
        toolbar.addView(field, new LinearLayout.LayoutParams(0, ui.dp(46), 1));

        tabsButton = new FrameLayout(this);
        tabCount = ui.title("1", 13);
        tabCount.setGravity(Gravity.CENTER);
        tabCount.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        tabCount.setAutoSizeTextTypeUniformWithConfiguration(9, 13, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        tabsButton.addView(tabCount, new FrameLayout.LayoutParams(ui.dp(25), ui.dp(25), Gravity.CENTER));
        ui.action(tabsButton, Color.TRANSPARENT, 13, () -> {
            hideKeyboard();
            show(screen == Screen.SPACE && !BLANK.equals(current().url) ? Screen.PAGE : Screen.SPACE);
        });
        LinearLayout.LayoutParams tabSize = new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48));
        tabSize.setMarginStart(ui.dp(7));
        toolbar.addView(tabsButton, tabSize);
        pageMenu = ui.icon(R.drawable.ic_menu, TEXT, "Page menu", this::showPageMenu);
        toolbar.addView(pageMenu, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));

    }

    private void positionBar(Screen next) {
        toolbar.animate().cancel();
        toolbar.setTranslationY(0);
        barHidden = false;
        if (toolbar.getParent() instanceof android.view.ViewGroup parent) parent.removeView(toolbar);
        boolean page = next == Screen.PAGE;
        boolean top = prefs.choice("toolbar") == 1;
        toolbar.setVisibility(page || next == Screen.SPACE ? View.VISIBLE : View.GONE);
        tabsButton.setVisibility(page ? View.VISIBLE : View.GONE);
        pageMenu.setVisibility(page ? View.VISIBLE : View.GONE);
        toolbar.setElevation(page ? ui.dp(9) : 0);
        toolbar.setClickable(page);
        field.setBackground(ui.surface(page ? Color.TRANSPARENT : TILE, 16));
        if (page) {
            toolbar.setPadding(ui.dp(10), 0, ui.dp(3), 0);
            toolbar.setBackground(backdrop(false));
            toolbar.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View view, android.graphics.Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), view.getHeight() / 2f);
                }
            });
            toolbar.setClipToOutline(true);
            GradientDrawable edge = new GradientDrawable();
            edge.setStroke(ui.dp(1), ui.resolve(LINE));
            edge.setCornerRadius(ui.dp(28));
            toolbar.setForeground(edge);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, ui.dp(56),
                    (top ? Gravity.TOP : Gravity.BOTTOM) | Gravity.CENTER_HORIZONTAL);
            int margin = ui.dp(12);
            params.setMargins(margin, margin, margin, margin);
            content.addView(toolbar, params);
            updateBar(false);
        } else {
            toolbar.setClipToOutline(false);
            toolbar.setForeground(null);
            toolbar.setBackground(null);
            toolbar.setPadding(ui.dp(15), ui.dp(4), ui.dp(15), ui.dp(6));
            root.addView(toolbar, top ? 0 : -1, new LinearLayout.LayoutParams(-1, ui.dp(60)));
        }
    }

    private void updateBar(boolean animate) {
        if (screen != Screen.PAGE || findBar != null || current() == null) return;
        int offset = current().scrollY;
        boolean hide = !address.hasFocus() && offset > (barHidden ? 0 : ui.dp(8));
        if (hide == barHidden) return;
        barHidden = hide;
        float end = hide ? ui.dp(prefs.choice("toolbar") == 1 ? -88 : 88) : 0;
        toolbar.animate().cancel();
        if (animate) toolbar.animate().translationY(end).setDuration(175).start();
        else toolbar.setTranslationY(end);
    }

    private Space currentSpace() {
        return privateSpace == null ? store.active : privateSpace;
    }

    private void enterPrivate() {
        hideKeyboard();
        snapshotTabs();
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        String id = UUID.randomUUID().toString();
        privateSpace = new Space(id, "Private", id, 2);
        openTab(BLANK, id);
        show(Screen.SPACE);
    }

    private void discardPrivate() {
        if (privateSpace == null) return;
        closeFinder();
        browser.releaseSession();
        SpaceTabs owner = sessions.remove(privateSpace.id);
        for (Tab tab : owner.tabs) if (tab.session.isOpen()) tab.session.close();
        owner.tabs.clear();
        owner.selected = null;
        runtime.getStorageController().clearDataForSessionContext(privateSpace.containerId);
        privateSpace = null;
        address.setText("");
    }

    private void leavePrivate() {
        hideKeyboard();
        discardPrivate();
        restoreSpace();
        show(Screen.SPACE);
        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
    }

    @Override protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        openExternal(intent);
    }

    private void openExternal(android.content.Intent intent) {
        if (!android.content.Intent.ACTION_VIEW.equals(intent.getAction())) return;
        String link = intent.getDataString();
        if (link == null || !isWebUrl(link) || Uri.parse(link).getUserInfo() != null) return;
        hideKeyboard();
        openTab(link, currentSpace().containerId);
        show(Screen.PAGE);
    }

    private void openFinder(GeckoSession session) {
        closeFinder();
        findSession = session;
        var finder = session.getFinder();
        finder.setDisplayFlags(GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL);
        findBar = ui.row();
        findBar.setPadding(ui.dp(14), 0, ui.dp(8), 0);
        EditText query = new EditText(this);
        query.setHint("Find in page");
        query.setSingleLine();
        query.setSaveEnabled(false);
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        query.setTextColor(ui.resolve(TEXT));
        query.setHintTextColor(ui.resolve(MUTED));
        query.setTextSize(15);
        query.setBackground(null);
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
        findBar.addView(ui.icon(R.drawable.ic_back, TEXT, "Previous match", () -> search.accept(true)), square(46));
        findBar.addView(ui.icon(R.drawable.ic_next, TEXT, "Next match", () -> search.accept(false)), square(46));
        findBar.addView(ui.icon(R.drawable.ic_close, TEXT, "Close find", this::closeFinder), square(46));
        toolbar.setVisibility(View.GONE);
        root.addView(findBar, new LinearLayout.LayoutParams(-1, ui.dp(54)));
        query.requestFocus();
        query.post(() -> getSystemService(InputMethodManager.class).showSoftInput(query, 0));
    }

    private void closeFinder() {
        if (findBar == null) return;
        if (findSession.isOpen()) findSession.getFinder().clear();
        root.removeView(findBar);
        findBar = null;
        findSession = null;
        toolbar.setVisibility(View.VISIBLE);
        hideKeyboard();
        updateBar(false);
    }

    private SpaceTabs tabs() {
        return tabsFor(currentSpace());
    }

    private SpaceTabs tabsFor(Space space) {
        return sessions.computeIfAbsent(space.id, id -> new SpaceTabs());
    }

    private Tab current() {
        return tabs().selected;
    }

    private void openTab(String url, String containerId) {
        Tab tab = createTab(currentSpace(), url, containerId);
        tab.session.open(runtime);
        select(tab);
        if (!BLANK.equals(url)) tab.session.loadUri(url);
    }

    private Tab createTab(Space space, String url, String containerId) {
        SpaceTabs owner = tabsFor(space);
        GeckoSession session = new GeckoSession(new GeckoSessionSettings.Builder()
                .usePrivateMode(space == privateSpace).contextId(containerId).build());
        if (space != privateSpace) session.setPromptDelegate(formPrompts);
        Tab tab = new Tab(session, containerId, url);
        tab.desktop = prefs.enabled("desktop", false);
        prefs.applySession(session, tab.desktop);
        owner.tabs.add(tab);
        session.setScrollDelegate(new GeckoSession.ScrollDelegate() {
            @Override public void onScrollChanged(GeckoSession session, int x, int y) {
                tab.scrollY = Math.max(0, y);
                if (current() == tab) updateBar(true);
            }
        });
        session.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override public void onLocationChange(GeckoSession session, String url,
                    java.util.List<GeckoSession.PermissionDelegate.ContentPermission> permissions,
                    Boolean hasUserGesture) {
                if (url == null) return;
                if (screen == Screen.PAGE && current() == tab && !url.equals(tab.url)) dismissSheet();
                tab.url = url;
                if (current() == tab && !address.hasFocus()) updateToolbar();
            }

            @Override public void onCanGoBack(GeckoSession session, boolean canGoBack) {
                tab.canGoBack = canGoBack;
            }

            @Override public void onCanGoForward(GeckoSession session, boolean canGoForward) {
                tab.canGoForward = canGoForward;
            }

            @Override public GeckoResult<GeckoSession> onNewSession(GeckoSession session, String uri) {
                if (sessions.get(space.id) != owner || uri == null || !isWebUrl(uri) || !prefs.enabled("newWindows", true)) return GeckoResult.fromValue(null);
                Tab child = createTab(space, uri, containerId);
                if (currentSpace() == space && current() == tab && screen == Screen.PAGE) {
                    browser.post(() -> {
                        if (currentSpace() == space && current() == tab && screen == Screen.PAGE
                                && child.session.isOpen()) select(child);
                    });
                }
                return GeckoResult.fromValue(child.session);
            }
        });
        session.setProgressDelegate(new GeckoSession.ProgressDelegate() {
            @Override public void onPageStart(GeckoSession session, String url) {
                tab.scrollY = 0;
                if (screen == Screen.PAGE && current() == tab) {
                    dismissSheet();
                    updateBar(true);
                }
            }

            @Override public void onProgressChange(GeckoSession session, int value) {
                if (current() != tab || screen != Screen.PAGE) return;
                progress.setVisibility(value >= 100 ? View.GONE : View.VISIBLE);
                progress.setProgress(value);
            }

            @Override public void onPageStop(GeckoSession session, boolean success) {
                if (current() == tab) progress.setVisibility(View.GONE);
                if (!success || !owner.tabs.contains(tab) || !isWebUrl(tab.url)) return;
                if (session.getSettings().getUsePrivateMode()) return;
                siteIcons.visited(tab.url);
                if (prefs.enabled("history", true)) {
                    store.visited(new Shortcut(tabTitle(tab), tab.url, tab.containerId));
                    sync.visited(tabTitle(tab), tab.url);
                }
                snapshotTabs();
                scheduleChanges();
                if (screen == Screen.SPACE && space == store.active && !address.hasFocus()) show(screen);
            }
        });
        session.setContentDelegate(new GeckoSession.ContentDelegate() {
            @Override public void onTitleChange(GeckoSession session, String title) {
                tab.title = title == null ? "" : title;
            }

            @Override public void onContextMenu(GeckoSession session, int x, int y, ContextElement element) {
                if (privateSpace != null || tab != current() || screen != Screen.PAGE
                        || element.linkUri == null || !isWebUrl(element.linkUri)) return;
                popup(R.drawable.ic_globe, "Open link").icons(R.drawable.ic_plus, R.drawable.ic_container)
                        .setItems(new String[]{"New tab", "New tab in Container"}, (dialog, index) -> {
                            if (index == 0) openTab(element.linkUri, tab.containerId);
                            else chooseContainerId("Open link in Container",
                                    id -> openTab(element.linkUri, id));
                        }).show();
            }
        });
        return tab;
    }

    private void select(Tab tab) {
        dismissSheet();
        browser.resetPull();
        if (!tab.session.isOpen()) {
            tab.session.open(runtime);
            if (isWebUrl(tab.url)) tab.session.loadUri(tab.url);
        }
        if (browser.getSession() != tab.session) {
            browser.releaseSession();
            browser.setSession(tab.session);
        }
        tabs().selected = tab;
        updateToolbar();
        updateBar(false);
    }

    private void updateToolbar() {
        Tab tab = current();
        if (tab == null) return;
        String value = screen == Screen.SPACE || BLANK.equals(tab.url) ? "" : tab.url;
        String host = Uri.parse(value).getHost();
        address.setText(prefs.enabled("fullUrl", false) || address.hasFocus() || host == null || value.startsWith("http://") ? value : host);
        if (address.hasFocus()) address.selectAll();
        int count = (int) tabs().tabs.stream().filter(item -> isWebUrl(item.url)).count();
        tabCount.setText(count > 99 ? "99+" : NumberFormat.getIntegerInstance().format(count));
        tabsButton.setContentDescription("Spaces and tabs, " + count + (privateSpace == null ? "" : " private")
                + (count == 1 ? " tab open" : " tabs open"));
    }

    private void restoreSpace() {
        Space space = store.active;
        if (tabs().tabs.isEmpty()) {
            for (Shortcut page : space.pages) {
                if (!isWebUrl(page.url())) continue;
                Tab tab = createTab(space, page.url(), page.containerId());
                tab.title = page.title();
            }
        }
        if (tabs().tabs.isEmpty()) openTab(BLANK, space.containerId);
        else if (current() == null) {
            select(tabs().tabs.get(Math.max(0, Math.min(space.selected, tabs().tabs.size() - 1))));
        } else select(current());
    }

    private void snapshotTabs() {
        for (Space space : store.spaces) {
            SpaceTabs owner = sessions.get(space.id);
            if (owner == null || owner.tabs.isEmpty()) continue;
            space.pages.clear();
            space.selected = 0;
            for (Tab tab : owner.tabs) {
                if (!isWebUrl(tab.url)) continue;
                if (tab == owner.selected) space.selected = space.pages.size();
                space.pages.add(new Shortcut(tabTitle(tab), tab.url, tab.containerId));
            }
        }
        store.save();
    }

    @Override protected void onStart() {
        super.onStart();
        if (privateSpace == null) updates.start(prefs.enabled("updateChecks", true));
        foreground = true;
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

    @Override protected void onStop() {
        foreground = false;
        dismissSheet();
        root.removeCallbacks(automaticSync);
        snapshotTabs();
        super.onStop();
    }

    private void switchSpace(Space next) {
        hideKeyboard();
        store.active = next;
        restoreSpace();
        snapshotTabs();
        show(Screen.SPACE);
    }

    private void show(Screen next) {
        dismissSheet();
        browser.resetPull();
        closeFinder();
        screen = next;
        int color = accent();
        root.setBackground(backdrop(prefs.enabled("art", true) && next == Screen.SPACE && tabs().tabs.size() < 5));
        progress.setVisibility(View.GONE);
        if (!address.hasFocus()) updateToolbar();
        browser.setVisibility(next == Screen.PAGE ? View.VISIBLE : View.INVISIBLE);
        chromePage.setVisibility(next == Screen.PAGE ? View.GONE : View.VISIBLE);
        positionBar(next);
        addressIcon.setImageResource(privateSpace == null ? R.drawable.ic_search : R.drawable.ic_private);
        addressIcon.setColorFilter(next == Screen.PAGE || privateSpace != null ? color : ui.resolve(MUTED));
        address.setImportantForAutofill(privateSpace == null ? View.IMPORTANT_FOR_AUTOFILL_AUTO : View.IMPORTANT_FOR_AUTOFILL_NO);
        address.setHint(privateSpace == null ? "Search or enter address" : "Private search or address");
        address.setImeOptions(EditorInfo.IME_ACTION_GO |
                (privateSpace != null ? EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING : 0));
        int ink = privateSpace == null ? ui.resolve(TEXT) : color;
        GradientDrawable outline = new GradientDrawable();
        outline.setCornerRadius(ui.dp(6));
        outline.setStroke(ui.dp(1.7f), ink);
        tabCount.setBackground(outline);
        tabCount.setTextColor(ink);
        chromePage.removeAllViews();

        switch (next) {
            case PAGE -> { }
            case SPACE -> renderSpace();
            case SETTINGS -> renderSettings();
            case APPEARANCE -> renderAppearance();
            case BROWSING -> renderBrowsing();
            case PRIVACY -> renderPrivacy();
            case SITES -> renderSites();
            case SYNC -> renderSync();
            case SPACES -> renderSpaceSettings();
            case CONTAINERS -> renderContainers();
            case HISTORY, BOOKMARKS -> renderLibrary(screen == Screen.HISTORY);
        }
    }

    private void renderSpace() {
        Space space = currentSpace();
        LinearLayout header = ui.row();
        header.setPadding(ui.dp(20), ui.dp(8), ui.dp(12), ui.dp(6));
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.zen_logo);
        if (ui.light) logo.setColorFilter(ui.resolve(TEXT));
        logo.setScaleType(ImageView.ScaleType.FIT_START);
        logo.setContentDescription("Zen Android");
        header.addView(logo, new LinearLayout.LayoutParams(0, ui.dp(31), 1));
        if (privateSpace == null) {
            header.addView(ui.icon(R.drawable.ic_settings, TEXT, "Settings", this::openSettings), square(48));
        }
        chromePage.addView(header);

        SpaceGestureFrame swipe = new SpaceGestureFrame();
        LinearLayout list = scrollBody(swipe, 17);
        chromePage.addView(swipe, new LinearLayout.LayoutParams(-1, 0, 1));
        ArrayList<Shortcut> tiles = privateSpace == null ? store.essentialsFor(space.containerId) : new ArrayList<>();
        LinearLayout heading = ui.row();
        heading.addView(ui.icon(spaceIcon(space), MUTED, null, null), square(34));
        TextView title = ui.title(space.name, 19);
        singleLine(title);
        title.setPadding(ui.dp(5), 0, 0, 0);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        if (privateSpace == null) heading.addView(ui.icon(R.drawable.ic_plus, MUTED, "Add Essential", this::addEssential), square(48));
        list.addView(heading);
        if (privateSpace != null) {
            TextView privateHelp = ui.text("Swipe right to end this session and clear private site data.", 14, MUTED);
            privateHelp.setPadding(ui.dp(7), ui.dp(10), ui.dp(7), ui.dp(10));
            list.addView(privateHelp);
        } else if (!tiles.isEmpty()) addEssentials(list, tiles);
        else list.addView(settingRow(R.drawable.ic_plus, "Add an Essential", null, this::addEssential));
        addDivider(list, 12);
        for (Shortcut pin : space.pins) addPin(list, space, pin);
        if (!space.pins.isEmpty()) addDivider(list, 8);

        LinearLayout newTab = ui.row();
        newTab.addView(ui.icon(R.drawable.ic_plus, TEXT, null, null), square(42));
        newTab.addView(ui.title("New tab", 16), new LinearLayout.LayoutParams(0, -2, 1));
        ui.action(newTab, TILE, 15, () -> startNewTab(space.containerId));
        if (privateSpace == null) newTab.setOnLongClickListener(view -> {
            chooseContainerId("New tab in Container", this::startNewTab);
            return true;
        });
        list.addView(newTab, new LinearLayout.LayoutParams(-1, ui.dp(51)));
        for (Tab tab : tabs().tabs) {
            if (isWebUrl(tab.url)) addTab(list, tab);
        }
        {
            LinearLayout dots = ui.row();
            dots.setGravity(Gravity.CENTER);
            int total = store.spaces.size() + 1;
            dots.setContentDescription("Space " + (privateSpace != null ? total : store.spaces.indexOf(space) + 1)
                    + " of " + total + ", Private on the right");
            for (Space item : store.spaces) {
                View dot = new View(this);
                dot.setBackground(ui.surface(item == space ? TEXT : ui.light ? 0x55000000 : 0x55ffffff, 4));
                LinearLayout.LayoutParams size = square(item == space ? 7 : 5);
                size.setMargins(ui.dp(4), 0, ui.dp(4), 0);
                dots.addView(dot, size);
            }
            ImageView privateDot = ui.icon(R.drawable.ic_private, privateSpace != null ? accent() : MUTED, null, null);
            privateDot.setScaleType(ImageView.ScaleType.FIT_CENTER);
            privateDot.setAlpha(privateSpace == null ? .6f : 1f);
            privateDot.setPadding(ui.dp(4), 0, 0, 0);
            dots.addView(privateDot, new LinearLayout.LayoutParams(ui.dp(20), ui.dp(16)));
            chromePage.addView(dots, new LinearLayout.LayoutParams(-1, ui.dp(28)));
        }
    }

    private LinearLayout.LayoutParams square(int size) {
        return new LinearLayout.LayoutParams(ui.dp(size), ui.dp(size));
    }

    private int spaceIcon(Space space) {
        if (space == privateSpace) return R.drawable.ic_private;
        if (space.icon.endsWith("/briefcase.svg")) return R.drawable.ic_work;
        if (space.icon.endsWith("/home.svg")) return R.drawable.ic_home;
        return store.container(space.containerId).drawable();
    }

    private View siteIcon(String url, String title, int size, String id) {
        FrameLayout icon = new FrameLayout(this);
        TextView label = ui.title(monogram(url, title), size * 2 / 3);
        label.setGravity(Gravity.CENTER);
        label.setBackground(ui.surface(tint(ui.resolve(PANEL), COLORS[Math.floorMod(url.hashCode(), COLORS.length)], .35f), 8));
        icon.addView(label, new FrameLayout.LayoutParams(-1, -1));
        ImageView image = new ImageView(this);
        image.setTag(label);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setBackground(ui.surface(Color.TRANSPARENT, 6));
        image.setClipToOutline(true);
        icon.addView(image, new FrameLayout.LayoutParams(-1, -1));
        siteIcons.bind(image, url, id);
        return icon;
    }

    private void addEssentials(LinearLayout list, ArrayList<Shortcut> tiles) {
        int columns = prefs.columns();
        for (int start = 0; start < tiles.size(); start += columns) {
            LinearLayout row = ui.row();
            int end = Math.min(start + columns, tiles.size());
            for (int i = start; i < end; i++) {
                Shortcut item = tiles.get(i);
                FrameLayout tile = new FrameLayout(this);
                tile.addView(siteIcon(item.url(), item.title(), 29, item.id()),
                        new FrameLayout.LayoutParams(ui.dp(29), ui.dp(29), Gravity.CENTER));
                tile.setContentDescription(item.title());
                tile.setTooltipText(item.title());
                ui.action(tile, item.matches(current().url, current().containerId) ? SELECTED : TILE, 15,
                        () -> openShortcut(item));
                tile.setOnLongClickListener(view -> {
                    editShortcut(tiles, item);
                    return true;
                });
                LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, ui.dp(62), 1);
                if (i > start) size.setMarginStart(ui.dp(7));
                row.addView(tile, size);
            }
            row.setPadding(0, 0, 0, ui.dp(7));
            list.addView(row);
        }
    }

    private void addEssential() {
        if (isWebUrl(current().url)) {
            popup(R.drawable.ic_layout, "Add Essential").icons(R.drawable.ic_tabs, R.drawable.ic_globe)
                    .setItems(new String[]{"Current page", "Enter address"}, (dialog, index) -> {
                        if (index == 0) saveShortcut(current(), true);
                        else enterEssential();
                    }).show();
        } else enterEssential();
    }

    private void enterEssential() {
        popup(R.drawable.ic_globe, "Website address").input("", true, value -> {
            String url = isWebUrl(value) ? value : "https://" + value;
            if (!isWebUrl(url) || value.contains(" ") || Uri.parse(url).getUserInfo() != null) {
                toast("Enter a website address");
                return;
            }
            String context = store.active.containerId;
            ArrayList<Shortcut> tiles = store.essentialsFor(context);
            if (tiles.stream().noneMatch(tile -> tile.url().equals(url))) {
                tiles.add(new Shortcut(Uri.parse(url).getHost(), url, context));
                saveAndRefresh();
            }
        }).show();
    }

    private void editShortcut(ArrayList<Shortcut> list, Shortcut item) {
        popup(R.drawable.ic_bookmark, item.title())
                .icons(R.drawable.ic_type, R.drawable.ic_pin, R.drawable.ic_trash)
                .setItems(new String[]{"Rename", "Move to front", "Remove"}, (dialog, index) -> {
                    if (index == 0) askName("Rename", item.title(), name -> {
                        if (!list.contains(item)) return;
                        list.set(list.indexOf(item), new Shortcut(item.id(), name, item.url(), item.containerId()));
                        if (list == store.bookmarks) sync.editMobile(item, name, false, this::libraryChanged);
                        saveAndRefresh();
                    });
                    else if (index == 1) {
                        if (!list.remove(item)) return;
                        list.add(0, item);
                        if (list == store.bookmarks) sync.editMobile(item, null, true, this::libraryChanged);
                        saveAndRefresh();
                    } else removeShortcut(list, item, list == store.bookmarks && sync.getBookmarksEnabled()
                            ? "Remove bookmark from synced devices?" : "Remove shortcut");
                }).show();
    }

    private void addPin(LinearLayout list, Space space, Shortcut item) {
        LinearLayout row = settingRow(R.drawable.ic_pin, item.title(), item.containerId().equals(space.containerId) ? null : store.containerName(item.containerId()),
                () -> openShortcut(item));
        row.setOnLongClickListener(view -> {
            editShortcut(space.pins, item);
            return true;
        });
        list.addView(row, new LinearLayout.LayoutParams(-1, ui.dp(53)));
    }

    private void addTab(LinearLayout list, Tab tab) {
        LinearLayout row = ui.row();
        LinearLayout open = ui.row();
        LinearLayout.LayoutParams mark = square(22);
        mark.setMargins(ui.dp(10), 0, ui.dp(11), 0);
        open.addView(privateSpace == null ? siteIcon(tab.url, tab.title, 22, null)
                : ui.icon(R.drawable.ic_private, accent(), null, null), mark);
        LinearLayout text = rowText(tabTitle(tab), tab.containerId.equals(currentSpace().containerId) ? null : store.containerName(tab.containerId));
        open.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        open.setContentDescription(tabTitle(tab) + ", " + store.containerName(tab.containerId)
                + " container" + (tab == current() ? ", current tab" : ""));
        ui.action(open, Color.TRANSPARENT, 12, () -> {
            select(tab);
            show(Screen.PAGE);
        });
        if (privateSpace == null) open.setOnLongClickListener(view -> {
            showTabSheet(tab, false);
            return true;
        });
        row.addView(open, new LinearLayout.LayoutParams(0, -1, 1));
        row.addView(ui.icon(R.drawable.ic_close, MUTED, "Close " + tabTitle(tab), () -> closeTab(tab)),
                new LinearLayout.LayoutParams(ui.dp(48), -1));
        if (tab == current()) row.setBackground(ui.surface(SELECTED, 12));
        list.addView(row, new LinearLayout.LayoutParams(-1, ui.dp(prefs.enabled("compact", false) ? 48 : 56)));
    }

    private final class SpaceGestureFrame extends FrameLayout {
        private float startX;
        private float startY;
        private final int slop = ViewConfiguration.get(BrowserActivity.this).getScaledTouchSlop();

        SpaceGestureFrame() {
            super(BrowserActivity.this);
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
                    if (action == ACTION_SCROLL_BACKWARD || action == ACTION_SCROLL_FORWARD) return moveBy(action == ACTION_SCROLL_BACKWARD ? -1 : 1);
                    return super.performAccessibilityAction(host, action, args);
                }
            });
        }

        private boolean moveBy(int step) {
            if (privateSpace != null) {
                if (step > 0) return false;
                leavePrivate();
            } else {
                int index = store.spaces.indexOf(store.active) + step;
                if (index < 0) return false;
                if (index == store.spaces.size()) enterPrivate();
                else switchSpace(store.spaces.get(index));
            }
            View panel = chromePage.getChildAt(1);
            panel.setTranslationX(step * ui.dp(42));
            panel.setAlpha(.5f);
            panel.animate().translationX(0).alpha(1).setDuration(180).start();
            return true;
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                startX = event.getX();
                startY = event.getY();
            } else if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                float dx = Math.abs(event.getX() - startX);
                if (dx > slop && dx > 1.6f * Math.abs(event.getY() - startY)) return true;
            }
            return super.onInterceptTouchEvent(event);
        }

        @Override public boolean performClick() {
            return super.performClick();
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                float dx = event.getX() - startX;
                if (Math.abs(dx) < slop && Math.abs(event.getY() - startY) < slop) {
                    performClick();
                } else if (Math.abs(dx) >= ui.dp(60)) {
                    moveBy(dx < 0 ? 1 : -1);
                }
            }
            return true;
        }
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

    private void renderSettings() {
        LinearLayout body = settingsPage("Settings", returnFromSettings);
        LinearLayout syncRow = settingRow(R.drawable.ic_sync, "Mozilla Sync",
                !sync.getConnected() ? "Sign in to sync with desktop Zen" :
                sync.getLastSync() == 0 ? "Connected · Ready to sync" :
                (sync.getAutomatic() ? "Automatic" : "Manual") + " · Last synced " +
                        android.text.format.DateUtils.getRelativeTimeSpanString(sync.getLastSync()), () -> show(Screen.SYNC));
        syncRow.setBackground(ui.ripple(TILE, 17));
        body.addView(syncRow);
        body.addView(section("Browser"));
        body.addView(settingRow(R.drawable.ic_palette, "Appearance", null, () -> show(Screen.APPEARANCE)));
        body.addView(settingRow(R.drawable.ic_sliders, "Browsing and search", null, () -> show(Screen.BROWSING)));
        body.addView(settingRow(R.drawable.ic_shield, "Privacy and security", null, () -> show(Screen.PRIVACY)));
        body.addView(settingRow(R.drawable.ic_globe, "Site settings", null, () -> show(Screen.SITES)));
        addDivider(body, 10);
        body.addView(section("Workspace"));
        body.addView(settingRow(R.drawable.ic_space, "Spaces", null, () -> show(Screen.SPACES)));
        body.addView(settingRow(R.drawable.ic_container, "Containers", null, () -> show(Screen.CONTAINERS)));
        body.addView(section("Library"));
        body.addView(settingRow(R.drawable.ic_bookmark, "Bookmarks", null, () -> openLibrary(Screen.BOOKMARKS)));
        body.addView(settingRow(R.drawable.ic_history, "History", null, () -> openLibrary(Screen.HISTORY)));
        body.addView(section("App updates"));
        body.addView(settingRow(R.drawable.ic_refresh, "Check for updates", "GitHub Releases", updates::check));
        if (!BuildConfig.DEBUG) toggle(body, R.drawable.ic_history, "Automatic checks",
                "Check GitHub once a day when you open Zen", "updateChecks", true);
        addDivider(body, 20);
        TextView about = ui.text("Zen Android " + BuildConfig.VERSION_NAME + "  ·  Unofficial companion", 13, MUTED);
        about.setPadding(ui.dp(5), ui.dp(12), 0, ui.dp(12));
        ui.action(about, Color.TRANSPARENT, 12, () -> {
            try (java.io.InputStream stream = getAssets().open("NOTICE.txt")) {
                String notice = new java.util.Scanner(stream, "UTF-8").useDelimiter("\\A").next();
                popup(R.drawable.ic_space, "Zen Android").setMessage(notice)
                        .cancelButton("Close").show();
            } catch (java.io.IOException ignored) {
                toast("Could not load credits");
            }
        });
        body.addView(about);
    }

    private void refreshPreferences(String key) {
        updateColors();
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

    private void updateColors() {
        ui.light = prefs.light(this);
        androidx.core.view.WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView())
                .setAppearanceLightStatusBars(ui.light);
        androidx.core.view.WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView())
                .setAppearanceLightNavigationBars(ui.light);
    }

    private void choose(LinearLayout body, int icon, String title, String key, String... values) {
        int selected = prefs.choice(key);
        body.addView(settingRow(icon, title, values[selected], () ->
                popup(icon, title).setSingleChoiceItems(values, selected, (dialog, index) -> {
                    prefs.choose(key, index);
                    refreshPreferences(key);
                }).show()));
    }

    private void toggle(LinearLayout body, int icon, String title, String subtitle, String key, boolean fallback) {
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
        body.addView(row);
    }

    private android.widget.Switch switchIndicator(boolean value) {
        android.widget.Switch control = new android.widget.Switch(this);
        control.setChecked(value);
        control.setClickable(false);
        control.setFocusable(false);
        control.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        control.setThumbTintList(android.content.res.ColorStateList.valueOf(value ? accent() : ui.resolve(MUTED)));
        control.setTrackTintList(android.content.res.ColorStateList.valueOf(
                value ? (accent() & 0x00ffffff) | 0x77000000 : ui.resolve(LINE)));
        return control;
    }

    private void renderAppearance() {
        LinearLayout body = settingsPage("Appearance", Screen.SETTINGS);
        body.addView(section("Browser theme"));
        LinearLayout themes = ui.row();
        String[] names = {"Dark", "Light", "System"};
        int[] symbols = {R.drawable.ic_moon, R.drawable.ic_sun, R.drawable.ic_system};
        for (int i = 0; i < names.length; i++) {
            int index = i;
            LinearLayout preview = ui.column();
            preview.setGravity(Gravity.CENTER);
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
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, ui.dp(82), 1);
            size.setMargins(ui.dp(4), 0, ui.dp(4), ui.dp(6));
            themes.addView(preview, size);
        }
        body.addView(themes);
        body.addView(section(store.active.name + " · Space color"));
        addSwatches(body, store.active);
        choose(body, R.drawable.ic_palette, "Texture", "texture." + store.active.id,
                "Space default", "None", "Grain", "Sand", "Denim", "Tweed");
        toggle(body, R.drawable.ic_eye, "Landscape lines", "Show contour lines behind short tab lists", "art", true);
        addDivider(body, 8);
        body.addView(section("Layout"));
        choose(body, R.drawable.ic_layout, "Essentials per row", "columns", "4", "3", "5");
        choose(body, R.drawable.ic_toolbar, "Address bar", "toolbar", "Bottom", "Top");
        toggle(body, R.drawable.ic_sliders, "Compact tabs", null, "compact", false);
        body.addView(section("Websites"));
        choose(body, R.drawable.ic_globe, "Website theme", "websiteTheme", "System", "Light", "Dark");
        choose(body, R.drawable.ic_type, "Text size", "textSize", "System", "85%", "100%", "115%", "130%", "150%");
    }

    private void addSwatches(LinearLayout body, Space space) {
        LinearLayout swatches = ui.row();
        String key = "palette." + space.id;
        for (int i = 0; i <= COLORS.length; i++) {
            int index = i;
            int color = i == 0 ? (space.gradient.length > 0 ? space.gradient[0] : COLORS[space.color]) : COLORS[i - 1];
            FrameLayout target = new FrameLayout(this);
            View circle = new View(this);
            circle.setBackground(ui.surface(color, 19));
            target.addView(circle, new FrameLayout.LayoutParams(ui.dp(36), ui.dp(36), Gravity.CENTER));
            if (prefs.choice(key) == i || i == 0)
                target.addView(ui.icon(prefs.choice(key) == i ? R.drawable.ic_check : R.drawable.ic_refresh,
                        0xff211e2c, null, null), new FrameLayout.LayoutParams(ui.dp(36), ui.dp(36), Gravity.CENTER));
            target.setContentDescription(i == 0 ? "Use Space default" : COLOR_NAMES[i - 1]);
            target.setSelected(prefs.choice(key) == i);
            ui.action(target, Color.TRANSPARENT, 20, () -> {
                prefs.choose(key, index);
                show(screen);
            });
            swatches.addView(target, new LinearLayout.LayoutParams(0, ui.dp(52), 1));
        }
        body.addView(swatches);
        TextView detail = ui.text(prefs.choice(key) == 0 ?
                (space.gradient.length > 0 ? "Using desktop colors" : "Using Space default") :
                COLOR_NAMES[prefs.choice(key) - 1] + " · This device only", 13, MUTED);
        detail.setPadding(ui.dp(10), 0, 0, ui.dp(8));
        body.addView(detail);
    }

    private void renderBrowsing() {
        LinearLayout body = settingsPage("Browsing and search", Screen.SETTINGS);
        body.addView(section("General"));
        body.addView(settingRow(R.drawable.ic_search, "Search engine", store.searchEngine, this::chooseSearch));
        body.addView(settingRow(R.drawable.ic_globe, "Default browser", "Choose in Android settings", () -> {
            try {
                startActivity(new android.content.Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS));
            } catch (android.content.ActivityNotFoundException unavailable) {
                toast("Open Android Settings → Apps → Default apps");
            }
        }));
        body.addView(section("Tabs"));
        choose(body, R.drawable.ic_tabs, "On startup", "startup", "Show current Space", "Continue last tab");
        toggle(body, R.drawable.ic_toolbar, "Show full address", "Keep the complete URL visible on pages", "fullUrl", false);
        toggle(body, R.drawable.ic_media, "Background audio", "Keep media playing when switching tabs", "backgroundAudio", true);
        body.addView(section("Accessibility"));
        toggle(body, R.drawable.ic_zoom, "Always allow zoom", "Allow pinch zoom even on sites that restrict it", "zoom", false);
    }

    private void renderPrivacy() {
        LinearLayout body = settingsPage("Privacy and security", Screen.SETTINGS);
        body.addView(section("Protection"));
        choose(body, R.drawable.ic_shield, "Tracking protection", "tracking", "Standard", "Strict");
        choose(body, R.drawable.ic_globe, "Cross-site cookies", "cookies", "Isolate by site", "Block third-party cookies");
        toggle(body, R.drawable.ic_lock, "HTTPS-Only Mode", "Require encrypted connections for websites", "https", false);
        toggle(body, R.drawable.ic_eye, "Global Privacy Control", "Ask sites not to sell or share your data", "gpc", false);
        body.addView(section("On this device"));
        toggle(body, R.drawable.ic_history, "Remember history", sync.getHistoryEnabled()
                ? "Save visited pages here and in Mozilla Sync" : "Save visited pages in the local library", "history", true);
        body.addView(settingRow(R.drawable.ic_trash, "Delete browsing data", "Choose history, cache or site data", this::clearData));
    }

    private void clearData() {
        boolean[] selected = new boolean[3];
        popup(R.drawable.ic_trash, "Delete browsing data?")
                .setMultiChoiceItems(new String[]{"Local browsing history (keeps synced copies)", "Cached web content",
                        "Cookies and site data in all Containers (signs you out of sites)"}, selected)
                .cancelButton("Cancel").confirm("Delete", true, () -> {
                    if (selected[0]) {
                        store.history.clear();
                        store.save();
                    }
                    long flags = selected[1] ? org.mozilla.geckoview.StorageController.ClearFlags.ALL_CACHES : 0;
                    if (selected[2]) flags |= org.mozilla.geckoview.StorageController.ClearFlags.SITE_DATA;
                    if (flags != 0) runtime.getStorageController().clearData(flags)
                            .accept(ignored -> toast("Browsing data deleted"), error -> toast("Could not clear site data"));
                    else if (selected[0]) toast("Local history cleared");
                }).show();
    }

    private void renderSites() {
        LinearLayout body = settingsPage("Site settings", Screen.SETTINGS);
        body.addView(section("Page behavior"));
        toggle(body, R.drawable.ic_laptop, "Desktop site", "Request the desktop layout by default", "desktop", false);
        toggle(body, R.drawable.ic_sliders, "JavaScript", "Allow sites to run scripts", "javascript", true);
        toggle(body, R.drawable.ic_type, "Web fonts", "Use fonts supplied by websites", "fonts", true);
        toggle(body, R.drawable.ic_tabs, "Allow new windows", "Open site requests in new tabs", "newWindows", true);
        TextView note = ui.text("Reload open pages after changing these settings. Mozilla sign-in uses a separate session.", 14, MUTED);
        note.setPadding(ui.dp(8), ui.dp(14), ui.dp(8), 0);
        body.addView(note);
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

    private void renderLibrary(boolean history) {
        LinearLayout body = settingsPage(history ? "History" : "Bookmarks", libraryBack);
        ArrayList<Shortcut> items = history ? store.history : store.bookmarks;
        var remote = history ? sync.getHistory() : sync.getBookmarks();
        if (history && (!items.isEmpty() || !remote.isEmpty())) {
            body.addView(settingRow(R.drawable.ic_close, "Clear history", null, () ->
                    popup(R.drawable.ic_history, "Clear browsing history?")
                            .setMessage(sync.getHistoryEnabled() ? "Also clear synced history. This may remove visits on other devices." : "Clear local history on this phone.")
                            .cancelButton("Cancel").confirm("Clear", true, () -> {
                                items.clear();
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
            row.setOnLongClickListener(view -> {
                if (history) removeShortcut(items, item, sync.getHistoryEnabled()
                        ? "Remove this URL from synced history?" : "Remove from history");
                else editShortcut(items, item);
                return true;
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
            row.setOnLongClickListener(view -> {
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
                return true;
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
        runtime.setAutocompleteStorageDelegate(sync.getPasswordsEnabled() || sync.getAddressesEnabled() ? formPrompts : null);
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

    private void renderSync() {
        LinearLayout body = settingsPage("Mozilla Sync", Screen.SETTINGS);
        boolean connected = sync.getConnected();
        body.addView(section("Mozilla account"));
        if (!connected) {
            TextView detail = ui.text("Use the same Mozilla account as desktop Zen. Sign-in uses Firefox "
                    + "for Android’s public client, so Mozilla may show that name. This is an unofficial build.", 15, MUTED);
            detail.setLineSpacing(ui.dp(4), 1f);
            detail.setPadding(ui.dp(6), ui.dp(5), ui.dp(6), ui.dp(20));
            body.addView(detail);
            TextView signIn = ui.title(sync.getBusy() ? "Connecting…" : "Sign in with Mozilla", 16);
            signIn.setTextColor(ui.resolve(PANEL));
            signIn.setGravity(Gravity.CENTER);
            ui.action(signIn, accent(), 16, this::startSignIn);
            signIn.setEnabled(!sync.getBusy());
            body.addView(signIn, new LinearLayout.LayoutParams(-1, ui.dp(54)));
            body.addView(settingRow(R.drawable.ic_laptop, "Pair with desktop Zen",
                    "Open firefox.com/pair on desktop and scan its QR code", this::scanCode));
        } else {
            String last = sync.getLastSync() == 0 ? "Ready to sync" :
                    "Last synced " + android.text.format.DateUtils.getRelativeTimeSpanString(sync.getLastSync());
            body.addView(settingRow(R.drawable.ic_sync, sync.getBusy() ? "Syncing…" : "Sync now",
                    last, this::syncNow));
            android.widget.Switch auto = new android.widget.Switch(this);
            auto.setText("Automatic sync");
            auto.setTextColor(ui.resolve(TEXT));
            auto.setTextSize(15);
            auto.setPadding(ui.dp(10), 0, ui.dp(8), 0);
            auto.setChecked(sync.getAutomatic());
            auto.setOnCheckedChangeListener((button, on) -> {
                sync.setAutomatic(on);
                scheduleSync(1000L);
            });
            body.addView(auto, new LinearLayout.LayoutParams(-1, ui.dp(50)));
            body.addView(settingRow(R.drawable.ic_close, "Sign out", null, () ->
                    popup(R.drawable.ic_sync, "Disconnect this device?")
                            .setMessage("Remove synced data and encrypted passwords from this phone, including unsynced changes. Local bookmarks, history and Spaces stay here.")
                            .cancelButton("Cancel").confirm("Sign out", true, () ->
                                    sync.disconnect(error -> {
                                        if (!isDestroyed()) configureAutofill();
                                        syncFinished(error);
                                    })).show()));
        }
        body.addView(section("Sync data"));
        body.addView(settingRow(R.drawable.ic_tabs, "Open tabs", "Sync now shares tabs from all Spaces", () -> {
            if (connected) syncNow();
            else startSignIn();
        }));
        if (connected) {
            body.addView(settingRow(R.drawable.ic_lock, "Passwords", sync.getPasswordsStatus(),
                    this::togglePasswords, switchIndicator(sync.getPasswordsEnabled())));
            body.addView(settingRow(R.drawable.ic_home, "Addresses", sync.getAddressesStatus(),
                    this::toggleAddresses, switchIndicator(sync.getAddressesEnabled())));
            body.addView(settingRow(R.drawable.ic_bookmark, "Bookmarks", sync.libraryStatus(false),
                    () -> toggleLibrary(false), switchIndicator(sync.getBookmarksEnabled())));
            body.addView(settingRow(R.drawable.ic_history, "History", sync.libraryStatus(true),
                    () -> toggleLibrary(true), switchIndicator(sync.getHistoryEnabled())));
        }
        body.addView(settingRow(R.drawable.ic_space, "Zen Spaces",
                connected ? sync.getDesktopStatus() : "Use the same Mozilla account on both devices", () -> {
                    if (connected) syncNow(true);
                    else startSignIn();
                }));
        if (connected) {
            for (Space space : store.spaces) {
                if (!sync.linked(space.id)) continue;
                body.addView(settingRow(spaceIcon(space), space.name,
                        store.essentialsFor(space.containerId).size() + " Essentials  ·  " + space.pins.size() + " pinned",
                        () -> switchSpace(space)));
            }
        }
        TextView scope = ui.text("Sync now shares open tabs and downloads desktop Spaces and Containers. "
                + "New pins and Essentials in linked Spaces sync to desktop. Automatic sync starts after "
                + "your first Sync now. Cookies and active sign-ins stay on this device.", 14, MUTED);
        scope.setPadding(ui.dp(6), ui.dp(8), ui.dp(6), ui.dp(12));
        scope.setLineSpacing(ui.dp(3), 1f);
        body.addView(scope);
        if (!sync.getReceived().isEmpty()) body.addView(section("Sent to this device"));
        for (MozillaSync.Page page : sync.getReceived()) {
            if (isWebUrl(page.getUrl())) body.addView(settingRow(R.drawable.ic_laptop, page.getTitle(), page.getDevice(),
                    () -> {
                        sync.dismiss(page);
                        openShortcut(new Shortcut(page.getTitle(), page.getUrl(), store.active.containerId));
                    }));
        }
        if (!sync.getPages().isEmpty()) body.addView(section("Tabs from other devices"));
        for (MozillaSync.Page page : sync.getPages()) {
            if (!isWebUrl(page.getUrl())) continue;
            body.addView(settingRow(R.drawable.ic_laptop, page.getTitle(), page.getDevice(),
                    () -> openShortcut(new Shortcut(page.getTitle(), page.getUrl(), store.active.containerId))));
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
            login = new AccountLogin(this, runtime, sync, pairing != null, () -> show(Screen.SYNC),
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
            String records = ZenRecords.write(store).toString();
            var mobile = new ArrayList<>(store.bookmarks);
            sync.sync(pages, mobile, records, spacesOnly, automatic, error -> {
                if (isDestroyed() || isFinishing()) return;
                if (!spacesOnly && sync.getBookmarksEnabled() && sync.getBookmarksRefreshed()) {
                    if (SyncedBookmarks.merge(store.bookmarks, mobile, sync.getBookmarks(), sync.getRemovedBookmarks()))
                        store.save();
                }
                if (screen == Screen.HISTORY || screen == Screen.BOOKMARKS) show(screen);
                if (sync.getDesktopRecords() != null && sync.getDesktopAccount() != null) {
                    try {
                        snapshotTabs();
                        Space previous = store.active;
                        int count = DesktopSpaces.merge(store, sync.getDesktopRecords(), sync.getDesktopAccount());
                        siteIcons.importIcons(sync.getDesktopRecords(), sync.getDesktopAccount());
                        if (previous != store.active && privateSpace == null) restoreSpace();
                        for (String id : new ArrayList<>(sessions.keySet())) {
                            if ((privateSpace != null && id.equals(privateSpace.id)) || store.spaces.stream().anyMatch(s -> s.id.equals(id))) continue;
                            for (Tab tab : sessions.remove(id).tabs) if (tab.session.isOpen()) tab.session.close();
                        }
                        sync.merged(count);
                        if (screen == Screen.SPACE && !address.hasFocus()) show(screen);
                        if (screen == Screen.PAGE && privateSpace == null) {
                            toolbar.setBackground(backdrop(false));
                            addressIcon.setColorFilter(accent());
                            root.setBackground(backdrop(false));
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
            toast("Could not prepare Spaces");
        }
        if (screen == Screen.SYNC) show(screen);
    }

    private void syncFinished(String error) {
        if (isDestroyed() || isFinishing()) return;
        if (error != null) toast(error);
        if (screen == Screen.SYNC) show(screen);
    }

    private void sendTab(Tab tab) {
        java.util.List<MozillaSync.Target> devices = sync.getTargets();
        if (devices.isEmpty()) {
            toast("Sync now to find other devices");
            openSync();
            return;
        }
        String[] names = devices.stream().map(MozillaSync.Target::getName).toArray(String[]::new);
        popup(R.drawable.ic_send, "Send tab to device")
                .setItems(names, (dialog, index) -> sync.send(devices.get(index).getId(),
                        tabTitle(tab), tab.url, error -> toast(error == null ? "Tab sent" : error))).show();
    }

    private void toast(String message) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show();
    }

    private void renderSpaceSettings() {
        LinearLayout body = settingsPage("Spaces", Screen.SETTINGS);
        for (Space space : store.spaces) {
            body.addView(settingRow(spaceIcon(space), space.name, store.containerName(space.containerId) + " container",
                    () -> editSpace(space)));
        }
        body.addView(settingRow(R.drawable.ic_plus, "New Space", null, this::createSpace));
    }

    private void renderContainers() {
        LinearLayout body = settingsPage("Containers", Screen.SETTINGS);
        TextView description = ui.text("Tabs in each Container keep their own cookies and site logins. "
                + "Assign a default Container to each Space.", 15, MUTED);
        description.setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(15));
        description.setLineSpacing(ui.dp(3), 1f);
        body.addView(description);
        for (Container container : store.containers) {
            body.addView(settingRow(container.drawable(), container.name(), null,
                    () -> askName("Rename Container", container.name(), name -> {
                        int index = store.containers.indexOf(container);
                        store.containers.set(index, new Container(container.id(), name, container.icon(), container.color()));
                        store.save();
                        show(Screen.CONTAINERS);
                    })));
        }
        body.addView(settingRow(R.drawable.ic_plus, "New Container", null,
                () -> createContainer(id -> show(Screen.CONTAINERS))));
    }

    private LinearLayout settingsPage(String title, Screen back) {
        LinearLayout header = ui.row();
        header.setPadding(ui.dp(6), ui.dp(8), ui.dp(16), ui.dp(10));
        header.addView(ui.icon(R.drawable.ic_back, TEXT, "Back", () -> show(back)),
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
        LinearLayout row = ui.row();
        row.setMinimumHeight(ui.dp(subtitle == null ? 54 : 67));
        row.addView(ui.icon(icon, accent(), null, null), new LinearLayout.LayoutParams(ui.dp(43), ui.dp(44)));
        row.addView(rowText(title, subtitle), new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(trailing, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(44)));
        row.setContentDescription(subtitle == null ? title : title + ", " + subtitle);
        ui.action(row, Color.TRANSPARENT, 13, action);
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
        askName("New Space", "", name -> chooseContainerId("Default Container for " + name, id -> {
            Space created = new Space(name, id, store.spaces.size() % COLORS.length);
            store.spaces.add(created);
            switchSpace(created);
        }));
    }

    private void editSpace(Space space) {
        popup(spaceIcon(space), space.name)
                .icons(R.drawable.ic_type, R.drawable.ic_palette, R.drawable.ic_container)
                .setItems(new String[]{"Rename Space", "Space color", "Default Container"}, (dialog, index) -> {
                    switch (index) {
                        case 0 -> askName("Rename Space", space.name, name -> {
                            space.name = name;
                            saveAndRefresh();
                        });
                        case 1 -> chooseColor(space);
                        case 2 -> chooseDefault(space);
                    }
                }).show();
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

    private void chooseColor(Space space) {
        popup(R.drawable.ic_palette, "Space color").colors(COLORS)
                .setSingleChoiceItems(COLOR_NAMES, prefs.palette(space), (dialog, index) -> {
                    prefs.choose("palette." + space.id, index + 1);
                    saveAndRefresh();
                }).show();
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

    private void createContainer(Consumer<String> created) {
        askName("New Container", "", name -> {
            Container container = new Container(UUID.randomUUID().toString(), name);
            store.containers.add(container);
            store.save();
            created.accept(container.id());
        });
    }

    private void askName(String title, String initial, Consumer<String> save) {
        popup(R.drawable.ic_type, title).input(initial, false, save).show();
    }

    private void dismissSheet() {
        if (sheet != null) sheet.dismiss();
        sheet = null;
    }

    private <T extends ZenPanel> T trackPanel(T panel) {
        dismissSheet();
        panel.onClose(() -> { if (sheet == panel) sheet = null; });
        sheet = panel;
        return panel;
    }

    ZenDialog popup(int icon, String title) {
        return trackPanel(new ZenDialog(this, ui, accent(), backdrop(false), privateSpace != null, icon, title));
    }

    private ZenSheet newSheet(View icon, String title, boolean secure) {
        return trackPanel(new ZenSheet(this, ui, accent(), backdrop(false),
                prefs.choice("toolbar") == 1, secure, icon, title));
    }

    private void showPageMenu() {
        hideKeyboard();
        showTabSheet(current(), true);
    }

    private void showTabSheet(Tab tab, boolean page) {
        boolean web = isWebUrl(tab.url);
        boolean regular = privateSpace == null;
        View icon = regular ? siteIcon(tab.url, tab.title, 23, null) : ui.icon(R.drawable.ic_private, accent(), null, null);
        String host = Uri.parse(tab.url).getHost();
        ZenSheet menu = newSheet(icon, host == null ? "New tab" : host, !regular);
        if (regular) {
            boolean saved = store.bookmarks.stream().anyMatch(item -> item.matches(tab.url, tab.containerId));
            menu.tile(saved ? R.drawable.ic_saved : R.drawable.ic_bookmark, saved ? "Saved" : "Bookmark",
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
            menu.tile(R.drawable.ic_pin, "Pin tab", "Pin tab", web, () -> saveShortcut(tab, false));
            menu.tile(R.drawable.ic_layout, "Essentials", "Add to Essentials", web, () -> saveShortcut(tab, true));
        }
        if (page) {
            menu.row(R.drawable.ic_search, "Find in page", true, () -> openFinder(tab.session));
            LinearLayout desktop = menu.row(R.drawable.ic_laptop, "Desktop site", true, () -> {
                tab.desktop = !tab.desktop;
                prefs.applySession(tab.session, tab.desktop);
                tab.session.reload();
            });
            desktop.addView(switchIndicator(tab.desktop));
            desktop.setContentDescription("Desktop site, " + (tab.desktop ? "on" : "off"));
            if (regular) {
                menu.row(R.drawable.ic_container, "Open page in Container", web, () -> {
                    String url = tab.url;
                    chooseContainerId("Open page in Container", id -> {
                        openTab(url, id);
                        show(Screen.PAGE);
                    });
                });
                menu.row(R.drawable.ic_send, "Send to device", web, () -> {
                    if (sync.getConnected()) sendTab(tab);
                    else openSync();
                });
                menu.row(R.drawable.ic_settings, "Settings", true, this::openSettings);
            }
            menu.navigation(R.drawable.ic_back, "Back", tab.canGoBack, tab.session::goBack);
            menu.navigation(R.drawable.ic_forward, "Forward", tab.canGoForward, tab.session::goForward);
            menu.navigation(R.drawable.ic_refresh, "Reload", web, tab.session::reload);
            if (regular) menu.navigation(R.drawable.ic_share, "Share", web, () -> {
                android.content.Intent share = new android.content.Intent(android.content.Intent.ACTION_SEND)
                        .setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, tab.url);
                startActivity(android.content.Intent.createChooser(share, "Share page"));
            });
        }
        menu.show();
    }

    private void saveShortcut(Tab tab, boolean essential) {
        if (!isWebUrl(tab.url)) return;
        ArrayList<Shortcut> list = essential ? store.essentialsFor(tab.containerId) : store.active.pins;
        boolean present = list.stream().anyMatch(item ->
                item.url().equals(tab.url) && item.containerId().equals(tab.containerId));
        if (!present) {
            list.add(new Shortcut(tabTitle(tab), tab.url, tab.containerId));
            store.save();
            scheduleChanges();
        }
        show(Screen.SPACE);
    }

    private void removeShortcut(ArrayList<Shortcut> list, Shortcut item, String title) {
        popup(R.drawable.ic_trash, title).setMessage(item.title())
                .cancelButton("Cancel")
                .confirm("Remove", true, () -> {
                    if (!list.remove(item)) return;
                    if (list == store.bookmarks) sync.editMobile(item, null, false, this::libraryChanged);
                    if (list == store.history) sync.forget(item.url(), this::libraryChanged);
                    saveAndRefresh();
                }).show();
    }

    private void openShortcut(Shortcut item) {
        for (Tab tab : tabs().tabs) {
            if (tab.url.equals(item.url()) && tab.containerId.equals(item.containerId())) {
                select(tab);
                show(Screen.PAGE);
                return;
            }
        }
        Tab tab = current();
        if (BLANK.equals(tab.url) && tab.containerId.equals(item.containerId())) {
            tab.url = item.url();
            tab.session.loadUri(item.url());
        } else {
            openTab(item.url(), item.containerId());
        }
        show(Screen.PAGE);
    }

    private void startNewTab(String containerId) {
        Tab current = current();
        if (BLANK.equals(current.url) && !current.containerId.equals(containerId)) {
            browser.releaseSession();
            current.session.close();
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
        if (browser.getSession() == tab.session) browser.releaseSession();
        SpaceTabs owner = tabs();
        owner.tabs.remove(tab);
        if (tab.session.isOpen()) tab.session.close();
        if (owner.tabs.isEmpty() && privateSpace != null) { leavePrivate(); return; }
        if (owner.tabs.isEmpty()) openTab(BLANK, store.active.containerId);
        else if (owner.selected == tab) select(owner.tabs.get(owner.tabs.size() - 1));
        snapshotTabs();
        scheduleChanges();
        updateToolbar();
        show(screen);
    }

    private void saveAndRefresh() {
        store.save();
        scheduleChanges();
        show(screen);
    }

    private SpaceBackdrop backdrop(boolean art) {
        Space space = currentSpace();
        return new SpaceBackdrop(prefs.palette(space), prefs.gradient(space), ui.light, art,
                prefs.texture(space).paint(getResources()));
    }

    private int accent() {
        int[] stops = prefs.gradient(currentSpace());
        int color = stops.length > 0 ? stops[0] : COLORS[prefs.palette(currentSpace())];
        if (ui.light) return tint(color, 0xff161124, .62f);
        return stops.length > 0 ? tint(color, Color.WHITE, .52f) : color;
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
        if (isWebUrl(value)) return value;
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

    private void navigateBack() {
        if (findBar != null) { closeFinder(); return; }
        if (address.hasFocus()) { hideKeyboard(); return; }
        switch (screen) {
            case SYNC, SPACES, CONTAINERS, APPEARANCE, BROWSING, PRIVACY, SITES -> show(Screen.SETTINGS);
            case SETTINGS -> show(returnFromSettings);
            case HISTORY, BOOKMARKS -> show(libraryBack);
            case SPACE -> {
                if (privateSpace != null) leavePrivate();
                else if (!BLANK.equals(current().url)) show(Screen.PAGE);
                else finish();
            }
            case PAGE -> {
                if (current().canGoBack) current().session.goBack();
                else show(Screen.SPACE);
            }
        }
    }

    @Override protected void onDestroy() {
        updates.close();
        dismissSheet();
        if (runtime.getAutocompleteStorageDelegate() == formPrompts) runtime.setAutocompleteStorageDelegate(null);
        discardPrivate();
        if (login != null) login.close();
        siteIcons.close();
        browser.releaseSession();
        for (SpaceTabs owner : sessions.values()) {
            for (Tab tab : owner.tabs) if (tab.session.isOpen()) tab.session.close();
        }
        super.onDestroy();
    }
}
