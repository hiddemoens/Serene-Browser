package org.serene.android;

import static org.junit.Assert.*;

import android.app.Activity;
import android.view.KeyEvent;
import android.view.View;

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

            SereneSheet dismissed = open(activity, space, saved);
            find(dismissed, "Texture dial").performClick();
            dismissed.dismiss();
            assertTrue(saved.isEmpty());

            SereneSheet sheet = open(activity, space, saved);
            assertFalse(find(sheet, "Save theme").isEnabled());
            find(sheet, "Add color").performClick();
            find(sheet, "Add color").performClick();
            var orb = find(sheet, "Color orb 2");
            orb.onKeyDown(KeyEvent.KEYCODE_DPAD_RIGHT, new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT));
            var dial = find(sheet, "Texture dial");
            dial.performClick();
            dial.performClick();
            dial.onKeyDown(KeyEvent.KEYCODE_DPAD_RIGHT, new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT));
            find(sheet, "Save theme").performClick();
            assertEquals(1, saved.size());
            assertEquals(2, saved.get(0).colors().length);
            assertEquals(new SpaceTexture("sand", .6875f), saved.get(0).texture());
            assertFalse(sheet.isShowing());
        }
    }

    @Test public void removingFirstOrbKeepsOtherOrbsSelectable() {
        try (var controller = Robolectric.buildActivity(Activity.class).setup()) {
            var space = new WorkspaceStore.Space("Work", "work", 1);
            List<SpaceThemeEditor.Edits> saved = new ArrayList<>();
            var sheet = open(controller.get(), space, saved);
            for (int i = 0; i < 3; i++) find(sheet, "Add color").performClick();
            var second = find(sheet, "Color orb 2");
            find(sheet, "Color orb 1").performClick();
            find(sheet, "Remove selected color").performClick();
            assertSame(second, find(sheet, "Color orb 1"));
            find(sheet, "Color orb 2").performClick();
            find(sheet, "Remove selected color").performClick();
            find(sheet, "Save theme").performClick();
            assertEquals(1, saved.get(0).colors().length);
        }
    }

    private static SereneSheet open(Activity activity, WorkspaceStore.Space space, List<SpaceThemeEditor.Edits> saved) {
        var ui = new SereneChrome(activity);
        var background = new SpaceBackdrop(space.color, space.gradient, false, null);
        var sheet = new SereneSheet(activity, ui, SereneChrome.TEXT, background, false, false,
                new View(activity), "Work theme");
        new SpaceThemeEditor(sheet, space.color, space.gradient, space.texture, space, false, saved::add);
        sheet.show();
        return sheet;
    }

    private static View find(SereneSheet sheet, String label) {
        ArrayList<View> matches = new ArrayList<>();
        sheet.body.findViewsWithText(matches, label, View.FIND_VIEWS_WITH_TEXT | View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        return matches.stream().findFirst().orElseThrow(() -> new AssertionError("Missing " + label));
    }
}
