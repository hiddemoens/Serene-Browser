package org.serene.android;

import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class WorkspaceDragTest {
    @Test public void actionsFollowAddressRowAcrossDockFloatAndResize() {
        var context = RuntimeEnvironment.getApplication();
        FrameLayout host = new FrameLayout(context);
        FrameLayout sidebar = new FrameLayout(context);
        View address = new View(context);
        host.addView(sidebar);
        sidebar.addView(address);
        host.layout(0, 0, 1200, 800);
        sidebar.layout(0, 32, 300, 780);
        address.layout(0, 58, 300, 120);
        var docked = WorkspaceDrag.sidebarActionSlot(host, address);
        assertEquals(0, docked.leftMargin);
        assertEquals(90, docked.topMargin);
        assertEquals(300, docked.width);
        assertEquals(62, docked.height);

        host.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        sidebar.layout(808, 56, 1188, 756);
        address.layout(0, 58, 380, 120);
        var floating = WorkspaceDrag.sidebarActionSlot(host, address);
        assertEquals(Gravity.LEFT | Gravity.TOP, floating.gravity);
        assertEquals(808, floating.leftMargin);
        assertEquals(114, floating.topMargin);
        assertEquals(380, floating.width);
        assertEquals(62, floating.height);
    }
}
