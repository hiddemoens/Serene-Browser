package org.zenandroid;

import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.Settings;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** Browser-owned update bar. Web content never selects the URL or starts an install. */
final class AppUpdates {
    private final ComponentActivity activity;
    private final ZenChrome ui;
    private final SharedPreferences prefs;
    private final LinearLayout bar;
    private final TextView label;
    private final TextView button;
    private final File apk;
    private final ActivityResultLauncher<Intent> permission;
    // Serialize cache access even when Android recreates the activity during a download.
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Future<?> task;
    private int generation;
    private boolean manual;
    private boolean restored;
    private String verifiedVersion;

    AppUpdates(ComponentActivity activity, ZenChrome ui, LinearLayout root) {
        this.activity = activity;
        this.ui = ui;
        prefs = activity.getSharedPreferences("updates", 0);
        apk = new File(activity.getCacheDir(), "updates/Zen-Android.apk");
        permission = activity.registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (!activity.getPackageManager().canRequestPackageInstalls()) toast("Install permission was not granted");
            else if (verifiedVersion != null) install();
        });
        bar = ui.row();
        bar.setPadding(ui.dp(16), ui.dp(4), ui.dp(4), ui.dp(4));
        label = ui.text("", 14, ZenChrome.TEXT);
        bar.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        button = ui.title("", 14);
        button.setGravity(Gravity.CENTER);
        button.setPadding(ui.dp(12), 0, ui.dp(12), 0);
        bar.addView(button, new LinearLayout.LayoutParams(-2, ui.dp(48)));
        bar.addView(ui.icon(R.drawable.ic_close, ZenChrome.MUTED, "Dismiss or cancel update", this::dismiss),
                new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        bar.setVisibility(View.GONE);
        root.addView(bar, new LinearLayout.LayoutParams(-1, -2));
    }

    private void show(String text, String action, Runnable click) {
        bar.setBackgroundColor(ui.resolve(ZenChrome.PANEL));
        label.setTextColor(ui.resolve(ZenChrome.TEXT));
        label.setText(text);
        button.setVisibility(click == null ? View.GONE : View.VISIBLE);
        if (click != null) {
            button.setText(action);
            button.setTextColor(ui.resolve(ZenChrome.TEXT));
            ui.action(button, ZenChrome.SELECTED, 14, click);
        }
        bar.setVisibility(View.VISIBLE);
    }

    private void toast(String text) {
        Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
    }

    private void dismiss() {
        generation++;
        if (task != null) task.cancel(true);
        task = null;
        bar.setVisibility(View.GONE);
    }

    void close() { dismiss(); }

    // Ignore callbacks from cancelled work, including callbacks already queued on the UI thread.
    private void finish(int id, Runnable result) {
        activity.runOnUiThread(() -> {
            if (id != generation || activity.isFinishing() || activity.isDestroyed()) return;
            task = null;
            result.run();
        });
    }

    static boolean due(long now, long last) {
        return last == 0 || now < last || now - last >= TimeUnit.DAYS.toMillis(1);
    }

    void start(boolean automatic) {
        if (BuildConfig.DEBUG || task != null || bar.getVisibility() == View.VISIBLE) return;
        if (!restored) {
            restored = true;
            int id = ++generation;
            task = worker.submit(() -> {
                partialFile().delete();
                if (apk.isFile()) {
                    try {
                        String version = ZenRelease.verify(activity, apk);
                        finish(id, () -> ready(version));
                        return;
                    } catch (Exception stale) {
                        apk.delete();
                    }
                }
                finish(id, () -> {
                    if (manual) check(true);
                    else start(automatic);
                });
            });
        } else if (automatic && due(System.currentTimeMillis(), prefs.getLong("checked", 0))) {
            check(false);
        }
    }

    void check() {
        if (task != null) {
            if (bar.getVisibility() == View.GONE) {
                manual = true;
                show("Checking for updates…", null, null);
            }
            return;
        }
        check(true);
    }

    private void check(boolean requested) {
        manual = requested;
        prefs.edit().putLong("checked", System.currentTimeMillis()).apply();
        if (manual) show("Checking for updates…", null, null);
        int id = ++generation;
        task = worker.submit(() -> {
            try {
                ZenRelease release = ZenRelease.latest();
                finish(id, () -> {
                    if (release == null) {
                        dismiss();
                        if (manual) toast("Zen Android is up to date");
                    } else if (BuildConfig.DEBUG) {
                        dismiss();
                        toast("Zen Android " + release.version() + " is available. Debug builds can’t install release updates.");
                    } else if (apk.isFile() && release.version().equals(verifiedVersion)) {
                        ready(release.version());
                    } else {
                        String size = Formatter.formatShortFileSize(activity, release.size());
                        show("Zen Android " + release.version() + " · " + size, "Download", () -> download(release));
                    }
                });
            } catch (Exception error) {
                finish(id, () -> {
                    dismiss();
                    if (manual) toast(error instanceof FileNotFoundException
                            ? "No published release yet" : "Could not check GitHub for updates");
                });
            }
        });
    }

    private File partialFile() {
        return new File(activity.getCacheDir(), "zen-update-partial.apk");
    }

    private void download(ZenRelease release) {
        show("Downloading Zen Android…", null, null);
        verifiedVersion = null;
        int id = ++generation;
        task = worker.submit(() -> {
            File partial = partialFile();
            try {
                File folder = apk.getParentFile();
                if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Cache unavailable");
                apk.delete();
                if (folder.getUsableSpace() < release.size()) {
                    finish(id, () -> show("Not enough storage for update", "Retry", () -> download(release)));
                    return;
                }
                release.download(partial, percent -> activity.runOnUiThread(() -> {
                    if (id == generation) label.setText(percent == 100
                            ? "Verifying update…" : "Downloading update · " + percent + "%");
                }));
                if (!release.version().equals(ZenRelease.verify(activity, partial))) throw new SecurityException();
                if (Thread.currentThread().isInterrupted()) return;
                if (!partial.renameTo(apk)) throw new IOException("Could not save update");
                finish(id, () -> ready(release.version()));
            } catch (Exception error) {
                finish(id, () -> show("Could not download or verify update", "Retry", () -> download(release)));
            } finally {
                partial.delete();
            }
        });
    }

    private void ready(String version) {
        verifiedVersion = version;
        show("Zen Android " + version + " ready", "Install", this::install);
    }

    private void install() {
        if (!apk.isFile()) {
            dismiss();
            toast("Update file expired. Check for updates again.");
            return;
        }
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(activity, ui.light ? android.R.style.Theme_Material_Light_Dialog_Alert
                    : android.R.style.Theme_Material_Dialog_Alert)
                    .setTitle("Allow Zen to install updates")
                    .setMessage("Allow installs from Zen in Android settings. Android will still ask you to confirm each update.")
                    .setNegativeButton("Later", null)
                    .setPositiveButton("Open settings", (dialog, which) -> {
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
