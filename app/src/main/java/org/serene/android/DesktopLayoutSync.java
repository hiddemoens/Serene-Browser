package org.serene.android;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Rebase local sidebar edits onto the latest desktop snapshot. Desktop-only fields stay in their records. */
final class DesktopLayoutSync {
    record Snapshot(String account, Map<String, JSONObject> records, Map<String, String> localIds,
                    Set<String> published, boolean syncSpaceTabs) {
        JSONArray json() {
            return new JSONArray(records.values());
        }

        boolean matches(Snapshot other) {
            return syncSpaceTabs == other.syncSpaceTabs && json().toString().equals(other.json().toString());
        }
    }

    record Plan(List<JSONObject> writes, JSONArray acknowledged) {}

    static Map<String, String> syncedIds(Snapshot snapshot, String records) throws JSONException {
        Map<String, String> ids = new LinkedHashMap<>();
        for (var entry : index(new JSONArray(records)).entrySet()) {
            String local = snapshot.localIds().get(entry.getKey());
            if (local != null && data(entry.getValue()) != null) ids.put(entry.getKey(), local);
        }
        return ids;
    }

    static JSONArray baseline(Snapshot snapshot, String raw) throws JSONException {
        Map<String, JSONObject> remote = index(new JSONArray(raw));
        JSONArray result = new JSONArray();
        for (var entry : snapshot.records().entrySet()) {
            JSONObject item = entry.getValue();
            if (data(remote.get(entry.getKey())) == null) continue;
            JSONObject projected = new JSONObject(item.getJSONObject("data").toString());
            switch (item.getString("kind")) {
                case "space", "folder" -> projected.put("children", existing(projected.getJSONArray("children"), remote));
                case "layout" -> {
                    projected.put("spaces", existing(projected.getJSONArray("spaces"), remote));
                    JSONObject tiles = projected.getJSONObject("essentials");
                    List<String> contexts = new ArrayList<>();
                    tiles.keys().forEachRemaining(contexts::add);
                    for (String id : contexts) {
                        JSONArray order = existing(tiles.getJSONArray(id), remote);
                        if (order.length() == 0) tiles.remove(id);
                        else tiles.put(id, order);
                    }
                }
            }
            result.put(record(entry.getKey(), item.getString("kind"), projected));
        }
        return result;
    }

    static Snapshot capture(WorkspaceStore store, String uid) throws JSONException {
        String prefix = DesktopSpaces.prefix(uid);
        Map<String, JSONObject> records = new LinkedHashMap<>();
        Map<String, String> aliases = new LinkedHashMap<>();
        Map<String, String> contexts = new LinkedHashMap<>();
        Set<String> published = new LinkedHashSet<>();
        Set<String> used = new LinkedHashSet<>();
        JSONArray spaces = new JSONArray();
        JSONObject essentials = new JSONObject();

        for (var space : store.spaces) {
            if (!eligible(store, space.id, uid) || store.demoSpace(space)) continue;
            used.add(space.containerId);
            for (var tab : space.pins) used.add(tab.containerId());
            if (store.syncSpaceTabs()) for (var tab : space.pages) used.add(tab.containerId());
        }
        for (var container : store.containers) {
            String id = container.id();
            if (!eligible(store, id, uid)) continue;
            boolean localPreset = "personal".equals(id) || "work".equals(id)
                    || WorkspaceStore.DEFAULT_CONTAINER_ID.equals(id);
            if (localPreset && !used.contains(id)
                    && !uid.equals(store.desktopOwner(id))) continue;
            String guid = id.startsWith(prefix) ? id.substring(prefix.length()) : id;
            if (localPreset) {
                guid = UUID.nameUUIDFromBytes((store.desktopDeviceId + ":" + id)
                        .getBytes(StandardCharsets.UTF_8)).toString();
            }
            contexts.put(id, guid);
            register(store, uid, id, guid, aliases, published);
            if (!"default".equals(guid)) records.put(guid, record(guid, "container", new JSONObject()
                    .put("guid", guid).put("name", container.name()).put("icon", container.icon())
                    .put("color", container.color())));
        }
        for (var space : store.spaces) {
            if (!eligible(store, space.id, uid) || store.demoSpace(space)) continue;
            String context = contexts.get(space.containerId);
            if (context == null) continue;
            String id = rawId(space.id, prefix);
            register(store, uid, space.id, id, aliases, published);
            tabs(store, uid, space.pins, space, true, contexts, records, aliases, published);
            List<WorkspaceStore.Shortcut> sidebar = store.syncSpaceTabs() ? store.sidebarTabs(space) : space.pins;
            if (store.syncSpaceTabs()) {
                List<WorkspaceStore.Shortcut> pages = sidebar.stream().filter(item -> !space.pins.contains(item))
                        .collect(java.util.stream.Collectors.toList());
                tabs(store, uid, pages, space, false, contexts, records, aliases, published);
            }
            var order = space.folders.children(sidebar);
            for (var folder : space.folders.folders.values()) {
                if (!eligible(store, folder.id(), uid)) continue;
                String folderId = rawId(folder.id(), prefix);
                register(store, uid, folder.id(), folderId, aliases, published);
                records.put(folderId, record(folderId, "folder", new JSONObject().put("folderId", folderId)
                        .put("name", folder.name()).put("icon", folder.icon().isEmpty() ? JSONObject.NULL : folder.icon())
                        .put("workspaceUuid", id).put("parentFolderId", folderParent(store, uid, space, folder.id()))
                        .put("live", folder.live() == null ? JSONObject.NULL : liveConfig(folder.live()))
                        .put("children", folder.live() == null
                                ? childIds(store, uid, order.getOrDefault(folder.id(), List.of())) : new JSONArray())));
            }
            JSONArray children = childIds(store, uid, order.getOrDefault(TabFolders.ROOT, List.of()));
            records.put(id, record(id, "space", new JSONObject().put("uuid", id).put("name", space.name)
                    .put("containerGuid", nullableContext(context)).put("children", children)
                    .put("icon", space.icon.isEmpty() ? JSONObject.NULL : space.icon)
                    .put("theme", space.theme == null ? JSONObject.NULL : new JSONObject(space.theme.toString()))));
            spaces.put(id);
        }
        for (var context : contexts.entrySet()) {
            List<WorkspaceStore.Shortcut> items = store.essentials.get(context.getKey());
            if (items == null || items.isEmpty() || (!used.contains(context.getKey())
                    && !published.contains(context.getValue()))) continue;
            JSONArray tiles = tabs(store, uid, items, null, true, contexts, records, aliases, published);
            if (tiles.length() > 0) essentials.put(context.getValue(), tiles);
        }
        if (store.syncSpaceTabs()) {
            for (var space : store.spaces) {
                for (TabSplit split : space.splits) {
                    if (!eligible(store, split.id(), uid)) continue;
                    String id = rawId(split.id(), prefix);
                    String first = rawId(split.first(), prefix), second = rawId(split.second(), prefix);
                    JSONObject left = data(records.get(first)), right = data(records.get(second));
                    register(store, uid, split.id(), id, aliases, published);
                    if (!splitMembers(left, right, rawId(space.id, prefix))) continue;
                    records.put(id, record(id, "split", new JSONObject().put("splitId", id)
                            .put("tabs", new JSONArray(List.of(first, second))).put("gridType", split.grid())
                            .put("workspaceUuid", left.getString("workspaceUuid")).put("folderId", left.get("folderId"))
                            .put("pinned", left.optBoolean("pinned"))));
                }
            }
        }
        records.put("layout", record("layout", "layout", new JSONObject().put("spaces", spaces)
                .put("essentials", essentials)));
        return new Snapshot(uid, records, aliases, published, store.syncSpaceTabs());
    }

    private static JSONArray tabs(WorkspaceStore store, String uid, List<WorkspaceStore.Shortcut> items,
                                  WorkspaceStore.Space space, boolean pinned, Map<String, String> contexts, Map<String, JSONObject> records,
                                  Map<String, String> aliases, Set<String> published) throws JSONException {
        JSONArray order = new JSONArray();
        for (var item : items) {
            String context = contexts.get(item.containerId());
            if (context == null || !eligible(store, item.id(), uid) || !DesktopSpaces.webUrl(item.url())) continue;
            String id = rawId(item.id(), DesktopSpaces.prefix(uid));
            register(store, uid, item.id(), id, aliases, published);
            records.put(id, record(id, "tab", new JSONObject().put("tabId", id)
                    .put("url", item.url()).put("title", item.title())
                    .put("icon", item.customIcon()).put("hasStaticIcon", !item.customIcon().isEmpty())
                    .put("workspaceUuid", space == null ? JSONObject.NULL : rawId(space.id, DesktopSpaces.prefix(uid)))
                    .put("containerGuid", nullableContext(context)).put("pinned", pinned).put("essential", space == null)
                    .put("folderId", folderParent(store, uid, space, item.id())).put("staticLabel", JSONObject.NULL).put("defaultContainer", false)));
            order.put(id);
        }
        return order;
    }

    private static JSONObject liveConfig(JSONObject config) throws JSONException {
        JSONObject source = new JSONObject(config.toString());
        JSONObject state = source.optJSONObject("state");
        if (state != null) {
            state.remove("lastFetched");
            state.remove("lastErrorId");
        }
        return source;
    }

    private static Object folderParent(WorkspaceStore store, String uid, WorkspaceStore.Space space, String id) {
        if (space == null) return JSONObject.NULL;
        String parent = space.folders.parent(id);
        return parent.isEmpty() || !eligible(store, parent, uid) ? JSONObject.NULL
                : rawId(parent, DesktopSpaces.prefix(uid));
    }

    private static JSONArray childIds(WorkspaceStore store, String uid, List<String> children) {
        JSONArray result = new JSONArray();
        for (String id : children) {
            if (eligible(store, id, uid)) result.put(rawId(id, DesktopSpaces.prefix(uid)));
        }
        return result;
    }

    private static boolean eligible(WorkspaceStore store, String localId, String uid) {
        if (LiveFolders.generated(localId)) return false;
        if (localId.startsWith("desktop:")) return localId.startsWith(DesktopSpaces.prefix(uid));
        String owner = store.desktopOwner(localId);
        return owner == null || owner.equals(uid);
    }

    private static void register(WorkspaceStore store, String uid, String localId, String id,
                                 Map<String, String> aliases, Set<String> published) {
        aliases.put(id, localId);
        if (localId.startsWith("desktop:") || uid.equals(store.desktopOwner(localId))) published.add(id);
    }

    private static String rawId(String id, String prefix) {
        return id.startsWith(prefix) ? id.substring(prefix.length()) : id;
    }

    private static Object nullableContext(String id) { return "default".equals(id) ? JSONObject.NULL : id; }

    private static JSONObject record(String id, String kind, JSONObject data) throws JSONException {
        return new JSONObject().put("id", id).put("kind", kind).put("data", data);
    }

    static Plan plan(Snapshot current, JSONArray last, Map<String, JSONObject> remote) throws JSONException {
        Map<String, JSONObject> previous = index(last);
        Map<String, JSONObject> acknowledged = new LinkedHashMap<>(previous);
        List<JSONObject> writes = new ArrayList<>();
        Map<String, JSONObject> result = new LinkedHashMap<>(remote);
        removeSplits(current, previous, remote, result, acknowledged, writes);
        Set<String> splitTabs = splitTabs(result);
        for (var local : current.records().entrySet()) {
            String id = local.getKey();
            JSONObject item = local.getValue();
            String kind = item.getString("kind");
            if ("layout".equals(kind) || "split".equals(kind)) continue;
            JSONObject old = data(previous.get(id));
            JSONObject incoming = data(remote.get(id));
            JSONObject desired = item.getJSONObject("data");
            if (incoming == null) {
                if (old == null && !current.published().contains(id) && !remote.containsKey(id)) {
                    JSONObject node = new JSONObject(desired.toString());
                    if ("space".equals(kind) || "folder".equals(kind)) node.put("children", new JSONArray());
                    if (!node.isNull("theme")) node.put("theme", SpaceTheme.complete(node.getJSONObject("theme")));
                    String field = "folder".equals(kind) ? "parentFolderId" : "folderId";
                    if (!validParent(id, field, node, current, result)) node.put(field, JSONObject.NULL);
                    write(id, record(id, kind, node), item, result, acknowledged, writes);
                }
                continue;
            }
            if (old == null || !kind.equals(remote.get(id).optString("kind"))) continue;
            JSONObject merged = new JSONObject(incoming.toString());
            switch (kind) {
                case "container" -> change(old, desired, merged, "name", "icon", "color");
                case "space" -> {
                    change(old, desired, merged, "name", "containerGuid", "icon");
                    mergeTheme(old.optJSONObject("theme"), desired.optJSONObject("theme"), merged);
                }
                case "folder" -> {
                    if (!sameFolder(old, incoming)) continue;
                    change(old, desired, merged, "name", "icon");
                    if (sameLive(old, incoming)) change(old, desired, merged, "live");
                    moveChild(id, "parentFolderId", old, desired, merged, current, result);
                }
                case "tab" -> {
                    if (!samePin(old, incoming) || splitTabs.contains(id)) continue;
                    change(old, desired, merged, "url", "icon", "hasStaticIcon");
                    if (same(old.opt("workspaceUuid"), incoming.opt("workspaceUuid"))
                            && !same(old.opt("workspaceUuid"), desired.opt("workspaceUuid"))) {
                        JSONObject destination = data(result.get(desired.optString("workspaceUuid")));
                        if (destination == null && !current.published().contains(desired.optString("workspaceUuid")))
                            destination = data(current.records().get(desired.optString("workspaceUuid")));
                        if (destination != null) merged.put("workspaceUuid", desired.get("workspaceUuid"))
                                .put("folderId", desired.get("folderId"));
                    }
                    moveChild(id, "folderId", old, desired, merged, current, result);
                    if (old.optBoolean("pinned")) {
                        if (!old.getString("title").equals(desired.getString("title")))
                            merged.put("staticLabel", desired.getString("title"));
                    } else change(old, desired, merged, "title");
                }
            }
            if (!same(incoming, merged))
                write(id, record(id, kind, merged), item, result, acknowledged, writes);
        }
        mergeSplits(current, previous, remote, result, acknowledged, writes);
        splitTabs = splitTabs(result);
        Set<String> deletedSpaces = new LinkedHashSet<>();
        Set<String> preservedSpaces = new LinkedHashSet<>();
        for (var entry : previous.entrySet()) {
            String id = entry.getKey();
            if (current.records().containsKey(id) || !"space".equals(entry.getValue().optString("kind"))) continue;
            JSONObject old = data(entry.getValue());
            JSONObject incoming = data(remote.get(id));
            if (old == null || incoming == null || !"space".equals(remote.get(id).optString("kind"))) continue;
            if (!unchangedSpace(id, old, incoming, previous, remote, result, current.syncSpaceTabs())) {
                preservedSpaces.add(id);
                continue;
            }
            write(id, new JSONObject().put("id", id).put("deleted", true), null, result, acknowledged, writes);
            deletedSpaces.add(id);
        }
        for (var entry : previous.entrySet()) {
            String id = entry.getKey();
            if (current.records().containsKey(id)) continue;
            JSONObject old = data(entry.getValue());
            JSONObject incoming = data(remote.get(id));
            if (old == null || incoming == null
                    || !entry.getValue().optString("kind").equals(remote.get(id).optString("kind"))) continue;
            String kind = entry.getValue().optString("kind");
            if ("container".equals(kind)) {
                boolean referenced = remote.values().stream().map(DesktopLayoutSync::data)
                        .filter(record -> record != null)
                        .anyMatch(record -> id.equals(record.optString("containerGuid")));
                if (!referenced && sameFields(old, incoming, "name", "icon", "color"))
                    write(id, new JSONObject().put("id", id).put("deleted", true), null, result, acknowledged, writes);
            } else if ("folder".equals(kind) && deletedSpaces.contains(old.optString("workspaceUuid"))
                    && old.optString("workspaceUuid").equals(incoming.optString("workspaceUuid"))) {
                write(id, new JSONObject().put("id", id).put("deleted", true), null, result, acknowledged, writes);
            } else if ("tab".equals(kind) && deletedSpaces.contains(old.optString("workspaceUuid"))
                    && old.optString("workspaceUuid").equals(incoming.optString("workspaceUuid"))
                    && (old.optBoolean("pinned") || current.syncSpaceTabs())) {
                write(id, new JSONObject().put("id", id).put("deleted", true), null, result, acknowledged, writes);
            }
        }
        Set<String> preservedChildren = new LinkedHashSet<>();
        for (JSONObject record : remote.values()) {
            if (!"split".equals(record.optString("kind")) || data(record) == null
                    || data(result.get(record.optString("id"))) == null) continue;
            preservedChildren.addAll(strings(data(record).optJSONArray("tabs")));
        }
        for (var entry : previous.entrySet()) {
            String id = entry.getKey();
            JSONObject incoming = data(remote.get(id));
            if (current.records().containsKey(id) || incoming == null) continue;
            if (!"tab".equals(entry.getValue().optString("kind")) || !"tab".equals(remote.get(id).optString("kind"))) continue;
            JSONObject old = entry.getValue().getJSONObject("data");
            if (!old.optBoolean("pinned") && !current.syncSpaceTabs()) continue;
            if (!samePin(old, incoming) || !same(old.opt("folderId"), incoming.opt("folderId"))
                    || !same(old.opt("url"), incoming.opt("url"))
                    || (!old.optBoolean("pinned") && !same(old.opt("title"), DesktopSpaces.tabTitle(incoming)))
                    || splitTabs.contains(id)) {
                preservedChildren.add(id);
                continue;
            }
            if (old.optBoolean("essential")) {
                String context = old.isNull("containerGuid") ? "default" : old.getString("containerGuid");
                if (!current.localIds().containsKey(context)) continue;
            } else if (!current.records().containsKey(old.optString("workspaceUuid"))) continue;
            write(id, new JSONObject().put("id", id).put("deleted", true), null, result, acknowledged, writes);
        }
        if (!current.syncSpaceTabs()) {
            for (var entry : remote.entrySet()) {
                JSONObject tab = data(entry.getValue());
                if ("tab".equals(entry.getValue().optString("kind")) && tab != null && !tab.optBoolean("pinned"))
                    preservedChildren.add(entry.getKey());
            }
        }
        for (var entry : previous.entrySet()) {
            String id = entry.getKey();
            JSONObject old = data(entry.getValue());
            JSONObject incoming = data(result.get(id));
            if (current.records().containsKey(id) || incoming == null || old == null) continue;
            if (!"folder".equals(entry.getValue().optString("kind"))
                    || !"folder".equals(result.get(id).optString("kind"))) continue;
            if (!sameFolder(old, incoming) || !sameLive(old, incoming)
                    || !same(old.opt("parentFolderId"), incoming.opt("parentFolderId"))
                    || !current.records().containsKey(old.optString("workspaceUuid"))
                    || hasFolderChildren(id, incoming, result)) {
                preservedChildren.add(id);
                continue;
            }
            write(id, new JSONObject().put("id", id).put("deleted", true), null, result, acknowledged, writes);
        }
        for (var local : current.records().entrySet()) {
            String id = local.getKey();
            String kind = local.getValue().optString("kind");
            if (!"space".equals(kind) && !"folder".equals(kind)) continue;
            JSONObject node = data(result.get(id));
            if (node == null || ("folder".equals(kind) && !node.isNull("live"))) continue;
            String folder = "folder".equals(kind) ? id : null;
            String space = folder == null ? id : node.optString("workspaceUuid");
            JSONObject old = data(previous.get(id));
            JSONArray desired = sidebarEntries(local.getValue().getJSONObject("data").getJSONArray("children"),
                    space, folder, result, preservedChildren);
            JSONArray before = old == null ? null
                    : sidebarEntries(old.getJSONArray("children"), space, folder, remote, preservedChildren);
            JSONArray latestChildren = node.optJSONArray("children");
            // A dissolved split returns its surviving tabs to the former group slot.
            List<String> desiredIds = strings(desired);
            JSONArray expanded = new JSONArray();
            for (String child : strings(latestChildren)) {
                JSONObject oldSplit = data(remote.get(child));
                if (oldSplit != null && "split".equals(remote.get(child).optString("kind"))
                        && data(result.get(child)) == null) {
                    for (String member : strings(oldSplit.optJSONArray("tabs"))) {
                        if (desiredIds.contains(member)) expanded.put(member);
                    }
                } else expanded.put(child);
            }
            JSONArray order = groupChildren(mergeOrder(expanded, before, desired), space, folder, result, remote);
            if (!same(node.optJSONArray("children"), order)) {
                int existing = position(writes, id);
                JSONObject updated = record(id, kind, new JSONObject(node.toString()).put("children", order));
                if (existing >= 0) writes.set(existing, updated);
                else writes.add(updated);
                result.put(id, updated);
                acknowledged.put(id, local.getValue());
            }
        }
        JSONObject latest = data(remote.get("layout"));
        JSONObject wanted = current.records().get("layout").getJSONObject("data");
        JSONObject prior = data(previous.get("layout"));
        JSONObject merged = new JSONObject(latest.toString());
        merged.put("spaces", mergeOrder(latest.getJSONArray("spaces"),
                prior == null ? null : without(prior.getJSONArray("spaces"), preservedSpaces),
                existing(wanted.getJSONArray("spaces"), result)));
        JSONObject latestTiles = latest.optJSONObject("essentials");
        JSONObject wantedTiles = wanted.getJSONObject("essentials");
        JSONObject priorTiles = prior == null ? null : prior.getJSONObject("essentials");
        JSONObject tiles = latestTiles == null ? new JSONObject() : new JSONObject(latestTiles.toString());
        Set<String> contexts = new LinkedHashSet<>();
        wantedTiles.keys().forEachRemaining(contexts::add);
        if (priorTiles != null) priorTiles.keys().forEachRemaining(contexts::add);
        for (String id : contexts) {
            JSONArray before = priorTiles == null ? null : essentialTabs(priorTiles.optJSONArray(id), id, remote);
            JSONArray order = mergeOrder(tiles.optJSONArray(id), before, essentialTabs(wantedTiles.optJSONArray(id), id, result));
            if (order.length() == 0) tiles.remove(id);
            else tiles.put(id, order);
        }
        merged.put("essentials", tiles);
        if (!same(latest, merged)) write("layout", record("layout", "layout", merged), current.records().get("layout"),
                result, acknowledged, writes);
        return new Plan(writes, new JSONArray(acknowledged.values()));
    }

    static boolean splitMembers(JSONObject first, JSONObject second, String space) {
        return first != null && second != null && !first.optBoolean("essential") && !second.optBoolean("essential")
                && space.equals(first.optString("workspaceUuid")) && space.equals(second.optString("workspaceUuid"))
                && first.optBoolean("pinned") == second.optBoolean("pinned")
                && same(first.opt("folderId"), second.opt("folderId"));
    }

    private static boolean sameSplit(JSONObject first, JSONObject second) {
        return first != null && second != null
                && sameFields(first, second, "splitId", "gridType", "tabs", "workspaceUuid", "folderId", "pinned");
    }

    private static Set<String> splitTabs(Map<String, JSONObject> records) {
        Set<String> tabs = new LinkedHashSet<>();
        for (JSONObject entry : records.values()) {
            if ("split".equals(entry.optString("kind")) && data(entry) != null)
                tabs.addAll(strings(data(entry).optJSONArray("tabs")));
        }
        return tabs;
    }

    private static void removeSplits(Snapshot current, Map<String, JSONObject> previous, Map<String, JSONObject> remote,
                                     Map<String, JSONObject> result, Map<String, JSONObject> acknowledged,
                                     List<JSONObject> writes) throws JSONException {
        if (!current.syncSpaceTabs()) return;
        for (var entry : previous.entrySet()) {
            String id = entry.getKey();
            if (!"split".equals(entry.getValue().optString("kind")) || current.localIds().containsKey(id)) continue;
            JSONObject incoming = data(remote.get(id));
            if (incoming != null && "split".equals(remote.get(id).optString("kind"))
                    && sameSplit(data(entry.getValue()), incoming)
                    && incoming.length() == data(entry.getValue()).length())
                write(id, new JSONObject().put("id", id).put("deleted", true), null, result, acknowledged, writes);
        }
    }

    private static void mergeSplits(Snapshot current, Map<String, JSONObject> previous, Map<String, JSONObject> remote,
                                    Map<String, JSONObject> result, Map<String, JSONObject> acknowledged,
                                    List<JSONObject> writes) throws JSONException {
        if (!current.syncSpaceTabs()) return;
        for (var entry : current.records().entrySet()) {
            String id = entry.getKey();
            if (!"split".equals(entry.getValue().optString("kind"))) continue;
            JSONObject desired = data(entry.getValue()), old = data(previous.get(id)), incoming = data(remote.get(id));
            List<String> members = strings(desired.optJSONArray("tabs"));
            if (!splitMembers(data(result.get(members.get(0))), data(result.get(members.get(1))),
                    desired.getString("workspaceUuid"))) continue;
            boolean overlaps = result.entrySet().stream().anyMatch(other -> !id.equals(other.getKey())
                    && "split".equals(other.getValue().optString("kind")) && data(other.getValue()) != null
                    && strings(data(other.getValue()).optJSONArray("tabs")).stream().anyMatch(members::contains));
            if (overlaps) continue;
            if (incoming == null) {
                if (old == null && !remote.containsKey(id) && !current.published().contains(id))
                    write(id, entry.getValue(), entry.getValue(), result, acknowledged, writes);
            } else if ("split".equals(remote.get(id).optString("kind")) && sameSplit(old, incoming)
                    && !sameSplit(old, desired)) {
                JSONObject merged = new JSONObject(incoming.toString());
                change(old, desired, merged, "gridType", "tabs", "workspaceUuid", "folderId", "pinned");
                write(id, record(id, "split", merged), entry.getValue(), result, acknowledged, writes);
            }
        }
    }

    private static JSONArray groupChildren(JSONArray order, String space, String folder,
                                           Map<String, JSONObject> records, Map<String, JSONObject> remote) {
        Map<String, String> groups = new LinkedHashMap<>();
        for (var entry : records.entrySet()) {
            JSONObject split = data(entry.getValue());
            if (remote.containsKey(entry.getKey()) || split == null || !"split".equals(entry.getValue().optString("kind"))
                    || !space.equals(split.optString("workspaceUuid")) || !parentMatches(split, "folderId", folder))
                continue;
            for (String member : strings(split.optJSONArray("tabs"))) groups.putIfAbsent(member, entry.getKey());
        }
        Set<String> grouped = new LinkedHashSet<>();
        for (String child : strings(order)) grouped.add(groups.getOrDefault(child, child));
        return new JSONArray(grouped);
    }

    private static JSONObject data(JSONObject record) {
        return record == null || record.optBoolean("deleted") ? null : record.optJSONObject("data");
    }

    private static Map<String, JSONObject> index(JSONArray records) throws JSONException {
        Map<String, JSONObject> result = new LinkedHashMap<>();
        for (int i = 0; i < records.length(); i++) {
            JSONObject record = records.getJSONObject(i);
            result.put(record.getString("id"), record);
        }
        return result;
    }

    private static void change(JSONObject old, JSONObject desired, JSONObject remote, String... fields) throws JSONException {
        for (String field : fields) if (!same(old.opt(field), desired.opt(field))) remote.put(field, desired.get(field));
    }

    private static void mergeTheme(JSONObject old, JSONObject desired, JSONObject space) throws JSONException {
        if (desired == null) return;
        JSONObject empty = new JSONObject();
        if (old == null) old = empty;
        JSONObject incoming = space.optJSONObject("theme");
        JSONObject merged = incoming == null ? empty : new JSONObject(incoming.toString());
        boolean colorsChanged = desired.has("gradientColors")
                && !same(old.opt("gradientColors"), desired.opt("gradientColors"));
        boolean textureChanged = desired.has("texture") && desired.has("textureType")
                && (!same(old.opt("texture"), desired.opt("texture"))
                || !same(old.opt("textureType"), desired.opt("textureType")));
        if (colorsChanged) merged.put("gradientColors", desired.getJSONArray("gradientColors"));
        if (textureChanged) merged.put("texture", desired.get("texture")).put("textureType", desired.get("textureType"));
        if (colorsChanged || textureChanged) space.put("theme", SpaceTheme.complete(merged));
    }

    private static void write(String id, JSONObject value, JSONObject local, Map<String, JSONObject> result,
                              Map<String, JSONObject> acknowledged, List<JSONObject> writes) {
        writes.add(value);
        result.put(id, value);
        if (local == null) acknowledged.remove(id);
        else acknowledged.put(id, local);
    }

    private static int position(List<JSONObject> writes, String id) {
        for (int i = 0; i < writes.size(); i++) if (id.equals(writes.get(i).optString("id"))) return i;
        return -1;
    }

    private static boolean samePin(JSONObject old, JSONObject incoming) {
        return old.optBoolean("pinned") == incoming.optBoolean("pinned")
                && old.optBoolean("essential") == incoming.optBoolean("essential")
                && same(old.opt("workspaceUuid"), incoming.opt("workspaceUuid"))
                && same(old.opt("containerGuid"), incoming.opt("containerGuid"));
    }

    private static boolean unchangedSpace(String id, JSONObject old, JSONObject incoming,
                                          Map<String, JSONObject> previous, Map<String, JSONObject> remote,
                                          Map<String, JSONObject> result, boolean syncSpaceTabs) throws JSONException {
        if (!sameFields(old, incoming, "name", "icon", "theme", "containerGuid", "children")) return false;
        for (var entry : remote.entrySet()) {
            JSONObject item = data(entry.getValue());
            if (item == null || !id.equals(item.optString("workspaceUuid"))) continue;
            JSONObject projected = data(result.get(entry.getKey()));
            if (projected == null || !id.equals(projected.optString("workspaceUuid"))) continue;
            JSONObject before = data(previous.get(entry.getKey()));
            if (before == null || !entry.getValue().optString("kind").equals(previous.get(entry.getKey()).optString("kind")))
                return false;
            switch (entry.getValue().optString("kind")) {
                case "folder" -> {
                    if (!sameFields(before, item, "name", "icon", "workspaceUuid", "parentFolderId", "children")
                            || !sameLive(before, item)) return false;
                }
                case "tab" -> {
                    String title = item.isNull("staticLabel") ? item.optString("title") : item.optString("staticLabel");
                    if ((!item.optBoolean("pinned") && !syncSpaceTabs) || !samePin(before, item)
                            || !sameFields(before, item, "url", "folderId") || !before.optString("title").equals(title))
                        return false;
                }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean sameFields(JSONObject left, JSONObject right, String... fields) {
        for (String field : fields) if (!same(left.opt(field), right.opt(field))) return false;
        return true;
    }

    private static JSONArray without(JSONArray ids, Set<String> excluded) {
        JSONArray result = new JSONArray();
        for (String id : strings(ids)) if (!excluded.contains(id)) result.put(id);
        return result;
    }

    private static boolean sameFolder(JSONObject old, JSONObject incoming) {
        return old.isNull("live") == incoming.isNull("live")
                && same(old.opt("workspaceUuid"), incoming.opt("workspaceUuid"));
    }

    private static boolean sameLive(JSONObject old, JSONObject incoming) throws JSONException {
        JSONObject before = old.optJSONObject("live");
        JSONObject after = incoming.optJSONObject("live");
        return same(before == null ? null : liveConfig(before), after == null ? null : liveConfig(after));
    }

    private static void moveChild(String id, String field, JSONObject old, JSONObject desired, JSONObject merged,
                                  Snapshot current, Map<String, JSONObject> result) throws JSONException {
        Object parent = desired.opt(field);
        if (!same(old.opt(field), parent) && same(old.opt(field), merged.opt(field))
                && validParent(id, field, desired, current, result)) merged.put(field, parent);
    }

    private static boolean validParent(String id, String field, JSONObject desired,
                                       Snapshot current, Map<String, JSONObject> result) {
        String space = desired.optString("workspaceUuid");
        Set<String> visited = new LinkedHashSet<>();
        visited.add(id);
        for (String folder = desired.isNull(field) ? "" : desired.optString(field); !folder.isEmpty(); ) {
            JSONObject item = result.get(folder);
            if (item == null && !current.published().contains(folder)) item = current.records().get(folder);
            JSONObject node = data(item);
            if (node == null || !"folder".equals(item.optString("kind")) || !node.isNull("live")
                    || !space.equals(node.optString("workspaceUuid")) || !visited.add(folder)) return false;
            folder = node.isNull("parentFolderId") ? "" : node.optString("parentFolderId");
        }
        return true;
    }

    private static boolean hasFolderChildren(String id, JSONObject folder, Map<String, JSONObject> records) {
        for (JSONObject item : records.values()) {
            JSONObject child = data(item);
            if (child != null && (id.equals(child.optString("folderId")) && !"folder".equals(item.optString("kind"))
                    || id.equals(child.optString("parentFolderId")))) return true;
        }
        // Keep the folder if a newer desktop client included a child type Android cannot resolve.
        return strings(folder.optJSONArray("children")).stream().anyMatch(child -> !records.containsKey(child));
    }

    private static JSONArray sidebarEntries(JSONArray ids, String space, String folder,
                                            Map<String, JSONObject> records, Set<String> preservedChildren) {
        JSONArray result = new JSONArray();
        for (String id : strings(ids)) {
            JSONObject item = records.get(id);
            JSONObject data = data(item);
            if (data == null || preservedChildren.contains(id) || !space.equals(data.optString("workspaceUuid"))) continue;
            boolean belongs = switch (item.optString("kind")) {
                case "tab" -> !data.optBoolean("essential")
                        && parentMatches(data, "folderId", folder);
                case "folder" -> parentMatches(data, "parentFolderId", folder);
                default -> false;
            };
            if (belongs) result.put(id);
        }
        return result;
    }

    private static boolean parentMatches(JSONObject record, String field, String parent) {
        return parent == null ? record.isNull(field) : parent.equals(record.optString(field));
    }

    private static JSONArray essentialTabs(JSONArray ids, String context, Map<String, JSONObject> records) {
        JSONArray result = new JSONArray();
        for (String id : strings(ids)) {
            JSONObject tab = data(records.get(id));
            if (tab != null && tab.optBoolean("essential")
                    && context.equals(tab.isNull("containerGuid") ? "default" : tab.optString("containerGuid")))
                result.put(id);
        }
        return result;
    }

    private static JSONArray existing(JSONArray ids, Map<String, JSONObject> records) {
        JSONArray result = new JSONArray();
        for (String id : strings(ids)) if (data(records.get(id)) != null) result.put(id);
        return result;
    }

    private static List<String> strings(JSONArray values) {
        List<String> result = new ArrayList<>();
        for (int i = 0; values != null && i < values.length(); i++) result.add(values.optString(i));
        return result;
    }

    private static JSONArray mergeOrder(JSONArray server, JSONArray old, JSONArray desired) {
        List<String> latest = strings(server);
        List<String> before = strings(old);
        List<String> wanted = strings(desired);
        if (old == null) {
            Set<String> order = new LinkedHashSet<>(latest);
            order.addAll(wanted);
            return new JSONArray(order);
        }
        if (before.equals(wanted)) return new JSONArray(latest);
        Set<String> owned = new LinkedHashSet<>(before);
        owned.addAll(wanted);
        List<String> order = new ArrayList<>();
        int next = 0;
        for (String id : latest) {
            if (!owned.contains(id)) order.add(id);
            else if (next < wanted.size()) order.add(wanted.get(next++));
        }
        order.addAll(wanted.subList(next, wanted.size()));
        return new JSONArray(order);
    }

    private static boolean same(Object left, Object right) {
        if (left == null || JSONObject.NULL.equals(left)) return right == null || JSONObject.NULL.equals(right);
        return right != null && left.toString().equals(right.toString());
    }

    private DesktopLayoutSync() {}
}
