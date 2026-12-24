package org.serene.android;

import android.view.KeyEvent;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class HardwareShortcutsTest {
    @Test public void normalizesModifiersWithoutCapturingOrdinaryTyping() {
        var ctrlA = HardwareShortcuts.Chord.of(KeyEvent.KEYCODE_A, KeyEvent.META_CTRL_LEFT_ON);
        assertEquals(ctrlA, HardwareShortcuts.Chord.of(KeyEvent.KEYCODE_A,
                KeyEvent.META_CTRL_RIGHT_ON | KeyEvent.META_CAPS_LOCK_ON));
        assertNull(HardwareShortcuts.Chord.of(KeyEvent.KEYCODE_A, KeyEvent.META_SHIFT_ON));
        assertNull(HardwareShortcuts.Chord.of(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.META_CTRL_ON));
        assertNotNull(HardwareShortcuts.Chord.of(KeyEvent.KEYCODE_F3, 0));
    }

    @Test public void reassigningClearsPriorOwnerAndSurvivesRelaunch() {
        var shortcuts = new HardwareShortcuts();
        var binding = shortcuts.chord(HardwareShortcuts.Action.ADDRESS);
        shortcuts.assign(HardwareShortcuts.Action.NEW_TAB, binding);
        shortcuts.assign(HardwareShortcuts.Action.FIND, null);
        var restored = new HardwareShortcuts();
        restored.read(shortcuts.write());

        assertEquals(HardwareShortcuts.Action.NEW_TAB, restored.action(binding));
        assertNull(restored.chord(HardwareShortcuts.Action.ADDRESS));
        assertNull(restored.chord(HardwareShortcuts.Action.FIND));
        restored.reset();
        assertEquals(HardwareShortcuts.Action.ADDRESS, restored.action(binding));
        assertNotNull(restored.chord(HardwareShortcuts.Action.FIND));
    }
}
