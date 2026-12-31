package org.serene.android;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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

    @Test public void twoPaneSplitPersistsExportsAndSeparates() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("splitRoundTrip", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        store.syncSpaceTabs(true);
        var space = store.active;
        var first = new WorkspaceStore.Shortcut("First", "https://first.test/", space.containerId);
        var second = new WorkspaceStore.Shortcut("Second", "https://second.test/", space.containerId);
        space.pages.addAll(List.of(first, second));
        var split = new TabSplit(first.id(), second.id(), "hsep").resize(.63f);
        space.splits.add(split);
        space.splitEssentials.add(new WorkspaceStore.SplitEssential(split, first, second));
        store.save();
        store = new WorkspaceStore(prefs);
        space = store.active;
        assertEquals(split, space.splits.get(0));
        assertEquals(split, space.splitEssentials.get(0).split());

        var captured = DesktopLayoutSync.capture(store, "one");
        var initial = index(DESKTOP);
        var plan = DesktopLayoutSync.plan(captured, new JSONArray(), initial);
        var server = index(apply(initial, plan));
        JSONObject remote = server.get(split.id()).getJSONObject("data");
        assertEquals("hsep", remote.getString("gridType"));
        assertEquals(new JSONArray(List.of(first.id(), second.id())).toString(), remote.getJSONArray("tabs").toString());
        assertFalse(remote.has("ratio"));
        assertEquals(new JSONArray(List.of(split.id())).toString(),
                server.get(space.id).getJSONObject("data").getJSONArray("children").toString());

        String snapshot = new JSONArray(server.values()).toString();
        DesktopSpaces.merge(store, snapshot, "one", DesktopLayoutSync.syncedIds(captured, snapshot));
        assertEquals(split, space.splits.get(0));
        var baseline = DesktopLayoutSync.baseline(DesktopLayoutSync.capture(store, "one"), snapshot);
        space.splits.clear();
        var separated = index(apply(server, DesktopLayoutSync.plan(DesktopLayoutSync.capture(store, "one"), baseline, server)));
        assertTrue(separated.get(split.id()).getBoolean("deleted"));
        assertEquals(new JSONArray(List.of(first.id(), second.id())).toString(),
                separated.get(space.id).getJSONObject("data").getJSONArray("children").toString());
    }

    @Test public void splitRebaseKeepsConcurrentDesktopVariantAndUnknownRecords() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("splitConflict", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        store.syncSpaceTabs(true);
        var space = store.active;
        var first = new WorkspaceStore.Shortcut("First", "https://first.test/", space.containerId);
        var second = new WorkspaceStore.Shortcut("Second", "https://second.test/", space.containerId);
        var third = new WorkspaceStore.Shortcut("Third", "https://third.test/", space.containerId);
        space.pages.addAll(List.of(first, second, third));
        var split = new TabSplit(first.id(), second.id(), "grid");
        space.splits.add(split);
        var original = DesktopLayoutSync.capture(store, "one");
        var initial = index(DESKTOP);
        var server = index(apply(initial, DesktopLayoutSync.plan(original, new JSONArray(), initial)));
        JSONObject desktop = server.get(split.id()).getJSONObject("data");
        desktop.getJSONArray("tabs").put(third.id());
        desktop.put("futureLayout", new JSONObject().put("ratio", .3));
        var unknown = new JSONObject().put("id", "future").put("kind", "future")
                .put("data", new JSONObject().put("workspaceUuid", space.id));
        server.put("future", unknown);
        server.get(space.id).getJSONObject("data").getJSONArray("children").put("future");
        space.splits.set(0, split.orient("hsep"));
        space.name = "Renamed";
        var changes = DesktopLayoutSync.plan(DesktopLayoutSync.capture(store, "one"), original.json(), server);
        assertTrue(changes.writes().stream().noneMatch(write -> split.id().equals(write.optString("id"))
                || "future".equals(write.optString("id"))));
        var result = index(apply(server, changes));
        assertEquals(server.get(split.id()).toString(), result.get(split.id()).toString());
        assertEquals(unknown.toString(), result.get("future").toString());
        assertTrue(result.get(space.id).getJSONObject("data").getJSONArray("children").toString().contains("future"));
    }

    @Test public void movingSplitMemberKeepsTabStateAndRemovesMembership() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("splitMove", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        var source = store.active;
        var target = new WorkspaceStore.Space("Other", source.containerId, 1);
        store.spaces.add(target);
        var first = new WorkspaceStore.Shortcut("First", "https://first.test/", source.containerId);
        var second = new WorkspaceStore.Shortcut("Second", "https://second.test/", source.containerId);
        source.pages.addAll(List.of(first, second));
        source.tabStates.put(first.id(), "navigation state");
        source.splits.add(new TabSplit(first.id(), second.id(), "vsep"));
        store.moveTab(source, target, first);
        store.save();
        var restored = new WorkspaceStore(prefs);
        assertEquals(List.of(second), restored.active.pages);
        assertTrue(restored.active.splits.isEmpty());
        assertEquals(List.of(first), restored.spaces.get(1).pages);
        assertEquals("navigation state", restored.spaces.get(1).tabStates.get(first.id()));
    }

    @Test public void desktopSplitImportHonorsOrdinaryTabSetting() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("splitImport", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        store.syncSpaceTabs(false);
        var server = index(DESKTOP);
        for (String id : List.of("left", "right")) {
            JSONObject tab = pinned(id, JSONObject.NULL);
            tab.getJSONObject("data").put("pinned", false);
            server.put(id, tab);
        }
        var members = new JSONArray(List.of("left", "right"));
        server.put("group", new JSONObject().put("id", "group").put("kind", "split").put("data",
                new JSONObject().put("splitId", "group").put("gridType", "grid").put("tabs", members)
                        .put("pinned", false).put("workspaceUuid", "p").put("folderId", JSONObject.NULL)));
        server.get("p").getJSONObject("data").put("children", new JSONArray(List.of("group")));
        String raw = new JSONArray(server.values()).toString();
        DesktopSpaces.merge(store, raw, "one");
        assertTrue(store.active.splits.isEmpty());
        store.syncSpaceTabs(true);
        DesktopSpaces.merge(store, raw, "one");
        assertEquals(1, store.active.splits.size());
        var split = store.active.splits.get(0);
        assertEquals("desktop:one:left", split.first());
        assertEquals("desktop:one:right", split.second());
        assertFalse(split.stacked());
        var captured = DesktopLayoutSync.capture(store, "one");
        var baseline = DesktopLayoutSync.baseline(captured, raw);
        assertTrue(DesktopLayoutSync.plan(captured, baseline, server).writes().isEmpty());

        server.get("group").getJSONObject("data").put("gridType", "future");
        store.active.splits.clear();
        var plan = DesktopLayoutSync.plan(DesktopLayoutSync.capture(store, "one"), baseline, server);
        assertTrue(plan.writes().stream().noneMatch(write -> "group".equals(write.optString("id"))));
        DesktopSpaces.merge(store, new JSONArray(server.values()).toString(), "one");
        assertTrue(store.active.splits.isEmpty());
    }

    @Test public void freshInstallHasOneEmptySpaceUntilDesktopSpacesArrive() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("freshInstall", Context.MODE_PRIVATE);
        var fresh = new WorkspaceStore(prefs);
        var store = new WorkspaceStore(prefs);

        assertEquals(fresh.active.id, store.active.id);
        assertEquals("Default", store.active.name);
        assertEquals(1, store.spaces.size());
        assertEquals(1, store.containers.size());
        assertTrue(store.active.pages.isEmpty());
        assertTrue(store.active.pins.isEmpty());
        assertTrue(store.essentialsFor(store.active.containerId).isEmpty());
        assertEquals(java.util.Set.of("layout"), DesktopLayoutSync.capture(store, "one").records().keySet());

        DesktopSpaces.merge(store, DESKTOP, "one");
        store = new WorkspaceStore(prefs);
        assertEquals(2, store.spaces.size());
        assertEquals(2, store.containers.size());
        assertEquals("desktop:one:p", store.active.id);
    }

    @Test public void keepsCustomizedDefaultSpaceWhenDesktopSpacesArrive() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("customizedDefault", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        String id = store.active.id;
        var texture = new SpaceTexture("denim", .5f);
        SpaceTheme.apply(store.active, null, texture);
        store.save();
        store = new WorkspaceStore(prefs);

        assertTrue(DesktopLayoutSync.capture(store, "one").records().containsKey(id));
        DesktopSpaces.merge(store, DESKTOP, "one");
        assertEquals(3, store.spaces.size());
        assertEquals(id, store.active.id);
        assertEquals(texture, store.active.texture);
    }

    @Test public void spaceIconPickerUsesBundledZenIcons() {
        var context = RuntimeEnvironment.getApplication();
        for (String name : SpaceIcons.NAMES) {
            assertNotEquals(name, 0, SiteIcons.pickerDrawable(context, SiteIcons.pickerIcon(name)));
        }
        assertTrue(SpaceIcons.isEmoji("👩‍💻"));
        assertTrue(SpaceIcons.isEmoji("1️⃣"));
        assertFalse(SpaceIcons.isEmoji("1"));
        assertFalse(SpaceIcons.isEmoji("🚀🚀"));
    }

    @Test public void keepsStarterWithCustomSpaceIconWhenDesktopSpacesArrive() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("spaceIcon", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        String id = store.active.id;
        String icon = SiteIcons.pickerIcon("rocket");
        store.active.icon = icon;
        store.save();

        store = new WorkspaceStore(prefs);
        assertEquals(icon, store.active.icon);
        assertEquals(R.drawable.zen_picker_rocket,
                SiteIcons.pickerDrawable(RuntimeEnvironment.getApplication(), icon));
        assertEquals(icon, DesktopLayoutSync.capture(store, "one").records().get(id)
                .getJSONObject("data").getString("icon"));
        DesktopSpaces.merge(store, DESKTOP, "one");
        assertEquals(id, store.active.id);
    }

    @Test public void keepsStarterWithCustomContainerIconWhenDesktopSpacesArrive() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("containerIcon", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        String id = store.active.id;
        var container = store.containers.get(0);
        store.containers.set(0, new WorkspaceStore.Container(container.id(), container.name(), "tree", container.color()));
        store.save();

        store = new WorkspaceStore(prefs);
        assertEquals(R.drawable.ic_ctx_tree, store.container(container.id()).drawable());
        assertTrue(DesktopLayoutSync.capture(store, "one").records().values().stream()
                .map(record -> record.optJSONObject("data"))
                .anyMatch(data -> "tree".equals(data.optString("icon"))));
        DesktopSpaces.merge(store, DESKTOP, "one");
        assertEquals(id, store.active.id);
        assertEquals("tree", store.container(container.id()).icon());
    }

    @Test public void upgradingLegacyLayoutKeepsEmptyEssentials() {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("emptyLegacy", Context.MODE_PRIVATE);
        prefs.edit().putString("layout", """
                {"containers":[{"id":"work","name":"Work"}],
                 "spaces":[{"name":"Office","container":"work"}]}
                """).apply();
        var store = new WorkspaceStore(prefs);
        assertEquals("Office", store.active.name);
        assertTrue(store.essentialsFor("work").isEmpty());
    }

    @Test public void retiresOnlyUntouchedDemoSpacesOnUpgradeAndRepeatedSync() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("upgrade", Context.MODE_PRIVATE);
        WorkspaceStore store = oldStarterLayout(prefs);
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

    @Test public void desktopPickerIconPersistsAcrossRestartsAndClearsOnSync() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        var prefs = context.getSharedPreferences("picker", Context.MODE_PRIVATE);
        WorkspaceStore store = new WorkspaceStore(prefs);
        JSONArray snapshot = new JSONArray(DESKTOP);
        JSONObject data = snapshot.getJSONObject(5).getJSONObject("data");
        String icon = "chrome://browser/skin/zen-icons/selectable/rocket.svg";
        data.put("hasStaticIcon", true).put("icon", icon);
        DesktopSpaces.merge(store, snapshot.toString(), "one");

        WorkspaceStore restored = new WorkspaceStore(prefs);
        assertEquals(icon, restored.essentialsFor("desktop:one:builtin-2").get(0).customIcon());
        assertEquals(R.drawable.zen_picker_rocket, SiteIcons.pickerDrawable(context, icon));
        assertEquals(0, SiteIcons.pickerDrawable(context, "https://example.org/rocket.svg"));

        data.put("hasStaticIcon", false);
        DesktopSpaces.merge(restored, snapshot.toString(), "one");
        assertEquals("", new WorkspaceStore(prefs).essentialsFor("desktop:one:builtin-2").get(0).customIcon());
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
        WorkspaceStore store = oldStarterLayout(prefs);
        store.active.pages.add(new WorkspaceStore.Shortcut("Page", "https://example.com", "personal"));
        store.essentialsFor("work").add(new WorkspaceStore.Shortcut("Saved", "https://example.org", "work"));
        DesktopSpaces.merge(store, DESKTOP, "one");
        store = new WorkspaceStore(prefs);
        assertEquals(4, store.spaces.size());
        assertEquals("personal", store.active.pages.get(0).containerId());
        assertEquals("Saved", store.essentialsFor("work").get(0).title());
        assertEquals("Gmail", store.essentialsFor("personal").get(0).title());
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
        assertFalse(DesktopLayoutSync.capture(store, "two").records().containsKey(tile.id()));
        var sent = DesktopLayoutSync.capture(store, "one");
        var remote = index(snapshot);
        var outgoing = DesktopLayoutSync.plan(sent, new JSONArray(), remote);
        JSONObject record = outgoing.writes().stream()
                .filter(item -> tile.id().equals(item.optString("id"))).findFirst().orElseThrow();
        assertEquals("builtin-2", record.getJSONObject("data").getString("containerGuid"));
        assertTrue(record.getJSONObject("data").isNull("workspaceUuid"));
        String echoed = apply(remote, outgoing);
        var aliases = DesktopLayoutSync.syncedIds(sent, echoed);
        DesktopSpaces.merge(store, echoed, "one", aliases);
        store = new WorkspaceStore(prefs);
        assertEquals(2, store.essentialsFor(space.containerId).size());
        var applied = DesktopLayoutSync.capture(store, "one");
        var baseline = DesktopLayoutSync.baseline(applied, echoed);
        assertTrue(DesktopLayoutSync.plan(applied, baseline, index(echoed)).writes().isEmpty());
    }

    @Test public void importsAndKeepsEssentialsPerContainerEvenWithoutPinnedFlag() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("essentialContainers", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        var server = index(DESKTOP);
        var layout = server.get("layout").getJSONObject("data").getJSONObject("essentials");
        var work = new JSONArray();
        for (int i = 0; i < 7; i++) {
            String id = "work-" + i;
            var tab = new JSONObject(server.get("t").toString()).put("id", id);
            tab.getJSONObject("data").put("tabId", id).put("title", id).put("containerGuid", "other")
                    .remove("pinned");
            server.put(id, tab);
            work.put(id);
        }
        layout.put("other", work);
        String raw = new JSONArray(server.values()).toString();
        DesktopSpaces.merge(store, raw, "one");
        store = new WorkspaceStore(prefs);
        assertEquals(1, store.essentialsFor("desktop:one:builtin-2").size());
        assertEquals(7, store.essentialsFor("desktop:one:other").size());
        assertEquals("work-6", store.essentialsFor("desktop:one:other").get(6).title());
        var captured = DesktopLayoutSync.capture(store, "one");
        var baseline = DesktopLayoutSync.baseline(captured, raw);
        assertTrue(DesktopLayoutSync.plan(captured, baseline, server).writes().isEmpty());
    }

    @Test public void importsNewDesktopEssentialWithFragmentWithoutLosingPhoneEdits() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("newEssential", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        DesktopSpaces.merge(store, DESKTOP, "one");
        var baseline = DesktopLayoutSync.baseline(DesktopLayoutSync.capture(store, "one"), DESKTOP);
        var server = index(DESKTOP);
        var remote = new JSONObject(server.get("t").toString()).put("id", "remote");
        remote.getJSONObject("data").put("tabId", "remote").put("url", "https://example.net/#soundboard");
        server.put("remote", remote);
        server.get("layout").getJSONObject("data").getJSONObject("essentials")
                .getJSONArray("builtin-2").put("remote");
        var phone = new WorkspaceStore.Shortcut("Phone", "https://phone.example.org", store.active.containerId);
        store.essentialsFor(store.active.containerId).add(phone);
        var sent = DesktopLayoutSync.capture(store, "one");
        String echoed = apply(server, DesktopLayoutSync.plan(sent, baseline, server));
        DesktopSpaces.merge(store, echoed, "one", DesktopLayoutSync.syncedIds(sent, echoed));
        var urls = store.essentialsFor(store.active.containerId).stream()
                .map(WorkspaceStore.Shortcut::url).collect(java.util.stream.Collectors.toList());
        assertTrue(urls.contains("https://example.net/#soundboard"));
        assertTrue(urls.contains(phone.url()));
        assertEquals(3, urls.size());
    }

    @Test public void twoWaySyncKeepsAndroidContainerIdsAndDesktopOnlyFields() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("roundTrip", Context.MODE_PRIVATE);
        WorkspaceStore store = new WorkspaceStore(prefs);
        DesktopSpaces.merge(store, DESKTOP, "one");
        var container = new WorkspaceStore.Container("android-cookie-jar", "Android Work", "briefcase", "blue");
        var space = new WorkspaceStore.Space("Android", container.id(), 1);
        var pin = new WorkspaceStore.Shortcut("Pinned", "https://example.net", container.id());
        space.pins.add(pin);
        store.containers.add(container);
        store.spaces.add(space);

        var sent = DesktopLayoutSync.capture(store, "one");
        var plan = DesktopLayoutSync.plan(sent, new JSONArray(), index(DESKTOP));
        String echoed = apply(index(DESKTOP), plan);
        var aliases = DesktopLayoutSync.syncedIds(sent, echoed);
        DesktopSpaces.merge(store, echoed, "one", aliases);
        var baseline = DesktopLayoutSync.baseline(DesktopLayoutSync.capture(store, "one"), echoed);
        store.acknowledgeDesktop("one", baseline, aliases.values());
        store = new WorkspaceStore(prefs);
        assertTrue(store.spaces.stream().anyMatch(s -> s.id.equals(space.id) && s.containerId.equals(container.id())));
        assertFalse(DesktopLayoutSync.capture(store, "other-account").records().containsKey(space.id));
        assertFalse(DesktopLayoutSync.capture(store, "other-account").records().containsKey(container.id()));

        var server = index(echoed);
        var desktopWork = server.get("w").getJSONObject("data");
        desktopWork.getJSONArray("children").put("folder").put("split");
        desktopWork.put("theme", new JSONObject().put("gradientColors", new JSONArray()));
        var localWork = store.spaces.stream().filter(s -> s.id.equals("desktop:one:w")).findFirst().orElseThrow();
        localWork.name = "Renamed";
        int index = store.containers.indexOf(store.container(container.id()));
        store.containers.set(index, new WorkspaceStore.Container(container.id(), "Renamed Container", container.icon(), container.color()));
        store.spaces.stream().filter(s -> s.id.equals(space.id)).findFirst().orElseThrow().pins.clear();
        plan = DesktopLayoutSync.plan(DesktopLayoutSync.capture(store, "one"), baseline, server);
        var applied = index(apply(server, plan));
        assertTrue(applied.get(pin.id()).getBoolean("deleted"));
        assertEquals("[]", applied.get(space.id).getJSONObject("data").getJSONArray("children").toString());
        assertEquals("Renamed", applied.get("w").getJSONObject("data").getString("name"));
        assertEquals("Renamed Container", applied.get(container.id()).getJSONObject("data").getString("name"));
        assertEquals("[\"folder\",\"split\"]", applied.get("w").getJSONObject("data").getJSONArray("children").toString());
        assertTrue(applied.get("w").getJSONObject("data").has("theme"));
    }

    @Test public void nestedFoldersKeepSidebarOrderAndExpansionAcrossRestart() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("nestedFolders", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        var server = folderSnapshot();
        String snapshot = new JSONArray(server.values()).toString();
        DesktopSpaces.merge(store, snapshot, "one");
        String prefix = DesktopSpaces.prefix("one");
        var space = store.active;
        var children = space.folders.children(space.pins);
        assertEquals(List.of(prefix + "root-pin", prefix + "outer"), children.get(TabFolders.ROOT));
        assertEquals(List.of(prefix + "inner", prefix + "live"), children.get(prefix + "outer"));
        assertEquals(List.of(prefix + "nested-pin"), children.get(prefix + "inner"));

        space.folders.expanded.add(prefix + "outer");
        store.save();
        store = new WorkspaceStore(prefs);
        assertTrue(store.active.folders.expanded.contains(prefix + "outer"));
        assertEquals(children, store.active.folders.children(store.active.pins));
        var captured = DesktopLayoutSync.capture(store, "one");
        assertTrue(DesktopLayoutSync.plan(captured, DesktopLayoutSync.baseline(captured, snapshot), server)
                .writes().isEmpty());
    }

    @Test public void moveAndUngroupFoldersPreservePinsAndDesktopOnlyChildren() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("moveFolders", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        var server = folderSnapshot();
        String snapshot = new JSONArray(server.values()).toString();
        DesktopSpaces.merge(store, snapshot, "one");
        String prefix = DesktopSpaces.prefix("one");
        var baseline = DesktopLayoutSync.baseline(DesktopLayoutSync.capture(store, "one"), snapshot);
        var space = store.active;
        space.folders.add("Reading", prefix + "outer", space.pins);
        String folder = space.folders.folders.values().stream().filter(item -> item.name().equals("Reading"))
                .findFirst().orElseThrow().id();
        space.folders.remove(prefix + "inner");
        space.folders.move(prefix + "nested-pin", folder);
        var sent = DesktopLayoutSync.capture(store, "one");
        var plan = DesktopLayoutSync.plan(sent, baseline, server);
        String echoed = apply(server, plan);
        var applied = index(echoed);
        assertTrue(applied.get("inner").getBoolean("deleted"));
        assertEquals(folder, applied.get("nested-pin").getJSONObject("data").getString("folderId"));
        assertEquals("outer", applied.get(folder).getJSONObject("data").getString("parentFolderId"));
        assertEquals("[\"nested-pin\"]", applied.get(folder).getJSONObject("data").getJSONArray("children").toString());
        assertEquals(new JSONArray().put("live").put(folder).toString(),
                applied.get("outer").getJSONObject("data").getJSONArray("children").toString());

        DesktopSpaces.merge(store, echoed, "one", DesktopLayoutSync.syncedIds(sent, echoed));
        assertEquals(List.of(prefix + "nested-pin"), store.active.folders.children(store.active.pins).get(folder));
    }

    @Test public void keepsFolderIfDesktopConcurrentlyAddsChild() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("folderConflict", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        var server = folderSnapshot();
        String snapshot = new JSONArray(server.values()).toString();
        DesktopSpaces.merge(store, snapshot, "one");
        var baseline = DesktopLayoutSync.baseline(DesktopLayoutSync.capture(store, "one"), snapshot);
        store.active.folders.remove(DesktopSpaces.prefix("one") + "inner");
        server.put("remote-pin", pinned("remote-pin", "inner"));
        server.get("inner").getJSONObject("data").getJSONArray("children").put("remote-pin");
        var plan = DesktopLayoutSync.plan(DesktopLayoutSync.capture(store, "one"), baseline, server);
        var applied = index(apply(server, plan));
        assertFalse(applied.get("inner").optBoolean("deleted"));
        assertEquals("outer", applied.get("nested-pin").getJSONObject("data").getString("folderId"));
        assertEquals("inner", applied.get("remote-pin").getJSONObject("data").getString("folderId"));
        assertEquals("[\"inner\",\"nested-pin\",\"live\"]",
                applied.get("outer").getJSONObject("data").getJSONArray("children").toString());
    }

    private static Map<String, JSONObject> folderSnapshot() throws Exception {
        var server = index(DESKTOP);
        server.get("p").getJSONObject("data").put("children", new JSONArray().put("root-pin").put("outer"));
        server.put("outer", folder("outer", JSONObject.NULL, new JSONArray().put("inner").put("live"), JSONObject.NULL));
        server.put("inner", folder("inner", "outer", new JSONArray().put("nested-pin"), JSONObject.NULL));
        server.put("live", folder("live", "outer", new JSONArray(), new JSONObject().put("type", "rss")));
        server.put("root-pin", pinned("root-pin", JSONObject.NULL));
        server.put("nested-pin", pinned("nested-pin", "inner"));
        return server;
    }

    @Test public void liveFolderSourcesRoundTripWithoutPublishingGeneratedTabs() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("liveFolderSync", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        store.syncSpaceTabs(true);
        var server = folderSnapshot();
        var config = LiveFolders.rssConfig("https://news.test/rss");
        config.getJSONObject("state").put("lastFetched", 123).put("lastErrorId", "device-only");
        server.get("live").getJSONObject("data").put("live", config);
        String downloaded = new JSONArray(server.values()).toString();
        DesktopSpaces.merge(store, downloaded, "one");
        store = new WorkspaceStore(prefs);
        String localId = "desktop:one:live";
        assertEquals(config.toString(), store.active.folders.folders.get(localId).live().toString());
        var captured = DesktopLayoutSync.capture(store, "one");
        var source = captured.records().get("live").getJSONObject("data").getJSONObject("live").getJSONObject("state");
        assertFalse(source.has("lastFetched"));
        assertFalse(source.has("lastErrorId"));
        assertTrue(DesktopLayoutSync.plan(captured, DesktopLayoutSync.baseline(captured, downloaded), server).writes().isEmpty());
        var baseline = DesktopLayoutSync.baseline(captured, downloaded);
        store.active.folders.folders.get(localId).live().getJSONObject("state").put("maxItems", 25);
        var plan = DesktopLayoutSync.plan(DesktopLayoutSync.capture(store, "one"), baseline, server);
        var written = plan.writes().stream().filter(record -> "live".equals(record.optString("id"))).findFirst().orElseThrow();
        assertEquals(25, written.getJSONObject("data").getJSONObject("live").getJSONObject("state").getInt("maxItems"));

        String generated = LiveFolders.itemId(localId, "article-one");
        store.active.pages.add(new WorkspaceStore.Shortcut(generated, "Article", "https://news.test/article",
                store.active.containerId));
        captured = DesktopLayoutSync.capture(store, "one");
        assertFalse(captured.records().containsKey(generated));
        assertFalse(captured.json().toString().contains(generated));
        store.active.pages.set(0, new WorkspaceStore.Shortcut("kept-article", "Article", "https://news.test/article",
                store.active.containerId));
        assertTrue(DesktopLayoutSync.capture(store, "one").records().containsKey("kept-article"));
    }

    @Test public void liveFolderEditsPreserveConcurrentDesktopSourceChangesAndUnknownProviders() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("liveFolderConflict", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        var server = folderSnapshot();
        var config = LiveFolders.rssConfig("https://news.test/rss");
        server.get("live").getJSONObject("data").put("live", config);
        String downloaded = new JSONArray(server.values()).toString();
        DesktopSpaces.merge(store, downloaded, "one");
        var captured = DesktopLayoutSync.capture(store, "one");
        var baseline = DesktopLayoutSync.baseline(captured, downloaded);
        var folder = store.active.folders.folders.get("desktop:one:live");
        var edited = new JSONObject(folder.live().toString());
        edited.getJSONObject("state").put("maxItems", 25);
        store.active.folders.folders.put(folder.id(), new TabFolders.Folder(folder.id(), "Reading", folder.icon(), edited));
        var plan = DesktopLayoutSync.plan(DesktopLayoutSync.capture(store, "one"), baseline, server);
        var result = index(apply(server, plan)).get("live").getJSONObject("data");
        assertEquals(25, result.getJSONObject("live").getJSONObject("state").getInt("maxItems"));
        assertEquals("Reading", result.getString("name"));

        server.get("live").getJSONObject("data").getJSONObject("live").getJSONObject("state").put("maxItems", 50);
        plan = DesktopLayoutSync.plan(DesktopLayoutSync.capture(store, "one"), baseline, server);
        result = index(apply(server, plan)).get("live").getJSONObject("data");
        assertEquals(50, result.getJSONObject("live").getJSONObject("state").getInt("maxItems"));
        assertEquals("Reading", result.getString("name"));

        var unknown = new JSONObject().put("type", "future-provider")
                .put("state", new JSONObject().put("custom", "preserve me"));
        server.get("live").getJSONObject("data").put("live", unknown);
        downloaded = new JSONArray(server.values()).toString();
        DesktopSpaces.merge(store, downloaded, "one");
        store = new WorkspaceStore(prefs);
        assertEquals(unknown.toString(), store.active.folders.folders.get(folder.id()).live().toString());
        captured = DesktopLayoutSync.capture(store, "one");
        assertTrue(DesktopLayoutSync.plan(captured, DesktopLayoutSync.baseline(captured, downloaded), server).writes().isEmpty());
    }

    @Test public void deletingLiveFolderDoesNotEraseConcurrentDesktopSourceEdits() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("liveFolderDeleteConflict", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        var server = folderSnapshot();
        server.get("live").getJSONObject("data").put("live", LiveFolders.rssConfig("https://news.test/feed"));
        String downloaded = new JSONArray(server.values()).toString();
        DesktopSpaces.merge(store, downloaded, "one");
        var baseline = DesktopLayoutSync.baseline(DesktopLayoutSync.capture(store, "one"), downloaded);
        store.active.folders.remove("desktop:one:live");
        server.get("live").getJSONObject("data").getJSONObject("live").getJSONObject("state")
                .put("url", "https://news.test/new-feed");
        var plan = DesktopLayoutSync.plan(DesktopLayoutSync.capture(store, "one"), baseline, server);
        var result = index(apply(server, plan)).get("live");
        assertFalse(result.optBoolean("deleted"));
        assertEquals("https://news.test/new-feed",
                result.getJSONObject("data").getJSONObject("live").getJSONObject("state").getString("url"));
        assertTrue(server.get("outer").getJSONObject("data").getJSONArray("children").toString().contains("live"));
    }

    private static JSONObject folder(String id, Object parent, JSONArray children, Object live) throws Exception {
        return new JSONObject().put("id", id).put("kind", "folder").put("data", new JSONObject()
                .put("folderId", id).put("name", id).put("workspaceUuid", "p").put("parentFolderId", parent)
                .put("live", live).put("children", children).put("icon", JSONObject.NULL));
    }

    private static JSONObject pinned(String id, Object folder) throws Exception {
        return new JSONObject().put("id", id).put("kind", "tab").put("data", new JSONObject()
                .put("tabId", id).put("title", id).put("url", "https://" + id + ".example.org")
                .put("pinned", true).put("essential", false).put("containerGuid", "builtin-2")
                .put("workspaceUuid", "p").put("folderId", folder));
    }

    @Test public void phoneThemeEditsPreserveConcurrentDesktopSettings() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("spaceThemeSync", Context.MODE_PRIVATE);
        WorkspaceStore store = new WorkspaceStore(prefs);
        DesktopSpaces.merge(store, DESKTOP, "one");
        var captured = DesktopLayoutSync.capture(store, "one");
        var baseline = DesktopLayoutSync.baseline(captured, DESKTOP);
        var server = index(DESKTOP);
        var remoteTheme = server.get("p").getJSONObject("data").getJSONObject("theme");
        remoteTheme.put("opacity", .8).put("desktopOnly", true);
        remoteTheme.put("gradientColors", new JSONArray().put(new JSONObject().put("c", "#24C78980")));

        SpaceTheme.apply(store.active, null, new SpaceTexture("denim", .625f));
        store.save();
        store = new WorkspaceStore(prefs);
        assertEquals(new SpaceTexture("denim", .625f), store.active.texture);
        var edited = DesktopLayoutSync.capture(store, "one");
        assertFalse(captured.matches(edited));
        var plan = DesktopLayoutSync.plan(edited, baseline, server);
        var echoed = apply(server, plan);
        var uploaded = index(echoed).get("p").getJSONObject("data").getJSONObject("theme");
        assertEquals(remoteTheme.getJSONArray("gradientColors").toString(), uploaded.getJSONArray("gradientColors").toString());
        assertEquals(.8, uploaded.getDouble("opacity"), 0);
        assertTrue(uploaded.getBoolean("desktopOnly"));
        assertEquals("denim", uploaded.getString("textureType"));
        assertEquals(.625, uploaded.getDouble("texture"), 0);
        DesktopSpaces.merge(store, echoed, "one");
        assertArrayEquals(new int[]{0xff24c789}, store.active.gradient);
        assertEquals(new SpaceTexture("denim", .625f), store.active.texture);

        baseline = DesktopLayoutSync.baseline(DesktopLayoutSync.capture(store, "one"), echoed);
        server = index(echoed);
        server.get("p").getJSONObject("data").getJSONObject("theme").put("textureType", "sand");
        int[] colors = {0xff31aa68, 0xffccb164, 0xff756ac1};
        SpaceTheme.apply(store.active, colors, null);
        plan = DesktopLayoutSync.plan(DesktopLayoutSync.capture(store, "one"), baseline, server);
        echoed = apply(server, plan);
        uploaded = index(echoed).get("p").getJSONObject("data").getJSONObject("theme");
        assertEquals("sand", uploaded.getString("textureType"));
        assertEquals("explicit-lightness", uploaded.getJSONArray("gradientColors").getJSONObject(0).getString("type"));
        DesktopSpaces.merge(store, echoed, "one");
        assertArrayEquals(colors, store.active.gradient);
        assertEquals(new SpaceTexture("sand", .625f), store.active.texture);
        edited = DesktopLayoutSync.capture(store, "one");
        baseline = DesktopLayoutSync.baseline(edited, echoed);
        assertTrue(DesktopLayoutSync.plan(edited, baseline, index(echoed)).writes().isEmpty());
    }

    @Test public void textureEditWithLegacyBaselineKeepsDesktopColors() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("legacyStyleSync", Context.MODE_PRIVATE);
        WorkspaceStore store = new WorkspaceStore(prefs);
        DesktopSpaces.merge(store, DESKTOP, "one");
        var space = store.active;
        space.theme = null; // Earlier versions stored only the local rendering fields.
        var baseline = DesktopLayoutSync.baseline(DesktopLayoutSync.capture(store, "one"), DESKTOP);
        SpaceTheme.apply(space, null, new SpaceTexture("sand", .5f));
        var server = index(DESKTOP);
        var plan = DesktopLayoutSync.plan(DesktopLayoutSync.capture(store, "one"), baseline, server);
        assertEquals(1, plan.writes().size());
        var theme = plan.writes().get(0).getJSONObject("data").getJSONObject("theme");
        assertArrayEquals(space.gradient, DesktopSpaces.gradient(theme));
        assertEquals("sand", theme.getString("textureType"));
    }

    @Test public void concurrentDesktopMoveKeepsThePinInItsNewSpace() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("concurrentMove", Context.MODE_PRIVATE);
        WorkspaceStore store = new WorkspaceStore(prefs);
        var server = index(DESKTOP);
        var firstSpace = server.get("p").getJSONObject("data");
        var secondSpace = server.get("w").getJSONObject("data");
        var tab = new JSONObject(server.get("t").toString()).put("id", "moving");
        tab.getJSONObject("data").put("tabId", "moving").put("pinned", true).put("essential", false)
                .put("workspaceUuid", "p");
        server.put("moving", tab);
        firstSpace.put("children", new JSONArray().put("moving"));
        String downloaded = new JSONArray(server.values()).toString();
        DesktopSpaces.merge(store, downloaded, "one");
        var baseline = DesktopLayoutSync.baseline(DesktopLayoutSync.capture(store, "one"), downloaded);

        tab.getJSONObject("data").put("workspaceUuid", "w");
        firstSpace.put("children", new JSONArray());
        secondSpace.put("children", new JSONArray().put("moving"));
        var pin = new WorkspaceStore.Shortcut("New", "https://example.net", store.active.containerId);
        store.active.pins.add(pin);
        var plan = DesktopLayoutSync.plan(DesktopLayoutSync.capture(store, "one"), baseline, server);
        var updated = index(apply(server, plan));
        assertEquals("w", updated.get("moving").getJSONObject("data").getString("workspaceUuid"));
        assertEquals(new JSONArray().put(pin.id()).toString(),
                updated.get("p").getJSONObject("data").getJSONArray("children").toString());
    }

    @Test public void desktopDeletionRemovesTheSyncedSpaceButKeepsItsOpenPages() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("remoteDeletion", Context.MODE_PRIVATE);
        WorkspaceStore store = new WorkspaceStore(prefs);
        DesktopSpaces.merge(store, DESKTOP, "one");
        store.active = store.spaces.get(1);
        store.active.pages.add(new WorkspaceStore.Shortcut("Open tab", "https://example.net", "desktop:one:other"));
        var server = index(DESKTOP);
        server.remove("w");
        server.remove("other");
        server.get("layout").getJSONObject("data").put("spaces", new JSONArray().put("p"));
        DesktopSpaces.merge(store, new JSONArray(server.values()).toString(), "one");

        assertEquals(1, store.spaces.size());
        assertEquals("desktop:one:p", store.active.id);
        assertEquals("desktop:one:other", store.active.pages.get(0).containerId());
        assertEquals("desktop:one:other", store.container("desktop:one:other").id());
    }

    @Test public void ordinaryTabsSyncByDefaultAndKeepTheirSpaceContainerAndOrderAcrossRestarts() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("ordinaryTabs", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        var server = ordinarySnapshot();
        String raw = new JSONArray(server.values()).toString();
        assertTrue(store.syncSpaceTabs());
        DesktopSpaces.merge(store, raw, "one");
        store = new WorkspaceStore(prefs);
        assertTrue(store.syncSpaceTabs());
        assertEquals(List.of("desktop:one:second", "desktop:one:first"),
                store.active.pages.stream().map(WorkspaceStore.Shortcut::id).collect(java.util.stream.Collectors.toList()));
        assertEquals("desktop:one:other", store.active.pages.get(1).containerId());
        assertTrue(store.active.pins.isEmpty());
        var captured = DesktopLayoutSync.capture(store, "one");
        assertFalse(captured.records().get("first").getJSONObject("data").getBoolean("pinned"));
        assertEquals("p", captured.records().get("first").getJSONObject("data").getString("workspaceUuid"));
        assertTrue(DesktopLayoutSync.plan(captured, DesktopLayoutSync.baseline(captured, raw), server).writes().isEmpty());
    }

    @Test public void localOrdinaryTabPublishesOnceWithoutDuplicatingLivePinsOrEssentials() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("publishOrdinary", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        store.syncSpaceTabs(true);
        DesktopSpaces.merge(store, DESKTOP, "one");
        var pin = new WorkspaceStore.Shortcut("pin", "Pin", "https://pin.example.org", store.active.containerId);
        store.active.pins.add(pin);
        store.active.pages.add(new WorkspaceStore.Shortcut(pin.id(), "Navigated", "https://pin.example.org/next", pin.containerId()));
        var essential = store.essentialsFor(store.active.containerId).get(0);
        store.active.pages.add(new WorkspaceStore.Shortcut(essential.id(), "Mail", "https://example.org/mail", essential.containerId()));
        var ordinary = new WorkspaceStore.Shortcut("Phone", "https://phone.example.org", store.active.containerId);
        store.active.pages.add(ordinary);
        var server = index(DESKTOP);
        var sent = DesktopLayoutSync.capture(store, "one");
        assertTrue(sent.records().get("pin").getJSONObject("data").getBoolean("pinned"));
        assertEquals(pin.url(), sent.records().get("pin").getJSONObject("data").getString("url"));
        assertEquals(essential.url(), sent.records().get("t").getJSONObject("data").getString("url"));
        assertFalse(sent.records().get(ordinary.id()).getJSONObject("data").getBoolean("pinned"));
        String echoed = apply(server, DesktopLayoutSync.plan(sent, new JSONArray(), server));
        var aliases = DesktopLayoutSync.syncedIds(sent, echoed);
        DesktopSpaces.merge(store, echoed, "one", aliases);
        var captured = DesktopLayoutSync.capture(store, "one");
        var baseline = DesktopLayoutSync.baseline(captured, echoed);
        store.acknowledgeDesktop("one", baseline, aliases.values());
        assertEquals(3, store.active.pages.size());
        assertEquals(1, store.active.pages.stream().filter(page -> page.id().equals(ordinary.id())).count());
        assertTrue(DesktopLayoutSync.plan(DesktopLayoutSync.capture(store, "one"), baseline, index(echoed)).writes().isEmpty());
        assertFalse(DesktopLayoutSync.capture(store, "another-account").records().containsKey(ordinary.id()));
    }

    @Test public void deletingSyncedSpaceRemovesUnchangedPinsAndFoldersOnDesktop() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("deleteSyncedSpace", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        var server = index(DESKTOP);
        server.get("p").getJSONObject("data").getJSONArray("children").put("folder");
        server.put("folder", folder("folder", JSONObject.NULL, new JSONArray(), JSONObject.NULL));
        server.put("pin", pinned("pin", JSONObject.NULL));
        server.get("p").getJSONObject("data").getJSONArray("children").put("pin");
        String downloaded = new JSONArray(server.values()).toString();
        DesktopSpaces.merge(store, downloaded, "one");
        var baseline = DesktopLayoutSync.baseline(DesktopLayoutSync.capture(store, "one"), downloaded);

        WorkspaceStore.Space personal = store.spaces.stream()
                .filter(space -> "desktop:one:p".equals(space.id)).findFirst().orElseThrow();
        assertTrue(store.removeSpace(personal));

        var plan = DesktopLayoutSync.plan(DesktopLayoutSync.capture(store, "one"), baseline, server);
        var deleted = new java.util.HashSet<String>();
        for (JSONObject write : plan.writes()) if (write.optBoolean("deleted")) deleted.add(write.getString("id"));
        assertTrue(deleted.contains("p"));
        assertTrue(deleted.contains("pin"));
        assertTrue(deleted.contains("folder"));
        assertFalse(deleted.contains("t"));
    }

    @Test public void deletingSpaceKeepsConcurrentDesktopChangesAndItsLayoutPosition() throws Exception {
        for (String change : List.of("rename", "navigate", "new-tab", "folder-source", "split")) {
            var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("spaceDeleteConflict." + change,
                    Context.MODE_PRIVATE);
            var store = new WorkspaceStore(prefs);
            var server = index(DESKTOP);
            server.get("p").getJSONObject("data").getJSONArray("children").put("pin").put("live");
            server.put("pin", pinned("pin", JSONObject.NULL));
            server.put("live", folder("live", JSONObject.NULL, new JSONArray(),
                    LiveFolders.rssConfig("https://news.test/feed")));
            String downloaded = new JSONArray(server.values()).toString();
            DesktopSpaces.merge(store, downloaded, "one");
            var baseline = DesktopLayoutSync.baseline(DesktopLayoutSync.capture(store, "one"), downloaded);
            assertTrue(store.removeSpace(store.active));
            switch (change) {
                case "rename" -> server.get("p").getJSONObject("data").put("name", "Renamed on desktop");
                case "navigate" -> server.get("pin").getJSONObject("data").put("url", "https://pin.example.org/new");
                case "new-tab" -> {
                    server.put("added", pinned("added", JSONObject.NULL));
                    server.get("p").getJSONObject("data").getJSONArray("children").put("added");
                }
                case "folder-source" -> server.get("live").getJSONObject("data").getJSONObject("live")
                        .getJSONObject("state").put("url", "https://news.test/new-feed");
                case "split" -> {
                    server.put("split", new JSONObject().put("id", "split").put("kind", "split")
                            .put("data", new JSONObject().put("workspaceUuid", "p")
                                    .put("tabs", new JSONArray().put("pin"))));
                    server.get("p").getJSONObject("data").getJSONArray("children").put("split");
                }
            }
            var result = index(apply(server,
                    DesktopLayoutSync.plan(DesktopLayoutSync.capture(store, "one"), baseline, server)));
            assertFalse(change, result.get("p").optBoolean("deleted"));
            assertFalse(change, result.get("pin").optBoolean("deleted"));
            assertFalse(change, result.get("live").optBoolean("deleted"));
            assertTrue(change, result.get("layout").getJSONObject("data").getJSONArray("spaces").toString().contains("\"p\""));
        }
    }

    @Test public void deletingSpaceDoesNotEraseUnsyncedDesktopOrdinaryTabs() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("spaceDeleteUnsyncedTabs", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        store.syncSpaceTabs(false);
        var server = ordinarySnapshot();
        String downloaded = new JSONArray(server.values()).toString();
        DesktopSpaces.merge(store, downloaded, "one");
        var baseline = DesktopLayoutSync.baseline(DesktopLayoutSync.capture(store, "one"), downloaded);
        assertTrue(store.removeSpace(store.active));
        var result = index(apply(server,
                DesktopLayoutSync.plan(DesktopLayoutSync.capture(store, "one"), baseline, server)));
        assertFalse(result.get("p").optBoolean("deleted"));
        assertFalse(result.get("first").optBoolean("deleted"));
        assertTrue(result.get("layout").getJSONObject("data").getJSONArray("spaces").toString().contains("\"p\""));
    }

    @Test public void deletingUnusedSyncedContainerPublishesTombstoneUnlessDesktopStillUsesIt() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("deleteSyncedContainer", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        var container = new WorkspaceStore.Container("desktop:one:custom", "Custom", "", "");
        store.containers.add(container);
        var remoteContainer = new JSONObject().put("id", "custom").put("kind", "container")
                .put("data", new JSONObject().put("name", "Custom").put("icon", "").put("color", ""));
        var remote = new LinkedHashMap<String, JSONObject>();
        remote.put("custom", remoteContainer);
        var remoteLayout = new JSONObject().put("id", "layout").put("kind", "layout")
                .put("data", new JSONObject().put("spaces", new JSONArray()).put("essentials", new JSONObject()));
        remote.put("layout", remoteLayout);
        var baseline = DesktopLayoutSync.baseline(DesktopLayoutSync.capture(store, "one"),
                new JSONArray().put(remoteContainer).put(remoteLayout).toString());

        assertTrue(store.removeContainer(container.id()));
        var plan = DesktopLayoutSync.plan(DesktopLayoutSync.capture(store, "one"), baseline, remote);
        assertTrue(plan.writes().stream().anyMatch(item -> "custom".equals(item.optString("id"))
                && item.optBoolean("deleted")));

        remote.put("new-space", new JSONObject().put("id", "new-space").put("kind", "space")
                .put("data", new JSONObject().put("containerGuid", "custom")));
        plan = DesktopLayoutSync.plan(DesktopLayoutSync.capture(store, "one"), baseline, remote);
        assertFalse(plan.writes().stream().anyMatch(item -> "custom".equals(item.optString("id"))
                && item.optBoolean("deleted")));
    }

    @Test public void normalTabMovesAndClosesSyncWithoutOverwritingConcurrentDesktopMoves() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("ordinaryMove", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        store.syncSpaceTabs(true);
        var server = ordinarySnapshot();
        String raw = new JSONArray(server.values()).toString();
        DesktopSpaces.merge(store, raw, "one");
        var baseline = DesktopLayoutSync.baseline(DesktopLayoutSync.capture(store, "one"), raw);
        var source = store.active;
        var target = store.spaces.get(1);
        var first = source.pages.get(1);
        store.moveTab(source, target, first);
        source.pages.clear();
        String echoed = apply(server, DesktopLayoutSync.plan(DesktopLayoutSync.capture(store, "one"), baseline, server));
        var applied = index(echoed);
        assertEquals("w", applied.get("first").getJSONObject("data").getString("workspaceUuid"));
        assertEquals("[\"first\"]", applied.get("w").getJSONObject("data").getJSONArray("children").toString());
        assertEquals("[]", applied.get("p").getJSONObject("data").getJSONArray("children").toString());
        assertTrue(applied.get("second").getBoolean("deleted"));

        server = ordinarySnapshot();
        server.get("first").getJSONObject("data").put("workspaceUuid", "w");
        var plan = DesktopLayoutSync.plan(DesktopLayoutSync.capture(store, "one"), baseline, server);
        assertTrue(plan.writes().stream().noneMatch(item -> "first".equals(item.optString("id"))));
    }

    @Test public void incomingOrdinaryNavigationMoveAndDeletionReconcilePagesAndState() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("ordinaryIncoming", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        store.syncSpaceTabs(true);
        var server = ordinarySnapshot();
        DesktopSpaces.merge(store, new JSONArray(server.values()).toString(), "one");
        var source = store.active;
        source.selected = 1;
        source.tabStates.put("desktop:one:first", "saved history");
        source.unloadedTabs.add("desktop:one:first");
        source.tabStates.put("desktop:one:second", "outdated history");
        var local = new WorkspaceStore.Shortcut("Local", "https://local.example.org", source.containerId);
        source.pages.add(local);

        server.get("first").getJSONObject("data").put("workspaceUuid", "w");
        server.get("second").getJSONObject("data").put("url", "https://second.example.org/new");
        DesktopSpaces.merge(store, new JSONArray(server.values()).toString(), "one");
        assertEquals("saved history", store.spaces.get(1).tabStates.get("desktop:one:first"));
        assertTrue(store.spaces.get(1).unloadedTabs.contains("desktop:one:first"));
        assertFalse(source.unloadedTabs.contains("desktop:one:first"));
        assertNull(source.tabStates.get("desktop:one:first"));
        assertNull(source.tabStates.get("desktop:one:second"));
        assertEquals("https://second.example.org/new", source.pages.get(0).url());
        assertTrue(source.pages.contains(local));

        server.put("second", new JSONObject().put("id", "second").put("deleted", true));
        DesktopSpaces.merge(store, new JSONArray(server.values()).toString(), "one");
        assertEquals(List.of(local), source.pages);
        assertEquals(1, store.spaces.get(1).pages.size());
        assertEquals(1, new WorkspaceStore(prefs).spaces.get(1).pages.size());
    }

    @Test public void closingTabsWithCustomOrFallbackTitlesReachesOtherDevice() throws Exception {
        var app = RuntimeEnvironment.getApplication();
        var phone = new WorkspaceStore(app.getSharedPreferences("closePhone", Context.MODE_PRIVATE));
        var tablet = new WorkspaceStore(app.getSharedPreferences("closeTablet", Context.MODE_PRIVATE));
        var server = ordinarySnapshot();
        server.get("first").getJSONObject("data").put("staticLabel", "Custom label");
        server.get("second").getJSONObject("data").put("title", "");
        String raw = new JSONArray(server.values()).toString();
        DesktopSpaces.merge(phone, raw, "one");
        DesktopSpaces.merge(tablet, raw, "one");
        assertEquals(2, tablet.active.pages.size());
        var baseline = DesktopLayoutSync.baseline(DesktopLayoutSync.capture(phone, "one"), raw);
        phone.active.pages.clear();
        String updated = apply(server, DesktopLayoutSync.plan(DesktopLayoutSync.capture(phone, "one"), baseline, server));
        DesktopSpaces.merge(tablet, updated, "one");
        assertTrue(tablet.active.pages.isEmpty());
    }

    @Test public void foregroundSyncKeepsRemainingIntervalAcrossShortBackgroundTrips() {
        assertEquals(180_000L, BrowserActivity.syncDelay(false, 120_000L));
        assertEquals(1500L, BrowserActivity.syncDelay(false, 310_000L));
        assertEquals(1500L, BrowserActivity.syncDelay(true, 1000L));
    }

    @Test public void closingOrdinaryTabDoesNotDeleteConcurrentDesktopNavigation() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("ordinaryCloseConflict", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        store.syncSpaceTabs(true);
        var server = ordinarySnapshot();
        String downloaded = new JSONArray(server.values()).toString();
        DesktopSpaces.merge(store, downloaded, "one");
        var baseline = DesktopLayoutSync.baseline(DesktopLayoutSync.capture(store, "one"), downloaded);
        store.active.pages.removeIf(page -> page.id().equals("desktop:one:first"));
        server.get("first").getJSONObject("data").put("url", "https://first.example.org/new")
                .put("title", "Navigated on desktop");
        var plan = DesktopLayoutSync.plan(DesktopLayoutSync.capture(store, "one"), baseline, server);
        var result = index(apply(server, plan));
        assertFalse(result.get("first").optBoolean("deleted"));
        assertEquals("https://first.example.org/new", result.get("first").getJSONObject("data").getString("url"));
        assertTrue(result.get("p").getJSONObject("data").getJSONArray("children").toString().contains("first"));
    }

    @Test public void pausingOrdinarySyncDoesNotDeleteRemoteTabsOrTheirSidebarPositions() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("pauseOrdinary", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        store.syncSpaceTabs(true);
        var server = ordinarySnapshot();
        String raw = new JSONArray(server.values()).toString();
        DesktopSpaces.merge(store, raw, "one");
        var baseline = DesktopLayoutSync.baseline(DesktopLayoutSync.capture(store, "one"), raw);
        store.syncSpaceTabs(false);
        var plan = DesktopLayoutSync.plan(DesktopLayoutSync.capture(store, "one"), baseline, server);
        assertTrue(plan.writes().isEmpty());
        DesktopSpaces.merge(store, raw, "one");
        assertEquals(2, store.active.pages.size());
    }

    @Test public void ordinaryTabFolderMembershipSurvivesPersistenceAndReordering() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("ordinaryFolder", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        store.syncSpaceTabs(true);
        var server = ordinarySnapshot();
        server.put("folder", folder("folder", JSONObject.NULL, new JSONArray().put("first"), JSONObject.NULL));
        server.get("first").getJSONObject("data").put("folderId", "folder");
        server.get("p").getJSONObject("data").put("children", new JSONArray().put("second").put("folder"));
        String raw = new JSONArray(server.values()).toString();
        DesktopSpaces.merge(store, raw, "one");
        store = new WorkspaceStore(prefs);
        assertEquals("desktop:one:folder", store.active.folders.parent("desktop:one:first"));
        var captured = DesktopLayoutSync.capture(store, "one");
        assertEquals("[\"first\"]", captured.records().get("folder").getJSONObject("data").getJSONArray("children").toString());
        assertTrue(DesktopLayoutSync.plan(captured, DesktopLayoutSync.baseline(captured, raw), server).writes().isEmpty());
    }

    @Test public void ordinaryTabReorderingUpdatesTheRemoteSidebarWithoutMovingPins() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("ordinaryOrder", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        store.syncSpaceTabs(true);
        var server = ordinarySnapshot();
        server.put("root-pin", pinned("root-pin", JSONObject.NULL));
        server.get("p").getJSONObject("data").put("children", new JSONArray().put("root-pin").put("second").put("first"));
        String raw = new JSONArray(server.values()).toString();
        DesktopSpaces.merge(store, raw, "one");
        var baseline = DesktopLayoutSync.baseline(DesktopLayoutSync.capture(store, "one"), raw);
        store.active.folders.moveBefore("desktop:one:first", "desktop:one:second", store.sidebarTabs(store.active));
        var plan = DesktopLayoutSync.plan(DesktopLayoutSync.capture(store, "one"), baseline, server);
        var echoed = index(apply(server, plan));
        assertEquals("[\"root-pin\",\"first\",\"second\"]",
                echoed.get("p").getJSONObject("data").getJSONArray("children").toString());
        assertEquals(1, store.active.pins.size());
    }

    @Test public void livePinFollowsRemoteSpaceMovesWithoutLosingItsNavigatedUrlOrHistory() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("livePinMove", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        store.syncSpaceTabs(false);
        var server = ordinarySnapshot();
        server.get("first").getJSONObject("data").put("pinned", true);
        String raw = new JSONArray(server.values()).toString();
        DesktopSpaces.merge(store, raw, "one");
        String id = "desktop:one:first";
        var live = new WorkspaceStore.Shortcut(id, "Navigated", "https://first.example.org/next", "desktop:one:other");
        store.active.pages.add(live);
        store.active.tabStates.put(id, "navigation history");
        server.get("first").getJSONObject("data").put("workspaceUuid", "w");
        DesktopSpaces.merge(store, new JSONArray(server.values()).toString(), "one");
        assertTrue(store.active.pages.isEmpty());
        assertEquals(List.of(live), store.spaces.get(1).pages);
        assertEquals("navigation history", store.spaces.get(1).tabStates.get(id));
        assertEquals("https://first.example.org", store.spaces.get(1).pins.get(0).url());
    }

    @Test public void defaultSpaceWithAnOrdinaryTabIsNotTreatedAsAnUnusedStarter() throws Exception {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("ordinaryDefault", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        store.syncSpaceTabs(true);
        var page = new WorkspaceStore.Shortcut("Phone", "https://phone.example.org", store.active.containerId);
        store.active.pages.add(page);
        var captured = DesktopLayoutSync.capture(store, "one");
        assertTrue(captured.records().containsKey(store.active.id));
        assertTrue(captured.records().containsKey(page.id()));
    }

    private static Map<String, JSONObject> ordinarySnapshot() throws Exception {
        var server = index(DESKTOP);
        server.put("first", pinned("first", JSONObject.NULL));
        server.put("second", pinned("second", JSONObject.NULL));
        server.get("first").getJSONObject("data").put("pinned", false).put("containerGuid", "other");
        server.get("second").getJSONObject("data").put("pinned", false);
        server.get("p").getJSONObject("data").put("children", new JSONArray().put("second").put("first"));
        return server;
    }

    private static WorkspaceStore oldStarterLayout(SharedPreferences prefs) {
        prefs.edit().putString("layout", """
                {"containers":[{"id":"personal","name":"Personal"},{"id":"work","name":"Work"}],
                 "spaces":[{"id":"personal-space","name":"Personal","container":"personal","essentials":[
                    {"title":"Gmail","url":"https://mail.google.com/","container":"personal"},
                    {"title":"YouTube","url":"https://www.youtube.com/","container":"personal"},
                    {"title":"GitHub","url":"https://github.com/","container":"personal"},
                    {"title":"Calendar","url":"https://calendar.google.com/","container":"personal"}]},
                 {"id":"work-space","name":"Work","container":"work"}],
                 "starterIds":["personal-space","work-space"]}
                """).apply();
        return new WorkspaceStore(prefs);
    }

    private static Map<String, JSONObject> index(String raw) throws Exception {
        var records = new JSONArray(raw);
        Map<String, JSONObject> result = new LinkedHashMap<>();
        for (int i = 0; i < records.length(); i++) {
            JSONObject item = records.getJSONObject(i);
            result.put(item.getString("id"), item);
        }
        return result;
    }

    private static String apply(Map<String, JSONObject> records, DesktopLayoutSync.Plan plan) throws Exception {
        for (JSONObject write : plan.writes()) records.put(write.getString("id"), write);
        return new JSONArray(records.values()).toString();
    }
}
