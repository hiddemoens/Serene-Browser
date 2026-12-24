package org.serene.android;

import java.util.HashSet;
import java.util.List;

final class SpaceLocks {
    static final long IDLE_TIMEOUT_MS = 5 * 60 * 1000L;
    private final HashSet<String> unlocked = new HashSet<>();

    boolean requiresUnlock(WorkspaceStore.Space space) {
        return space.locked && !unlocked.contains(space.id);
    }

    void markUnlocked(WorkspaceStore.Space space) {
        unlocked.add(space.id);
    }

    void unlockAll(List<WorkspaceStore.Space> spaces) {
        for (WorkspaceStore.Space space : spaces) if (space.locked) markUnlocked(space);
    }

    boolean hasUnlocked() {
        return !unlocked.isEmpty();
    }

    boolean lockAll() {
        if (unlocked.isEmpty()) return false;
        unlocked.clear();
        return true;
    }

    void forget(WorkspaceStore.Space space) {
        unlocked.remove(space.id);
    }
}
