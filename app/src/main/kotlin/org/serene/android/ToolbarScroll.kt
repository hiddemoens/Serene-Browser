package org.serene.android

/** Tracks downward travel since the most recent upward scroll or touch. */
internal class ToolbarScroll {
    private var anchor = 0f
    private var holdVisible = false

    fun startTouch(offset: Float) {
        holdVisible = false
        reset(offset)
    }

    fun holdVisibleUntilNextTouch() {
        holdVisible = true
    }

    fun reset(offset: Float) {
        anchor = offset
    }

    fun shouldHide(offset: Float, zoom: Float, threshold: Int): Boolean {
        if (holdVisible) return false
        anchor = minOf(anchor, offset)
        return (offset - anchor) * zoom >= threshold
    }
}
