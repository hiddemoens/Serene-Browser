package org.serene.android;

import static org.serene.android.WebLinks.*;
import static org.serene.android.WorkspaceStore.*;

import org.serene.android.BrowserActivity.Screen;

import android.net.Uri;
import android.view.View;
import android.widget.LinearLayout;

import androidx.core.view.ViewCompat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

final class TabMenu {
    private final BrowserActivity activity;

    TabMenu(BrowserActivity activity) {
        this.activity = activity;
    }

    void showTabSheet(Tab tab, boolean page) {
        showTabSheet(tab, page, false);
    }

    void showTabSheet(Tab tab, boolean page, boolean fromDrag) {
        boolean web = isWebUrl(tab.url);
        boolean regular = activity.privateSpace == null;
        View icon = regular ? activity.siteIcon(tab.url, tab.title, 23, null) : activity.ui.icon(R.drawable.ic_private, activity.accent(), null, null);
        String host = Uri.parse(tab.url).getHost();
        SereneSheet menu = activity.newSheet(icon, host == null ? "New tab" : host, !regular);
        TabSplit split = regular ? activity.sessionController.splitFor(tab) : null;
        Runnable tabActions = null;
        if (regular) {
            if (!fromDrag) {
                boolean saved = activity.store.bookmarks.stream().anyMatch(item -> item.matches(tab.url, tab.containerId));
                menu.tile(saved ? R.drawable.ic_bookmark_filled : R.drawable.ic_bookmark, saved ? "Remove bookmark" : "Bookmark",
                        saved ? "Remove bookmark" : "Bookmark page", web, () -> {
                    if (saved) {
                        var item = activity.store.bookmarks.stream().filter(b -> b.matches(tab.url, tab.containerId)).findFirst();
                        if (!item.isPresent()) return;
                        if (activity.sync.getBookmarksEnabled()) {
                            removeShortcut(activity.store.bookmarks, item.get(), "Remove bookmark from synced devices?");
                            return;
                        }
                        activity.store.bookmarks.remove(item.get());
                    } else activity.store.bookmarks.add(0, new Shortcut(activity.tabTitle(tab), tab.url, tab.containerId));
                    activity.scheduleChanges();
                    activity.store.save();
                    activity.toast(saved ? "Bookmark removed" : "Bookmark saved");
                });
                var pins = activity.store.active.pins;
                Shortcut pin = shortcutForTab(pins, tab);
                if (pin == null) {
                    menu.tile(R.drawable.ic_pin, "Pin tab", "Pin tab", web, () -> saveShortcut(tab, false));
                } else {
                    menu.tile(R.drawable.ic_pin_filled, "Unpin tab", "Unpin tab", true,
                            () -> removeShortcut(pins, pin, shortcutRemovalTitle(pin, "Unpin tab")));
                }
            }
            Space space = activity.store.active;
            var essentials = activity.store.essentialsFor(tab.containerId);
            Shortcut savedEssential = page && web ? shortcutForTab(essentials, tab) : null;
            var savedSplit = split == null ? null : activity.splitController.savedSplitEssential(space, split);
            if (savedEssential != null || savedSplit != null) {
                menu.submenuTile(R.drawable.ic_layout_filled, "Essentials", "Essential actions",
                        () -> addEssentialActions(menu, tab, space, essentials, savedEssential, split, savedSplit));
            } else if (split != null) {
                menu.tile(R.drawable.ic_layout, "Essentials", "Save split to Essentials", true,
                        () -> activity.splitController.saveSplitEssential(split));
            } else if (page && web) {
                menu.tile(R.drawable.ic_layout, "Essentials", "Add to Essentials", true,
                        () -> saveShortcut(tab, true));
            }
            tabActions = () -> addTabActions(menu, tab, space, split, savedEssential, page);
            if (!page) tabActions.run();
        }
        if (page) {
            menu.section("Page tools");
            if (web) {
                ExternalAppLink appLink = ExternalAppLink.parse(tab.url);
                if (appLink != null && appLink.webApp(activity) != null) {
                    menu.row(R.drawable.ic_open_in_new, "Open in app", true, () -> activity.appLinks.openAppFromMenu(tab, appLink));
                }
                menu.row(R.drawable.ic_type, "Reader View", true, () -> activity.pageActions.openReader(tab));
                var state = tab.translation;
                if (state != null && Boolean.TRUE.equals(state.hasVisibleChange)) {
                    menu.row(R.drawable.ic_globe, "Restore original", true, () -> {
                        String url = tab.url;
                        int generation = tab.documentGeneration;
                        tab.session.getSessionTranslation().restoreOriginalPage()
                                .accept(ignored -> {}, failure -> activity.pageActions.translationFailure(tab, url, generation, failure));
                    });
                } else menu.rowKeepingOpen(R.drawable.ic_globe, "Translate page", true, () -> activity.pageActions.translatePage(menu, tab));
            }
            menu.row(R.drawable.ic_search, "Find in page", true, () -> activity.pageActions.openFinder(tab.session));
            if (regular || web) menu.section("Manage");
            if (web) menu.submenuWithSummary(R.drawable.ic_shield, "Site controls",
                    "Ad blocking, permissions, desktop site",
                    () -> addSiteControls(menu, tab, regular));
            if (regular) menu.submenuWithSummary(R.drawable.ic_tabs, "Tab actions",
                    "Move, split, unload", tabActions);
            WebsiteApp installable = tab.installableApp;
            if (regular && installable != null && installable.contains(tab.url)) {
                menu.row(R.drawable.ic_plus, "Install web app", true, () -> {
                    if (!installable.pin(activity)) activity.toast("Home screen installation is unavailable");
                });
            }
            menu.navigation(R.drawable.ic_back, "Back", tab.canGoBack, tab.session::goBack);
            menu.navigation(R.drawable.ic_forward, "Forward", tab.canGoForward, tab.session::goForward);
            menu.navigation(R.drawable.ic_refresh, "Reload", web, tab.session::reload);
            if (regular) menu.navigation(R.drawable.ic_share, "Share", web,
                    () -> activity.pageActions.shareLink(tab.url, "Share page"));
        }
        menu.show();
    }

    private void addTabActions(SereneSheet menu, Tab tab, Space space, TabSplit split, Shortcut savedEssential, boolean page) {
        boolean web = isWebUrl(tab.url);
        if (savedEssential == null) {
            Shortcut savedTab = activity.store.savedTab(space,
                    new Shortcut(tab.id, activity.tabTitle(tab), tab.url, tab.containerId));
            if (savedTab != null) {
                menu.row(R.drawable.ic_refresh, "Reset to saved URL", true,
                        () -> resetToSavedUrl(space, tab, savedTab));
            }
        }
        if (split == null && activity.splitController.canSplit(tab) && activity.sessionController.tabs().tabs.stream().anyMatch(other -> other != tab && activity.splitController.canSplit(other))) {
            menu.submenuRow(R.drawable.ic_split_side_by_side, "Split with tab", true,
                    () -> activity.splitController.addSplitCandidates(menu, tab));
        } else if (split != null) {
            menu.row(SplitController.splitIcon(split.stacked()),
                    split.stacked() ? "Show side by side" : "Show top and bottom", true, 90f, () -> {
                        TabSplit activeSplit = activity.sessionController.splitFor(tab);
                        if (activeSplit == null || !activeSplit.id().equals(split.id())) return;
                        activity.splitController.replaceSplit(activeSplit, activeSplit.orient(activeSplit.stacked() ? "vsep" : "hsep"));
                        activity.tabNavigation.select(tab);
                        activity.saveAndRefresh();
                    });
            menu.row(R.drawable.ic_close, "Separate tabs", true, () -> {
                activity.currentSpace().splits.remove(split);
                activity.tabNavigation.select(tab);
                activity.saveAndRefresh();
            });
        }
        if (!tab.hasTile(activity.store.essentialsFor(tab.containerId))) {
            menu.submenuRow(R.drawable.ic_space, "Move to Space", web && activity.store.spaces.size() > 1,
                    () -> addMoveDestinations(menu, tab));
        }
        if (page) {
            menu.submenuRow(R.drawable.ic_container, "Open page in Container", web,
                    () -> addContainerDestinations(menu, tab.url));
        }
        menu.row(R.drawable.ic_close, "Unload tab", web && tab.session.isOpen(),
                () -> confirmUnload(activity.store.active, tab));
    }

    private void addSiteControls(SereneSheet menu, Tab tab, boolean regular) {
        addAdBlockingActions(menu, tab, regular);
        menu.rowKeepingOpen(R.drawable.ic_lock, "Site permissions", true,
                () -> activity.pageActions.showSitePermissions(menu, tab));
        LinearLayout desktop = menu.row(R.drawable.ic_laptop, "Desktop site", true, () -> {
            tab.desktop = !tab.desktop;
            tab.desktopOverride = tab.desktop;
            if (regular) activity.store.rememberDesktop(activity.currentSpace(), tab.id, tab.containerId, tab.desktop);
            activity.prefs.applySession(tab.session, tab.desktop);
            tab.session.reload();
        });
        desktop.addView(activity.browserSettings.switchIndicator(tab.desktop));
        desktop.setContentDescription("Desktop site, " + (tab.desktop ? "on" : "off"));
    }

    private void addAdBlockingActions(SereneSheet menu, Tab tab, boolean regular) {
        String host = AdBlocking.host(tab.url);
        if (host == null) return;
        AdBlocking blocking = activity.adBlocking();
        boolean enabled = blocking.enabled();
        LinearLayout global = menu.row(R.drawable.ic_shield, "Block ads globally", true,
                () -> blocking.setEnabled(!enabled, tab::reloadIfOpen));
        global.addView(activity.browserSettings.switchIndicator(enabled));
        ViewCompat.setStateDescription(global, enabled ? "On" : "Off");

        boolean paused = blocking.pausedHosts().contains(host);
        LinearLayout site = menu.row(R.drawable.ic_shield, "Pause on this site", enabled, () -> {
            Runnable change = () -> blocking.setPaused(host, !paused, () -> {
                if (host.equals(AdBlocking.host(tab.url))) tab.reloadIfOpen();
            });
            if (regular) change.run();
            else activity.popup(R.drawable.ic_shield, paused ? "Resume ad blocking?" : "Pause ad blocking?")
                    .setMessage("Save this change for " + host + " across all Spaces on this device?")
                    .cancelButton("Cancel").confirm(paused ? "Resume" : "Save and pause", false, change).show();
        });
        site.addView(activity.browserSettings.switchIndicator(paused));
        ViewCompat.setStateDescription(site, paused ? "On" : "Off");
    }

    private void addEssentialActions(SereneSheet menu, Tab tab, Space space, ArrayList<Shortcut> essentials,
                                     Shortcut savedEssential, TabSplit split, WorkspaceStore.SplitEssential savedSplit) {
        int icon = R.drawable.ic_layout_filled;
        if (savedEssential != null) {
            menu.row(icon, "Edit Essential URL", true,
                    () -> activity.essentialTiles.editEssentialUrl(essentials, savedEssential, savedEssential.url()));
            menu.row(icon, "Save current URL to Essential", isWebUrl(tab.url),
                    () -> activity.essentialTiles.updateEssentialUrl(essentials, savedEssential, tab.url));
            menu.row(icon, "Reset to saved Essential URL", true,
                    () -> resetToSavedUrl(space, tab, savedEssential));
            String remove = savedSplit == null ? "Remove Essential" : "Remove pane from Essentials";
            menu.row(icon, remove, true,
                    () -> removeShortcut(essentials, savedEssential, shortcutRemovalTitle(savedEssential, remove)));
        }
        if (savedSplit != null) {
            String remove = savedEssential == null ? "Remove Essential" : "Remove split from Essentials";
            menu.row(icon, remove, true, () -> activity.popup(icon, "Remove split from Essentials?")
                    .cancelButton("Cancel").confirm("Remove", true, () -> {
                        space.splitEssentials.remove(savedSplit);
                        activity.saveAndRefresh();
                    }).show());
        } else if (split != null) {
            menu.row(R.drawable.ic_layout, "Save split to Essentials", true,
                    () -> activity.splitController.saveSplitEssential(split));
        }
    }

    private void resetToSavedUrl(Space space, Tab tab, Shortcut saved) {
        tab.url = saved.url();
        tab.title = saved.title();
        tab.sessionState = null;
        space.tabStates.remove(tab.id);
        boolean loaded = tab.session.isOpen();
        activity.tabNavigation.select(tab);
        if (loaded) tab.session.loadUri(saved.url());
        activity.sessionController.snapshotTabs();
        activity.show(Screen.PAGE);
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
        String uid = activity.sync.getDesktopUid();
        return action + (uid != null && DesktopSpaces.linked(activity.store, item.id(), uid) ? " on synced devices?" : "?");
    }

    void saveShortcut(Tab tab, boolean essential) {
        if (!isWebUrl(tab.url)) return;
        ArrayList<Shortcut> list = essential ? activity.store.essentialsFor(tab.containerId) : activity.store.active.pins;
        Shortcut item = list.stream().filter(shortcut -> shortcut.matches(tab.url, tab.containerId))
                .findFirst().orElse(null);
        boolean added = item == null;
        if (added) {
            item = new Shortcut(activity.tabTitle(tab), tab.url, tab.containerId).withDesktop(tab.desktopOverride);
            list.add(item);
            activity.store.save();
            activity.scheduleChanges();
        }
        if (activity.sessionController.tabs().essentialTab(item) == null && !tab.hasTile(list)) {
            activity.sessionController.assignTabId(tab, item.id());
            activity.sessionController.snapshotTabs();
        }
        BrowserActivity.PageReturn transition = essential && added && item.containerId().equals(activity.store.active.containerId)
                ? activity.essentialTiles.capturePageReturn(item, null) : null;
        activity.show(Screen.SPACE, transition);
    }

    void removeShortcut(ArrayList<Shortcut> list, Shortcut item, String title) {
        activity.popup(R.drawable.ic_trash, title).setMessage(item.title())
                .cancelButton("Cancel")
                .confirm("Remove", true, () -> {
                    if (!list.remove(item)) return;
                    for (Space space : activity.store.spaces) {
                        if (list == space.pins) space.folders.remove(item.id());
                    }
                    for (Space space : activity.store.spaces) {
                        SpaceTabs owner = activity.sessionController.sessions.get(space.id);
                        Tab tab = owner == null ? null : owner.essentialTab(item);
                        if (tab != null) activity.sessionController.assignTabId(space, tab, UUID.randomUUID().toString());
                    }
                    if (list == activity.store.bookmarks) activity.sync.editMobile(item, null, false, activity.libraryScreen::libraryChanged);
                    if (list == activity.store.history) activity.sync.forget(item.url(), activity.libraryScreen::libraryChanged);
                    activity.sessionController.snapshotTabs();
                    activity.saveAndRefresh();
                }).show();
    }

    void openShortcut(Shortcut item) {
        openShortcut(item, false);
    }

    void openShortcut(Shortcut item, boolean essential) {
        if (activity.spaceAccess.spaceLocks.requiresUnlock(activity.currentSpace())) {
            Space space = activity.currentSpace();
            activity.spaceAccess.unlockSpace(space, () -> {
                if (activity.currentSpace() == space) openShortcut(item, essential);
            });
            return;
        }
        SpaceTabs owner = activity.sessionController.tabs();
        Tab tab = owner.essentialTab(item);
        if (tab == null) {
            tab = owner.matchingPage(item, essential ? activity.store.essentialsFor(item.containerId()) : List.of());
        }
        if (tab == null && BrowserActivity.BLANK.equals(activity.sessionController.current().url) && activity.sessionController.current().containerId.equals(item.containerId())) {
            tab = activity.sessionController.current();
            tab.url = item.url();
            activity.sessionController.applySavedDesktop(tab, item);
            if (tab.session.isOpen()) tab.session.loadUri(item.url());
        }
        if (tab == null) {
            tab = activity.sessionController.createTab(activity.currentSpace(), item.url(), item.containerId());
            owner.tabs.add(tab);
        }
        if (activity.sessionController.applySavedDesktop(tab, item) && tab.session.isOpen()) tab.session.reload();
        activity.sessionController.assignTabId(tab, item.id());
        activity.tabNavigation.select(tab);
        activity.sessionController.snapshotTabs();
        activity.show(Screen.PAGE);
    }

    private void addContainerDestinations(SereneSheet menu, String url) {
        Consumer<String> open = id -> {
            activity.tabNavigation.openTab(url, id);
            activity.show(Screen.PAGE);
        };
        for (Container container : activity.store.containers) {
            menu.row(container.drawable(), container.name(), true, () -> open.accept(container.id()));
        }
        menu.row(R.drawable.ic_plus, "New Container", true, () -> activity.spaceEditor.createContainer(open));
    }

    private void addMoveDestinations(SereneSheet menu, Tab tab) {
        Space source = activity.store.active;
        for (Space target : activity.store.spaces) {
            if (target != source) {
                menu.row(R.drawable.ic_space, target.name, true, () -> moveTabToSpace(tab, source, target));
            }
        }
    }

    private void moveTabToSpace(Tab tab, Space source, Space target) {
        if (activity.currentSpace() != source || !activity.sessionController.tabs().tabs.contains(tab) || !activity.store.spaces.contains(target)) {
            activity.toast("The tab or destination is no longer available");
            return;
        }
        activity.sessionController.snapshotTabs();
        Shortcut page = source.pages.stream().filter(item -> item.id().equals(tab.id)).findFirst().orElse(null);
        if (page == null) { activity.toast("This tab cannot be moved"); return; }
        activity.store.moveTab(source, target, page);
        SpaceTabs owner = activity.sessionController.tabsFor(source);
        owner.tabs.remove(tab);
        activity.sessionController.releaseTab(tab);
        if (owner.selected == tab) owner.selected = null;
        if (activity.sessionController.sessions.containsKey(target.id)) {
            Tab moved = activity.sessionController.restoreTab(target, page);
            activity.sessionController.tabsFor(target).selected = moved;
        }
        activity.sessionController.restoreSpace();
        activity.sessionController.snapshotTabs();
        activity.scheduleChanges();
        activity.show(Screen.SPACE);
        activity.toast("Moved to " + target.name);
    }

    void confirmUnload(Space space, Tab tab) {
        activity.popup(R.drawable.ic_close, tab == null ? "Unload Space?" : "Unload tab?")
                .setMessage("Release loaded pages from memory. Tabs and navigation history stay available. "
                        + "Media will stop and unsaved page edits may be lost.")
                .cancelButton("Cancel").confirm("Unload", false, () -> {
                    SpaceTabs owner = activity.sessionController.sessions.get(space.id);
                    if (owner == null) { activity.toast("Space is already unloaded"); return; }
                    if (!activity.store.spaces.contains(space) || (tab != null && !owner.tabs.contains(tab))) {
                        activity.toast("The tab or Space is no longer available");
                        return;
                    }
                    activity.sessionController.snapshotTabs();
                    ArrayList<Tab> previous = new ArrayList<>(owner.tabs);
                    for (Tab loaded : previous) {
                        if (tab != null && loaded != tab) continue;
                        int index = owner.tabs.indexOf(loaded);
                        Shortcut page = space.pages.stream().filter(item -> item.id().equals(loaded.id))
                                .findFirst().orElse(null);
                        owner.tabs.remove(loaded);
                        activity.sessionController.releaseTab(loaded);
                        Tab unloaded = page == null ? activity.sessionController.createTab(space, BrowserActivity.BLANK, loaded.containerId) : activity.sessionController.restoreTab(space, page);
                        if (page == null) owner.tabs.add(unloaded);
                        owner.tabs.remove(unloaded);
                        owner.tabs.add(index, unloaded);
                        if (owner.selected == loaded) owner.selected = unloaded;
                        if (page != null) space.unloadedTabs.add(unloaded.id);
                    }
                    activity.sessionController.snapshotTabs();
                    activity.show(tab != null && activity.currentSpace() == space ? Screen.SPACE : activity.screen);
                }).show();
    }
}
