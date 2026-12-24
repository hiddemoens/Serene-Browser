package org.serene.android;

import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.mozilla.geckoview.GeckoRuntime;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;

/** Source state syncs with folders; responses, errors and dismissals stay on this device. */
final class LiveFolderLoader {
    interface Request { void close(); }
    interface Transport {
        Request fetch(String container, String source, List<String> urls, BiConsumer<JSONArray, String> complete);
    }

    static final class State {
        List<LiveFolders.Item> items = new ArrayList<>();
        final Set<String> dismissed = new HashSet<>();
        long completed;
        long successful;
        boolean loading;
        String error;

        List<LiveFolders.Item> visible() {
            List<LiveFolders.Item> visible = new ArrayList<>();
            for (var item : items) if (!dismissed.contains(item.id())) visible.add(item);
            return visible;
        }

        void success(List<LiveFolders.Item> incoming, long now) {
            if (!incoming.isEmpty()) {
                Set<String> ids = new HashSet<>();
                for (var item : incoming) ids.add(item.id());
                dismissed.retainAll(ids);
            }
            items = incoming;
            completed = successful = now;
            error = null;
        }
    }

    private static final String CACHE = "folder.";
    private final WorkspaceStore store;
    private final SharedPreferences preferences;
    private final Transport transport;
    private final BiConsumer<WorkspaceStore.Space, TabFolders.Folder> changed;
    private final Map<String, State> states = new HashMap<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Runnable wake = this::reconcile;
    private Job running;
    private boolean active;
    private boolean closed;

    private static final class Job {
        final WorkspaceStore.Space space;
        final TabFolders.Folder folder;
        final String key;
        Request request;

        Job(WorkspaceStore.Space space, TabFolders.Folder folder) {
            this.space = space;
            this.folder = folder;
            key = key(space, folder);
        }
    }

    LiveFolderLoader(WorkspaceStore store, SharedPreferences preferences, GeckoRuntime runtime,
                     BiConsumer<WorkspaceStore.Space, TabFolders.Folder> changed) {
        this(store, preferences, (container, source, urls, complete) ->
                new LiveFolderRequest(runtime, container, source, urls, complete), changed);
    }

    LiveFolderLoader(WorkspaceStore store, SharedPreferences preferences, Transport transport,
                     BiConsumer<WorkspaceStore.Space, TabFolders.Folder> changed) {
        this.store = store;
        this.preferences = preferences;
        this.transport = transport;
        this.changed = changed;
    }

    static String key(WorkspaceStore.Space space, TabFolders.Folder folder) {
        try {
            JSONObject source = new JSONObject(folder.live().toString());
            JSONObject settings = source.optJSONObject("state");
            if (settings != null) {
                settings.remove("interval");
                settings.remove("lastFetched");
                settings.remove("lastErrorId");
            }
            return CACHE + UUID.nameUUIDFromBytes((space.id + "\n" + space.containerId + "\n"
                    + folder.id() + "\n" + source).getBytes(StandardCharsets.UTF_8));
        } catch (JSONException invalid) {
            throw new IllegalStateException("Could not identify the Live Folder source", invalid);
        }
    }

    State state(WorkspaceStore.Space space, TabFolders.Folder folder) {
        return states.computeIfAbsent(key(space, folder), id -> read(id));
    }

    void setActive(boolean active) {
        this.active = active && !closed;
        if (!this.active) cancel();
        reconcile();
    }

    void reconcile() {
        handler.removeCallbacks(wake);
        if (closed) return;
        Set<String> valid = new HashSet<>();
        List<Job> folders = new ArrayList<>();
        for (var space : store.spaces) for (var folder : space.folders.folders.values()) {
            if (folder.live() != null) {
                Job job = new Job(space, folder);
                valid.add(job.key);
                folders.add(job);
            }
        }
        if (running != null && !valid.contains(running.key)) cancel();
        states.keySet().retainAll(valid);
        var editor = preferences.edit();
        for (String id : preferences.getAll().keySet()) if (id.startsWith(CACHE) && !valid.contains(id)) editor.remove(id);
        editor.apply();
        if (!active || running != null) return;
        long now = System.currentTimeMillis();
        long delay = 8 * 60 * 60 * 1000L;
        for (Job job : folders) {
            State state = state(job.space, job.folder);
            JSONObject settings = job.folder.live().optJSONObject("state");
            long interval = settings == null ? LiveFolders.DEFAULT_INTERVAL
                    : Math.min(8 * 60 * 60 * 1000L,
                            Math.max(15 * 60 * 1000L, settings.optLong("interval", LiveFolders.DEFAULT_INTERVAL)));
            long remaining = state.completed > now ? 0 : state.completed + interval - now;
            if (remaining <= 0) {
                start(job);
                return;
            }
            delay = Math.min(delay, remaining);
        }
        if (!folders.isEmpty()) handler.postDelayed(wake, delay);
    }

    void refresh(WorkspaceStore.Space space, TabFolders.Folder folder) {
        state(space, folder).completed = 0;
        reconcile();
    }

    void dismiss(WorkspaceStore.Space space, TabFolders.Folder folder, String item) {
        State state = state(space, folder);
        state.dismissed.add(item);
        save(key(space, folder), state);
        changed.accept(space, folder);
    }

    void restoreDismissed(WorkspaceStore.Space space, TabFolders.Folder folder) {
        State state = state(space, folder);
        state.dismissed.clear();
        save(key(space, folder), state);
        changed.accept(space, folder);
    }

    private void start(Job job) {
        running = job;
        State state = state(job.space, job.folder);
        state.loading = true;
        changed.accept(job.space, job.folder);
        try {
            JSONObject config = new JSONObject(job.folder.live().toString());
            JSONObject settings = LiveFolders.state(config);
            String type = config.optString("type");
            String source;
            List<String> urls;
            if ("rss".equals(type)) {
                source = LiveFolders.webAddress(settings.optString("url")).toString();
                urls = List.of();
            } else if ("github".equals(type)) {
                source = null;
                urls = LiveFolders.githubUrls(settings);
            } else throw new IOException("This Live Folder provider is not supported on Android yet");
            job.request = transport.fetch(job.space.containerId, source, urls, (responses, error) -> {
                if (!current(job)) {
                    finish(job, null, "The source changed during refresh");
                    return;
                }
                if (error != null) {
                    finish(job, null, error);
                    return;
                }
                worker.execute(() -> {
                    List<LiveFolders.Item> items;
                    try {
                        if ("rss".equals(type)) items = LiveFolders.rss(responses.getString(0), source,
                                settings, System.currentTimeMillis());
                        else {
                            Map<String, LiveFolders.Item> combined = new LinkedHashMap<>();
                            for (int i = 0; i < responses.length(); i++) {
                                for (var item : LiveFolders.github(responses.getString(i),
                                        "pull-requests".equals(settings.optString("type"))))
                                    if (combined.size() < LiveFolders.MAX_ITEMS) combined.putIfAbsent(item.id(), item);
                            }
                            items = new ArrayList<>(combined.values());
                        }
                    } catch (IOException | JSONException invalid) {
                        handler.post(() -> finish(job, null, invalid.getMessage()));
                        return;
                    }
                    handler.post(() -> finish(job, items, null));
                });
            });
        } catch (IOException | JSONException invalid) {
            finish(job, null, invalid.getMessage());
        }
    }

    private boolean current(Job job) {
        TabFolders.Folder folder = job.space.folders.folders.get(job.folder.id());
        return !closed && active && running == job && store.spaces.contains(job.space)
                && folder != null && folder.live() != null && job.key.equals(key(job.space, folder));
    }

    private void finish(Job job, List<LiveFolders.Item> items, String error) {
        if (!current(job)) {
            if (running == job) {
                cancel();
                handler.post(wake);
            }
            return;
        }
        State state = state(job.space, job.folder);
        state.loading = false;
        if (error == null) state.success(items, System.currentTimeMillis());
        else {
            state.completed = System.currentTimeMillis();
            state.error = error;
            Log.w("SereneLiveFolders", error);
        }
        save(job.key, state);
        running = null;
        changed.accept(job.space, job.folder);
        handler.post(wake);
    }

    private State read(String key) {
        State state = new State();
        String raw = preferences.getString(key, null);
        if (raw == null) return state;
        try {
            JSONObject data = new JSONObject(raw);
            JSONArray entries = data.getJSONArray("items");
            if (entries.length() > LiveFolders.MAX_ITEMS) throw new JSONException("Too many cached entries");
            for (int i = 0; i < entries.length(); i++) {
                JSONObject entry = entries.getJSONObject(i);
                state.items.add(new LiveFolders.Item(entry.getString("id"), entry.getString("title"),
                        LiveFolders.webAddress(entry.getString("url")).toString(), entry.optString("subtitle")));
            }
            JSONArray dismissed = data.getJSONArray("dismissed");
            for (int i = 0; i < dismissed.length(); i++) state.dismissed.add(dismissed.getString(i));
            state.completed = data.optLong("completed");
            state.successful = data.optLong("successful");
            state.error = data.isNull("error") ? null : data.optString("error");
        } catch (JSONException | IOException invalid) {
            Log.w("SereneLiveFolders", "Could not read cached Live Folder entries", invalid);
            state.items.clear();
            state.dismissed.clear();
            state.completed = state.successful = 0;
            state.error = "Cached entries could not be read. Refresh to retry.";
        }
        return state;
    }

    private void save(String key, State state) {
        try {
            JSONArray items = new JSONArray();
            for (var item : state.items) items.put(new JSONObject().put("id", item.id()).put("title", item.title())
                    .put("url", item.url()).put("subtitle", item.subtitle()));
            preferences.edit().putString(key, new JSONObject().put("items", items)
                    .put("dismissed", new JSONArray(state.dismissed)).put("completed", state.completed)
                    .put("successful", state.successful).put("error", state.error).toString()).apply();
        } catch (JSONException invalid) {
            throw new IllegalStateException("Could not save Live Folder cache", invalid);
        }
    }

    private void cancel() {
        handler.removeCallbacks(wake);
        if (running == null) return;
        State state = states.get(running.key);
        if (state != null) state.loading = false;
        if (running.request != null) running.request.close();
        running = null;
    }

    void close() {
        closed = true;
        active = false;
        cancel();
        worker.shutdownNow();
    }
}
