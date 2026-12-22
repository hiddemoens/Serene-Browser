package org.zenandroid;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

final class WorkspaceStore {
    record Container(String id, String name, String icon, String color) {
        Container(String id, String name) {
            this(id, name, switch (id) {
                case "personal", "builtin-1" -> "fingerprint";
                case "work", "builtin-2" -> "briefcase";
                case "builtin-3" -> "dollar";
                case "builtin-4" -> "cart";
                default -> "";
            }, switch (id) {
                case "personal", "builtin-1" -> "blue";
                case "work", "builtin-2" -> "orange";
                case "builtin-3" -> "green";
                case "builtin-4" -> "pink";
                default -> "";
            });
        }

        int drawable() {
            return switch (icon) {
                case "fingerprint" -> R.drawable.ic_home;
                case "briefcase" -> R.drawable.ic_work;
                case "cart" -> R.drawable.ic_ctx_cart;
                case "chill" -> R.drawable.ic_ctx_chill;
                case "circle" -> R.drawable.ic_ctx_circle;
                case "dollar" -> R.drawable.ic_ctx_dollar;
                case "fence" -> R.drawable.ic_ctx_fence;
                case "food" -> R.drawable.ic_ctx_food;
                case "fruit" -> R.drawable.ic_ctx_fruit;
                case "gift" -> R.drawable.ic_ctx_gift;
                case "pet" -> R.drawable.ic_ctx_pet;
                case "robot" -> R.drawable.ic_ctx_robot;
                case "tree" -> R.drawable.ic_ctx_tree;
                case "vacation" -> R.drawable.ic_ctx_vacation;
                default -> R.drawable.ic_container;
            };
        }

        int tint(int fallback) {
            return switch (color) {
                case "blue" -> 0xff70bcff;
                case "turquoise" -> 0xff5fe0d3;
                case "green" -> 0xff72db76;
                case "yellow" -> 0xffffda62;
                case "orange" -> 0xffffac65;
                case "red" -> 0xffff8187;
                case "pink" -> 0xffff91cc;
                case "purple" -> 0xffcd9eff;
                default -> fallback;
            };
        }
    }
    record Shortcut(String id, String title, String url, String containerId, String customIcon) {
        Shortcut(String id, String title, String url, String containerId) {
            this(id, title, url, containerId, "");
        }

        Shortcut(String title, String url, String containerId) {
            this(UUID.randomUUID().toString(), title, url, containerId);
        }

        boolean matches(String address, String context) {
            return url.equals(address) && containerId.equals(context);
        }
    }

    static final class Space {
        final String id;
        String name;
        String containerId;
        int color;
        final ArrayList<Shortcut> pins = new ArrayList<>();
        final ArrayList<Shortcut> pages = new ArrayList<>();
        int selected;
        boolean starter;
        String icon = "";
        JSONObject theme;
        int[] gradient = new int[0];
        SpaceTexture texture = SpaceTexture.NONE;

        Space(String name, String containerId, int color) {
            this(UUID.randomUUID().toString(), name, containerId, color);
        }

        Space(String id, String name, String containerId, int color) {
            this.id = id;
            this.name = name;
            this.containerId = containerId;
            this.color = color;
        }
    }

    final ArrayList<Container> containers = new ArrayList<>();
    final ArrayList<Space> spaces = new ArrayList<>();
    final ArrayList<Shortcut> history = new ArrayList<>();
    final ArrayList<Shortcut> bookmarks = new ArrayList<>();
    final LinkedHashMap<String, ArrayList<Shortcut>> essentials = new LinkedHashMap<>();
    Space active;
    String searchEngine;
    private final SharedPreferences preferences;
    final String desktopDeviceId;

    WorkspaceStore(SharedPreferences preferences) {
        this.preferences = preferences;
        String deviceId = preferences.getString("desktopDeviceId", null);
        desktopDeviceId = deviceId != null ? deviceId : UUID.randomUUID().toString();
        if (deviceId == null) preferences.edit().putString("desktopDeviceId", desktopDeviceId).apply();
        searchEngine = preferences.getString("search", "DuckDuckGo");
        String raw = preferences.getString("layout", null);
        try {
            if (raw != null) {
                JSONObject data = new JSONObject(raw);
                boolean legacy = !data.has("records");
                if (legacy) migrate(data);
                else ZenRecords.read(data.getJSONArray("records"), this);
                for (Space space : spaces) {
                    JSONObject state = data.optJSONObject(space.id);
                    if (state == null) continue;
                    loadShortcuts(space.pages, state.optJSONArray("pages"));
                    space.selected = state.optInt("selected");
                }
                loadShortcuts(history, data.optJSONArray("history"));
                loadShortcuts(bookmarks, data.optJSONArray("bookmarks"));
                if (spaces.isEmpty() || containers.isEmpty()) throw new JSONException("Incomplete layout");
                active = spaces.get(Math.max(0, Math.min(spaces.size() - 1, data.optInt("active"))));
                if (!data.has("starterIds")) {
                    if (spaces.size() >= 2 && original(spaces.get(0), "Personal", "personal", 0)
                            && original(spaces.get(1), "Work", "work", 1)) {
                        spaces.get(0).starter = spaces.get(1).starter = true;
                    }
                } else {
                    JSONArray ids = data.getJSONArray("starterIds");
                    for (int i = 0; i < ids.length(); i++) {
                        String id = ids.getString(i);
                        for (Space space : spaces) if (space.id.equals(id)) space.starter = true;
                    }
                }
                if (!legacy) {
                    if (reconcileStarters() || !data.has("starterIds")) save();
                    return;
                }
            } else {
                defaults();
            }
            if (essentials.values().stream().allMatch(List::isEmpty)) {
                ArrayList<Shortcut> tiles = essentialsFor(active.containerId);
                tiles.add(new Shortcut("Gmail", "https://mail.google.com/", active.containerId));
                tiles.add(new Shortcut("YouTube", "https://www.youtube.com/", active.containerId));
                tiles.add(new Shortcut("GitHub", "https://github.com/", active.containerId));
                tiles.add(new Shortcut("Calendar", "https://calendar.google.com/", active.containerId));
            }
            save();
        } catch (JSONException invalidLayout) {
            preferences.edit().putString("unreadableLayout", raw).apply();
            containers.clear();
            spaces.clear();
            essentials.clear();
            defaults();
            android.util.Log.w("ZenAndroid", "Could not read local Spaces", invalidLayout);
        }
    }

    private void defaults() {
        containers.add(new Container("personal", "Personal"));
        containers.add(new Container("work", "Work"));
        spaces.add(new Space("Personal", "personal", 0));
        spaces.add(new Space("Work", "work", 1));
        spaces.get(0).starter = spaces.get(1).starter = true;
        active = spaces.get(0);
    }

    private boolean original(Space space, String name, String id, int color) {
        return space.name.equals(name) && space.containerId.equals(id) && space.color == color
                && containerName(id).equals(name);
    }

    private boolean demoTiles(List<Shortcut> tiles) {
        if (tiles == null || tiles.isEmpty()) return true;
        String[] titles = {"Gmail", "YouTube", "GitHub", "Calendar"};
        String[] urls = {"https://mail.google.com/", "https://www.youtube.com/",
                "https://github.com/", "https://calendar.google.com/"};
        if (tiles.size() != titles.length) return false;
        for (int i = 0; i < titles.length; i++) {
            if (!tiles.get(i).title().equals(titles[i]) || !tiles.get(i).url().equals(urls[i])) return false;
        }
        return true;
    }

    boolean demoSpace(Space space) {
        return space.starter && space.pins.isEmpty() && demoTiles(essentials.get(space.containerId))
                && (original(space, "Personal", "personal", 0) || original(space, "Work", "work", 1));
    }

    String desktopOwner(String id) { return preferences.getString("desktopOwner." + id, null); }

    boolean usesContainer(String id) {
        List<Shortcut> tiles = essentials.get(id);
        return spaces.stream().anyMatch(s -> s.containerId.equals(id) || s.pins.stream().anyMatch(t -> t.containerId().equals(id))
                || s.pages.stream().anyMatch(t -> t.containerId().equals(id)))
                || history.stream().anyMatch(t -> t.containerId().equals(id))
                || bookmarks.stream().anyMatch(t -> t.containerId().equals(id))
                || tiles != null && !tiles.isEmpty();
    }

    String desktopBaseline(String uid) { return preferences.getString("desktopBaseline." + uid, "[]"); }

    void acknowledgeDesktop(String uid, JSONArray baseline, java.util.Collection<String> localIds) {
        var editor = preferences.edit().putString("desktopBaseline." + uid, baseline.toString());
        for (String id : localIds) if (!id.startsWith("desktop:")) editor.putString("desktopOwner." + id, uid);
        editor.apply();
    }

    // Retire only untouched placeholders. Names alone never identify a Space or a cookie jar.
    boolean reconcileStarters() {
        boolean changed = false;
        for (Space local : new ArrayList<>(spaces)) {
            if (!local.starter || !local.pages.isEmpty() || !local.pins.isEmpty()) continue;
            if (!original(local, "Personal", "personal", 0) && !original(local, "Work", "work", 1)) continue;
            Space desktop = spaces.stream().filter(s -> s.id.startsWith("desktop:")
                    && s.name.equalsIgnoreCase(local.name)).findFirst().orElse(null);
            if (desktop == null || !demoTiles(essentialsFor(local.containerId))) continue;
            if (active == local) active = desktop;
            spaces.remove(local);
            changed = true;
            String id = local.containerId;
            if (spaces.stream().anyMatch(s -> s.containerId.equals(id)
                    || s.pins.stream().anyMatch(t -> t.containerId.equals(id))
                    || s.pages.stream().anyMatch(t -> t.containerId.equals(id)))) continue;
            if (history.stream().anyMatch(t -> t.containerId.equals(id))
                    || bookmarks.stream().anyMatch(t -> t.containerId.equals(id))) continue;
            essentials.remove(id);
            containers.removeIf(c -> c.id().equals(id));
        }
        return changed;
    }

    ArrayList<Shortcut> essentialsFor(String context) {
        return essentials.computeIfAbsent(context, key -> new ArrayList<>());
    }

    Container container(String id) {
        for (Container container : containers) {
            if (container.id().equals(id)) return container;
        }
        return new Container(id, "Default");
    }

    String containerName(String id) { return container(id).name(); }

    private void migrate(JSONObject data) throws JSONException {
        JSONArray contexts = data.getJSONArray("containers");
        for (int i = 0; i < contexts.length(); i++) {
            JSONObject item = contexts.getJSONObject(i);
            containers.add(new Container(item.getString("id"), item.getString("name")));
        }
        JSONArray saved = data.getJSONArray("spaces");
        for (int i = 0; i < saved.length(); i++) {
            JSONObject item = saved.getJSONObject(i);
            Space space = new Space(item.optString("id", UUID.randomUUID().toString()),
                    item.getString("name"), item.getString("container"),
                    item.optInt("color", i % ZenChrome.COLORS.length));
            ArrayList<Shortcut> oldTiles = new ArrayList<>();
            loadShortcuts(oldTiles, item.optJSONArray("essentials"));
            for (Shortcut tile : oldTiles) {
                ArrayList<Shortcut> tiles = essentialsFor(tile.containerId());
                if (tiles.stream().noneMatch(entry -> entry.url().equals(tile.url()))) tiles.add(tile);
            }
            loadShortcuts(space.pins, item.optJSONArray("pins"));
            spaces.add(space);
        }
    }

    private void loadShortcuts(List<Shortcut> destination, JSONArray source) throws JSONException {
        for (int i = 0; source != null && i < source.length(); i++) {
            JSONObject item = source.getJSONObject(i);
            destination.add(new Shortcut(item.optString("id", UUID.randomUUID().toString()),
                    item.getString("title"), item.getString("url"), item.getString("container")));
        }
    }

    void visited(Shortcut page) {
        history.removeIf(item -> item.matches(page.url(), page.containerId()));
        history.add(0, page);
        if (history.size() > 200) history.remove(history.size() - 1);
    }

    void save() {
        try {
            JSONArray starters = new JSONArray();
            for (Space space : spaces) if (space.starter) starters.put(space.id);
            JSONObject data = new JSONObject().put("records", ZenRecords.write(this))
                    .put("starterIds", starters)
                    .put("active", spaces.indexOf(active)).put("history", saveShortcuts(history))
                    .put("bookmarks", saveShortcuts(bookmarks));
            for (Space space : spaces) {
                data.put(space.id, new JSONObject().put("pages", saveShortcuts(space.pages))
                        .put("selected", space.selected));
            }
            preferences.edit().putString("layout", data.toString()).putString("search", searchEngine).apply();
        } catch (JSONException failure) {
            throw new IllegalStateException("Could not encode local Spaces", failure);
        }
    }

    private JSONArray saveShortcuts(List<Shortcut> shortcuts) throws JSONException {
        JSONArray result = new JSONArray();
        for (Shortcut item : shortcuts) {
            result.put(new JSONObject().put("id", item.id()).put("title", item.title())
                    .put("url", item.url()).put("container", item.containerId()));
        }
        return result;
    }
}
