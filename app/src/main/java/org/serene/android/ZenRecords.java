package org.serene.android;

import static org.serene.android.WorkspaceStore.*;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Local projection of the container, space, pinned tab and layout records in Zen Spaces v3. */
final class ZenRecords {
    private ZenRecords() {}

    // Keep 0.1/0.2 GeckoView cookie jars even when representing Zen's built-in IDs.
    private static String guid(String id) {
        return switch (id) {
            case "personal" -> "builtin-1";
            case "work" -> "builtin-2";
            default -> id;
        };
    }

    private static String context(String guid) {
        return switch (guid) {
            case "builtin-1" -> "personal";
            case "builtin-2" -> "work";
            default -> guid;
        };
    }

    static JSONArray write(WorkspaceStore store) throws JSONException {
        return write(store, true);
    }

    static JSONArray write(WorkspaceStore store, boolean includeOpenTabs) throws JSONException {
        JSONArray result = new JSONArray();
        JSONArray order = new JSONArray();
        JSONObject essentials = new JSONObject();
        for (Container container : store.containers) {
            String id = guid(container.id());
            result.put(record(id, "container", new JSONObject().put("guid", id)
                    .put("name", container.name()).put("icon", container.icon())
                    .put("color", container.color())));
            List<Shortcut> tiles = store.essentials.get(container.id());
            if (tiles != null && !tiles.isEmpty()) essentials.put(id, tabs(result, tiles, null));
        }
        for (Space space : store.spaces) {
            order.put(space.id);
            JSONObject data = new JSONObject().put("uuid", space.id).put("name", space.name)
                    .put("containerGuid", guid(space.containerId)).put("icon", space.icon)
                    .put("theme", space.theme == null ? JSONObject.NULL : space.theme)
                    .put("children", tabs(result, space.pins, space.id));
            result.put(record(space.id, "space", data).put("localColor", space.color)
                    .put("textureType", space.texture.type()).put("texture", space.texture.strength())
                    .put("gradient", new JSONArray(space.gradient))
                    .put("sidebar", space.folders.write(includeOpenTabs ? store.sidebarTabs(space) : space.pins)));
        }
        result.put(record("layout", "layout", new JSONObject().put("spaces", order)
                .put("essentials", essentials)));
        return result;
    }

    private static JSONObject record(String id, String kind, JSONObject data) throws JSONException {
        return new JSONObject().put("id", id).put("kind", kind).put("data", data);
    }

    private static JSONArray tabs(JSONArray records, List<Shortcut> tabs, String space) throws JSONException {
        JSONArray order = new JSONArray();
        for (Shortcut tab : tabs) {
            order.put(tab.id());
            records.put(record(tab.id(), "tab", new JSONObject().put("tabId", tab.id())
                    .put("title", tab.title()).put("url", tab.url()).put("pinned", true)
                    .put("essential", space == null).put("containerGuid", guid(tab.containerId()))
                    .put("workspaceUuid", space == null ? JSONObject.NULL : space)
                    .put("folderId", JSONObject.NULL).put("staticLabel", JSONObject.NULL)
                    .put("hasStaticIcon", !tab.customIcon().isEmpty()).put("icon", tab.customIcon())
                    .put("desktop", tab.desktop()).put("defaultContainer", false)));
        }
        return order;
    }

    static void read(JSONArray input, WorkspaceStore store) throws JSONException {
        Map<String, JSONObject> records = new HashMap<>();
        for (int i = 0; i < input.length(); i++) {
            JSONObject record = input.getJSONObject(i);
            String id = record.getString("id");
            if (records.put(id, record) != null) throw new JSONException("Duplicate record");
            if ("container".equals(record.getString("kind"))) {
                JSONObject data = record.getJSONObject("data");
                store.containers.add(new Container(context(id), data.getString("name"),
                        data.optString("icon"), data.optString("color")));
            }
        }
        JSONObject layout = required(records, "layout", "layout");
        JSONArray order = layout.getJSONArray("spaces");
        for (int i = 0; i < order.length(); i++) {
            String id = order.getString(i);
            JSONObject data = required(records, id, "space");
            Space space = new Space(id, data.getString("name"), context(data.getString("containerGuid")),
                    records.get(id).optInt("localColor", i % SereneChrome.COLORS.length));
            space.icon = data.isNull("icon") ? "" : data.optString("icon");
            space.theme = data.optJSONObject("theme");
            space.texture = SpaceTexture.read(records.get(id));
            JSONArray gradient = records.get(id).optJSONArray("gradient");
            if (gradient != null) {
                space.gradient = new int[gradient.length()];
                for (int j = 0; j < gradient.length(); j++) space.gradient[j] = gradient.getInt(j);
            }
            readTabs(records, data.getJSONArray("children"), space.pins);
            space.folders.read(records.get(id).optJSONArray("sidebar"));
            store.spaces.add(space);
        }
        JSONObject tiles = layout.getJSONObject("essentials");
        for (Container container : store.containers) {
            JSONArray ids = tiles.optJSONArray(guid(container.id()));
            if (ids != null) readTabs(records, ids, store.essentialsFor(container.id()));
        }
    }

    private static JSONObject required(Map<String, JSONObject> records, String id, String kind) throws JSONException {
        JSONObject record = records.get(id);
        if (record == null || !kind.equals(record.getString("kind"))) throw new JSONException("Missing " + kind);
        return record.getJSONObject("data");
    }

    private static void readTabs(Map<String, JSONObject> records, JSONArray order,
                                 List<Shortcut> destination) throws JSONException {
        for (int i = 0; i < order.length(); i++) {
            String id = order.getString(i);
            JSONObject data = required(records, id, "tab");
            destination.add(new Shortcut(id, data.getString("title"), data.getString("url"),
                    context(data.getString("containerGuid")),
                    data.optBoolean("hasStaticIcon") ? SiteIcons.customIcon(data.optString("icon")) : "",
                    data.isNull("desktop") ? null : data.getBoolean("desktop")));
        }
    }
}
