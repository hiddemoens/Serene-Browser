package org.serene.android;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

final class UpdateSchedule {
    private static final long INTERVAL = TimeUnit.MINUTES.toMillis(10);
    // Shared across activity recreation, cleared on process death.
    private static long lastCheck = -1;
    private final Handler timer = new Handler(Looper.getMainLooper());
    private final Runnable tick;

    UpdateSchedule(BrowserActivity activity, Consumer<Boolean> start) {
        tick = () -> {
            if (activity.foreground && activity.privateSpace == null && !activity.isFinishing()
                    && !activity.isDestroyed()) start.accept(activity.prefs.enabled("updateChecks", true));
        };
    }

    boolean start(boolean automatic) {
        stop();
        long remaining = lastCheck < 0 ? 0 : INTERVAL - (SystemClock.elapsedRealtime() - lastCheck);
        timer.postDelayed(tick, remaining > 0 ? remaining : INTERVAL);
        return automatic && remaining <= 0;
    }

    void checked() {
        lastCheck = SystemClock.elapsedRealtime();
    }

    void stop() {
        timer.removeCallbacks(tick);
    }
}
