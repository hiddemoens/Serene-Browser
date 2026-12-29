package org.serene.android;

import org.serene.android.WorkspaceSidebar.Presentation;
import org.serene.android.WorkspaceSidebar.Swipe;
import org.junit.Test;

import static org.junit.Assert.*;

public class WorkspaceSidebarTest {
    @Test public void resizingLeavesAtLeastHalfTheWindowForThePage() {
        assertEquals(212, WorkspaceSidebar.clampWidth(600, 80));
        assertEquals(300, WorkspaceSidebar.clampWidth(600, 410));
        assertEquals(377, WorkspaceSidebar.clampWidth(900, 377));
        assertEquals(480, WorkspaceSidebar.clampWidth(1600, 900));
    }

    @Test public void defaultsToTabletsAndLeavesSpaceForPageContent() {
        assertEquals(0, WorkspaceSidebar.widthDp(420, 420, false));
        assertEquals(0, WorkspaceSidebar.widthDp(850, 420, false));
        assertEquals(244, WorkspaceSidebar.widthDp(720, 600, false));
        assertEquals(302, WorkspaceSidebar.widthDp(1200, 800, false));
        assertEquals(0, WorkspaceSidebar.widthDp(1200, 800, true));
    }

    @Test public void supportsTabletPortraitButFallsBackInNarrowWindows() {
        assertEquals(244, WorkspaceSidebar.widthDp(600, 600, false));
        assertEquals(0, WorkspaceSidebar.widthDp(599, 600, false));
    }

    @Test public void twoFingerSwipesFloatDockHideAndReveal() {
        assertEquals(Swipe.DOWN, Presentation.DOCKED.swipe(5, 48, -7, 52, 48));
        assertEquals(Presentation.FLOATING, Swipe.DOWN.destination);
        assertEquals(Swipe.UP, Presentation.FLOATING.swipe(6, -52, -7, -48, 48));
        assertEquals(Presentation.DOCKED, Swipe.UP.destination);
        assertEquals(Swipe.LEFT, Presentation.FLOATING.swipe(-48, -4, -52, 5, 48));
        assertEquals(Presentation.HIDDEN, Swipe.LEFT.destination);
        assertEquals(Swipe.RIGHT, Presentation.HIDDEN.swipe(48, -4, 52, 5, 48));
        assertEquals(Presentation.FLOATING, Swipe.RIGHT.destination);
    }

    @Test public void progressTracksTheSlowerFingerAndCanReverse() {
        assertEquals(47f, Swipe.RIGHT.travel(60, 0, 47, 0), 0);
        assertEquals(30f, Swipe.RIGHT.travel(55, 0, 30, 0), 0);
        assertNull(Presentation.HIDDEN.swipe(60, 0, -60, 0, 12));
        assertNull(Presentation.HIDDEN.swipe(60, 0, 11, 0, 12));
        assertNull(Presentation.FLOATING.swipe(-60, 45, -70, 50, 12));
        assertNull(Presentation.DOCKED.swipe(0, -70, 0, -70, 12));
        assertNull(Presentation.DOCKED.swipe(-70, 0, -70, 0, 12));
    }
}
