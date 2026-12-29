package org.serene.android;


enum TabDrop {
    BEFORE, AFTER, LEFT, RIGHT;

    static TabDrop at(float x, float y, int width, int height, boolean splitAllowed) {
        if (splitAllowed && y >= height * .15f && y < height * .85f) {
            if (x < width * .33f) return LEFT;
            if (x >= width * .67f) return RIGHT;
        }
        return y >= height / 2f ? AFTER : BEFORE;
    }
}
