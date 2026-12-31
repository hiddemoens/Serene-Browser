package org.serene.android;

import static org.serene.android.WorkspaceStore.*;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Merge a complete Zen snapshot while isolating different Mozilla accounts' cookie jars. */
final class DesktopSpaces {
    private DesktopSpaces() {}

    static String prefix(String uid) {
        return "desktop:" + uid + ":";
    }

    static int merge(WorkspaceStore store, String raw, String uid) throws JSONException {
        return merge(store, raw, uid, Map.of());
    }

    static int merge(WorkspaceStore store, String raw, String uid, Map<String, String> localIds) throws JSONException {
        String prefix = prefix(uid);
        JSONArray snapshot = new JSONArray(raw);
        Map<String, JSONObject> spaces = new LinkedHashMap<>();
        Map<String, JSONObject> tabs = new LinkedHashMap<>();
        Map<String, JSONObject> folders = new LinkedHashMap<>();
        Map<String, JSONObject> splits = new LinkedHashMap<>();
        Map<String, String> containers = new LinkedHashMap<>();
        Map<String, JSONObject> styles = new LinkedHashMap<>();
        JSONObject layout = null;
        for (int i = 0; i < snapshot.length(); i++) {
            JSONObject record = snapshot.getJSONObject(i);
            if (record.optBoolean("deleted")) continue;
            JSONObject data = record.optJSONObject("data");
            if (data == null) continue;
            String id = record.getString("id");
            switch (record.getString("kind")) {
                case "container" -> {
                    containers.put(id, data.getString("name"));
                    styles.put(id, data);
                }
                case "space" -> spaces.put(id, data);
                case "tab" -> {
                    if ((data.optBoolean("pinned") || data.optBoolean("essential") || store.syncSpaceTabs())
                            && webUrl(data.optString("url"))) tabs.put(id, data);
                }
                case "folder" -> folders.put(id, data);
                case "split" -> splits.put(id, data);
                case "layout" -> layout = data;
            }
        }
        if (layout == null || spaces.isEmpty()) throw new JSONException("No Zen Spaces");
        Map<String, Space> incoming = new LinkedHashMap<>();
        Map<String, ArrayList<Shortcut>> tiles = new LinkedHashMap<>();
        for (String id : ordered(layout.optJSONArray("spaces"), spaces.keySet())) {
            JSONObject data = spaces.get(id);
            String context = container(data, containers);
            Space space = new Space(localId(localIds, prefix, id), data.getString("name"),
                    localId(localIds, prefix, context),
                    incoming.size() % SereneChrome.COLORS.length);
            space.icon = data.isNull("icon") ? "" : data.optString("icon");
            space.theme = data.optJSONObject("theme");
            space.gradient = gradient(space.theme);
            space.texture = SpaceTexture.read(space.theme);
            incoming.put(id, space);
            importPins(space, id, data, folders, tabs, splits, containers, localIds, prefix);
        }
        JSONObject layoutTiles = layout.optJSONObject("essentials");
        for (JSONObject tab : tabs.values()) {
            if (tab.optBoolean("essential")) container(tab, containers);
        }
        for (String context : containers.keySet()) {
            ArrayList<Shortcut> items = new ArrayList<>();
            JSONArray ids = layoutTiles == null ? null : layoutTiles.optJSONArray(context);
            for (String id : ordered(ids, tabs.keySet())) {
                JSONObject tab = tabs.get(id);
                if (tab.optBoolean("essential") && context.equals(contextId(tab))) {
                    items.add(shortcut(localIds, prefix, id, tab, containers));
                }
            }
            tiles.put(localId(localIds, prefix, context), items);
        }

        // Only mutate after the whole snapshot has been validated.
        mergePages(store, incoming, uid);
        if (store.syncSpaceTabs()) importSplits(store, incoming, tabs, splits, localIds, uid);
        for (Map.Entry<String, String> entry : containers.entrySet()) {
            String id = localId(localIds, prefix, entry.getKey());
            Container preset = new Container(entry.getKey(), entry.getValue());
            JSONObject style = styles.get(entry.getKey());
            Container value = new Container(id, entry.getValue(),
                    style == null ? preset.icon() : style.optString("icon", preset.icon()),
                    style == null ? preset.color() : style.optString("color", preset.color()));
            int index = -1;
            for (int i = 0; i < store.containers.size(); i++) {
                if (store.containers.get(i).id().equals(id)) index = i;
            }
            if (index < 0) store.containers.add(value);
            else store.containers.set(index, value);
        }
        List<Space> ordered = new ArrayList<>();
        for (Space space : incoming.values()) {
            Space existing = store.spaces.stream().filter(item -> item.id.equals(space.id)).findFirst().orElse(null);
            if (existing == null) ordered.add(space);
            else {
                existing.name = space.name;
                existing.containerId = space.containerId;
                existing.icon = space.icon;
                existing.theme = space.theme;
                existing.gradient = space.gradient;
                existing.texture = space.texture;
                mergeShortcuts(store, existing.pins, space.pins, uid);
                existing.folders.replaceSynced(space.folders, item -> linked(store, item, uid));
                ordered.add(existing);
            }
        }
        Set<String> importedSpaces = new HashSet<>();
        for (Space space : ordered) importedSpaces.add(space.id);
        ArrayList<Space> removed = new ArrayList<>();
        ArrayList<Space> reordered = new ArrayList<>();
        int next = 0;
        for (Space space : store.spaces) {
            if (linked(store, space.id, uid) || importedSpaces.contains(space.id)) {
                if (!importedSpaces.contains(space.id)) removed.add(space);
                if (next < ordered.size()) reordered.add(ordered.get(next++));
            } else reordered.add(space);
        }
        reordered.addAll(ordered.subList(next, ordered.size()));
        store.spaces.clear();
        store.spaces.addAll(reordered);
        if (!store.spaces.contains(store.active)) store.active = store.spaces.get(0);
        for (Space space : removed) {
            for (Shortcut page : space.pages) {
                if (store.spaces.stream().anyMatch(item -> item.pages.stream().anyMatch(tab -> tab.id().equals(page.id()))))
                    continue;
                store.active.pages.add(page);
                String state = space.tabStates.get(page.id());
                if (state != null) store.active.tabStates.put(page.id(), state);
                if (space.unloadedTabs.contains(page.id())) store.active.unloadedTabs.add(page.id());
            }
        }

        for (var entry : store.essentials.entrySet()) {
            if (!tiles.containsKey(entry.getKey()) && linked(store, entry.getKey(), uid))
                mergeShortcuts(store, entry.getValue(), List.of(), uid);
        }
        tiles.forEach((id, items) -> mergeShortcuts(store, store.essentialsFor(id), items, uid));
        Set<String> importedContainers = tiles.keySet();
        store.containers.removeIf(container -> linked(store, container.id(), uid)
                && !importedContainers.contains(container.id()) && !store.usesContainer(container.id()));
        store.reconcileStarters();
        store.save();
        return incoming.size();
    }

    private static void importPins(Space space, String spaceId, JSONObject spaceData,
                                   Map<String, JSONObject> folders, Map<String, JSONObject> tabs,
                                   Map<String, JSONObject> splits, Map<String, String> containers, Map<String, String> localIds,
                                   String prefix) throws JSONException {
        Map<String, JSONObject> spaceFolders = new LinkedHashMap<>();
        Map<String, Set<String>> children = new LinkedHashMap<>();
        children.put(TabFolders.ROOT, new LinkedHashSet<>());
        for (var entry : folders.entrySet()) {
            JSONObject data = entry.getValue();
            if (!spaceId.equals(data.optString("workspaceUuid"))) continue;
            String id = localId(localIds, prefix, entry.getKey());
            space.folders.folders.put(id, new TabFolders.Folder(id, data.optString("name"),
                    data.isNull("icon") ? "" : data.optString("icon"), data.optJSONObject("live")));
            spaceFolders.put(entry.getKey(), data);
            children.put(entry.getKey(), new LinkedHashSet<>());
        }
        for (var entry : spaceFolders.entrySet()) {
            String id = entry.getKey();
            String parent = entry.getValue().optString("parentFolderId", TabFolders.ROOT);
            if (!validParent(id, parent, spaceFolders)) parent = TabFolders.ROOT;
            children.get(parent).add(id);
        }
        for (String id : ordered(expandSplits(spaceData.optJSONArray("children"), splits), tabs.keySet())) {
            JSONObject tab = tabs.get(id);
            if (tab.optBoolean("essential") || !spaceId.equals(tab.optString("workspaceUuid"))) continue;
            Shortcut item = shortcut(localIds, prefix, id, tab, containers);
            if (tab.optBoolean("pinned")) space.pins.add(item);
            else space.pages.add(item);
            String parent = tab.optString("folderId", TabFolders.ROOT);
            children.getOrDefault(parent, children.get(TabFolders.ROOT)).add(id);
        }
        for (var entry : children.entrySet()) {
            String parent = entry.getKey();
            JSONObject data = parent.isEmpty() ? spaceData : spaceFolders.get(parent);
            List<String> order = ordered(expandSplits(data.optJSONArray("children"), splits), entry.getValue()).stream()
                    .map(id -> localId(localIds, prefix, id)).collect(Collectors.toList());
            space.folders.loadOrder(parent.isEmpty() ? parent : localId(localIds, prefix, parent), order);
        }
    }

    private static JSONArray expandSplits(JSONArray order, Map<String, JSONObject> splits) {
        JSONArray expanded = new JSONArray();
        for (int i = 0; order != null && i < order.length(); i++) {
            String id = order.optString(i);
            JSONArray members = splits.containsKey(id) ? splits.get(id).optJSONArray("tabs") : null;
            if (members == null) expanded.put(id);
            else for (int index = 0; index < members.length(); index++) expanded.put(members.optString(index));
        }
        return expanded;
    }

    private static void importSplits(WorkspaceStore store, Map<String, Space> incoming, Map<String, JSONObject> tabs,
                                     Map<String, JSONObject> splits, Map<String, String> aliases, String uid) {
        String prefix = prefix(uid);
        for (var entry : incoming.entrySet()) {
            String rawSpace = entry.getKey();
            Space next = entry.getValue();
            Space space = store.spaces.stream().filter(value -> value.id.equals(next.id)).findFirst().orElse(next);
            var prior = new ArrayList<>(space.splits);
            space.splits.removeIf(split -> linked(store, split.id(), uid));
            for (var record : splits.entrySet()) {
                JSONObject data = record.getValue();
                JSONArray members = data.optJSONArray("tabs");
                String grid = data.optString("gridType");
                if (!rawSpace.equals(data.optString("workspaceUuid")) || !TabSplit.supported(grid)
                        || members == null || members.length() != 2) continue;
                String first = members.optString(0), second = members.optString(1);
                if (first.equals(second) || !DesktopLayoutSync.splitMembers(tabs.get(first), tabs.get(second), rawSpace))
                    continue;
                String left = localId(aliases, prefix, first), right = localId(aliases, prefix, second);
                if (space.splits.stream().anyMatch(split -> split.contains(left) || split.contains(right))) continue;
                String id = localId(aliases, prefix, record.getKey());
                // Pinned split members can be present as shortcuts without open sessions.
                for (String member : List.of(left, right)) {
                    if (space.pages.stream().noneMatch(page -> page.id().equals(member))) {
                        next.pins.stream().filter(pin -> pin.id().equals(member)).findFirst().ifPresent(space.pages::add);
                    }
                }
                float ratio = prior.stream().filter(split -> split.id().equals(id)
                        && split.first().equals(left) && split.second().equals(right))
                        .map(TabSplit::ratio).findFirst().orElse(.5f);
                space.splits.add(new TabSplit(id, left, right, grid, ratio));
            }
        }
    }

    private static boolean validParent(String id, String parent, Map<String, JSONObject> folders) {
        Set<String> visited = new HashSet<>();
        visited.add(id);
        for (String next = parent; !next.isEmpty(); ) {
            JSONObject folder = folders.get(next);
            if (folder == null || !visited.add(next)) return false;
            next = folder.isNull("parentFolderId") ? TabFolders.ROOT : folder.optString("parentFolderId");
        }
        return true;
    }

    static int[] gradient(JSONObject theme) {
        JSONArray stops = theme == null ? null : theme.optJSONArray("gradientColors");
        if (stops == null) return new int[0];
        int[] colors = new int[Math.min(stops.length(), 8)];
        int valid = 0;
        for (int i = 0; i < colors.length; i++) {
            JSONObject stop = stops.optJSONObject(i);
            if (stop == null) continue;
            JSONArray c = stop.optJSONArray("c");
            String hex = stop.optString("c", "");
            if (c == null && hex.matches("#[0-9a-fA-F]{3}([0-9a-fA-F])?|#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?")) {
                if (hex.length() <= 5) {
                    char r = hex.charAt(1), g = hex.charAt(2), b = hex.charAt(3);
                    hex = new String(new char[]{'#', r, r, g, g, b, b});
                }
                colors[valid++] = android.graphics.Color.parseColor(hex.substring(0, 7));
                continue;
            }
            if (c == null || c.length() < 3) continue;
            int r = c.optInt(0, -1), g = c.optInt(1, -1), b = c.optInt(2, -1);
            if ((r | g | b) >>> 8 == 0) colors[valid++] = android.graphics.Color.rgb(r, g, b);
        }
        return java.util.Arrays.copyOf(colors, valid);
    }

    private static void mergeShortcuts(WorkspaceStore store, List<Shortcut> current, List<Shortcut> incoming, String uid) {
        String prefix = prefix(uid);
        Set<String> imported = new HashSet<>();
        for (Shortcut item : incoming) {
            imported.add(item.id());
            if (item.id().startsWith(prefix)) imported.add(item.id().substring(prefix.length()));
        }
        Map<String, Boolean> desktop = new LinkedHashMap<>();
        for (Shortcut item : current) {
            if (item.desktop() != null) desktop.put(item.id(), item.desktop());
        }
        current.removeIf(item -> linked(store, item.id(), uid) || imported.contains(item.id()));
        int index = 0;
        for (Shortcut item : incoming) {
            current.add(index++, item.withDesktop(desktop.get(item.id())));
        }
    }

    private static void mergePages(WorkspaceStore store, Map<String, Space> incoming, String uid) {
        Map<String, Shortcut> previous = new LinkedHashMap<>();
        Map<String, String> states = new LinkedHashMap<>();
        Set<String> unloaded = new HashSet<>();
        for (Space space : store.spaces) {
            unloaded.addAll(space.unloadedTabs);
            for (Shortcut page : space.pages) {
                previous.put(page.id(), page);
                String state = space.tabStates.get(page.id());
                if (state != null) states.put(page.id(), state);
            }
        }
        Set<String> imported = new HashSet<>();
        for (Space next : incoming.values()) {
            for (Shortcut pin : next.pins) {
                Shortcut live = previous.get(pin.id());
                if (live != null && live.containerId().equals(pin.containerId())) next.pages.add(live);
            }
            for (Shortcut page : next.pages) imported.add(page.id());
        }
        for (Space space : store.spaces) {
            Space next = incoming.values().stream().filter(item -> item.id.equals(space.id)).findFirst().orElse(null);
            // A deleted Space's pages are recovered below rather than closed.
            if (next == null) continue;
            String selected = space.selected >= 0 && space.selected < space.pages.size()
                    ? space.pages.get(space.selected).id() : null;
            ArrayList<Shortcut> pages = new ArrayList<>(next.pages);
            for (Shortcut page : space.pages) {
                if (!imported.contains(page.id())
                        && (!store.syncSpaceTabs() || !linked(store, page.id(), uid) || store.savedTab(space, page) != null)
                        && pages.stream().noneMatch(item -> item.id().equals(page.id()))) pages.add(page);
            }
            space.pages.clear();
            space.pages.addAll(pages);
            space.selected = 0;
            for (int i = 0; i < pages.size(); i++) if (pages.get(i).id().equals(selected)) space.selected = i;
            Set<String> retained = new HashSet<>();
            for (Shortcut page : pages) retained.add(page.id());
            space.unloadedTabs.retainAll(retained);
            for (Shortcut page : space.recentlyClosed) retained.add(page.id());
            space.tabStates.keySet().retainAll(retained);
        }
        for (Space next : incoming.values()) {
            Space destination = store.spaces.stream().filter(item -> item.id.equals(next.id)).findFirst().orElse(next);
            for (Shortcut page : next.pages) {
                Shortcut old = previous.get(page.id());
                if (old != null && old.matches(page.url(), page.containerId()) && states.containsKey(page.id()))
                    destination.tabStates.put(page.id(), states.get(page.id()));
                else destination.tabStates.remove(page.id());
                if (unloaded.contains(page.id())) destination.unloadedTabs.add(page.id());
                destination.recentlyClosed.removeIf(item -> item.id().equals(page.id()));
            }
        }
    }

    static boolean linked(WorkspaceStore store, String id, String uid) {
        return id.startsWith(prefix(uid)) || uid.equals(store.desktopOwner(id));
    }

    private static String localId(Map<String, String> localIds, String prefix, String id) {
        return localIds.getOrDefault(id, prefix + id);
    }

    private static String contextId(JSONObject data) throws JSONException {
        return data.isNull("containerGuid") ? "default" : data.getString("containerGuid");
    }

    private static String container(JSONObject data, Map<String, String> containers) throws JSONException {
        String id = contextId(data);
        containers.putIfAbsent(id, switch (id) {
            case "default" -> "Default";
            case "builtin-1" -> "Personal";
            case "builtin-2" -> "Work";
            case "builtin-3" -> "Banking";
            case "builtin-4" -> "Shopping";
            default -> "Desktop";
        });
        return id;
    }

    static String tabTitle(JSONObject data) {
        String title = data.isNull("staticLabel") ? data.optString("title") : data.optString("staticLabel");
        return title.isEmpty() ? URI.create(data.optString("url")).getHost() : title;
    }

    private static Shortcut shortcut(Map<String, String> localIds, String prefix, String id,
                                     JSONObject data, Map<String, String> containers)
            throws JSONException {
        String url = data.getString("url");
        String title = tabTitle(data);
        String icon = data.optBoolean("hasStaticIcon") ? SiteIcons.customIcon(data.optString("icon")) : "";
        return new Shortcut(localId(localIds, prefix, id), title, url,
                localId(localIds, prefix, container(data, containers)), icon);
    }

    private static List<String> ordered(JSONArray order, Set<String> ids) {
        java.util.LinkedHashSet<String> result = new java.util.LinkedHashSet<>();
        for (int i = 0; order != null && i < order.length(); i++) {
            String id = order.optString(i);
            if (ids.contains(id)) result.add(id);
        }
        result.addAll(ids);
        return new ArrayList<>(result);
    }

    static boolean webUrl(String value) {
        try {
            URI uri = URI.create(value);
            return uri.getHost() != null && uri.getUserInfo() == null &&
                    ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()));
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }
}
