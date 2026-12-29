package org.serene.android;

import static org.junit.Assert.assertEquals;

import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "w360dp-h800dp-port-mdpi")
public class DownloadLayoutTest {
    @Test public void phoneReservesSpaceOnlyWhileBubbleIsVisible() {
        var activity = Robolectric.buildActivity(BrowserActivity.class).get();
        activity.ui = new SereneChrome(activity);
        activity.content = new FrameLayout(activity);
        activity.content.layout(0, 0, 360, 800);
        activity.panes = new SplitPaneLayout(activity, activity.ui, page(activity), page(activity),
                (ratio, done) -> {}, resizing -> {});
        activity.content.addView(activity.panes);
        activity.toolbar = new PageToolbar(activity, false, () -> {});
        activity.content.addView(activity.toolbar, new FrameLayout.LayoutParams(-1, 56, Gravity.BOTTOM));
        var bubble = new FrameLayout(activity);
        activity.downloadControls.downloadShortcut = bubble;
        activity.content.addView(bubble, new FrameLayout.LayoutParams(46, 46));

        for (int visibility : new int[]{View.GONE, View.VISIBLE, View.GONE}) {
            bubble.setVisibility(visibility);
            activity.pageControls.sizePageBar();
            activity.content.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
            activity.content.layout(0, 0, 360, 800);
            assertEquals(12, activity.toolbar.getLeft());
            if (visibility == View.VISIBLE) {
                assertEquals(8, bubble.getLeft() - activity.toolbar.getRight());
                assertEquals(activity.toolbar.getTop() + 5, bubble.getTop());
            } else {
                assertEquals(348, activity.toolbar.getRight());
            }
        }
    }

    private PageView page(BrowserActivity activity) {
        return new PageView(activity, activity.ui, progress -> {}, distance -> false, () -> false, () -> {});
    }
}
