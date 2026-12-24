package org.serene.android;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class LiveFoldersTest {
    private static final long NOW = java.time.Instant.parse("2026-12-23T12:00:00Z").toEpochMilli();
    private static final String FEED = """
            <rss version="2.0"><channel><title>News</title>
              <item><guid>one</guid><title><![CDATA[One & two]]></title><link>https://news.test/one</link>
                <pubDate>Wed, 23 Dec 2026 11:30:00 GMT</pubDate></item>
              <item><guid>one</guid><title>Duplicate</title><link>https://news.test/one</link>
                <pubDate>2026-12-23T11:30:00Z</pubDate></item>
              <item><guid>old</guid><title>Old</title><link>https://news.test/old</link>
                <pubDate>2026-12-20T10:00:00Z</pubDate></item>
              <item><title>Unsafe</title><link>javascript:alert(1)</link><pubDate>2026-12-23T11:30:00Z</pubDate></item>
              <item><title>Undated</title><link>https://news.test/undated</link></item>
            </channel></rss>
            """;

    @Test public void rssFiltersDatesDeduplicatesAndRejectsUnsafeEntries() throws Exception {
        var state = LiveFolders.state(LiveFolders.rssConfig("https://news.test/feed"));
        var items = LiveFolders.rss(FEED, "https://news.test/feed", state, NOW);
        assertEquals(List.of("one", "old"), items.stream().map(LiveFolders.Item::id).toList());
        assertEquals("One & two", items.get(0).title());
        state.put("timeRange", 3600000);
        assertEquals(List.of(items.get(0)), LiveFolders.rss(FEED, "https://news.test/feed", state, NOW));
        state.put("timeRange", 0).put("maxItems", 1);
        assertEquals(List.of(items.get(0)), LiveFolders.rss(FEED, "https://news.test/feed", state, NOW));
    }

    @Test public void atomAndRdfResolveLinksAndNamespaceDates() throws Exception {
        var state = LiveFolders.state(LiveFolders.rssConfig("https://news.test/feed"));
        String atom = """
                <feed xmlns="http://www.w3.org/2005/Atom" xml:base="https://news.test/">
                  <entry xml:base="/articles/"><id>atom-one</id><title>Atom</title>
                    <link href="one"/><updated>2026-12-23T11:30:00Z</updated></entry></feed>
                """;
        assertEquals("https://news.test/articles/one", LiveFolders.rss(atom, "https://news.test/feed", state, NOW).get(0).url());
        String rdf = """
                <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#"
                  xmlns="http://purl.org/rss/1.0/" xmlns:dc="http://purl.org/dc/elements/1.1/">
                  <channel><title>RDF</title></channel><item><title>RDF story</title><link>/rdf</link>
                    <dc:date>2026-12-23T11:30:00Z</dc:date></item></rdf:RDF>
                """;
        assertEquals("https://news.test/rdf", LiveFolders.rss(rdf, "https://news.test/feed", state, NOW).get(0).url());
    }

    @Test public void invalidFeedsAreFailuresButAValidEmptyFeedIsSuccess() throws Exception {
        var state = LiveFolders.state(LiveFolders.rssConfig("https://news.test/feed"));
        for (String invalid : List.of("<html>Sign in</html>", "<rss><channel><item>", """
                <!DOCTYPE rss [<!ENTITY remote SYSTEM "https://news.test/secret">]>
                <rss><channel><title>&remote;</title></channel></rss>
                """, " ".repeat(LiveFolders.MAX_BYTES + 1))) {
            assertThrows("Invalid feed prefix: " + invalid.substring(0, Math.min(60, invalid.length())),
                    IOException.class, () -> LiveFolders.rss(invalid, "https://news.test/feed", state, NOW));
        }
        assertTrue(LiveFolders.rss("<rss><channel/></rss>", "https://news.test/feed", state, NOW).isEmpty());
    }

    @Test public void githubQueriesMatchDesktopFiltersWithoutUsingAnApiToken() throws Exception {
        var config = LiveFolders.githubConfig(true);
        var state = LiveFolders.state(config);
        state.getJSONObject("options").put("authorMe", true).put("assignedMe", false)
                .put("reviewRequested", true).put("includeDrafts", false)
                .put("repoExcludes", new JSONArray().put("zen-browser/desktop"));
        var urls = LiveFolders.githubUrls(state);
        assertEquals(2, urls.size());
        String query = URLDecoder.decode(urls.get(0), StandardCharsets.UTF_8.name());
        assertTrue(query.startsWith("https://github.com/pulls?q=is:pr is:open archived:false sort:updated-desc"));
        assertTrue(query.contains("draft:false -repo:zen-browser/desktop author:@me"));
        assertTrue(URLDecoder.decode(urls.get(1), StandardCharsets.UTF_8.name()).endsWith("user-review-requested:@me"));
        state.getJSONObject("options").put("authorMe", false).put("reviewRequested", false);
        assertThrows(IOException.class, () -> LiveFolders.githubUrls(state));

        var issues = LiveFolders.state(LiveFolders.githubConfig(false));
        issues.getJSONObject("options").put("authorMe", true);
        assertEquals(1, LiveFolders.githubUrls(issues).size());
        assertTrue(URLDecoder.decode(LiveFolders.githubUrls(issues).get(0), StandardCharsets.UTF_8.name())
                .endsWith("(author:@me OR assignee:@me)"));
    }

    @Test public void githubReadsDesktopJsonAndBothHtmlDashboards() throws Exception {
        String json = """
                {"payload":{"pullsDashboardSurfaceContentRoute":{"results":[
                  {"repoNameWithOwner":"zen-browser/desktop","number":42,"title":"Fix layout",
                   "permalink":"https://github.com/zen-browser/desktop/pull/42","author":{"displayLogin":"author"}}]}}}
                """;
        var pull = LiveFolders.github(json, true).get(0);
        assertEquals("zen-browser/desktop#42", pull.id());
        assertEquals("author", pull.subtitle());
        String html = """
                <div id="issue_42"><a id="issue_42_link" href="/zen-browser/desktop/pull/42">Fix layout</a>
                  <span class="opened-by"><a>author</a></span></div>
                """;
        assertEquals(List.of(pull), LiveFolders.github(html, true));
        String issues = """
                <ul data-testid="issue-list"><li><a data-testid="issue-listitem-title-link"
                  href="/zen-browser/desktop/issues/43">An issue</a>
                  <a data-testid="author-filter-link">reporter</a></li></ul>
                """;
        assertEquals("zen-browser/desktop#43", LiveFolders.github(issues, false).get(0).id());
        assertTrue(LiveFolders.github("<div data-testid='issue-list-empty-state'></div>", false).isEmpty());
        assertThrows(IOException.class, () -> LiveFolders.github("<html>Rate limited</html>", false));
        assertThrows(IOException.class, () -> LiveFolders.github("<form action='/session'><input name='login'></form>", false));
        assertThrows(IOException.class, () -> LiveFolders.github("{\"unexpected\":true}", true));
    }

    @Test public void failedRefreshKeepsCacheAndDismissalsSurviveAnEmptySuccess() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        var store = new WorkspaceStore(context.getSharedPreferences("feedStore", Context.MODE_PRIVATE));
        String id = store.active.folders.add("News", "", store.active.pins, LiveFolders.rssConfig("https://news.test/feed"));
        var folder = store.active.folders.folders.get(id);
        var cache = context.getSharedPreferences("feedCache", Context.MODE_PRIVATE);
        var requests = new ArrayList<BiConsumer<JSONArray, String>>();
        LiveFolderLoader loader = new LiveFolderLoader(store, cache, (container, source, urls, callback) -> {
            assertEquals(store.active.containerId, container);
            assertEquals("https://news.test/feed", source);
            requests.add(callback);
            return () -> {};
        }, (space, changed) -> {});
        try {
            loader.setActive(true);
            requests.get(0).accept(new JSONArray().put(FEED), null);
            await(loader.state(store.active, folder));
            assertEquals(2, loader.state(store.active, folder).items.size());
            loader.dismiss(store.active, folder, "one");
            loader.refresh(store.active, folder);
            requests.get(1).accept(null, "Source returned HTTP 503");
            var state = loader.state(store.active, folder);
            assertEquals("Source returned HTTP 503", state.error);
            assertEquals(List.of("old"), state.visible().stream().map(LiveFolders.Item::id).toList());
            loader.refresh(store.active, folder);
            requests.get(2).accept(new JSONArray().put("<rss><channel/></rss>"), null);
            await(state);
            assertTrue(state.items.isEmpty());
            assertTrue(state.dismissed.contains("one"));
            loader.close();
            loader = new LiveFolderLoader(store, cache, (container, source, urls, callback) -> () -> {}, (space, changed) -> {});
            state = loader.state(store.active, folder);
            assertTrue(state.dismissed.contains("one"));
            assertTrue(state.items.isEmpty());
            assertNull(state.error);
            assertTrue(state.successful > 0);
        } finally {
            loader.close();
        }
    }

    @Test public void sourceChangesCancelRequestsAndIgnoreTheirLateResponses() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        var store = new WorkspaceStore(context.getSharedPreferences("staleFeedStore", Context.MODE_PRIVATE));
        String id = store.active.folders.add("News", "", store.active.pins, LiveFolders.rssConfig("https://news.test/feed"));
        var first = store.active.folders.folders.get(id);
        var requests = new ArrayList<BiConsumer<JSONArray, String>>();
        var cancelled = new ArrayList<Boolean>();
        var loader = new LiveFolderLoader(store, context.getSharedPreferences("staleFeedCache", Context.MODE_PRIVATE),
                (container, source, urls, callback) -> {
                    requests.add(callback);
                    return () -> cancelled.add(true);
                }, (space, changed) -> {});
        try {
            loader.setActive(true);
            var next = new TabFolders.Folder(id, "News", "", LiveFolders.rssConfig("https://other.test/feed"));
            store.active.folders.folders.put(id, next);
            loader.reconcile();
            assertEquals(1, cancelled.size());
            assertEquals(2, requests.size());
            requests.get(0).accept(new JSONArray().put(FEED), null);
            assertTrue(loader.state(store.active, next).items.isEmpty());
            assertTrue(loader.state(store.active, next).loading);
            requests.get(1).accept(new JSONArray().put(FEED.replace("One & two", "New source")), null);
            await(loader.state(store.active, next));
            assertEquals("New source", loader.state(store.active, next).items.get(0).title());
            assertFalse(LiveFolderLoader.key(store.active, first).equals(LiveFolderLoader.key(store.active, next)));
        } finally {
            loader.close();
        }
    }

    @Test public void cacheIsIsolatedByContainerButNotRefreshInterval() throws Exception {
        var space = new WorkspaceStore.Space("Test", "first-container", 0);
        var folder = new TabFolders.Folder("folder", "News", "", LiveFolders.rssConfig("https://news.test/feed"));
        String first = LiveFolderLoader.key(space, folder);
        LiveFolders.state(folder.live()).put("interval", 3600000);
        assertEquals(first, LiveFolderLoader.key(space, folder));
        space.containerId = "second-container";
        assertNotEquals(first, LiveFolderLoader.key(space, folder));
    }

    @Test public void backgroundingCancelsRefreshAndForegroundingRetriesWhenOverdue() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        var store = new WorkspaceStore(context.getSharedPreferences("pausedFeedStore", Context.MODE_PRIVATE));
        String id = store.active.folders.add("News", "", store.active.pins, LiveFolders.rssConfig("https://news.test/feed"));
        var folder = store.active.folders.folders.get(id);
        var requests = new ArrayList<BiConsumer<JSONArray, String>>();
        var cancelled = new ArrayList<Boolean>();
        var loader = new LiveFolderLoader(store, context.getSharedPreferences("pausedFeedCache", Context.MODE_PRIVATE),
                (container, source, urls, callback) -> {
                    requests.add(callback);
                    return () -> cancelled.add(true);
                }, (space, changed) -> {});
        try {
            loader.setActive(true);
            loader.setActive(false);
            assertEquals(1, cancelled.size());
            assertFalse(loader.state(store.active, folder).loading);
            requests.get(0).accept(new JSONArray().put(FEED), null);
            assertTrue(loader.state(store.active, folder).items.isEmpty());
            loader.setActive(true);
            assertEquals(2, requests.size());
            requests.get(1).accept(new JSONArray().put(FEED), null);
            await(loader.state(store.active, folder));
            loader.setActive(false);
            loader.state(store.active, folder).completed = System.currentTimeMillis() - 31 * 60 * 1000L;
            assertEquals(2, requests.size());
            loader.setActive(true);
            assertEquals(3, requests.size());
        } finally {
            loader.close();
        }
    }

    private static void await(LiveFolderLoader.State state) throws InterruptedException {
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (state.loading && System.nanoTime() < deadline) {
            shadowOf(android.os.Looper.getMainLooper()).idle();
            Thread.sleep(5);
        }
        assertFalse("The refresh did not finish", state.loading);
        assertNull(state.error);
    }
}
