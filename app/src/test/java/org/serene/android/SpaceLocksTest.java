package org.serene.android;

import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class SpaceLocksTest {
    @Test public void protectionPersistsWhileAuthenticationRemainsInMemory() {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("spaceLocks", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        store.active.locked = true;
        store.save();

        var locks = new SpaceLocks();
        assertTrue(locks.requiresUnlock(store.active));
        locks.markUnlocked(store.active);
        assertFalse(locks.requiresUnlock(store.active));

        var restored = new WorkspaceStore(prefs);
        assertTrue(restored.active.locked);
        assertTrue(new SpaceLocks().requiresUnlock(restored.active));
        assertTrue(locks.lockAll());
        assertTrue(locks.requiresUnlock(store.active));
        assertFalse(locks.lockAll());
    }

    @Test public void successfulAuthenticationUnlocksProtectedSpacesTogether() {
        var first = new WorkspaceStore.Space("First", "personal", 0);
        var second = new WorkspaceStore.Space("Second", "work", 1);
        var unprotected = new WorkspaceStore.Space("Other", "work", 2);
        first.locked = second.locked = true;
        var locks = new SpaceLocks();
        locks.unlockAll(java.util.List.of(first, second, unprotected));
        assertFalse(locks.requiresUnlock(first));
        assertFalse(locks.requiresUnlock(second));
        assertFalse(locks.requiresUnlock(unprotected));
        locks.lockAll();
        assertTrue(locks.requiresUnlock(first));
        assertTrue(locks.requiresUnlock(second));
        assertFalse(locks.requiresUnlock(unprotected));
    }
}
