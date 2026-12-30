package org.serene.android;

import android.app.Activity;
import android.content.SharedPreferences;
import android.widget.FrameLayout;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;

import com.google.android.play.core.appupdate.AppUpdateInfo;
import com.google.android.play.core.appupdate.AppUpdateManager;
import com.google.android.play.core.appupdate.AppUpdateManagerFactory;
import com.google.android.play.core.appupdate.AppUpdateOptions;
import com.google.android.play.core.install.InstallStateUpdatedListener;
import com.google.android.play.core.install.model.AppUpdateType;
import com.google.android.play.core.install.model.InstallStatus;
import com.google.android.play.core.install.model.UpdateAvailability;

final class AppUpdates {
    static final String SOURCE = "Google Play";
    private final BrowserActivity activity;
    private final SharedPreferences prefs;
    private final UpdateBubble bubble;
    private final AppUpdateManager manager;
    private final ActivityResultLauncher<IntentSenderRequest> launcher;
    private final InstallStateUpdatedListener listener = state -> status(state.installStatus(), false);
    static final String CHECK_DESCRIPTION = "Check Google Play on launch and every 10 minutes while open";
    private final UpdateSchedule schedule;
    private boolean checking;

    AppUpdates(BrowserActivity activity, SereneChrome ui, FrameLayout host) {
        this(activity, ui, host, AppUpdateManagerFactory.create(activity));
    }

    AppUpdates(BrowserActivity activity, SereneChrome ui, FrameLayout host, AppUpdateManager manager) {
        this.activity = activity;
        schedule = new UpdateSchedule(activity, this::start);
        prefs = activity.getSharedPreferences("updates", 0);
        bubble = new UpdateBubble(host, ui, this::bubbleDismissed);
        this.manager = manager;
        launcher = activity.registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(), result -> {
            pending(result.getResultCode() == Activity.RESULT_OK);
            if (result.getResultCode() != Activity.RESULT_OK && result.getResultCode() != Activity.RESULT_CANCELED)
                error();
        });
        manager.registerListener(listener);
    }

    private void bubbleDismissed() { bubble.hide(); }

    void theme(int accent, SpaceBackdrop background) { bubble.theme(accent, background); }

    void close() {
        stop();
        manager.unregisterListener(listener);
        bubble.hide();
    }

    private boolean visible() {
        return activity.foreground && activity.privateSpace == null && !activity.isFinishing() && !activity.isDestroyed();
    }

    void start(boolean automatic) {
        if (schedule.start(automatic)) {
            query(false, true);
        } else if (prefs.getBoolean("playPending", false)) {
            query(false, false);
        }
    }

    void stop() {
        schedule.stop();
    }

    void check() { query(true, true); }

    private void pending(boolean value) {
        prefs.edit().putBoolean("playPending", value).apply();
    }

    private void query(boolean manual, boolean prompt) {
        if (checking) return;
        checking = true;
        if (prompt) schedule.checked();
        manager.getAppUpdateInfo().addOnCompleteListener(task -> {
            checking = false;
            if (!visible()) return;
            if (!task.isSuccessful()) {
                if (manual) error();
                return;
            }
            AppUpdateInfo info = task.getResult();
            if (status(info.installStatus(), manual)) return;
            pending(false);
            if (!prompt) return;
            if (info.updateAvailability() == UpdateAvailability.UPDATE_NOT_AVAILABLE) {
                if (manual) bubble.showBriefly("Up to date", SOURCE);
                return;
            }
            if (info.updateAvailability() != UpdateAvailability.UPDATE_AVAILABLE
                    || !info.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE)) {
                if (manual) error();
                return;
            }
            pending(true);
            if (!manager.startUpdateFlowForResult(info, launcher, AppUpdateOptions.newBuilder(AppUpdateType.FLEXIBLE).build())) {
                pending(false);
                if (manual) error();
            }
        });
    }

    private boolean status(int status, boolean manual) {
        switch (status) {
            case InstallStatus.DOWNLOADED:
                pending(true);
                if (visible()) bubble.show("Update ready", "Restart to finish installing", "Restart", () ->
                        manager.completeUpdate().addOnFailureListener(e -> error()));
                return true;
            case InstallStatus.PENDING:
            case InstallStatus.DOWNLOADING:
            case InstallStatus.INSTALLING:
                pending(true);
                if (manual && visible()) bubble.showBriefly("Update in progress", SOURCE);
                return true;
            case InstallStatus.FAILED:
                error();
                pending(false);
                return true;
            case InstallStatus.CANCELED:
            case InstallStatus.INSTALLED:
                pending(false);
                return true;
            default:
                return false;
        }
    }

    private void error() {
        if (visible()) bubble.showBriefly("Google Play update unavailable", "Try again later");
    }
}
