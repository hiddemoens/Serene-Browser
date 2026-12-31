package org.serene.android;

import static org.junit.Assert.*;

import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;
import android.widget.FrameLayout;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class JellyMotionTest {
    @Test public void tileAndRowShareContourAndLandExactly() {
        Rect page = new Rect(0, 20, 400, 800);
        for (Rect tile : new Rect[]{new Rect(16, 80, 84, 148), new Rect(16, 540, 384, 592)}) {
            PageMorph open = new PageMorph(), close = new PageMorph();
            open.update(tile, page, 15, 1, 0, false);
            assertEquals(new RectF(tile), open.frame);
            assertEquals(0, open.pageAlpha, 0);
            open.update(tile, page, 15, 1, .2f, false);
            assertTrue(open.frame.top < tile.top);
            assertTrue(open.frame.height() > tile.height());
            open.update(tile, page, 15, 1, .5f, false);
            close.update(tile, page, 15, 1, .5f, true);
            assertEquals(open.frame, close.frame);
            assertEquals(open.corner, close.corner, 0);
            open.update(tile, page, 15, 1, 1, false);
            close.update(tile, page, 15, 1, 0, true);
            assertEquals(new RectF(page), open.frame);
            assertEquals(open.frame, close.frame);
            assertEquals(1, open.pageAlpha, 0);
            close.update(tile, page, 15, 1, .85f, true);
            assertTrue(close.frame.width() > tile.width());
            close.update(tile, page, 15, 1, 1, true);
            assertEquals(new RectF(tile), close.frame);
            assertEquals(15, close.corner, 0);
            assertEquals(0, close.pageAlpha, 0);
        }
    }

    @Test public void interruptedPanelReversesFromCurrentShape() {
        var activity = org.robolectric.Robolectric.buildActivity(android.app.Activity.class).setup().get();
        var host = new FrameLayout(activity);
        var panel = new View(activity);
        activity.setContentView(host);
        host.addView(panel);
        ShadowLooper.idleMainLooper();
        panel.layout(0, 0, 200, 300);
        var entrance = SerenePanel.animateEntrance(panel, 0, .48f);
        entrance.setCurrentFraction(.35f);
        float width = panel.getScaleX(), height = panel.getScaleY(), alpha = panel.getAlpha();
        assertTrue(width > height);
        SerenePanel.retreat(host, panel, entrance);
        assertEquals(width, panel.getScaleX(), .001f);
        assertEquals(height, panel.getScaleY(), .001f);
        assertEquals(alpha, panel.getAlpha(), .001f);
        ShadowLooper.idleMainLooper(500, java.util.concurrent.TimeUnit.MILLISECONDS);
        assertEquals(0, panel.getAlpha(), 0);
        assertNull(panel.getParent());
    }
}
