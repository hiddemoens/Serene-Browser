package org.zenandroid;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSessionSettings;
import org.mozilla.geckoview.GeckoView;

import java.util.ArrayList;
import java.util.UUID;
import java.util.function.Consumer;

public final class BrowserActivity extends Activity {
    private static final String BLANK = "about:blank";
    private static final int BACKGROUND = Color.rgb(27, 24, 34);
    private static final int SURFACE = Color.rgb(49, 42, 63);
    private static final int ACCENT = Color.rgb(221, 193, 252);
    private static GeckoRuntime runtime;

    private record Container(String id, String name) {}
    private record Essential(String title, String url, String containerId) {}

    private static final class Space {
        final String name;
        String containerId;
        final ArrayList<Essential> essentials = new ArrayList<>();
        final ArrayList<Tab> tabs = new ArrayList<>();
        Tab selected;

        Space(String name, String containerId) {
            this.name = name;
            this.containerId = containerId;
        }
    }

    private static final class Tab {
        final GeckoSession session;
        final String containerId;
        String url;
        String title = "";
        boolean canGoBack;

        Tab(GeckoSession session, String containerId, String url) {
            this.session = session;
            this.containerId = containerId;
            this.url = url;
        }
    }

    private final ArrayList<Container> containers = new ArrayList<>();
    private final ArrayList<Space> spaces = new ArrayList<>();
    private SharedPreferences preferences;
    private Space space;
    private GeckoView browser;
    private ScrollView panel;
    private LinearLayout panelContent;
    private EditText address;
    private Button tabsButton;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        preferences = getSharedPreferences("spaces", MODE_PRIVATE);
        restore();
        if (runtime == null) {
            runtime = GeckoRuntime.create(getApplicationContext());
        }

        LinearLayout root = column();
        root.setBackgroundColor(BACKGROUND);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                var safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            } else {
                view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });

        FrameLayout content = new FrameLayout(this);
        browser = new GeckoView(this);
        content.addView(browser, new FrameLayout.LayoutParams(-1, -1));
        panel = new ScrollView(this);
        panel.setBackgroundColor(BACKGROUND);
        panel.setVisibility(View.GONE);
        panelContent = column();
        panelContent.setPadding(dp(16), dp(12), dp(16), dp(20));
        panel.addView(panelContent);
        content.addView(panel, new FrameLayout.LayoutParams(-1, -1));
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setPadding(dp(8), dp(6), dp(8), dp(6));
        toolbar.setBackgroundColor(SURFACE);
        Button back = button("‹", () -> {
            if (space.selected.canGoBack) space.selected.session.goBack();
        });
        back.setContentDescription("Back");
        toolbar.addView(back, new LinearLayout.LayoutParams(dp(48), dp(52)));
        address = new EditText(this);
        address.setSingleLine();
        address.setSelectAllOnFocus(true);
        address.setHint("Search or enter address");
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setImeOptions(EditorInfo.IME_ACTION_GO);
        address.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_GO) return false;
            String value = address.getText().toString().trim();
            if (!value.isEmpty()) {
                hideKeyboard();
                showPanel(false);
                space.selected.session.loadUri(addressUrl(value));
            }
            return true;
        });
        toolbar.addView(address, new LinearLayout.LayoutParams(0, dp(52), 1));
        tabsButton = button("1", () -> {
            hideKeyboard();
            showPanel(panel.getVisibility() != View.VISIBLE);
        });
        toolbar.addView(tabsButton, new LinearLayout.LayoutParams(dp(52), dp(52)));
        root.addView(toolbar);
        root.setFocusableInTouchMode(true);
        setContentView(root);
        root.requestFocus();
        root.requestApplyInsets();
        openTab(BLANK, space.containerId);
        showPanel(true);
    }

    private String addressUrl(String value) {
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

    private void openTab(String url, String containerId) {
        Tab tab = createTab(space, url, containerId);
        tab.session.open(runtime);
        select(tab);
        if (!BLANK.equals(url)) tab.session.loadUri(url);
    }

    private Tab createTab(Space owner, String url, String containerId) {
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
                if (space.selected == tab && !address.hasFocus()) updateToolbar();
            }

            @Override public void onCanGoBack(GeckoSession session, boolean canGoBack) {
                tab.canGoBack = canGoBack;
            }

            @Override public GeckoResult<GeckoSession> onNewSession(GeckoSession session, String uri) {
                if (!isWebUrl(uri)) return GeckoResult.fromValue(null);
                Tab child = createTab(owner, uri, containerId);
                owner.selected = child;
                if (space == owner) browser.post(() -> {
                    if (space == owner && owner.selected == child && child.session.isOpen()) {
                        select(child);
                        showPanel(false);
                    }
                });
                return GeckoResult.fromValue(child.session);
            }
        });
        session.setContentDelegate(new GeckoSession.ContentDelegate() {
            @Override public void onTitleChange(GeckoSession session, String title) {
                tab.title = title == null ? "" : title;
            }
        });
        return tab;
    }

    private void select(Tab tab) {
        if (browser.getSession() != tab.session) {
            browser.releaseSession();
            browser.setSession(tab.session);
        }
        space.selected = tab;
        updateToolbar();
    }

    private void updateToolbar() {
        address.setText(BLANK.equals(space.selected.url) ? "" : space.selected.url);
        tabsButton.setText(Integer.toString(space.tabs.size()));
        tabsButton.setContentDescription("Tabs, " + space.tabs.size() + " open in " + space.name);
    }

    private void switchSpace(Space next) {
        space = next;
        if (next.selected == null) openTab(BLANK, next.containerId);
        else select(next.selected);
        persist();
        showPanel(true);
    }

    private void showPanel(boolean visible) {
        panel.setVisibility(visible ? View.VISIBLE : View.GONE);
        browser.setVisibility(visible ? View.INVISIBLE : View.VISIBLE);
        if (visible) renderPanel();
    }

    private void renderPanel() {
        panelContent.removeAllViews();
        panelContent.addView(heading("Spaces"));
        for (Space item : spaces) {
            Button choice = button(item.name, () -> switchSpace(item));
            choice.setSelected(item == space);
            if (item == space) choice.setTextColor(ACCENT);
            panelContent.addView(choice);
        }
        panelContent.addView(button("+ Space", () -> askName("New Space", name -> {
            Space created = new Space(name, space.containerId);
            spaces.add(created);
            switchSpace(created);
        })));
        panelContent.addView(button("Container · " + containerName(space.containerId), this::chooseContainer));

        panelContent.addView(heading("Essentials"));
        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(2);
        for (Essential essential : space.essentials) {
            Button tile = button(essential.title(), () -> {
                for (Tab tab : space.tabs) {
                    if (tab.url.equals(essential.url()) && tab.containerId.equals(essential.containerId())) {
                        select(tab);
                        showPanel(false);
                        return;
                    }
                }
                openTab(essential.url(), essential.containerId());
                showPanel(false);
            });
            tile.setMaxLines(2);
            tile.setOnLongClickListener(view -> {
                new AlertDialog.Builder(this).setTitle("Remove " + essential.title() + "?")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Remove", (dialog, which) -> {
                            space.essentials.remove(essential);
                            persist();
                            renderPanel();
                        }).show();
                return true;
            });
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                    GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f));
            lp.width = 0;
            lp.height = dp(66);
            grid.addView(tile, lp);
        }
        panelContent.addView(grid, new LinearLayout.LayoutParams(-1, -2));
        if (isWebUrl(space.selected.url)) {
            panelContent.addView(button("+ Save current page", this::addEssential));
        }

        panelContent.addView(heading("Tabs"));
        panelContent.addView(button("+ New tab", () -> {
            openTab(BLANK, space.containerId);
            showPanel(false);
            address.requestFocus();
            ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE))
                    .showSoftInput(address, InputMethodManager.SHOW_IMPLICIT);
        }));
        for (Tab tab : space.tabs) {
            LinearLayout row = new LinearLayout(this);
            Button open = button(tabLabel(tab) + " · " + containerName(tab.containerId), () -> {
                select(tab);
                showPanel(false);
            });
            open.setSingleLine();
            open.setEllipsize(android.text.TextUtils.TruncateAt.END);
            if (tab == space.selected) open.setTextColor(ACCENT);
            row.addView(open, new LinearLayout.LayoutParams(0, -2, 1));
            Button close = button("×", () -> closeTab(tab));
            close.setContentDescription("Close " + tabLabel(tab));
            row.addView(close, new LinearLayout.LayoutParams(dp(52), -2));
            panelContent.addView(row);
        }
    }

    private void closeTab(Tab tab) {
        if (browser.getSession() == tab.session) browser.releaseSession();
        space.tabs.remove(tab);
        tab.session.close();
        if (space.tabs.isEmpty()) openTab(BLANK, space.containerId);
        else if (space.selected == tab) select(space.tabs.get(space.tabs.size() - 1));
        updateToolbar();
        renderPanel();
    }

    private void addEssential() {
        Tab tab = space.selected;
        for (Essential item : space.essentials) {
            if (item.url().equals(tab.url) && item.containerId().equals(tab.containerId)) return;
        }
        space.essentials.add(new Essential(tabLabel(tab), tab.url, tab.containerId));
        persist();
        renderPanel();
    }

    private void chooseContainer() {
        ArrayList<String> names = new ArrayList<>();
        for (Container container : containers) names.add(container.name());
        names.add("+ New Container");
        new AlertDialog.Builder(this).setTitle("Container for new tabs")
                .setItems(names.toArray(new String[0]), (dialog, index) -> {
                    if (index < containers.size()) assignContainer(containers.get(index));
                    else askName("New Container", name -> {
                        Container created = new Container(UUID.randomUUID().toString(), name);
                        containers.add(created);
                        assignContainer(created);
                    });
                }).show();
    }

    private void assignContainer(Container container) {
        space.containerId = container.id();
        if (BLANK.equals(space.selected.url) && !space.selected.containerId.equals(container.id())) {
            closeTab(space.selected);
            if (!space.selected.containerId.equals(container.id())) openTab(BLANK, container.id());
        }
        persist();
        renderPanel();
    }

    private String containerName(String id) {
        for (Container container : containers) if (container.id().equals(id)) return container.name();
        return id;
    }

    private void askName(String title, Consumer<String> save) {
        EditText field = new EditText(this);
        field.setSingleLine();
        field.setHint("Name");
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(title).setView(field)
                .setNegativeButton("Cancel", null).setPositiveButton("Create", null).create();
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

    private void restore() {
        try {
            JSONObject data = new JSONObject(preferences.getString("layout", "{}"));
            JSONArray savedContainers = data.optJSONArray("containers");
            for (int i = 0; savedContainers != null && i < savedContainers.length(); i++) {
                JSONObject item = savedContainers.getJSONObject(i);
                containers.add(new Container(item.getString("id"), item.getString("name")));
            }
            JSONArray savedSpaces = data.optJSONArray("spaces");
            for (int i = 0; savedSpaces != null && i < savedSpaces.length(); i++) {
                JSONObject item = savedSpaces.getJSONObject(i);
                Space restored = new Space(item.getString("name"), item.getString("container"));
                JSONArray essentials = item.getJSONArray("essentials");
                for (int j = 0; j < essentials.length(); j++) {
                    JSONObject entry = essentials.getJSONObject(j);
                    restored.essentials.add(new Essential(entry.getString("title"),
                            entry.getString("url"), entry.getString("container")));
                }
                spaces.add(restored);
            }
            if (!spaces.isEmpty()) {
                space = spaces.get(Math.max(0, Math.min(spaces.size() - 1, data.optInt("active"))));
                return;
            }
        } catch (org.json.JSONException invalidLayout) {
            containers.clear();
            spaces.clear();
        }
        containers.add(new Container("personal", "Personal"));
        containers.add(new Container("work", "Work"));
        spaces.add(new Space("Personal", "personal"));
        spaces.add(new Space("Work", "work"));
        space = spaces.get(0);
    }

    private void persist() {
        try {
            JSONArray savedContainers = new JSONArray();
            for (Container container : containers) {
                savedContainers.put(new JSONObject().put("id", container.id()).put("name", container.name()));
            }
            JSONArray savedSpaces = new JSONArray();
            for (Space item : spaces) {
                JSONArray essentials = new JSONArray();
                for (Essential essential : item.essentials) {
                    essentials.put(new JSONObject().put("title", essential.title())
                            .put("url", essential.url()).put("container", essential.containerId()));
                }
                savedSpaces.put(new JSONObject().put("name", item.name).put("container", item.containerId)
                        .put("essentials", essentials));
            }
            preferences.edit().putString("layout", new JSONObject().put("containers", savedContainers)
                    .put("spaces", savedSpaces).put("active", spaces.indexOf(space)).toString()).apply();
        } catch (org.json.JSONException failure) {
            Toast.makeText(this, "Could not save Spaces", Toast.LENGTH_SHORT).show();
        }
    }

    private String tabLabel(Tab tab) {
        if (!tab.title.trim().isEmpty()) return tab.title;
        String host = Uri.parse(tab.url).getHost();
        return host == null ? "New tab" : host;
    }

    private void hideKeyboard() {
        ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(address.getWindowToken(), 0);
        address.clearFocus();
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private TextView heading(String label) {
        TextView heading = new TextView(this);
        heading.setText(label);
        heading.setTextColor(ACCENT);
        heading.setTextSize(20);
        heading.setPadding(dp(4), dp(16), dp(4), dp(5));
        return heading;
    }

    private Button button(String label, Runnable action) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(label);
        button.setBackgroundTintList(ColorStateList.valueOf(SURFACE));
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        if (panel.getVisibility() == View.VISIBLE) showPanel(false);
        else if (space.selected.canGoBack) space.selected.session.goBack();
        else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        browser.releaseSession();
        for (Space item : spaces) {
            for (Tab tab : item.tabs) tab.session.close();
        }
        super.onDestroy();
    }
}
