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
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;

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

    private enum Screen { PAGE, SPACE, SETTINGS, SYNC, SPACES, CONTAINERS }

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

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new ZenChrome(this);
        store = new WorkspaceStore(getSharedPreferences("spaces", MODE_PRIVATE));
        if (runtime == null) runtime = GeckoRuntime.create(getApplicationContext());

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
        browser.setBackground(ui.surface(PANEL, 20));
        browser.setClipToOutline(true);
        FrameLayout.LayoutParams page = new FrameLayout.LayoutParams(-1, -1);
        page.setMargins(ui.dp(7), ui.dp(3), ui.dp(7), 0);
        content.addView(browser, page);

        chromePage = ui.column();
        content.addView(chromePage, new FrameLayout.LayoutParams(-1, -1));
        setupToolbar();
        setContentView(root);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                navigateBack();
            }
        });
        root.requestFocus();
        root.requestApplyInsets();
        openTab(BLANK, store.active.containerId);
        show(Screen.SPACE);
    }

    private void setupToolbar() {
        toolbar = ui.row();
        toolbar.setPadding(ui.dp(8), ui.dp(4), ui.dp(5), ui.dp(4));

        LinearLayout field = ui.row();
        field.setBackground(ui.surface(TILE, 16));
        field.addView(ui.icon("search", MUTED, null, null), new LinearLayout.LayoutParams(ui.dp(34), -1));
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
                show(Screen.PAGE);
                current().session.loadUri(addressUrl(value));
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
        pageMenu = ui.icon("menu", TEXT, "Page menu", this::showPageMenu);
        toolbar.addView(pageMenu, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        toolbar.addView(ui.icon("settings", TEXT, "Settings", this::openSettings),
                new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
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
        String value = BLANK.equals(tab.url) ? "" : tab.url;
        String host = Uri.parse(value).getHost();
        address.setText(address.hasFocus() || host == null || value.startsWith("http://") ? value : host);
        if (address.hasFocus()) address.selectAll();
        tabsButton.setText(NumberFormat.getIntegerInstance().format(tabs().tabs.size()));
        tabsButton.setContentDescription("Spaces and tabs, " + tabs().tabs.size() + " open");
    }

    private void switchSpace(Space next) {
        store.active = next;
        if (current() == null) openTab(BLANK, next.containerId);
        else select(current());
        store.save();
        show(Screen.SPACE);
    }

    private void show(Screen next) {
        screen = next;
        int color = accent();
        root.setBackground(ui.gradient(color, 0));
        browser.setVisibility(next == Screen.PAGE ? View.VISIBLE : View.INVISIBLE);
        chromePage.setVisibility(next == Screen.PAGE ? View.GONE : View.VISIBLE);
        toolbar.setVisibility(next == Screen.PAGE || next == Screen.SPACE ? View.VISIBLE : View.GONE);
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
        }
    }

    private void renderSpace() {
        Space space = store.active;
        LinearLayout header = ui.row();
        header.setPadding(ui.dp(17), ui.dp(8), ui.dp(10), ui.dp(6));
        LinearLayout name = ui.column();
        name.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = ui.title(space.name, 28);
        singleLine(title);
        name.addView(title);
        TextView account = ui.text(store.containerName(space.containerId) + " container", 13, accent());
        account.setPadding(0, ui.dp(6), 0, 0);
        singleLine(account);
        name.addView(account);
        ui.action(name, Color.TRANSPARENT, 12, () -> editSpace(space));
        name.setContentDescription(space.name + " Space settings, " + store.containerName(space.containerId) + " container");
        header.addView(name, new LinearLayout.LayoutParams(0, ui.dp(65), 1));
        header.addView(ui.icon("down", MUTED, "Switch Space", this::pickSpace),
                new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        if (!BLANK.equals(current().url)) {
            header.addView(ui.icon("close", MUTED, "Return to page", () -> show(Screen.PAGE)),
                    new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        }
        chromePage.addView(header);

        SpaceGestureFrame swipe = new SpaceGestureFrame();
        LinearLayout list = scrollBody(swipe, 14);
        chromePage.addView(swipe, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout essentialsTitle = ui.row();
        essentialsTitle.addView(ui.title("Essentials", 15), new LinearLayout.LayoutParams(0, -2, 1));
        if (isWebUrl(current().url) && !space.essentials.isEmpty()) {
            essentialsTitle.addView(ui.icon("plus", accent(), "Add current page to Essentials",
                    () -> saveCurrent(true)), new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        }
        list.addView(essentialsTitle, new LinearLayout.LayoutParams(-1, ui.dp(42)));
        if (space.essentials.isEmpty()) {
            if (isWebUrl(current().url)) {
                list.addView(settingRow("plus", "Add current page", null, () -> saveCurrent(true)));
            } else {
                TextView empty = ui.text("Save a page from the page menu to keep it here.", 14, MUTED);
                empty.setPadding(ui.dp(13), ui.dp(14), ui.dp(13), ui.dp(14));
                empty.setBackground(ui.surface(TILE, 14));
                list.addView(empty);
            }
        } else {
            addEssentials(list, space);
        }

        if (!space.pins.isEmpty()) {
            list.addView(section("Pinned"));
            for (Shortcut pin : space.pins) addPin(list, space, pin);
        }
        addDivider(list, 14);
        list.addView(settingRow("plus", "New tab", null, () -> startNewTab(space.containerId)),
                new LinearLayout.LayoutParams(-1, ui.dp(53)));
        View newTab = list.getChildAt(list.getChildCount() - 1);
        newTab.setOnLongClickListener(view -> {
            chooseContainerId("New tab in Container", this::startNewTab);
            return true;
        });
        boolean hasOpenPages = tabs().tabs.stream().anyMatch(tab -> !BLANK.equals(tab.url));
        if (hasOpenPages) {
            list.addView(section("Open tabs"));
            for (Tab tab : tabs().tabs) {
                if (!BLANK.equals(tab.url)) addTab(list, tab);
            }
        }
        renderSpaceRail();
    }

    private void addEssentials(LinearLayout list, Space space) {
        GridLayout grid = new GridLayout(this);
        int columns = 4;
        grid.setColumnCount(columns);
        for (Shortcut item : space.essentials) {
            LinearLayout tile = ui.column();
            tile.setGravity(Gravity.CENTER);
            TextView mark = ui.title(monogram(item.url(), item.title()), 21);
            mark.setTextColor(accent());
            mark.setGravity(Gravity.CENTER);
            tile.addView(mark, new LinearLayout.LayoutParams(-1, -2));
            TextView title = ui.text(item.title(), 11, TEXT);
            title.setGravity(Gravity.CENTER);
            singleLine(title);
            title.setPadding(ui.dp(6), ui.dp(5), ui.dp(6), 0);
            tile.addView(title, new LinearLayout.LayoutParams(-1, -2));
            tile.setContentDescription(item.title() + ", " + store.containerName(item.containerId()) + " container");
            ui.action(tile, TILE, 17, () -> openShortcut(item));
            tile.setOnLongClickListener(view -> {
                removeShortcut(space.essentials, item, "Remove Essential");
                return true;
            });
            grid.addView(tile, essentialTileSize());
        }
        // Keep a one-tile Space the same width as a full Essentials grid.
        for (int i = space.essentials.size(); i < columns; i++) {
            View placeholder = new View(this);
            placeholder.setVisibility(View.INVISIBLE);
            grid.addView(placeholder, essentialTileSize());
        }
        list.addView(grid, new LinearLayout.LayoutParams(-1, -2));
    }

    private GridLayout.LayoutParams essentialTileSize() {
        GridLayout.LayoutParams size = new GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f));
        size.width = 0;
        size.height = ui.dp(72);
        size.setMargins(ui.dp(3), ui.dp(4), ui.dp(3), ui.dp(4));
        return size;
    }

    private void addPin(LinearLayout list, Space space, Shortcut item) {
        LinearLayout row = settingRow("pin", item.title(), store.containerName(item.containerId()),
                () -> openShortcut(item));
        row.setOnLongClickListener(view -> {
            removeShortcut(space.pins, item, "Remove pin");
            return true;
        });
        list.addView(row, new LinearLayout.LayoutParams(-1, ui.dp(53)));
    }

    private void addTab(LinearLayout list, Tab tab) {
        LinearLayout row = ui.row();
        LinearLayout open = ui.row();
        TextView mark = ui.title(monogram(tab.url, tab.title), 15);
        mark.setTextColor(accent());
        mark.setGravity(Gravity.CENTER);
        open.addView(mark, new LinearLayout.LayoutParams(ui.dp(43), -1));
        LinearLayout text = rowText(tabTitle(tab), store.containerName(tab.containerId));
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
        row.addView(ui.icon("close", MUTED, "Close " + tabTitle(tab), () -> closeTab(tab)),
                new LinearLayout.LayoutParams(ui.dp(48), -1));
        if (tab == current()) row.setBackground(ui.surface(SELECTED, 12));
        list.addView(row, new LinearLayout.LayoutParams(-1, ui.dp(54)));
    }

    private void renderSpaceRail() {
        HorizontalScrollView rail = new HorizontalScrollView(this);
        rail.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = ui.row();
        chips.setPadding(ui.dp(11), ui.dp(5), ui.dp(11), ui.dp(3));
        View activeChip = null;
        for (Space item : store.spaces) {
            TextView chip = ui.title("●  " + item.name, 14);
            chip.setPadding(ui.dp(13), 0, ui.dp(13), 0);
            chip.setGravity(Gravity.CENTER);
            chip.setTextColor(item == store.active ? accent() : MUTED);
            singleLine(chip);
            chip.setMaxWidth(ui.dp(190));
            ui.action(chip, item == store.active ? SELECTED : Color.TRANSPARENT, 14,
                    () -> switchSpace(item));
            chip.setSelected(item == store.active);
            chip.setOnLongClickListener(view -> {
                editSpace(item);
                return true;
            });
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-2, ui.dp(48));
            size.setMarginEnd(ui.dp(4));
            chips.addView(chip, size);
            if (item == store.active) activeChip = chip;
        }
        chips.addView(ui.icon("plus", MUTED, "New Space", this::createSpace),
                new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        rail.addView(chips, new FrameLayout.LayoutParams(-2, -2));
        chromePage.addView(rail);
        View selected = activeChip;
        if (selected != null) rail.post(() -> rail.scrollTo(selected.getLeft() - ui.dp(11), 0));
    }

    private final class SpaceGestureFrame extends FrameLayout {
        private float startX;
        private float startY;
        private final int slop = ViewConfiguration.get(BrowserActivity.this).getScaledTouchSlop();

        SpaceGestureFrame() { super(BrowserActivity.this); }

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
                    int index = store.spaces.indexOf(store.active) + (dx < 0 ? 1 : -1);
                    if (index >= 0 && index < store.spaces.size()) switchSpace(store.spaces.get(index));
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

    private void renderSettings() {
        LinearLayout body = settingsPage("Settings", returnFromSettings);
        body.addView(section("Account"));
        body.addView(settingRow("sync", "Sync", "Unavailable in this build", () -> show(Screen.SYNC)));
        body.addView(section("Browsing"));
        body.addView(settingRow("space", "Spaces", "Names, colors and default Containers",
                () -> show(Screen.SPACES)));
        body.addView(settingRow("container", "Containers", "Separate site logins and storage",
                () -> show(Screen.CONTAINERS)));
    }

    private void renderSync() {
        LinearLayout body = settingsPage("Sync", Screen.SETTINGS);
        body.addView(section("Mozilla account"));
        LinearLayout status = ui.column();
        status.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16));
        status.setBackground(ui.surface(TILE, 17));
        status.addView(ui.title("Desktop sync unavailable", 18));
        TextView detail = ui.text("This build keeps Spaces, Containers and Essentials on this device. "
                + "Mozilla account sign-in and Zen’s Spaces sync are still pending.", 15, MUTED);
        detail.setPadding(0, ui.dp(8), 0, 0);
        detail.setLineSpacing(ui.dp(3), 1f);
        status.addView(detail);
        body.addView(status);
        body.addView(section("Desktop Zen"));
        TextView desktop = ui.text("Zen’s desktop setting is Settings › Sync › Sync your Spaces across devices.", 15, MUTED);
        desktop.setPadding(ui.dp(6), 0, ui.dp(6), 0);
        desktop.setLineSpacing(ui.dp(3), 1f);
        body.addView(desktop);
    }

    private void renderSpaceSettings() {
        LinearLayout body = settingsPage("Spaces", Screen.SETTINGS);
        for (Space space : store.spaces) {
            body.addView(settingRow("space", space.name, store.containerName(space.containerId) + " container",
                    () -> editSpace(space)));
        }
        body.addView(settingRow("plus", "New Space", null, this::createSpace));
    }

    private void renderContainers() {
        LinearLayout body = settingsPage("Containers", Screen.SETTINGS);
        TextView description = ui.text("Tabs in each Container keep their own cookies and site logins. "
                + "Assign a default Container to each Space.", 15, MUTED);
        description.setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(15));
        description.setLineSpacing(ui.dp(3), 1f);
        body.addView(description);
        for (Container container : store.containers) {
            body.addView(settingRow("container", container.name(), null,
                    () -> askName("Rename Container", container.name(), name -> {
                        int index = store.containers.indexOf(container);
                        store.containers.set(index, new Container(container.id(), name));
                        store.save();
                        show(Screen.CONTAINERS);
                    })));
        }
        body.addView(settingRow("plus", "New Container", null,
                () -> createContainer(id -> show(Screen.CONTAINERS))));
    }

    private LinearLayout settingsPage(String title, Screen back) {
        LinearLayout header = ui.row();
        header.setPadding(ui.dp(6), ui.dp(8), ui.dp(16), ui.dp(10));
        header.addView(ui.icon("back", TEXT, "Back", () -> show(back)),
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

    private LinearLayout settingRow(String icon, String title, String subtitle, Runnable action) {
        LinearLayout row = ui.row();
        row.setMinimumHeight(ui.dp(subtitle == null ? 54 : 67));
        row.addView(ui.icon(icon, accent(), null, null), new LinearLayout.LayoutParams(ui.dp(43), ui.dp(44)));
        row.addView(rowText(title, subtitle), new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(ui.icon("next", MUTED, null, null), new LinearLayout.LayoutParams(ui.dp(35), ui.dp(44)));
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

    private void pickSpace() {
        String[] names = store.spaces.stream().map(space -> space.name).toArray(String[]::new);
        new AlertDialog.Builder(this).setTitle("Switch Space")
                .setSingleChoiceItems(names, store.spaces.indexOf(store.active), (dialog, index) -> {
                    dialog.dismiss();
                    switchSpace(store.spaces.get(index));
                }).show();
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
                        case 2 -> chooseContainerId("Default Container for " + space.name, id -> {
                            space.containerId = id;
                            if (space == store.active && BLANK.equals(current().url)
                                    && !current().containerId.equals(id)) closeTab(current());
                            saveAndRefresh();
                        });
                    }
                }).show();
    }

    private void chooseColor(Space space) {
        new AlertDialog.Builder(this).setTitle("Space color")
                .setSingleChoiceItems(COLOR_NAMES, space.color, (dialog, index) -> {
                    dialog.dismiss();
                    space.color = index;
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
        menu.getMenu().add("Pin tab").setEnabled(isWebUrl(tab.url)).setOnMenuItemClickListener(item -> {
            saveShortcut(tab, false);
            return true;
        });
    }

    private void saveCurrent(boolean essential) {
        saveShortcut(current(), essential);
    }

    private void saveShortcut(Tab tab, boolean essential) {
        if (!isWebUrl(tab.url)) return;
        ArrayList<Shortcut> list = essential ? store.active.essentials : store.active.pins;
        boolean present = list.stream().anyMatch(item ->
                item.url().equals(tab.url) && item.containerId().equals(tab.containerId));
        if (!present) {
            list.add(new Shortcut(tabTitle(tab), tab.url, tab.containerId));
            store.save();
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
            tab.session.loadUri(item.url());
        } else {
            openTab(item.url(), item.containerId());
        }
        show(Screen.PAGE);
    }

    private void startNewTab(String containerId) {
        Tab current = current();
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
        tab.session.close();
        if (owner.tabs.isEmpty()) openTab(BLANK, store.active.containerId);
        else if (owner.selected == tab) select(owner.tabs.get(owner.tabs.size() - 1));
        updateToolbar();
        show(screen);
    }

    private void saveAndRefresh() {
        store.save();
        show(screen);
    }

    private int accent() {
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

    private static String addressUrl(String value) {
        if (isWebUrl(value)) return value;
        if (!value.contains(" ") && isWebUrl("https://" + value)
                && (value.contains(".") || value.startsWith("localhost"))) {
            return "https://" + value;
        }
        return "https://duckduckgo.com/?q=" + Uri.encode(value);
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
        browser.releaseSession();
        for (SpaceTabs owner : sessions.values()) {
            for (Tab tab : owner.tabs) tab.session.close();
        }
        super.onDestroy();
    }
}
