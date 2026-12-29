package org.serene.android;

import static org.serene.android.WorkspaceStore.*;

import org.serene.android.BrowserActivity.Screen;

import android.net.Uri;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;

final class LibraryScreen {
    private final BrowserActivity activity;

    LibraryScreen(BrowserActivity activity) {
        this.activity = activity;
    }

    Screen libraryBack;

    void openLibrary(Screen destination) {
        libraryBack = activity.screen;
        activity.show(destination);
        activity.sync.loadLibrary(destination == Screen.HISTORY, success -> {
            if (activity.isDestroyed() || activity.isFinishing() || activity.screen != destination) return;
            if (success) activity.show(destination);
            else activity.toast("Could not load synced items");
        });
    }

    void openRecentlyClosed(Space space) {
        if (activity.privateSpace != null || activity.currentSpace() != space || activity.spaceAccess.spaceLocks.requiresUnlock(space)) return;
        if (activity.screen != Screen.HISTORY) libraryBack = activity.screen;
        activity.show(Screen.RECENTLY_CLOSED);
    }

    void renderRecentlyClosed(Space space) {
        LinearLayout body = activity.browserSettings.settingsPage("Recently closed tabs", Screen.HISTORY);
        if (space.recentlyClosed.isEmpty()) {
            body.addView(activity.browserSettings.section("No recently closed tabs"));
            return;
        }
        for (Shortcut page : space.recentlyClosed) {
            String host = Uri.parse(page.url()).getHost();
            body.addView(activity.browserSettings.settingRow(R.drawable.ic_history, page.title(),
                    host == null ? activity.store.containerName(page.containerId())
                            : host + " · " + activity.store.containerName(page.containerId()), () -> {
                if (activity.currentSpace() != space || activity.spaceAccess.spaceLocks.requiresUnlock(space)
                        || !space.recentlyClosed.contains(page)) return;
                Tab tab = activity.sessionController.restoreTab(space, page);
                if (tab == null) return;
                space.recentlyClosed.remove(page);
                activity.tabNavigation.select(tab);
                activity.show(Screen.PAGE);
                activity.sessionController.snapshotTabs();
                activity.scheduleChanges();
            }));
        }
    }

    void renderLibrary(boolean history) {
        LinearLayout body = activity.browserSettings.settingsPage(history ? "History" : "Bookmarks", libraryBack);
        Space active = activity.currentSpace();
        if (history && activity.privateSpace == null && !activity.spaceAccess.spaceLocks.requiresUnlock(active)) {
            body.addView(activity.browserSettings.settingRow(R.drawable.ic_tabs, "Recently closed tabs", null,
                    () -> openRecentlyClosed(active)));
        }
        ArrayList<Shortcut> items = history ? activity.store.history : activity.store.bookmarks;
        var remote = history ? activity.sync.getHistory() : activity.sync.getBookmarks();
        if (history && (!items.isEmpty() || !remote.isEmpty()
                || activity.store.spaces.stream().anyMatch(space -> !space.recentlyClosed.isEmpty()))) {
            body.addView(activity.browserSettings.settingRow(R.drawable.ic_close, "Clear history", null, () ->
                    activity.popup(R.drawable.ic_history, "Clear browsing history?")
                            .setMessage(activity.sync.getHistoryEnabled() ? "Also clear synced history. This may remove visits on other devices." : "Clear local history on this phone.")
                            .cancelButton("Cancel").confirm("Clear", true, () -> {
                                items.clear();
                                activity.store.clearRecentlyClosed();
                                activity.sync.forget(null, this::libraryChanged);
                                activity.saveAndRefresh();
                            }).show()));
        }
        if (items.isEmpty() && remote.isEmpty()) body.addView(activity.browserSettings.section(history ? "No recent pages" : "No saved bookmarks"));
        if (!remote.isEmpty()) {
            var localIds = new java.util.HashSet<String>();
            for (Shortcut item : items) localIds.add(history ? item.url() : item.id());
            var entries = new ArrayList<MozillaSync.LibraryItem>();
            for (var item : remote) {
                if (!localIds.contains(history ? item.getUrl() : item.getMobileId())) entries.add(item);
            }
            if (!entries.isEmpty()) {
                body.addView(activity.browserSettings.section(history ? "Other devices" : "Synced bookmarks"));
                LinearLayout results = activity.ui.column();
                body.addView(results);
                appendSyncedItems(results, history, entries, 0);
                if (!items.isEmpty()) body.addView(activity.browserSettings.section("On this phone"));
            }
        }
        for (Shortcut item : items) {
            LinearLayout row = activity.browserSettings.settingRow(history ? R.drawable.ic_history : R.drawable.ic_bookmark,
                    item.title(), Uri.parse(item.url()).getHost() + "  ·  " + activity.store.containerName(item.containerId()),
                    () -> activity.tabMenu.openShortcut(item));
            activity.ui.bindLongClick(row, () -> {
                if (history) activity.tabMenu.removeShortcut(items, item, activity.sync.getHistoryEnabled()
                        ? "Remove this URL from synced history?" : "Remove from history");
                else activity.essentialTiles.editShortcut(items, item);
            });
            body.addView(row);
        }
    }

    private void appendSyncedItems(LinearLayout body, boolean history,
                                   java.util.List<MozillaSync.LibraryItem> entries, int offset) {
        int end = Math.min(offset + 40, entries.size());
        for (var item : entries.subList(offset, end)) {
            String host = Uri.parse(item.getUrl()).getHost();
            LinearLayout row = activity.browserSettings.settingRow(history ? R.drawable.ic_history : R.drawable.ic_bookmark,
                    item.getTitle(), history ? host : host + "  ·  " + item.getFolder(),
                    () -> activity.tabMenu.openShortcut(new Shortcut(item.getTitle(), item.getUrl(), activity.store.active.containerId)));
            activity.ui.bindLongClick(row, () -> {
                var dialog = activity.popup(history ? R.drawable.ic_history : R.drawable.ic_bookmark, item.getTitle()).cancelButton("Cancel");
                if (history) dialog.setMessage("Remove this URL from synced history?")
                        .confirm("Remove", true, () -> activity.sync.forget(item.getUrl(), this::libraryChanged));
                else dialog.setItems(new String[]{"Rename", "Remove from synced devices"}, (d, which) -> {
                    if (which == 0) activity.spaceEditor.askName("Rename bookmark", item.getTitle(),
                            name -> activity.sync.editBookmark(item.getGuid(), name, this::libraryChanged));
                    else activity.popup(R.drawable.ic_trash, "Remove bookmark from synced devices?")
                            .setMessage(item.getUrl()).cancelButton("Cancel")
                            .confirm("Remove", true, () ->
                                    activity.sync.editBookmark(item.getGuid(), null, this::libraryChanged)).show();
                });
                dialog.show();
            });
            body.addView(row);
        }
        if (end < entries.size()) body.addView(activity.browserSettings.settingRow(R.drawable.ic_next, "Show more", null, () -> {
            body.removeViewAt(body.getChildCount() - 1);
            appendSyncedItems(body, history, entries, end);
        }));
    }

    void libraryChanged(boolean success) {
        if (activity.isDestroyed() || activity.isFinishing()) return;
        if (success) activity.scheduleChanges();
        else activity.toast("Could not update synced library");
        if (activity.screen == Screen.HISTORY || activity.screen == Screen.BOOKMARKS) activity.show(activity.screen);
    }

    void toggleLibrary(boolean history) {
        if (activity.sync.getBusy()) { activity.toast("Wait for sync to finish"); return; }
        boolean enable = !(history ? activity.sync.getHistoryEnabled() : activity.sync.getBookmarksEnabled());
        String type = history ? "history" : "bookmarks";
        String message = history
                ? "Share new visits from regular Spaces while Remember history is on. Show recent visits from other devices. Earlier local history stays on this phone."
                : "Copy this phone’s bookmarks to Mobile Bookmarks and show bookmarks from other devices. Renames and removals sync across devices.";
        activity.popup(R.drawable.ic_sync, enable ? "Sync " + type + " with Mozilla?" : "Pause " + type + " sync?")
                .setMessage(enable ? message : "Hide synced items and stop sharing changes. Synced data stays on this phone until sign-out.")
                .cancelButton("Cancel")
                .confirm(enable ? "Enable and sync" : "Pause", false, () ->
                        activity.sync.setLibrary(history, enable, error -> {
                            if (activity.isDestroyed() || activity.isFinishing()) return;
                            if (error == null && enable) activity.syncScreen.syncNow();
                            else activity.syncScreen.syncFinished(error);
                        })).show();
    }
}
