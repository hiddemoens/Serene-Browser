package org.zenandroid;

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
                    Set<String> published) {
        JSONArray json() {
            return new JSONArray(records.values());
        }

        boolean matches(Snapshot other) {
            return json().toString().equals(other.json().toString());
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
                case "space" -> projected.put("children", existing(projected.getJSONArray("children"), remote));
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
            JSONArray children = tabs(store, uid, space.pins, id, contexts, records, aliases, published);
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
            JSONArray tiles = tabs(store, uid, items, null, contexts, records, aliases, published);
            if (tiles.length() > 0) essentials.put(context.getValue(), tiles);
        }
        records.put("layout", record("layout", "layout", new JSONObject().put("spaces", spaces)
                .put("essentials", essentials)));
        return new Snapshot(uid, records, aliases, published);
    }

    private static JSONArray tabs(WorkspaceStore store, String uid, List<WorkspaceStore.Shortcut> items,
                                  String space, Map<String, String> contexts, Map<String, JSONObject> records,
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
                    .put("workspaceUuid", space == null ? JSONObject.NULL : space)
                    .put("containerGuid", nullableContext(context)).put("pinned", true).put("essential", space == null)
                    .put("folderId", JSONObject.NULL).put("staticLabel", JSONObject.NULL).put("defaultContainer", false)));
            order.put(id);
        }
        return order;
    }

    private static boolean eligible(WorkspaceStore store, String localId, String uid) {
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
        for (var local : current.records().entrySet()) {
            String id = local.getKey();
            JSONObject item = local.getValue();
            String kind = item.getString("kind");
            if ("layout".equals(kind)) continue;
            JSONObject old = data(previous.get(id));
            JSONObject incoming = data(remote.get(id));
            JSONObject desired = item.getJSONObject("data");
            if (incoming == null) {
                if (old == null && !current.published().contains(id) && !remote.containsKey(id)) {
                    if ("space".equals(kind)) {
                        JSONObject space = new JSONObject(desired.toString());
                        space.put("children", new JSONArray());
                        if (!space.isNull("theme")) space.put("theme", SpaceTheme.complete(space.getJSONObject("theme")));
                        write(id, record(id, kind, space), item, result, acknowledged, writes);
                    } else write(id, item, item, result, acknowledged, writes);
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
                case "tab" -> {
                    if (!samePin(old, incoming)) continue;
                    change(old, desired, merged, "url", "icon", "hasStaticIcon");
                    if (!old.getString("title").equals(desired.getString("title")))
                        merged.put("staticLabel", desired.getString("title"));
                }
            }
            if (!same(incoming, merged))
                write(id, record(id, kind, merged), item, result, acknowledged, writes);
        }
        for (var entry : previous.entrySet()) {
            String id = entry.getKey();
            JSONObject incoming = data(remote.get(id));
            if (current.records().containsKey(id) || incoming == null) continue;
            if (!"tab".equals(entry.getValue().optString("kind")) || !"tab".equals(remote.get(id).optString("kind"))) continue;
            JSONObject old = entry.getValue().getJSONObject("data");
            if (!samePin(old, incoming)) continue;
            if (old.optBoolean("essential")) {
                String context = old.isNull("containerGuid") ? "default" : old.getString("containerGuid");
                if (!current.localIds().containsKey(context)) continue;
            } else if (!current.records().containsKey(old.optString("workspaceUuid"))) continue;
            write(id, new JSONObject().put("id", id).put("deleted", true), null, result, acknowledged, writes);
        }
        Set<String> splitTabs = new LinkedHashSet<>();
        for (JSONObject record : remote.values()) {
            if ("split".equals(record.optString("kind")) && data(record) != null)
                splitTabs.addAll(strings(record.getJSONObject("data").optJSONArray("tabs")));
        }
        for (var local : current.records().entrySet()) {
            String id = local.getKey();
            if (!"space".equals(local.getValue().optString("kind"))) continue;
            JSONObject space = data(result.get(id));
            if (space == null) continue;
            JSONObject old = data(previous.get(id));
            JSONArray desired = directTabs(local.getValue().getJSONObject("data").getJSONArray("children"), id, result, splitTabs);
            JSONArray before = old == null ? null : directTabs(old.getJSONArray("children"), id, remote, splitTabs);
            JSONArray order = mergeOrder(space.optJSONArray("children"), before, desired);
            if (!same(space.optJSONArray("children"), order)) {
                int existing = position(writes, id);
                JSONObject updated = record(id, "space", new JSONObject(space.toString()).put("children", order));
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
        merged.put("spaces", mergeOrder(latest.getJSONArray("spaces"), prior == null ? null : prior.getJSONArray("spaces"),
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
        return incoming.optBoolean("pinned") && old.optBoolean("essential") == incoming.optBoolean("essential")
                && same(old.opt("workspaceUuid"), incoming.opt("workspaceUuid"))
                && same(old.opt("containerGuid"), incoming.opt("containerGuid"));
    }

    private static JSONArray directTabs(JSONArray ids, String space, Map<String, JSONObject> records, Set<String> splitTabs) {
        JSONArray result = new JSONArray();
        for (String id : strings(ids)) {
            JSONObject item = records.get(id);
            JSONObject tab = data(item);
            if (tab != null && "tab".equals(item.optString("kind")) && tab.optBoolean("pinned")
                    && space.equals(tab.optString("workspaceUuid")) && tab.isNull("folderId") && !splitTabs.contains(id))
                result.put(id);
        }
        return result;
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
