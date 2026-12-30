package org.serene.android;

import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.text.format.Formatter;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Browser-owned update checks, downloads and installation. */
final class AppUpdates {
    static final String SOURCE = "GitHub Releases";
    private final BrowserActivity activity;
    private final UpdateSchedule schedule;
    private final UpdateBubble bubble;
    private final File apk;
    private final ActivityResultLauncher<Intent> permission;
    // Serialize cache access even when Android recreates the activity during a download.
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Future<?> task;
    private int generation;
    private boolean manual;
    private boolean restored;
    private String verifiedVersion;
    private String offeredVersion;
    // Survives activity recreation, cleared on process death.
    private static String dismissedVersion;

    AppUpdates(BrowserActivity activity, SereneChrome ui, FrameLayout host) {
        this.activity = activity;
        schedule = new UpdateSchedule(activity, this::start);
        apk = new File(activity.getCacheDir(), "updates/Serene-Browser.apk");
        permission = activity.registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (!activity.getPackageManager().canRequestPackageInstalls()) toast("Install permission was not granted");
            else if (verifiedVersion != null) install();
        });
        bubble = new UpdateBubble(host, ui, () -> {
            if (offeredVersion != null) dismissedVersion = offeredVersion;
            dismiss();
        });
    }

    void theme(int accent, SpaceBackdrop background) {
        bubble.theme(accent, background);
    }

    private void showChecking() {
        bubble.show("Checking for updates…", null, null, null);
        bubble.setProgress(-1);
    }

    private String versionLabel(String version) {
        return activity.getString(R.string.app_name) + " " + version;
    }

    private void toast(String text) {
        Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
    }

    private void dismiss() {
        generation++;
        if (task != null) task.cancel(true);
        task = null;
        offeredVersion = null;
        bubble.hide();
    }


    void stop() { schedule.stop(); }

    void close() { stop(); dismiss(); }

    // Ignore callbacks from cancelled work, including callbacks already queued on the UI thread.
    private void finish(int id, Runnable result) {
        activity.runOnUiThread(() -> {
            if (id != generation || activity.isFinishing() || activity.isDestroyed()) return;
            task = null;
            result.run();
        });
    }

    void start() {
        if (BuildConfig.DEBUG) return;
        boolean due = schedule.start();
        if (task != null || bubble.getVisibility() == View.VISIBLE) return;
        if (!restored) {
            restored = true;
            int id = ++generation;
            task = worker.submit(() -> {
                partialFile().delete();
                if (apk.isFile()) {
                    try {
                        String version = SereneRelease.verify(activity, apk);
                        finish(id, () -> {
                            verifiedVersion = version;
                            if (shouldOffer(version, manual)) ready(version);
                            else if (activity.foreground && activity.privateSpace == null) start();
                        });
                        return;
                    } catch (Exception stale) {
                        apk.delete();
                    }
                }
                finish(id, () -> {
                    if (manual) check(true);
                    else if (activity.foreground && activity.privateSpace == null) start();
                });
            });
        } else if (due) {
            check(false);
        }
    }

    void check() {
        if (task != null) {
            if (bubble.getVisibility() == View.GONE) {
                manual = true;
                showChecking();
            }
            return;
        }
        check(true);
    }

    private void check(boolean requested) {
        offeredVersion = null;
        manual = requested;
        schedule.checked();
        if (manual) showChecking();
        int id = ++generation;
        task = worker.submit(() -> {
            try {
                SereneRelease release = SereneRelease.latest();
                finish(id, () -> {
                    if (release != null && !shouldOffer(release.version(), manual)) return;
                    if (release == null) {
                        if (manual) bubble.showBriefly("You’re up to date",
                                versionLabel(BuildConfig.VERSION_NAME));
                    } else if (BuildConfig.DEBUG) {
                        bubble.showBriefly(versionLabel(release.version()) + " is available",
                                "Debug builds can’t install release updates.");
                    } else if (apk.isFile() && release.version().equals(verifiedVersion)) {
                        ready(release.version());
                    } else {
                        offeredVersion = release.version();
                        String size = Formatter.formatShortFileSize(activity, release.size());
                        bubble.show("Update available", versionLabel(release.version()) + " · " + size,
                                "Download", () -> download(release));
                    }
                });
            } catch (Exception error) {
                finish(id, () -> {
                    if (!manual) return;
                    String message = error instanceof FileNotFoundException
                            ? "No published release yet" : "Couldn’t check GitHub for updates";
                    bubble.showBriefly(message, null);
                });
            }
        });
    }

    private File partialFile() {
        return new File(activity.getCacheDir(), "serene-update-partial.apk");
    }

    private void download(SereneRelease release) {
        offeredVersion = null;
        bubble.show("Downloading update…", "0%", null, null);
        bubble.setProgress(0);
        verifiedVersion = null;
        int id = ++generation;
        task = worker.submit(() -> {
            File partial = partialFile();
            try {
                File folder = apk.getParentFile();
                if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Cache unavailable");
                apk.delete();
                if (folder.getUsableSpace() < release.size()) {
                    finish(id, () -> downloadFailed(release, "Not enough storage for update"));
                    return;
                }
                release.download(partial, percent -> activity.runOnUiThread(() -> {
                    if (id != generation) return;
                    if (percent == 100) {
                        bubble.show("Verifying update…", versionLabel(release.version()), null, null);
                        bubble.setProgress(-1);
                    } else {
                        bubble.setDetail(percent + "%");
                        bubble.setProgress(percent);
                    }
                }));
                if (!release.version().equals(SereneRelease.verify(activity, partial))) throw new SecurityException();
                if (Thread.currentThread().isInterrupted()) return;
                if (!partial.renameTo(apk)) throw new IOException("Could not save update");
                finish(id, () -> ready(release.version()));
            } catch (Exception error) {
                finish(id, () -> downloadFailed(release, "Couldn’t download or verify update"));
            } finally {
                partial.delete();
            }
        });
    }

    private void downloadFailed(SereneRelease release, String text) {
        bubble.show(text, null, "Retry", () -> download(release));
    }

    static boolean shouldOffer(String version, boolean requested) {
        return requested || !version.equals(dismissedVersion);
    }

    private void ready(String version) {
        offeredVersion = version;
        verifiedVersion = version;
        bubble.show("Ready to install", versionLabel(version), "Install", this::install);
    }

    private void install() {
        if (!apk.isFile()) {
            dismiss();
            toast("Update file expired. Check for updates again.");
            return;
        }
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            activity.popup(R.drawable.ic_shield, "Allow Zen to install updates")
                    .setMessage("Allow installs from Zen in Android settings. Android will still ask you to confirm each update.")
                    .cancelButton("Later")
                    .confirm("Open settings", false, () -> {
                        try {
                            permission.launch(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + activity.getPackageName())));
                        } catch (RuntimeException unavailable) {
                            toast("Open Install unknown apps in Android settings");
                        }
                    }).show();
            return;
        }
        try {
            Uri uri = UpdateProvider.getUriForFile(activity, activity.getPackageName() + ".updates", apk);
            activity.startActivity(new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (RuntimeException unavailable) {
            toast("Could not open Android installer");
        }
    }
}
