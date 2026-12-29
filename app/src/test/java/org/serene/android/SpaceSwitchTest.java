package org.serene.android;

import static org.junit.Assert.*;

import android.widget.FrameLayout;
import android.widget.LinearLayout;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.serene.android.WorkspaceStore.Shortcut;

import java.util.ArrayList;
import java.util.HashMap;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class SpaceSwitchTest {
    @Test public void onlyReusesCompatibleDetachedWorkspaceHeaders() {
        var activity = Robolectric.buildActivity(BrowserActivity.class).get();
        activity.ui = new SereneChrome(activity);
        var space = new WorkspaceStore.Space("Test", WorkspaceStore.DEFAULT_CONTAINER_ID, 0);
        var workspace = activity.workspaceView;
        var header = header(workspace, space);
        assertSame(header, header(workspace, space));
        space.locked = true;
        assertEquals(header.getChildCount() - 1, header(workspace, space).getChildCount());
        space.locked = false;
        activity.privateSpace = space;
        assertEquals(header.getChildCount() - 1, header(workspace, space).getChildCount());
        activity.privateSpace = null;
        activity.ui.light = true;
        var light = header(workspace, space);
        assertNotSame(header, light);
        workspace.invalidateHeader();
        assertNotSame(light, header(workspace, space));
    }

    private static LinearLayout header(WorkspaceView workspace, WorkspaceStore.Space space) {
        return org.robolectric.util.ReflectionHelpers.callInstanceMethod(workspace, "header",
                org.robolectric.util.ReflectionHelpers.ClassParameter.from(WorkspaceStore.Space.class, space),
                org.robolectric.util.ReflectionHelpers.ClassParameter.from(boolean.class, false));
    }

    @Test public void tileHandoffResetsMotionAndPreservesCurrentActions() {
        var activity = Robolectric.buildActivity(BrowserActivity.class).get();
        activity.ui = new SereneChrome(activity);
        activity.prefs = new BrowserPreferences(activity);
        var space = new WorkspaceStore.Space("Test", WorkspaceStore.DEFAULT_CONTAINER_ID, 0);
        var item = new Shortcut("Example", "https://example.org", space.containerId);
        var items = new ArrayList<Shortcut>();
        items.add(item);
        var tile = new FrameLayout(activity);
        var icon = new FrameLayout(activity);
        tile.addView(icon);
        tile.setTranslationX(30);
        tile.setAlpha(.5f);
        new EssentialGrid(activity, 4).addView(tile);
        var preview = new EssentialTiles.PreviewTile(tile, icon, items, null, false);
        assertFalse(preview.matches(new ArrayList<>(items), null, false));
        assertFalse(preview.matches(items, new Tab(null, space.containerId, item.url()), false));
        assertFalse(preview.matches(items, null, true));
        var incoming = new HashMap<Shortcut, EssentialTiles.PreviewTile>();
        incoming.put(item, preview);
        activity.essentialTiles.beginWorkspace(space, false);
        activity.essentialTiles.tileHandoff = new EssentialTiles.TileHandoff(space, incoming);
        var list = activity.ui.column();
        activity.essentialTiles.addEssentials(list, space, items, null, null, null);
        assertSame(tile, ((EssentialGrid) list.getChildAt(0)).getChildAt(0));
        assertEquals(0f, tile.getTranslationX(), 0f);
        assertEquals(1f, tile.getAlpha(), 0f);
        assertTrue(incoming.isEmpty());

        activity.essentialTiles.tileHandoff = null;
        activity.essentialTiles.leaveWorkspace(BrowserActivity.Screen.PAGE);
        assertNull(tile.getParent());
        var returned = activity.ui.column();
        activity.essentialTiles.beginWorkspace(space, false);
        activity.essentialTiles.addEssentials(returned, space, items, null, null, null);
        assertSame(tile, ((EssentialGrid) returned.getChildAt(0)).getChildAt(0));
    }

    @Test public void snapshotUpdatesModelImmediatelyAndFlushesLatestStateOnStop() {
        var activity = Robolectric.buildActivity(BrowserActivity.class).get();
        var prefs = activity.getSharedPreferences("switch", 0);
        activity.store = new WorkspaceStore(prefs);
        var pending = new ArrayList<Runnable>();
        activity.root = new LinearLayout(activity) {
            @Override public boolean post(Runnable action) { return pending.add(action); }
            @Override public boolean removeCallbacks(Runnable action) { return pending.remove(action); }
        };
        var space = activity.store.active;
        var owner = activity.sessionController.tabsFor(space);
        var tab = new Tab(null, space.containerId, "https://example.org/");
        owner.tabs.add(tab);
        owner.selected = tab;
        activity.sessionController.snapshotAfterSwitch();
        assertEquals(tab.url, space.pages.get(0).url());
        pending.remove(0).run();
        assertEquals(tab.url, new WorkspaceStore(prefs).active.pages.get(0).url());
        tab.url = "https://example.org/next";
        activity.sessionController.snapshotAfterSwitch();
        activity.sessionController.snapshotAfterSwitch();
        assertEquals(1, pending.size());
        activity.sessionController.snapshotTabs();
        assertTrue(pending.isEmpty());
        assertEquals(tab.url, new WorkspaceStore(prefs).active.pages.get(0).url());
    }
}
