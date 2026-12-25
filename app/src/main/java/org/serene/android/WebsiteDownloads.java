package org.serene.android;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.PointF;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.text.format.Formatter;
import android.webkit.URLUtil;
import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoWebExecutor;
import org.mozilla.geckoview.WebRequest;
import org.mozilla.geckoview.WebResponse;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

final class WebsiteDownloads {
    private static final String DOWNLOADING = "Downloading";
    private static final String SAVED = "Saved";
    private static final String FAILED = "Download failed";
    record Entry(String id, long started, String name, String mime, Uri uri, String status) {
        boolean complete() { return SAVED.equals(status); }
    }

    enum TransferState { ACTIVE, SAVED, FAILED }

    record Transfer(String id, String privateSession, long bytes, long total, TransferState state) {
        float fraction() {
            if (state == TransferState.SAVED) return 1f;
            return total > 0 ? Math.min(1f, (float) bytes / total) : -1f;
        }
    }

    interface Changes {
        void update(boolean rebuild, boolean downloadStarted, PointF origin);
    }

    private record Request(InputStream body, String name, String mime, long size, String privateSession,
                           PointF origin) {}

    private final ComponentActivity activity;
    private final Consumer<String> message;
    private final Changes changed;
    private final SharedPreferences history;
    private final ActivityResultLauncher<Intent> saveAs;
    private final ArrayDeque<Request> waiting = new ArrayDeque<>();
    private final HashMap<String, String> progress = new HashMap<>();
    private final HashMap<String, Entry> privateEntries = new HashMap<>();
    private final LinkedHashMap<String, Transfer> transfers = new LinkedHashMap<>();
    private Transfer lastFinished;
    private String privateSession;
    private Request pending;
    private boolean resumed;
    private boolean closed;

    WebsiteDownloads(ComponentActivity activity, Consumer<String> message, Changes changed) {
        this.activity = activity;
        this.message = message;
        this.changed = changed;
        history = activity.getSharedPreferences("websiteDownloads", Activity.MODE_PRIVATE);
        saveAs = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ? null
                : activity.registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            Request download = pending;
            pending = null;
            if (download != null) {
                Intent data = result.getData();
                Uri target = data == null ? null : data.getData();
                if (sessionActive(download.privateSession()) && result.getResultCode() == Activity.RESULT_OK
                        && target != null && "content".equals(target.getScheme())) {
                    start(download, target, data.getFlags());
                } else {
                    discard(download.body());
                }
            }
            showNextPicker();
        });
    }

    void beginPrivateSession(String id) {
        privateSession = id;
    }

    void endPrivateSession() {
        privateSession = null;
        privateEntries.clear();
        transfers.values().removeIf(transfer -> transfer.privateSession() != null);
        if (lastFinished != null && lastFinished.privateSession() != null) lastFinished = null;
        if (!closed) changed.update(false, false, null);
        if (pending != null && pending.privateSession() != null) discard(pending.body());
        waiting.removeIf(request -> {
            if (request.privateSession() == null) return false;
            discard(request.body());
            return true;
        });
    }

    private boolean sessionActive(String id) {
        return !closed && (id == null || Objects.equals(id, privateSession));
    }

    void resumePicker() {
        resumed = true;
        showNextPicker();
    }

    void pausePicker() {
        resumed = false;
    }

    void save(WebResponse response, String privateSession, PointF origin) {
        if (response.body == null) return;
        String mime = response.headers.get("Content-Type");
        mime = mime == null ? "application/octet-stream" : mime.split(";", 2)[0].trim();
        if (!mime.matches("[a-zA-Z0-9!#$&^_.+-]+/[a-zA-Z0-9!#$&^_.+-]+")) mime = "application/octet-stream";
        String filename = URLUtil.guessFileName(response.uri, response.headers.get("Content-Disposition"), mime);
        long size = -1;
        try {
            String length = response.headers.get("Content-Length");
            if (length != null && response.headers.get("Content-Encoding") == null) size = Long.parseLong(length);
        } catch (NumberFormatException ignored) {}
        enqueue(new Request(response.body, filename, mime, size, privateSession, origin));
    }

    static boolean canSaveImage(String url) {
        Uri uri = Uri.parse(url).normalizeScheme();
        return ("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()))
                && uri.getHost() != null && uri.getUserInfo() == null;
    }

    void saveImage(GeckoRuntime runtime, String url, String privateSession) {
        // Use an anonymous request so fetching an image never borrows cookies from another Container.
        int flags = GeckoWebExecutor.FETCH_FLAGS_ANONYMOUS;
        if (privateSession != null) flags |= GeckoWebExecutor.FETCH_FLAGS_PRIVATE;
        new GeckoWebExecutor(runtime).fetch(new WebRequest(url), flags).accept(response -> {
            String type = response.headers.get("Content-Type");
            if (response.statusCode >= 200 && response.statusCode < 300 && type != null
                    && type.toLowerCase(java.util.Locale.ROOT).startsWith("image/")) {
                save(response, privateSession, null);
            } else {
                discard(response);
                if (sessionActive(privateSession)) message.accept("Could not save this image");
            }
        }, error -> {
            if (sessionActive(privateSession)) message.accept("Could not save this image");
        });
    }

    private void enqueue(Request request) {
        if (!sessionActive(request.privateSession())) {
            discard(request.body());
            return;
        }
        if (saveAs == null) {
            start(request, null, 0);
        } else {
            waiting.addLast(request);
            showNextPicker();
        }
    }

    private void showNextPicker() {
        while (resumed && pending == null && !waiting.isEmpty()) {
            pending = waiting.removeFirst();
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(pending.mime()).putExtra(Intent.EXTRA_TITLE, pending.name());
            try {
                saveAs.launch(intent);
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                discard(pending.body());
                pending = null;
                message.accept("File picker unavailable");
            }
        }
    }

    private void start(Request request, Uri target, int grants) {
        Entry entry = new Entry(UUID.randomUUID().toString(), System.currentTimeMillis(),
                request.name(), request.mime(), target, DOWNLOADING);
        if (request.privateSession() == null) {
            int access = grants & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            if (target != null && access != 0) {
                try {
                    activity.getContentResolver().takePersistableUriPermission(target, access);
                } catch (SecurityException ignored) {}
            }
            progress.put(entry.id(), DOWNLOADING);
            store(entry);
        } else privateEntries.put(entry.id(), entry);
        transfers.put(entry.id(), new Transfer(entry.id(), request.privateSession(), 0, request.size(),
                TransferState.ACTIVE));
        changed.update(true, true, request.origin());
        new Thread(() -> write(request, entry), "Serene website download").start();
    }

    List<Entry> entries() {
        List<Entry> entries = new ArrayList<>(privateEntries.values());
        history.getAll().forEach((id, raw) -> {
            if (!(raw instanceof String json)) return;
            try {
                JSONArray row = new JSONArray(json);
                String status = row.getString(4);
                if (DOWNLOADING.equals(status)) status = progress.getOrDefault(id, "Download interrupted");
                entries.add(new Entry(id, row.getLong(0), row.getString(1), row.getString(2),
                        row.isNull(3) ? null : Uri.parse(row.getString(3)), status));
            } catch (JSONException ignored) {}
        });
        entries.sort(Comparator.comparingLong(Entry::started).reversed());
        return entries;
    }

    Transfer transfer() {
        Transfer visible = lastFinished;
        for (Transfer active : transfers.values()) visible = active;
        return visible;
    }

    void open(Entry entry) {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(entry.uri(), entry.mime()).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            message.accept("Could not open this download");
        }
    }

    void viewInFiles(Entry entry) {
        Uri location = MediaStore.AUTHORITY.equals(entry.uri().getAuthority())
                ? DocumentsContract.buildRootUri("com.android.providers.downloads.documents", "downloads")
                : entry.uri();
        try {
            activity.startActivity(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*")
                    .putExtra(DocumentsContract.EXTRA_INITIAL_URI, location));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            message.accept("Could not open Files");
        }
    }

    void delete(Entry entry) {
        new Thread(() -> {
            boolean deleted;
            try {
                var resolver = activity.getContentResolver();
                deleted = MediaStore.AUTHORITY.equals(entry.uri().getAuthority())
                        ? resolver.delete(entry.uri(), null, null) > 0
                        : DocumentsContract.deleteDocument(resolver, entry.uri());
            } catch (IOException | SecurityException | IllegalArgumentException | UnsupportedOperationException failure) {
                deleted = false;
            }
            boolean success = deleted;
            activity.runOnUiThread(() -> {
                if (success) {
                    privateEntries.remove(entry.id());
                    history.edit().remove(entry.id()).apply();
                }
                if (closed) return;
                if (success) changed.update(true, false, null);
                message.accept(success ? "Download deleted" : "Could not delete file. Try deleting it in Files.");
            });
        }, "Serene delete download").start();
    }

    void close() {
        closed = true;
        pausePicker();
        if (pending != null) discard(pending.body());
        pending = null;
        while (!waiting.isEmpty()) discard(waiting.removeFirst().body());
    }

    static void discard(WebResponse response) {
        discard(response.body);
    }

    private static void discard(InputStream body) {
        if (body == null) return;
        try { body.close(); } catch (IOException ignored) {}
    }

    private void store(Entry entry) {
        JSONArray row = new JSONArray().put(entry.started()).put(entry.name()).put(entry.mime())
                .put(entry.uri() == null ? JSONObject.NULL : entry.uri().toString()).put(entry.status());
        history.edit().putString(entry.id(), row.toString()).apply();
    }

    private void write(Request request, Entry entry) {
        var resolver = activity.getContentResolver();
        Uri target = entry.uri();
        boolean automatic = target == null;
        String name = entry.name();
        String status = FAILED;
        try {
            try (InputStream input = request.body()) {
                if (target == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    var values = new ContentValues();
                    values.put(MediaStore.Downloads.DISPLAY_NAME, name);
                    values.put(MediaStore.Downloads.MIME_TYPE, entry.mime());
                    values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/");
                    values.put(MediaStore.Downloads.IS_PENDING, 1);
                    target = resolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values);
                    if (target == null) throw new IOException("Unable to create download");
                }
                try (var output = resolver.openOutputStream(target, "wt")) {
                    if (output == null) throw new IOException("Unable to open destination");
                    byte[] buffer = new byte[16384];
                    long downloaded = 0;
                    long updated = android.os.SystemClock.elapsedRealtime();
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        output.write(buffer, 0, count);
                        downloaded += count;
                        long now = android.os.SystemClock.elapsedRealtime();
                        if (now - updated >= 500) {
                            reportProgress(request, entry, downloaded);
                            updated = now;
                        }
                    }
                }
            }
            if (automatic) {
                var values = new ContentValues();
                values.put(MediaStore.Downloads.IS_PENDING, 0);
                if (resolver.update(target, values, null, null) == 0) throw new IOException("Unable to publish download");
                name = savedName(target, name);
            }
            status = SAVED;
        } catch (IOException | SecurityException | IllegalArgumentException | UnsupportedOperationException failure) {
            if (automatic && target != null) {
                try {
                    resolver.delete(target, null, null);
                } catch (SecurityException | IllegalArgumentException | UnsupportedOperationException ignored) {}
                target = null;
            }
        }
        Entry result = new Entry(entry.id(), entry.started(), name, entry.mime(), target, status);
        activity.runOnUiThread(() -> {
            if (request.privateSession() == null) {
                progress.remove(entry.id());
                store(result);
            } else if (sessionActive(request.privateSession())) {
                privateEntries.put(result.id(), result);
            }
            if (sessionActive(request.privateSession())) {
                transfers.remove(result.id());
                lastFinished = new Transfer(result.id(), request.privateSession(), 0, request.size(),
                        result.complete() ? TransferState.SAVED : TransferState.FAILED);
                changed.update(true, false, null);
                message.accept(result.complete() ? "Download saved" : "Could not save download");
            }
        });
    }

    private String savedName(Uri target, String fallback) {
        try (var row = activity.getContentResolver().query(target,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (row != null && row.moveToFirst() && !row.isNull(0)) return row.getString(0);
        } catch (SecurityException | IllegalArgumentException | UnsupportedOperationException ignored) {}
        return fallback;
    }

    private void reportProgress(Request request, Entry entry, long downloaded) {
        activity.runOnUiThread(() -> {
            if (!sessionActive(request.privateSession())) return;
            String bytes = Formatter.formatShortFileSize(activity, downloaded);
            String total = request.size() > 0 ? " of " + Formatter.formatShortFileSize(activity, request.size()) : "";
            String status = DOWNLOADING + " · " + bytes + total;
            if (request.privateSession() == null) progress.put(entry.id(), status);
            else updatePrivateEntry(entry, status);
            transfers.put(entry.id(), new Transfer(entry.id(), request.privateSession(), downloaded, request.size(),
                    TransferState.ACTIVE));
            changed.update(false, false, null);
        });
    }

    private void updatePrivateEntry(Entry entry, String status) {
        privateEntries.put(entry.id(), new Entry(entry.id(), entry.started(), entry.name(),
                entry.mime(), entry.uri(), status));
    }
}
