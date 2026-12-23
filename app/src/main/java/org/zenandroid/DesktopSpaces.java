package org.zenandroid;

import static org.zenandroid.WorkspaceStore.*;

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
                    if (data.optBoolean("pinned") && webUrl(data.optString("url"))) tabs.put(id, data);
                }
                case "folder" -> {
                    if (data.isNull("live")) folders.put(id, data);
                }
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
                    incoming.size() % ZenChrome.COLORS.length);
            space.icon = data.isNull("icon") ? "" : data.optString("icon");
            space.theme = data.optJSONObject("theme");
            space.gradient = gradient(space.theme);
            space.texture = SpaceTexture.read(space.theme);
            incoming.put(id, space);
            importPins(space, id, data, folders, tabs, containers, localIds, prefix);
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
        for (Space space : removed) store.active.pages.addAll(space.pages);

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
                                   Map<String, String> containers, Map<String, String> localIds,
                                   String prefix) throws JSONException {
        Map<String, JSONObject> spaceFolders = new LinkedHashMap<>();
        Map<String, Set<String>> children = new LinkedHashMap<>();
        children.put(TabFolders.ROOT, new LinkedHashSet<>());
        for (var entry : folders.entrySet()) {
            JSONObject data = entry.getValue();
            if (!spaceId.equals(data.optString("workspaceUuid"))) continue;
            String id = localId(localIds, prefix, entry.getKey());
            space.folders.folders.put(id, new TabFolders.Folder(id, data.optString("name"),
                    data.isNull("icon") ? "" : data.optString("icon")));
            spaceFolders.put(entry.getKey(), data);
            children.put(entry.getKey(), new LinkedHashSet<>());
        }
        for (var entry : spaceFolders.entrySet()) {
            String id = entry.getKey();
            String parent = entry.getValue().optString("parentFolderId", TabFolders.ROOT);
            if (!validParent(id, parent, spaceFolders)) parent = TabFolders.ROOT;
            children.get(parent).add(id);
        }
        for (String id : ordered(spaceData.optJSONArray("children"), tabs.keySet())) {
            JSONObject tab = tabs.get(id);
            if (tab.optBoolean("essential") || !spaceId.equals(tab.optString("workspaceUuid"))) continue;
            space.pins.add(shortcut(localIds, prefix, id, tab, containers));
            String parent = tab.optString("folderId", TabFolders.ROOT);
            children.getOrDefault(parent, children.get(TabFolders.ROOT)).add(id);
        }
        for (var entry : children.entrySet()) {
            String parent = entry.getKey();
            JSONObject data = parent.isEmpty() ? spaceData : spaceFolders.get(parent);
            List<String> order = ordered(data.optJSONArray("children"), entry.getValue()).stream()
                    .map(id -> localId(localIds, prefix, id)).collect(Collectors.toList());
            space.folders.loadOrder(parent.isEmpty() ? parent : localId(localIds, prefix, parent), order);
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
        current.removeIf(item -> linked(store, item.id(), uid) || imported.contains(item.id()));
        current.addAll(0, incoming);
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

    private static Shortcut shortcut(Map<String, String> localIds, String prefix, String id,
                                     JSONObject data, Map<String, String> containers)
            throws JSONException {
        String url = data.getString("url");
        String title = data.isNull("staticLabel") ? data.optString("title") : data.getString("staticLabel");
        if (title.isEmpty()) title = URI.create(url).getHost();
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
