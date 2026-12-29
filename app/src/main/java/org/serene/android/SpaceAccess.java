package org.serene.android;

import static org.serene.android.WorkspaceStore.*;

import org.serene.android.BrowserActivity.Screen;

import android.app.KeyguardManager;
import android.os.CancellationSignal;
import android.view.WindowManager;

final class SpaceAccess {
    private final BrowserActivity activity;

    SpaceAccess(BrowserActivity activity) {
        this.activity = activity;
    }

    final SpaceLocks spaceLocks = new SpaceLocks();
    final Runnable idleSpaceLock = this::lockSpacesNow;
    CancellationSignal spaceAuthentication;

    void armSpaceLock() {
        activity.root.removeCallbacks(idleSpaceLock);
        if (activity.foreground && spaceLocks.hasUnlocked()) activity.root.postDelayed(idleSpaceLock, SpaceLocks.IDLE_TIMEOUT_MS);
    }

    void updateSpaceCaptureProtection(Screen destination) {
        int flag = android.view.WindowManager.LayoutParams.FLAG_SECURE;
        boolean lockedChoices = destination == Screen.APP_LINK_CHOICES && activity.browserSettings.settingsSpace.locked;
        boolean secure = activity.privateSpace != null || activity.currentSpace().locked || lockedChoices;
        if (((activity.getWindow().getAttributes().flags & flag) != 0) == secure) return;
        if (secure) activity.getWindow().addFlags(flag);
        else activity.getWindow().clearFlags(flag);
    }

    void lockSpacesNow() {
        activity.root.removeCallbacks(idleSpaceLock);
        if (!spaceLocks.lockAll()) return;
        if (!spaceLocks.requiresUnlock(activity.currentSpace())) {
            if (activity.screen == Screen.APP_LINK_CHOICES && spaceLocks.requiresUnlock(activity.browserSettings.settingsSpace)) {
                activity.show(Screen.SPACE_SETTINGS);
            }
            return;
        }
        if (activity.readerView != null) activity.readerView.dismiss();
        activity.hideKeyboard();
        activity.pageActions.dismissPageContextMenu();
        if (activity.miniBrowser != null) {
            activity.pageControls.discardMiniBrowser();
            if (activity.sessionController.current() == null) activity.sessionController.restoreSpace();
        }
        activity.show(Screen.SPACE);
    }

    void authenticateSpace(String title, Runnable authenticated) {
        if (spaceAuthentication != null) return;
        KeyguardManager keyguard = activity.getSystemService(KeyguardManager.class);
        if (keyguard == null || !keyguard.isDeviceSecure()) {
            activity.toast("Set an Android screen lock to lock Spaces");
            return;
        }
        spaceAuthentication = new CancellationSignal();
        activity.passwordScreen.authenticateFormFill(spaceAuthentication, title, success -> {
            spaceAuthentication = null;
            if (success && !activity.isFinishing() && !activity.isDestroyed()) authenticated.run();
        });
    }

    void unlockSpace(Space space, Runnable afterUnlock) {
        authenticateSpace("Unlock " + space.name, () -> {
            if (!activity.store.spaces.contains(space)) return;
            spaceLocks.unlockAll(activity.store.spaces);
            armSpaceLock();
            afterUnlock.run();
        });
    }
}
