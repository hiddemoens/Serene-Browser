package org.serene.android;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

final class WorkspaceStore {
    static final String DEFAULT_CONTAINER_ID = "local-default";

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
            return drawableForIcon(icon);
        }

        static int drawableForIcon(String icon) {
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
    record Shortcut(String id, String title, String url, String containerId, String customIcon, Boolean desktop) {
        Shortcut(String id, String title, String url, String containerId, String customIcon) {
            this(id, title, url, containerId, customIcon, null);
        }

        Shortcut withDesktop(Boolean value) {
            return new Shortcut(id, title, url, containerId, customIcon, value);
        }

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

    record SplitEssential(TabSplit split, Shortcut first, Shortcut second) {}

    static final class Space {
        final String id;
        String name;
        String containerId;
        int color;
        final ArrayList<Shortcut> pins = new ArrayList<>();
        final TabFolders folders = new TabFolders();
        final ArrayList<TabSplit> splits = new ArrayList<>();
        final ArrayList<SplitEssential> splitEssentials = new ArrayList<>();
        final ArrayList<Shortcut> pages = new ArrayList<>();
        final ArrayList<Shortcut> recentlyClosed = new ArrayList<>();
        final LinkedHashMap<String, String> tabStates = new LinkedHashMap<>();
        final java.util.Set<String> unloadedTabs = new java.util.HashSet<>();
        int selected;
        boolean starter;
        boolean locked;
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
    final SpaceRouting routing = new SpaceRouting();
    final SearchShortcuts searchShortcuts = new SearchShortcuts();
    Space active;
    String searchEngine;
    private final SharedPreferences preferences;
    final String desktopDeviceId;

    private WorkspaceStore() {
        preferences = null;
        desktopDeviceId = null;
    }

    JSONObject backupLayout() throws JSONException {
        JSONArray localSpaces = new JSONArray();
        for (Space space : spaces) {
            localSpaces.put(new JSONObject().put("id", space.id).put("starter", space.starter)
                    .put("locked", space.locked).put("splitEssentials", saveSplitEssentials(space)));
        }
        return new JSONObject().put("records", ZenRecords.write(this, false))
                .put("spaces", localSpaces).put("active", active.id).put("search", searchEngine)
                .put("routing", new JSONObject(routing.write()))
                .put("shortcuts", new JSONArray(searchShortcuts.write()));
    }

    static WorkspaceStore readBackupLayout(JSONObject data) throws JSONException, java.io.IOException {
        WorkspaceStore incoming = new WorkspaceStore();
        ZenRecords.read(data.getJSONArray("records"), incoming);
        if (incoming.spaces.isEmpty() || incoming.containers.isEmpty()) throw new JSONException("Empty layout");
        var contexts = new java.util.HashSet<String>();
        for (Container container : incoming.containers) {
            if (container.id().isBlank() || !contexts.add(container.id())) throw new JSONException("Invalid Container");
        }
        var ids = new java.util.HashSet<String>();
        JSONArray states = data.getJSONArray("spaces");
        if (states.length() != incoming.spaces.size()) throw new JSONException("Missing Space settings");
        for (int i = 0; i < states.length(); i++) {
            Space space = incoming.spaces.get(i);
            JSONObject state = states.getJSONObject(i);
            if (!space.id.equals(state.getString("id")) || !ids.add(space.id) || space.id.isBlank()
                    || List.of("private", "records", "livePinIds", "starterIds", "active", "history", "bookmarks",
                            SpaceRouting.CURRENT).contains(space.id) || !contexts.contains(space.containerId)
                    || space.color < 0 || space.color >= SereneChrome.COLORS.length)
                throw new JSONException("Invalid Space");
            space.starter = state.getBoolean("starter");
            space.locked = state.getBoolean("locked");
            incoming.loadSplitEssentials(space, state.getJSONArray("splitEssentials"));
            if (space.splitEssentials.size() != state.getJSONArray("splitEssentials").length())
                throw new JSONException("Invalid split Essential");
            for (var split : space.splitEssentials) {
                checkBackupShortcut(split.first(), contexts);
                checkBackupShortcut(split.second(), contexts);
            }
            for (Shortcut pin : space.pins) checkBackupShortcut(pin, contexts);
            for (var folder : space.folders.folders.values()) {
                var parents = new java.util.HashSet<String>();
                for (String id = folder.id(); !id.isEmpty(); id = space.folders.parent(id)) {
                    if (!parents.add(id) || !space.folders.folders.containsKey(id))
                        throw new JSONException("Invalid folder hierarchy");
                }
                if (folder.live() != null && "rss".equals(folder.live().optString("type")))
                    LiveFolders.webAddress(LiveFolders.state(folder.live()).getString("url"));
            }
            for (Shortcut pin : space.pins) {
                String parent = space.folders.parent(pin.id());
                if (!parent.isEmpty() && !space.folders.folders.containsKey(parent))
                    throw new JSONException("Invalid pin placement");
            }
            if (space.id.equals(data.getString("active"))) incoming.active = space;
        }
        for (var tiles : incoming.essentials.values()) {
            for (Shortcut item : tiles) checkBackupShortcut(item, contexts);
        }
        if (incoming.active == null) throw new JSONException("Missing active Space");
        JSONObject routes = data.getJSONObject("routing");
        incoming.routing.read(routes.toString());
        if (incoming.routing.rules.size() != routes.getJSONArray("routes").length()
                || !validDestination(incoming.routing.external, ids)
                || incoming.routing.rules.stream().anyMatch(rule -> !validDestination(rule.destination(), ids)))
            throw new JSONException("Invalid routing rules");
        JSONArray shortcuts = data.getJSONArray("shortcuts");
        incoming.searchShortcuts.read(shortcuts.toString());
        if (new JSONArray(incoming.searchShortcuts.write()).length() != shortcuts.length())
            throw new JSONException("Invalid search shortcuts");
        incoming.searchEngine = data.getString("search");
        if (!List.of("DuckDuckGo", "Google", "Bing", "Brave").contains(incoming.searchEngine))
            throw new JSONException("Unsupported search engine");
        return incoming;
    }

    private static boolean validDestination(String id, java.util.Set<String> spaces) {
        return SpaceRouting.CURRENT.equals(id) || spaces.contains(id);
    }

    private static void checkBackupShortcut(Shortcut item, java.util.Set<String> contexts)
            throws JSONException, java.io.IOException {
        if (item.id().isBlank() || !contexts.contains(item.containerId()))
            throw new JSONException("Invalid shortcut Container");
        LiveFolders.webAddress(item.url());
    }

    void restoreBackupLayout(WorkspaceStore incoming) {
        containers.clear();
        containers.addAll(incoming.containers);
        spaces.clear();
        spaces.addAll(incoming.spaces);
        essentials.clear();
        essentials.putAll(incoming.essentials);
        active = incoming.active;
        searchEngine = incoming.searchEngine;
        routing.external = incoming.routing.external;
        routing.rules.clear();
        routing.rules.addAll(incoming.routing.rules);
        searchShortcuts.entries.clear();
        searchShortcuts.entries.addAll(incoming.searchShortcuts.entries);
        save();
        saveRouting();
        saveSearchShortcuts();
    }

    WorkspaceStore(SharedPreferences preferences) {
        this.preferences = preferences;
        String deviceId = preferences.getString("desktopDeviceId", null);
        desktopDeviceId = deviceId != null ? deviceId : UUID.randomUUID().toString();
        if (deviceId == null) preferences.edit().putString("desktopDeviceId", desktopDeviceId).apply();
        routing.read(preferences.getString("spaceRouting", null));
        searchShortcuts.read(preferences.getString("searchShortcuts", null));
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
                    loadShortcuts(space.recentlyClosed, state.optJSONArray("recentlyClosed"));
                    JSONArray unloaded = state.optJSONArray("unloadedTabs");
                    for (int i = 0; unloaded != null && i < unloaded.length(); i++)
                        space.unloadedTabs.add(unloaded.getString(i));
                    JSONObject tabStates = state.optJSONObject("tabStates");
                    if (tabStates != null) {
                        tabStates.keys().forEachRemaining(id -> {
                            String serialized = tabStates.optString(id);
                            if (!serialized.isEmpty()) space.tabStates.put(id, serialized);
                        });
                    }
                    TabSplit.read(state.optJSONArray("splits"), space.splits);
                    loadSplitEssentials(space, state.optJSONArray("splitEssentials"));
                    space.selected = state.optInt("selected");
                    space.locked = state.optBoolean("locked");
                }
                loadShortcuts(history, data.optJSONArray("history"));
                loadShortcuts(bookmarks, data.optJSONArray("bookmarks"));
                if (!data.optBoolean("livePinIds")) migrateLivePinIds();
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
                if (legacy || reconcileStarters() || !data.has("starterIds") || !data.optBoolean("livePinIds")) save();
            } else {
                defaults();
                save();
            }
        } catch (JSONException invalidLayout) {
            preferences.edit().putString("unreadableLayout", raw).apply();
            containers.clear();
            spaces.clear();
            essentials.clear();
            defaults();
            android.util.Log.w("SereneBrowser", "Could not read local Spaces", invalidLayout);
        }
    }

    private void defaults() {
        containers.add(new Container(DEFAULT_CONTAINER_ID, "Default"));
        active = new Space("Default", DEFAULT_CONTAINER_ID, 0);
        active.starter = true;
        spaces.add(active);
    }

    private void migrateLivePinIds() {
        for (Space space : spaces) {
            for (int i = 0; i < space.pages.size(); i++) {
                Shortcut page = space.pages.get(i);
                if (savedTab(space, page) != null) continue;
                Shortcut pin = space.pins.stream().filter(item -> item.matches(page.url(), page.containerId())
                        && space.pages.stream().noneMatch(open -> open.id().equals(item.id()))).findFirst().orElse(null);
                if (pin == null) continue;
                space.pages.set(i, new Shortcut(pin.id(), page.title(), page.url(), page.containerId()));
                String state = space.tabStates.remove(page.id());
                if (state != null) space.tabStates.put(pin.id(), state);
                if (space.unloadedTabs.remove(page.id())) space.unloadedTabs.add(pin.id());
                space.folders.remove(page.id());
            }
        }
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
        if (!space.starter || space.locked || !space.pages.isEmpty() || !space.splitEssentials.isEmpty() || !space.pins.isEmpty() || !space.folders.folders.isEmpty() || desktopOwner(space.id) != null || !space.icon.isEmpty()) {
            return false;
        }
        Container container = container(space.containerId);
        if (!container.icon().equals(new Container(container.id(), container.name()).icon())) return false;
        List<Shortcut> tiles = essentials.get(space.containerId);
        if (DEFAULT_CONTAINER_ID.equals(space.containerId)) {
            return original(space, "Default", DEFAULT_CONTAINER_ID, 0)
                    && space.theme == null && space.gradient.length == 0 && SpaceTexture.NONE.equals(space.texture)
                    && (tiles == null || tiles.isEmpty());
        }
        return demoTiles(tiles)
                && (original(space, "Personal", "personal", 0) || original(space, "Work", "work", 1));
    }

    String desktopOwner(String id) { return preferences.getString("desktopOwner." + id, null); }

    boolean usesContainer(String id) {
        List<Shortcut> tiles = essentials.get(id);
        return spaces.stream().anyMatch(s -> s.containerId.equals(id) || s.pins.stream().anyMatch(t -> t.containerId().equals(id))
                || s.splitEssentials.stream().anyMatch(split -> split.first().containerId().equals(id)
                        || split.second().containerId().equals(id))
                || s.pages.stream().anyMatch(t -> t.containerId().equals(id))
                || s.recentlyClosed.stream().anyMatch(t -> t.containerId().equals(id)))
                || history.stream().anyMatch(t -> t.containerId().equals(id))
                || bookmarks.stream().anyMatch(t -> t.containerId().equals(id))
                || tiles != null && !tiles.isEmpty();
    }

    boolean removeSpace(Space space) {
        int index = spaces.indexOf(space);
        if (index < 0 || spaces.size() <= 1) return false;
        spaces.remove(index);
        routing.removeSpace(space.id);
        saveRouting();
        if (active == space) active = spaces.get(Math.min(index, spaces.size() - 1));
        return true;
    }

    boolean removeContainer(String id) {
        if (DEFAULT_CONTAINER_ID.equals(id) || containers.size() <= 1 || usesContainer(id)) return false;
        boolean removed = containers.removeIf(container -> container.id().equals(id));
        if (removed) essentials.remove(id);
        return removed;
    }

    String desktopBaseline(String uid) { return preferences.getString("desktopBaseline." + uid, "[]"); }

    boolean syncSpaceTabs() { return preferences.getBoolean("syncSpaceTabs", true); }

    void syncSpaceTabs(boolean enabled) {
        preferences.edit().putBoolean("syncSpaceTabs", enabled).apply();
    }

    Shortcut savedTab(Space space, Shortcut page) {
        return savedTab(space, page.id(), page.containerId());
    }

    Shortcut savedTab(Space space, String id, String container) {
        for (Shortcut pin : space.pins) {
            if (pin.id().equals(id) && pin.containerId().equals(container)) return pin;
        }
        var tiles = essentials.get(container);
        if (tiles != null) for (Shortcut tile : tiles) {
            if (tile.id().equals(id)) return tile;
        }
        return null;
    }

    void rememberDesktop(Space space, String id, String container, boolean desktop) {
        if (!spaces.contains(space)) return;
        Shortcut saved = savedTab(space, id, container);
        if (saved == null) return;
        var items = space.pins.contains(saved) ? space.pins : essentials.get(container);
        items.set(items.indexOf(saved), saved.withDesktop(desktop));
        save();
    }

    List<Shortcut> sidebarTabs(Space space) {
        ArrayList<Shortcut> items = new ArrayList<>(space.pins);
        for (Shortcut page : space.pages) if (savedTab(space, page) == null) items.add(page);
        return items;
    }

    void moveTab(Space source, Space target, Shortcut page) {
        if (source == target || !spaces.contains(source) || !spaces.contains(target) || !source.pages.contains(page))
            throw new IllegalArgumentException("Tab and destination must belong to regular Spaces");
        if (target.pages.stream().anyMatch(item -> item.id().equals(page.id())))
            throw new IllegalArgumentException("Destination already contains this tab");
        String selected = source.selected >= 0 && source.selected < source.pages.size()
                ? source.pages.get(source.selected).id() : null;
        source.pages.remove(page);
        source.splits.removeIf(split -> split.contains(page.id()));
        source.selected = Math.min(source.selected, Math.max(0, source.pages.size() - 1));
        for (int i = 0; i < source.pages.size(); i++)
            if (source.pages.get(i).id().equals(selected)) source.selected = i;
        target.pages.add(page);
        target.selected = target.pages.size() - 1;
        target.recentlyClosed.removeIf(item -> item.id().equals(page.id()));
        String state = source.tabStates.remove(page.id());
        if (state != null) target.tabStates.put(page.id(), state);
        else target.tabStates.remove(page.id());
        if (source.unloadedTabs.remove(page.id())) target.unloadedTabs.add(page.id());
        else target.unloadedTabs.remove(page.id());
        Shortcut pin = source.pins.stream().filter(item -> item.id().equals(page.id())).findFirst().orElse(null);
        if (pin != null) {
            source.pins.remove(pin);
            target.pins.add(pin);
        }
        source.folders.remove(page.id());
        target.folders.move(page.id(), TabFolders.ROOT);
    }

    void acknowledgeDesktop(String uid, JSONArray baseline, java.util.Collection<String> localIds) {
        var editor = preferences.edit().putString("desktopBaseline." + uid, baseline.toString());
        for (String id : localIds) if (!id.startsWith("desktop:")) editor.putString("desktopOwner." + id, uid);
        editor.apply();
    }

    // Retire only untouched placeholders. Names alone never identify a Space or a cookie jar.
    boolean reconcileStarters() {
        boolean changed = false;
        for (Space local : new ArrayList<>(spaces)) {
            if (!local.pages.isEmpty() || !demoSpace(local)) continue;
            Space desktop = spaces.stream().filter(s -> s.id.startsWith("desktop:")
                    && (DEFAULT_CONTAINER_ID.equals(local.containerId) || s.name.equalsIgnoreCase(local.name)))
                    .findFirst().orElse(null);
            if (desktop == null) continue;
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
                    item.optInt("color", i % SereneChrome.COLORS.length));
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

    void clearRecentlyClosed() {
        for (Space space : spaces) {
            for (Shortcut page : space.recentlyClosed) space.tabStates.remove(page.id());
            space.recentlyClosed.clear();
        }
    }

    void saveSearchShortcuts() {
        preferences.edit().putString("searchShortcuts", searchShortcuts.write()).apply();
    }

    void saveRouting() {
        preferences.edit().putString("spaceRouting", routing.write()).apply();
    }

    void save() {
        try {
            JSONArray starters = new JSONArray();
            for (Space space : spaces) if (space.starter) starters.put(space.id);
            JSONObject data = new JSONObject().put("records", ZenRecords.write(this))
                    .put("livePinIds", true)
                    .put("starterIds", starters)
                    .put("active", spaces.indexOf(active)).put("history", saveShortcuts(history))
                    .put("bookmarks", saveShortcuts(bookmarks));
            for (Space space : spaces) {
                data.put(space.id, new JSONObject().put("pages", saveShortcuts(space.pages))
                        .put("recentlyClosed", saveShortcuts(space.recentlyClosed))
                        .put("splits", TabSplit.write(space.splits))
                        .put("splitEssentials", saveSplitEssentials(space))
                        .put("tabStates", new JSONObject(space.tabStates))
                        .put("unloadedTabs", new JSONArray(space.unloadedTabs))
                        .put("selected", space.selected).put("locked", space.locked));
            }
            preferences.edit().putString("layout", data.toString()).putString("search", searchEngine).apply();
        } catch (JSONException failure) {
            throw new IllegalStateException("Could not encode local Spaces", failure);
        }
    }

    private void loadSplitEssentials(Space space, JSONArray entries) throws JSONException {
        for (int i = 0; entries != null && i < entries.length(); i++) {
            JSONObject entry = entries.optJSONObject(i);
            if (entry == null) continue;
            var split = new ArrayList<TabSplit>();
            var pages = new ArrayList<Shortcut>();
            TabSplit.read(entry.optJSONArray("split"), split);
            loadShortcuts(pages, entry.optJSONArray("pages"));
            if (split.size() == 1 && pages.size() == 2 && split.get(0).first().equals(pages.get(0).id())
                    && split.get(0).second().equals(pages.get(1).id()))
                space.splitEssentials.add(new SplitEssential(split.get(0), pages.get(0), pages.get(1)));
        }
    }

    private JSONArray saveSplitEssentials(Space space) throws JSONException {
        JSONArray entries = new JSONArray();
        for (SplitEssential saved : space.splitEssentials) {
            entries.put(new JSONObject().put("split", TabSplit.write(List.of(saved.split())))
                    .put("pages", saveShortcuts(List.of(saved.first(), saved.second()))));
        }
        return entries;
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
