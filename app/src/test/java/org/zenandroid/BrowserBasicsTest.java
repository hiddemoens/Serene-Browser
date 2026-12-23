package org.zenandroid;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Looper;
import androidx.activity.ComponentActivity;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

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
    @Test public void acceptsSharedWebUrlsAndRejectsOtherText() {
        Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain");
        assertEquals("https://example.test/a?b=c#d", BrowserActivity.sharedWebLink(
                share.putExtra(Intent.EXTRA_TEXT, "Example\nhttps://example.test/a?b=c#d")));
        assertEquals("https://example.test", BrowserActivity.sharedWebLink(
                share.putExtra(Intent.EXTRA_TEXT, " https://example.test ")));
        assertNull(BrowserActivity.sharedWebLink(share.putExtra(Intent.EXTRA_TEXT, "Ordinary message")));
        assertNull(BrowserActivity.sharedWebLink(share.putExtra(Intent.EXTRA_TEXT, "https://name@example.test")));
        assertNull(BrowserActivity.sharedWebLink(share.putExtra(Intent.EXTRA_TEXT, "file:///example.test")));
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

    @Test public void deferredDownloadWritesAndOpensSavedDocument() throws Exception {
        checkDownload(null);
    }

    @Test public void privateDownloadStaysAvailableUntilSessionEnds() throws Exception {
        checkDownload("private-test-session");
    }

    private void checkDownload(String privateSession) throws Exception {
        try (var controller = Robolectric.buildActivity(ComponentActivity.class).create()) {
            var activity = controller.get();
            var downloads = new WebsiteDownloads(activity, message -> {}, rebuild -> {});
            controller.start().resume().visible();
            if (privateSession != null) downloads.beginPrivateSession(privateSession);
            var shadow = shadowOf(activity);
            byte[] content = {42, 43};
            downloads.save(new WebResponse.Builder("https://example.test/document.txt")
                    .header("Content-Type", "text/plain").body(new ByteArrayInputStream(content)).build(), privateSession);
            assertNull(shadow.peekNextStartedActivityForResult());
            downloads.resume();
            var picker = shadow.getNextStartedActivityForResult();
            assertNotNull(picker);
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, picker.intent.getAction());

            Uri target = Uri.parse("content://example.test/document/1");
            var close = new CountDownLatch(1);
            var output = new ByteArrayOutputStream() {
                @Override public void close() { close.countDown(); }
            };
            shadowOf(activity.getContentResolver()).registerOutputStream(target, output);
            activity.getActivityResultRegistry().dispatchResult(picker.requestCode, Activity.RESULT_OK,
                    new Intent().setData(target));
            assertTrue(close.await(3, TimeUnit.SECONDS));
            assertArrayEquals(content, output.toByteArray());
            for (int attempt = 0; attempt < 100 && !downloads.entries().get(0).complete(); attempt++) {
                shadowOf(Looper.getMainLooper()).idle();
                Thread.sleep(5);
            }
            var saved = downloads.entries().get(0);
            assertTrue(saved.complete());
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
