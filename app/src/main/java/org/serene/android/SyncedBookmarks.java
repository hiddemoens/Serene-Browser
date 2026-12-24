package org.serene.android;

import java.util.HashMap;
import java.util.List;
import java.util.Set;

import org.serene.android.WorkspaceStore.Shortcut;

final class SyncedBookmarks {
    private SyncedBookmarks() {}

    // Apply remote edits only to unchanged phone bookmarks in this sync's snapshot.
    static boolean merge(List<Shortcut> local, List<Shortcut> snapshot,
                         List<MozillaSync.LibraryItem> remote, Set<String> removed) {
        var before = new HashMap<String, Shortcut>();
        for (Shortcut item : snapshot) before.put(item.id(), item);
        var linked = new HashMap<String, MozillaSync.LibraryItem>();
        for (var item : remote) if (item.getMobileId() != null) linked.put(item.getMobileId(), item);
        boolean changed = false;
        for (var iterator = local.listIterator(); iterator.hasNext();) {
            var item = iterator.next();
            if (!item.equals(before.get(item.id()))) continue;
            var update = linked.get(item.id());
            if (removed.contains(item.id())) {
                iterator.remove();
                changed = true;
            } else if (update != null && (!item.title().equals(update.getTitle()) || !item.url().equals(update.getUrl()))) {
                iterator.set(new Shortcut(item.id(), update.getTitle(), update.getUrl(), item.containerId()));
                changed = true;
            }
        }
        return changed;
    }
}
