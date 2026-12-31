package org.serene.android;

import static org.junit.Assert.assertEquals;

import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "sw800dp-w1200dp-h800dp-mdpi")
public class SidebarTapTest {
    @Test public void outsideTapReachesPageAndKeepsSidebarFloating() {
        var activity = Robolectric.buildActivity(BrowserActivity.class).get();
        activity.ui = new SereneChrome(activity);
        activity.screen = BrowserActivity.Screen.PAGE;
        activity.sidebarController.sidebarPresentation = WorkspaceSidebar.Presentation.FLOATING;
        var host = new FrameLayout(activity);
        var page = new View(activity);
        var actions = new ArrayList<Integer>();
        page.setOnTouchListener((v, event) -> {
            actions.add(event.getActionMasked());
            return true;
        });
        host.addView(page);
        activity.workspaceSidebar = new LinearLayout(activity);
        host.addView(activity.workspaceSidebar, 300, 600);
        activity.root = new LinearLayout(activity);
        activity.root.addView(host, -1, -1);
        activity.setContentView(activity.root);
        View decor = activity.getWindow().getDecorView();
        decor.measure(View.MeasureSpec.makeMeasureSpec(1200, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, 1200, 800);
        for (int action : List.of(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            MotionEvent event = MotionEvent.obtain(0, 10, action, 700, 300, 0);
            activity.dispatchTouchEvent(event);
            event.recycle();
        }
        assertEquals(List.of(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP), actions);
        assertEquals(WorkspaceSidebar.Presentation.FLOATING, activity.sidebarController.sidebarPresentation);
    }
}
