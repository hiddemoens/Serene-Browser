package org.serene.android;

import android.os.Looper;
import android.widget.FrameLayout;
import com.google.android.play.core.appupdate.testing.FakeAppUpdateManager;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class PlayUpdatesTest {
    @org.junit.Before public void freshProcess() {
        org.robolectric.util.ReflectionHelpers.setStaticField(UpdateSchedule.class, "lastCheck", -1L);
        org.robolectric.util.ReflectionHelpers.setStaticField(AppUpdates.class, "declinedVersion", 0);
        org.robolectric.util.ReflectionHelpers.setStaticField(AppUpdates.class, "offeredVersion", 0);
    }

    @Test public void decliningSkipsAutomaticPromptsOnlyForThatVersion() {
        var activity = Robolectric.buildActivity(BrowserActivity.class).get();
        activity.foreground = true;
        var manager = new FakeAppUpdateManager(activity);
        var main = shadowOf(Looper.getMainLooper());
        var updates = new AppUpdates(activity, new SereneChrome(activity), new FrameLayout(activity), manager);
        manager.setUpdateAvailable(BuildConfig.VERSION_CODE + 1);
        updates.start();
        main.idle();
        assertTrue(manager.isConfirmationDialogVisible());
        manager.userRejectsUpdate();
        // FakeAppUpdateManager does not dispatch the activity result.
        updates.onUpdateResult(android.app.Activity.RESULT_CANCELED);
        updates.close();

        updates = new AppUpdates(activity, new SereneChrome(activity), new FrameLayout(activity), manager);
        updates.start();
        main.idleFor(java.time.Duration.ofMinutes(20));
        assertFalse(manager.isConfirmationDialogVisible());
        updates.check();
        main.idle();
        assertTrue(manager.isConfirmationDialogVisible());
        manager.userRejectsUpdate();
        updates.onUpdateResult(android.app.Activity.RESULT_CANCELED);
        manager.setUpdateAvailable(BuildConfig.VERSION_CODE + 2);
        main.idleFor(java.time.Duration.ofMinutes(10));
        assertTrue(manager.isConfirmationDialogVisible());
        updates.close();
    }

    @Test public void reopeningKeepsOriginalTenMinuteDeadline() {
        var activity = Robolectric.buildActivity(BrowserActivity.class).get();
        activity.foreground = true;
        activity.prefs = new BrowserPreferences(activity);
        var manager = new FakeAppUpdateManager(activity);
        var ui = new SereneChrome(activity);
        var host = new FrameLayout(activity);
        var updates = new AppUpdates(activity, ui, host, manager);
        var main = shadowOf(Looper.getMainLooper());
        updates.start();
        main.idle();
        manager.setUpdateAvailable(BuildConfig.VERSION_CODE + 1);
        main.idleFor(java.time.Duration.ofSeconds(300));
        updates.close();
        updates = new AppUpdates(activity, ui, host, manager);
        updates.start();
        main.idleFor(java.time.Duration.ofSeconds(299));
        assertFalse(manager.isConfirmationDialogVisible());
        main.idleFor(java.time.Duration.ofSeconds(1));
        assertTrue(manager.isConfirmationDialogVisible());
        manager.userRejectsUpdate();
        updates.close();
    }

    @Test public void manualCheckGetsFeedbackEvenDuringStartupCheck() {
        var activity = Robolectric.buildActivity(BrowserActivity.class).get();
        activity.foreground = true;
        var manager = new FakeAppUpdateManager(activity);
        manager.setUpdateNotAvailable();
        var host = new FrameLayout(activity);
        var updates = new AppUpdates(activity, new SereneChrome(activity), host, manager);
        updates.start();
        updates.check();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(android.view.View.VISIBLE, TestViews.action(host, "You’re up to date").getVisibility());
        updates.close();
    }

    @Test public void flexibleUpdateWaitsForRestart() {
        var activity = Robolectric.buildActivity(BrowserActivity.class).get();
        activity.foreground = true;
        var manager = new FakeAppUpdateManager(activity);
        var host = new FrameLayout(activity);
        var updates = new AppUpdates(activity, new SereneChrome(activity), host, manager);
        manager.setUpdateAvailable(BuildConfig.VERSION_CODE + 1);
        updates.start();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(manager.isConfirmationDialogVisible());
        manager.userAcceptsUpdate();
        manager.downloadStarts();
        manager.downloadCompletes();
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(manager.isInstallSplashScreenVisible());
        TestViews.action(host, "Restart").performClick();
        assertTrue(manager.isInstallSplashScreenVisible());
        updates.close();
    }
}
