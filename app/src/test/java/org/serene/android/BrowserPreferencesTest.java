package org.serene.android;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class BrowserPreferencesTest {
    @Test public void desktopChoiceSurvivesRecreationAndStaysScopedToHost() {
        var context = RuntimeEnvironment.getApplication();
        var prefs = new BrowserPreferences(context);
        prefs.rememberDesktop("https://Example.org/news", false, true);
        var restored = new BrowserPreferences(context);
        assertTrue(restored.desktopFor("https://example.org/account", false));
        assertFalse(restored.desktopFor("https://other.example.org", false));
        assertFalse(restored.desktopFor("https://example.org", true));
        restored.rememberDesktop("https://example.org", true, false);
        assertTrue(restored.desktopFor("https://example.org", false));
        restored.enable("desktop", true);
        restored.rememberDesktop("https://example.org", false, false);
        assertFalse(new BrowserPreferences(context).desktopFor("https://example.org", false));
        assertTrue(restored.desktopFor("https://other.example.org", false));
    }

    @Test public void phonePaletteSurvivesSyncAndRecreation() {
        var context = RuntimeEnvironment.getApplication();
        var prefs = new BrowserPreferences(context);
        var space = new WorkspaceStore.Space("Personal", "personal", 0);
        space.gradient = new int[]{0xffbb4499};
        assertArrayEquals(space.gradient, prefs.gradient(space));
        prefs.choose("palette." + space.id, 3);
        prefs.choose("columns", 2);
        prefs.choose("theme", 1);
        prefs.enable("history", false);
        var restored = new BrowserPreferences(context);
        space.gradient = new int[]{0xff5599cc};
        assertEquals(2, restored.palette(space));
        assertEquals(0, restored.gradient(space).length);
        assertEquals(5, restored.columns());
        assertTrue(restored.light(context));
        assertFalse(restored.enabled("history", true));
        restored.choose("palette." + space.id, 0);
        assertArrayEquals(space.gradient, restored.gradient(space));
    }

    @Test public void essentialsDefaultToFourColumns() {
        var prefs = new BrowserPreferences(RuntimeEnvironment.getApplication());
        prefs.choose("columns", 0);
        assertEquals(4, prefs.columns());
    }

    @Test public void sidebarWidthSurvivesModeChangesAndRecreation() {
        var context = RuntimeEnvironment.getApplication();
        var prefs = new BrowserPreferences(context);
        prefs.choose("floatingSidebarWidthDp", 261);
        assertEquals(261, prefs.sidebarWidthDp());
        prefs.choose("sidebarWidthDp", 325);
        assertEquals(325, prefs.sidebarWidthDp());
        prefs.setSidebarWidthDp(278);
        var restored = new BrowserPreferences(context);
        assertEquals(278, restored.sidebarWidthDp());
        assertEquals(0, restored.choice("floatingSidebarWidthDp"));
    }

    @Test public void mobileViewDefaultsOffAndPreservesAnExplicitSidebarOptOut() {
        var context = RuntimeEnvironment.getApplication();
        var prefs = new BrowserPreferences(context);
        assertFalse(prefs.mobileView());
        prefs.choose("workspaceSidebar", 2);
        assertTrue(prefs.mobileView());
        prefs.enable(BrowserPreferences.MOBILE_VIEW, false);
        assertFalse(new BrowserPreferences(context).mobileView());
    }

    @Test public void appLinkChoicesAreIndependentPerSpaceAndCanBeForgotten() {
        var context = RuntimeEnvironment.getApplication();
        var prefs = new BrowserPreferences(context);
        var personal = new WorkspaceStore.Space("Personal", "shared-container", 0);
        var work = new WorkspaceStore.Space("Work", "shared-container", 1);
        String site = "app.example.test";

        assertNull(prefs.appLinkChoice(personal.id, site));
        prefs.setAppLinkChoice(personal.id, site, "org.example.app");
        prefs.setAppLinkChoice(work.id, site, BrowserPreferences.APP_LINK_BROWSER);

        var restored = new BrowserPreferences(context);
        assertEquals("org.example.app", restored.appLinkChoices(personal.id).get(site));
        assertEquals(BrowserPreferences.APP_LINK_BROWSER, restored.appLinkChoice(work.id, site));
        restored.setAppLinkChoice(work.id, site, null);
        assertTrue(restored.appLinkChoices(work.id).isEmpty());
        assertEquals("org.example.app", restored.appLinkChoice(personal.id, site));
        restored.removeSpaceOverrides(personal);
        assertTrue(restored.appLinkChoices(personal.id).isEmpty());
    }
}
