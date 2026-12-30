package org.serene.android;

import static org.serene.android.WebLinks.*;
import static org.serene.android.WorkspaceStore.*;

import org.serene.android.BrowserActivity.Screen;

import android.content.Context;
import android.graphics.PointF;
import android.view.inputmethod.InputMethodManager;

final class TabNavigation {
    private final BrowserActivity activity;

    TabNavigation(BrowserActivity activity) {
        this.activity = activity;
    }

    void openTab(String url, String containerId) {
        Space space = activity.currentSpace();
        Tab tab = activity.sessionController.createTab(space, url, space == activity.privateSpace ? space.containerId : containerId);
        activity.sessionController.tabs().tabs.add(tab);
        if (activity.spaceAccess.spaceLocks.requiresUnlock(space)) {
            activity.sessionController.tabs().selected = tab;
            return;
        }
        tab.session.open(BrowserActivity.runtime);
        select(tab);
        if (!BrowserActivity.BLANK.equals(url)) tab.session.loadUri(url);
    }

    Space routingTarget(String url, boolean external) {
        if (activity.privateSpace != null) return null;
        String id = activity.store.routing.destination(url, external, target -> spaceById(target) != null);
        return spaceById(id);
    }

    Space spaceById(String id) {
        for (Space space : activity.store.spaces) if (space.id.equals(id)) return space;
        return null;
    }

    String routeContainer(Space target, String inherited) {
        return inherited.equals(activity.currentSpace().containerId) ? target.containerId : inherited;
    }

    void openRoutedTab(Space space, String url, String container) {
        openRoutedTab(space, url, container, null);
    }

    void openRoutedTab(Space space, String url, String container, PointF downloadOrigin) {
        if (activity.spaceAccess.spaceLocks.requiresUnlock(space)) {
            activity.spaceAccess.unlockSpace(space, () -> openRoutedTab(space, url, container, downloadOrigin));
            return;
        }
        boolean switched = space != activity.store.active;
        if (switched) {
            restoreRoutingDestination(space);
            activity.store.active = space;
        }
        openTab(url, container);
        activity.sessionController.current().downloadOrigin = downloadOrigin;
        activity.sessionController.snapshotTabs();
        activity.show(Screen.PAGE);
        if (switched) activity.toast("New tab opened in " + space.name);
    }

    void openWebLink(Tab source, String url) {
        Space target = activity.sessionController.isMiniTab(source) ? null : routingTarget(url, false);
        if (target != null) openRoutedTab(target, url, routeContainer(target, source.containerId));
        else openTab(url, source.containerId);
    }

    SpaceTabs restoreRoutingDestination(Space space) {
        SpaceTabs owner = activity.sessionController.tabsFor(space);
        if (owner.tabs.isEmpty()) for (Shortcut saved : space.pages) activity.sessionController.restoreTab(space, saved);
        return owner;
    }

    private boolean isSavedPage(Space space, Tab tab) {
        return activity.store.savedTab(space, new Shortcut(tab.id, "", tab.url, tab.containerId)) != null;
    }

    boolean handlesPageRouting(Space space, Tab tab) {
        return !activity.sessionController.isMiniTab(tab) && !tab.standalone() && !LiveFolders.generated(tab.id) && !isSavedPage(space, tab);
    }

    boolean autoGlanceEnabled(Space space, Tab tab) {
        return space != activity.privateSpace && !tab.standalone() && activity.prefs.enabled("automaticGlance", false)
                && isSavedPage(space, tab);
    }

    void select(Tab tab) {
        if (activity.spaceAccess.spaceLocks.requiresUnlock(activity.currentSpace())) {
            activity.sessionController.tabs().selected = tab;
            return;
        }
        activity.sessionController.loadTab(tab);
        activity.splitController.attachTab(tab);
    }

    void startNewTab(String containerId) {
        Tab current = activity.sessionController.current();
        if (BrowserActivity.BLANK.equals(current.url) && !current.containerId.equals(containerId)) {
            activity.browser.releaseSession();
            if (current.session.isOpen()) current.session.close();
            activity.sessionController.tabs().tabs.remove(current);
        }
        if (!BrowserActivity.BLANK.equals(current.url) || !current.containerId.equals(containerId)) {
            openTab(BrowserActivity.BLANK, containerId);
        }
        activity.show(Screen.SPACE);
        activity.address.requestFocus();
        ((InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE))
                .showSoftInput(activity.address, InputMethodManager.SHOW_IMPLICIT);
    }

    void closeTab(Tab tab) {
        if (activity.fullscreenSession == tab.session) activity.pageControls.leaveFullscreen();
        if (activity.firstPane.getSession() == tab.session) activity.firstPane.releaseSession();
        if (activity.secondPane.getSession() == tab.session) activity.secondPane.releaseSession();
        SpaceTabs owner = activity.sessionController.tabs();
        owner.tabs.remove(tab);
        TabSplit split = activity.sessionController.splitFor(tab);
        activity.currentSpace().splits.remove(split);
        if (activity.privateSpace == null && LiveFolders.generated(tab.id)) {
            for (var folder : activity.currentSpace().folders.folders.values()) {
                if (folder.live() == null) continue;
                for (var item : activity.workspaceFolders.liveFolders.state(activity.currentSpace(), folder).items) {
                    if (tab.id.equals(LiveFolders.itemId(folder.id(), item.id()))) {
                        activity.workspaceFolders.liveFolders.dismiss(activity.currentSpace(), folder, item.id());
                        break;
                    }
                }
            }
        }
        if (activity.privateSpace == null && isWebUrl(tab.url) && !LiveFolders.generated(tab.id)) {
            Space space = activity.currentSpace();
            space.recentlyClosed.removeIf(page -> page.id().equals(tab.id));
            space.recentlyClosed.add(0, new Shortcut(tab.id, activity.tabTitle(tab), tab.url, tab.containerId));
            if (tab.sessionState != null) space.tabStates.put(tab.id, tab.sessionState.toString());
            if (space.recentlyClosed.size() > 20) space.recentlyClosed.remove(20);
        }
        if (tab.session.isOpen()) tab.session.close();
        if (owner.tabs.isEmpty() && activity.privateSpace != null) { activity.leavePrivate(); return; }
        if (owner.tabs.isEmpty()) openTab(BrowserActivity.BLANK, activity.store.active.containerId);
        else if (owner.selected == tab) {
            Tab other = split == null ? null : activity.sessionController.findTab(split.first().equals(tab.id) ? split.second() : split.first());
            select(other == null ? owner.tabs.get(owner.tabs.size() - 1) : other);
        }
        activity.sessionController.snapshotTabs();
        activity.scheduleChanges();
        activity.pageControls.updateToolbar();
        activity.show(activity.screen);
    }

    void closeWebsiteTab(Space space, SpaceTabs owner, Tab tab) {
        boolean activeSpace = activity.currentSpace() == space && activity.sessionController.tabs() == owner;
        boolean selected = owner.selected == tab;
        activity.sessionController.releaseTab(tab);
        owner.tabs.remove(tab);
        space.splits.removeIf(split -> split.contains(tab.id));
        boolean returned = selected && activeSpace && activity.screen == Screen.PAGE && returnToTabOpener(tab);
        Tab fallback = owner.tabs.isEmpty() ? null : owner.tabs.get(owner.tabs.size() - 1);
        if (returned && activity.currentSpace() != space) owner.selected = fallback;
        if (selected && !returned) {
            if (fallback != null) {
                if (activeSpace) select(fallback);
                else owner.selected = fallback;
            } else if (activeSpace) {
                if (space == activity.privateSpace) {
                    activity.leavePrivate();
                    return;
                }
                openTab(BrowserActivity.BLANK, space.containerId);
            } else {
                owner.selected = null;
            }
        }
        if (activeSpace && activity.currentSpace() == space) activity.show(activity.screen);
        activity.sessionController.snapshotTabs();
        activity.scheduleChanges();
    }

    private boolean returnToTabOpener(Tab tab) {
        TabOpener opener = tab.opener;
        if (opener == null) return false;
        Space currentSpace = activity.currentSpace();
        Space space = currentSpace.id.equals(opener.spaceId()) ? currentSpace
                : activity.privateSpace == null ? spaceById(opener.spaceId()) : null;
        if (space == null || activity.spaceAccess.spaceLocks.requiresUnlock(space)) return false;
        SpaceTabs owner = space == currentSpace ? activity.sessionController.tabs() : activity.sessionController.sessions.get(space.id);
        if (owner == null) return false;
        Tab parent = owner.tabs.stream().filter(item -> item.id.equals(opener.tabId())).findFirst().orElse(null);
        if (parent == null || parent == tab) return false;
        if (space != currentSpace) activity.store.active = space;
        select(parent);
        if (space != currentSpace) activity.show(Screen.PAGE);
        activity.sessionController.snapshotTabs();
        return true;
    }

    void navigateBack() {
        if (activity.pinPreviews.pinPreview != null) {
            activity.pinPreviews.dismissPinPreview();
            return;
        }
        if (activity.pageActions.pageContextMenu != null) {
            activity.pageActions.dismissPageContextMenu();
            return;
        }
        if (activity.fullscreenSession != null) {
            activity.pageControls.leaveFullscreen();
            return;
        }
        if (activity.sidebarController.sidebarPresentation == WorkspaceSidebar.Presentation.FLOATING) {
            activity.sidebarController.dismissFloatingSidebar();
            activity.sidebarController.updateWorkspaceSidebar();
            return;
        }
        if (activity.pageActions.findBar != null) { activity.pageActions.closeFinder(); return; }
        if (activity.address.hasFocus()) { activity.hideKeyboard(); return; }
        if (activity.screen == activity.browserSettings.settingsSearchDestination) {
            activity.show(Screen.SETTINGS);
            return;
        }
        switch (activity.screen) {
            case GESTURE_TUTORIALS -> activity.show(Screen.GESTURES);
            case GESTURES, SYNC, SPACES, CONTAINERS, APPEARANCE, BROWSING, PRIVACY, SITES, INTEGRATIONS,
                    LAYOUT_BACKUP -> activity.show(Screen.SETTINGS);
            case ROUTING, SPACE_SETTINGS -> activity.show(Screen.SPACES);
            case APP_LINK_CHOICES -> activity.show(Screen.SPACE_SETTINGS);
            case ROUTING_RULE -> activity.show(Screen.ROUTING);
            case CONTAINER_SETTINGS -> activity.show(Screen.CONTAINERS);
            case PAYMENT_CARDS -> activity.show(Screen.PRIVACY);
            case SEARCH_SHORTCUTS, HARDWARE_SHORTCUTS -> activity.show(Screen.BROWSING);
            case SEARCH_SHORTCUT -> activity.show(Screen.SEARCH_SHORTCUTS);
            case SETTINGS -> activity.browserSettings.settingsBack(activity.browserSettings.returnFromSettings);
            case RECENTLY_CLOSED -> activity.show(Screen.HISTORY);
            case HISTORY, BOOKMARKS, PASSWORDS -> activity.show(activity.libraryScreen.libraryBack);
            case DOWNLOADS -> activity.show(activity.downloadControls.downloadsBack());
            case LIVE_FOLDER_SETTINGS -> activity.show(activity.workspaceFolders.liveFolderPage.back());
            case SPACE -> {
                if (activity.privateSpace != null) {
                    activity.ui.haptics.play(activity.root);
                    activity.leavePrivate();
                } else leaveBrowserTask();
            }
            case PAGE -> {
                Tab tab = activity.sessionController.current();
                if (activity.pageControls.compactPage()) leaveBrowserTask();
                else if (tab.canGoBack) tab.session.goBack();
                else if (tab.id.equals(activity.externalTabId)) leaveBrowserTask();
                else if (tab.opener != null) closeWebsiteTab(activity.currentSpace(), activity.sessionController.tabs(), tab);
                else activity.show(Screen.SPACE);
            }
        }
    }

    void leaveBrowserTask() {
        if (activity.miniBrowser != null) activity.pageControls.dismissMiniBrowser();
        activity.externalTabId = null;
        if (!activity.moveTaskToBack(false)) activity.finish();
    }
}
