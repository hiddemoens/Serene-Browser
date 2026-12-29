package org.serene.android;

import org.serene.android.WorkspaceStore.Shortcut;
import java.util.ArrayList;
import java.util.List;

final class SpaceTabs {
    final ArrayList<Tab> tabs = new ArrayList<>();
    Tab selected;

    Tab essentialTab(Shortcut tile) {
        for (Tab tab : tabs) {
            if (tile.id().equals(tab.id) && tile.containerId().equals(tab.containerId)) return tab;
        }
        return null;
    }

    Tab matchingPage(Shortcut page, List<Shortcut> claimedTiles) {
        Tab attached = essentialTab(page);
        if (attached != null && !attached.hasTile(claimedTiles)) return attached;
        for (Tab tab : tabs) {
            if (page.matches(tab.url, tab.containerId) && !tab.hasTile(claimedTiles)) return tab;
        }
        return null;
    }

    void moveBefore(Tab tab, Tab before) {
        moveRelative(tab, before, false);
    }

    void moveRelative(Tab tab, Tab target, boolean after) {
        if (tab == target || !tabs.contains(tab) || !tabs.contains(target)) return;
        tabs.remove(tab);
        tabs.add(tabs.indexOf(target) + (after ? 1 : 0), tab);
    }
}
