package org.zenandroid;

final class WorkspaceSidebar {
    static final int AUTOMATIC = 0;
    static final int WIDE_WINDOWS = 1;
    static final int OFF = 2;

    static int widthDp(int windowWidth, int smallestWidth, int mode) {
        if (windowWidth < 720 || mode == OFF || mode == AUTOMATIC && smallestWidth < 600) return 0;
        return Math.max(244, Math.min(302, Math.round(windowWidth * .31f)));
    }

    private WorkspaceSidebar() {}
}
