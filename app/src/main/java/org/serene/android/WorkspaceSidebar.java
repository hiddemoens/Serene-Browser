package org.serene.android;

final class WorkspaceSidebar {
    private static final int MIN_TABLET_WIDTH_DP = 600;

    enum Presentation {
        DOCKED, HIDDEN, FLOATING;

        Swipe swipe(float firstX, float firstY, float secondX, float secondY, float distance) {
            Swipe primary = switch (this) {
                case DOCKED -> Swipe.DOWN;
                case FLOATING -> Swipe.UP;
                case HIDDEN -> Swipe.RIGHT;
            };
            if (primary.matches(firstX, firstY, secondX, secondY, distance)) return primary;
            return this == FLOATING && Swipe.LEFT.matches(firstX, firstY, secondX, secondY, distance)
                    ? Swipe.LEFT : null;
        }
    }

    enum Swipe {
        DOWN(Presentation.FLOATING), UP(Presentation.DOCKED), RIGHT(Presentation.FLOATING), LEFT(Presentation.HIDDEN);

        final Presentation destination;

        Swipe(Presentation destination) {
            this.destination = destination;
        }

        boolean matches(float firstX, float firstY, float secondX, float secondY, float distance) {
            boolean horizontal = this == RIGHT || this == LEFT;
            return travel(firstX, firstY, secondX, secondY) >= distance
                    && forward(firstX, firstY) >= 1.5f * Math.abs(horizontal ? firstY : firstX)
                    && forward(secondX, secondY) >= 1.5f * Math.abs(horizontal ? secondY : secondX);
        }

        float travel(float firstX, float firstY, float secondX, float secondY) {
            return Math.min(forward(firstX, firstY), forward(secondX, secondY));
        }

        private float forward(float dx, float dy) {
            return switch (this) {
                case DOWN -> dy;
                case UP -> -dy;
                case RIGHT -> dx;
                case LEFT -> -dx;
            };
        }
    }

    static boolean isTablet(int smallestWidth) {
        return smallestWidth >= MIN_TABLET_WIDTH_DP;
    }

    static int widthDp(int windowWidth, int smallestWidth, boolean mobileView) {
        if (mobileView || !isTablet(smallestWidth) || windowWidth < MIN_TABLET_WIDTH_DP) return 0;
        return Math.max(244, Math.min(302, Math.round(windowWidth * .31f)));
    }

    static int clampWidth(int windowWidth, int requested) {
        return Math.max(212, Math.min(requested, Math.min(480, windowWidth / 2)));
    }

    private WorkspaceSidebar() {}
}
