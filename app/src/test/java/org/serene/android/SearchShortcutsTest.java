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
public class SearchShortcutsTest {
    @Test public void keywordMatchesOnlyLeadingWordAndEncodesQuery() {
        var shortcuts = new SearchShortcuts();
        shortcuts.put(null, "Wiki", "https://example.org/search?q=%s&source=zen");
        assertEquals("https://example.org/search?q=na%C3%AFve%20%26%20cats&source=zen",
                shortcuts.resolve("@WIKI naïve & cats"));
        assertNull(shortcuts.resolve("wiki"));
        assertNull(shortcuts.resolve("space wiki cats"));
        assertNull(shortcuts.resolve("wiki2 cats"));
        assertFalse(shortcuts.available("@wiki", null));
    }

    @Test public void rejectsTemplatesThatCanChangeOrigin() {
        assertFalse(SearchShortcuts.validTemplate("https://%s.example.org/"));
        assertFalse(SearchShortcuts.validTemplate("https://name:password@example.org/?q=%s"));
        assertFalse(SearchShortcuts.validTemplate("file:///search/%s"));
        assertFalse(SearchShortcuts.validTemplate("https://example.org/?q=value"));
        assertTrue(SearchShortcuts.validTemplate("https://example.org/search/%s"));
    }

    @Test public void editedShortcutSurvivesWorkspaceRelaunch() {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("searchShortcutsTest", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        store.searchShortcuts.put(null, "wiki", "https://example.org/?q=%s");
        var before = store.searchShortcuts.entries.get(0);
        store.searchShortcuts.put(before, "find", "https://example.net/?q=%s");
        store.saveSearchShortcuts();
        var restored = new WorkspaceStore(prefs);
        assertNull(restored.searchShortcuts.resolve("wiki cats"));
        assertEquals("https://example.net/?q=cats", restored.searchShortcuts.resolve("find cats"));
    }
}
