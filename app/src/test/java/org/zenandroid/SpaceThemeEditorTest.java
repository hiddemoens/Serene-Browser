package org.zenandroid;

import static org.junit.Assert.*;

import android.app.Activity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.SeekBar;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class SpaceThemeEditorTest {
    @Test public void savesGradientAndTextureTogetherAndDiscardsDismissedEdits() {
        try (var controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            var space = new WorkspaceStore.Space("Work", "work", 1);
            List<SpaceThemeEditor.Edits> saved = new ArrayList<>();

            ZenSheet dismissed = open(activity, space, saved);
            find(dismissed, "Grain texture").performClick();
            dismissed.dismiss();
            assertTrue(saved.isEmpty());

            ZenSheet sheet = open(activity, space, saved);
            assertFalse(find(sheet, "Save theme").isEnabled());
            find(sheet, "Add color").performClick();
            find(sheet, "Add color").performClick();
            find(sheet, "Sand texture").performClick();
            var slider = find(sheet, "Strength", SeekBar.class);
            slider.onKeyDown(KeyEvent.KEYCODE_DPAD_RIGHT, new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT));
            find(sheet, "Save theme").performClick();
            assertEquals(1, saved.size());
            assertEquals(2, saved.get(0).colors().length);
            assertEquals(new SpaceTexture("sand", .64f), saved.get(0).texture());
            assertFalse(sheet.isShowing());
        }
    }

    private static ZenSheet open(Activity activity, WorkspaceStore.Space space, List<SpaceThemeEditor.Edits> saved) {
        var ui = new ZenChrome(activity);
        var background = new SpaceBackdrop(space.color, space.gradient, false, false, null);
        var sheet = new ZenSheet(activity, ui, ZenChrome.TEXT, background, false, false,
                new View(activity), "Work theme");
        new SpaceThemeEditor(sheet, space.color, space.gradient, space.texture, space, false, saved::add);
        sheet.show();
        return sheet;
    }

    private static View find(ZenSheet sheet, String label) {
        return find(sheet, label, View.class);
    }

    private static <T extends View> T find(ZenSheet sheet, String label, Class<T> type) {
        ArrayList<View> matches = new ArrayList<>();
        sheet.body.findViewsWithText(matches, label, View.FIND_VIEWS_WITH_TEXT | View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        return matches.stream().filter(type::isInstance).map(type::cast).findFirst()
                .orElseThrow(() -> new AssertionError("Missing " + label));
    }
}
