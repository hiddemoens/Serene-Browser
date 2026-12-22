package org.zenandroid;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class DesktopSpacesTest {
    private static final String DESKTOP = """
            [{"id":"layout","kind":"layout","data":{"spaces":["p","w"],"essentials":{"builtin-2":["t"]}}},
             {"id":"builtin-2","kind":"container","data":{"name":"Personal","icon":"fingerprint","color":"gray"}},
             {"id":"other","kind":"container","data":{"name":"Work","icon":"briefcase","color":"gray"}},
             {"id":"p","kind":"space","data":{"name":"Personal","containerGuid":"builtin-2","children":[],
               "theme":{"gradientColors":[{"c":[242,83,177]},{"c":[242,122,82]}]}}},
             {"id":"w","kind":"space","data":{"name":"Work","containerGuid":"other","children":[],
               "icon":"chrome://browser/skin/zen-icons/selectable/briefcase.svg"}},
             {"id":"t","kind":"tab","data":{"essential":true,"pinned":true,"url":"https://example.org",
             "containerGuid":"builtin-2","title":"Desktop"}}]
            """;

    @Test public void retiresOnlyUntouchedDemoSpacesOnUpgradeAndRepeatedSync() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("upgrade", Context.MODE_PRIVATE);
        WorkspaceStore store = new WorkspaceStore(prefs);
        // Simulate 0.3.1 with two starter Spaces and two matching desktop Spaces.
        for (var space : store.spaces) space.starter = false;
        DesktopSpaces.merge(store, DESKTOP, "one");
        assertEquals(4, store.spaces.size());
        var old = new JSONObject(prefs.getString("layout", ""));
        old.remove("starterIds");
        prefs.edit().putString("layout", old.toString()).commit();
        store = new WorkspaceStore(prefs);
        assertEquals(2, store.spaces.size());
        assertEquals(2, store.containers.size());
        assertEquals("desktop:one:p", store.active.id);
        assertEquals(R.drawable.ic_home, store.container(store.active.containerId).drawable());
        assertEquals(R.drawable.ic_work, store.container(store.spaces.get(1).containerId).drawable());
        assertEquals("gray", store.container(store.spaces.get(1).containerId).color());
        assertEquals(1, store.essentialsFor(store.active.containerId).size());
        assertArrayEquals(new int[]{0xfff253b1, 0xfff27a52}, store.active.gradient);
        assertTrue(store.spaces.get(1).icon.endsWith("/briefcase.svg"));
        DesktopSpaces.merge(store, DESKTOP, "one");
        assertEquals(2, new WorkspaceStore(prefs).spaces.size());
    }

    @Test public void textOnlySvgIconsUseFontFallback() {
        String header = "data:image/svg+xml;base64,";
        String svg = "<svg viewBox='0 0 16 16'><text y='14'>Z</text></svg>";
        assertNotNull(SiteIcons.textIcon(header + java.util.Base64.getEncoder().encodeToString(svg.getBytes())));
        assertNull(SiteIcons.textIcon(header + "%%%"));
        assertNull(SiteIcons.textIcon("https://example.org/icon.png"));
    }

    @Test public void missingIconsRequireAnHttpsSite() {
        assertTrue(SiteIcons.fallbackAllowed("https://example.org/a?b=c"));
        assertFalse(SiteIcons.fallbackAllowed("about:logins"));
        assertFalse(SiteIcons.fallbackAllowed("https://localhost/"));
        assertFalse(SiteIcons.fallbackAllowed("https://127.0.0.1/"));
        assertFalse(SiteIcons.fallbackAllowed("https://example.local/"));
        assertFalse(SiteIcons.fallbackAllowed("https://name@example.org/"));
        assertFalse(SiteIcons.fallbackAllowed("http://example.org/"));
        assertFalse(SiteIcons.fallbackAllowed("https://example.org:8080/"));
    }

    @Test public void iconDiscoveryStaysOnOriginAndIgnoresDocumentBase() {
        String site = "https://example.org";
        assertEquals(site + "/icon.png", SiteIcons.discoverIcon(site, """
                <base href="https://elsewhere.example/">
                <link rel=icon href="//elsewhere.example/icon.svg">
                <link rel="shortcut icon" href="icon.png">
                """));
        assertNull(SiteIcons.discoverIcon(site, "<link rel=icon href='http://example.org/icon.ico'>"));
        assertNull(SiteIcons.discoverIcon(site, "<link rel=icon href='https://example.org@elsewhere.example/ico'>"));
        assertEquals("data:image/png;base64,xyz", SiteIcons.discoverIcon(site,
                "<link href='data:image/png;base64,xyz' rel=icon>"));
    }

    @Test public void keepsUserDataAndContainersWithMatchingNames() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("preserve", Context.MODE_PRIVATE);
        WorkspaceStore store = new WorkspaceStore(prefs);
        store.active.pages.add(new WorkspaceStore.Shortcut("Page", "https://example.com", "personal"));
        store.essentialsFor("work").add(new WorkspaceStore.Shortcut("Saved", "https://example.org", "work"));
        DesktopSpaces.merge(store, DESKTOP, "one");
        store = new WorkspaceStore(prefs);
        assertEquals(4, store.spaces.size());
        assertEquals("personal", store.active.pages.get(0).containerId());
        assertEquals("Saved", store.essentialsFor("work").get(0).title());
    }

    @Test public void migrateAndMergeAcrossRestarts() throws Exception {
        SharedPreferences prefs = RuntimeEnvironment.getApplication()
                .getSharedPreferences("spaces", Context.MODE_PRIVATE);
        prefs.edit().putString("layout", """
            {"containers":[{"id":"personal","name":"Personal"}],
             "spaces":[{"name":"Personal","container":"personal","essentials":[
                 {"title":"Local","url":"https://example.com","container":"personal"}]}]}
            """).commit();
        WorkspaceStore store = new WorkspaceStore(prefs);
        String snapshot = """
            [{"id":"layout","kind":"layout","data":{"spaces":["s"],"essentials":{"builtin-2":["t"]}}},
             {"id":"s","kind":"space","data":{"name":"Office","containerGuid":"builtin-2","children":[]}},
             {"id":"t","kind":"tab","data":{"essential":true,"pinned":true,"url":"https://example.org",
             "containerGuid":"builtin-2","title":"Desktop"}}]
            """;
        DesktopSpaces.merge(store, snapshot, "one");
        store = new WorkspaceStore(prefs);
        DesktopSpaces.merge(store, snapshot, "one");
        assertEquals(2, store.spaces.size());
        assertEquals("Local", store.essentialsFor("personal").get(0).title());
        var space = store.spaces.get(1);
        assertEquals(1, store.essentialsFor(space.containerId).size());
        assertEquals("Desktop", store.essentialsFor(space.containerId).get(0).title());
        var tile = new WorkspaceStore.Shortcut("Phone", "https://example.net", space.containerId);
        store.essentialsFor(space.containerId).add(tile);
        String local = ZenRecords.write(store).toString();
        assertTrue(DesktopSpaces.additions(local, "two").isEmpty());
        var outgoing = DesktopSpaces.additions(local, "one");
        assertEquals(1, outgoing.size());
        JSONObject record = outgoing.get(0);
        assertEquals("builtin-2", record.getJSONObject("data").getString("containerGuid"));
        assertTrue(record.getJSONObject("data").isNull("workspaceUuid"));
        String echoed = new JSONArray(snapshot).put(record).toString();
        DesktopSpaces.merge(store, echoed, "one");
        store = new WorkspaceStore(prefs);
        assertEquals(2, store.essentialsFor(space.containerId).size());
        assertTrue(DesktopSpaces.additions(ZenRecords.write(store).toString(), "one").isEmpty());
    }
}
