package org.serene.android;

import static org.serene.android.WorkspaceStore.*;

import org.serene.android.BrowserActivity.Screen;

import android.app.KeyguardManager;
import android.net.Uri;

import org.json.JSONException;

final class LayoutTransfer {
    private final BrowserActivity activity;

    LayoutTransfer(BrowserActivity activity) {
        this.activity = activity;
    }

    void withBackupAccess(Runnable action) {
        if (activity.privateSpace != null) {
            activity.toast("Leave Private browsing to manage backups");
            return;
        }
        if (activity.store.spaces.stream().anyMatch(activity.spaceAccess.spaceLocks::requiresUnlock))
            activity.spaceAccess.authenticateSpace("Unlock Spaces to manage backups", action);
        else action.run();
    }

    void writeBackup(Uri uri) {
        final byte[] data;
        try {
            data = LayoutBackup.export(activity.store, activity.prefs, activity.hardwareShortcuts, !activity.ui.light);
        } catch (java.io.IOException | org.json.JSONException failure) {
            backupError("Could not prepare the backup", failure);
            return;
        }
        new Thread(() -> {
            try (var output = activity.getContentResolver().openOutputStream(uri, "wt")) {
                if (output == null) throw new java.io.IOException("No document output");
                output.write(data);
            } catch (java.io.IOException | SecurityException failure) {
                activity.runOnUiThread(() -> backupError("Could not save the backup", failure));
                return;
            }
            activity.runOnUiThread(() -> {
                if (!activity.isDestroyed() && !activity.isFinishing()) activity.toast("Backup saved");
            });
        }, "SereneBackupExport").start();
    }

    void readBackup(Uri uri) {
        new Thread(() -> {
            final LayoutBackup.Import backup;
            try (var input = activity.getContentResolver().openInputStream(uri)) {
                if (input == null) throw new java.io.IOException("No document input");
                backup = LayoutBackup.read(input);
            } catch (java.io.IOException | org.json.JSONException | SecurityException failure) {
                activity.runOnUiThread(() -> backupError("Could not read this Zen backup", failure));
                return;
            }
            activity.runOnUiThread(() -> {
                if (activity.isDestroyed() || activity.isFinishing()) return;
                activity.popup(R.drawable.ic_downloads, "Replace this phone’s layout?")
                        .setMessage("Restore " + backup.layout().spaces.size() + " saved Space(s). This replaces your "
                                + "current layout and backed-up settings, and closes regular tabs. Cookies, passwords, "
                                + "history and bookmarks stay on this phone. Layout changes may sync to desktop.")
                        .cancelButton("Cancel")
                        .confirm("Replace layout", true, () -> withBackupAccess(() -> restoreBackup(backup))).show();
            });
        }, "SereneBackupImport").start();
    }

    private void restoreBackup(LayoutBackup.Import backup) {
        if (activity.sync.getBusy()) {
            activity.toast("Wait for Mozilla Sync to finish, then import again");
            return;
        }
        KeyguardManager keyguard = activity.getSystemService(KeyguardManager.class);
        if (backup.layout().spaces.stream().anyMatch(space -> space.locked)
                && (keyguard == null || !keyguard.isDeviceSecure())) {
            activity.toast("Set an Android screen lock before restoring locked Spaces");
            return;
        }
        try {
            backup.applySettings(activity.prefs);
        } catch (org.json.JSONException invalid) {
            backupError("Could not restore the browser settings", invalid);
            return;
        }
        activity.workspaceFolders.liveFolders.setActive(false);
        for (var owner : activity.sessionController.sessions.values()) for (Tab tab : owner.tabs) activity.sessionController.releaseTab(tab);
        activity.sessionController.sessions.clear();
        activity.spaceAccess.spaceLocks.lockAll();
        activity.store.restoreBackupLayout(backup.layout());
        activity.hardwareShortcuts.reset();
        activity.prefs.loadHardwareShortcuts(activity.hardwareShortcuts);
        activity.ui.light = activity.prefs.light(activity);
        activity.configureWindow();
        activity.prefs.applyRuntime(BrowserActivity.runtime);
        activity.root.removeView(activity.toolbar);
        activity.pageControls.setupToolbar();
        activity.sessionController.restoreSpace();
        activity.scheduleChanges();
        activity.show(Screen.SPACE);
        activity.toast("Layout restored");
    }

    private void backupError(String message, Exception failure) {
        android.util.Log.w("SereneBrowser", message + " (" + failure.getClass().getSimpleName() + ")");
        if (!activity.isDestroyed() && !activity.isFinishing()) activity.toast(message);
    }
}
