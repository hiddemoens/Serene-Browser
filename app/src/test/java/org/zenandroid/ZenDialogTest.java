package org.zenandroid;

import android.app.Activity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class ZenDialogTest {
    private ZenDialog popup(Activity activity, boolean light) {
        ZenChrome ui = new ZenChrome(activity);
        ui.light = light;
        return new ZenDialog(activity, ui, light ? 0xff54365a : 0xffffc5ab,
                new SpaceBackdrop(0, new int[0], light, false, null), false,
                R.drawable.ic_settings, "Settings");
    }

    @Test public void choicesHighlightSelectionAndDismissBeforeCallback() {
        try (var controller = Robolectric.buildActivity(Activity.class).setup()) {
            ZenDialog dialog = popup(controller.get(), false);
            int[] choice = {-1};
            dialog.setSingleChoiceItems(new String[]{"Top", "Bottom"}, 1, (ignored, index) -> {
                assertFalse(dialog.isShowing());
                choice[0] = index;
            }).show();
            assertTrue(((View) dialog.body.getParent()).getBackground() instanceof SpaceBackdrop);
            assertTrue(((View) dialog.body.getParent()).getClipToOutline());
            assertTrue(dialog.body.getChildAt(2).isSelected());
            dialog.body.getChildAt(1).performClick();
            assertEquals(0, choice[0]);
        }
    }

    @Test public void multiChoiceDisablesEmptyDeleteAndAllowsCancel() {
        try (var controller = Robolectric.buildActivity(Activity.class).setup()) {
            boolean[] selected = {false, false};
            ZenDialog dialog = popup(controller.get(), true);
            dialog.setMultiChoiceItems(new String[]{"History", "Cache"}, selected)
                    .cancelButton("Cancel").confirm("Delete", true, () -> fail("Cancelled")).show();
            LinearLayout actions = (LinearLayout) dialog.body.getChildAt(3);
            assertFalse(actions.getChildAt(1).isEnabled());
            dialog.body.getChildAt(2).performClick();
            assertTrue(actions.getChildAt(1).isEnabled());
            assertArrayEquals(new boolean[]{false, true}, selected);
            assertTrue(dialog.isShowing());
            actions.getChildAt(0).performClick();
            assertFalse(dialog.isShowing());
        }
    }

    @Test public void blankInputShowsInlineErrorThenKeyboardSubmitsTrimmedValue() {
        try (var controller = Robolectric.buildActivity(Activity.class).setup()) {
            ZenDialog dialog = popup(controller.get(), true);
            String[] value = {null};
            dialog.input("", true, name -> value[0] = name).show();
            EditText input = (EditText) dialog.body.getChildAt(1);
            TextView error = (TextView) dialog.body.getChildAt(2);
            input.setText("  ");
            input.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
            assertTrue(dialog.isShowing());
            assertNull(value[0]);
            assertEquals(View.VISIBLE, error.getVisibility());
            input.setText(" example.org ");
            assertEquals(View.GONE, error.getVisibility());
            input.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
            assertEquals("example.org", value[0]);
            assertFalse(dialog.isShowing());
        }
    }
}
