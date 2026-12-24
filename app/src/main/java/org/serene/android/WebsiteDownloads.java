package org.serene.android;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.text.format.Formatter;
import android.webkit.URLUtil;
import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import org.json.JSONArray;
import org.json.JSONException;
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

    private record Request(InputStream body, String name, String mime, long size, String privateSession) {}

    private final ComponentActivity activity;
    private final Consumer<String> message;
    private final Consumer<Boolean> changed;
    private final SharedPreferences history;
    private final ActivityResultLauncher<Intent> saveAs;
    private final ArrayDeque<Request> waiting = new ArrayDeque<>();
    private final HashMap<String, String> progress = new HashMap<>();
    private final HashMap<String, Entry> privateEntries = new HashMap<>();
    private String privateSession;
    private Request pending;
    private boolean resumed;
    private boolean closed;

    WebsiteDownloads(ComponentActivity activity, Consumer<String> message, Consumer<Boolean> changed) {
        this.activity = activity;
        this.message = message;
        this.changed = changed;
        history = activity.getSharedPreferences("websiteDownloads", Activity.MODE_PRIVATE);
        saveAs = activity.registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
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

    void resume() {
        resumed = true;
        showNextPicker();
    }

    void pause() {
        resumed = false;
    }

    void save(WebResponse response, String privateSession) {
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
        enqueue(new Request(response.body, filename, mime, size, privateSession));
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
                save(response, privateSession);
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
        waiting.addLast(request);
        showNextPicker();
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
            if (access != 0) {
                try {
                    activity.getContentResolver().takePersistableUriPermission(target, access);
                } catch (SecurityException ignored) {}
            }
            progress.put(entry.id(), DOWNLOADING);
            store(entry, DOWNLOADING);
        } else privateEntries.put(entry.id(), entry);
        changed.accept(true);
        message.accept("Downloading " + entry.name());
        new Thread(() -> write(request, entry), "Zen website download").start();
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
                        Uri.parse(row.getString(3)), status));
            } catch (JSONException ignored) {}
        });
        entries.sort(Comparator.comparingLong(Entry::started).reversed());
        return entries;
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
        try {
            activity.startActivity(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*")
                    .putExtra(DocumentsContract.EXTRA_INITIAL_URI, entry.uri()));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            message.accept("Could not open Files");
        }
    }

    void delete(Entry entry) {
        new Thread(() -> {
            boolean deleted;
            try {
                deleted = DocumentsContract.deleteDocument(activity.getContentResolver(), entry.uri());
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
                if (success) changed.accept(true);
                message.accept(success ? "Download deleted" : "Could not delete file. Try deleting it in Files.");
            });
        }, "Zen delete download").start();
    }

    void close() {
        closed = true;
        pause();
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

    private void store(Entry entry, String status) {
        JSONArray row = new JSONArray().put(entry.started()).put(entry.name()).put(entry.mime())
                .put(entry.uri().toString()).put(status);
        history.edit().putString(entry.id(), row.toString()).apply();
    }

    private void write(Request request, Entry entry) {
        String status;
        try (InputStream input = request.body();
             var output = activity.getContentResolver().openOutputStream(entry.uri(), "wt")) {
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
            status = SAVED;
        } catch (IOException | SecurityException failure) {
            status = FAILED;
        }
        String result = status;
        activity.runOnUiThread(() -> {
            if (request.privateSession() == null) {
                progress.remove(entry.id());
                store(entry, result);
            } else if (sessionActive(request.privateSession())) {
                updatePrivateEntry(entry, result);
            }
            if (sessionActive(request.privateSession())) {
                changed.accept(true);
                message.accept(SAVED.equals(result) ? "Download saved" : "Could not save download");
            }
        });
    }

    private void reportProgress(Request request, Entry entry, long downloaded) {
        activity.runOnUiThread(() -> {
            if (!sessionActive(request.privateSession())) return;
            String bytes = Formatter.formatShortFileSize(activity, downloaded);
            String total = request.size() > 0 ? " of " + Formatter.formatShortFileSize(activity, request.size()) : "";
            String status = DOWNLOADING + " · " + bytes + total;
            if (request.privateSession() == null) progress.put(entry.id(), status);
            else updatePrivateEntry(entry, status);
            changed.accept(false);
        });
    }

    private void updatePrivateEntry(Entry entry, String status) {
        privateEntries.put(entry.id(), new Entry(entry.id(), entry.started(), entry.name(),
                entry.mime(), entry.uri(), status));
    }
}
