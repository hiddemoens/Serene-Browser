package org.serene.android;

import static org.serene.android.TestViews.action;

import static org.junit.Assert.*;
import static org.mozilla.geckoview.PanZoomController.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Looper;
import android.os.VibratorManager;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowVibrator;
import org.robolectric.util.ReflectionHelpers;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class PageChromeTest {
    @Test public void automaticGlanceOnlyConsidersWebLinksToAnotherHost() {
        String source = "https://example.org/start";
        assertFalse(BrowserActivity.externalGlanceLink(source, "http://EXAMPLE.org:8080/next"));
        assertTrue(BrowserActivity.externalGlanceLink(source, "https://docs.example.org/"));
        assertFalse(BrowserActivity.externalGlanceLink(source, "file:///test.html"));
        assertFalse(BrowserActivity.externalGlanceLink(source, "https://user@other.test/"));
        assertFalse(BrowserActivity.externalGlanceLink("about:blank", "https://other.test/"));
    }

    @Test public void draggingPairedTabsCanFlipOrReplaceTheirSplit() {
        var splits = new java.util.ArrayList<TabSplit>();
        var original = new TabSplit("first", "second", "vsep").resize(.65f);
        splits.add(original);
        TabSplit.pair(splits, "second", "first", "vsep");
        assertEquals(1, splits.size());
        assertEquals(original.id(), splits.get(0).id());
        assertEquals("second", splits.get(0).first());
        assertEquals(.35f, splits.get(0).ratio(), .001f);

        splits.add(new TabSplit("third", "fourth", "hsep"));
        TabSplit.pair(splits, "first", "third", "vsep");
        assertEquals(1, splits.size());
        assertEquals("first", splits.get(0).first());
        assertEquals("third", splits.get(0).second());
    }

    @Test public void tabSideDropSplitsAndTopBottomEdgesReorder() {
        assertEquals(BrowserActivity.TabDrop.LEFT, BrowserActivity.TabDrop.at(20, 24, 320, 48, true));
        assertEquals(BrowserActivity.TabDrop.RIGHT, BrowserActivity.TabDrop.at(300, 24, 320, 48, true));
        assertEquals(BrowserActivity.TabDrop.BEFORE, BrowserActivity.TabDrop.at(20, 4, 320, 48, true));
        assertEquals(BrowserActivity.TabDrop.AFTER, BrowserActivity.TabDrop.at(300, 44, 320, 48, true));
        assertEquals(BrowserActivity.TabDrop.BEFORE, BrowserActivity.TabDrop.at(160, 20, 320, 48, true));
        assertEquals(BrowserActivity.TabDrop.AFTER, BrowserActivity.TabDrop.at(300, 24, 320, 48, false));
    }

    @Test public void searchBubbleHidesAfterScrollingDown() {
        var scroll = new BrowserActivity.ToolbarScroll();
        scroll.reset(300);
        assertFalse(scroll.shouldHide(303, 2, 8));
        assertTrue(scroll.shouldHide(304, 2, 8));
        scroll.reset(450);
        assertFalse(scroll.shouldHide(445, 2, 8));
        assertFalse(scroll.shouldHide(448, 2, 8));
        assertTrue(scroll.shouldHide(449, 2, 8));
        assertFalse(scroll.shouldHide(0, 2, 8));
    }

    @Test public void summonedBubbleStaysVisibleUntilNextTouch() {
        var scroll = new BrowserActivity.ToolbarScroll();
        scroll.startTouch(300);
        scroll.holdVisibleUntilNextTouch();
        assertFalse(scroll.shouldHide(500, 1, 8));
        scroll.reset(500);
        assertFalse(scroll.shouldHide(600, 1, 8));

        scroll.startTouch(600);
        assertFalse(scroll.shouldHide(604, 1, 8));
        assertTrue(scroll.shouldHide(608, 1, 8));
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

    @Test public void pullRefreshTicksAtThresholdBeforeReloadingOnRelease() {
        try (var controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            var motor = shadowOf(activity.getSystemService(VibratorManager.class).getDefaultVibrator());
            motor.setHasAmplitudeControl(true);
            Settings.System.putInt(activity.getContentResolver(), Settings.System.HAPTIC_FEEDBACK_ENABLED, 1);
            SereneChrome ui = new SereneChrome(activity);
            AtomicInteger reloads = new AtomicInteger();
            PageView page = new PageView(activity, ui, progress -> {}, () -> true, () -> true,
                    reloads::incrementAndGet);

            drag(page, MotionEvent.ACTION_DOWN, 0);
            shadowOf(Looper.getMainLooper()).idle();
            // Gecko reports that the page can overscroll at the top.
            ReflectionHelpers.setField(page, "eligible", true);
            drag(page, MotionEvent.ACTION_MOVE, ui.dp(100));
            assertNull(motor.getVibrationAttributesFromLastVibration());
            drag(page, MotionEvent.ACTION_MOVE, ui.dp(108));
            assertNotNull(motor.getVibrationAttributesFromLastVibration());
            assertEquals(0, reloads.get());

            ShadowVibrator.reset();
            drag(page, MotionEvent.ACTION_MOVE, ui.dp(130));
            assertNull(motor.getVibrationAttributesFromLastVibration());
            drag(page, MotionEvent.ACTION_UP, ui.dp(130));
            assertEquals(1, reloads.get());
            assertNull(motor.getVibrationAttributesFromLastVibration());
        }
    }

    private static void drag(PageView page, int action, float y) {
        MotionEvent event = MotionEvent.obtain(0, 0, action, 0, y, 0);
        try {
            page.onTouchEvent(event);
        } finally {
            event.recycle();
        }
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

    @Test public void livePinIsFoundByIdentityAndReorderingKeepsTheSelectedTab() {
        var tabs = new BrowserActivity.SpaceTabs();
        var pin = new WorkspaceStore.Shortcut("Pin", "https://example.test/", "work");
        var first = new BrowserActivity.Tab(null, "work", "https://first.test");
        var navigated = new BrowserActivity.Tab(null, "work", "https://example.test/next");
        navigated.id = pin.id();
        tabs.tabs.add(first);
        tabs.tabs.add(navigated);
        tabs.selected = navigated;
        assertSame(navigated, tabs.matchingPage(pin, List.of()));
        tabs.moveBefore(navigated, first);
        assertEquals(List.of(navigated, first), tabs.tabs);
        assertSame(navigated, tabs.selected);
    }

    @Test public void tabsCanMoveBeforeAndAfterWithoutChangingSelection() {
        var tabs = new BrowserActivity.SpaceTabs();
        var first = new BrowserActivity.Tab(null, "work", "https://first.test");
        var middle = new BrowserActivity.Tab(null, "work", "https://middle.test");
        var last = new BrowserActivity.Tab(null, "work", "https://last.test");
        tabs.tabs.addAll(List.of(first, middle, last));
        tabs.selected = first;
        tabs.moveRelative(first, last, true);
        assertEquals(List.of(middle, last, first), tabs.tabs);
        tabs.moveRelative(first, middle, false);
        assertEquals(List.of(first, middle, last), tabs.tabs);
        tabs.moveRelative(first, first, true);
        assertEquals(List.of(first, middle, last), tabs.tabs);
        assertSame(first, tabs.selected);
    }

    @Test public void essentialInsertionUsesGridPositionsAndClampsToTheLastTile() {
        assertEquals(0, BrowserActivity.essentialInsertionIndex(5, 3, 300, 69, 20, 20));
        assertEquals(2, BrowserActivity.essentialInsertionIndex(5, 3, 300, 69, 250, 20));
        assertEquals(3, BrowserActivity.essentialInsertionIndex(5, 3, 300, 69, 20, 80));
        assertEquals(5, BrowserActivity.essentialInsertionIndex(5, 3, 300, 69, 250, 80));
        assertEquals(5, BrowserActivity.essentialInsertionIndex(5, 3, 300, 69, 250, 200));
    }

    @Test public void essentialTilesReflowIntoTheNextRowAroundAnInsertion() {
        var context = RuntimeEnvironment.getApplication();
        var grid = new BrowserActivity.EssentialGrid(context, 3);
        View[] tiles = new View[5];
        for (int i = 0; i < tiles.length; i++) {
            tiles[i] = new View(context);
            grid.addView(tiles[i], BrowserActivity.essentialTileSize(i, 3, 62, 7));
        }
        grid.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        grid.layout(0, 0, 300, grid.getMeasuredHeight());
        assertEquals(tiles[0].getTop(), tiles[2].getTop());
        assertTrue(tiles[3].getTop() > tiles[2].getTop());
        assertTrue(tiles[2].getWidth() > 0);

        grid.addView(new View(context), 1, BrowserActivity.essentialTileSize(1, 3, 62, 7));
        for (int i = 0; i < grid.getChildCount(); i++)
            grid.getChildAt(i).setLayoutParams(BrowserActivity.essentialTileSize(i, 3, 62, 7));
        grid.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        grid.layout(0, 0, 300, grid.getMeasuredHeight());
        assertTrue(tiles[2].getTop() > tiles[1].getTop());
        assertEquals(tiles[2].getTop(), tiles[4].getTop());
    }

    @Test public void essentialsStayCompactWithFewTilesOnAWideScreen() {
        var grid = new BrowserActivity.EssentialGrid(RuntimeEnvironment.getApplication(), 4);
        for (int i = 0; i < 2; i++)
            grid.addView(new View(grid.getContext()), BrowserActivity.essentialTileSize(i, 4, 62, 7));
        grid.measure(View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        grid.layout(0, 0, 600, grid.getMeasuredHeight());
        assertEquals(62, grid.getChildAt(0).getHeight());
        assertEquals(144, grid.getChildAt(0).getWidth());
        assertEquals(145, grid.getChildAt(1).getWidth());
        assertEquals(grid.getChildAt(0).getTop(), grid.getChildAt(1).getTop());
        assertTrue(grid.getChildAt(1).getLeft() >= grid.getChildAt(0).getRight());
    }

    @Test public void pageActionsRespectDisabledStateAndCloseOnSelection() {
        try (var controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            SereneChrome ui = new SereneChrome(activity);
            SereneSheet sheet = new SereneSheet(activity, ui, SereneChrome.TEXT,
                    new SpaceBackdrop(0, new int[0], false, null), false, true,
                    new View(activity), "example.test");
            int[] actions = {0};
            sheet.row(R.drawable.ic_search, "Find in page", true, () -> actions[0]++);
            sheet.navigation(R.drawable.ic_back, "Back", false, () -> fail("disabled"));
            sheet.show();
            assertTrue((sheet.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0);
            assertFalse(action(sheet.body, "Back").isEnabled());
            action(sheet.body, "Find in page").performClick();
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
}
