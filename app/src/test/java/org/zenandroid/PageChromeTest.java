package org.zenandroid;

import static org.junit.Assert.*;
import static org.mozilla.geckoview.PanZoomController.*;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class PageChromeTest {
    @Test public void searchBubbleReturnsOnFirstUpwardScrollFarFromTop() {
        var scroll = new BrowserActivity.ToolbarScroll();
        scroll.reset(300);
        assertTrue(scroll.hiddenAfterScroll(false, 304, 2, 8));
        assertTrue(scroll.hiddenAfterScroll(true, 450, 2, 8));
        assertTrue(scroll.hiddenAfterScroll(true, 448, 2, 8));
        assertFalse(scroll.hiddenAfterScroll(true, 445, 2, 8));
        assertFalse(scroll.hiddenAfterScroll(false, 445, 2, 8));
        assertTrue(scroll.hiddenAfterScroll(false, 449, 2, 8));
        assertFalse(scroll.hiddenAfterScroll(true, 0, 2, 8));
    }

    @Test public void systemBarColorUsesPageEdgeAndIgnoresSmallHighlights() {
        Bitmap sample = Bitmap.createBitmap(9, 2, Bitmap.Config.ARGB_8888);
        assertNull(PageView.topEdgeColor(sample));
        for (int x = 0; x < sample.getWidth(); x++) sample.setPixel(x, 1, Color.RED);
        int header = Color.rgb(27, 74, 84);
        for (int x = 1; x < 8; x++) sample.setPixel(x, 0, header);
        sample.setPixel(4, 0, Color.WHITE);
        assertEquals(Integer.valueOf(header), PageView.topEdgeColor(sample));
        sample.recycle();
    }

    @Test public void onlyPullAtAnOverscrollableTop() {
        assertTrue(PageView.canPull(INPUT_RESULT_HANDLED, SCROLLABLE_FLAG_BOTTOM, OVERSCROLL_FLAG_VERTICAL));
        assertFalse(PageView.canPull(INPUT_RESULT_HANDLED, SCROLLABLE_FLAG_TOP, OVERSCROLL_FLAG_VERTICAL));
        assertFalse(PageView.canPull(INPUT_RESULT_HANDLED_CONTENT, 0, OVERSCROLL_FLAG_VERTICAL));
        assertFalse(PageView.canPull(INPUT_RESULT_HANDLED, 0, OVERSCROLL_FLAG_HORIZONTAL));
    }

    @Test public void essentialKeepsItsTabAfterNavigatingAwayFromItsOriginalAddress() {
        var tabs = new BrowserActivity.SpaceTabs();
        var tile = new WorkspaceStore.Shortcut("Mail", "https://example.test/", "work");
        var tab = new BrowserActivity.Tab(null, "work", "https://example.test/inbox");
        tab.id = tile.id();
        tabs.tabs.add(tab);

        assertSame(tab, tabs.essentialTab(tile));
        assertNull(tabs.essentialTab(new WorkspaceStore.Shortcut(tile.id(), tile.title(), tile.url(), "personal")));
    }

    @Test public void openingEssentialCanAdoptExistingPageButDoesNotTakeAnotherTilesTab() {
        var tabs = new BrowserActivity.SpaceTabs();
        var tile = new WorkspaceStore.Shortcut("Mail", "https://example.test/", "work");
        var other = new WorkspaceStore.Shortcut("Inbox", tile.url(), "work");
        var attached = new BrowserActivity.Tab(null, "work", tile.url());
        attached.id = other.id();
        tabs.tabs.add(attached);
        tabs.tabs.add(new BrowserActivity.Tab(null, "personal", tile.url()));
        assertNull(tabs.matchingPage(tile, List.of(tile, other)));

        var regular = new BrowserActivity.Tab(null, "work", tile.url());
        tabs.tabs.add(regular);
        assertSame(regular, tabs.matchingPage(tile, List.of(tile, other)));
    }

    @Test public void pageActionsRespectDisabledStateAndCloseOnSelection() {
        try (var controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            ZenChrome ui = new ZenChrome(activity);
            ZenSheet sheet = new ZenSheet(activity, ui, ZenChrome.TEXT,
                    new SpaceBackdrop(0, new int[0], false, false, null), false, true,
                    new View(activity), "example.test");
            int[] actions = {0};
            sheet.row(R.drawable.ic_search, "Find in page", true, () -> actions[0]++);
            sheet.navigation(R.drawable.ic_back, "Back", false, () -> fail("disabled"));
            sheet.show();
            assertTrue((sheet.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0);
            ScrollView scroll = (ScrollView) ((android.view.ViewGroup) sheet.findViewById(android.R.id.content)).getChildAt(0);
            LinearLayout body = (LinearLayout) scroll.getChildAt(0);
            assertFalse(((LinearLayout) body.getChildAt(2)).getChildAt(0).isEnabled());
            body.getChildAt(1).performClick();
            assertEquals(1, actions[0]);
            assertFalse(sheet.isShowing());
        }
    }

    @Test public void syncTextureSurvivesRestartAndRespectsPhoneOverride() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        var prefs = context.getSharedPreferences("texture", Context.MODE_PRIVATE);
        var store = new WorkspaceStore(prefs);
        String records = """
            [{"id":"layout","kind":"layout","data":{"spaces":["p"],"essentials":{}}},
            {"id":"p","kind":"space","data":{"name":"Personal","children":[],
             "theme":{"texture":0.75,"textureType":"denim"}}}]
            """;
        DesktopSpaces.merge(store, records, "user");
        store = new WorkspaceStore(prefs);
        BrowserPreferences browser = new BrowserPreferences(context);
        var space = store.active;
        assertEquals(new SpaceTexture("denim", .75f), browser.texture(space));
        browser.choose("texture." + space.id, 1);
        DesktopSpaces.merge(store, records.replace("denim","sand"), "user");
        assertEquals(SpaceTexture.NONE, browser.texture(space));
        browser.choose("texture." + space.id, 0);
        assertEquals(new SpaceTexture("sand", .75f), browser.texture(space));
        assertEquals(new SpaceTexture("grain", 1f), SpaceTexture.read(new JSONObject().put("texture", 2)));
        assertEquals(SpaceTexture.NONE, SpaceTexture.read(null));
        for (String tile : new String[]{"grain","denim","tweed","sand"}) {
            assertNotNull(new SpaceTexture(tile, .5f).paint(context.getResources()).getShader());
        }
    }

    @Test public void loginSelectionRequiresMatchingSecureOriginAndAction() {
        String origin = LoginPrompts.httpsOrigin("https://Login.Example.org:443/form?q=1");
        assertEquals("https://login.example.org", origin);
        assertTrue(LoginPrompts.matches(origin, origin, origin + "/submit"));
        assertFalse(LoginPrompts.matches(origin, origin, "http://login.example.org"));
        assertFalse(LoginPrompts.matches(origin, origin, "https://login.example.org.evil.test"));
        assertFalse(LoginPrompts.matches(origin, origin + ":8080", origin));
        assertFalse(LoginPrompts.matches(origin, "https://example.org", origin));
        assertNull(LoginPrompts.httpsOrigin("https://user@login.example.org"));
        assertNull(LoginPrompts.httpsOrigin("http://example.org"));
        assertNull(LoginPrompts.httpsOrigin("about:blank"));
        assertFalse(LoginPrompts.matches(null, null, null));
    }
}
