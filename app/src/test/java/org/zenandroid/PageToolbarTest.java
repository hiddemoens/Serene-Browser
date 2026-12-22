package org.zenandroid;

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

    @Test public void horizontalAndCancelledGesturesDoNotRevealBar() {
        var context = RuntimeEnvironment.getApplication();
        var swipe = new PageToolbar.VerticalSwipe(context, false);
        float distance = 48 * context.getResources().getDisplayMetrics().density;
        var view = new View(context);
        view.setOnTouchListener((target, event) -> swipe.onTouch(event));

        assertFalse(dispatch(view, MotionEvent.ACTION_DOWN, 10, 10));
        assertFalse(dispatch(view, MotionEvent.ACTION_MOVE, 10 + distance, 10));
        assertFalse(dispatch(view, MotionEvent.ACTION_UP, 10, 10 + distance));
        assertFalse(dispatch(view, MotionEvent.ACTION_DOWN, 10, 10));
        assertFalse(dispatch(view, MotionEvent.ACTION_CANCEL, 10, 10));
        assertFalse(dispatch(view, MotionEvent.ACTION_UP, 10, 10 + distance));
        assertFalse(dispatch(view, MotionEvent.ACTION_DOWN, 10, 10));
        assertTrue(dispatch(view, MotionEvent.ACTION_UP, 10, 10 + distance));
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
