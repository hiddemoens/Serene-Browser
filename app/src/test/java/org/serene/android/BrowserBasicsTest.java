package org.serene.android;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Looper;
import android.provider.MediaStore;
import androidx.activity.ComponentActivity;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.List;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.WebResponse;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class BrowserBasicsTest {
    @Test public void addressBarDistinguishesHostsFromSearchTerms() {
        SearchShortcuts shortcuts = new SearchShortcuts();
        assertEquals("about:license", WebLinks.addressUrl("about:license", shortcuts, "Google"));
        assertEquals("https://localhost:9000", WebLinks.addressUrl("localhost:9000", shortcuts, "Google"));
        assertEquals("https://example.org", WebLinks.addressUrl("example.org", shortcuts, "Google"));
        assertEquals("https://duckduckgo.com/?q=a%20b", WebLinks.addressUrl("a b", shortcuts, "unknown"));
    }

    @Test
    @Config(sdk = {28, 35})
    public void copiesSavedPasswordAsSensitiveClipboardContent() {
        Context context = RuntimeEnvironment.getApplication();
        PasswordScreen.copySavedPassword(context, "example password");

        var clip = context.getSystemService(ClipboardManager.class).getPrimaryClip();
        assertNotNull(clip);
        assertEquals("example password", clip.getItemAt(0).getText().toString());
        assertTrue(clip.getDescription().getExtras().getBoolean("android.content.extra.IS_SENSITIVE"));
    }

    @Test public void acceptsSharedWebUrlsAndRejectsOtherText() {
        Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain");
        assertEquals("https://example.test/a?b=c#d", WebLinks.sharedWebLink(
                share.putExtra(Intent.EXTRA_TEXT, "Example\nhttps://example.test/a?b=c#d")));
        assertEquals("https://example.test", WebLinks.sharedWebLink(
                share.putExtra(Intent.EXTRA_TEXT, " https://example.test ")));
        assertNull(WebLinks.sharedWebLink(share.putExtra(Intent.EXTRA_TEXT, "Ordinary message")));
        assertNull(WebLinks.sharedWebLink(share.putExtra(Intent.EXTRA_TEXT, "https://name@example.test")));
        assertNull(WebLinks.sharedWebLink(share.putExtra(Intent.EXTRA_TEXT, "file:///example.test")));
    }

    @Test public void retainsOpenAndClosedTabHistoryAcrossStoreReload() {
        Context context = RuntimeEnvironment.getApplication();
        var preferences = context.getSharedPreferences("tabRecovery", Context.MODE_PRIVATE);
        var original = new WorkspaceStore(preferences);
        var open = new WorkspaceStore.Shortcut("open", "Current", "https://example.test/current", original.active.containerId);
        var closed = new WorkspaceStore.Shortcut("closed", "Closed", "https://example.test/closed", original.active.containerId);
        String state = """
                {"history":{"index":2,"entries":[{"url":"https://example.test/previous"},
                {"url":"https://example.test/current"},{"url":"https://example.test/next"}]}}
                """;
        original.active.pages.add(open);
        original.active.recentlyClosed.add(closed);
        original.active.tabStates.put(open.id(), state);
        original.active.tabStates.put(closed.id(), state);
        original.save();

        var restored = new WorkspaceStore(preferences);
        assertEquals(open, restored.active.pages.get(0));
        assertEquals(closed, restored.active.recentlyClosed.get(0));
        var history = GeckoSession.SessionState.fromString(restored.active.tabStates.get(open.id()));
        assertEquals(3, history.size());
        assertEquals(1, history.getCurrentIndex());
        restored.clearRecentlyClosed();
        assertTrue(restored.active.recentlyClosed.isEmpty());
        assertNull(restored.active.tabStates.get(closed.id()));
        assertEquals(state, restored.active.tabStates.get(open.id()));
    }

    @Test
    @Config(sdk = 28)
    public void deferredDownloadWritesAndOpensSavedDocument() throws Exception {
        checkDownload(null);
    }

    @Test public void downloadPublishesFileWithoutOpeningPicker() throws Exception {
        checkDownload(null);
    }

    @Test public void movingLivePinPreservesContainerHistoryAndSelectionsAcrossRestart() {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("moveLivePin", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        var source = store.active;
        var target = new WorkspaceStore.Space("Other", "other-container", 1);
        store.spaces.add(target);
        var pin = new WorkspaceStore.Shortcut("pin", "Saved URL", "https://example.test", source.containerId);
        var live = new WorkspaceStore.Shortcut(pin.id(), "Live URL", "https://example.test/next", source.containerId);
        var remaining = new WorkspaceStore.Shortcut("Remaining", "https://remaining.test", source.containerId);
        source.pins.add(pin);
        source.pages.add(live);
        source.pages.add(remaining);
        source.selected = 1;
        source.tabStates.put(live.id(), "saved navigation history");
        source.unloadedTabs.add(live.id());
        source.folders.add("Folder", TabFolders.ROOT, source.pins);
        source.folders.move(pin.id(), source.folders.folders.keySet().iterator().next());
        store.moveTab(source, target, live);
        store.save();

        var restored = new WorkspaceStore(prefs);
        source = restored.active;
        target = restored.spaces.get(1);
        assertEquals(List.of(remaining), source.pages);
        assertEquals(0, source.selected);
        assertTrue(source.pins.isEmpty());
        assertNull(source.tabStates.get(live.id()));
        assertTrue(source.unloadedTabs.isEmpty());
        assertEquals(List.of(live), target.pages);
        assertEquals(List.of(pin), target.pins);
        assertEquals(live.containerId(), target.pages.get(0).containerId());
        assertEquals("saved navigation history", target.tabStates.get(live.id()));
        assertTrue(target.unloadedTabs.contains(live.id()));
        assertEquals(TabFolders.ROOT, target.folders.parent(pin.id()));
    }

    @Test public void deletingSpaceKeepsOneAndSelectsAnotherActiveSpace() {
        var store = new WorkspaceStore(RuntimeEnvironment.getApplication()
                .getSharedPreferences("deleteSpace", Context.MODE_PRIVATE));
        var removed = store.active;
        var remaining = new WorkspaceStore.Space("Other", removed.containerId, 1);
        store.spaces.add(remaining);

        assertTrue(store.removeSpace(removed));
        assertEquals(List.of(remaining), store.spaces);
        assertEquals(remaining, store.active);
        assertFalse(store.removeSpace(remaining));
        assertEquals(List.of(remaining), store.spaces);
    }

    @Test public void deletingContainerRequiresNoReferencesAndKeepsOne() {
        var store = new WorkspaceStore(RuntimeEnvironment.getApplication()
                .getSharedPreferences("deleteContainer", Context.MODE_PRIVATE));
        var custom = new WorkspaceStore.Container("custom", "Custom");
        store.containers.add(custom);
        store.bookmarks.add(new WorkspaceStore.Shortcut("Bookmark", "https://example.test", custom.id()));

        assertFalse(store.removeContainer(custom.id()));
        store.bookmarks.clear();
        assertTrue(store.removeContainer(custom.id()));
        assertFalse(store.removeContainer(WorkspaceStore.DEFAULT_CONTAINER_ID));
        assertEquals(1, store.containers.size());
    }

    @Test public void tabOrderPersistsWhenMovedAfterAndBeforeAnotherTab() {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("relativeTabOrder", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        var first = new WorkspaceStore.Shortcut("first", "First", "https://first.test", store.active.containerId);
        var middle = new WorkspaceStore.Shortcut("middle", "Middle", "https://middle.test", store.active.containerId);
        var last = new WorkspaceStore.Shortcut("last", "Last", "https://last.test", store.active.containerId);
        store.active.pages.addAll(List.of(first, middle, last));
        store.active.folders.moveRelative(first.id(), last.id(), store.sidebarTabs(store.active), true);
        assertEquals(List.of(middle.id(), last.id(), first.id()),
                store.active.folders.children(store.sidebarTabs(store.active)).get(TabFolders.ROOT));
        store.save();
        store = new WorkspaceStore(prefs);
        assertEquals(List.of(middle.id(), last.id(), first.id()),
                store.active.folders.children(store.sidebarTabs(store.active)).get(TabFolders.ROOT));
        store.active.folders.moveRelative(first.id(), middle.id(), store.sidebarTabs(store.active), false);
        assertEquals(List.of(first.id(), middle.id(), last.id()),
                store.active.folders.children(store.sidebarTabs(store.active)).get(TabFolders.ROOT));
    }

    @Test public void upgradingLivePinIdentityKeepsHistoryWithoutDuplicatingThePin() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("upgradeLivePin", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        var pin = new WorkspaceStore.Shortcut("pin", "Pin", "https://example.test", store.active.containerId);
        var old = new WorkspaceStore.Shortcut("old-live-id", "Live", pin.url(), pin.containerId());
        store.active.pins.add(pin);
        store.active.pages.add(old);
        store.active.tabStates.put(old.id(), "history");
        store.save();
        var layout = new org.json.JSONObject(prefs.getString("layout", ""));
        layout.remove("livePinIds");
        prefs.edit().putString("layout", layout.toString()).commit();

        var restored = new WorkspaceStore(prefs);
        assertEquals(pin.id(), restored.active.pages.get(0).id());
        assertEquals("history", restored.active.tabStates.get(pin.id()));
        assertNull(restored.active.tabStates.get(old.id()));
        assertEquals(1, restored.sidebarTabs(restored.active).size());
        assertEquals(pin.id(), new WorkspaceStore(prefs).active.pages.get(0).id());
    }

    @Test public void privateDownloadStaysAvailableUntilSessionEnds() throws Exception {
        checkDownload("private-test-session");
    }

    private void checkDownload(String privateSession) throws Exception {
        try (var controller = Robolectric.buildActivity(ComponentActivity.class).create()) {
            var activity = controller.get();
            var downloads = new WebsiteDownloads(activity, message -> {}, (rebuild, started, origin) -> {});
            controller.start().resume().visible();
            if (privateSession != null) downloads.beginPrivateSession(privateSession);
            var shadow = shadowOf(activity);
            var resolver = shadowOf(activity.getContentResolver());
            boolean direct = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q;
            Uri target = direct ? Uri.withAppendedPath(
                    MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), "1")
                    : Uri.parse("content://example.test/document/1");
            byte[] content = {42, 43};
            var close = new CountDownLatch(1);
            var output = new ByteArrayOutputStream() {
                @Override public void close() { close.countDown(); }
            };
            resolver.registerOutputStream(target, output);
            downloads.save(new WebResponse.Builder("https://example.test/document.txt")
                    .header("Content-Type", "text/plain").body(new ByteArrayInputStream(content)).build(), privateSession, null);
            assertNull(shadow.peekNextStartedActivityForResult());
            if (!direct) {
                downloads.resumePicker();
                var picker = shadow.getNextStartedActivityForResult();
                assertNotNull(picker);
                assertEquals(Intent.ACTION_CREATE_DOCUMENT, picker.intent.getAction());
                activity.getActivityResultRegistry().dispatchResult(picker.requestCode, Activity.RESULT_OK,
                        new Intent().setData(target));
            }
            assertTrue(close.await(3, TimeUnit.SECONDS));
            assertArrayEquals(content, output.toByteArray());
            for (int attempt = 0; attempt < 100 && !downloads.entries().get(0).complete(); attempt++) {
                shadowOf(Looper.getMainLooper()).idle();
                Thread.sleep(5);
            }
            var saved = downloads.entries().get(0);
            assertTrue(saved.complete());
            if (direct) {
                var inserted = resolver.getInsertStatements().get(0).getContentValues();
                assertEquals("Download/", inserted.getAsString(MediaStore.Downloads.RELATIVE_PATH));
                assertEquals(Integer.valueOf(1), inserted.getAsInteger(MediaStore.Downloads.IS_PENDING));
                var published = resolver.getUpdateStatements().get(0).getContentValues();
                assertEquals(Integer.valueOf(0), published.getAsInteger(MediaStore.Downloads.IS_PENDING));
                assertNull(shadow.peekNextStartedActivityForResult());
            }
            downloads.open(saved);
            Intent opened = shadow.getNextStartedActivity();
            assertEquals(Intent.ACTION_VIEW, opened.getAction());
            assertEquals(target, opened.getData());
            assertTrue((opened.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0);
            if (privateSession != null) {
                assertTrue(activity.getSharedPreferences("websiteDownloads", Activity.MODE_PRIVATE).getAll().isEmpty());
                downloads.endPrivateSession();
                assertTrue(downloads.entries().isEmpty());
                assertArrayEquals(content, output.toByteArray());
            }
            downloads.close();
        }
    }
}
