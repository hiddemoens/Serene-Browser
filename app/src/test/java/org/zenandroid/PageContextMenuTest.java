package org.zenandroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.graphics.Rect;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import androidx.activity.ComponentActivity;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class PageContextMenuTest {
    @Test public void menuFollowsPressAndStaysInsidePageEdges() {
        assertEquals(new Rect(12, 40, 236, 300),
                PageContextMenu.placement(400, 800, 224, 260, 16, 30, 12, 10));
        assertEquals(new Rect(164, 490, 388, 750),
                PageContextMenu.placement(400, 800, 224, 260, 395, 760, 12, 10));
        assertEquals(new Rect(88, 110, 312, 188),
                PageContextMenu.placement(400, 200, 224, 260, 200, 100, 12, 10));
    }

    @Test public void actionDismissesOverlayAndRestoresUnderlyingAccessibility() {
        try (var controller = Robolectric.buildActivity(ComponentActivity.class).setup()) {
            var activity = controller.get();
            FrameLayout host = new FrameLayout(activity);
            View page = new View(activity);
            page.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            host.addView(page);
            activity.setContentView(host);
            host.layout(0, 0, 420, 800);
            AtomicBoolean chosen = new AtomicBoolean();
            ZenChrome chrome = new ZenChrome(activity);
            PageContextMenu menu = new PageContextMenu(host, chrome, ZenChrome.TEXT, "example.test",
                    List.of(new PageContextMenu.Item(R.drawable.ic_copy, "Copy link", () -> {
                        assertEquals(1, host.getChildCount());
                        chosen.set(true);
                    })), () -> host.removeViewAt(1));
            assertTrue(menu.open(chrome, 200, 300));
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,
                    page.getImportantForAccessibility());
            ScrollView panel = (ScrollView) menu.getChildAt(0);
            LinearLayout rows = (LinearLayout) panel.getChildAt(0);
            rows.getChildAt(2).performClick();
            assertTrue(chosen.get());
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_YES, page.getImportantForAccessibility());
        }
    }
}
