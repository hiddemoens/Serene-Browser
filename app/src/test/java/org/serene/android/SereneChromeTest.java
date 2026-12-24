package org.serene.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Looper;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.provider.Settings;
import android.view.View;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {31, 35})
public class SereneChromeTest {
    @Test public void searchSurfaceRadiusFollowsItsBounds() {
        var ui = new SereneChrome(RuntimeEnvironment.getApplication());
        var pill = (GradientDrawable) ui.pillSurface(SereneChrome.TILE);

        pill.setBounds(0, 0, 240, 48);
        assertEquals(24, pill.getCornerRadius(), 0f);
        pill.setBounds(0, 0, 360, 57);
        assertEquals(28.5f, pill.getCornerRadius(), 0f);
    }

    private static final class Control extends View {
        int pulses;

        Control(Context context) {
            super(context);
        }

        @Override public boolean performHapticFeedback(int constant) {
            if (!isHapticFeedbackEnabled()) return false;
            pulses++;
            return true;
        }
    }

    @Test public void clickPlaysOnceBeforeRunningAndReadsCurrentStrength() {
        try (var controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            BrowserPreferences prefs = new BrowserPreferences(activity);
            SereneChrome ui = new SereneChrome(activity);
            Control button = new Control(activity);
            AtomicInteger calls = new AtomicInteger();
            ui.action(button, Color.TRANSPARENT, 12, () -> {
                assertEquals(1, button.pulses);
                calls.incrementAndGet();
            });

            button.performClick();
            prefs.choose("hapticStrength", 0);
            button.performClick();
            button.setEnabled(false);
            button.performClick();

            assertEquals(1, button.pulses);
            assertEquals(2, calls.get());
        }
    }

    @Test public void longPressPlaysOnceAndLeavesNextClickEnabled() {
        try (var controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            SereneChrome ui = new SereneChrome(activity);
            Control tile = new Control(activity);
            activity.setContentView(tile);
            AtomicInteger presses = new AtomicInteger();
            ui.bindClick(tile, presses::incrementAndGet);
            ui.bindLongClick(tile, presses::incrementAndGet);

            assertTrue(tile.performLongClick());
            assertEquals(1, tile.pulses);
            shadowOf(Looper.getMainLooper()).idle();
            tile.performClick();
            assertEquals(2, tile.pulses);

            new BrowserPreferences(activity).choose("hapticStrength", 0);
            assertTrue(tile.performLongClick());
            assertEquals(2, tile.pulses);
            assertEquals(3, presses.get());
        }
    }

    @Test public void amplitudeControlledPulseRespectsAndroidTouchFeedback() {
        try (var controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            Vibrator vibrator = activity.getSystemService(VibratorManager.class).getDefaultVibrator();
            var motor = shadowOf(vibrator);
            motor.setHasAmplitudeControl(true);
            SereneChrome ui = new SereneChrome(activity);
            Control button = new Control(activity);
            ui.bindClick(button, () -> {});

            Settings.System.putInt(activity.getContentResolver(), Settings.System.HAPTIC_FEEDBACK_ENABLED, 0);
            button.performClick();
            assertFalse(motor.isVibrating());

            Settings.System.putInt(activity.getContentResolver(), Settings.System.HAPTIC_FEEDBACK_ENABLED, 1);
            button.performClick();
            assertTrue(motor.isVibrating());
            assertEquals(0, button.pulses);
        }
    }
}
