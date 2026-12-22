package org.zenandroid;

import static org.zenandroid.ZenChrome.*;
import static org.zenandroid.WorkspaceStore.*;

import android.app.AlertDialog;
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
import android.widget.PopupMenu;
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

    private enum Screen { PAGE, SPACE, SETTINGS, SYNC, SPACES, CONTAINERS, BOOKMARKS, HISTORY }

    private static final class SpaceTabs {
        final ArrayList<Tab> tabs = new ArrayList<>();
        Tab selected;
    }

    private static final class Tab {
        final GeckoSession session;
        final String containerId;
        String url;
        String title = "";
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
    private Screen screen = Screen.SPACE;
    private Screen returnFromSettings = Screen.SPACE;
    private LinearLayout root;
    private LinearLayout toolbar;
    private LinearLayout chromePage;
    private FrameLayout content;
    private GeckoView browser;
    private EditText address;
    private TextView tabsButton;
    private View pageMenu;
    private SiteIcons siteIcons;
    private MozillaSync sync;
    private AccountLogin login;
    private Screen libraryBack;
    private ProgressBar progress;
    private boolean foreground;
    private boolean firstStart = true;
    private boolean changesPending;
    private final Runnable automaticSync = this::runAutomaticSync;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new ZenChrome(this);
        store = new WorkspaceStore(getSharedPreferences("spaces", MODE_PRIVATE));
        if (runtime == null) runtime = GeckoRuntime.create(getApplicationContext());

        siteIcons = new SiteIcons(this, runtime);
        sync = MozillaSync.get(this);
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
        browser = new GeckoView(this);
        browser.setActivityContextDelegate(() -> this);
        browser.setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW);
        browser.setBackground(ui.surface(PANEL, 20));
        browser.setClipToOutline(true);
        FrameLayout.LayoutParams page = new FrameLayout.LayoutParams(-1, -1);
        page.setMargins(ui.dp(7), ui.dp(3), ui.dp(7), 0);
        content.addView(browser, page);

        chromePage = ui.column();
        content.addView(chromePage, new FrameLayout.LayoutParams(-1, -1));
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setVisibility(View.GONE);
        root.addView(progress, new LinearLayout.LayoutParams(-1, ui.dp(3)));
        setupToolbar();
        setContentView(root);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                navigateBack();
            }
        });
        root.requestFocus();
        root.requestApplyInsets();
        restoreSpace();
        show(Screen.SPACE);
    }

    private void setupToolbar() {
        toolbar = ui.row();
        toolbar.setPadding(ui.dp(13), ui.dp(4), ui.dp(8), ui.dp(4));

        LinearLayout field = ui.row();
        field.setBackground(ui.surface(TILE, 16));
        field.addView(ui.icon(R.drawable.ic_search, MUTED, null, null), new LinearLayout.LayoutParams(ui.dp(34), -1));
        address = new EditText(this);
        address.setBackground(null);
        address.setPadding(0, 0, ui.dp(8), 0);
        address.setSingleLine();
        address.setSelectAllOnFocus(true);
        address.setTextColor(TEXT);
        address.setHintTextColor(MUTED);
        address.setTextSize(15);
        address.setHint("Search or enter address");
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setImeOptions(EditorInfo.IME_ACTION_GO);
        address.setOnFocusChangeListener((view, focused) -> updateToolbar());
        address.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_GO) return false;
            String value = address.getText().toString().trim();
            if (!value.isEmpty()) {
                hideKeyboard();
                String destination = addressUrl(value);
                if (screen == Screen.SPACE && !BLANK.equals(current().url)) {
                    openTab(destination, store.active.containerId);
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

        tabsButton = ui.title("1", 15);
        tabsButton.setGravity(Gravity.CENTER);
        ui.action(tabsButton, TILE, 13, () -> {
            hideKeyboard();
            show(screen == Screen.SPACE && !BLANK.equals(current().url) ? Screen.PAGE : Screen.SPACE);
        });
        LinearLayout.LayoutParams tabSize = new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48));
        tabSize.setMarginStart(ui.dp(7));
        toolbar.addView(tabsButton, tabSize);
        pageMenu = ui.icon(R.drawable.ic_menu, TEXT, "Page menu", this::showPageMenu);
        toolbar.addView(pageMenu, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));

        root.addView(toolbar, new LinearLayout.LayoutParams(-1, ui.dp(60)));
    }

    private SpaceTabs tabs() {
        return tabsFor(store.active);
    }

    private SpaceTabs tabsFor(Space space) {
        return sessions.computeIfAbsent(space.id, id -> new SpaceTabs());
    }

    private Tab current() {
        return tabs().selected;
    }

    private void openTab(String url, String containerId) {
        Tab tab = createTab(store.active, url, containerId);
        tab.session.open(runtime);
        select(tab);
        if (!BLANK.equals(url)) tab.session.loadUri(url);
    }

    private Tab createTab(Space space, String url, String containerId) {
        SpaceTabs owner = tabsFor(space);
        GeckoSession session = new GeckoSession(new GeckoSessionSettings.Builder()
                .contextId(containerId).build());
        Tab tab = new Tab(session, containerId, url);
        owner.tabs.add(tab);
        session.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override public void onLocationChange(GeckoSession session, String url,
                    java.util.List<GeckoSession.PermissionDelegate.ContentPermission> permissions,
                    Boolean hasUserGesture) {
                if (url == null) return;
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
                if (uri == null || !isWebUrl(uri)) return GeckoResult.fromValue(null);
                Tab child = createTab(space, uri, containerId);
                if (store.active == space && current() == tab && screen == Screen.PAGE) {
                    browser.post(() -> {
                        if (store.active == space && current() == tab && screen == Screen.PAGE
                                && child.session.isOpen()) select(child);
                    });
                }
                return GeckoResult.fromValue(child.session);
            }
        });
        session.setProgressDelegate(new GeckoSession.ProgressDelegate() {
            @Override public void onProgressChange(GeckoSession session, int value) {
                if (current() != tab || screen != Screen.PAGE) return;
                progress.setVisibility(value >= 100 ? View.GONE : View.VISIBLE);
                progress.setProgress(value);
            }

            @Override public void onPageStop(GeckoSession session, boolean success) {
                if (current() == tab) progress.setVisibility(View.GONE);
                if (!success || !owner.tabs.contains(tab) || !isWebUrl(tab.url)) return;
                siteIcons.visited(tab.url);
                store.visited(new Shortcut(tabTitle(tab), tab.url, tab.containerId));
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
                if (tab != current() || screen != Screen.PAGE
                        || element.linkUri == null || !isWebUrl(element.linkUri)) return;
                new AlertDialog.Builder(BrowserActivity.this).setTitle("Open link")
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
    }

    private void updateToolbar() {
        Tab tab = current();
        if (tab == null) return;
        String value = screen == Screen.SPACE || BLANK.equals(tab.url) ? "" : tab.url;
        String host = Uri.parse(value).getHost();
        address.setText(address.hasFocus() || host == null || value.startsWith("http://") ? value : host);
        if (address.hasFocus()) address.selectAll();
        int count = (int) tabs().tabs.stream().filter(item -> isWebUrl(item.url)).count();
        tabsButton.setText(NumberFormat.getIntegerInstance().format(count));
        tabsButton.setContentDescription("Spaces and tabs, " + tabs().tabs.size() + " open");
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
        screen = next;
        int color = accent();
        root.setBackground(new SpaceBackdrop(store.active, next == Screen.SPACE && tabs().tabs.size() < 5));
        progress.setVisibility(View.GONE);
        if (!address.hasFocus()) updateToolbar();
        browser.setVisibility(next == Screen.PAGE ? View.VISIBLE : View.INVISIBLE);
        chromePage.setVisibility(next == Screen.PAGE ? View.GONE : View.VISIBLE);
        toolbar.setVisibility(next == Screen.PAGE || next == Screen.SPACE ? View.VISIBLE : View.GONE);
        toolbar.setPadding(ui.dp(13), ui.dp(4), ui.dp(8), ui.dp(4));
        tabsButton.setVisibility(next == Screen.SPACE && BLANK.equals(current().url) ? View.GONE : View.VISIBLE);
        tabsButton.setBackground(ui.ripple(next == Screen.SPACE ? SELECTED : TILE, 13));
        tabsButton.setTextColor(next == Screen.SPACE ? color : TEXT);
        chromePage.removeAllViews();

        switch (next) {
            case PAGE -> { }
            case SPACE -> renderSpace();
            case SETTINGS -> renderSettings();
            case SYNC -> renderSync();
            case SPACES -> renderSpaceSettings();
            case CONTAINERS -> renderContainers();
            case HISTORY, BOOKMARKS -> renderLibrary(screen == Screen.HISTORY);
        }
    }

    private void renderSpace() {
        Space space = store.active;
        LinearLayout header = ui.row();
        header.setPadding(ui.dp(20), ui.dp(8), ui.dp(12), ui.dp(6));
        ImageView wordmark = new ImageView(this);
        wordmark.setImageResource(R.drawable.zen_wordmark);
        wordmark.setScaleType(ImageView.ScaleType.FIT_START);
        wordmark.setContentDescription("Zen Android");
        header.addView(wordmark, new LinearLayout.LayoutParams(0, ui.dp(31), 1));
        header.addView(ui.icon(R.drawable.ic_settings, TEXT, "Settings", this::openSettings), square(48));
        chromePage.addView(header);

        SpaceGestureFrame swipe = new SpaceGestureFrame();
        LinearLayout list = scrollBody(swipe, 17);
        chromePage.addView(swipe, new LinearLayout.LayoutParams(-1, 0, 1));
        ArrayList<Shortcut> tiles = store.essentialsFor(space.containerId);
        LinearLayout heading = ui.row();
        heading.addView(ui.icon(spaceIcon(space), MUTED, null, null), square(34));
        TextView title = ui.title(space.name, 19);
        singleLine(title);
        title.setPadding(ui.dp(5), 0, 0, 0);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        heading.addView(ui.icon(R.drawable.ic_plus, MUTED, "Add Essential", this::addEssential), square(48));
        list.addView(heading);
        if (!tiles.isEmpty()) addEssentials(list, tiles);
        else list.addView(settingRow(R.drawable.ic_plus, "Add an Essential", null, this::addEssential));
        addDivider(list, 12);
        for (Shortcut pin : space.pins) addPin(list, space, pin);
        if (!space.pins.isEmpty()) addDivider(list, 8);

        LinearLayout newTab = ui.row();
        newTab.addView(ui.icon(R.drawable.ic_plus, TEXT, null, null), square(42));
        newTab.addView(ui.title("New tab", 16), new LinearLayout.LayoutParams(0, -2, 1));
        ui.action(newTab, TILE, 15, () -> startNewTab(space.containerId));
        newTab.setOnLongClickListener(view -> {
            chooseContainerId("New tab in Container", this::startNewTab);
            return true;
        });
        list.addView(newTab, new LinearLayout.LayoutParams(-1, ui.dp(51)));
        for (Tab tab : tabs().tabs) {
            if (isWebUrl(tab.url)) addTab(list, tab);
        }
        if (store.spaces.size() > 1) {
            LinearLayout dots = ui.row();
            dots.setGravity(Gravity.CENTER);
            dots.setContentDescription("Space " + (store.spaces.indexOf(space) + 1) + " of " + store.spaces.size());
            for (Space item : store.spaces) {
                View dot = new View(this);
                dot.setBackground(ui.surface(item == space ? TEXT : 0x55ffffff, 4));
                LinearLayout.LayoutParams size = square(item == space ? 7 : 5);
                size.setMargins(ui.dp(4), 0, ui.dp(4), 0);
                dots.addView(dot, size);
            }
            chromePage.addView(dots, new LinearLayout.LayoutParams(-1, ui.dp(28)));
        }
    }

    private LinearLayout.LayoutParams square(int size) {
        return new LinearLayout.LayoutParams(ui.dp(size), ui.dp(size));
    }

    private int spaceIcon(Space space) {
        if (space.icon.endsWith("/briefcase.svg")) return R.drawable.ic_work;
        if (space.icon.endsWith("/home.svg")) return R.drawable.ic_home;
        return store.container(space.containerId).drawable();
    }

    private View siteIcon(String url, String title, int size, String id) {
        FrameLayout icon = new FrameLayout(this);
        TextView label = ui.title(monogram(url, title), size * 2 / 3);
        label.setGravity(Gravity.CENTER);
        label.setBackground(ui.surface(tint(PANEL, COLORS[Math.floorMod(url.hashCode(), COLORS.length)], .35f), 8));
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
        for (int start = 0; start < tiles.size(); start += 4) {
            LinearLayout row = ui.row();
            int end = Math.min(start + 4, tiles.size());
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
            new AlertDialog.Builder(this).setTitle("Add Essential")
                    .setItems(new String[]{"Current page", "Enter address"}, (dialog, index) -> {
                        if (index == 0) saveShortcut(current(), true);
                        else enterEssential();
                    }).show();
        } else enterEssential();
    }

    private void enterEssential() {
        askName("Website address", "", value -> {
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
        });
    }

    private void editShortcut(ArrayList<Shortcut> list, Shortcut item) {
        new AlertDialog.Builder(this).setTitle(item.title()).setItems(
                new String[]{"Rename", "Move to front", "Remove"}, (dialog, index) -> {
                    if (index == 0) askName("Rename", item.title(), name -> {
                        list.set(list.indexOf(item), new Shortcut(item.id(), name, item.url(), item.containerId()));
                        saveAndRefresh();
                    });
                    else if (index == 1) {
                        list.remove(item);
                        list.add(0, item);
                        saveAndRefresh();
                    } else removeShortcut(list, item, "Remove shortcut");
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
        open.addView(siteIcon(tab.url, tab.title, 22, null), mark);
        LinearLayout text = rowText(tabTitle(tab), tab.containerId.equals(store.active.containerId) ? null : store.containerName(tab.containerId));
        open.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        open.setContentDescription(tabTitle(tab) + ", " + store.containerName(tab.containerId)
                + " container" + (tab == current() ? ", current tab" : ""));
        ui.action(open, Color.TRANSPARENT, 12, () -> {
            select(tab);
            show(Screen.PAGE);
        });
        open.setOnLongClickListener(view -> {
            tabActions(tab, open);
            return true;
        });
        row.addView(open, new LinearLayout.LayoutParams(0, -1, 1));
        row.addView(ui.icon(R.drawable.ic_close, MUTED, "Close " + tabTitle(tab), () -> closeTab(tab)),
                new LinearLayout.LayoutParams(ui.dp(48), -1));
        if (tab == current()) row.setBackground(ui.surface(SELECTED, 12));
        list.addView(row, new LinearLayout.LayoutParams(-1, ui.dp(54)));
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
                    if (store.spaces.indexOf(store.active) > 0) info.addAction(ACTION_SCROLL_BACKWARD);
                    if (store.spaces.indexOf(store.active) + 1 < store.spaces.size()) info.addAction(ACTION_SCROLL_FORWARD);
                }

                @Override public boolean performAccessibilityAction(View host, int action, Bundle args) {
                    if (action == ACTION_SCROLL_BACKWARD || action == ACTION_SCROLL_FORWARD) return moveBy(action == ACTION_SCROLL_BACKWARD ? -1 : 1);
                    return super.performAccessibilityAction(host, action, args);
                }
            });
        }

        private boolean moveBy(int step) {
            int index = store.spaces.indexOf(store.active) + step;
            if (index < 0 || index >= store.spaces.size()) return false;
            switchSpace(store.spaces.get(index));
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
        body.addView(settingRow(R.drawable.ic_sync, "Mozilla Sync",
                sync.getConnected() ? "Connected" : "Sign in to sync tabs", () -> show(Screen.SYNC)));
        body.addView(section("Library"));
        body.addView(settingRow(R.drawable.ic_bookmark, "Bookmarks", null, () -> openLibrary(Screen.BOOKMARKS)));
        body.addView(settingRow(R.drawable.ic_history, "History", null, () -> openLibrary(Screen.HISTORY)));
        body.addView(section("Browsing"));
        body.addView(settingRow(R.drawable.ic_search, "Search engine", store.searchEngine, this::chooseSearch));
        body.addView(settingRow(R.drawable.ic_space, "Spaces", "Names, colors and default Containers",
                () -> show(Screen.SPACES)));
        body.addView(settingRow(R.drawable.ic_container, "Containers", "Separate site logins and storage",
                () -> show(Screen.CONTAINERS)));
        addDivider(body, 20);
        TextView about = ui.text("Zen Android " + BuildConfig.VERSION_NAME + "  ·  Unofficial companion", 13, MUTED);
        about.setPadding(ui.dp(5), ui.dp(12), 0, ui.dp(12));
        ui.action(about, Color.TRANSPARENT, 12, () -> {
            try (java.io.InputStream stream = getAssets().open("NOTICE.txt")) {
                String notice = new java.util.Scanner(stream, "UTF-8").useDelimiter("\\A").next();
                new AlertDialog.Builder(this).setTitle("Zen Android").setMessage(notice)
                        .setPositiveButton("Close", null).show();
            } catch (java.io.IOException ignored) {
                toast("Could not load credits");
            }
        });
        body.addView(about);
    }

    private void chooseSearch() {
        String[] engines = {"DuckDuckGo", "Google", "Bing", "Brave"};
        new AlertDialog.Builder(this).setTitle("Search engine")
                .setSingleChoiceItems(engines, java.util.Arrays.asList(engines).indexOf(store.searchEngine),
                        (dialog, index) -> {
                            store.searchEngine = engines[index];
                            dialog.dismiss();
                            saveAndRefresh();
                        }).show();
    }

    private void openLibrary(Screen destination) {
        libraryBack = screen;
        show(destination);
    }

    private void renderLibrary(boolean history) {
        LinearLayout body = settingsPage(history ? "History" : "Bookmarks", libraryBack);
        ArrayList<Shortcut> items = history ? store.history : store.bookmarks;
        if (items.isEmpty()) {
            body.addView(section(history ? "No recent pages" : "No saved bookmarks"));
            return;
        }
        if (history) body.addView(settingRow(R.drawable.ic_close, "Clear history", null, () ->
                new AlertDialog.Builder(this).setTitle("Clear browsing history?")
                        .setNegativeButton("Cancel", null).setPositiveButton("Clear", (dialog, which) -> {
                            items.clear();
                            saveAndRefresh();
                        }).show()));
        for (Shortcut item : items) {
            LinearLayout row = settingRow(history ? R.drawable.ic_history : R.drawable.ic_bookmark,
                    item.title(), Uri.parse(item.url()).getHost() + "  ·  " + store.containerName(item.containerId()),
                    () -> openShortcut(item));
            row.setOnLongClickListener(view -> {
                if (history) removeShortcut(items, item, "Remove from history");
                else editShortcut(items, item);
                return true;
            });
            body.addView(row);
        }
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
            signIn.setTextColor(PANEL);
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
            auto.setTextColor(TEXT);
            auto.setTextSize(15);
            auto.setPadding(ui.dp(10), 0, ui.dp(8), 0);
            auto.setChecked(sync.getAutomatic());
            auto.setOnCheckedChangeListener((button, on) -> {
                sync.setAutomatic(on);
                scheduleSync(1000L);
            });
            body.addView(auto, new LinearLayout.LayoutParams(-1, ui.dp(50)));
            body.addView(settingRow(R.drawable.ic_close, "Sign out", null, () ->
                    new AlertDialog.Builder(this).setTitle("Disconnect this device?")
                            .setNegativeButton("Cancel", null).setPositiveButton("Sign out", (dialog, which) ->
                                    sync.disconnect(this::syncFinished)).show()));
        }
        body.addView(section("Sync data"));
        body.addView(settingRow(R.drawable.ic_tabs, "Open tabs", "Sync now shares tabs from all Spaces", () -> {
            if (connected) syncNow();
            else startSignIn();
        }));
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
                + "your first Sync now. Bookmarks and history stay local.", 14, MUTED);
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
                if (isWebUrl(page.url())) pages.add(new MozillaSync.Page(page.title(), page.url(), ""));
            }
        }
        try {
            String records = ZenRecords.write(store).toString();
            sync.sync(pages, records, spacesOnly, automatic, error -> {
                if (isDestroyed() || isFinishing()) return;
                if (error == null && sync.getDesktopRecords() != null && sync.getDesktopAccount() != null) {
                    try {
                        snapshotTabs();
                        Space previous = store.active;
                        int count = DesktopSpaces.merge(store, sync.getDesktopRecords(), sync.getDesktopAccount());
                        siteIcons.importIcons(sync.getDesktopRecords(), sync.getDesktopAccount());
                        if (previous != store.active) restoreSpace();
                        for (String id : new ArrayList<>(sessions.keySet())) {
                            if (store.spaces.stream().anyMatch(s -> s.id.equals(id))) continue;
                            for (Tab tab : sessions.remove(id).tabs) if (tab.session.isOpen()) tab.session.close();
                        }
                        sync.merged(count);
                        if (screen == Screen.SPACE && !address.hasFocus()) show(screen);
                        if (!automatic) toast("Synced " + count + (count == 1 ? " Space" : " Spaces"));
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
        new AlertDialog.Builder(this).setTitle("Send tab to device")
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
        LinearLayout row = ui.row();
        row.setMinimumHeight(ui.dp(subtitle == null ? 54 : 67));
        row.addView(ui.icon(icon, accent(), null, null), new LinearLayout.LayoutParams(ui.dp(43), ui.dp(44)));
        row.addView(rowText(title, subtitle), new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(ui.icon(R.drawable.ic_next, MUTED, null, null), new LinearLayout.LayoutParams(ui.dp(35), ui.dp(44)));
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
        divider.setBackgroundColor(LINE);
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
        new AlertDialog.Builder(this).setTitle(space.name)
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
        new AlertDialog.Builder(this).setTitle("Space color")
                .setSingleChoiceItems(COLOR_NAMES, space.color, (dialog, index) -> {
                    dialog.dismiss();
                    space.color = index;
                    space.gradient = new int[0];
                    saveAndRefresh();
                }).show();
    }

    private void chooseContainerId(String title, Consumer<String> choose) {
        ArrayList<String> names = new ArrayList<>();
        for (Container container : store.containers) names.add(container.name());
        names.add("+ New Container");
        new AlertDialog.Builder(this).setTitle(title)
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
        LinearLayout form = ui.column();
        form.setPadding(ui.dp(24), ui.dp(10), ui.dp(24), 0);
        EditText field = new EditText(this);
        field.setSingleLine();
        field.setHint("Name");
        field.setText(initial);
        field.selectAll();
        form.addView(field);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(title).setView(form)
                .setNegativeButton("Cancel", null).setPositiveButton("Save", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String name = field.getText().toString().trim();
            if (name.isEmpty()) {
                field.setError("Enter a name");
                return;
            }
            dialog.dismiss();
            save.accept(name);
        });
    }

    private void showPageMenu() {
        hideKeyboard();
        Tab tab = current();
        PopupMenu menu = new PopupMenu(this, pageMenu);
        if (screen == Screen.SPACE) {
            menu.getMenu().add("Bookmarks").setOnMenuItemClickListener(item -> {
                openLibrary(Screen.BOOKMARKS);
                return true;
            });
            menu.getMenu().add("History").setOnMenuItemClickListener(item -> {
                openLibrary(Screen.HISTORY);
                return true;
            });
            menu.getMenu().add("New Space").setOnMenuItemClickListener(item -> {
                createSpace();
                return true;
            });
            menu.getMenu().add("New tab in Container").setOnMenuItemClickListener(item -> {
                chooseContainerId("New tab in Container", this::startNewTab);
                return true;
            });
            menu.show();
            return;
        }
        menu.getMenu().add(store.containerName(tab.containerId) + " container").setEnabled(false);
        menu.getMenu().add("Back").setEnabled(tab.canGoBack).setOnMenuItemClickListener(item -> {
            tab.session.goBack();
            return true;
        });
        menu.getMenu().add("Forward").setEnabled(tab.canGoForward).setOnMenuItemClickListener(item -> {
            tab.session.goForward();
            return true;
        });
        menu.getMenu().add("Reload").setEnabled(isWebUrl(tab.url)).setOnMenuItemClickListener(item -> {
            tab.session.reload();
            return true;
        });
        addTabActions(menu, tab);
        menu.getMenu().add("Share").setEnabled(isWebUrl(tab.url)).setOnMenuItemClickListener(item -> {
            android.content.Intent share = new android.content.Intent(android.content.Intent.ACTION_SEND)
                    .setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, tab.url);
            startActivity(android.content.Intent.createChooser(share, "Share page"));
            return true;
        });
        menu.getMenu().add("Send to device").setEnabled(isWebUrl(tab.url)).setOnMenuItemClickListener(item -> {
            if (sync.getConnected()) sendTab(tab);
            else openSync();
            return true;
        });
        menu.getMenu().add("Settings").setOnMenuItemClickListener(item -> {
            openSettings();
            return true;
        });
        menu.getMenu().add("Open page in Container").setEnabled(isWebUrl(tab.url)).setOnMenuItemClickListener(item -> {
            String url = tab.url;
            chooseContainerId("Open page in Container", id -> {
                openTab(url, id);
                show(Screen.PAGE);
            });
            return true;
        });
        menu.getMenu().add("New tab in Container").setOnMenuItemClickListener(item -> {
            chooseContainerId("New tab in Container", this::startNewTab);
            return true;
        });
        menu.show();
    }

    private void tabActions(Tab tab, View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        addTabActions(menu, tab);
        menu.show();
    }

    private void addTabActions(PopupMenu menu, Tab tab) {
        menu.getMenu().add("Add to Essentials").setEnabled(isWebUrl(tab.url)).setOnMenuItemClickListener(item -> {
            saveShortcut(tab, true);
            return true;
        });
        boolean saved = store.bookmarks.stream().anyMatch(page -> page.matches(tab.url, tab.containerId));
        menu.getMenu().add(saved ? "Remove bookmark" : "Bookmark page").setEnabled(isWebUrl(tab.url))
                .setOnMenuItemClickListener(item -> {
                    if (saved) store.bookmarks.removeIf(page -> page.matches(tab.url, tab.containerId));
                    else store.bookmarks.add(0, new Shortcut(tabTitle(tab), tab.url, tab.containerId));
                    store.save();
                    toast(saved ? "Bookmark removed" : "Bookmark saved");
                    return true;
                });
        menu.getMenu().add("Pin tab").setEnabled(isWebUrl(tab.url)).setOnMenuItemClickListener(item -> {
            saveShortcut(tab, false);
            return true;
        });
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
        new AlertDialog.Builder(this).setTitle(title).setMessage(item.title())
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Remove", (dialog, which) -> {
                    list.remove(item);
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

    private int accent() {
        if (store.active.gradient.length > 0) return tint(store.active.gradient[0], Color.WHITE, .52f);
        return COLORS[Math.max(0, Math.min(COLORS.length - 1, store.active.color))];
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
        switch (screen) {
            case SYNC, SPACES, CONTAINERS -> show(Screen.SETTINGS);
            case SETTINGS -> show(returnFromSettings);
            case HISTORY, BOOKMARKS -> show(libraryBack);
            case SPACE -> {
                if (!BLANK.equals(current().url)) show(Screen.PAGE);
                else finish();
            }
            case PAGE -> {
                if (current().canGoBack) current().session.goBack();
                else show(Screen.SPACE);
            }
        }
    }

    @Override protected void onDestroy() {
        if (login != null) login.close();
        siteIcons.close();
        browser.releaseSession();
        for (SpaceTabs owner : sessions.values()) {
            for (Tab tab : owner.tabs) if (tab.session.isOpen()) tab.session.close();
        }
        super.onDestroy();
    }
}
