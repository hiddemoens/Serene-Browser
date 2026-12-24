package org.serene.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.view.MotionEvent;
import android.view.View;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class PageToolbarTest {
    @Test public void bottomToolbarDismissesOnDownwardSwipe() {
        assertDismissSwipe(false);
    }

    @Test public void topToolbarDismissesOnUpwardSwipe() {
        assertDismissSwipe(true);
    }

    private static void assertDismissSwipe(boolean atTop) {
        try (var controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            int[] dismissals = {0};
            int[] clicks = {0};
            var toolbar = new PageToolbar(activity, atTop, () -> dismissals[0]++);
            toolbar.setSwipeEnabled(true);
            var button = new View(activity);
            button.setOnClickListener(view -> clicks[0]++);
            toolbar.addView(button, new PageToolbar.LayoutParams(-1, -1));
            activity.setContentView(toolbar);
            int size = View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY);
            toolbar.measure(size, size);
            toolbar.layout(0, 0, 300, 300);
            float startY = 100;
            float offset = (atTop ? -48 : 48) * activity.getResources().getDisplayMetrics().density;

            dispatch(toolbar, MotionEvent.ACTION_DOWN, 10, startY);
            dispatch(toolbar, MotionEvent.ACTION_UP, 10, startY);
            ShadowLooper.idleMainLooper();
            assertEquals(1, clicks[0]);
            assertEquals(0, dismissals[0]);

            dispatch(toolbar, MotionEvent.ACTION_DOWN, 10, startY);
            dispatch(toolbar, MotionEvent.ACTION_MOVE, 10, startY - offset);
            dispatch(toolbar, MotionEvent.ACTION_CANCEL, 10, startY - offset);
            assertEquals(0, dismissals[0]);

            dispatch(toolbar, MotionEvent.ACTION_DOWN, 10, startY);
            dispatch(toolbar, MotionEvent.ACTION_MOVE, 10, startY + offset);
            dispatch(toolbar, MotionEvent.ACTION_UP, 10, startY + offset);
            ShadowLooper.idleMainLooper();
            assertEquals(1, clicks[0]);
            assertEquals(1, dismissals[0]);
        }
    }

    @Test public void revealCountsVerticalTravelInBothDirections() {
        var swipe = new PageToolbar.RevealSwipe(RuntimeEnvironment.getApplication());
        assertFalse(reveal(swipe, MotionEvent.ACTION_DOWN, 0, 10, 300));
        assertFalse(reveal(swipe, MotionEvent.ACTION_MOVE, 300, 10, 100));
        assertFalse(reveal(swipe, MotionEvent.ACTION_MOVE, 600, 10, 300));
        assertTrue(reveal(swipe, MotionEvent.ACTION_MOVE, 610, 10, 301));

        assertFalse(reveal(swipe, MotionEvent.ACTION_DOWN, 0, 10, 100));
        assertTrue(reveal(swipe, MotionEvent.ACTION_MOVE, 300, 10, 501));

        assertFalse(reveal(swipe, MotionEvent.ACTION_DOWN, 0, 10, 501));
        assertTrue(reveal(swipe, MotionEvent.ACTION_MOVE, 300, 10, 100));
    }

    @Test public void revealIgnoresJitterHorizontalTravelAndExpiredOrSeparateStrokes() {
        var swipe = new PageToolbar.RevealSwipe(RuntimeEnvironment.getApplication());
        assertFalse(reveal(swipe, MotionEvent.ACTION_DOWN, 0, 10, 100));
        assertFalse(reveal(swipe, MotionEvent.ACTION_MOVE, 10, 10, 490));
        for (int i = 0; i < 50; i++) {
            assertFalse(reveal(swipe, MotionEvent.ACTION_MOVE, 20 + i * 10, 10, 489));
            assertFalse(reveal(swipe, MotionEvent.ACTION_MOVE, 25 + i * 10, 10, 490));
        }
        assertFalse(reveal(swipe, MotionEvent.ACTION_MOVE, 1001, 10, 501));

        assertFalse(reveal(swipe, MotionEvent.ACTION_DOWN, 0, 10, 490));
        assertFalse(reveal(swipe, MotionEvent.ACTION_UP, 300, 10, 240));
        assertFalse(reveal(swipe, MotionEvent.ACTION_DOWN, 0, 10, 240));
        assertFalse(reveal(swipe, MotionEvent.ACTION_UP, 300, 10, 490));

        assertFalse(reveal(swipe, MotionEvent.ACTION_DOWN, 0, 10, 100));
        assertFalse(reveal(swipe, MotionEvent.ACTION_MOVE, 300, 500, 501));
        assertFalse(reveal(swipe, MotionEvent.ACTION_CANCEL, 400, 500, 501));
        assertFalse(reveal(swipe, MotionEvent.ACTION_MOVE, 500, 10, 600));
    }

    private static boolean reveal(PageToolbar.RevealSwipe swipe, int action, long time, float x, float y) {
        var pointer = new MotionEvent.PointerProperties();
        pointer.toolType = MotionEvent.TOOL_TYPE_FINGER;
        var coords = new MotionEvent.PointerCoords();
        coords.x = x;
        coords.y = y;
        MotionEvent event = MotionEvent.obtain(0, time, action, 1,
                new MotionEvent.PointerProperties[]{pointer}, new MotionEvent.PointerCoords[]{coords},
                0, 0, 1, 1, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0);
        try {
            return swipe.onTouch(event, 400);
        } finally {
            event.recycle();
        }
    }

    private static boolean dispatch(View view, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(0, 0, action, x, y, 0);
        try {
            return view.dispatchTouchEvent(event);
        } finally {
            event.recycle();
        }
    }
}
