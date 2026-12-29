package org.serene.android;

import static org.serene.android.SereneChrome.*;
import static org.serene.android.WorkspaceStore.*;

import org.serene.android.BrowserActivity.Screen;

import android.text.InputType;
import android.text.TextUtils;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.core.view.ViewCompat;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

final class WorkspaceFolders {
    private final BrowserActivity activity;

    WorkspaceFolders(BrowserActivity activity) {
        this.activity = activity;
    }

    LiveFolderLoader liveFolders;
    final Map<String, Runnable> liveFolderViews = new HashMap<>();
    BrowserActivity.LiveFolderPage liveFolderPage;
    private record PinnedEntry(String id, int depth) {}

    void addPinnedTabs(LinearLayout list, Space space) {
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
            if (folder == null) activity.workspaceView.addPin(list, space, pins.get(entry.id()), entry.depth());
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
        activity.store.save();
        int scrollY = ((View) list.getParent()).getScrollY();
        activity.show(activity.screen);
        if (activity.chromePage.findViewWithTag(space.id) instanceof ScrollView scroll) {
            scroll.post(() -> scroll.scrollTo(0, scrollY));
        }
    }

    private void addTabFolder(LinearLayout list, Space space, TabFolders.Folder folder, boolean expanded, int depth) {
        if (folder.live() != null) {
            addLiveFolder(list, space, folder, expanded, depth);
            return;
        }
        View icon = folder.icon().isEmpty() ? activity.ui.icon(R.drawable.zen_picker_folder, activity.accent(), null, null)
                : activity.spaceImage(folder.icon(), false, activity.accent());
        View caret = activity.ui.icon(expanded ? R.drawable.ic_down : R.drawable.ic_next, MUTED, null, null);
        LinearLayout row = activity.browserSettings.settingRow(icon, folder.name(), null,
                () -> toggleWorkspaceFolder(list, space, folder), caret);
        ViewCompat.setStateDescription(row, expanded ? "Expanded" : "Collapsed");
        activity.ui.bindLongClick(row, () -> editTabFolder(space, folder));
        activity.workspaceDrag.dropTarget(row, drag -> activity.workspaceDrag.placeDragged(drag, false, folder.id()), () -> {
            if (!space.folders.expanded.add(folder.id())) return;
            Map<String, Shortcut> pins = new HashMap<>();
            for (Shortcut pin : space.pins) pins.put(pin.id(), pin);
            LinearLayout children = activity.ui.column();
            addPinnedChildren(children, space, pins, space.folders.children(space.pins), folder.id(), depth + 1);
            list.addView(children, list.indexOfChild(row) + 1);
            if (caret instanceof ImageView image) image.setImageResource(R.drawable.ic_down);
            ViewCompat.setStateDescription(row, "Expanded");
            activity.store.save();
        });
        activity.workspaceView.addPinnedRow(list, row, depth);
    }

    void createTabFolder(Space space, String parent) {
        activity.popup(R.drawable.zen_picker_folder, "New folder")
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
        activity.spaceEditor.askName(config == null ? "New tab folder" : "New Live Folder", initial, name -> {
            if (!activity.store.spaces.contains(space) || (!parent.isEmpty() && !space.folders.folders.containsKey(parent))) return;
            if (!parent.isEmpty() && space.folders.folders.get(parent).live() != null) {
                activity.toast("Live Folders cannot contain manually added folders");
                return;
            }
            space.folders.add(name, parent, space.pins, config);
            if (!parent.isEmpty()) space.folders.expanded.add(parent);
            activity.saveAndRefresh();
        });
    }

    private void promptLiveFeed(Space space, String parent) {
        activity.popup(R.drawable.zen_picker_logo_rss, "RSS feed address")
                .input("", true, "Next", address -> {
                    try {
                        var config = LiveFolders.rssConfig(address);
                        nameTabFolder(space, parent, config, LiveFolders.webAddress(address).getHost());
                    } catch (java.io.IOException invalid) {
                        activity.toast(invalid.getMessage());
                    }
                }).show();
    }

    private void editTabFolder(Space space, TabFolders.Folder folder) {
        if (folder.live() != null) {
            editLiveFolder(space, folder);
            return;
        }
        activity.popup(R.drawable.zen_picker_folder, folder.name())
                .icons(R.drawable.ic_type, R.drawable.ic_plus, R.drawable.zen_picker_folder,
                        R.drawable.ic_pin, R.drawable.ic_trash)
                .setItems(new String[]{"Rename", "New subfolder", "Move to folder", "Move to front", "Remove folder"},
                        (dialog, index) -> {
                            if (!space.folders.folders.containsKey(folder.id())) return;
                            switch (index) {
                                case 0 -> activity.spaceEditor.askName("Rename folder", folder.name(), name -> {
                                    var current = space.folders.folders.get(folder.id());
                                    if (current == null) return;
                                    space.folders.folders.put(folder.id(),
                                            new TabFolders.Folder(folder.id(), name, current.icon(), current.live()));
                                    activity.saveAndRefresh();
                                });
                                case 1 -> createTabFolder(space, folder.id());
                                case 2 -> chooseTabFolder(space, folder.id());
                                case 3 -> {
                                    space.folders.moveToFront(folder.id());
                                    activity.saveAndRefresh();
                                }
                                case 4 -> activity.popup(R.drawable.ic_trash, "Remove folder?")
                                        .setMessage("Its pinned tabs and subfolders will move up one level.")
                                        .cancelButton("Cancel").confirm("Remove folder", true, () -> {
                                            space.folders.remove(folder.id());
                                            activity.saveAndRefresh();
                                        }).show();
                            }
                        }).show();
    }

    void chooseTabFolder(Space space, String id) {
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
        activity.popup(R.drawable.zen_picker_folder, "Move to folder")
                .setSingleChoiceItems(labels.toArray(new String[0]), destinations.indexOf(space.folders.parent(id)),
                        (dialog, index) -> {
                            String parent = destinations.get(index);
                            if (parent.equals(space.folders.parent(id)) || space.folders.contains(id, parent)
                                    || (!parent.isEmpty() && !space.folders.folders.containsKey(parent))) return;
                            if (!parent.isEmpty() && space.folders.folders.get(parent).live() != null) {
                                activity.toast("Live Folder contents are managed by their source");
                                return;
                            }
                            if (!space.folders.folders.containsKey(id)
                                    && space.pins.stream().noneMatch(pin -> pin.id().equals(id))) return;
                            space.folders.move(id, parent);
                            activity.saveAndRefresh();
                        }).show();
    }

    private void addLiveFolder(LinearLayout list, Space space, TabFolders.Folder folder, boolean expanded, int depth) {
        boolean rss = "rss".equals(folder.live().optString("type"));
        View mark = folder.icon().isEmpty()
                ? activity.ui.icon(rss ? R.drawable.zen_picker_logo_rss : R.drawable.zen_picker_logo_github, activity.accent(), null, null)
                : activity.spaceImage(folder.icon(), false, activity.accent());
        View caret = activity.ui.icon(expanded ? R.drawable.ic_down : R.drawable.ic_next, MUTED, null, null);
        LinearLayout row = activity.browserSettings.settingRow(mark, folder.name(), "Live Folder",
                () -> toggleWorkspaceFolder(list, space, folder), caret);
        row.setMinimumHeight(activity.ui.dp(67));
        ViewCompat.setStateDescription(row, expanded ? "Expanded Live Folder" : "Collapsed Live Folder");
        activity.ui.bindLongClick(row, () -> editLiveFolder(space, folder));
        LinearLayout.LayoutParams rowSize = new LinearLayout.LayoutParams(-1, -2);
        rowSize.setMarginStart(activity.ui.dp(14 * Math.min(depth, 5)));
        list.addView(row, rowSize);
        LinearLayout entries = activity.ui.column();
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
                LinearLayout entry = activity.browserSettings.settingRow(activity.siteIcon(item.url(), item.title(), 22, null), item.title(),
                        item.subtitle().isEmpty() ? null : item.subtitle(),
                        () -> openLiveFolderItem(space, folder, item, false), null);
                activity.ui.bindLongClick(entry, () -> activity.popup(R.drawable.zen_picker_folder, item.title())
                        .setItems(new String[]{"Open", "Keep as regular tab", "Dismiss"}, (dialog, index) -> {
                            if (index < 2) openLiveFolderItem(space, folder, item, index == 1);
                            else {
                                Tab tab = activity.sessionController.tabsFor(space).tabs.stream()
                                        .filter(open -> open.id.equals(LiveFolders.itemId(folder.id(), item.id())))
                                        .findFirst().orElse(null);
                                if (tab != null) activity.tabNavigation.closeTab(tab);
                                liveFolders.dismiss(space, folder, item.id());
                            }
                        }).show());
                activity.pinPreviews.addPinPreviewButton(entry, space, item.url(), space.containerId,
                        () -> openLiveFolderItem(space, folder, item, false));
                activity.workspaceView.addPinnedRow(entries, entry, depth + 1);
            }
            if (state.visible().isEmpty() && !state.loading) {
                TextView empty = activity.ui.text(state.error == null ? "No items to show" : "Previous entries are kept on refresh errors",
                        13, MUTED);
                empty.setPadding(activity.ui.dp(20 + 14 * Math.min(depth, 5)), activity.ui.dp(8), activity.ui.dp(8), activity.ui.dp(8));
                entries.addView(empty);
            }
            entries.addView(activity.browserSettings.settingRow(R.drawable.ic_refresh, "Refresh now", null,
                    () -> liveFolders.refresh(space, folder), null));
            if (state.error != null) entries.addView(activity.browserSettings.settingRow(R.drawable.ic_next,
                    rss ? "Open feed source" : "Open GitHub / sign in", activity.store.containerName(space.containerId),
                    () -> openLiveFolderSource(space, folder)));
        };
        liveFolderViews.put(space.id + "/" + folder.id(), update);
        update.run();
    }

    private void openLiveFolderItem(Space space, TabFolders.Folder folder, LiveFolders.Item item, boolean keep) {
        if (activity.currentSpace() != space || !space.folders.folders.containsKey(folder.id())) {
            activity.toast("The Live Folder is no longer available");
            return;
        }
        String id = LiveFolders.itemId(folder.id(), item.id());
        SpaceTabs owner = activity.sessionController.tabsFor(space);
        Tab tab = owner.tabs.stream().filter(open -> open.id.equals(id)).findFirst().orElse(null);
        if (tab == null) {
            tab = activity.sessionController.createTab(space, item.url(), space.containerId);
            tab.id = id;
            tab.title = item.title();
            owner.tabs.add(tab);
        }
        if (keep) {
            tab.id = UUID.randomUUID().toString();
            liveFolders.dismiss(space, folder, item.id());
        }
        activity.tabNavigation.select(tab);
        activity.sessionController.snapshotTabs();
        activity.scheduleChanges();
        activity.sidebarController.dismissFloatingSidebar();
        activity.show(Screen.PAGE);
    }

    private void openLiveFolderSource(Space space, TabFolders.Folder folder) {
        try {
            if (activity.currentSpace() != space) { activity.toast("Switch to this Space to open its source"); return; }
            String address = "github".equals(folder.live().optString("type")) ? "https://github.com/"
                    : LiveFolders.state(folder.live()).optString("url");
            activity.tabNavigation.openTab(LiveFolders.webAddress(address).toString(), space.containerId);
            activity.sidebarController.dismissFloatingSidebar();
            activity.show(Screen.PAGE);
        } catch (java.io.IOException invalid) {
            activity.toast(invalid.getMessage());
        }
    }

    private void editLiveFolder(Space space, TabFolders.Folder folder) {
        activity.popup(R.drawable.zen_picker_folder, folder.name())
                .setItems(new String[]{"Live Folder settings", "Refresh now", "Open source / sign in",
                        "Rename", "Move to folder", "Move to front", "Restore dismissed items", "Remove Live Folder"},
                        (dialog, index) -> {
                            if (!space.folders.folders.containsKey(folder.id())) {
                                activity.toast("This Live Folder no longer exists");
                                return;
                            }
                            switch (index) {
                                case 0 -> {
                                    liveFolderPage = new BrowserActivity.LiveFolderPage(space, folder.id(), activity.screen);
                                    activity.show(Screen.LIVE_FOLDER_SETTINGS);
                                }
                                case 1 -> liveFolders.refresh(space, folder);
                                case 2 -> openLiveFolderSource(space, folder);
                                case 3 -> activity.spaceEditor.askName("Rename Live Folder", folder.name(), name -> {
                                    var current = space.folders.folders.get(folder.id());
                                    if (current == null) { activity.toast("This Live Folder no longer exists"); return; }
                                    space.folders.folders.put(folder.id(),
                                            new TabFolders.Folder(folder.id(), name, current.icon(), current.live()));
                                    activity.saveAndRefresh();
                                });
                                case 4 -> chooseTabFolder(space, folder.id());
                                case 5 -> { space.folders.moveToFront(folder.id()); activity.saveAndRefresh(); }
                                case 6 -> liveFolders.restoreDismissed(space, folder);
                                case 7 -> activity.popup(R.drawable.ic_trash, "Remove Live Folder?")
                                        .setMessage("Remove this source and its local cached entries. Opened pages will remain as regular tabs.")
                                        .cancelButton("Cancel").confirm("Remove", true, () -> {
                                            detachLiveFolderTabs(space, folder);
                                            space.folders.remove(folder.id());
                                            activity.sessionController.snapshotTabs();
                                            activity.saveAndRefresh();
                                        }).show();
                            }
                        }).show();
    }

    private interface LiveFolderEdit { void apply(org.json.JSONObject config) throws org.json.JSONException, java.io.IOException; }

    private void updateLiveFolder(Space space, TabFolders.Folder folder, LiveFolderEdit edit) {
        var current = space.folders.folders.get(folder.id());
        if (current == null || current.live() == null || !current.live().toString().equals(folder.live().toString())) {
            activity.toast("Live Folder settings changed. Reopen its settings.");
            return;
        }
        try {
            var config = new org.json.JSONObject(current.live().toString());
            edit.apply(config);
            space.folders.folders.put(folder.id(), new TabFolders.Folder(folder.id(), current.name(), current.icon(), config));
            activity.saveAndRefresh();
            liveFolders.refresh(space, space.folders.folders.get(folder.id()));
        } catch (org.json.JSONException | java.io.IOException invalid) {
            activity.toast(invalid.getMessage());
        }
    }

    void renderLiveFolderSettings(BrowserActivity.LiveFolderPage page) {
        TabFolders.Folder folder = page.space().folders.folders.get(page.folderId());
        LinearLayout body = activity.browserSettings.settingsPage(folder.name(), page.back());
        try {
            JSONObject state = LiveFolders.state(folder.live());
            String type = folder.live().optString("type");
            if (!"rss".equals(type) && !"github".equals(type)) {
                body.addView(activity.browserSettings.section("This Live Folder source is unavailable on Android"));
                return;
            }
            LongSupplier interval = liveFolderPicker(body, R.drawable.ic_refresh, "Refresh interval",
                    new String[]{"15 minutes", "30 minutes", "1 hour", "2 hours", "4 hours", "8 hours"},
                    new long[]{900000, 1800000, 3600000, 7200000, 14400000, 28800000},
                    state.optLong("interval", LiveFolders.DEFAULT_INTERVAL));
            LiveFolderEdit source = "rss".equals(type) ? rssFolderSettings(body, state) : githubFolderSettings(body, state);
            activity.browserSettings.addDivider(body, 8);
            body.addView(activity.browserSettings.settingRow(R.drawable.ic_check, "Save Live Folder settings", null, () -> {
                activity.hideKeyboard();
                updateLiveFolder(page.space(), folder, config -> {
                    LiveFolders.state(config).put("interval", interval.getAsLong());
                    source.apply(config);
                });
            }, null));
        } catch (java.io.IOException invalid) {
            body.addView(activity.browserSettings.section(invalid.getMessage()));
        }
    }

    private LongSupplier liveFolderPicker(LinearLayout body, int icon, String title, String[] labels,
                                          long[] values, long current) {
        int selected = -1;
        for (int i = 0; i < values.length; i++) if (values[i] == current) selected = i;
        IntSupplier choice = activity.browserSettings.settingsPicker(body, icon, title, labels, selected, "Custom");
        return () -> choice.getAsInt() < 0 ? current : values[choice.getAsInt()];
    }

    private LiveFolderEdit rssFolderSettings(LinearLayout body, JSONObject state) {
        EditText feed = activity.browserSettings.settingsField(body, "Feed address", state.optString("url"), InputType.TYPE_TEXT_VARIATION_URI);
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
        body.addView(activity.browserSettings.section("GitHub filters"));
        for (int i = 0; i < (pulls ? keys.length : 2); i++) {
            int index = i;
            body.addView(activity.browserSettings.settingsSwitch(R.drawable.zen_picker_logo_github, labels[i], null, selected[i],
                    value -> selected[index] = value));
        }

        ArrayList<String> excluded = new ArrayList<>();
        JSONArray saved = options.optJSONArray("repoExcludes");
        for (int i = 0; saved != null && i < saved.length(); i++) {
            String repo = saved.optString(i);
            if (!repo.isBlank()) excluded.add(repo);
        }
        body.addView(activity.browserSettings.section("Excluded repositories"));
        LinearLayout repositories = activity.ui.column();
        body.addView(repositories);
        Runnable renderExclusions = () -> {
            repositories.removeAllViews();
            for (String repo : excluded) {
                repositories.addView(activity.browserSettings.settingRow(R.drawable.zen_picker_logo_github, repo, null, null, null));
            }
            if (!excluded.isEmpty()) {
                repositories.addView(activity.browserSettings.settingRow(R.drawable.ic_close, "Clear exclusions", null, () -> {
                    excluded.clear();
                    repositories.removeAllViews();
                }, null));
            }
        };
        renderExclusions.run();
        EditText repository = activity.browserSettings.settingsField(body, "Exclude repository", "", InputType.TYPE_TEXT_VARIATION_URI);
        repository.setHint("owner/repository");
        body.addView(activity.browserSettings.settingRow(R.drawable.ic_plus, "Add exclusion", null, () -> {
            String repo = repository.getText().toString().trim();
            if (!repo.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) {
                repository.setError("Enter a repository as owner/repository");
                repository.requestFocus();
                return;
            }
            if (!excluded.contains(repo)) excluded.add(repo);
            repository.setText("");
            activity.hideKeyboard();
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
        SpaceTabs owner = activity.sessionController.sessions.get(space.id);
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

    void reconcileLiveFolderTabs(Space space, TabFolders.Folder folder) {
        LiveFolderLoader.State state = liveFolders.state(space, folder);
        if (state.loading || state.error != null || state.successful == 0) return;
        var ids = new java.util.HashSet<String>();
        for (var item : state.visible()) ids.add(LiveFolders.itemId(folder.id(), item.id()));
        String prefix = LiveFolders.itemPrefix(folder.id());
        SpaceTabs owner = activity.sessionController.sessions.get(space.id);
        if (owner != null) for (Tab tab : new ArrayList<>(owner.tabs)) {
            if (!tab.id.startsWith(prefix) || ids.contains(tab.id)) continue;
            owner.tabs.remove(tab);
            activity.sessionController.releaseTab(tab);
            if (owner.selected == tab) owner.selected = null;
        }
        space.pages.removeIf(page -> page.id().startsWith(prefix) && !ids.contains(page.id()));
        if (owner != null && owner.selected == null && activity.currentSpace() == space) activity.sessionController.restoreSpace();
        activity.sessionController.snapshotTabs();
    }

    void reconcileLiveFolderOwnership() {
        for (Space space : activity.store.spaces) {
            var prefixes = new ArrayList<String>();
            for (var folder : space.folders.folders.values())
                if (folder.live() != null) prefixes.add(LiveFolders.itemPrefix(folder.id()));
            Map<String, String> kept = new HashMap<>();
            for (Shortcut page : space.pages) {
                if (LiveFolders.generated(page.id()) && (!space.containerId.equals(page.containerId())
                        || prefixes.stream().noneMatch(page.id()::startsWith)))
                    kept.put(page.id(), UUID.randomUUID().toString());
            }
            SpaceTabs owner = activity.sessionController.sessions.get(space.id);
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
            if (!kept.isEmpty()) activity.store.save();
        }
    }
}
