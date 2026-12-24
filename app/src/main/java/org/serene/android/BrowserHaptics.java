package org.serene.android;

import android.content.Context;
import android.media.AudioAttributes;
import android.os.Build;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.provider.Settings;
import android.view.HapticFeedbackConstants;
import android.view.View;

final class BrowserHaptics {
    private static final int[] AMPLITUDES = {0, 33, 45, 58, 74, 92, 113, 139, 170, 208, 255};
    private static final int[] PLATFORM_LEVELS = {0, 3, 7};
    private final BrowserPreferences prefs;
    private final Vibrator vibrator;
    private final boolean adjustable;

    @SuppressWarnings("deprecation")
    BrowserHaptics(Context context) {
        prefs = new BrowserPreferences(context);
        if (Build.VERSION.SDK_INT >= 31) {
            VibratorManager manager = context.getSystemService(VibratorManager.class);
            vibrator = manager == null ? null : manager.getDefaultVibrator();
        } else {
            vibrator = context.getSystemService(Vibrator.class);
        }
        adjustable = vibrator != null && vibrator.hasAmplitudeControl();
    }

    int steps() {
        return adjustable ? AMPLITUDES.length - 1 : PLATFORM_LEVELS.length - 1;
    }

    int stepForStrength(int strength) {
        if (adjustable) return Math.max(0, Math.min(strength, steps()));
        return strength == 0 ? 0 : strength < 5 ? 1 : 2;
    }

    int strengthForStep(int step) {
        return adjustable ? step : PLATFORM_LEVELS[step];
    }

    String label(int step) {
        if (step == 0) return "Off";
        if (!adjustable) return step == 1 ? "Subtle" : "Standard";
        return step + " / " + steps();
    }

    void play(View source) {
        play(source, prefs.hapticStrength());
    }

    @SuppressWarnings("deprecation")
    void play(View source, int strength) {
        int step = stepForStrength(strength);
        if (step == 0 || !source.isHapticFeedbackEnabled()) return;
        if (adjustable) {
            if (Settings.System.getInt(source.getContext().getContentResolver(),
                    Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 0) return;
            VibrationEffect pulse = VibrationEffect.createOneShot(12, AMPLITUDES[step]);
            if (Build.VERSION.SDK_INT >= 33) {
                vibrator.vibrate(pulse, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH));
            } else {
                vibrator.vibrate(pulse, new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build());
            }
        } else {
            int feedback;
            if (Build.VERSION.SDK_INT >= 34) {
                feedback = step == 1 ? HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
                        : HapticFeedbackConstants.SEGMENT_TICK;
            } else {
                feedback = step == 1 ? HapticFeedbackConstants.CLOCK_TICK : HapticFeedbackConstants.VIRTUAL_KEY;
            }
            source.performHapticFeedback(feedback);
        }
    }
}
