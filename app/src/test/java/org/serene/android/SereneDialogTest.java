package org.serene.android;

import static org.serene.android.TestViews.action;

import android.app.Activity;
import android.widget.EditText;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class SereneDialogTest {
    private SereneDialog popup(Activity activity, boolean light) {
        SereneChrome ui = new SereneChrome(activity);
        ui.light = light;
        return new SereneDialog(activity, ui, light ? 0xff54365a : 0xffffc5ab,
                new SpaceBackdrop(0, new int[0], light, null), false,
                R.drawable.ic_settings, "Settings");
    }

    @Test public void choiceDispatchesSelectionAfterClosing() {
        try (var controller = Robolectric.buildActivity(Activity.class).setup()) {
            SereneDialog dialog = popup(controller.get(), false);
            int[] choice = {-1};
            dialog.setSingleChoiceItems(new String[]{"Top", "Bottom"}, 1, (ignored, index) -> {
                assertFalse(dialog.isShowing());
                choice[0] = index;
            }).show();
            assertTrue(action(dialog.body, "Bottom").isSelected());
            action(dialog.body, "Top").performClick();
            assertEquals(0, choice[0]);
        }
    }

    @Test public void multiChoiceDisablesEmptyDeleteAndAllowsCancel() {
        try (var controller = Robolectric.buildActivity(Activity.class).setup()) {
            boolean[] selected = {false, false};
            SereneDialog dialog = popup(controller.get(), true);
            dialog.setMultiChoiceItems(new String[]{"History", "Cache"}, selected)
                    .cancelButton("Cancel").confirm("Delete", true, () -> fail("Cancelled")).show();
            assertFalse(action(dialog.body, "Delete").isEnabled());
            action(dialog.body, "Cache").performClick();
            assertTrue(action(dialog.body, "Delete").isEnabled());
            assertArrayEquals(new boolean[]{false, true}, selected);
            assertTrue(dialog.isShowing());
            action(dialog.body, "Cancel").performClick();
            assertFalse(dialog.isShowing());
        }
    }

    @Test public void keyboardRejectsBlankInputAndSubmitsTrimmedValue() {
        try (var controller = Robolectric.buildActivity(Activity.class).setup()) {
            SereneDialog dialog = popup(controller.get(), true);
            String[] value = {null};
            dialog.input("", true, name -> value[0] = name).show();
            EditText input = TestViews.byType(dialog.body, EditText.class);
            input.setText("  ");
            input.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
            assertTrue(dialog.isShowing());
            assertNull(value[0]);
            input.setText(" example.org ");
            input.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
            assertEquals("example.org", value[0]);
            assertFalse(dialog.isShowing());
        }
    }
}
