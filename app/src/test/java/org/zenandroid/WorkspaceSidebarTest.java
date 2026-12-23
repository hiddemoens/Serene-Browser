package org.zenandroid;

import org.junit.Test;

import static org.junit.Assert.*;

public class WorkspaceSidebarTest {
    @Test public void defaultsToTabletsAndLeavesSpaceForPageContent() {
        assertEquals(0, WorkspaceSidebar.widthDp(420, 420, WorkspaceSidebar.AUTOMATIC));
        assertEquals(0, WorkspaceSidebar.widthDp(850, 420, WorkspaceSidebar.AUTOMATIC));
        assertEquals(244, WorkspaceSidebar.widthDp(720, 600, WorkspaceSidebar.AUTOMATIC));
        assertEquals(302, WorkspaceSidebar.widthDp(1200, 800, WorkspaceSidebar.AUTOMATIC));
        assertEquals(0, WorkspaceSidebar.widthDp(1200, 800, WorkspaceSidebar.OFF));
    }

    @Test public void wideWindowsOptionAlsoAllowsLandscapePhones() {
        assertTrue(WorkspaceSidebar.widthDp(850, 420, WorkspaceSidebar.WIDE_WINDOWS) > 0);
        assertEquals(0, WorkspaceSidebar.widthDp(719, 700, WorkspaceSidebar.WIDE_WINDOWS));
    }
}
