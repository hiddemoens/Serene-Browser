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

    @Test public void mobileViewDefaultsOffAndPreservesAnExplicitSidebarOptOut() {
        var context = RuntimeEnvironment.getApplication();
        var prefs = new BrowserPreferences(context);
        assertFalse(prefs.mobileView());
        prefs.choose("workspaceSidebar", 2);
        assertTrue(prefs.mobileView());
        prefs.enable(BrowserPreferences.MOBILE_VIEW, false);
        assertFalse(new BrowserPreferences(context).mobileView());
    }
}
