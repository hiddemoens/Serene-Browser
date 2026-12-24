package org.serene.android;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import static org.serene.android.WorkspaceStore.Shortcut;

/** Ordered folder and pin placements within one Space. Pins still own their existing shortcut IDs. */
final class TabFolders {
    static final String ROOT = "";
    record Folder(String id, String name, String icon, JSONObject live) {
        Folder(String id, String name, String icon) { this(id, name, icon, null); }
    }

    final Map<String, Folder> folders = new LinkedHashMap<>();
    final Set<String> expanded = new HashSet<>();
    private final Map<String, String> parents = new LinkedHashMap<>();

    String parent(String id) { return parents.getOrDefault(id, ROOT); }

    Map<String, List<String>> children(List<Shortcut> pins) {
        Set<String> available = new LinkedHashSet<>(folders.keySet());
        for (Shortcut pin : pins) available.add(pin.id());
        Map<String, List<String>> result = new LinkedHashMap<>();
        parents.forEach((id, parent) -> {
            if (available.remove(id)) result.computeIfAbsent(parent, key -> new ArrayList<>()).add(id);
        });
        if (!available.isEmpty()) result.computeIfAbsent(ROOT, key -> new ArrayList<>()).addAll(available);
        return result;
    }

    String add(String name, String parent, List<Shortcut> pins) {
        return add(name, parent, pins, null);
    }

    String add(String name, String parent, List<Shortcut> pins, JSONObject live) {
        for (Shortcut pin : pins) parents.putIfAbsent(pin.id(), ROOT);
        String id = "zen-folder-" + UUID.randomUUID();
        folders.put(id, new Folder(id, name, "", live));
        parents.put(id, parent);
        expanded.add(id);
        return id;
    }

    void move(String id, String parent) {
        parents.remove(id);
        parents.put(id, parent);
        if (!parent.isEmpty()) expanded.add(parent);
    }

    void moveToFront(String id) {
        Map<String, String> ordered = new LinkedHashMap<>();
        ordered.put(id, parent(id));
        ordered.putAll(parents);
        parents.clear();
        parents.putAll(ordered);
    }

    void moveBefore(String id, String before, List<Shortcut> tabs) {
        moveRelative(id, before, tabs, false);
    }

    void moveRelative(String id, String target, List<Shortcut> tabs, boolean after) {
        if (id.equals(target)) return;
        for (Shortcut tab : tabs) parents.putIfAbsent(tab.id(), ROOT);
        if (!parents.containsKey(target) || !parents.containsKey(id)) return;
        String parent = parent(target);
        parents.remove(id);
        Map<String, String> ordered = new LinkedHashMap<>();
        parents.forEach((child, folder) -> {
            if (!after && child.equals(target)) ordered.put(id, parent);
            ordered.put(child, folder);
            if (after && child.equals(target)) ordered.put(id, parent);
        });
        parents.clear();
        parents.putAll(ordered);
    }

    void remove(String id) {
        String parent = parent(id);
        if (folders.remove(id) != null) {
            Map<String, String> ungrouped = new LinkedHashMap<>();
            parents.forEach((child, folder) -> {
                if (child.equals(id)) {
                    parents.forEach((member, owner) -> {
                        if (id.equals(owner)) ungrouped.put(member, parent);
                    });
                } else if (!folder.equals(id)) ungrouped.put(child, folder);
            });
            parents.clear();
            parents.putAll(ungrouped);
        } else parents.remove(id);
        expanded.remove(id);
    }

    boolean contains(String ancestor, String child) {
        for (String id = child; !id.isEmpty(); id = parent(id)) {
            if (ancestor.equals(id)) return true;
        }
        return false;
    }

    void replaceSynced(TabFolders incoming, Predicate<String> synced) {
        folders.keySet().removeIf(id -> synced.test(id) || incoming.folders.containsKey(id));
        folders.putAll(incoming.folders);
        expanded.retainAll(folders.keySet());

        parents.keySet().removeIf(id -> synced.test(id) || incoming.parents.containsKey(id));
        var local = new LinkedHashMap<>(parents);
        parents.clear();
        parents.putAll(incoming.parents);
        local.forEach((id, parent) -> parents.put(id, folders.containsKey(parent) ? parent : ROOT));
    }

    void loadOrder(String parent, Iterable<String> ids) {
        for (String id : ids) parents.put(id, parent);
    }

    JSONArray write(List<Shortcut> pins) throws JSONException {
        JSONArray result = new JSONArray();
        for (var entry : children(pins).entrySet()) {
            for (String id : entry.getValue()) {
                Folder folder = folders.get(id);
                JSONObject node = new JSONObject().put("id", id).put("parent", entry.getKey());
                if (folder != null) node.put("name", folder.name()).put("icon", folder.icon())
                        .put("expanded", expanded.contains(id)).put("live", folder.live());
                result.put(node);
            }
        }
        return result;
    }

    void read(JSONArray nodes) throws JSONException {
        for (int i = 0; nodes != null && i < nodes.length(); i++) {
            JSONObject node = nodes.getJSONObject(i);
            String id = node.getString("id");
            parents.put(id, node.getString("parent"));
            if (node.has("name")) folders.put(id, new Folder(id, node.getString("name"), node.optString("icon"),
                    node.optJSONObject("live")));
            if (node.optBoolean("expanded")) expanded.add(id);
        }
    }
}
