package org.serene.android;

import static org.serene.android.WebLinks.*;
import static org.serene.android.WorkspaceStore.*;

import org.serene.android.BrowserActivity.Screen;

import android.net.Uri;
import android.widget.ScrollView;

import org.mozilla.geckoview.GeckoSession;

import java.util.List;
import java.util.UUID;

final class SplitController {
    private final BrowserActivity activity;

    SplitController(BrowserActivity activity) {
        this.activity = activity;
    }

    void releasePanes() {
        activity.firstPane.releaseSession();
        activity.secondPane.releaseSession();
    }

    void updatePanes(boolean showSplit) {
        if (activity.spaceAccess.spaceLocks.requiresUnlock(activity.currentSpace())) {
            releasePanes();
            activity.browser = activity.firstPane;
            activity.panes.configure(null, activity.accent());
            return;
        }
        Tab active = activity.sessionController.current();
        TabSplit split = showSplit && activity.fullscreenSession == null && !activity.pageControls.compactPage() ? activity.sessionController.splitFor(active) : null;
        Tab first = split == null ? active : activity.sessionController.findTab(split.first());
        Tab second = split == null ? null : activity.sessionController.findTab(split.second());
        if (first == null || second == null || !first.session.isOpen() && first == active
                || !second.session.isOpen() && second == active) {
            first = active;
            second = null;
            split = null;
        }
        GeckoSession firstSession = first != null && first.session.isOpen() ? first.session : null;
        if (split != null) {
            activity.sessionController.loadTab(first);
            activity.sessionController.loadTab(second);
            firstSession = first.session;
        }
        GeckoSession secondSession = second == null ? null : second.session;
        if (activity.firstPane.getSession() != firstSession) activity.firstPane.releaseSession();
        if (activity.secondPane.getSession() != secondSession) activity.secondPane.releaseSession();
        if (firstSession != null && activity.firstPane.getSession() == null) activity.firstPane.setSession(firstSession);
        if (secondSession != null && activity.secondPane.getSession() == null) activity.secondPane.setSession(secondSession);
        PageView activeView = active == second && second != null ? activity.secondPane : activity.firstPane;
        if (activity.browser != activeView) activity.browser.removeCallbacks(activity.sampleSiteColor);
        activity.browser = activeView;
        activity.panes.configure(split, activity.accent());
    }

    void attachTab(Tab tab) {
        Tab previous = activity.sessionController.current();
        boolean wasStandalone = previous != null && previous.standalone();
        activity.pageActions.dismissLinkPreview();
        activity.dismissSheet();
        activity.browser.resetPull();
        if (previous != tab) {
            activity.pageActions.closeFinder();
            activity.pageControls.leaveFullscreen();
        }
        activity.sessionController.tabs().selected = tab;
        updatePanes(activity.screen == Screen.PAGE || activity.screen == Screen.SPACE);
        if (previous != tab && activity.screen == Screen.PAGE) {
            if (!activity.address.hasFocus()) activity.browser.requestFocus();
            ScrollView rendered = activity.sidebarController.sidebarScroll;
            activity.root.post(() -> {
                if (activity.screen == Screen.PAGE && activity.sessionController.current() == tab && activity.sidebarController.sidebarScroll == rendered) activity.sidebarController.updateWorkspaceSidebar();
            });
        }
        activity.pageControls.updateSearchLoadOutline();
        if (activity.screen == Screen.PAGE && wasStandalone != tab.standalone()) activity.pageControls.positionBar(Screen.PAGE);
        activity.pageControls.updateToolbar();
        activity.pageControls.toolbarScroll.startTouch(tab.scrollY);
        activity.pageControls.setBarHidden(false, false);
        activity.pageControls.updatePageBackground();
        activity.pageControls.scheduleSiteColor();
    }

    boolean canSplit(Tab tab) {
        return splitEligible(tab) && activity.sessionController.splitFor(tab) == null;
    }

    boolean splitEligible(Tab tab) {
        return isWebUrl(tab.url) && !tab.standalone() && !LiveFolders.generated(tab.id);
    }

    void chooseSplit(Tab first) {
        int icon = R.drawable.ic_split_side_by_side;
        SereneSheet menu = activity.newSheet(activity.ui.icon(icon, activity.accent(), null, null), "Split with tab", false);
        addSplitCandidates(menu, first);
        menu.show();
    }

    void addSplitCandidates(SereneSheet menu, Tab first) {
        Space space = activity.currentSpace();
        for (Tab second : activity.sessionController.tabs().tabs) {
            if (second == first || !canSplit(second)) continue;
            menu.rowKeepingOpen(R.drawable.ic_split_side_by_side,
                    activity.tabTitle(second) + "\n" + Uri.parse(second.url).getHost(), true,
                    () -> menu.openSubmenu("Split layout", () -> {
                        menu.row(R.drawable.ic_split_side_by_side, "Side by side", true,
                                () -> createChosenSplit(space, first, second, "vsep"));
                        menu.row(R.drawable.ic_split_stacked, "Top and bottom", true,
                                () -> createChosenSplit(space, first, second, "hsep"));
                    }));
        }
    }

    private void createChosenSplit(Space space, Tab first, Tab second, String grid) {
        if (activity.currentSpace() == space && activity.sessionController.tabs().tabs.contains(first) && activity.sessionController.tabs().tabs.contains(second)
                && canSplit(first) && canSplit(second)) {
            createSplit(first, second, grid);
        }
    }

    static int splitIcon(boolean stacked) {
        return stacked ? R.drawable.ic_split_stacked : R.drawable.ic_split_side_by_side;
    }

    void createSplit(Tab first, Tab second, String grid) {
        createSplit(first, second, grid, second);
    }

    void createSplit(Tab first, Tab second, String grid, Tab active) {
        TabSplit.pair(activity.currentSpace().splits, first.id, second.id, grid);
        activity.hideKeyboard();
        activity.tabNavigation.select(active);
        activity.sessionController.snapshotTabs();
        activity.scheduleChanges();
        activity.show(Screen.PAGE);
    }

    WorkspaceStore.SplitEssential savedSplitEssential(Space space, TabSplit split) {
        Tab first = activity.sessionController.findTab(split.first()), second = activity.sessionController.findTab(split.second());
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

    void saveSplitEssential(TabSplit split) {
        Tab first = activity.sessionController.findTab(split.first()), second = activity.sessionController.findTab(split.second());
        if (first == null || second == null) return;
        var saved = new WorkspaceStore.SplitEssential(split,
                new Shortcut(first.id, activity.tabTitle(first), first.url, first.containerId),
                new Shortcut(second.id, activity.tabTitle(second), second.url, second.containerId));
        activity.currentSpace().splitEssentials.removeIf(item -> item.split().id().equals(split.id()));
        activity.currentSpace().splitEssentials.add(saved);
        activity.store.save();
        activity.toast("Split saved to Essentials");
    }

    void openSplitEssential(WorkspaceStore.SplitEssential saved) {
        activity.tabNavigation.select(restoreSplitEssential(saved));
        activity.sessionController.snapshotTabs();
        activity.scheduleChanges();
        activity.show(Screen.PAGE);
    }

    Tab restoreSplitEssential(WorkspaceStore.SplitEssential saved) {
        Space space = activity.currentSpace();
        TabSplit existing = space.splits.stream().filter(split -> split.id().equals(saved.split().id()))
                .findFirst().orElse(null);
        if (existing != null && activity.sessionController.findTab(existing.first()) != null && activity.sessionController.findTab(existing.second()) != null) {
            return activity.sessionController.findTab(existing.first());
        } else {
            Tab first = openSplitMember(space, saved.first()), second = openSplitMember(space, saved.second());
            String id = saved.split().id();
            // Reopening a saved pair after separating a published split creates a new group.
            if (id.startsWith("desktop:") || activity.store.desktopOwner(id) != null) id = UUID.randomUUID().toString();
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
        Tab existing = activity.sessionController.findTab(page.id());
        if (existing != null && activity.sessionController.splitFor(existing) == null) return existing;
        if (existing == null && activity.store.spaces.stream().noneMatch(other -> other != space
                && other.pages.stream().anyMatch(item -> item.id().equals(page.id())))) return activity.sessionController.restoreTab(space, page);
        Tab tab = activity.sessionController.createTab(space, page.url(), page.containerId());
        tab.title = page.title();
        activity.sessionController.tabs().tabs.add(tab);
        return tab;
    }

    void replaceSplit(TabSplit split, TabSplit replacement) {
        List<TabSplit> splits = activity.currentSpace().splits;
        splits.set(splits.indexOf(split), replacement);
        activity.panes.configure(replacement, activity.accent());
    }
}
