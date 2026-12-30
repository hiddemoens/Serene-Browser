package org.serene.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class PageToolbarTest {
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void searchHaloFollowsPillInSpacePageAndTabletSidebar() {
        var context = RuntimeEnvironment.getApplication();
        var host = new FrameLayout(context);
        host.setBackgroundColor(Color.BLACK);
        var toolbar = new PageToolbar(context, false, () -> {});
        toolbar.setBackgroundColor(0xff303030);
        var address = new View(context);
        toolbar.addView(address, new PageToolbar.LayoutParams(-1, 46));
        host.addView(toolbar, new FrameLayout.LayoutParams(320, 60, Gravity.CENTER));
        var home = new SearchLoadOutline(2);
        home.setColors(Color.WHITE, Color.WHITE);
        home.setSyncPullProgress(1);
        var page = new SearchLoadOutline(2);
        page.setColors(Color.WHITE, Color.WHITE);
        page.beginPageRefresh(true);

        toolbar.setPadding(15, 6, 15, 8);
        toolbar.setPill(address, home, Color.TRANSPARENT, 0);
        assertPillHalo(host, toolbar, 290, 46);

        host.setClipChildren(false);
        toolbar.setPadding(0, 0, 0, 0);
        toolbar.setPill(null, page, Color.TRANSPARENT, 0);
        toolbar.setLayoutParams(new FrameLayout.LayoutParams(320, 56, Gravity.CENTER));
        assertPillHalo(host, toolbar, 320, 56);

        toolbar.setLayoutParams(new FrameLayout.LayoutParams(224, 48, Gravity.CENTER));
        assertPillHalo(host, toolbar, 224, 48);
    }

    private static void assertPillHalo(FrameLayout host, PageToolbar toolbar, int width, int height) {
        int size = View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY);
        host.measure(size, size);
        host.layout(0, 0, 360, 360);
        var bounds = toolbar.pillBounds();
        assertEquals(width, bounds.width());
        assertEquals(height, bounds.height());
        bounds.offset(toolbar.getLeft(), toolbar.getTop());
        var bitmap = Bitmap.createBitmap(360, 360, Bitmap.Config.ARGB_8888);
        host.draw(new Canvas(bitmap));

        int midX = bounds.centerX();
        int midY = bounds.centerY();
        assertTrue(Color.red(bitmap.getPixel(midX, bounds.top - 3)) > 10);
        assertTrue(Color.red(bitmap.getPixel(midX, bounds.bottom + 2)) > 10);
        assertTrue(Color.red(bitmap.getPixel(bounds.left - 3, midY)) > 10);
        assertTrue(Color.red(bitmap.getPixel(bounds.right + 2, midY)) > 10);
        assertEquals(Color.BLACK, bitmap.getPixel(bounds.left, bounds.top));
        assertEquals(Color.BLACK, bitmap.getPixel(midX, bounds.top - 8));

        // Bracket the diagonal sample with straight-edge samples to allow for pixel rounding.
        float radius = height / 2f;
        int diagonal = Math.round((float) ((radius + 2.5f) / Math.sqrt(2) - .5f));
        int curved = Color.red(bitmap.getPixel(bounds.left + (int) radius - diagonal - 1, midY - diagonal - 1));
        assertTrue(curved >= Color.red(bitmap.getPixel(midX, bounds.top - 4)));
        assertTrue(curved <= Color.red(bitmap.getPixel(midX, bounds.top - 2)));
    }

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

    @Test public void pillDismissalLeavesNoDrawableBlobInsideStatusBar() {
        var activity = Robolectric.buildActivity(BrowserActivity.class).get();
        var bar = activity.toolbar = new PageToolbar(activity, true, () -> {});
        bar.layout(0, 60, 360, 116);
        activity.pageControls.barHidden = true;
        ReflectionHelpers.callInstanceMethod(activity.pageControls, "animateReveal",
                ClassParameter.from(PageToolbar.class, bar), ClassParameter.from(float.class, -88f),
                ClassParameter.from(boolean.class, true));
        ValueAnimator animation = ReflectionHelpers.getField(activity.pageControls, "reveal");
        animation.end();
        // Translation alone leaves half the collapsed pill on-screen.
        assertTrue(bar.getBottom() + bar.getTranslationY() > 0);
        assertEquals(View.INVISIBLE, bar.getVisibility());
    }

    @Test public void revealRequiresHiddenBarAtTouchStart() {
        var swipe = new PageToolbar.RevealSwipe(RuntimeEnvironment.getApplication());
        assertFalse(reveal(swipe, MotionEvent.ACTION_DOWN, 0, 10, 600, false));
        assertFalse(reveal(swipe, MotionEvent.ACTION_MOVE, 300, 10, 100));
        assertFalse(reveal(swipe, MotionEvent.ACTION_UP, 400, 10, 50));
        assertFalse(reveal(swipe, MotionEvent.ACTION_DOWN, 0, 10, 600));
        assertTrue(reveal(swipe, MotionEvent.ACTION_MOVE, 300, 10, 100));
    }

    private static boolean reveal(PageToolbar.RevealSwipe swipe, int action, long time, float x, float y) {
        return reveal(swipe, action, time, x, y, true);
    }

    private static boolean reveal(PageToolbar.RevealSwipe swipe, int action, long time, float x, float y, boolean hidden) {
        var pointer = new MotionEvent.PointerProperties();
        pointer.toolType = MotionEvent.TOOL_TYPE_FINGER;
        var coords = new MotionEvent.PointerCoords();
        coords.x = x;
        coords.y = y;
        MotionEvent event = MotionEvent.obtain(0, time, action, 1,
                new MotionEvent.PointerProperties[]{pointer}, new MotionEvent.PointerCoords[]{coords},
                0, 0, 1, 1, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0);
        try {
            return swipe.onTouch(event, 600, hidden);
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
