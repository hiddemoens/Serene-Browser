package org.serene.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.AlertDialog;
import android.os.Looper;
import android.os.VibratorManager;
import android.provider.Settings;

import androidx.activity.ComponentActivity;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.mozilla.gecko.util.GeckoBundle;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSession.PromptDelegate.DateTimePrompt;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowVibrator;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class WebsitePromptsTest {
    @Test public void dateAndTimePickerActionsPlayFeedbackAndCompleteThePrompt() {
        try (var controller = Robolectric.buildActivity(ComponentActivity.class).create()) {
            ComponentActivity activity = controller.get();
            var motor = shadowOf(activity.getSystemService(VibratorManager.class).getDefaultVibrator());
            motor.setHasAmplitudeControl(true);
            Settings.System.putInt(activity.getContentResolver(), Settings.System.HAPTIC_FEEDBACK_ENABLED, 1);
            GeckoSession session = new GeckoSession();
            WebsitePrompts prompts = new WebsitePrompts(activity, new SereneChrome(activity),
                    title -> null, () -> session);
            controller.start().resume().visible();

            DateTimePrompt date = prompt(DateTimePrompt.Type.DATE, "2026-12-24");
            DateTimePrompt time = prompt(DateTimePrompt.Type.TIME, "19:30");
            for (DateTimePrompt prompt : new DateTimePrompt[]{date, time}) {
                ShadowVibrator.reset();
                prompts.onDateTimePrompt(session, prompt);
                assertNull(motor.getVibrationAttributesFromLastVibration());
                clickPickerButton(AlertDialog.BUTTON_POSITIVE);
                assertTrue(prompt.isComplete());
                GeckoBundle value = ReflectionHelpers.getField(prompt, "mResult");
                assertEquals(prompt.defaultValue, value.getString("datetime"));
                assertNotNull("Feedback for " + prompt.defaultValue, motor.getVibrationAttributesFromLastVibration());
            }

            ShadowVibrator.reset();
            DateTimePrompt cancelled = prompt(DateTimePrompt.Type.TIME, "19:30");
            prompts.onDateTimePrompt(session, cancelled);
            clickPickerButton(AlertDialog.BUTTON_NEGATIVE);
            assertTrue(cancelled.isComplete());
            assertNotNull(motor.getVibrationAttributesFromLastVibration());
        }
    }

    private static DateTimePrompt prompt(int type, String initial) {
        DateTimePrompt prompt = ReflectionHelpers.callConstructor(DateTimePrompt.class);
        ReflectionHelpers.setField(prompt, "type", type);
        ReflectionHelpers.setField(prompt, "defaultValue", initial);
        return prompt;
    }

    private static void clickPickerButton(int button) {
        AlertDialog picker = (AlertDialog) ShadowDialog.getLatestDialog();
        picker.getButton(button).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(picker.isShowing());
    }
}
