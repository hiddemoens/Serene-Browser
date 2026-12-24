package org.serene.android;

import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.mozilla.geckoview.Autocomplete;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.serene.android.WorkspaceStore.Shortcut;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.*;
import static org.robolectric.util.ReflectionHelpers.callConstructor;
import static org.robolectric.util.ReflectionHelpers.ClassParameter.from;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class SyncDataTest {
    private static final String SITE = "https://accounts.example.org";

    @Test public void existingAccountsRetainTheirEngineChoices() {
        var app = RuntimeEnvironment.getApplication();
        var prefs = app.getSharedPreferences("mozilla", 0);
        prefs.edit().clear().putString("account", "test").apply();
        var sync = callConstructor(MozillaSync.class, from(Context.class, app));
        assertFalse(sync.getBookmarksEnabled());
        assertFalse(sync.getHistoryEnabled());
        assertFalse(sync.getPasswordsEnabled());
        assertFalse(sync.getAddressesEnabled());
        prefs.edit().putBoolean("history", true).putString("wrappedAddressKey", "test").apply();
        assertTrue(sync.getHistoryEnabled());
        assertFalse(sync.getBookmarksEnabled());
        assertTrue(sync.getAddressesEnabled());
        assertFalse(sync.getPasswordsEnabled());
        prefs.edit().remove("account").apply();
        assertFalse(sync.getHistoryEnabled());
        assertFalse(sync.getAddressesEnabled());
    }

    @Test public void enabledEnginesDoNotRequireInitializedLocalStores() {
        var app = RuntimeEnvironment.getApplication();
        var prefs = app.getSharedPreferences("mozilla", 0);
        prefs.edit().clear().putString("account", "test")
                .putBoolean("bookmarks", true).putBoolean("history", true)
                .putBoolean("passwords", true).putBoolean("addresses", true).apply();
        var sync = callConstructor(MozillaSync.class, from(Context.class, app));
        assertTrue(sync.getBookmarksEnabled());
        assertTrue(sync.getHistoryEnabled());
        assertTrue(sync.getPasswordsEnabled());
        assertTrue(sync.getAddressesEnabled());

        prefs.edit().putString("wrappedAddressKey", "test").putBoolean("addresses", false).apply();
        assertFalse(sync.getAddressesEnabled());
        prefs.edit().remove("account").apply();
        assertFalse(sync.getPasswordsEnabled());
    }

    @Test public void syncFiltersCredentialsAndNonWebSchemes() {
        assertTrue(SyncLibrary.Companion.webUrl(SITE + "/login?next=1"));
        assertTrue(SyncLibrary.Companion.webUrl("http://localhost:8080/"));
        for (String invalid : List.of("file:///data/test", "javascript:alert(1)", "about:blank",
                "https://user:pass@example.org", "https://a.example:99999", "https://a b"))
            assertFalse(invalid, SyncLibrary.Companion.webUrl(invalid));
    }

    @Test public void linkedEditsAndDeletionsRetainContainerIdentity() {
        var one = new Shortcut("one", "Old", SITE, "personal");
        var two = new Shortcut("two", "Old", SITE, "work");
        var snapshot = List.of(one, two);
        var current = new ArrayList<>(snapshot);
        var updated = new MozillaSync.LibraryItem("g", "New", SITE + "/new", "Mobile", "two");
        assertTrue(SyncedBookmarks.merge(current, snapshot, List.of(updated), Set.of("one")));
        assertEquals(List.of(new Shortcut("two", "New", SITE + "/new", "work")), current);
    }

    @Test public void remoteSnapshotCannotUndoAnInFlightEditOrInferDeletion() {
        var first = new Shortcut("a", "Old", SITE, "personal");
        var renamed = new Shortcut("a", "New", SITE, "personal");
        var added = new Shortcut("b", "Added", SITE, "work");
        var current = new ArrayList<>(List.of(renamed, added));
        assertFalse(SyncedBookmarks.merge(current, List.of(first), List.of(), Set.of("a", "b")));
        assertFalse(SyncedBookmarks.merge(current, List.copyOf(current), List.of(), Set.of()));
        assertEquals(List.of(renamed, added), current);
    }

    @Test public void addressMappingKeepsNamesAndAdministrativeLevels() {
        var address = new Autocomplete.Address.Builder().givenName("Alex").familyName("Example")
                .streetAddress("10 Sample Street").addressLevel1("Region").addressLevel2("City")
                .addressLevel3("District").postalCode("1234 AB").country("NL").build();
        var fields = SyncAddresses.Companion.fields(address);
        assertEquals("Alex Example", fields.getName());
        assertEquals("Region", fields.getAddressLevel1());
        assertEquals("City", fields.getAddressLevel2());
        assertEquals("District", fields.getAddressLevel3());
        assertEquals("1234 AB", fields.getPostalCode());
    }
}
