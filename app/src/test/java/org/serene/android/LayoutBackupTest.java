package org.serene.android;

import static org.junit.Assert.*;
import static org.serene.android.WorkspaceStore.*;

import android.content.Context;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, application = android.app.Application.class)
public class LayoutBackupTest {
    private final Context context = RuntimeEnvironment.getApplication();
    private final BrowserPreferences prefs = new BrowserPreferences(context);

    @Test public void folderLongPressRestoresGloballyAndDefaultsOnForOlderBackups() throws Exception {
        prefs.enable("folderLongPress", false);
        byte[] file = LayoutBackup.export(store("folders"), prefs, new HardwareShortcuts(), false);
        prefs.enable("folderLongPress", true);
        LayoutBackup.read(new ByteArrayInputStream(file)).applySettings(prefs);
        assertFalse(prefs.enabled("folderLongPress", true));

        JSONObject legacy = new JSONObject(new String(file, StandardCharsets.UTF_8));
        legacy.getJSONObject("settings").remove("folderLongPress");
        LayoutBackup.read(new ByteArrayInputStream(legacy.toString().getBytes(StandardCharsets.UTF_8))).applySettings(prefs);
        assertTrue(prefs.enabled("folderLongPress", false));
    }

    @Test public void sidebarPositionIsIndependentAndOlderBackupsDefaultToTop() throws Exception {
        assertTrue(prefs.toolbarAtTop(true));
        assertFalse(prefs.toolbarAtTop(false));
        prefs.choose(BrowserPreferences.SIDEBAR_TOOLBAR, 1);
        prefs.choose("toolbar", 1);
        byte[] file = LayoutBackup.export(store("sidebar"), prefs, new HardwareShortcuts(), false);
        prefs.choose(BrowserPreferences.SIDEBAR_TOOLBAR, 0);
        LayoutBackup.read(new ByteArrayInputStream(file)).applySettings(prefs);
        assertFalse(prefs.toolbarAtTop(true));
        assertTrue(prefs.toolbarAtTop(false));

        JSONObject legacy = new JSONObject(new String(file, StandardCharsets.UTF_8));
        legacy.getJSONObject("settings").remove(BrowserPreferences.SIDEBAR_TOOLBAR);
        LayoutBackup.read(new ByteArrayInputStream(legacy.toString().getBytes(StandardCharsets.UTF_8))).applySettings(prefs);
        assertTrue(prefs.toolbarAtTop(true));
    }

    @Test public void replacesLayoutAndSettingsWithoutCarryingBrowsingData() throws Exception {
        WorkspaceStore source = store("source");
        Space space = source.active;
        space.name = "Work";
        String contextId = space.containerId;
        Shortcut pin = new Shortcut("PR", "https://github.com/example/project/pull/42", contextId);
        space.pins.add(pin);
        String folder = space.folders.add("Reviews", TabFolders.ROOT, space.pins, null);
        space.folders.move(pin.id(), folder);
        var first = new Shortcut("One", "https://example.com/one", contextId);
        var second = new Shortcut("Two", "https://example.com/two", contextId);
        var split = new SplitEssential(new TabSplit(first.id(), second.id(), "hsep").resize(.65f), first, second);
        space.splitEssentials.add(split);
        source.essentialsFor(contextId).add(new Shortcut("Home", "https://example.com", contextId));
        space.pages.add(new Shortcut("Open", "https://example.com/do-not-export", contextId));
        space.tabStates.put("tab1", "do-not-export-session");
        source.visited(new Shortcut("Visit", "https://example.com/do-not-export-history", contextId));
        source.routing.put(null, "github.com", SpaceRouting.Match.CONTAINS, space.id);
        source.searchShortcuts.put(null, "docs", "https://example.com/search?q=%s");
        prefs.choose("toolbar", 1);

        byte[] file = LayoutBackup.export(source, prefs, new HardwareShortcuts(), false);
        assertFalse(new String(file, StandardCharsets.UTF_8).contains("do-not-export"));

        var targetPrefs = context.getSharedPreferences("target", Context.MODE_PRIVATE);
        WorkspaceStore target = new WorkspaceStore(targetPrefs);
        Shortcut bookmark = new Shortcut("Keep", "https://example.org", target.active.containerId);
        target.bookmarks.add(bookmark);
        target.visited(bookmark);
        prefs.choose("toolbar", 0);

        JSONObject data = new JSONObject(new String(file, StandardCharsets.UTF_8));
        JSONObject settings = data.getJSONObject("settings");
        JSONObject appearance = settings.getJSONObject("spaceAppearance").getJSONObject(space.id);
        assertFalse(settings.getBoolean("art"));
        assertFalse(appearance.getBoolean("art"));
        settings.put("art", true);
        appearance.put("art", true);
        LayoutBackup.Import backup = LayoutBackup.read(
                new ByteArrayInputStream(data.toString().getBytes(StandardCharsets.UTF_8)));
        target.restoreBackupLayout(backup.layout());
        backup.applySettings(prefs);
        WorkspaceStore reopened = new WorkspaceStore(targetPrefs);
        assertEquals("Work", reopened.active.name);
        assertEquals(folder, reopened.active.folders.parent(pin.id()));
        assertEquals(split, reopened.active.splitEssentials.get(0));
        assertEquals("Home", reopened.essentialsFor(contextId).get(0).title());
        assertEquals(space.id, reopened.routing.destination(pin.url(), false, space.id::equals));
        assertEquals("https://example.com/search?q=android", reopened.searchShortcuts.resolve("docs android"));
        assertEquals(bookmark, reopened.bookmarks.get(0));
        assertEquals(bookmark, reopened.history.get(0));
        assertEquals(1, prefs.choice("toolbar"));
        assertFalse(prefs.enabled("art", false));
        assertFalse(prefs.enabled("art." + space.id, false));
    }

    @Test public void rejectsUnknownVersionsAndCyclicFolderLayoutsBeforeApplying() throws Exception {
        WorkspaceStore source = store("source");
        byte[] valid = LayoutBackup.export(source, prefs, new HardwareShortcuts(), false);
        JSONObject data = new JSONObject(new String(valid, StandardCharsets.UTF_8));
        data.put("version", 99);
        assertThrows(IOException.class, () -> LayoutBackup.read(encoded(data)));
        data.put("version", 1);
        var records = data.getJSONObject("layout").getJSONArray("records");
        for (int i = 0; i < records.length(); i++) {
            var record = records.getJSONObject(i);
            if (record.getString("kind").equals("space")) {
                record.getJSONArray("sidebar").put(new JSONObject().put("id", "folder")
                        .put("parent", "folder").put("name", "Loop"));
            }
        }
        assertThrows(JSONException.class, () -> LayoutBackup.read(encoded(data)));
    }

    private WorkspaceStore store(String name) {
        return new WorkspaceStore(context.getSharedPreferences(name, Context.MODE_PRIVATE));
    }

    private static ByteArrayInputStream encoded(JSONObject value) {
        return new ByteArrayInputStream(value.toString().getBytes(StandardCharsets.UTF_8));
    }
}
