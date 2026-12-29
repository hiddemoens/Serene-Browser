package org.serene.android;

import static org.serene.android.SereneChrome.*;
import static org.serene.android.WebLinks.*;
import static org.serene.android.WorkspaceStore.*;

import org.serene.android.BrowserActivity.Screen;

import android.net.Uri;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions;
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.function.Consumer;

final class SyncScreen {
    private final BrowserActivity activity;

    SyncScreen(BrowserActivity activity) {
        this.activity = activity;
    }

    boolean homeSyncRefreshing;

    void renderSync(BrowserSettings.SettingsRows rows) {
        LinearLayout body = rows.body;
        boolean connected = activity.sync.getConnected();
        rows.section("Mozilla account");
        if (!connected) {
            if (body != null) {
                TextView detail = activity.ui.text("Use the same Mozilla account as desktop Zen. Sign-in uses Firefox "
                        + "for Android’s public client, so Mozilla may show that name. This is an unofficial build. "
                        + "Sign-in enables sync for tabs, Spaces, bookmarks, history, passwords, and addresses.", 15, MUTED);
                detail.setLineSpacing(activity.ui.dp(4), 1f);
                detail.setPadding(activity.ui.dp(6), activity.ui.dp(5), activity.ui.dp(6), activity.ui.dp(20));
                body.addView(detail);
            }
            rows.add(R.drawable.ic_sync, "Sign in with Mozilla", "Mozilla account", () -> {
                TextView signIn = activity.ui.title(activity.sync.getBusy() ? "Connecting…" : "Sign in with Mozilla", 16);
                signIn.setTextColor(activity.ui.resolve(PANEL));
                signIn.setGravity(Gravity.CENTER);
                activity.ui.action(signIn, activity.accent(), 16, this::startSignIn);
                signIn.setEnabled(!activity.sync.getBusy());
                signIn.setLayoutParams(new LinearLayout.LayoutParams(-1, activity.ui.dp(54)));
                return signIn;
            });
            rows.row(R.drawable.ic_laptop, "Pair with desktop Zen",
                    "Open firefox.com/pair on desktop and scan its QR code", this::scanCode);
        } else {
            String last = activity.sync.getLastSync() == 0 ? "Ready to sync" :
                    "Last synced " + android.text.format.DateUtils.getRelativeTimeSpanString(activity.sync.getLastSync());
            rows.add(R.drawable.ic_sync, "Sync now", null,
                    () -> activity.browserSettings.settingRow(R.drawable.ic_sync, activity.sync.getBusy() ? "Syncing…" : "Sync now", last, this::syncNow));
            rows.add(R.drawable.ic_sync, "Automatic sync", null, () -> {
                android.widget.Switch auto = new android.widget.Switch(activity);
                auto.setText("Automatic sync");
                auto.setTextColor(activity.ui.resolve(TEXT));
                auto.setTextSize(15);
                auto.setPadding(activity.ui.dp(10), 0, activity.ui.dp(8), 0);
                auto.setChecked(activity.sync.getAutomatic());
                auto.setOnCheckedChangeListener((button, on) -> {
                    activity.ui.haptics.play(button);
                    activity.sync.setAutomatic(on);
                    activity.scheduleSync(1000L);
                });
                auto.setLayoutParams(new LinearLayout.LayoutParams(-1, activity.ui.dp(50)));
                return auto;
            });
            rows.row(R.drawable.ic_close, "Sign out", null, () ->
                    activity.popup(R.drawable.ic_sync, "Disconnect this device?")
                            .setMessage("Remove synced data and encrypted passwords from this phone, including unsynced changes. Local bookmarks, history and Spaces stay here.")
                            .cancelButton("Cancel").confirm("Sign out", true, () ->
                                    activity.sync.disconnect(error -> {
                                        if (!activity.isDestroyed()) activity.browserSettings.configureAutofill();
                                        syncFinished(error);
                                    })).show());
        }
        if (connected) {
            rows.section("Sync data");
            rows.add(R.drawable.ic_lock, "Passwords", null,
                    () -> activity.browserSettings.settingRow(R.drawable.ic_lock, "Passwords", activity.sync.getPasswordsStatus(),
                            activity.browserSettings::togglePasswords, activity.browserSettings.switchIndicator(activity.sync.getPasswordsEnabled())));
            rows.add(R.drawable.ic_home, "Addresses", null,
                    () -> activity.browserSettings.settingRow(R.drawable.ic_home, "Addresses", activity.sync.getAddressesStatus(),
                            activity.browserSettings::toggleAddresses, activity.browserSettings.switchIndicator(activity.sync.getAddressesEnabled())));
            rows.add(R.drawable.ic_bookmark, "Bookmarks", null,
                    () -> activity.browserSettings.settingRow(R.drawable.ic_bookmark, "Bookmarks", activity.sync.libraryStatus(false),
                            () -> activity.libraryScreen.toggleLibrary(false), activity.browserSettings.switchIndicator(activity.sync.getBookmarksEnabled())));
            rows.add(R.drawable.ic_history, "History", null,
                    () -> activity.browserSettings.settingRow(R.drawable.ic_history, "History", activity.sync.libraryStatus(true),
                            () -> activity.libraryScreen.toggleLibrary(true), activity.browserSettings.switchIndicator(activity.sync.getHistoryEnabled())));
        }
        rows.section("Zen Spaces");
        String tabs = "Keep open tabs in their original Spaces across devices.";
        rows.add(R.drawable.ic_tabs, "Include ordinary tabs", tabs,
                () -> activity.browserSettings.settingRow(R.drawable.ic_tabs, "Include ordinary tabs", tabs, () -> {
                    if (activity.sync.getBusy()) { activity.toast("Wait for sync to finish"); return; }
                    boolean enabled = activity.store.syncSpaceTabs();
                    activity.popup(R.drawable.ic_tabs, enabled ? "Pause tab layout sync?" : "Sync tabs in their Spaces?")
                            .setMessage(enabled
                                    ? "Stop importing and publishing ordinary tabs through Space layouts. Existing tabs stay on both devices."
                                    : "Opening, moving, reordering and closing ordinary tabs will sync across devices. Private tabs are never included.")
                            .cancelButton("Cancel").confirm(enabled ? "Pause" : "Enable", false, () -> {
                                activity.store.syncSpaceTabs(!enabled);
                                activity.scheduleChanges();
                                activity.show(Screen.SYNC);
                            }).show();
                }, activity.browserSettings.switchIndicator(activity.store.syncSpaceTabs())));
        if (body == null) return;
        if (connected) {
            String desktopUid = activity.sync.getDesktopUid();
            for (Space space : activity.store.spaces) {
                if (desktopUid == null || !DesktopSpaces.linked(activity.store, space.id, desktopUid)) continue;
                body.addView(activity.browserSettings.settingRow(activity.spaceImage(space, activity.accent()), space.name,
                        activity.store.essentialsFor(space.containerId).size() + " Essentials  ·  " + space.pins.size() + " pinned",
                        () -> activity.switchSpace(space), activity.ui.icon(R.drawable.ic_next, MUTED, null, null)));
            }
        }
        if (!activity.sync.getReceived().isEmpty()) rows.section("Sent to this device");
        for (MozillaSync.Page page : activity.sync.getReceived()) {
            if (isWebUrl(page.getUrl())) body.addView(activity.browserSettings.settingRow(R.drawable.ic_laptop, page.getTitle(), page.getDevice(),
                    () -> {
                        activity.sync.dismiss(page);
                        activity.tabMenu.openShortcut(new Shortcut(page.getTitle(), page.getUrl(), activity.store.active.containerId));
                    }));
        }

    }

    private void startSignIn() {
        startSignIn(null);
    }

    private void scanCode() {
        if (activity.sync.getBusy() || activity.sync.getConnected()) return;
        var options = new GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build();
        GmsBarcodeScanning.getClient(activity, options).startScan()
                .addOnSuccessListener(activity, result -> {
                    if (activity.screen != Screen.SYNC || activity.sync.getConnected()) return;
                    String url = result.getRawValue();
                    if (AccountLogin.pairingLink(url)) startSignIn(url);
                    else activity.toast("Scan a Mozilla pairing code from firefox.com/pair");
                })
                .addOnFailureListener(activity, error -> activity.toast("Scanner unavailable. Try signing in with email."));
    }

    private void startSignIn(String pairing) {
        if (activity.sync.getBusy() || activity.sync.getConnected()) return;
        Consumer<String> open = url -> {
            if (activity.screen != Screen.SYNC || activity.isDestroyed() || activity.isFinishing()) return;
            activity.login = new AccountLogin(activity, BrowserActivity.runtime, activity.sync, pairing != null, () -> {
                if (activity.isDestroyed() || activity.isFinishing()) return;
                activity.show(Screen.SYNC);
                if (activity.sync.getConnected()) {
                    activity.browserSettings.configureAutofill();
                    syncNow();
                }
            },
                    pairing == null ? this::startSignIn : this::scanCode);
            activity.login.open(url);
        };
        if (pairing != null && Uri.parse("https://accounts.firefox.com/?" +
                Uri.parse(pairing).getEncodedFragment()).getQueryParameter("v") != null) {
            open.accept(Uri.parse(pairing).buildUpon().appendQueryParameter("embed", "customtab").build().toString());
            return;
        }
        activity.sync.begin(pairing, open, this::syncFinished);
        activity.show(Screen.SYNC);
    }

    void syncNow() {
        syncNow(false);
    }

    private void syncNow(boolean spacesOnly) {
        syncNow(spacesOnly, false);
    }

    void syncNow(boolean spacesOnly, boolean automatic) {
        if (activity.sync.getBusy()) return;
        if (!spacesOnly) {
            activity.root.removeCallbacks(activity.automaticSync);
            activity.changesPending = false;
        }
        activity.sessionController.snapshotTabs();
        ArrayList<MozillaSync.Page> pages = new ArrayList<>();
        for (Space space : activity.store.spaces) {
            for (Shortcut page : space.pages) {
                if (SyncLibrary.Companion.webUrl(page.url())) pages.add(new MozillaSync.Page(page.title(), page.url(), ""));
            }
        }
        try {
            String uid = activity.sync.getDesktopUid();
            var sentLayout = uid == null ? null : DesktopLayoutSync.capture(activity.store, uid);
            String baseline = uid == null ? "[]" : activity.store.desktopBaseline(uid);
            var mobile = new ArrayList<>(activity.store.bookmarks);
            activity.sync.sync(pages, mobile, sentLayout, baseline, spacesOnly, automatic, error -> {
                if (activity.isDestroyed() || activity.isFinishing()) return;
                if (!spacesOnly && activity.sync.getBookmarksEnabled() && activity.sync.getBookmarksRefreshed()) {
                    if (SyncedBookmarks.merge(activity.store.bookmarks, mobile, activity.sync.getBookmarks(), activity.sync.getRemovedBookmarks()))
                        activity.store.save();
                }
                if (activity.screen == Screen.HISTORY || activity.screen == Screen.BOOKMARKS) activity.show(activity.screen);
                if (activity.sync.getDesktopRecords() != null && activity.sync.getDesktopAccount() != null) {
                    try {
                        activity.sessionController.snapshotTabs();
                        String account = activity.sync.getDesktopAccount();
                        String records = activity.sync.getDesktopRecords();
                        var currentLayout = DesktopLayoutSync.capture(activity.store, account);
                        boolean sameAccount = sentLayout != null && account.equals(sentLayout.account());
                        var aliases = DesktopLayoutSync.syncedIds(currentLayout, records);
                        if (sameAccount && !sentLayout.matches(currentLayout)) {
                            var acknowledged = new org.json.JSONArray(activity.sync.getDesktopAcknowledged());
                            activity.store.acknowledgeDesktop(account, acknowledged,
                                    DesktopLayoutSync.syncedIds(sentLayout, records).values());
                            activity.scheduleChanges();
                            syncFinished(automatic ? null : error);
                            return;
                        }
                        Space previous = activity.store.active;
                        int count = DesktopSpaces.merge(activity.store, records, account, aliases);
                        activity.workspaceFolders.reconcileLiveFolderOwnership();
                        activity.workspaceFolders.liveFolders.reconcile();
                        var imported = DesktopLayoutSync.capture(activity.store, account);
                        activity.store.acknowledgeDesktop(account, DesktopLayoutSync.baseline(imported, records), aliases.values());
                        if (!sameAccount) activity.scheduleChanges();
                        activity.essentialTiles.clearWorkspaceTiles();
                        activity.siteIcons.importIcons(records, account, aliases);
                        activity.sessionController.reconcileSyncedSessions();
                        activity.routingBridge.refreshAll();
                        if (previous != activity.store.active && activity.privateSpace == null) activity.sessionController.restoreSpace();
                        for (String id : new ArrayList<>(activity.sessionController.sessions.keySet())) {
                            if ((activity.privateSpace != null && id.equals(activity.privateSpace.id)) || activity.store.spaces.stream().anyMatch(s -> s.id.equals(id))) continue;
                            SpaceTabs owner = activity.sessionController.sessions.remove(id);
                            for (Tab tab : owner.tabs) activity.sessionController.releaseTab(tab);
                            owner.tabs.clear();
                        }
                        activity.sync.merged(count);
                        if (activity.screen == Screen.SPACE && !activity.address.hasFocus()) activity.show(activity.screen);
                        if (activity.screen == Screen.PAGE && activity.privateSpace == null) {
                            activity.sidebarController.updateWorkspaceSidebar();
                            if (activity.toolbar.getParent() == activity.content) activity.toolbar.setBackground(activity.backdrop());
                            activity.addressIcon.setColorFilter(activity.accent());
                        }
                        if (!automatic && error == null) activity.toast("Synced " + count + (count == 1 ? " Space" : " Spaces"));
                    } catch (org.json.JSONException invalid) {
                        activity.sync.merged(0);
                        if (!automatic) activity.toast("Could not read desktop Spaces");
                    }
                }
                if (error != null) activity.changesPending = true;
                syncFinished(automatic ? null : error);
            });
        } catch (org.json.JSONException invalid) {
            syncFinished("Could not prepare Spaces");
            return;
        }
        if (activity.screen == Screen.SYNC) activity.show(activity.screen);
    }

    void setHomeSyncPull(float progress) {
        activity.homeSyncOutline.setSyncPullProgress(progress);
        activity.searchLoadOutline.setSyncPullProgress(activity.toolbar.getParent() == activity.sidebarAddress ? progress : 0);
    }

    void syncFinished(String error) {
        if (activity.isDestroyed() || activity.isFinishing()) return;
        if (homeSyncRefreshing) {
            homeSyncRefreshing = false;
            setHomeSyncPull(0);
            activity.homeSyncOutline.pulseRefresh();
            if (activity.toolbar.getParent() == activity.sidebarAddress) activity.searchLoadOutline.pulseRefresh();
        }
        if (error != null) activity.toast(error);
        if (activity.screen == Screen.SYNC) activity.show(activity.screen);
    }

    void addSendTargets(SereneSheet menu, Tab tab) {
        var devices = activity.sync.getTargets();
        if (devices.isEmpty()) {
            menu.message(activity.sync.getConnected() ? "No synced devices found." : "Connect Mozilla Sync to send tabs.");
            menu.row(R.drawable.ic_sync, "Open Sync settings", true, activity.browserSettings::openSync);
            return;
        }
        for (var device : devices) {
            menu.row(R.drawable.ic_send, device.getName(), true, () -> activity.sync.send(device.getId(),
                    activity.tabTitle(tab), tab.url, error -> activity.toast(error == null ? "Tab sent" : error)));
        }
    }
}
