package org.serene.android;

import static org.serene.android.SereneChrome.*;
import static org.serene.android.WorkspaceStore.*;

import org.serene.android.BrowserActivity.Screen;

import android.app.role.RoleManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.graphics.drawable.GradientDrawable;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import androidx.core.view.OneShotPreDrawListener;
import androidx.core.view.ViewCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

final class BrowserSettings {
    private final BrowserActivity activity;

    BrowserSettings(BrowserActivity activity) {
        this.activity = activity;
    }

    Screen returnFromSettings = Screen.SPACE;
    String settingsQuery = "";
    String settingsQueryBeforeReveal;
    Screen settingsSearchDestination;
    private String settingsSearchTarget;
    Space settingsSpace;
    String settingsContainerId;
    SearchShortcuts.Shortcut settingsSearchShortcut;
    SpaceRouting.Rule settingsRoutingRule;

    void openSettings() {
        activity.hideKeyboard();
        returnFromSettings = activity.screen;
        activity.show(Screen.SETTINGS);
    }

    private void chooseHaptics() {
        BrowserHaptics haptics = activity.ui.haptics;
        SereneDialog dialog = activity.popup(R.drawable.ic_sliders, "Haptics");
        SeekBar slider = new WaveSlider(activity, activity.ui, activity.accent());
        slider.setMax(haptics.steps());
        slider.setProgress(haptics.stepForStrength(activity.prefs.hapticStrength()));
        slider.setContentDescription("Haptic strength");
        if (Build.VERSION.SDK_INT >= 30) slider.setStateDescription(haptics.label(slider.getProgress()));
        dialog.body.addView(slider, new LinearLayout.LayoutParams(-1, activity.ui.dp(42)));

        TextView level = activity.ui.text(haptics.label(slider.getProgress()), 14, activity.accent());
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
            activity.prefs.choose("hapticStrength", haptics.strengthForStep(slider.getProgress()));
            activity.show(activity.screen);
        }).show();
    }

    void renderSettings() {
        LinearLayout body = settingsPage("Settings", returnFromSettings);
        LinearLayout search = activity.ui.row();
        search.setBackground(activity.ui.pillSurface(TILE));
        search.addView(activity.ui.icon(R.drawable.ic_search, MUTED, null, null), activity.square(44));
        EditText query = new EditText(activity);
        query.setHint("Search settings");
        query.setSingleLine();
        query.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        query.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        query.setTextColor(activity.ui.resolve(TEXT));
        query.setHintTextColor(activity.ui.resolve(MUTED));
        query.setTextSize(15);
        query.setBackground(null);
        query.setPaddingRelative(0, 0, activity.ui.dp(8), 0);
        query.setText(settingsQuery);
        query.setSelection(query.length());
        search.addView(query, new LinearLayout.LayoutParams(0, activity.ui.dp(48), 1));
        ImageView clear = activity.ui.icon(R.drawable.ic_close, MUTED, "Clear settings search", () -> query.setText(""));
        search.addView(clear, activity.square(48));
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, -2);
        size.setMargins(activity.ui.dp(16), 0, activity.ui.dp(16), activity.ui.dp(8));
        activity.chromePage.addView(search, activity.chromePage.getChildCount() - 1, size);

        LinearLayout normal = activity.ui.column();
        mainSettings(new SettingsRows(Screen.SETTINGS, "Settings", normal, null));
        body.addView(normal);
        ScrollView scroll = (ScrollView) body.getParent();
        FrameLayout frame = (FrameLayout) scroll.getParent();
        RecyclerView results = new RecyclerView(activity);
        results.setLayoutManager(new LinearLayoutManager(activity));
        results.setItemAnimator(null);
        // Keep enough rows for a full screen when filtering replaces the result set.
        int rowsPerScreen = activity.getResources().getDisplayMetrics().heightPixels / activity.ui.dp(67) + 1;
        results.getRecycledViewPool().setMaxRecycledViews(0, rowsPerScreen);
        results.setPadding(body.getPaddingLeft(), body.getPaddingTop(), body.getPaddingRight(), body.getPaddingBottom());
        results.setClipToPadding(false);
        SearchResults adapter = new SearchResults();
        results.setAdapter(adapter);
        frame.addView(results, new FrameLayout.LayoutParams(-1, -1));
        TextView empty = section("No matching settings");
        empty.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        empty.setVisibility(View.GONE);
        body.addView(empty);
        List<SettingsSearch.Result> index = new ArrayList<>();
        Runnable filter = () -> {
            clear.setVisibility(settingsQuery.isEmpty() ? View.INVISIBLE : View.VISIBLE);
            boolean searching = !settingsQuery.trim().isEmpty();
            normal.setVisibility(searching ? View.GONE : View.VISIBLE);
            scroll.scrollTo(0, 0);
            if (!searching) {
                results.setVisibility(View.GONE);
                empty.setVisibility(View.GONE);
                scroll.setVisibility(View.VISIBLE);
                return;
            }
            if (index.isEmpty()) {
                mainSettings(new SettingsRows(Screen.SETTINGS, "Settings", null, index));
                for (Screen page : List.of(Screen.GESTURES, Screen.GESTURE_TUTORIALS, Screen.APPEARANCE, Screen.BROWSING, Screen.PRIVACY, Screen.AD_BLOCKING, Screen.SITES,
                        Screen.INTEGRATIONS, Screen.SYNC, Screen.SPACES, Screen.ROUTING, Screen.CONTAINERS,
                        Screen.SEARCH_SHORTCUTS, Screen.HARDWARE_SHORTCUTS, Screen.LAYOUT_BACKUP, Screen.PAYMENT_CARDS)) {
                    settingsRows(page, index);
                }
                for (Space space : activity.store.spaces) {
                    SettingsRows rows = new SettingsRows(Screen.SPACE_SETTINGS, "Spaces › " + space.name, null, index);
                    rows.prepareDestination = () -> settingsSpace = space;
                    renderSpaceDetails(space, rows);
                }
                for (Container container : activity.store.containers) {
                    SettingsRows rows = new SettingsRows(Screen.CONTAINER_SETTINGS,
                            "Containers › " + container.name(), null, index);
                    rows.prepareDestination = () -> settingsContainerId = container.id();
                    renderContainerSettings(container, rows);
                }
            }
            List<SettingsSearch.Result> matches = SettingsSearch.find(index, settingsQuery);
            scroll.setVisibility(matches.isEmpty() ? View.VISIBLE : View.GONE);
            empty.setVisibility(matches.isEmpty() ? View.VISIBLE : View.GONE);
            results.setVisibility(matches.isEmpty() ? View.GONE : View.VISIBLE);
            adapter.submit(matches);
            results.scrollToPosition(0);
        };
        query.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            activity.hideKeyboard();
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

    private final class SearchResults extends RecyclerView.Adapter<SearchRow> {
        private List<SettingsSearch.Result> matches = List.of();

        void submit(List<SettingsSearch.Result> results) {
            if (matches.equals(results)) return;
            matches = results;
            notifyDataSetChanged();
        }

        @Override public int getItemCount() { return matches.size(); }

        @Override public SearchRow onCreateViewHolder(ViewGroup parent, int type) {
            return new SearchRow();
        }

        @Override public void onBindViewHolder(SearchRow row, int position) {
            row.bind(matches.get(position));
        }
    }

    private final class SearchRow extends RecyclerView.ViewHolder {
        private final ImageView icon = activity.ui.icon(0, activity.accent(), null, null);
        private final TextView title = activity.ui.title("", 15);
        private final TextView subtitle = activity.ui.text("", 13, MUTED);
        private SettingsSearch.Result result;

        SearchRow() {
            super(activity.ui.row());
            LinearLayout row = (LinearLayout) itemView;
            row.setLayoutParams(new RecyclerView.LayoutParams(-1, -2));
            LinearLayout labels = activity.ui.column();
            BrowserActivity.singleLine(title);
            labels.addView(title);
            subtitle.setPadding(0, activity.ui.dp(5), 0, 0);
            labels.addView(subtitle);
            configureRow(row, icon, labels, activity.ui.icon(R.drawable.ic_next, MUTED, null, null),
                    true, () -> result.open().run());
        }

        void bind(SettingsSearch.Result match) {
            if (result == match) return;
            result = match;
            icon.setImageResource(match.icon());
            title.setText(match.title());
            subtitle.setText(match.section());
            itemView.setContentDescription(match.title() + ", " + match.section());
        }
    }

    private void mainSettings(SettingsRows rows) {
        rows.link(R.drawable.ic_sync, "Mozilla Sync", null, () -> activity.show(Screen.SYNC), () -> {
            LinearLayout row = settingRow(R.drawable.ic_sync, "Mozilla Sync",
                    !activity.sync.getConnected() ? "Sign in to sync with desktop Zen" :
                    activity.sync.getLastSync() == 0 ? "Connected · Ready to sync" :
                    (activity.sync.getAutomatic() ? "Automatic" : "Manual") + " · Last synced " +
                            android.text.format.DateUtils.getRelativeTimeSpanString(activity.sync.getLastSync()), () -> activity.show(Screen.SYNC));
            row.setBackground(activity.ui.ripple(TILE, 17));
            return row;
        });
        rows.section("Browser");
        rows.link(R.drawable.ic_palette, "Look and feel", null, () -> activity.show(Screen.APPEARANCE));
        rows.link(R.drawable.ic_sliders, "Browsing and search", null, () -> activity.show(Screen.BROWSING));
        rows.link(R.drawable.ic_gesture, "Gestures", null, () -> activity.show(Screen.GESTURES));
        rows.link(R.drawable.ic_shield, "Privacy and security", null, () -> activity.show(Screen.PRIVACY));
        rows.link(R.drawable.ic_globe, "Site settings", null, () -> activity.show(Screen.SITES));
        rows.divider(10);
        rows.section("Workspace");
        rows.link(R.drawable.ic_space, "Spaces", null, () -> activity.show(Screen.SPACES));
        rows.link(R.drawable.ic_container, "Containers", null, () -> activity.show(Screen.CONTAINERS));
        rows.link(R.drawable.zen_picker_extension_puzzle, "Integrations", "Previews for supported pinned tabs",
                () -> activity.show(Screen.INTEGRATIONS));
        rows.section("Library");
        rows.link(R.drawable.ic_bookmark, "Bookmarks", null, () -> activity.libraryScreen.openLibrary(Screen.BOOKMARKS));
        rows.link(R.drawable.ic_history, "History", null, () -> activity.libraryScreen.openLibrary(Screen.HISTORY));
        rows.link(R.drawable.ic_downloads, "Downloads", null, activity.downloadControls::openDownloads);
        rows.link(R.drawable.ic_lock, "Saved passwords", null, activity.passwordScreen::openSavedPasswords);
        rows.section("Maintenance");
        rows.link(R.drawable.ic_downloads, "Layout and settings backup", null, () -> activity.show(Screen.LAYOUT_BACKUP));
        if (activity.updates != null) {
            rows.row(R.drawable.ic_refresh, "Check for updates", "GitHub Releases", activity.updates::check);
            if (!BuildConfig.DEBUG) rows.toggle(R.drawable.ic_history, "Automatic checks",
                    "Check GitHub once a day when you open the browser", "updateChecks", true);
        }
        rows.divider(20);
        rows.add(R.drawable.ic_space, "Licenses and source", "About", this::settingsAbout);
    }

    private View settingsAbout() {
        TextView about = activity.ui.text(activity.getString(R.string.app_name) + " " + BuildConfig.VERSION_NAME + "\n"
                + activity.getString(R.string.app_subtitle), 13, MUTED);
        about.setPadding(activity.ui.dp(5), activity.ui.dp(12), 0, activity.ui.dp(12));
        activity.ui.action(about, Color.TRANSPARENT, 12, () -> {
            try (java.io.InputStream stream = activity.getAssets().open("NOTICE.txt")) {
                String notice = new java.util.Scanner(stream, "UTF-8").useDelimiter("\\A").next();
                activity.popup(R.drawable.ic_space, "Licenses and source")
                        .setLinkedMessage("[" + activity.getString(R.string.browser_name) + " source code]("
                                + BuildConfig.SOURCE_URL + ")\n\n" + notice,
                                url -> {
                                    activity.tabNavigation.openTab(url, activity.currentSpace().containerId);
                                    activity.show(Screen.PAGE);
                                })
                        .cancelButton("Close").show();
            } catch (java.io.IOException ignored) {
                activity.toast("Could not load license notices");
            }
        });
        return about;
    }

    void settingsRows(Screen page, List<SettingsSearch.Result> index) {
        String title = switch (page) {
            case GESTURES -> "Gestures";
            case GESTURE_TUTORIALS -> "Gesture tutorials";
            case APPEARANCE -> "Look and feel";
            case BROWSING -> "Browsing and search";
            case PRIVACY -> "Privacy and security";
            case AD_BLOCKING -> "Ad blocking";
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
            case GESTURE_TUTORIALS -> Screen.GESTURES;
            case ROUTING -> Screen.SPACES;
            case SEARCH_SHORTCUTS, HARDWARE_SHORTCUTS -> Screen.BROWSING;
            case AD_BLOCKING, PAYMENT_CARDS -> Screen.PRIVACY;
            default -> Screen.SETTINGS;
        };
        SettingsRows rows = new SettingsRows(page, title, index == null ? settingsPage(title, parent) : null, index);
        switch (page) {
            case GESTURES -> renderGestures(rows);
            case GESTURE_TUTORIALS -> renderGestureTutorials(rows);
            case APPEARANCE -> renderAppearance(rows);
            case BROWSING -> renderBrowsing(rows);
            case PRIVACY -> renderPrivacy(rows);
            case AD_BLOCKING -> renderAdBlocking(rows);
            case SITES -> renderSites(rows);
            case INTEGRATIONS -> activity.pinPreviews.renderIntegrations(rows);
            case SYNC -> activity.syncScreen.renderSync(rows);
            case SPACES -> renderSpaceSettings(rows);
            case ROUTING -> renderSpaceRouting(rows);
            case CONTAINERS -> renderContainers(rows);
            case SEARCH_SHORTCUTS -> renderSearchShortcuts(rows);
            case HARDWARE_SHORTCUTS -> renderHardwareShortcuts(rows);
            case LAYOUT_BACKUP -> renderBackupSettings(rows);
            case PAYMENT_CARDS -> renderPaymentCards(rows);
        }
    }

    private void renderGestures(SettingsRows rows) {
        rows.section("Gesture settings");
        rows.toggle(R.drawable.zen_picker_folder, "Long press for new folder",
                "Touch and hold a Space heading or empty area to create a folder", "folderLongPress", true);
        rows.section("Learn gestures");
        rows.link(R.drawable.ic_gesture, "Gesture tutorials", null,
                () -> activity.show(Screen.GESTURE_TUTORIALS));
    }

    private void renderGestureTutorials(SettingsRows rows) {
        Configuration config = activity.getResources().getConfiguration();
        boolean tablet = WorkspaceSidebar.widthDp(config.screenWidthDp,
                config.smallestScreenWidthDp, activity.prefs.mobileView()) > 0;
        rows.section(tablet ? "Tablet mode" : "Phone");
        var playback = rows.body == null ? null : new GestureTutorial.Playback();
        for (GestureTutorial lesson : GestureTutorial.values()) {
            if (!lesson.available(tablet)) continue;
            rows.add(R.drawable.ic_gesture, lesson.title, lesson.instruction, () -> {
                LinearLayout card = activity.ui.column();
                card.setBackground(activity.ui.surface(TILE, 17));
                card.setPadding(activity.ui.dp(14), activity.ui.dp(14), activity.ui.dp(14), activity.ui.dp(14));
                card.addView(activity.ui.title(lesson.title, 17));
                card.addView(activity.ui.text(lesson.instruction, 14, TEXT));

                GestureTutorial.Sketch sketch = new GestureTutorial.Sketch(activity, playback, lesson, tablet, activity.prefs.toolbarAtTop(tablet),
                        activity.ui.resolve(MUTED), activity.accent(), activity.ui.resolve(PANEL));
                card.addView(sketch, new LinearLayout.LayoutParams(-1, activity.ui.dp(164)));
                LinearLayout slot = activity.ui.column();
                slot.addView(card);
                slot.setPadding(0, 0, 0, activity.ui.dp(10));
                return slot;
            });
        }
    }

    private void openSetting(Screen page, String title) {
        activity.hideKeyboard();
        if (page == Screen.SETTINGS) {
            settingsQueryBeforeReveal = settingsQuery;
            settingsQuery = "";
        } else {
            settingsSearchDestination = page;
        }
        settingsSearchTarget = title;
        try {
            activity.show(page);
        } finally {
            settingsSearchTarget = null;
        }
    }

    private void settingsBack(Screen parent) {
        if (activity.screen == Screen.SETTINGS && (settingsQueryBeforeReveal != null || !settingsQuery.isEmpty())) {
            activity.hideKeyboard();
            settingsQuery = settingsQueryBeforeReveal == null ? "" : settingsQueryBeforeReveal;
            settingsQueryBeforeReveal = null;
            activity.show(Screen.SETTINGS);
        } else {
            activity.show(activity.screen == settingsSearchDestination ? Screen.SETTINGS : parent);
        }
    }

    final class SettingsRows {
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
            if (body != null) body.addView(BrowserSettings.this.section(title));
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
                activity.hideKeyboard();
                action.run();
                if (activity.screen != Screen.SETTINGS) settingsSearchDestination = activity.screen;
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
                outline.setCornerRadius(activity.ui.dp(13));
                outline.setStroke(activity.ui.dp(1), activity.accent());
                row.setForeground(outline);
                OneShotPreDrawListener.add(row, () -> row.requestRectangleOnScreen(
                        new Rect(0, 0, row.getWidth(), row.getHeight()), true));
            }
        }
    }

    private void refreshPreferences(String key) {
        if (SereneApplication.WEBSITE_PUSH_PREF.equals(key)) {
            ((SereneApplication) activity.getApplication()).refreshWebsitePush();
            activity.show(activity.screen);
            return;
        }
        activity.ui.light = activity.prefs.light(activity);
        activity.prefs.applyRuntime(BrowserActivity.runtime);
        for (SpaceTabs owner : activity.sessionController.sessions.values()) {
            for (Tab tab : owner.tabs) {
                if (key.equals("desktop")) tab.desktop = activity.prefs.enabled("desktop", false);
                activity.prefs.applySession(tab.session, tab.desktop);
            }
        }
        if (key.equals("theme") || key.equals("toolbar")) {
            activity.root.removeView(activity.toolbar);
            activity.pageControls.setupToolbar();
        }
        activity.show(activity.screen);
    }

    private View choiceSetting(int icon, String title, String key, String description, String[] values) {
        int selected = activity.prefs.choice(key);
        return settingRow(icon, title, values[selected], () -> {
            SereneDialog dialog = activity.popup(icon, title);
            if (description != null) dialog.setMessage(description);
            dialog.setSingleChoiceItems(values, selected, (window, index) -> {
                activity.prefs.choose(key, index);
                refreshPreferences(key);
            }).show();
        });
    }

    private View toggleSetting(int icon, String title, String subtitle, String key, boolean fallback) {
        LinearLayout row = activity.ui.row();
        row.setMinimumHeight(activity.ui.dp(subtitle == null ? 55 : 70));
        row.setPadding(0, activity.ui.dp(8), activity.ui.dp(8), activity.ui.dp(8));
        row.addView(activity.ui.icon(icon, activity.accent(), null, null), new LinearLayout.LayoutParams(activity.ui.dp(43), activity.ui.dp(44)));
        LinearLayout label = rowText(title, subtitle);
        label.setPadding(0, 0, activity.ui.dp(8), 0);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        boolean value = activity.prefs.enabled(key, fallback);
        row.addView(switchIndicator(value));
        row.setContentDescription(title + (value ? ", on" : ", off") + (subtitle == null ? "" : ", " + subtitle));
        activity.ui.action(row, Color.TRANSPARENT, 12, () -> {
            activity.prefs.enable(key, !value);
            refreshPreferences(key);
        });
        return row;
    }

    android.widget.Switch switchIndicator(boolean value) {
        android.widget.Switch control = new android.widget.Switch(activity);
        control.setChecked(value);
        control.setClickable(false);
        control.setFocusable(false);
        control.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int[][] states = {{android.R.attr.state_checked}, {}};
        control.setThumbTintList(new android.content.res.ColorStateList(states, new int[]{activity.accent(), activity.ui.resolve(MUTED)}));
        control.setTrackTintList(new android.content.res.ColorStateList(states,
                new int[]{(activity.accent() & 0x00ffffff) | 0x77000000, activity.ui.resolve(LINE)}));
        return control;
    }

    private void renderBackupSettings(SettingsRows rows) {
        if (rows.body != null) {
            TextView description = activity.ui.text("Save a JSON copy of your Spaces, pins, folders, Essentials, routing, "
                    + "shortcuts and selected settings. Backups include saved website addresses. Keep them private.", 15, MUTED);
            description.setPadding(activity.ui.dp(6), activity.ui.dp(6), activity.ui.dp(6), activity.ui.dp(12));
            rows.body.addView(description);
        }
        rows.row(R.drawable.ic_downloads, "Export backup", "Save layout and settings to a JSON file",
                () -> activity.exportBackup.launch("serene-layout.json"));
        rows.row(R.drawable.ic_open_in_new, "Import backup", "Select a JSON backup to restore",
                () -> activity.importBackup.launch(new String[]{"application/json", "text/plain"}));
    }

    private void renderAppearance(SettingsRows rows) {
        rows.section("Browser theme");
        rows.add(R.drawable.ic_palette, "Browser theme", "Dark Light System", this::browserThemeChoices);
        Space space = activity.currentSpace();
        rows.row(R.drawable.ic_palette, "Edit Space theme", space.name, () -> activity.spaceEditor.editSpaceTheme(space));
        rows.divider(8);
        rows.section("Layout");
        boolean tablet = WorkspaceSidebar.isTablet(activity.getResources().getConfiguration().smallestScreenWidthDp);
        if (tablet) {
            rows.toggle(R.drawable.ic_layout, "Mobile view", "Use full-screen Home instead of the sidebar",
                    BrowserPreferences.MOBILE_VIEW, activity.prefs.mobileView());
        }
        rows.choose(R.drawable.ic_layout, "Essentials per row", "columns", "4", "3", "5");
        if (tablet && !activity.prefs.mobileView()) {
            rows.choose(R.drawable.ic_toolbar, "Address bar", BrowserPreferences.SIDEBAR_TOOLBAR, "Top", "Bottom");
        } else {
            rows.choose(R.drawable.ic_toolbar, "Address bar", "toolbar", "Bottom", "Top");
        }
        rows.section("Touch feedback");
        rows.add(R.drawable.ic_sliders, "Haptics", "Vibration and touch feedback",
                () -> settingRow(R.drawable.ic_sliders, "Haptics",
                        activity.ui.haptics.label(activity.ui.haptics.stepForStrength(activity.prefs.hapticStrength())), this::chooseHaptics));
        rows.section("Websites");
        rows.choose(R.drawable.ic_globe, "Website theme", "websiteTheme", "System", "Light", "Dark");
        rows.choose(R.drawable.ic_type, "Text size", "textSize", "System", "85%", "100%", "115%", "130%", "150%");
    }

    private View browserThemeChoices() {
        LinearLayout themes = activity.ui.row();
        themes.setPadding(0, 0, 0, activity.ui.dp(6));
        String[] names = {"Dark", "Light", "System"};
        int[] symbols = {R.drawable.ic_moon, R.drawable.ic_sun, R.drawable.ic_system};
        for (int i = 0; i < names.length; i++) {
            int index = i;
            LinearLayout preview = activity.ui.column();
            preview.setGravity(Gravity.CENTER);
            preview.setMinimumHeight(activity.ui.dp(82));
            boolean selected = activity.prefs.choice("theme") == i;
            int color = selected ? activity.accent() : activity.ui.resolve(MUTED);
            preview.addView(activity.ui.icon(symbols[i], color, null, null), activity.square(36));
            TextView label = activity.ui.text(names[i], 14, color);
            label.setGravity(Gravity.CENTER);
            preview.addView(label);
            activity.ui.action(preview, selected ? SELECTED : TILE, 15, () -> {
                activity.prefs.choose("theme", index);
                refreshPreferences("theme");
            });
            preview.setSelected(selected);
            preview.setContentDescription(names[i] + " theme");
            preview.setPadding(0, activity.ui.dp(8), 0, activity.ui.dp(8));
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            size.setMargins(activity.ui.dp(4), 0, activity.ui.dp(4), 0);
            themes.addView(preview, size);
        }
        return themes;
    }

    private void renderBrowsing(SettingsRows rows) {
        rows.section("General");
        boolean defaultBrowser = isDefaultBrowser();
        rows.row(R.drawable.ic_globe,
                defaultBrowser ? "Default browser" : "Make default browser",
                defaultBrowser ? activity.getString(R.string.browser_short_name) + " is your default browser" : null,
                this::requestDefaultBrowser);
        rows.row(R.drawable.ic_search, "Search engine", activity.store.searchEngine, this::chooseSearch);
        rows.link(R.drawable.ic_search, "Site search shortcuts", null, () -> activity.show(Screen.SEARCH_SHORTCUTS));
        rows.link(R.drawable.ic_sliders, "Hardware shortcuts", null, () -> activity.show(Screen.HARDWARE_SHORTCUTS));
        rows.section("Tabs");
        rows.choose(R.drawable.ic_tabs, "On startup", "startup", "Show current Space", "Continue last tab");
        rows.toggle(R.drawable.ic_toolbar, "Show full address", "Keep the complete URL visible on pages", "fullUrl", false);
        rows.toggle(R.drawable.ic_media, "Background audio", "Keep media playing when switching tabs", "backgroundAudio", true);
        rows.section("Accessibility");
        rows.toggle(R.drawable.ic_zoom, "Always allow zoom", "Allow pinch zoom even on sites that restrict it", "zoom", false);
    }

    private boolean isDefaultBrowser() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            RoleManager roles = activity.getSystemService(RoleManager.class);
            if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_BROWSER)) {
                return roles.isRoleHeld(RoleManager.ROLE_BROWSER);
            }
        }
        Intent webLink = new Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
                .addCategory(Intent.CATEGORY_BROWSABLE);
        ResolveInfo browser = activity.getPackageManager().resolveActivity(webLink, PackageManager.MATCH_DEFAULT_ONLY);
        return browser != null && browser.activityInfo != null
                && activity.getPackageName().equals(browser.activityInfo.packageName);
    }

    private void requestDefaultBrowser() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            RoleManager roles = activity.getSystemService(RoleManager.class);
            if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_BROWSER)
                    && !roles.isRoleHeld(RoleManager.ROLE_BROWSER)) {
                try {
                    activity.defaultBrowserRequest.launch(roles.createRequestRoleIntent(RoleManager.ROLE_BROWSER));
                    return;
                } catch (ActivityNotFoundException unavailable) {
                    // Fall back to the system's default apps settings.
                }
            }
        }
        try {
            activity.defaultBrowserRequest.launch(new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS));
        } catch (ActivityNotFoundException unavailable) {
            activity.toast("Open Android Settings → Apps → Default apps");
        }
    }

    private void renderPrivacy(SettingsRows rows) {
        rows.section("Protection");
        rows.link(R.drawable.ic_shield, "Ad blocking", "uBlock Origin and site exceptions",
                () -> activity.show(Screen.AD_BLOCKING));
        rows.chooseWithDescription(R.drawable.ic_shield, "Tracking protection", "tracking",
                "Standard blocks known trackers while keeping most sites working.\n\n"
                        + "Strict blocks a wider range of trackers. Some site features may stop working.",
                "Standard", "Strict");
        rows.choose(R.drawable.ic_globe, "Cross-site cookies", "cookies", "Isolate by site", "Block third-party cookies");
        rows.toggle(R.drawable.ic_lock, "HTTPS-Only Mode", "Require encrypted connections for websites", "https", false);
        rows.toggle(R.drawable.ic_eye, "Global Privacy Control", "Ask sites not to sell or share your data", "gpc", false);
        SereneApplication application = (SereneApplication) activity.getApplication();
        if (rows.body == null ? application.getWebsitePushAvailable() : application.refreshWebsitePush()) {
            rows.section("Website notifications");
            rows.toggle(R.drawable.zen_picker_bell, "Background Web Push",
                    "Receive notifications from allowed sites via Google Play services",
                    SereneApplication.WEBSITE_PUSH_PREF, false);
        }
        rows.section("On this device");
        rows.toggle(R.drawable.ic_history, "Remember history", activity.sync.getHistoryEnabled()
                ? "Save visited pages here and in Mozilla Sync" : "Save visited pages in the local library", "history", true);
        Runnable openCards = () -> activity.show(Screen.PAYMENT_CARDS);
        rows.link(R.drawable.ic_lock, "Payment cards", "Credit cards and card autofill", openCards,
                () -> settingRow(R.drawable.ic_lock, "Payment cards", activity.prefs.enabled("cardAutofill", false) ? "On" : "Off",
                        openCards));
        rows.row(R.drawable.ic_trash, "Delete browsing data", "Choose history, cache or site data", this::clearData);
        rows.row(R.drawable.ic_shield, "Privacy policy", null, () -> {
            activity.tabNavigation.openTab("https://github.com/hiddemoens/Serene-Browser/blob/main/PRIVACY.md", activity.currentSpace().containerId);
            activity.show(Screen.PAGE);
        });
    }

    private void renderAdBlocking(SettingsRows rows) {
        AdBlocking blocking = activity.adBlocking();
        String description = "Block ads with uBlock Origin in regular and Private Spaces";
        rows.add(R.drawable.ic_shield, "Block ads", description,
                () -> settingsSwitch(R.drawable.ic_shield, "Block ads", description,
                        blocking.enabled(), enabled -> {
                            Tab tab = activity.sessionController.current();
                            blocking.setEnabled(enabled, tab == null ? null : tab::reloadIfOpen);
                        }));
        rows.section("Paused sites");
        var hosts = blocking.pausedHosts();
        if (hosts.isEmpty() && rows.body != null) {
            rows.body.addView(activity.ui.text("Pause ad blocking from a page’s menu.", 14, MUTED));
        }
        for (String host : hosts) {
            rows.row(R.drawable.ic_globe, host, "Resume ad blocking", () -> {
                Tab tab = activity.sessionController.current();
                Runnable reload = tab != null && host.equals(AdBlocking.host(tab.url)) ? tab::reloadIfOpen : null;
                blocking.setPaused(host, false, reload);
                activity.show(Screen.AD_BLOCKING);
            });
        }
    }

    private void renderPaymentCards(SettingsRows rows) {
        String title = "Card autofill";
        String description = "Save cards on this device and confirm your Android screen lock each time you fill one.";
        rows.add(R.drawable.ic_lock, title, "Credit cards and saved payment methods",
                () -> settingsSwitch(R.drawable.ic_lock, title, description,
                        activity.prefs.enabled("cardAutofill", false), enabled -> {
                            activity.prefs.enable("cardAutofill", enabled);
                            configureAutofill();
                        }));
        LinearLayout body = rows.body;
        if (body == null) return;
        body.addView(section("Saved cards"));
        LinearLayout entries = activity.ui.column();
        entries.addView(section("Loading cards…"));
        body.addView(entries);
        activity.sync.cardCandidates(cards -> {
            if (activity.isDestroyed() || activity.isFinishing() || activity.screen != Screen.PAYMENT_CARDS || !entries.isAttachedToWindow()) return;
            entries.removeAllViews();
            if (cards.length == 0) {
                entries.addView(section("No saved cards"));
                return;
            }
            for (var card : cards) {
                String number = card.number;
                String label = number == null || number.length() < 4 ? "Saved card"
                        : "Card ending in " + number.substring(number.length() - 4);
                var remove = activity.ui.icon(R.drawable.ic_trash, MUTED, "Remove " + label, () ->
                        activity.popup(R.drawable.ic_trash, "Remove saved card?").setMessage(label)
                                .cancelButton("Cancel").confirm("Remove", true, () ->
                                        activity.sync.removeCard(card.guid, ok -> {
                                            if (activity.isFinishing() || activity.isDestroyed()) return;
                                            if (ok && activity.screen == Screen.PAYMENT_CARDS) activity.show(Screen.PAYMENT_CARDS);
                                            activity.toast(ok ? "Card removed" : "Could not remove card");
                                        })).show());
                entries.addView(settingRow(R.drawable.ic_lock, label, null, null, remove));
            }
        });
    }

    private void clearData() {
        boolean[] selected = new boolean[3];
        activity.popup(R.drawable.ic_trash, "Delete browsing data?")
                .setMultiChoiceItems(new String[]{"Local browsing history (keeps synced copies)", "Cached web content",
                        "Cookies and site data in all Containers (signs you out of sites)"}, selected)
                .cancelButton("Cancel").confirm("Delete", true, () -> {
                    if (selected[0]) {
                        activity.store.history.clear();
                        activity.store.clearRecentlyClosed();
                        activity.store.save();
                    }
                    long flags = selected[1] ? org.mozilla.geckoview.StorageController.ClearFlags.ALL_CACHES : 0;
                    if (selected[2]) flags |= org.mozilla.geckoview.StorageController.ClearFlags.SITE_DATA;
                    if (flags != 0) BrowserActivity.runtime.getStorageController().clearData(flags)
                            .accept(ignored -> {
                                if (selected[2]) ((SereneApplication) activity.getApplication()).clearWebsitePushSubscriptions()
                                        .accept(done -> activity.toast("Browsing data deleted"),
                                                error -> activity.toast("Browsing data deleted. Could not clear push subscriptions."));
                                else activity.toast("Browsing data deleted");
                            }, error -> activity.toast("Could not clear site data"));
                    else if (selected[0]) activity.toast("Local history cleared");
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
        TextView note = activity.ui.text("Reload open pages after changing these settings. Mozilla sign-in uses a separate session.", 14, MUTED);
        note.setPadding(activity.ui.dp(8), activity.ui.dp(14), activity.ui.dp(8), 0);
        rows.body.addView(note);
    }

    private void renderHardwareShortcuts(SettingsRows rows) {
        for (var action : HardwareShortcuts.Action.values()) {
            HardwareShortcuts.Chord binding = activity.hardwareShortcuts.chord(action);
            rows.row(R.drawable.ic_sliders, action.label,
                    binding == null ? "Unassigned" : binding.label(), () -> editHardwareShortcut(action));
        }
        rows.row(R.drawable.ic_refresh, "Reset shortcuts", null,
                () -> activity.popup(R.drawable.ic_refresh, "Reset hardware shortcuts?")
                        .cancelButton("Cancel").confirm("Reset", false, () -> {
                            activity.hardwareShortcuts.reset();
                            saveHardwareShortcuts();
                        }).show());
    }

    private void editHardwareShortcut(HardwareShortcuts.Action action) {
        SereneDialog dialog = activity.popup(R.drawable.ic_sliders, action.label)
                .setMessage("Press a key combination on your hardware keyboard.")
                .cancelButton("Cancel")
                .secondaryButton("Clear shortcut", () -> {
                    activity.hardwareShortcuts.assign(action, null);
                    saveHardwareShortcuts();
                });
        dialog.setOnKeyListener((window, keyCode, event) -> {
            var chord = HardwareShortcuts.Chord.from(event);
            if (chord == null) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                dialog.dismiss();
                var existing = activity.hardwareShortcuts.action(chord);
                if (existing != null && existing != action) {
                    activity.popup(R.drawable.ic_sliders, chord.label() + " is assigned to " + existing.label)
                            .cancelButton("Cancel").confirm("Reassign", false, () -> {
                                activity.hardwareShortcuts.assign(action, chord);
                                saveHardwareShortcuts();
                            }).show();
                } else {
                    activity.hardwareShortcuts.assign(action, chord);
                    saveHardwareShortcuts();
                }
            }
            return true;
        });
        dialog.show();
    }

    private void saveHardwareShortcuts() {
        activity.prefs.saveHardwareShortcuts(activity.hardwareShortcuts);
        activity.show(Screen.HARDWARE_SHORTCUTS);
    }

    private void renderSearchShortcuts(SettingsRows rows) {
        if (rows.body != null) populateSearchShortcuts(rows.body);
        rows.link(R.drawable.ic_plus, "Add shortcut", null, () -> openSearchShortcut(null));
    }

    private void populateSearchShortcuts(LinearLayout body) {
        TextView help = activity.ui.text("Type a keyword followed by your search in the address bar.", 14, MUTED);
        help.setPadding(activity.ui.dp(6), activity.ui.dp(6), activity.ui.dp(6), activity.ui.dp(10));
        body.addView(help);
        for (SearchShortcuts.Shortcut site : activity.store.searchShortcuts.entries) {
            body.addView(settingRow(R.drawable.ic_search, site.keyword(), site.host(),
                    () -> openSearchShortcut(site)));
        }
    }

    private void openSearchShortcut(SearchShortcuts.Shortcut shortcut) {
        settingsSearchShortcut = shortcut;
        activity.show(Screen.SEARCH_SHORTCUT);
    }

    void renderSearchShortcut(SearchShortcuts.Shortcut existing) {
        LinearLayout body = settingsPage(existing == null ? "Add shortcut" : "Edit shortcut", Screen.SEARCH_SHORTCUTS);
        EditText keyword = settingsField(body, "Search keyword", existing == null ? "" : existing.keyword(),
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        EditText template = settingsField(body, "Search URL", existing == null ? "" : existing.template(),
                InputType.TYPE_TEXT_VARIATION_URI);
        TextView help = activity.ui.text("Replace the search terms in the URL with %s.", 14, MUTED);
        help.setPadding(activity.ui.dp(6), activity.ui.dp(8), activity.ui.dp(6), 0);
        body.addView(help);
        body.addView(settingRow(R.drawable.ic_check, "Save shortcut", null, () -> {
            if (existing != null && !activity.store.searchShortcuts.entries.contains(existing)) {
                activity.toast("This shortcut is no longer available");
                activity.show(Screen.SEARCH_SHORTCUTS);
                return;
            }
            String key = keyword.getText().toString();
            String url = template.getText().toString();
            if (!activity.store.searchShortcuts.available(key, existing)) {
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
            activity.store.searchShortcuts.put(existing, key, url);
            activity.store.saveSearchShortcuts();
            activity.show(Screen.SEARCH_SHORTCUTS);
        }, null));
        if (existing != null) {
            addDivider(body, 8);
            body.addView(settingRow(R.drawable.ic_trash, "Remove shortcut", null, () -> {
                if (activity.store.searchShortcuts.entries.remove(existing)) activity.store.saveSearchShortcuts();
                activity.show(Screen.SEARCH_SHORTCUTS);
            }, null));
        }
    }

    private void chooseSearch() {
        String[] engines = {"DuckDuckGo", "Google", "Bing", "Brave"};
        activity.popup(R.drawable.ic_search, "Search engine")
                .setSingleChoiceItems(engines, java.util.Arrays.asList(engines).indexOf(activity.store.searchEngine),
                        (dialog, index) -> {
                            activity.store.searchEngine = engines[index];
                            activity.saveAndRefresh();
                        }).show();
    }

    void configureAutofill() {
        BrowserActivity.runtime.getSettings().setLoginAutofillEnabled(false);
        BrowserActivity.runtime.getSettings().setCreditCardSecurityCodeEnabled(false);
        BrowserActivity.runtime.setAutocompleteStorageDelegate(activity.sync.getPasswordsEnabled() || activity.sync.getAddressesEnabled()
                || activity.prefs.enabled("cardAutofill", false) ? activity.formPrompts : null);
    }

    void toggleAddresses() {
        if (activity.sync.getBusy()) { activity.toast("Wait for sync to finish"); return; }
        boolean enable = !activity.sync.getAddressesEnabled();
        activity.popup(R.drawable.ic_home, enable ? "Sync addresses with Mozilla?" : "Turn off address sync?")
                .setMessage(enable
                        ? "Store contact and shipping details on this phone. Choose an address to fill on supported HTTPS forms or confirm saving one to Mozilla Sync."
                        : "Remove saved addresses from this phone, including unsynced changes. Other devices keep their addresses.")
                .cancelButton("Cancel")
                .confirm(enable ? "Enable and sync" : "Turn off", !enable, () ->
                        activity.sync.setAddresses(enable, error -> autofillChanged(enable, error))).show();
    }

    private void autofillChanged(boolean enable, String error) {
        if (activity.isDestroyed() || activity.isFinishing()) return;
        configureAutofill();
        if (error == null && enable) activity.syncScreen.syncNow();
        else activity.syncScreen.syncFinished(error);
    }

    void togglePasswords() {
        if (activity.sync.getBusy()) { activity.toast("Wait for sync to finish"); return; }
        boolean enable = !activity.sync.getPasswordsEnabled();
        activity.popup(R.drawable.ic_lock, enable ? "Sync passwords with Mozilla?" : "Turn off password sync?")
                .setMessage(enable
                        ? "Save an encrypted copy on this phone. Choose a login on matching HTTPS pages in regular Spaces. Passwords you choose to save also sync to your other devices."
                        : "Remove saved passwords from this phone, including any unsynced changes. Passwords on other devices stay intact.")
                .cancelButton("Cancel")
                .confirm(enable ? "Enable and sync" : "Turn off", !enable, () ->
                        activity.sync.setPasswords(enable, error -> autofillChanged(enable, error))).show();
    }

    private void renderSpaceRouting(SettingsRows rows) {
        rows.row(R.drawable.ic_globe, "Unmatched external links", routingName(activity.store.routing.external),
                () -> chooseRoutingSpace("Unmatched external links", id -> {
                    activity.store.routing.external = id;
                    activity.routingBridge.saveRouting();
                }));
        if (rows.body != null) {
            TextView description = activity.ui.text("First matching rule wins.", 14, MUTED);
            description.setPadding(activity.ui.dp(6), activity.ui.dp(14), activity.ui.dp(6), activity.ui.dp(8));
            rows.body.addView(description);
            for (int i = 0; i < activity.store.routing.rules.size(); i++) {
                SpaceRouting.Rule rule = activity.store.routing.rules.get(i);
                var row = settingRow(R.drawable.ic_space, rule.reference(),
                        rule.match().label + " · " + routingName(rule.destination()), () -> openRoutingRule(rule), null);
                if (i > 0) {
                    var up = activity.ui.icon(R.drawable.ic_down, MUTED, "Move " + rule.reference() + " up",
                            () -> moveRoutingRule(rule, -1));
                    up.setRotation(180);
                    row.addView(up, activity.square(48));
                }
                if (i + 1 < activity.store.routing.rules.size()) {
                    row.addView(activity.ui.icon(R.drawable.ic_down, MUTED, "Move " + rule.reference() + " down",
                            () -> moveRoutingRule(rule, 1)), activity.square(48));
                }
                rows.body.addView(row);
            }
        }
        rows.link(R.drawable.ic_plus, "Add rule", null, () -> openRoutingRule(null));
    }

    private String routingName(String id) {
        Space space = activity.tabNavigation.spaceById(id);
        return space == null ? "Current Space" : space.name;
    }

    private void chooseRoutingSpace(String title, Consumer<String> choice) {
        List<Space> spaces = new ArrayList<>(activity.store.spaces);
        ArrayList<String> names = new ArrayList<>();
        names.add("Current Space");
        for (Space space : spaces) names.add(space.name);
        activity.popup(R.drawable.ic_space, title).setItems(names.toArray(String[]::new), (dialog, index) -> {
            if (index == 0) choice.accept(SpaceRouting.CURRENT);
            else if (activity.store.spaces.contains(spaces.get(index - 1))) choice.accept(spaces.get(index - 1).id);
        }).show();
    }

    private void moveRoutingRule(SpaceRouting.Rule rule, int direction) {
        int index = activity.store.routing.rules.indexOf(rule);
        int next = index + direction;
        if (index < 0 || next < 0 || next >= activity.store.routing.rules.size()) return;
        java.util.Collections.swap(activity.store.routing.rules, index, next);
        activity.routingBridge.saveRouting();
    }

    private void openRoutingRule(SpaceRouting.Rule rule) {
        settingsRoutingRule = rule;
        activity.show(Screen.ROUTING_RULE);
    }

    void renderRoutingRule(SpaceRouting.Rule rule) {
        LinearLayout body = settingsPage(rule == null ? "Add rule" : "Edit rule", Screen.ROUTING);
        var matches = SpaceRouting.Match.values();
        String[] matchLabels = java.util.Arrays.stream(matches).map(match -> match.label).toArray(String[]::new);
        IntSupplier match = settingsPicker(body, R.drawable.ic_globe, "Match URL", matchLabels,
                rule == null ? SpaceRouting.Match.CONTAINS.ordinal() : rule.match().ordinal(), "");
        EditText reference = settingsField(body, "Match value", rule == null ? "" : rule.reference(),
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        List<String> destinations = new ArrayList<>();
        destinations.add(SpaceRouting.CURRENT);
        for (Space space : activity.store.spaces) destinations.add(space.id);
        String[] names = destinations.stream().map(this::routingName).toArray(String[]::new);
        int selected = rule == null ? 0 : Math.max(0, destinations.indexOf(rule.destination()));
        IntSupplier destination = settingsPicker(body, R.drawable.ic_space, "Open in Space", names, selected, "");
        body.addView(settingRow(R.drawable.ic_check, "Save rule", null, () -> {
            if (rule != null && !activity.store.routing.rules.contains(rule)) {
                activity.toast("This rule is no longer available");
                activity.show(Screen.ROUTING);
                return;
            }
            String value = reference.getText().toString().trim();
            if (value.isEmpty()) {
                reference.setError("Enter a match value");
                reference.requestFocus();
                return;
            }
            String target = destinations.get(destination.getAsInt());
            if (!SpaceRouting.CURRENT.equals(target) && activity.tabNavigation.spaceById(target) == null) {
                activity.toast("The selected Space is no longer available");
                return;
            }
            try {
                activity.store.routing.put(rule, value, matches[match.getAsInt()], target);
                activity.routingBridge.saveRouting();
            } catch (java.util.regex.PatternSyntaxException invalid) {
                reference.setError("Enter a valid regular expression");
                reference.requestFocus();
            }
        }, null));
        if (rule != null) {
            addDivider(body, 8);
            body.addView(settingRow(R.drawable.ic_trash, "Remove rule", null, () -> {
                activity.store.routing.rules.remove(rule);
                activity.routingBridge.saveRouting();
            }, null));
        }
    }

    private void renderSpaceSettings(SettingsRows rows) {
        rows.link(R.drawable.ic_globe, "Space Routing", null, () -> activity.show(Screen.ROUTING));
        for (Space space : activity.store.spaces) {
            String detail = activity.store.containerName(space.containerId) + " container";
            if (space.locked) detail += " · Screen lock";
            String subtitle = detail;
            rows.link(R.drawable.ic_space, space.name, subtitle, () -> openSpaceSettings(space),
                    () -> settingRow(activity.spaceImage(space, activity.accent()), space.name, subtitle,
                            () -> openSpaceSettings(space), activity.ui.icon(R.drawable.ic_next, MUTED, null, null)));
        }
        if (activity.spaceAccess.spaceLocks.hasUnlocked())
            rows.row(R.drawable.ic_lock, "Lock Spaces now", null, () -> {
                activity.spaceAccess.lockSpacesNow();
                if (activity.screen == Screen.SPACES) activity.show(activity.screen);
            });
        rows.row(R.drawable.ic_plus, "New Space", null, activity.spaceEditor::createSpace);
    }

    void openSpaceSettings(Space space) {
        settingsSpace = space;
        activity.show(Screen.SPACE_SETTINGS);
    }

    void renderSpaceDetails(Space space, SettingsRows rows) {
        rows.row(R.drawable.ic_type, "Rename Space", null,
                () -> activity.spaceEditor.askName("Rename Space", space.name, name -> {
                    if (!activity.store.spaces.contains(space)) return;
                    space.name = name;
                    activity.saveAndRefresh();
                }));
        rows.row(R.drawable.ic_space, "Change icon", null,
                () -> activity.spaceEditor.chooseSpaceIcon(space.icon, icon -> {
                    if (!activity.store.spaces.contains(space)) return;
                    space.icon = icon;
                    activity.saveAndRefresh();
                }, () -> {}));
        rows.row(R.drawable.ic_container, "Default Container", activity.store.containerName(space.containerId),
                () -> activity.spaceEditor.chooseDefault(space));
        rows.row(R.drawable.ic_open_in_new, "App link choices", null, () -> {
            if (activity.spaceAccess.spaceLocks.requiresUnlock(space)) activity.spaceAccess.unlockSpace(space, () -> activity.show(Screen.APP_LINK_CHOICES));
            else activity.show(Screen.APP_LINK_CHOICES);
        });
        rows.row(R.drawable.ic_lock, "Screen lock", space.locked ? "On" : "Off",
                () -> activity.spaceEditor.changeSpaceLock(space));
        rows.divider(8);
        rows.row(R.drawable.zen_picker_folder, "New folder", null, () -> {
            Runnable create = () -> activity.workspaceFolders.createTabFolder(space, TabFolders.ROOT);
            if (activity.spaceAccess.spaceLocks.requiresUnlock(space)) activity.spaceAccess.unlockSpace(space, create);
            else create.run();
        });
        rows.divider(8);
        rows.row(R.drawable.ic_close, "Unload Space", null, () -> activity.tabMenu.confirmUnload(space, null));
        rows.row(R.drawable.ic_trash, "Delete Space", null, () -> activity.spaceEditor.confirmDeleteSpace(space));
    }

    void renderAppLinkChoices(Space space) {
        LinearLayout body = settingsPage("App link choices", Screen.SPACE_SETTINGS);
        body.addView(section(space.name));
        var choices = activity.prefs.appLinkChoices(space.id);
        if (choices.isEmpty()) {
            TextView empty = activity.ui.text("No saved app link choices", 15, MUTED);
            empty.setPadding(activity.ui.dp(5), activity.ui.dp(8), activity.ui.dp(5), 0);
            body.addView(empty);
        }
        choices.forEach((host, choice) -> {
            boolean browser = BrowserPreferences.APP_LINK_BROWSER.equals(choice);
            ImageView forget = activity.ui.icon(R.drawable.ic_close, MUTED, "Forget choice for " + host, () -> {
                activity.prefs.setAppLinkChoice(space.id, host, null);
                activity.show(Screen.APP_LINK_CHOICES);
            });
            body.addView(settingRow(browser ? R.drawable.ic_globe : R.drawable.ic_open_in_new, host,
                    browser ? "Continue in Serene" : "Open app", null, forget));
        });
    }

    private void renderContainers(SettingsRows rows) {
        if (rows.body != null) {
            TextView description = activity.ui.text("Tabs in each Container keep their own cookies and site logins. "
                    + "Assign a default Container to each Space.", 15, MUTED);
            description.setPadding(activity.ui.dp(6), activity.ui.dp(6), activity.ui.dp(6), activity.ui.dp(15));
            description.setLineSpacing(activity.ui.dp(3), 1f);
            rows.body.addView(description);
        }
        for (Container container : activity.store.containers) {
            rows.link(container.drawable(), container.name(), null, () -> openContainerSettings(container.id()));
        }
        rows.row(R.drawable.ic_plus, "New Container", null, () -> activity.spaceEditor.createContainer(id -> activity.show(Screen.CONTAINERS)));
    }

    LinearLayout settingsPage(String title, Screen back) {
        LinearLayout header = activity.ui.row();
        header.setPadding(activity.ui.dp(6), activity.ui.dp(8), activity.ui.dp(16), activity.ui.dp(10));
        Runnable goBack = () -> settingsBack(back);
        activity.screenBackAction = goBack;
        header.addView(activity.ui.icon(R.drawable.ic_back, TEXT, "Back", goBack),
                new LinearLayout.LayoutParams(activity.ui.dp(48), activity.ui.dp(52)));
        header.addView(activity.ui.title(title, 26));
        activity.chromePage.addView(header);
        FrameLayout frame = new FrameLayout(activity);
        activity.chromePage.addView(frame, new LinearLayout.LayoutParams(-1, 0, 1));
        return scrollBody(frame, 16);
    }

    LinearLayout scrollBody(FrameLayout frame, int sidePadding) {
        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        LinearLayout body = activity.ui.column();
        body.setPadding(activity.ui.dp(sidePadding), activity.ui.dp(3), activity.ui.dp(sidePadding), activity.ui.dp(16));
        scroll.addView(body, new FrameLayout.LayoutParams(-1, -2));
        frame.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        return body;
    }

    LinearLayout settingRow(int icon, String title, String subtitle, Runnable action) {
        return settingRow(icon, title, subtitle, action, activity.ui.icon(R.drawable.ic_next, MUTED, null, null));
    }

    LinearLayout settingRow(int icon, String title, String subtitle, Runnable action, View trailing) {
        return settingRow(activity.ui.icon(icon, activity.accent(), null, null), title, subtitle, action, trailing);
    }

    LinearLayout settingRow(View icon, String title, String subtitle, Runnable action, View trailing) {
        LinearLayout row = activity.ui.row();
        configureRow(row, icon, rowText(title, subtitle), trailing, subtitle != null, action);
        row.setContentDescription(subtitle == null ? title : title + ", " + subtitle);
        return row;
    }

    private void configureRow(LinearLayout row, View icon, View labels, View trailing,
                              boolean hasSubtitle, Runnable action) {
        row.setMinimumHeight(activity.ui.dp(hasSubtitle ? 67 : 54));
        row.addView(icon, new LinearLayout.LayoutParams(activity.ui.dp(43), activity.ui.dp(44)));
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        if (trailing != null) row.addView(trailing, new LinearLayout.LayoutParams(activity.ui.dp(48), activity.ui.dp(44)));
        if (action != null) activity.ui.action(row, Color.TRANSPARENT, 13, action);
    }

    LinearLayout rowText(String title, String subtitle) {
        LinearLayout text = activity.ui.column();
        TextView primary = activity.ui.title(title, 15);
        BrowserActivity.singleLine(primary);
        text.addView(primary);
        if (subtitle != null) {
            TextView detail = activity.ui.text(subtitle, 13, MUTED);
            detail.setPadding(0, activity.ui.dp(5), 0, 0);
            text.addView(detail);
        }
        return text;
    }

    EditText settingsField(LinearLayout body, String label, String value, int inputType) {
        TextView heading = section(label);
        EditText field = new EditText(activity);
        field.setId(View.generateViewId());
        heading.setLabelFor(field.getId());
        field.setSingleLine();
        field.setSaveEnabled(false);
        field.setInputType(InputType.TYPE_CLASS_TEXT | inputType);
        field.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        field.setTextSize(16);
        field.setTextColor(activity.ui.resolve(TEXT));
        field.setHintTextColor(activity.ui.resolve(MUTED));
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        field.setBackground(activity.ui.surface(TILE, 12));
        field.setPadding(activity.ui.dp(12), activity.ui.dp(10), activity.ui.dp(12), activity.ui.dp(10));
        field.setMinimumHeight(activity.ui.dp(48));
        field.setText(value);
        body.addView(heading);
        body.addView(field);
        return field;
    }

    IntSupplier settingsPicker(LinearLayout body, int icon, String title, String[] labels,
                                       int selected, String fallback) {
        int[] choice = {selected};
        String initial = selected < 0 ? fallback : labels[selected];
        LinearLayout row = settingRow(icon, title, initial, null);
        TextView detail = (TextView) ((LinearLayout) row.getChildAt(1)).getChildAt(1);
        activity.ui.action(row, Color.TRANSPARENT, 13, () -> {
            activity.hideKeyboard();
            activity.popup(icon, title).setSingleChoiceItems(labels, choice[0], (window, index) -> {
                choice[0] = index;
                detail.setText(labels[index]);
                row.setContentDescription(title + ", " + labels[index]);
            }).show();
        });
        body.addView(row);
        return () -> choice[0];
    }

    LinearLayout settingsSwitch(int icon, String title, String subtitle, boolean checked,
                                        Consumer<Boolean> change) {
        var indicator = switchIndicator(checked);
        LinearLayout row = settingRow(icon, title, subtitle, null, indicator);
        ViewCompat.setStateDescription(row, checked ? "On" : "Off");
        activity.ui.action(row, Color.TRANSPARENT, 13, () -> {
            boolean enabled = !indicator.isChecked();
            indicator.setChecked(enabled);
            ViewCompat.setStateDescription(row, enabled ? "On" : "Off");
            change.accept(enabled);
        });
        return row;
    }

    TextView section(String label) {
        TextView text = activity.ui.title(label, 14);
        text.setTextColor(activity.accent());
        text.setPadding(activity.ui.dp(5), activity.ui.dp(16), 0, activity.ui.dp(8));
        return text;
    }

    void addDivider(LinearLayout list, int margin) {
        View divider = new View(activity);
        divider.setBackgroundColor(activity.ui.resolve(LINE));
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, activity.ui.dp(1));
        size.setMargins(activity.ui.dp(4), activity.ui.dp(margin), activity.ui.dp(4), activity.ui.dp(3));
        list.addView(divider, size);
    }

    private void openContainerSettings(String id) {
        settingsContainerId = id;
        activity.show(Screen.CONTAINER_SETTINGS);
    }

    void renderContainerSettings(Container container, SettingsRows rows) {
        rows.row(R.drawable.ic_type, "Rename Container", null,
                () -> activity.spaceEditor.askName("Rename Container", container.name(), name -> activity.spaceEditor.updateContainer(container.id(), name, null)));
        rows.row(container.drawable(), "Change icon", null,
                () -> activity.spaceEditor.chooseContainerIcon(container.icon(), icon -> activity.spaceEditor.updateContainer(container.id(), null, icon)));
        if (!WorkspaceStore.DEFAULT_CONTAINER_ID.equals(container.id()) && activity.store.containers.size() > 1) {
            rows.divider(8);
            rows.row(R.drawable.ic_trash, "Delete Container", null, () -> activity.spaceEditor.confirmDeleteContainer(container));
        }
    }
}
